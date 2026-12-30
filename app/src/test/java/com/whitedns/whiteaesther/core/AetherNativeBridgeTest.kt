package com.whitedns.whiteaesther.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherNativeBridgeTest {
    @Test
    fun availabilityRequiresSuccessfulLoadAndNonEmptyNativeVersion() {
        var loads = 0
        var probes = 0
        val runtime = AetherNativeRuntime(
            loadLibrary = { loads++ },
            readVersion = { probes++; "  aether-test+android.1  " },
        )

        val status = runtime.availability()

        assertTrue(status.available)
        assertEquals("aether-test+android.1", status.version)
        assertNull(status.error)
        assertEquals(1, loads)
        assertEquals(1, probes)
        assertEquals(status, runtime.availability())
        assertEquals(1, loads)
        assertEquals(1, probes)
    }

    @Test
    fun missingLibraryFailsClosedWithUsefulError() {
        val runtime = AetherNativeRuntime(
            loadLibrary = { throw UnsatisfiedLinkError("library absent") },
            readVersion = { error("must not call JNI after load failure") },
        )

        val status = runtime.availability()

        assertFalse(status.available)
        assertNull(status.version)
        assertNotNull(status.error)
        assertTrue(status.error!!.contains("library absent"))
        assertTrue(runtime.callNative { "should not run" }.isFailure)
    }

    @Test
    fun missingVersionExportAndBlankVersionAreUnavailable() {
        val missingExport = AetherNativeRuntime(
            loadLibrary = {},
            readVersion = { throw UnsatisfiedLinkError("nativeVersion not found") },
        ).availability()
        val blankVersion = AetherNativeRuntime(
            loadLibrary = {},
            readVersion = { "   " },
        ).availability()

        assertFalse(missingExport.available)
        assertTrue(missingExport.error!!.contains("nativeVersion not found"))
        assertFalse(blankVersion.available)
        assertTrue(blankVersion.error!!.contains("empty value"))
    }

    @Test
    fun nativeCallExceptionsAreReturnedAsFailures() {
        val runtime = AetherNativeRuntime(loadLibrary = {}, readVersion = { "test" })

        val result = runtime.callNative<String> { throw IllegalStateException("native rejected call") }

        assertTrue(result.isFailure)
        assertEquals("native rejected call", result.exceptionOrNull()?.message)
    }
}
