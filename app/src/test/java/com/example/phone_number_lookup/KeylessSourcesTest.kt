package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeylessSourcesTest {

    @Test
    fun whoCallsParsesVerdictAndCounts() {
        val body = """
            {"number":{"e164":"+14155550100","type":"landline","country":"US","region":"California","original_carrier":"AT&T"},
             "verdict":{"code":"spam","tone":"danger","label":"Likely spam"},
             "evidence":{"strength":2,"label":"likely","verified":true,"sources":["FTC complaints",{"name":"Community reviews"}]},
             "summary":"Number has spam reports.","trust_score":22,"trust_level":"low",
             "license":"CC BY 4.0 for non-commercial use; commercial use requires a Pro or Business API plan",
             "url":"https://whocalls.app/us/14155550100",
             "stats":{"reviews":14,"reports_30d":5}}
        """.trimIndent()
        val report = WhoCallsApp.parse("+14155550100", body)
        assertNotNull(report)
        assertEquals("Likely spam", report!!.verdictLabel)
        assertEquals("landline", report.numberType)
        assertEquals("California", report.region)
        assertEquals("AT&T", report.originalCarrier)
        assertEquals(22, report.trustScore)
        assertEquals(14, report.reviews)
        assertEquals(5, report.reports30d)
        assertEquals(listOf("FTC complaints", "Community reviews"), report.evidenceSources)
        assertTrue(report.hasReports)
        assertEquals("https://whocalls.app/us/14155550100", report.profileUrl)
        assertTrue(report.license!!.contains("CC BY 4.0"))
        assertEquals(
            "https://whocalls.app/",
            WhoCallsApp.parse("+14155550100", """{"number":{"e164":"+14155550100"},"verdict":{"label":"No reports yet"}}""")!!.profileUrl
        )
        assertNull(WhoCallsApp.parse("+14155550100", "not json"))
    }

    @Test
    fun shadyCallParsesComplaints() {
        val body = """
            {"number":"2125550123","international":"+12125550123","typeLabel":"US phone number","location":"New York",
             "verdict":"spam","verdictLabel":"Likely spam","score":72,"complaints":9,"ftcComplaints":4,"fccComplaints":2,
             "robocallComplaints":1,"topSubject":"Debt relief","lastComplaint":"2026-11-02T10:00:00Z","reports":3,
             "callerNames":["Example Co",{"name":"Other Co"}],"url":"https://shadycall.com/number/2125550123",
             "attribution":"Data from ShadyCall (shadycall.com)"}
        """.trimIndent()
        val report = ShadyCall.parse(body)
        assertNotNull(report)
        assertEquals("Likely spam", report!!.verdictLabel)
        assertEquals(72, report.score)
        assertEquals(9, report.complaints)
        assertEquals(4, report.ftcComplaints)
        assertEquals("2026-11-02", report.lastComplaint)
        assertEquals(listOf("Example Co", "Other Co"), report.callerNames)
        assertEquals("https://shadycall.com/number/2125550123", report.url)
        assertTrue(report.attribution!!.contains("ShadyCall"))
        assertTrue(report.hasReports)
        assertNull(ShadyCall.parse("{}"))
    }

    @Test
    fun nanpaParsesCsvRows() {
        val body = "File Date,12/18/2026\r\n" +
            "NPA_ID,type_of_code,ASSIGNABLE,EXPLANATION,RESERVED,ASSIGNED,ASSIGNMENT_DT,USE,LOCATION,COUNTRY,IN_SERVICE,IN_SERVICE_DT,STATUS,PLANNING_LETTERS,NOTES,OVERLAY,OVERLAY_COMPLEX,PARENT_NPA_ID,SERVICE,TIME_ZONE,AREA_SERVED\r\n" +
            "212,General Purpose Code,Yes,,No,Yes,01-Jan-1947,G,NY,US,Y,01-Jan-1947,,,\"New York City, overlay notes\",Yes,No,,\"New York\",America/New_York,New York City\r\n" +
            "201,General Purpose Code,Yes,,No,Yes,01-Jan-1947,G,NJ,US,Y,01-Jan-1947,,,,,,,,America/New_York,New Jersey\r\n"
        val rows = NanpaNumberingData.parse(body)
        assertEquals(2, rows.size)
        val npa = rows["212"]
        assertNotNull(npa)
        assertEquals("General Purpose Code", npa!!.typeOfCode)
        assertEquals("NY", npa.location)
        assertEquals("US", npa.country)
        assertEquals("G", npa.use)
        assertEquals("New York City, overlay notes", npa.notes)
        assertEquals("Yes", npa.overlay)
        assertTrue(npa.summaryLabel().contains("NY"))
        assertEquals(
            "DOMINICAN REPUBLIC",
            NanpaAreaCode(npa = "809", location = "DOMINICAN REPUBLIC", country = "DOMINICAN REPUBLIC").summaryLabel()
        )
        assertTrue(NanpaNumberingData.parse("no header here").isEmpty())
    }

    @Test
    fun kickboxAndDebounceDisposableParsers() {
        assertEquals(true, KickboxOpen.parse("""{"disposable":true}"""))
        assertEquals(false, KickboxOpen.parse("""{"disposable":false}"""))
        assertEquals(true, DebounceDisposable.parse("""{"disposable":"true"}"""))
        assertEquals(false, DebounceDisposable.parse("""{"disposable":"false"}"""))
        assertNull(KickboxOpen.parse("""{"error":"missing"}"""))
        assertNull(DebounceDisposable.parse("not json"))
    }

    @Test
    fun greyNoiseCommunityParsers() {
        val noisy = GreyNoiseCommunity.parse(
            "71.6.199.23",
            """{"ip":"71.6.199.23","noise":true,"riot":false,"classification":"benign","name":"Shodan.io","link":"https://viz.greynoise.io/ip/71.6.199.23","last_seen":"2026-12-19","message":"Success"}"""
        )
        assertNotNull(noisy)
        assertTrue(noisy!!.noise)
        assertEquals("benign", noisy.classification)
        assertEquals("Shodan.io", noisy.name)
        assertTrue(noisy.hasData)

        val quiet = GreyNoiseCommunity.parse(
            "8.8.8.8",
            """{"ip":"8.8.8.8","noise":false,"riot":false,"message":"IP not observed scanning the internet."}"""
        )
        assertNotNull(quiet)
        assertFalse(quiet!!.hasData)
        assertEquals("IP not observed scanning the internet.", quiet.message)
        assertNull(GreyNoiseCommunity.parse("1.1.1.1", """{"message":"IP not found"}"""))
    }

    @Test
    fun hackerTargetParsers() {
        val reverse = HackerTarget.parseReverseIp("a.example.com\nb.example.com\n\nbad line\nc.example.com\n")
        assertTrue(reverse.answered)
        assertNull(reverse.error)
        assertEquals(listOf("a.example.com", "b.example.com", "c.example.com"), reverse.items)

        val quota = HackerTarget.parseReverseIp("API count exceeded - Increase Quota with Membership")
        assertFalse(quota.answered)
        assertTrue(quota.items.isEmpty())
        assertNotNull(quota.error)
        assertTrue(quota.error!!.contains("Quota") || quota.error!!.contains("quota"))

        val hostCall = HackerTarget.parseHostSearch("example.com,93.184.216.34\nwww.example.com,93.184.216.34\n")
        assertTrue(hostCall.answered)
        assertNull(hostCall.error)
        assertEquals(2, hostCall.items.size)
        assertEquals("www.example.com", hostCall.items[1].host)
        assertEquals("93.184.216.34", hostCall.items[1].ip)

        // A quota error on reverse IP with an answered host search is a partial success, not "no hosts".
        val partial = HackerTargetSummary(
            reverseIpError = quota.error,
            reverseIpAnswered = false,
            hostSearch = hostCall.items,
            hostSearchAnswered = true
        )
        assertTrue(partial.anyAnswered)
        assertTrue(partial.hasData)
        assertTrue(partial.wasAttempted)
        val failed = HackerTargetSummary(reverseIpError = "quota", hostSearchError = "quota")
        assertFalse(failed.anyAnswered)
        assertFalse(failed.hasData)
        assertTrue(failed.wasAttempted)
    }

    @Test
    fun ianaRdapBootstrapAndResponse() {
        val bootstrap = """
            {"services":[
              [["0.0.0.0/0"],["https://rdap.example.net/"]],
              [["8.8.8.0/24","8.8.0.0/16"],["https://rdap.arin.net/registry/"]]
            ]}
        """.trimIndent()
        assertEquals("https://rdap.arin.net/registry/", IanaRdap.rdapBaseFor("8.8.8.8", bootstrap))
        assertEquals("https://rdap.example.net/", IanaRdap.rdapBaseFor("1.1.1.1", bootstrap))
        assertNull(IanaRdap.rdapBaseFor("8.8.8.8", """{"services":[]}"""))

        val body = """
            {"handle":"NET-8-8-8-0-1","name":"GOGL","country":"US","startAddress":"8.8.8.0","endAddress":"8.8.8.255",
             "ipVersion":"v4","events":[{"eventAction":"last changed","eventDate":"2026-08-19T14:34:18-04:00"},
             {"eventAction":"registration","eventDate":"2015-11-06T15:36:35-05:00"}],
             "entities":[{"vcardArray":["vcard",[["version",{},"text","4.0"],["fn",{},"text","Google LLC"],["email",{},"text","abuse@example.test"]]]}],
             "links":[{"rel":"self","href":"https://rdap.arin.net/registry/ip/8.8.8.8"}]}
        """.trimIndent()
        val owner = IanaRdap.parse("8.8.8.8", body)
        assertNotNull(owner)
        assertEquals("GOGL", owner!!.name)
        assertEquals("US", owner.country)
        assertEquals("8.8.8.0", owner.startAddress)
        assertEquals("8.8.8.255", owner.endAddress)
        assertEquals(listOf("Google LLC", "abuse@example.test"), owner.orgNames + owner.contactEmails)
        assertEquals("2015-11-06", owner.registered)
        assertEquals("2026-08-19", owner.lastChanged)
        assertTrue(owner.hasData)
    }

    @Test
    fun interpolNoticeParsingFiltersByName() {
        val body = """
            {"total":1,"_embedded":{"notices":[{
              "date_of_birth":"1979/12/03","nationalities":["BG"],"entity_id":"2006/10986",
              "forename":"VENETA ATANASOVA","name":"DIMITROVA",
              "_links":{"self":{"href":"https://ws-public.interpol.int/notices/v1/red/2006-10986"}}
            },{
              "date_of_birth":"1980/01/01","nationalities":["FR"],"entity_id":"2007/1",
              "forename":"JEAN","name":"MARTIN",
              "_links":{"self":{"href":"https://ws-public.interpol.int/notices/v1/red/2007-1"}}
            }]}}
        """.trimIndent()
        // A middle name in the query must not drop a notice that matches two other words.
        val report = InterpolNotices.parse(body, query = "Veneta Maria Dimitrova")
        assertNotNull(report)
        assertEquals(1, report!!.notices.size)
        assertEquals("VENETA ATANASOVA DIMITROVA", report.notices[0].fullName)
        assertEquals("1979/12/03", report.notices[0].dateOfBirth)
        assertEquals(listOf("BG"), report.notices[0].nationalities)
        assertTrue(report.notices[0].url.endsWith("/2006-10986"))
        assertEquals(1, report.noticeTotal)

        val noMatch = InterpolNotices.parse(body, query = "Alice Example")
        assertNotNull(noMatch)
        assertTrue(noMatch!!.notices.isEmpty())
        assertTrue(InterpolNotices.parse("""{"total":0}""")!!.notices.isEmpty())
    }

    @Test
    fun landRegistryPostcodeQueryAndParser() {
        assertEquals("M14 5QL", LandRegistryPricePaid.normalizePostcode("m145ql"))
        assertEquals("SW1A 1AA", LandRegistryPricePaid.normalizePostcode(" sw1a   1aa "))
        assertNull(LandRegistryPricePaid.normalizePostcode("not a postcode"))
        val query = LandRegistryPricePaid.buildQuery("M14 5QL")
        assertTrue(query.contains("\"M14 5QL\""))
        assertTrue(query.contains("LIMIT 100"))

        val body = """
            {"head":{"vars":["price","date","type","newBuild","tenure","category"]},"results":{"bindings":[
              {"price":{"type":"literal","value":"395000"},"date":{"type":"literal","value":"2019-11-22"},
               "type":{"type":"uri","value":"http://landregistry.data.gov.uk/def/common/semi-detached"},
               "newBuild":{"type":"literal","value":"false"},
               "tenure":{"type":"uri","value":"http://landregistry.data.gov.uk/def/common/leasehold"},
               "category":{"type":"uri","value":"http://landregistry.data.gov.uk/def/common/standard"}},
              {"price":{"type":"literal","value":"250000"},"date":{"type":"literal","value":"2021-03-04"},
               "type":{"type":"uri","value":"http://landregistry.data.gov.uk/def/common/flat-maisonette"},
               "newBuild":{"type":"literal","value":"true"}}
            ]}}
        """.trimIndent()
        val report = LandRegistryPricePaid.parse("M14 5QL", body)
        assertNotNull(report)
        assertEquals(2, report!!.sales.size)
        assertEquals("2021-03-04", report.latest!!.date)
        assertEquals(250000, report.latest!!.price)
        assertEquals("flat maisonette", report.latest!!.propertyType)
        assertEquals(true, report.latest!!.newBuild)
        assertEquals("semi detached", report.sales[1].propertyType)
        assertEquals("leasehold", report.sales[1].tenure)
        assertEquals(322500, report.medianPrice)
        assertTrue(report.sourceUrl.contains("postcode=M14"))
        assertTrue(report.hasData)
        assertEquals(5, LandRegistryPricePaid.medianOf(listOf(1, 9, 5, 3, 7)))
        assertEquals(6, LandRegistryPricePaid.medianOf(listOf(1, 9, 5, 7)))
        assertNull(LandRegistryPricePaid.parse("M14 5QL", "bad"))
    }
}
