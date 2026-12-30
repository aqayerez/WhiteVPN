package com.whitedns.whiteaesther.core

import org.json.JSONObject

/** Result of loading the pinned Aether JNI library and calling its version export. */
data class AetherNativeAvailability(
    val available: Boolean,
    val version: String? = null,
    val error: String? = null,
)

/** Small test seam around the actual JNI load and version probe. */
internal class AetherNativeRuntime(
    private val loadLibrary: () -> Unit,
    private val readVersion: () -> String,
) {
    @Volatile
    private var cachedAvailability: AetherNativeAvailability? = null

    fun availability(): AetherNativeAvailability = cachedAvailability ?: synchronized(this) {
        cachedAvailability ?: probe().also { cachedAvailability = it }
    }

    fun <T> callNative(block: () -> T): Result<T> {
        val state = availability()
        if (!state.available) {
            return Result.failure(IllegalStateException(state.error ?: "Aether native engine is unavailable"))
        }
        return try {
            Result.success(block())
        } catch (error: LinkageError) {
            Result.failure(error)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun probe(): AetherNativeAvailability = try {
        loadLibrary()
        val version = readVersion().trim()
        if (version.isEmpty()) {
            AetherNativeAvailability(false, error = "Aether native version probe returned an empty value")
        } else {
            AetherNativeAvailability(true, version = version)
        }
    } catch (error: LinkageError) {
        AetherNativeAvailability(false, error = error.describe())
    } catch (error: Exception) {
        AetherNativeAvailability(false, error = error.describe())
    }

    private fun Throwable.describe(): String =
        "${javaClass.simpleName}: ${message?.takeIf { it.isNotBlank() } ?: "native call failed"}"
}

/**
 * Thin bridge to the pinned JNI exports at WhiteDNS/WhiteAestherMobile revision
 * 092d568cd866f4225b6970e315bfbbe58b193bec. Preparation and run calls block; callers must
 * dispatch them away from the main thread and own VPN consent/TUN lifecycle outside this bridge.
 */
object NativeAetherBridge {
    private val runtime = AetherNativeRuntime(
        loadLibrary = { System.loadLibrary("whiteaesther_core") },
        readVersion = { nativeVersion() },
    )

    fun availability(): AetherNativeAvailability = runtime.availability()

    fun version(): Result<String> = runtime.callNative { nativeVersion().trim() }

    /** Validates configuration locally; this JNI call does not start networking or a VPN. */
    fun validateConfigJson(configJson: String): Result<Unit> = runtime.callNative {
        val response = JSONObject(validateConfig(configJson))
        check(response.optBoolean("ok")) {
            response.optString("error").ifBlank { "Aether rejected the configuration" }
        }
        Unit
    }

    /** Runs native route discovery/provisioning; this is network I/O and must run off the main thread. */
    fun prepare(configJson: String, forConnection: Boolean = true): Result<AetherPreparedRoute> = runtime.callNative {
        val response = JSONObject(nativePrepare(configJson, forConnection))
        check(response.optBoolean("ok")) { response.optString("error").ifBlank { "Aether route preparation failed" } }
        val ipv4 = response.optString("ipv4").takeIf(String::isNotBlank)
        val ipv6 = response.optString("ipv6").takeIf(String::isNotBlank)
        val peer = response.optString("peer").takeIf(String::isNotBlank)
        require(ipv4 != null && peer != null) { "Aether returned incomplete TUN routes" }
        AetherPreparedRoute(ipv4, ipv6, peer)
    }

    /** Blocking until native engine stops; caller transfers ownership of [tunFd] to native. */
    fun run(configJson: String, peer: String, tunFd: Int, listener: AetherNativeListener): Result<Unit> = runtime.callNative {
        val response = JSONObject(nativeRun(configJson, peer, tunFd, listener))
        check(response.optBoolean("ok")) { response.optString("error").ifBlank { "Aether tunnel stopped unexpectedly" } }
        Unit
    }

    fun setSocketProtector(listener: AetherNativeListener?): Result<Unit> = runtime.callNative {
        nativeSetSocketProtector(listener)
        Unit
    }
    fun stop(): Result<Boolean> = runtime.callNative { nativeStop() }
    fun cancelPrepare(): Result<Boolean> = runtime.callNative { nativeCancelPrepare() }

    // Public callback method names/signatures are part of the pinned Rust JNI contract.
    interface AetherNativeListener {
        fun protectSocket(fd: Int): Boolean
        fun onNativeReady(postQuantum: Boolean)
    }

    data class AetherPreparedRoute(val ipv4: String, val ipv6: String?, val peer: String)

    // These static method names and signatures match pinned Rust JNI exports.
    @JvmStatic private external fun nativeVersion(): String
    @JvmStatic private external fun validateConfig(configJson: String): String
    @JvmStatic private external fun nativePrepare(configJson: String, forConnection: Boolean): String
    @JvmStatic private external fun nativeRun(configJson: String, preparedPeer: String, tunFd: Int, listener: AetherNativeListener): String
    @JvmStatic private external fun nativeSetSocketProtector(listener: AetherNativeListener?)
    @JvmStatic private external fun nativeStop(): Boolean
    @JvmStatic private external fun nativeCancelPrepare(): Boolean
}
