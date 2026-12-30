package com.whitedns.vpn.aether

import com.whitedns.whiteaesther.core.AetherNativeAvailability
import com.whitedns.whiteaesther.core.NativeAetherBridge

/**
 * Outcome of the pinned engine's local BridgeConfig parser. Only [Validated] means the native
 * parser accepted the input; that is not a connectivity, account, or VPN-start diagnostic.
 */
sealed interface AetherConfigValidation {
    data class Validated(val engineVersion: String?) : AetherConfigValidation
    data class Unavailable(val reason: String) : AetherConfigValidation
    data class NativeValidationFailed(val reason: String) : AetherConfigValidation
}

/**
 * Safe application adapter for WhiteAestherMobile's JNI `validateConfig` export at
 * 092d568cd866f4225b6970e315bfbbe58b193bec. That export calls BridgeConfig::parse only; it does
 * not prepare, provision, start a tunnel, or perform network I/O. This adapter intentionally has
 * no Kotlin-side acceptance fallback, so missing native code can never produce a false pass.
 *
 * The upstream native engine is AGPL-3.0-only; this file is a thin caller, not a port of its parser.
 */
class AetherConfigValidationAdapter internal constructor(
    private val availability: () -> AetherNativeAvailability,
    private val validateNative: (String) -> Result<Unit>,
) {
    constructor() : this(
        availability = NativeAetherBridge::availability,
        validateNative = NativeAetherBridge::validateConfigJson,
    )

    /** Passes [configJson] unchanged to the native parser; neither logs nor retains it. */
    fun validate(configJson: String): AetherConfigValidation {
        val native = try {
            availability()
        } catch (error: LinkageError) {
            return AetherConfigValidation.Unavailable(error.describe())
        } catch (error: Exception) {
            return AetherConfigValidation.Unavailable(error.describe())
        }

        if (!native.available) {
            return AetherConfigValidation.Unavailable(
                native.error ?: "Aether native engine is unavailable",
            )
        }

        return try {
            validateNative(configJson).fold(
                onSuccess = { AetherConfigValidation.Validated(native.version) },
                onFailure = { AetherConfigValidation.NativeValidationFailed(it.describe()) },
            )
        } catch (error: LinkageError) {
            AetherConfigValidation.Unavailable(error.describe())
        } catch (error: Exception) {
            AetherConfigValidation.NativeValidationFailed(error.describe())
        }
    }

    private fun Throwable.describe(): String =
        "${javaClass.simpleName}: ${message?.takeIf(String::isNotBlank) ?: "native validation failed"}"
}
