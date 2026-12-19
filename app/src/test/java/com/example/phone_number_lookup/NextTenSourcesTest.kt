package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextTenSourcesTest {

    @Test
    fun emailDnsSecurityHelpers() {
        assertTrue(EmailDnsSecurityInspector.isDkimRecord("v=DKIM1; k=rsa; p=MIIBIjANBg"))
        assertTrue(EmailDnsSecurityInspector.isDkimRecord("k=rsa; p=MIIBIjANBg"))
        assertFalse(EmailDnsSecurityInspector.isDkimRecord("v=spf1 include:_spf.google.com ~all"))
        assertEquals("enforce", EmailDnsSecurityInspector.parseMtaMode("version: STSv1\nmode: enforce\nmx: mail.example.test\n"))
        assertNull(EmailDnsSecurityInspector.parseMtaMode("version: STSv1"))
    }

    @Test
    fun pwnedPasswordRangeAndSha1() {
        assertEquals("5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8", PasswordBreachChecker.sha1Hex("password"))
        val body = "003CD215739D7C1B2218670D26F81408237:2\r\n1E4C9B93F3F0682250B6CF8331B7EE68FD8:1048576\r\n"
        assertEquals(1048576L, PasswordBreachChecker.parseRange(body, "1e4c9b93f3f0682250b6cf8331b7ee68fd8"))
        assertNull(PasswordBreachChecker.parseRange(body, "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF"))
    }

    @Test
    fun offshoreLeaksParseRanksAndBuildsLinks() {
        val body = """
            {"q0":{"result":[
              {"id":"240231876","name":"ADDRESS PUTIN","description":"Address node","match":false,"score":7.5,"types":[{"name":"Address"}]},
              {"id":"12136740","name":"IGOR PUTIN","description":"Officer node extracted from the Panama Papers data.","match":true,"score":50.0,"types":[{"name":"Officer"}]}
            ]}}
        """.trimIndent()
        val report = OffshoreLeaks.parse(body)
        assertNotNull(report)
        assertEquals(2, report!!.hits.size)
        assertEquals("12136740", report.hits[0].id)
        assertEquals("Officer", report.hits[0].recordType)
        assertTrue(report.hits[0].match)
        assertEquals("https://offshoreleaks.icij.org/nodes/12136740", report.hits[0].url)
        assertNull(OffshoreLeaks.parse("not json"))
    }

    @Test
    fun secEdgarParseBuildsFilingUrl() {
        val body = """
            {"hits":{"hits":[{"_source":{
              "adsh":"0001628280-26-044069","ciks":["0001494730","0001181412"],
              "display_names":["Musk Elon  (CIK 0001494730)","SPACE EXPLORATION TECHNOLOGIES CORP  (CIK 0001181412)"],
              "form":"4","file_date":"2026-06-17","file_description":"FORM 4"
            }}]}}
        """.trimIndent()
        val hits = SecEdgar.parse(body)
        assertNotNull(hits)
        assertEquals(1, hits!!.size)
        assertEquals("4", hits[0].form)
        assertEquals("2026-06-17", hits[0].filingDate)
        assertEquals("0001494730", hits[0].cik)
        assertEquals(
            "https://www.sec.gov/Archives/edgar/data/1494730/000162828026044069/0001628280-26-044069-index.htm",
            hits[0].url
        )
        assertNull(SecEdgar.parse("bad"))
    }

    @Test
    fun nppesRegistryParse() {
        val body = """
            {"result_count":1,"results":[{
              "number":"1720209208",
              "basic":{"first_name":"JOHN","last_name":"SMITH","credential":"MA, OTR","status":"A","enumeration_date":"2007-05-01"},
              "addresses":[{"address_1":"1 MAIN ST","city":"NEW YORK","state":"NY","postal_code":"10001","telephone_number":"212-555-0100","address_purpose":"LOCATION"}],
              "taxonomies":[{"desc":"Occupational Therapist","primary":true,"state":"NY"}]
            }]}
        """.trimIndent()
        val hits = NppesRegistry.parse(body)
        assertNotNull(hits)
        assertEquals(1, hits!!.size)
        assertEquals("1720209208", hits[0].npi)
        assertEquals("JOHN SMITH, MA, OTR", hits[0].displayName)
        assertEquals("212-555-0100", hits[0].phone)
        assertEquals("Occupational Therapist (NY)", hits[0].specialty)
        assertEquals("https://npiregistry.cms.hhs.gov/provider-view/1720209208", hits[0].url)
    }

    @Test
    fun wikidataParse() {
        val body = """
            {"search":[{"id":"Q265852","label":"Tim Cook","description":"American business executive","concepturi":"http://www.wikidata.org/entity/Q265852"}]}
        """.trimIndent()
        val hits = WikidataLookup.parse(body)
        assertNotNull(hits)
        assertEquals(1, hits!!.size)
        assertEquals("Tim Cook", hits[0].label)
        assertEquals("American business executive", hits[0].description)
        assertEquals("https://www.wikidata.org/wiki/Q265852", hits[0].url)
    }

    @Test
    fun openPgpWkdHashAndBinaryKey() {
        assertEquals("iffe93qcsgp4c8ncbb378rxjo6cn9q6u", OpenPgpDirectory.wkdHash("test"))

        val pubBody = byteArrayOf(
            4, 0x65, 0x53, 0xF1.toByte(), 0x00, 1,
            0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte(), 0x99.toByte()
        )
        val uidBody = "Alice <alice@example.test>".toByteArray(Charsets.UTF_8)
        val bytes = byteArrayOf(0xC6.toByte(), pubBody.size.toByte()) + pubBody +
            byteArrayOf(0xCD.toByte(), uidBody.size.toByte()) + uidBody
        val parsed = OpenPgpDirectory.parseBinaryKey(bytes)
        assertNotNull(parsed)
        assertEquals("Alice <alice@example.test>", parsed!!.uids.first())
        assertEquals("WKD", parsed.source)
        assertEquals("2023-11-14", parsed.createdDate)
        assertEquals(16, parsed.keyId.length)
        assertTrue(parsed.keyId.matches(Regex("[0-9A-F]{16}")))

        val machine = "pub:864C145731DD963466CC7571A2604867523C7ED8:1:3072:1559826154::\n" +
            "uid:support%40keys.openpgp.org:1623227867::\n"
        val records = IdentityEnricher.parsePgpMachineReadable(machine, source = "keys.openpgp.org")
        assertEquals(1, records.size)
        assertEquals("keys.openpgp.org", records[0].source)
        assertEquals("A2604867523C7ED8", records[0].keyId)
    }

    @Test
    fun networkRegistryParsers() {
        val ripe = """
            {"status":"ok","data":{"resource":"8.8.8.0/24","asns":[{"asn":15169,"holder":"GOOGLE - Google LLC"}]}}
        """.trimIndent()
        val info = NetworkRegistry.parseRipeStat(ripe)
        assertNotNull(info)
        assertEquals(15169, info!!.asnNumber)
        assertEquals("AS15169", info.asnLabel)
        assertEquals("GOOGLE - Google LLC", info.holder)
        assertEquals("8.8.8.0/24", info.prefix)

        val peering = """
            {"data":[{"name":"Google LLC","org_id":574,"website":"https://about.google/","info_type":"Content","info_traffic":"","ix_count":152,"fac_count":135,"policy_general":"Selective"}]}
        """.trimIndent()
        val pdb = NetworkRegistry.parsePeeringDb(peering)
        assertNotNull(pdb)
        assertEquals("Google LLC", pdb!!.peeringName)
        assertEquals(152, pdb.peeringIxCount)
        assertEquals(135, pdb.peeringFacCount)
        assertEquals("Selective", pdb.peeringPolicy)
        assertNull(NetworkRegistry.parseRipeStat("""{"status":"error"}"""))
    }

    @Test
    fun certSpotterParse() {
        val body = """
            [{"id":"1","dns_names":["*.example.com","example.com","mail.example.com","notexample.com"],
              "issuer":{"friendly_name":"Sectigo"},"not_before":"2026-09-24T00:00:00Z",
              "not_after":"2026-12-21T09:32:54Z","revoked":false}]
        """.trimIndent()
        val summary = CertSpotter.parse(body, "example.com")
        assertNotNull(summary)
        assertEquals(1, summary!!.certs.size)
        assertEquals("Sectigo", summary.certs[0].issuer)
        assertEquals("2026-12-21", summary.certs[0].notAfter)
        assertEquals(listOf("mail.example.com"), summary.subdomains)
        assertNull(CertSpotter.parse("""{"message":"rate limit"}""", "example.com"))
    }

    @Test
    fun commonCrawlParsers() {
        val coll = CommonCrawlIndex.parseCollInfo(
            """[{"id":"CC-MAIN-2026-51","cdx-api":"https://index.commoncrawl.org/CC-MAIN-2026-51-index"}]"""
        )
        assertNotNull(coll)
        assertEquals("CC-MAIN-2026-51", coll!!.first)
        assertEquals("https://index.commoncrawl.org/CC-MAIN-2026-51-index", coll.second)

        val captures = CommonCrawlIndex.parseCaptures(
            """
            {"url":"https://example.com/","timestamp":"20261201090144","status":"200","mime":"text/html"}
            {"error":"No Captures found"}
            {"url":"https://example.com/about","timestamp":"20261201091004","status":"200","mime":"text/html"}
            """.trimIndent()
        )
        assertEquals(2, captures.size)
        assertEquals("https://example.com/", captures[0].url)
        assertEquals("200", captures[0].status)
        assertEquals("text/html", captures[0].mime)
        assertTrue(CommonCrawlIndex.parseCaptures("").isEmpty())
    }
}
