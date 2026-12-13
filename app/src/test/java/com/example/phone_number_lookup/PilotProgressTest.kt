package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PilotProgressTest {

    private class Recorder {
        var done = 0
        var total = 0
        var label: String? = null

        fun onUpdate(report: PilotInvestigationReport) {
            done = report.progressDone
            total = report.progressTotal
            label = report.progressLabel
        }

        fun percent(): Int = if (total <= 0) 0 else (done * 100 / total).toInt()
    }

    private fun progress(recorder: Recorder, steps: Int): PilotRunProgress {
        val report = PilotInvestigationReport(target = "dnkirby86", isRunning = true)
        return PilotRunProgress(report, recorder::onUpdate, totalSteps = steps, initialLabel = "Starting sources")
    }

    @Test
    fun aNearlyFinishedSiteScanReadsAsNearlyDone() {
        val recorder = Recorder()
        val progress = progress(recorder, steps = 7)

        progress.part(0, 299, 300, "Profile sites checked: 299 of 300")

        assertEquals("Profile sites checked: 299 of 300", recorder.label)
        assertEquals(97, recorder.percent())
    }

    @Test
    fun everyStepCompletesAtExactlyOneHundredPercent() {
        val recorder = Recorder()
        val progress = progress(recorder, steps = 7)

        progress.part(0, 300, 300, "Profile sites checked: 300 of 300")
        for (step in 1 until 7) {
            progress.complete(step, "Step $step answered")
        }

        assertEquals(recorder.total, recorder.done)
        assertEquals(100, recorder.percent())
    }

    @Test
    fun aSlowSourceNeverMakesTheBarGoAboveOneHundred() {
        val recorder = Recorder()
        val progress = progress(recorder, steps = 2)

        progress.part(0, 10, 10, "Sites checked")
        progress.complete(0, "Sites checked")
        progress.complete(1, "Done")
        progress.part(0, 3, 10, "Late duplicate answer")

        assertEquals(recorder.total, recorder.done)
        assertTrue(recorder.percent() <= 100)
    }
}
