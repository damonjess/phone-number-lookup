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

    @Test
    fun parsesProxyNovaCombLinesAndRejectsDomainSuffixMatches() {
        val combJson = """
            {
              "count": 4,
              "lines": [
                "user@example.com:MySecretPass123",
                "USER@example.com;5f4dcc3b5aa765d61d8327deb882cf99",
                "user@example.com.br:WrongDomainPass",
                "other_user@example.com:WrongPrefixPass"
              ]
            }
        """.trimIndent()

        val result = EmailScanner.parseProxyNovaComb("user@example.com", combJson)

        assertEquals(2, result.credentials.size)
        assertEquals("MySecretPass123", result.credentials[0].password)
        assertEquals("Plaintext", result.credentials[0].format)
        assertEquals("5f4dcc3b5aa765d61d8327deb882cf99", result.credentials[1].password)
        assertEquals("Hash (MD5)", result.credentials[1].format)
        assertEquals(
            listOf("COMB Historical Credential Compilation (2 credentials extracted)"),
            result.findings
        )
    }

    @Test
    fun extractsCredentialsFromPastebinSearchSnippets() {
        val psbdmpJson = """
            {
              "data": [
                {
                  "id": "AbCdEf12",
                  "text": "combo dump\nuser@example.com:Summer2024!\nanother@domain.org:test"
                },
                {
                  "id": "XyZ98765"
                }
              ]
            }
        """.trimIndent()

        val parsed = EmailScanner.parsePastebinSearch("user@example.com", psbdmpJson)

        assertEquals(1, parsed.credentials.size)
        assertEquals("Summer2024!", parsed.credentials[0].password)
        assertEquals("Pastebin Dump (AbCdEf12)", parsed.credentials[0].source)
        assertEquals(listOf("XyZ98765"), parsed.pasteIdsToInspect)
    }

    @Test
    fun parsesXposedOrNotPasswordMetricsAndLeakCheckPublicFields() {
        val xonBody = """
            {
              "BreachMetrics": {
                "passwords_strength": [
                  {"PlainText": 2, "EasyToCrack": 1, "StrongHash": 3, "Unknown": 0}
                ]
              },
              "ExposedBreaches": {
                "breaches_details": [
                  {"breach": "Zynga", "password_risk": "easytocrack"},
                  {"breach": "Collection1", "password_risk": "plaintext"}
                ]
              }
            }
        """.trimIndent()
        val leakCheckBody = """
            {
              "success": true,
              "fields": ["password", "username", "ip"],
              "sources": [{"name": "Evony.com", "date": "2016-07"}]
            }
        """.trimIndent()

        val metrics = EmailScanner.parseXposedOrNotPasswordMetrics(xonBody)
        val leakCheck = EmailScanner.parseLeakCheckPublic(leakCheckBody)

        assertEquals(2, metrics.plainTextCount)
        assertEquals(1, metrics.easyToCrackCount)
        assertEquals(3, metrics.strongHashCount)
        assertEquals("Easy-to-Crack", metrics.perBreachRisk["Zynga"])
        assertEquals("PlainText", metrics.perBreachRisk["Collection1"])
        assertEquals(listOf("password", "username", "ip"), leakCheck.exposedFields)
        assertEquals(listOf("Evony.com (2016-07)"), leakCheck.sources)
    }

    @Test
    fun extractsPhonesAndAddressesScopedToTargetEmailInPastebinDumps() {
        val psbdmpJson = """
            {
              "data": [
                {
                  "id": "DumpAddr01",
                  "text": "{\"email\":\"stranger@other.com\",\"phone\":\"+447911000000\",\"address\":\"99 Wrong Street, Manchester\"}\n{\"email\":\"user@example.com\",\"password\":\"Pass99!\",\"phone\":\"+44 7700 900456\",\"address\":\"221B Baker Street\",\"city\":\"London\",\"postcode\":\"NW1 6XE\"}"
                }
              ]
            }
        """.trimIndent()

        val parsed = EmailScanner.parsePastebinSearch("user@example.com", psbdmpJson)

        assertEquals(1, parsed.phones.size)
        assertTrue(parsed.phones[0].value.contains("7700"))
        assertTrue(parsed.addresses.any { it.value.contains("221B Baker Street") && it.value.contains("NW1 6XE") })
        assertTrue(parsed.addresses.none { it.value.contains("99 Wrong Street") })
    }

    @Test
    fun parsesRdapVcardPhoneAndAddressForCustomDomain() {
        val rdapJson = """
            {
              "entities": [
                {
                  "roles": ["registrant"],
                  "vcardArray": [
                    "vcard",
                    [
                      ["fn", {}, "text", "Alice Example"],
                      ["tel", {"type": "voice"}, "uri", "tel:+44.2079460999"],
                      ["adr", {"label": "10 High Street\nLondon\nSW1A 2AA\nUK"}, "text", ["", "", "10 High Street", "London", "", "SW1A 2AA", "UK"]]
                    ]
                  ]
                }
              ]
            }
        """.trimIndent()

        val info = EmailAttributionEngine.parseRdapContacts(rdapJson)

        assertEquals(listOf("Alice Example"), info?.names)
        assertEquals(listOf("+44.2079460999"), info?.phones)
        assertEquals(listOf("10 High Street, London, SW1A 2AA, UK"), info?.addresses)
    }

    @Test
    fun unmasksHudsonRockRedactedSamplesWhenPlaintextCandidateMatchesMask() {
        val hudsonCred = LeakedCredential(
            email = "user86@gmail.com",
            password = "J********&",
            source = "HudsonRock Cavalier (2021-06-24)"
        )
        val handleCombJson = """
            {
              "count": 2,
              "lines": [
                "user86@yahoo.com:Jupiter86&",
                "someoneelse@gmail.com:WrongPass1!"
              ]
            }
        """.trimIndent()

        val handleComb = EmailScanner.parseProxyNovaHandleComb("user86@gmail.com", "user86", handleCombJson)
        val resolved = EmailScanner.resolveAndUnmaskCredentials(
            credentials = listOf(hudsonCred),
            candidatePool = handleComb.allHandleCredentials
        )

        assertEquals(1, resolved.size)
        assertEquals("Jupiter86&", resolved[0].password)
        assertEquals("Plaintext", resolved[0].format)
        assertEquals(false, resolved[0].isMasked)
    }

    @Test
    fun parsesMicrosoftAndAdobePassiveRecoveryPhonesAndUnmasksWhenFullNumberMatches() {
        val msJson = """
            {
              "Username": "user@gmail.com",
              "Credentials": {
                "HasPhone": 1,
                "OtcLoginEligibleProofs": [
                  {"type": 1, "display": "user@gmail.com"},
                  {"type": 3, "clearDigits": "58", "ctryISO": "UK", "display": "*********58"}
                ]
              }
            }
        """.trimIndent()
        val adobeJson = """
            {
              "securityPhoneNumber": "*******99",
              "primaryPhoneNumber": null
            }
        """.trimIndent()

        val msPhones = EmailAttributionEngine.parseMicrosoftCredentialTypePhones(msJson)
        val adobePhones = EmailAttributionEngine.parseAdobeChallengesPhones(adobeJson)

        assertEquals(1, msPhones.size)
        assertEquals("+44 *********58", msPhones[0].value)
        assertEquals("Microsoft Account Recovery (UK)", msPhones[0].source)
        assertEquals(1, adobePhones.size)
        assertEquals("*******99", adobePhones[0].value)

        val unmasked = EmailAttributionEngine.resolveAndUnmaskPhones(
            msPhones + AttributedValue("+44 7700 900058", "Public Directory")
        )
        assertTrue(unmasked.any { it.value == "+44 7700 900058" && it.source.contains("Unmasked") })
    }
}
