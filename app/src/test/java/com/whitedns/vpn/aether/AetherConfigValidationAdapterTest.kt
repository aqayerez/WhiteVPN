package com.whitedns.vpn.aether

import com.whitedns.whiteaesther.core.AetherNativeAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherConfigValidationAdapterTest {
    @Test
    fun acceptsOnlyAfterNativeParserAcceptsAndForwardsInputUnchanged() {
        val config = "{\"mode\":\"proxy\",\"configPath\":\"/private/aether.toml\"}"
        var received: String? = null
        val adapter = AetherConfigValidationAdapter(
            availability = { AetherNativeAvailability(available = true, version = "2.5.0+android.0.3.1") },
            validateNative = { raw ->
                received = raw
                Result.success(Unit)
            },
        )

        val result = adapter.validate(config)

        assertEquals(config, received)
        assertEquals(AetherConfigValidation.Validated("2.5.0+android.0.3.1"), result)
    }

    @Test
    fun unavailableNativeParserFailsClosedWithoutAttemptingValidation() {
        var validateCalled = false
        val adapter = AetherConfigValidationAdapter(
            availability = {
                AetherNativeAvailability(available = false, error = "library not packaged")
            },
            validateNative = {
                validateCalled = true
                Result.success(Unit)
            },
        )

        val result = adapter.validate("{}")

        assertEquals(AetherConfigValidation.Unavailable("library not packaged"), result)
        assertFalse(validateCalled)
    }

    @Test
    fun nativeParserRejectionIsNotReportedAsValidated() {
        val adapter = AetherConfigValidationAdapter(
            availability = { AetherNativeAvailability(available = true, version = "native-version") },
            validateNative = { Result.failure(IllegalArgumentException("mode must be proxy or tun")) },
        )

        val result = adapter.validate("{\"mode\":\"unknown\"}")

        assertTrue(result is AetherConfigValidation.NativeValidationFailed)
        assertEquals(
            "IllegalArgumentException: mode must be proxy or tun",
            (result as AetherConfigValidation.NativeValidationFailed).reason,
        )
    }

    @Test
    fun thrownLinkageFailureDoesNotBecomeAFalsePass() {
        val adapter = AetherConfigValidationAdapter(
            availability = { AetherNativeAvailability(available = true, version = "native-version") },
            validateNative = { throw UnsatisfiedLinkError("missing JNI export") },
        )

        val result = adapter.validate("{}")

        assertTrue(result is AetherConfigValidation.Unavailable)
        assertEquals(
            "UnsatisfiedLinkError: missing JNI export",
            (result as AetherConfigValidation.Unavailable).reason,
        )
    }
}
