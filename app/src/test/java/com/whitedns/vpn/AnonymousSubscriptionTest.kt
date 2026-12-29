package com.whitedns.vpn

import org.junit.Assert.assertEquals
import org.junit.Test

class AnonymousSubscriptionTest {
    @Test
    fun proxyListWithMetadataImportsSupportedLinks() {
        val content = """
            //profile-title: base64:QW5vbnltb3Vz
            //profile-update-interval: 1
            //support-url: https://example.com/support
            ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ@192.0.2.2:443#Test
        """.trimIndent()
        val compiled = SubscriptionCompiler.compile(content, 123L)
        assertEquals(UserSubscriptionFormat.Links, compiled.format)
        assertEquals(1, compiled.snapshot.catalog.profiles.size)
    }
}
