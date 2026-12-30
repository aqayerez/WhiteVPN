package com.whitedns.vpn

import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.whitedns.whiteaesther.core.NativeAetherBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns one real Aether TUN session. Config is the upstream BridgeConfig JSON, not a WireGuard
 * profile. The JNI engine owns the detached TUN fd after nativeRun begins and is responsible for
 * closing it; the app owns the descriptor until that transfer completes.
 */
internal class AetherVpnBackend(
    private val service: VpnService,
    private val sessionId: String,
    private val bridgeConfigJson: String,
    private val configureTun: (VpnService.Builder) -> Unit = {},
) : AbstractEngineBackend() {
    @Volatile private var tunnel: ParcelFileDescriptor? = null
    @Volatile private var prepareJob: Job? = null
    @Volatile private var runJob: Job? = null
    private val nativeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Boolean>()
    private val stopped = AtomicBoolean(false)
    private val stopResult = CompletableDeferred<Boolean>()
    private val startClaimed = AtomicBoolean(false)
    private val lifecycleLock = Any()
    private val cleanupMutex = Mutex()
    @Volatile private var nativeOwnsTun = false
    override val running: Boolean get() = runJob?.isActive == true && ready.isCompleted && !stopped.get()

    private val listener = object : NativeAetherBridge.AetherNativeListener {
        override fun protectSocket(fd: Int): Boolean = try { service.protect(fd) } catch (_: RuntimeException) { false }
        override fun onNativeReady(postQuantum: Boolean) { ready.complete(postQuantum) }
    }

    private fun connectionConfig(): String {
        require(sessionId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "Invalid Aether session id" }
        val identityDir = File(service.noBackupFilesDir, "aether/$sessionId")
        check(identityDir.exists() || identityDir.mkdirs()) { "Cannot create Aether identity directory" }
        return JSONObject(bridgeConfigJson)
            .put("mode", "tun")
            .put("configPath", identityDir.absolutePath)
            .toString()
    }

    private fun isIpv4Literal(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) &&
                (part.length == 1 || part[0] != '0') && part.toIntOrNull()?.let { it <= 255 } == true
        }
    }

    private fun isIpv6Literal(value: String): Boolean {
        if (value.isEmpty() || '%' in value || '.' in value || !value.contains(':')) return false
        if (!value.matches(Regex("[0-9a-fA-F:]+"))) return false
        return runCatching { InetAddress.getByName(value) is java.net.Inet6Address }.getOrDefault(false)
    }

    private fun addDnsServers(builder: VpnService.Builder, config: JSONObject, hasIpv6: Boolean) {
        val entered = config.optString("dnsServers")
            .split(',', ';', '\\n', ' ', '\\t')
            .filter(String::isNotBlank)
            .distinct()
            .take(4)
        val ipv4 = entered.filter(::isIpv4Literal)
        val ipv6 = entered.filter(::isIpv6Literal)
        val hasConfiguredResolver = ipv4.isNotEmpty() || (hasIpv6 && ipv6.isNotEmpty())
        val ipv4Resolvers = if (ipv4.isNotEmpty()) ipv4 else if (!hasConfiguredResolver) {
            listOf("1.1.1.1", "1.0.0.1")
        } else emptyList()
        ipv4Resolvers.forEach(builder::addDnsServer)
        if (hasIpv6) {
            val ipv6Resolvers = if (ipv6.isNotEmpty()) ipv6 else if (!hasConfiguredResolver) {
                listOf("2606:4700:4700::1111", "2606:4700:4700::1001")
            } else emptyList()
            ipv6Resolvers.forEach(builder::addDnsServer)
        }
    }

    override suspend fun start() = coroutineScope {
        check(startClaimed.compareAndSet(false, true)) { "Aether session already started" }
        val config = connectionConfig()
        try {
            synchronized(lifecycleLock) {
                check(!stopped.get()) { "Aether session was stopped" }
                state.value = BackendEvent.Starting
                NativeAetherBridge.validateConfigJson(config).getOrThrow()
                NativeAetherBridge.setSocketProtector(listener).getOrThrow()
            }
            // Preparation is real network/provisioning work; do not run it on the service main thread.
            val prepareTask = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                NativeAetherBridge.prepare(config, forConnection = true).getOrThrow()
            }
            prepareJob = prepareTask
            // JNI preparation is blocking; cancellation must explicitly reach the native engine.
            prepareTask.invokeOnCompletion { cause ->
                if (cause is CancellationException) NativeAetherBridge.cancelPrepare()
            }
            val prepared = try {
                check(!stopped.get()) { "Aether was stopped before preparation" }
                prepareTask.start()
                prepareTask.await()
            } finally {
                if (prepareJob === prepareTask) prepareJob = null
            }
            check(!stopped.get()) { "Aether was stopped during preparation" }
            val ipv4 = prepared.ipv4.substringBefore('/')
            require(isIpv4Literal(ipv4)) { "Aether returned an invalid IPv4 address" }
            val ipv6 = prepared.ipv6?.substringBefore('/')?.takeIf(String::isNotBlank)
            require(ipv6 != null && isIpv6Literal(ipv6)) {
                "Aether did not provide an IPv6 tunnel address; refusing a potentially leaking VPN"
            }
            val builder = service.Builder().setSession("Aether").setMtu(1280)
            builder.addAddress(ipv4, 32).addRoute("0.0.0.0", 0)
            addDnsServers(builder, JSONObject(config), hasIpv6 = true)
            builder.addAddress(ipv6, 128).addRoute("::", 0)
            if (Build.VERSION.SDK_INT >= 29) {
                builder.setMetered(false).setBlocking(false)
            }
            configureTun(builder)
            val established = builder.establish()
                ?: error("VPN permission was revoked before Aether TUN establishment")
            try {
                synchronized(lifecycleLock) {
                    check(!stopped.get()) { "Aether was stopped during TUN establishment" }
                    tunnel = established
                    val fd = established.detachFd()
                    nativeOwnsTun = true
                    runJob = nativeScope.launch {
                        try {
                            NativeAetherBridge.run(config, prepared.peer, fd, listener).getOrThrow()
                            if (!stopped.get()) state.value = BackendEvent.Failed("Aether stopped unexpectedly")
                        } catch (error: Throwable) {
                            ready.completeExceptionally(error)
                            if (error !is CancellationException && !stopped.get()) {
                                state.value = BackendEvent.Failed(error.message ?: "Aether native engine failed")
                            }
                            throw error
                        }
                    }
                }
            } catch (error: Throwable) {
                runCatching { established.close() }
                throw error
            }
            withTimeout(120_000) { ready.await() }
            check(runJob?.isActive == true) { "Aether exited during startup" }
            state.value = BackendEvent.Ready
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                if (error is CancellationException) withContext(Dispatchers.IO) { NativeAetherBridge.cancelPrepare() }
                cleanup(stopNative = true)
            }
            throw error
        }
    }

    override suspend fun stop(): Boolean {
        if (!stopped.compareAndSet(false, true)) return stopResult.await()
        // If startup was between establish() and native handoff, let it either publish the job
        // or close the still-owned descriptor before cleanup observes the fields.
        synchronized(lifecycleLock) { }
        val result = withContext(NonCancellable) { cleanup(stopNative = true) }
        stopResult.complete(result)
        return result
    }

    private suspend fun cleanup(stopNative: Boolean): Boolean = cleanupMutex.withLock {
        var confirmed = true
        val preparation = prepareJob
        if (stopNative) {
            if (preparation != null) {
                // Keep the blocking JNI call alive until its native cancellation is observed;
                // cancelling only its coroutine would make join() return before sockets stop.
                withContext(Dispatchers.IO) {
                    var attempts = 0
                    while (preparation.isActive && attempts < 600) {
                        if (NativeAetherBridge.cancelPrepare().isFailure) confirmed = false
                        delay(25)
                        attempts++
                    }
                }
                try { withTimeout(15_000) { preparation.join() } } catch (_: Exception) { confirmed = false }
            } else if (NativeAetherBridge.cancelPrepare().isFailure) {
                confirmed = false
            }
        }

        val job = runJob
        if (stopNative && nativeOwnsTun && job != null) {
            withContext(Dispatchers.IO) {
                var attempts = 0
                var signalled = false
                while (job.isActive && attempts < 600) {
                    val response = NativeAetherBridge.stop()
                    if (response.isFailure) {
                        confirmed = false
                        break
                    }
                    // Success(false) means no stop signal was accepted, not that the native
                    // run has stopped. Retry while it remains active.
                    if (response.getOrNull() == true) {
                        signalled = true
                        break
                    }
                    delay(25)
                    attempts++
                }
                if (job.isActive && !signalled) confirmed = false
            }
        }
        if (job != null) {
            try {
                withTimeout(15_000) { job.join() }
                // The stop acknowledgement is only a request. Unregister protection only after
                // the blocking JNI run call has actually returned.
                if (job.isActive) confirmed = false
            } catch (_: Exception) { confirmed = false }
        }
        if (!nativeOwnsTun) {
            runCatching { tunnel?.close() }.onFailure { confirmed = false }
        }
        if (confirmed) tunnel = null
        // Keep protection registered if native shutdown was not confirmed; unprotecting live
        // engine sockets would silently bypass the Android VPN.
        if (confirmed) {
            NativeAetherBridge.setSocketProtector(null).onFailure { confirmed = false }
            if (confirmed) nativeScope.cancel()
        }
        if (confirmed) state.value = BackendEvent.Stopped
        confirmed
    }
}
