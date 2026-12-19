package com.example.phone_number_lookup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the email scanner fixes: validation, bad passwords, JSON nulls, dedupe. */
class EmailScannerImprovementsTest {

    @Test
    fun validatesEmailAddressesBeforeNetworkCalls() {
        assertTrue(EmailScanner.isValidEmailAddress("user@example.com"))
        assertTrue(EmailScanner.isValidEmailAddress("First.Last+tag@sub.example.co.uk"))
        assertFalse(EmailScanner.isValidEmailAddress("user@"))
        assertFalse(EmailScanner.isValidEmailAddress("@example.com"))
        assertFalse(EmailScanner.isValidEmailAddress("user@localhost"))
        assertFalse(EmailScanner.isValidEmailAddress("us er@example.com"))
        assertFalse(EmailScanner.isValidEmailAddress("user@@example.com"))

        val report = runBlocking { EmailScanner.check("user@localhost") }
        assertEquals("Enter a valid email address", report.error)
        assertFalse(report.breached)
    }

    @Test
    fun domainScannerRejectsInvalidAddress() {
        val report = runBlocking { EmailDomainScanner.check("not-an-email") }
        assertEquals("Enter a valid email address", report.error)
        assertFalse(report.checked)
    }

    @Test
    fun dropsUndecodableCombPasswords() {
        val combJson = """
            {
              "count": 3,
              "lines": [
                "user@example.com:GoodPass1",
                "user@example.com:bad\uFFFDpass",
                "user@example.com:has\u0007bell"
              ]
            }
        """.trimIndent()

        val result = EmailScanner.parseProxyNovaComb("user@example.com", combJson)

        assertEquals(1, result.credentials.size)
        assertEquals("GoodPass1", result.credentials[0].password)
        assertEquals(listOf("COMB Historical Credential Compilation (1 credential extracted)"), result.findings)
    }

    @Test
    fun dropsUndecodablePasswordsFromTextExtraction() {
        val creds = EmailScanner.extractCredentialsFromText(
            "user@example.com",
            "user@example.com:okpass\nuser@example.com:bro\uFFFDken\nuser@example.com:bad\uFFFEchar",
            "Test Source"
        )

        assertEquals(1, creds.size)
        assertEquals("okpass", creds[0].password)
        assertFalse(EmailScanner.resolveAndUnmaskCredentials(creds).any { it.password.contains('\uFFFD') })
        assertTrue(EmailScanner.isGarbagePassword("bad\uFFFEchar"))
        assertTrue(EmailScanner.isGarbagePassword("bad\uE000char"))
        assertFalse(EmailScanner.isGarbagePassword("GoodPassword123!"))
        assertFalse(EmailScanner.isGarbagePassword("P\u00E4ssw\u00F6rt\uD83D\uDE00"))
    }

    @Test
    fun mergesLeakCheckDomainSpellingIntoXposedName() {
        val names = listOf(
            "Adobe",
            "Adobe.com (2013-10)",
            "Last.fm",
            "Last.fm (2012-07)",
            "Tout.com (2014-09)",
            "Infostealer Log (HudsonRock • 2025-01-01 • Windows 10)",
            "Infostealer Log (HudsonRock • 2024-01-01 • Windows 10)"
        )

        assertEquals(
            listOf(
                "Adobe",
                "Last.fm",
                "Tout.com (2014-09)",
                "Infostealer Log (HudsonRock • 2025-01-01 • Windows 10)",
                "Infostealer Log (HudsonRock • 2024-01-01 • Windows 10)"
            ),
            EmailScanner.distinctBreaches(names)
        )
    }

    @Test
    fun hudsonRockNullFieldsStayNull() {
        val body = """
            {
              "total_corporate_services": 2,
              "total_user_services": 3,
              "stealers": [
                {
                  "date_compromised": null,
                  "operating_system": null,
                  "computer_name": null,
                  "ip": null,
                  "malware_path": null,
                  "stealer_family": null,
                  "antiviruses": [null, "Kaspersky"],
                  "top_passwords": [null, "H******3"]
                }
              ]
            }
        """.trimIndent()

        val parsed = EmailScanner.parseHudsonRockStealers("user@example.com", body)

        assertEquals(1, parsed.records.size)
        val record = parsed.records[0]
        assertEquals("unknown date", record.date)
        assertNull(record.operatingSystem)
        assertNull(record.computerName)
        assertNull(record.ip)
        assertNull(record.malware)
        assertNull(record.family)
        assertEquals("Kaspersky", record.antivirus)
        assertEquals(listOf("Infostealer Log (HudsonRock • unknown date)"), parsed.findings)
        assertEquals(1, parsed.credentials.size)
        assertEquals("H******3", parsed.credentials[0].password)
        assertTrue(parsed.credentials[0].isMasked)
        assertEquals(2, parsed.corporateServices)
        assertEquals(3, parsed.userServices)
    }

