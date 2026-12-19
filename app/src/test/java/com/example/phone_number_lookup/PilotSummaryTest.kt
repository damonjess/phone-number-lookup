package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PilotSummaryTest {

    private val report = PilotInvestigationReport(
        target = "target@example.com",
        detectedType = PilotTargetType.EMAIL,
        findings = listOf(
            SourcedFinding(
                category = "Registration",
                claim = "Account found on Any.do",
                sourceName = "Any.do",
                confidence = ConfidenceLevel.MEDIUM
            )
        )
    )

    @Test
    fun noModelAnswerUsesRuleBasedLabelAndIsNotAFinding() {
        val out = OsintAiSynthesizer.applySummary(report, null)

        assertFalse("a rule-based summary must not be labelled as AI", out.aiSummaryIsModelGenerated)
        assertTrue(out.aiSummary.orEmpty().contains("fixed rules"))
        assertFalse("fallback text must not claim verified platforms", out.aiSummary.orEmpty().contains("verified"))
        assertEquals("Rule-based Summary", out.agentStatuses.first().agentName)
        assertEquals("Rules: LOW", out.agentStatuses.first().countBadge)
        assertEquals("the summary must not be added to the sourced findings", report.findings, out.findings)
    }

    @Test
    fun modelAnswerUsesAiLabelAndKeepsFindingsUnchanged() {
        val out = OsintAiSynthesizer.applySummary(report, "Model summary." to "MEDIUM")

        assertTrue(out.aiSummaryIsModelGenerated)
        assertEquals("Model summary.", out.aiSummary)
        assertEquals("MEDIUM", out.aiRiskLevel)
        assertEquals("AI Summary", out.agentStatuses.first().agentName)
        assertEquals("AI: MEDIUM", out.agentStatuses.first().countBadge)
        assertEquals("the summary must not be added to the sourced findings", report.findings, out.findings)
    }

    @Test
    fun newReportDefaultsAreNotCancelledAndNotModelGenerated() {
        val fresh = PilotInvestigationReport()

        assertFalse(fresh.isCancelled)
        assertFalse(fresh.aiSummaryIsModelGenerated)
    }
}
