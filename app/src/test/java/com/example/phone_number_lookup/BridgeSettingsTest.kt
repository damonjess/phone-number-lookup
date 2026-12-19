package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeSettingsTest {

    @Test
    fun defaultAddressIsNormalizedAndValid() {
        assertEquals("http://192.168.1.190:8099", BridgeSettings.normalizeBaseUrl("http://192.168.1.190:8099/"))
        assertNull(BridgeSettings.validateBaseUrl(BridgeSettings.DEFAULT_BASE_URL))
    }

    @Test
    fun addressWithoutSchemeGetsHttp() {
        assertEquals("http://192.168.1.50:8099", BridgeSettings.normalizeBaseUrl(" 192.168.1.50:8099/ "))
        assertNull(BridgeSettings.validateBaseUrl("192.168.1.50:8099"))
    }

    @Test
    fun httpsHostsAreAccepted() {
        assertNull(BridgeSettings.validateBaseUrl("https://bridge.example.com:8099/"))
        assertNull(BridgeSettings.validateBaseUrl("https://my-pc.tail1234.ts.net"))
    }

    @Test
    fun privateAndLocalHttpHostsAreAccepted() {
        val ok = listOf(
            "http://10.0.0.5:8099",
            "http://172.16.0.9:8099",
            "http://172.31.255.1:8099",
            "http://192.168.1.20:8099",
            "http://127.0.0.1:8099",
            "http://169.254.1.2:8099",
            "http://100.64.0.1:8099",
            "http://100.127.255.254:8099",
            "http://localhost:8099",
            "http://mypc:8099",
            "http://mypc.local:8099",
            "http://[::1]:8099",
            "http://[fd00::1]:8099",
            "http://my-pc.tail1234.ts.net:8099",
        )
        ok.forEach { assertNull(it, BridgeSettings.validateBaseUrl(it)) }
    }

    @Test
    fun publicHttpHostsAreRejected() {
        val bad = listOf(
            "http://example.com",
            "http://8.8.8.8:8099",
            "http://172.15.0.1:8099",
            "http://172.32.0.1:8099",
            "http://100.63.0.1:8099",
            "http://100.128.0.1:8099",
            "http://192.169.1.1:8099",
            "http://bridge.example.com:8099",
        )
        bad.forEach { assertNotNull(it, BridgeSettings.validateBaseUrl(it)) }
    }

    @Test
    fun malformedAndWrongSchemeAreRejected() {
        val bad = listOf(
            "",
            "   ",
            "ftp://192.168.1.2",
            "http://",
            "http://192.168.1.2:99999",
            "https://bridge.example.com?x=1",
            "https://bridge.example.com#frag",
            "http://example .com",
        )
        bad.forEach { assertNotNull(it, BridgeSettings.validateBaseUrl(it)) }
    }

    @Test
    fun cleartextDetection() {
        assertTrue(BridgeSettings.isCleartext("http://192.168.1.5:8099"))
        assertTrue(BridgeSettings.isCleartext("192.168.1.5:8099"))
        assertFalse(BridgeSettings.isCleartext("https://bridge.example.com"))
        assertFalse(BridgeSettings.isCleartext(""))
    }

    @Test
    fun tokenBecomesAnOptionalHeader() {
        assertEquals(mapOf("X-Bridge-Token" to "secret"), BridgeSettings.bridgeHeaders(" secret "))
        assertEquals(emptyMap<String, String>(), BridgeSettings.bridgeHeaders(""))
        assertEquals(emptyMap<String, String>(), BridgeSettings.bridgeHeaders("   "))
    }

    @Test
    fun aiEndpointUsesTheConfiguredBase() {
        assertEquals(
            "http://192.168.1.190:8099/api/v1/pilot-ai-synthesis",
            BridgeSettings.aiSynthesisUrlFor("http://192.168.1.190:8099/")
        )
        assertEquals(
            "https://bridge.example.com/api/v1/pilot-ai-synthesis",
            BridgeSettings.aiSynthesisUrlFor("https://bridge.example.com")
        )
    }
}
