package com.example.phone_number_lookup

import com.example.phone_number_lookup.ui.viewmodels.OsintPilotUiState
import com.example.phone_number_lookup.ui.viewmodels.withScanCancelled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PilotCancelTest {

    @Test
    fun cancelKeepsPartialReportAndMarksRunningRowsStopped() {
        val partial = PilotInvestigationReport(
            investigationId = "ABC12345",
            target = "target@example.com",
            detectedType = PilotTargetType.EMAIL,
            isRunning = true,
            agentStatuses = listOf(
                PilotAgentStatus("agent_id", "Identity Resolution Check", "q", "Working", isRunning = true),
                PilotAgentStatus("agent_breach", "Breach Intelligence Check", "q", "Done", isComplete = true)
            ),
            findings = listOf(
                SourcedFinding(category = "Identity", claim = "Name: Example", sourceName = "Test Source")
            )
        )
        val state = OsintPilotUiState(
            targetInput = "target@example.com",
            isInvestigating = true,
            report = partial,
            exportStatus = "old status"
        ).withScanCancelled(now = 1234L)

        assertFalse(state.isInvestigating)
        assertNull(state.exportStatus)
        val report = state.report!!
        assertTrue(report.isCancelled)
        assertFalse(report.isRunning)
        assertEquals(1234L, report.finishedAt)
        assertEquals("partial findings must be kept", partial.findings, report.findings)
        assertFalse(report.agentStatuses[0].isRunning)
        assertTrue(report.agentStatuses[0].statusText.contains("cancelled"))
        assertTrue(report.agentStatuses[1].isComplete)
        assertEquals(listOf("ABC12345"), state.investigationHistory.map { it.investigationId })
    }

    @Test
    fun cancelBeforeFirstUpdateCreatesCancelledReportForTheTarget() {
        val state = OsintPilotUiState(
            targetInput = " +447700900123 ",
            targetType = PilotTargetType.PHONE,
            isInvestigating = true,
            report = null
        ).withScanCancelled(now = 5000L)

        assertFalse(state.isInvestigating)
        val report = state.report!!
        assertEquals("+447700900123", report.target)
        assertEquals(PilotTargetType.PHONE, report.detectedType)
        assertTrue(report.isCancelled)
        assertEquals(5000L, report.finishedAt)
        assertEquals(1, state.investigationHistory.size)
    }

    @Test
    fun cancelDoesNotDuplicateAnExistingCancelledReport() {
        val first = OsintPilotUiState(targetInput = "target@example.com", isInvestigating = true)
            .withScanCancelled(now = 1L)
        val second = first.copy(isInvestigating = true, report = first.report!!.copy(isRunning = true))
            .withScanCancelled(now = 2L)

        assertEquals(1, second.investigationHistory.size)
        assertEquals(first.report!!.investigationId, second.report!!.investigationId)
    }
}
