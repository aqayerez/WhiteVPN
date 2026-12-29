package com.whitedns.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteDnsDesignTokensTest {
    @Test
    fun paletteFollowsNightFlag() {
        val light = WhiteDnsDesignTokens.palette(isNight = false)
        val dark = WhiteDnsDesignTokens.palette(isNight = true)

        assertFalse(light.isDark)
        assertTrue(dark.isDark)
        assertEquals(0xFFF3F7FB.toInt(), light.background)
        assertEquals(0xFF08131A.toInt(), dark.background)
        assertEquals(0xFFE8F2F7.toInt(), dark.textPrimary)
        assertEquals(0xFF50D0C2.toInt(), dark.teal)
    }

    @Test
    fun paletteKeepsDashboardSurfacesAndStateColorsDistinct() {
        val light = WhiteDnsDesignTokens.palette(isNight = false)
        val dark = WhiteDnsDesignTokens.palette(isNight = true)

        assertEquals(0xFFFCFEFF.toInt(), light.surface)
        assertEquals(0xFFCCDBE7.toInt(), light.surfaceVariant)
        assertTrue(light.background != light.surface)
        assertEquals(4, setOf(light.neutral, light.teal, light.amber, light.red).size)
        assertTrue(dark.surface != dark.surfaceVariant)
        assertEquals(4, setOf(dark.neutral, dark.teal, dark.amber, dark.red).size)
        assertTrue(light.tealGradientStart != light.tealGradientEnd)
        assertTrue(light.amberGradientStart != light.amberGradientEnd)
        assertTrue(light.redGradientStart != light.redGradientEnd)
        assertTrue(dark.tealGradientStart != dark.tealGradientEnd)
        assertTrue(dark.amberGradientStart != dark.amberGradientEnd)
        assertTrue(dark.redGradientStart != dark.redGradientEnd)
    }
}
