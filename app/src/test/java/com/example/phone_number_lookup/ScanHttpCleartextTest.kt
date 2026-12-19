package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanHttpCleartextTest {

    @Test
    fun plainHttpToAPublicHostIsBlocked() {
        val response = ScanHttp.get("http://example.com/")

        assertTrue(response.isNetworkError)
        assertEquals(-1, response.code)
        assertEquals("CLEARTEXT_BLOCKED", response.errorKind)
    }

    @Test
    fun plainHttpToALocalBridgeHostIsNotBlockedByTheAppGuard() {
        // Port 1 on loopback refuses the connection quickly; the guard must let it through.
        val response = ScanHttp.get("http://127.0.0.1:1/", timeoutMs = 2_000)

        assertNotEquals("CLEARTEXT_BLOCKED", response.errorKind)
    }
}
