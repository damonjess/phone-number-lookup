package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanHttpRateLimitTest {

    @Test
    fun retryAfterSecondsAreReadOn429() {
        val wait = ScanHttp.rateLimitWaitMs(429, mapOf("retry-after" to "12"), nowMs = 1_000_000L)
        assertEquals(12_000L, wait)
    }

    @Test
    fun retryAfterHttpDateIsReadOn429() {
        val wait = ScanHttp.rateLimitWaitMs(
            429,
            mapOf("retry-after" to "Thu, 01 Jan 1970 00:00:10 GMT"),
            nowMs = 0L
        )
        assertEquals(10_000L, wait)
    }

    @Test
    fun retryAfterIsReadOn503() {
        val wait = ScanHttp.rateLimitWaitMs(503, mapOf("retry-after" to "3"), nowMs = 1_000_000L)
        assertEquals(3_000L, wait)
    }

    @Test
    fun githubResetIsUsedWhenTheQuotaIsGone() {
        val headers = mapOf(
            "x-ratelimit-remaining" to "0",
            "x-ratelimit-reset" to "1005",
            "retry-after" to "",
        )
        assertEquals(5_000L, ScanHttp.rateLimitWaitMs(403, headers, nowMs = 1_000_000L))
        assertEquals(0L, ScanHttp.rateLimitWaitMs(403, headers - "x-ratelimit-remaining", nowMs = 1_000_000L))
    }

    @Test
    fun resetIsUsedOn429WhenRetryAfterIsMissing() {
        val wait = ScanHttp.rateLimitWaitMs(429, mapOf("x-ratelimit-reset" to "1010"), nowMs = 1_000_000L)
        assertEquals(10_000L, wait)
    }

    @Test
    fun headersOnANormalResponseAreIgnored() {
        assertEquals(0L, ScanHttp.rateLimitWaitMs(200, mapOf("retry-after" to "30"), nowMs = 1_000_000L))
        assertEquals(0L, ScanHttp.rateLimitWaitMs(429, emptyMap(), nowMs = 1_000_000L))
    }

    @Test
    fun aPastResetGivesNoWait() {
        assertEquals(0L, ScanHttp.rateLimitWaitMs(429, mapOf("x-ratelimit-reset" to "900"), nowMs = 1_000_000L))
    }
}
