package com.example.phone_number_lookup

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeEnrichmentTest {

    @Test
    fun orelysParseExtractsBreachesAndDataTypes() {
        val body = """
            {"found":true,"count":1,"hidden":0,"breaches":[
              {"id":"b1","name":"ExampleBreach","breach_date":"2020-01-01","added_date":"2020-02-01",
               "records":1234,"data_types":["Email addresses","Passwords"],"found_types":["Email addresses"],
               "summary":"Test dump","sensitive":false,"unverified":false}
            ]}
        """.trimIndent()
        val report = OrelysBreachChecker.parse(body)
        assertNotNull(report)
        assertTrue(report!!.found)
        assertEquals(1, report.breaches.size)
        assertEquals("ExampleBreach", report.breaches[0].name)
        assertEquals("2020-01-01", report.breaches[0].breachDate)
        assertEquals(1234L, report.breaches[0].records)
        assertEquals(listOf("Email addresses", "Passwords"), report.breaches[0].dataTypes)
        assertNull(OrelysBreachChecker.parse("{}"))
    }

    @Test
    fun disifyParseReadsFlags() {
        val body = """
            {"format":true,"disposable":true,"dns":false,"role":true,"free":false,"confidence":90,
             "signals":["disposable domain"],"mx_info":["mx.example.test"]}
        """.trimIndent()
        val report = DisifyChecker.parse(body)
        assertNotNull(report)
        assertTrue(report!!.disposable)
        assertFalse(report.dns)
        assertTrue(report.role)
        assertFalse(report.freeProvider)
        assertEquals(90, report.confidence)
        assertEquals(listOf("disposable domain"), report.signals)
        assertNull(DisifyChecker.parse("not json"))
    }

    @Test
    fun hudsonRockParseReadsStealerRecords() {
        val body = """
            {"stealers":[
              {"date_compromised":"2024-05-06T10:00:00Z","stealer_family":"RedLine","operating_system":"Windows 10",
               "ip":"203.0.113.5","computer_name":"DESKTOP-1","top_passwords":["hunter2","qwerty"],
               "total_corporate_services":2,"total_user_services":5,"antiviruses":["Windows Defender"]}
            ]}
        """.trimIndent()
        val hits = HudsonRockUsername.parse(body)
        assertEquals(1, hits.size)
        assertEquals("2024-05-06", hits[0].dateCompromised)
        assertEquals("RedLine", hits[0].stealerFamily)
        assertEquals("203.0.113.5", hits[0].ip)
        assertEquals(2, hits[0].corporateServices)
        assertEquals(listOf("hunter2", "qwerty"), hits[0].topPasswords)
    }

    @Test
    fun mnemonicPassiveDnsParseReadsRecords() {
        val body = """
            {"responseCode":200,"data":[
              {"query":"example.com","answer":"93.184.216.34","rrtype":"A","times":12,
               "firstSeenTimestamp":1577836800000,"lastSeenTimestamp":1609459200000}
            ]}
        """.trimIndent()
        val records = MnemonicPassiveDns.parse(body)
        assertEquals(1, records.size)
        assertEquals("example.com", records[0].query)
        assertEquals("93.184.216.34", records[0].answer)
        assertEquals("A", records[0].rrType)
        assertEquals(12, records[0].times)
        assertEquals("2020-01-01", records[0].firstSeen)
        assertEquals("2021-01-01", records[0].lastSeen)
        assertTrue(MnemonicPassiveDns.parse("""{"responseCode":429}""").isEmpty())
    }

    @Test
    fun usComplaintsParseFtcAndFcc() {
        val ftc = """
            {"complaints":{"total":42,"robocalls":17,"first_seen":"2019-03-01","last_seen":"2024-11-12",
             "states_reporting":9,"top_subjects":[{"subject":"Unwanted calls","complaints":30}]}}
        """.trimIndent()
        val parsedFtc = UsPhoneComplaints.parseFtc(ftc)
        assertNotNull(parsedFtc)
        assertEquals(42, parsedFtc!!.total)
        assertEquals(17, parsedFtc.robocalls)
        assertEquals("2019-03-01", parsedFtc.firstSeen)
        assertEquals(9, parsedFtc.statesReporting)
        assertEquals("Unwanted calls", parsedFtc.topSubjects[0].label)

        val fcc = """
            [{"issue":"Unwanted Calls","issue_date":"2023-01-05T00:00:00.000"},
             {"issue":"Unwanted Calls","issue_date":"2024-06-01T00:00:00.000"},
             {"issue":"Spoofing","issue_date":"2022-02-02T00:00:00.000"}]
        """.trimIndent()
        val parsedFcc = UsPhoneComplaints.parseFccRows(5, fcc)
        assertNotNull(parsedFcc)
        assertEquals(5, parsedFcc!!.total)
        assertNull(parsedFcc.firstSeen)
        val completeFcc = UsPhoneComplaints.parseFccRows(3, fcc)
        assertEquals("2022-02-02", completeFcc!!.firstSeen)
        assertEquals("Unwanted Calls", parsedFcc.topIssues[0].label)
        assertEquals(2, parsedFcc.topIssues[0].count)
        assertEquals("2024-06-01", parsedFcc.lastSeen)
    }

    @Test
    fun ofcomNumberHelpersAndCsvParsing() {
        assertEquals("7911123456", OfcomNumberingData.nationalDigits("+44 7911 123456"))
        assertEquals("7911123456", OfcomNumberingData.nationalDigits("07911 123456"))
        assertEquals("2079460958", OfcomNumberingData.nationalDigits("+442079460958"))
        assertNull(OfcomNumberingData.nationalDigits("12345"))

        assertEquals("s7.csv", OfcomNumberingData.fileFor("7911123456"))
        assertEquals("sabcde14.csv", OfcomNumberingData.fileFor("1410001234"))
        assertEquals("sabcde11_12.csv", OfcomNumberingData.fileFor("1134960000"))
        assertEquals("sabcde19.csv", OfcomNumberingData.fileFor("1900123456"))
        assertEquals("sabcde17.csv", OfcomNumberingData.fileFor("1730123456"))

        val csv = """
            NMS,Status,Provider,Type,Allocation Date,Notes
            "7911 0","Allocated","Telefonica UK Limited","Mobile","2010-01-01","Reserved for drama"
        """.trimIndent()
        val rows = OfcomNumberingData.parse(csv, "s7.csv", "https://example.test/s7.csv")
        val block = rows["79110"]
        assertNotNull(block)
        assertTrue(block!!.isAllocated)
        assertEquals("7911 0", block.block)
        assertEquals("Telefonica UK Limited", block.provider)
        assertEquals("2010-01-01", block.allocationDate)
    }

    @Test
    fun sanctionsMatchingAndCsvRows() {
        assertEquals("Exact name match", SanctionsScreener.matchesName("John Smith", "John Smith"))
        assertNull(SanctionsScreener.matchesName("John Smith", "Jane Doe"))
        assertEquals(
            "Exact alias match",
            SanctionsScreener.matchesName("Ivan Petrov", "Vanya Petrov", listOf("Ivan Petrov"))
        )
        assertEquals(
            "All name tokens match",
            SanctionsScreener.matchesName("Petrov Ivan", "Ivan Aleksandrovich Petrov")
        )
        assertEquals("All name tokens match", SanctionsScreener.matchesName("John Smith", "John Smith Jr"))

        val rows = SanctionsScreener.parseCsvRows("id,name,aliases\n1,\"Doe, John\",\"Johnny;J. Doe\"\n2,\"Multi\nLine\",\"\"\n")
            .toList()
        assertEquals(3, rows.size)
        assertEquals(listOf("id", "name", "aliases"), rows[0])
        assertEquals("Doe, John", rows[1][1])
        assertEquals("Multi\nLine", rows[2][1])
    }

    @Test
    fun websiteChecksParsers() {
        val obs = WebsiteInspector.parseObservatory(
            """{"grade":"A+","score":105,"tests_passed":10,"tests_failed":0,"scanned_at":"2024-01-02T00:00:00Z","details_url":"https://example.test"}"""
        )
        assertNotNull(obs)
        assertEquals("A+", obs!!.grade)
        assertEquals(105, obs.score)
        assertNull(WebsiteInspector.parseObservatory("""{"error":"invalid host"}"""))

        val robots = WebsiteInspector.parseRobots(
            "User-agent: *\nDisallow: /private\nDisallow: /tmp\nAllow: /\nSitemap: https://example.test/sitemap.xml\n"
        )
        assertTrue(robots.present)
        assertEquals(2, robots.disallowCount)
        assertEquals(1, robots.allowCount)
        assertEquals(listOf("https://example.test/sitemap.xml"), robots.sitemaps)

        val security = WebsiteInspector.parseSecurityTxt(
            "Contact: mailto:security@example.test\nPolicy: https://example.test/policy\nExpires: 2025-01-01T00:00:00Z\n"
        )
        assertTrue(security.present)
        assertEquals(listOf("mailto:security@example.test"), security.contacts)
        assertEquals("https://example.test/policy", security.policy)
        assertFalse(WebsiteInspector.parseSecurityTxt("# empty").present)
    }

    @Test
    fun gitHubExtractorsReadNewFields() {
        val social = JSONArray("""[{"provider":"linkedin","url":"https://linkedin.com/in/example"}]""")
        assertEquals(listOf("linkedin: https://linkedin.com/in/example"), GitHubOsint.extractSocialAccounts(social))

        val signing = JSONArray("""[{"key":"ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITestKeyMaterial","title":"Work key"}]""")
        assertEquals("linkedin: https://linkedin.com/in/example", GitHubOsint.extractSocialAccounts(social).first())
        val signingOut = GitHubOsint.extractSshSigningKeys(signing)
        assertEquals(1, signingOut.size)
        assertTrue(signingOut[0].contains("Work key"))

        val orgs = JSONArray("""[{"login":"acme"},{"login":"example-org"}]""")
        assertEquals(listOf("acme", "example-org"), GitHubOsint.extractOrgs(orgs))

        val repos = JSONArray(
            """[{"full_name":"example/repo","description":"Demo","html_url":"https://github.com/example/repo","language":"Kotlin","stargazers_count":7,"forks_count":2}]"""
        )
        val parsedRepos = GitHubOsint.extractRepos(repos)
        assertEquals(1, parsedRepos.size)
        assertEquals("example/repo", parsedRepos[0].fullName)
        assertEquals(7, parsedRepos[0].stars)
        assertEquals(2, parsedRepos[0].forks)

        val events = JSONArray(
            """[{"type":"PushEvent","repo":{"name":"example/repo"},"created_at":"2024-03-04T12:00:00Z"}]"""
        )
        assertEquals(listOf("Push · example/repo (2024-03-04)"), GitHubOsint.extractRecentActivity(events))
    }
}
