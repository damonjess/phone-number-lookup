package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanEtaTest {

    @Test
    fun noStartTimeGivesNoEstimate() {
        assertNull(ScanEtaTracker().estimate(0L, 1, 10, 1_000L))
    }

    @Test
    fun noProgressYetGivesNoEstimate() {
        assertNull(ScanEtaTracker().estimate(1_000L, 0, 10, 5_000L))
    }

    @Test
    fun veryEarlyProgressGivesNoEstimate() {
        assertNull(ScanEtaTracker().estimate(1_000L, 1, 10, 1_200L))
    }

    @Test
    fun steadyProgressGivesTheRemainingTime() {
        val tracker = ScanEtaTracker()
        // 2 checks in the first second, 2 more in the next second: 2 checks per second.
        tracker.estimate(1_000L, 2, 10, 2_000L)
        tracker.estimate(1_000L, 4, 10, 3_000L)
        val remaining = tracker.estimate(1_000L, 4, 10, 3_000L)
        assertEquals(3_000L, remaining)
    }

    @Test
    fun finishedProgressReadsAsDone() {
        assertEquals(0L, ScanEtaTracker().estimate(1_000L, 10, 10, 5_000L))
    }

    @Test
    fun slowLastStepCountsUpInsteadOfStickingAtAFewSeconds() {
        val tracker = ScanEtaTracker()
        tracker.estimate(1_000L, 50, 100, 2_000L)
        tracker.estimate(1_000L, 99, 100, 3_000L)
        val afterOneSecond = tracker.estimate(1_000L, 99, 100, 4_000L)
        val afterTenSeconds = tracker.estimate(1_000L, 99, 100, 13_000L)
        assertEquals(1_500L, afterOneSecond)
        assertEquals(15_000L, afterTenSeconds)
        assertTrue(afterTenSeconds!! > afterOneSecond!!)
    }

    @Test
    fun newChecksAddedToTheTotalResetThePace() {
        val tracker = ScanEtaTracker()
        tracker.estimate(1_000L, 5, 10, 3_000L)
        assertEquals(0L, tracker.estimate(1_000L, 10, 10, 5_000L)) // first pass done
        // Recovery and control checks are added: wait for the new phase instead of
        // using the fast first-pass pace.
        assertNull(tracker.estimate(1_000L, 10, 20, 5_000L))
        // One new check in the first second of the new phase: 9 s for the other 9.
        assertEquals(9_000L, tracker.estimate(1_000L, 11, 20, 6_000L))
    }

    @Test
    fun slowRecoveryPhaseIsNotJudgedByTheFastFirstPass() {
        val tracker = ScanEtaTracker()
        val startedAt = 1_000L
        // First pass: 150 checks in 7 s.
        tracker.estimate(startedAt, 150, 150, 8_000L)
        // The scan adds 54 recovery and control checks after the first pass.
        assertNull(tracker.estimate(startedAt, 150, 204, 8_000L))
        // 16 of them finish 7 s later, then 16 more 7 s after that.
        val afterFirstBatch = tracker.estimate(startedAt, 166, 204, 15_000L)
        val afterSecondBatch = tracker.estimate(startedAt, 182, 204, 22_000L)
        // The slow phase took 7 s for 16 checks, so about 17 s remain, not a few seconds.
        assertTrue(afterFirstBatch!! in 10_000L..25_000L)
        assertTrue(afterSecondBatch!! in 5_000L..20_000L)
    }

    @Test
    fun finishingBudgetCountsDownInsteadOfFreezing() {
        val startedAt = 1_000L
        // Counted checks ended at 31 s; the Python cap was 30 s from scan start, then
        // the API step can take up to 12 s.
        val finishedAt = 32_000L
        assertEquals(
            12_000L,
            estimateFinishingRemainingMillis(startedAt, finishedAt, 30_000L, 12_000L, 32_000L),
        )
        assertEquals(
            7_000L,
            estimateFinishingRemainingMillis(startedAt, finishedAt, 30_000L, 12_000L, 37_000L),
        )
        assertEquals(
            0L,
            estimateFinishingRemainingMillis(startedAt, finishedAt, 30_000L, 12_000L, 45_000L),
        )
    }

    @Test
    fun finishingBudgetStartsAfterTheCountedChecksWhenTheyEndFirst() {
        val startedAt = 1_000L
        // Counted checks ended at 10 s; Python can still run to 30 s, then the API step gets 12 s.
        val finishedAt = 11_000L
        assertEquals(
            32_000L,
            estimateFinishingRemainingMillis(startedAt, finishedAt, 30_000L, 12_000L, 11_000L),
        )
        assertEquals(
            12_000L,
            estimateFinishingRemainingMillis(startedAt, finishedAt, 30_000L, 12_000L, 31_000L),
        )
    }

    @Test
    fun finishingBudgetIsZeroWhenChecksAreNotDoneOrThereIsNoCap() {
        assertEquals(0L, estimateFinishingRemainingMillis(1_000L, 0L, 30_000L, 12_000L, 5_000L))
        assertEquals(0L, estimateFinishingRemainingMillis(1_000L, 32_000L, null, 12_000L, 32_000L))
    }

    @Test
    fun aScanWithoutCountsCanUseANominalTime() {
        val remaining = ScanEtaTracker().estimate(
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
        assertEquals("Time left: about 2s", formatScanTimeLeft(2_000L))
        assertEquals("Time left: about 25s", formatScanTimeLeft(24_100L))
        assertEquals("Time left: about 1m", formatScanTimeLeft(60_000L))
        assertEquals("Time left: about 1m 20s", formatScanTimeLeft(79_100L))
        assertEquals("Time left: almost done", formatScanTimeLeft(0L))
        assertEquals("Time left: almost done", formatScanTimeLeft(30_000L, finished = true))
    }

    @Test
    fun boundedFinishingStepSaysUpTo() {
        assertEquals("Time left: up to 45s", formatScanTimeLeftUpTo(45_000L))
        assertEquals("Time left: almost done", formatScanTimeLeftUpTo(0L))
        assertEquals("Time left: almost done", formatScanTimeLeftUpTo(null))
    }
}
