package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BreachExposureTest {

    @Test
    fun groupsExposedDataClassesAndRecoversPhoneNumber() {
        val report = BreachReport(
            email = "user@example.com",
            breached = true,
            breachNames = listOf("Demo Breach"),
            details = listOf(
                BreachDetail(
                    name = "Demo Breach",
                    dataClasses = listOf("Email addresses", "Phone numbers", "Passwords"),
                    description = "Records included a contact number +44 7700 900123 alongside the address."
                )
            ),
            stealers = listOf(
                StealerRecord(
                    date = "2024-03-02",
                    operatingSystem = "Windows 11",
                    computerName = "DESKTOP-DEMO",
                    ip = "203.0.113.9",
                    malware = "C:\\Users\\demo\\AppData\\malware.exe",
                    antivirus = "Windows Defender",
                    family = "RedLine"
                )
            )
        )

        val exposure = BreachExposureExtractor.extract(report)

        assertTrue(exposure.hasAnything)
        assertEquals(listOf("+447700900123"), exposure.phoneNumbers)
        assertEquals(listOf("Demo Breach"), exposure.phoneExposureBreaches)
        assertEquals(
            listOf("Email addresses", "Passwords", "Phone numbers"),
            exposure.exposedGroups.map { it.label }.sorted()
        )
        assertEquals(1, exposure.stealerRecords.size)
        assertEquals("RedLine", exposure.stealerRecords[0].family)
        assertEquals("203.0.113.9", exposure.stealerRecords[0].ip)
    }

    @Test
    fun readsDataClassesEmbeddedInAnalyticsNames() {
        val report = BreachReport(
            email = "user@example.com",
            breached = true,
            breachNames = listOf(
                "Adobe (2013 • Email addresses, Password hints, Passwords)",
                "Infostealer Log (HudsonRock • 2026-01-01 • Windows 11)"
            )
        )

        val exposure = BreachExposureExtractor.extract(report)

        assertEquals(
            listOf("Email addresses", "Password hints", "Passwords"),
            exposure.exposedGroups.map { it.label }.sorted()
        )
        assertTrue(exposure.exposedGroups.all { it.breaches == listOf("Adobe") })
        assertEquals(2, exposure.analysedBreaches)
    }

    @Test
    fun collapsesFeedSpellingsOfTheSameBreach() {
        val report = BreachReport(
            email = "user@example.com",
            breached = true,
            breachNames = listOf(
                "Neiman Marcus",
                "NeimanMarcus (2019 • Email addresses, Phone numbers)"
            ),
            details = listOf(
                BreachDetail(
                    name = "Neiman Marcus",
                    dataClasses = listOf("Phone numbers", "Email addresses")
                )
            )
        )

        val exposure = BreachExposureExtractor.extract(report)

        assertEquals(listOf("Neiman Marcus"), exposure.phoneExposureBreaches)
        assertEquals(
            listOf("Neiman Marcus"),
            exposure.exposedGroups.first { it.label == "Phone numbers" }.breaches
        )
    }

    @Test
    fun keepsSeparateStealerRecordsWhenCollapsingSpellings() {
        val names = listOf(
            "Neiman Marcus",
            "NeimanMarcus (2019 • Email addresses)",
            "Infostealer Log (HudsonRock • 2025-11-12 • Windows 10)",
            "Infostealer Log (HudsonRock • 2023-05-05 • Windows 10 Pro)"
        )

        assertEquals(
            listOf(
                "Neiman Marcus",
                "Infostealer Log (HudsonRock • 2025-11-12 • Windows 10)",
                "Infostealer Log (HudsonRock • 2023-05-05 • Windows 10 Pro)"
            ),
            EmailScanner.distinctBreaches(names)
        )
    }

    @Test
    fun rejectsDatesAndShortNumbers() {
        assertTrue(BreachExposureExtractor.phoneNumbersIn("2021-06-24, 1234 records, 99.9%").isEmpty())
    }
}
