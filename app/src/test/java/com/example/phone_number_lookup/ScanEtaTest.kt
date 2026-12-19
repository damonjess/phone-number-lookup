package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanEtaTest {

    @Test
    fun noStartTimeGivesNoEstimate() {
        assertNull(estimateScanRemainingMillis(0L, 1, 10, 1_000L))
    }

    @Test
    fun noProgressYetGivesNoEstimate() {
        assertNull(estimateScanRemainingMillis(1_000L, 0, 10, 5_000L))
    }

    @Test
    fun veryEarlyProgressGivesNoEstimate() {
        assertNull(estimateScanRemainingMillis(1_000L, 1, 10, 1_200L))
    }

    @Test
    fun remainingTimeFollowsProgressAndElapsedTime() {
        // 10s elapsed for 2 of 10 steps, so 40s remains for the other 8.
        val remaining = estimateScanRemainingMillis(
            startedAt = 1_000L,
            done = 2,
            total = 10,
            now = 11_000L,
        )
        assertEquals(40_000L, remaining)
    }

    @Test
    fun finishedProgressReadsAsAlmostDone() {
        assertEquals(0L, estimateScanRemainingMillis(1_000L, 10, 10, 5_000L))
    }

    @Test
    fun aScanWithoutCountsCanUseANominalTime() {
        val remaining = estimateScanRemainingMillis(
            startedAt = 1_000L,
            done = 0,
            total = 0,
            now = 4_000L,
            nominalTotalMs = 5_000L,
        )
        assertEquals(2_000L, remaining)
    }

    @Test
    fun textIsShortAndPlain() {
        assertEquals("Time left: estimating…", formatScanTimeLeft(null))
        assertEquals("Time left: under 5s", formatScanTimeLeft(2_000L))
        assertEquals("Time left: about 25s", formatScanTimeLeft(24_100L))
        assertEquals("Time left: about 1m", formatScanTimeLeft(60_000L))
        assertEquals("Time left: about 1m 20s", formatScanTimeLeft(79_100L))
    }

    @Test
    fun finishedScanSaysAlmostDone() {
        assertEquals("Time left: almost done", formatScanTimeLeft(0L))
        assertEquals("Time left: almost done", formatScanTimeLeft(30_000L, finished = true))
    }
}
