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
 * Minimal bridge to the JNI exports at WhiteDNS/WhiteAestherMobile revision
 * 092d568cd866f4225b6970e315bfbbe58b193bec. This deliberately exposes no run,
 * TUN, or VPN lifecycle operations; config validation is a local native parse.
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

    // These static method names and signatures match the pinned Rust JNI exports.
    @JvmStatic
    private external fun nativeVersion(): String

    @JvmStatic
    private external fun validateConfig(configJson: String): String
}
