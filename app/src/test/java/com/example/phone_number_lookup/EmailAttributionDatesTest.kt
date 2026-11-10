package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Test

class EmailAttributionDatesTest {

    @Test
    fun mixedTimelineDatesPickLatestAndEarliest() {
        val report = EmailAttributionReport(
            email = "jordan.blake@example.com",
            timeline = listOf(
                TimelineEvent("24 Jun 2021", "Infostealer Log", "Data Breach"),
                TimelineEvent("20, Sept 2023", "Naz.API", "Data Breach"),
                TimelineEvent("15 Feb 2025", "AlienStealerLogs", "Data Breach")
            )
        )

        assertEquals("24 Jun 2021", report.firstSeen())
        assertEquals("15 Feb 2025", report.lastSeen())
    }

    @Test
    fun yearOnlyBreachStillSortsAfterADatedOlderBreach() {
        val report = EmailAttributionReport(
            email = "jordan.blake@example.com",
            timeline = listOf(
                TimelineEvent("24 Jun 2021", "Infostealer Log", "Data Breach")
            )
        )
        val breaches = BreachReport(
            email = "jordan.blake@example.com",
            breached = true,
            breachNames = listOf("AlienStealerLogs (2025) · Data Breach")
        )

        assertEquals("2025-00-00", EmailAttributionEngine.emailDateSortKey("2025"))
        assertEquals("2023-09-20", EmailAttributionEngine.emailDateSortKey("20, Sept 2023"))
        assertEquals("24 Jun 2021", report.firstSeen(breaches))
    }
}