    @Test
    fun leakCheckNullSourceFieldsAreSkipped() {
        val body = """
            {
              "success": true,
              "fields": ["password", null],
              "sources": [
                {"name": "Evony.com", "date": null},
                {"name": null, "date": "2020-01"},
                {"name": "Adobe.com", "date": "2013-10"}
              ]
            }
        """.trimIndent()

        val parsed = EmailScanner.parseLeakCheckPublic(body)

        assertEquals(listOf("password"), parsed.exposedFields)
        assertEquals(listOf("Evony.com", "Adobe.com (2013-10)"), parsed.sources)
    }

    @Test
    fun curatedEmailChecksIncludeAdditionalVerifiedSignupEndpoints() {
        val probes = CuratedEmailChecks.PROBES
        val addedNames = setOf("Canva", "MyFitnessPal", "Wix", "Hugging Face")
        val addedProbes = probes.filter { it.name in addedNames }

        assertEquals(addedNames, addedProbes.map { it.name }.toSet())
        assertEquals(addedNames.size, addedProbes.size)
        assertTrue(addedProbes.all { it.source == OsintDatasets.SRC_CURATED })
        assertEquals(addedNames.size, addedProbes.map { it.urlTemplate }.toSet().size)
        assertTrue(addedProbes.all { it.urlTemplate.startsWith("https://") })
        assertTrue(addedProbes.all {
            it.foundStrings.isNotEmpty() && (it.missingStrings.isNotEmpty() || it.missingCodes.isNotEmpty())
        })
    }

    @Test
    fun sharedHttpCodesUseSiteMarkersForAddedEmailChecks() {
        val fixtures = listOf(
            Triple("Canva", "{\"B\":{\"A?\":\"A\"}}", "{\"B\":{\"A?\":\"B\",\"A\":true}}"),
            Triple("MyFitnessPal", "{\"emailExists\":true}", "{\"emailExists\":false}"),
            Triple("Hugging Face", "{\"error\":\"A user with this email address already exists.\"}", "{\"success\":\"This email address is available.\"}")
        )
        val email = "person@example.com"

        fixtures.forEach { (siteName, registeredBody, availableBody) ->
            val probe = CuratedEmailChecks.PROBES.single { it.name == siteName }
            val registered = OsintDatasets.classifyProbeResponse(
                probe = probe,
                account = email,
                target = email,
                requestUrl = probe.urlTemplate,
                profileUrl = probe.profileTemplate,
                response = HttpResponse(200, registeredBody, probe.urlTemplate)
            )
            val available = OsintDatasets.classifyProbeResponse(
                probe = probe,
                account = email,
                target = email,
                requestUrl = probe.urlTemplate,
                profileUrl = probe.profileTemplate,
                response = HttpResponse(200, availableBody, probe.urlTemplate)
            )

            assertEquals("$siteName should detect a registered response", ProbeVerdict.FOUND, registered.verdict)
            assertEquals("$siteName should detect an available response", ProbeVerdict.NOT_FOUND, available.verdict)
        }
    }

    @Test
    fun wixUsesResponseCodesForRegisteredAndAvailableAccounts() {
        val probe = CuratedEmailChecks.PROBES.single { it.name == "Wix" }
        val email = "person@example.com"
        val registered = OsintDatasets.classifyProbeResponse(
            probe = probe,
            account = email,
            target = email,
            requestUrl = probe.urlTemplate,
            profileUrl = probe.profileTemplate,
            response = HttpResponse(200, "{\"accountsData\":[{\"accountId\":\"id-1\"}]}", probe.urlTemplate)
        )
        val available = OsintDatasets.classifyProbeResponse(
            probe = probe,
            account = email,
            target = email,
            requestUrl = probe.urlTemplate,
            profileUrl = probe.profileTemplate,
            response = HttpResponse(404, "Not found", probe.urlTemplate)
        )

        assertEquals(ProbeVerdict.FOUND, registered.verdict)
        assertEquals(ProbeVerdict.NOT_FOUND, available.verdict)
    }

    @Test
    fun siteKeyCollapsesNativeAndHoleheSpellings() {
        assertEquals("twitter", EmailRegistrationScanner.siteKey("Twitter / X"))
        assertEquals("twitter", EmailRegistrationScanner.siteKey("twitter"))
        assertEquals("github", EmailRegistrationScanner.siteKey("GitHub"))
        assertEquals("github", EmailRegistrationScanner.siteKey("github"))
        assertEquals("spotify", EmailRegistrationScanner.siteKey("Spotify"))
        assertEquals("spotify", EmailRegistrationScanner.siteKey("spotify"))
        assertEquals("wordpress", EmailRegistrationScanner.siteKey("WordPress.com"))
        assertEquals("wordpress", EmailRegistrationScanner.siteKey("wordpress"))
        assertEquals("protonmail", EmailRegistrationScanner.siteKey("ProtonMail Keyserver"))
        assertEquals("protonmail", EmailRegistrationScanner.siteKey("protonmail"))
    }
}
