package com.whitedns.vpn

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherEngineAvailabilityTest {
    @Test
    fun remainsDisabledUntilServiceLifecycleIsVerified() {
        assertFalse(AetherEngineAvailability.availableForVpn)
        assertTrue(AetherEngineAvailability.reason.contains("not yet connected"))
    }
}
