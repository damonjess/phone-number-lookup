package com.example.phone_number_lookup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleMetadataExtractorTest {

    @Test
    fun validEmailReturnsTruthfulNoIndexReport() = runBlocking {
        val report = GoogleMetadataExtractor.extract("user@example.com")

        assertEquals("user@example.com", report.email)
        assertFalse(report.accountActive)
        assertEquals("No public index found without direct Gaia ID", report.accountStatus)
        assertFalse(report.hasData)
    }

    @Test
    fun gmailAddressReturnsTruthfulNoIndexReport() = runBlocking {
        val report = GoogleMetadataExtractor.extract("alex.smith@gmail.com")

        assertEquals("alex.smith@gmail.com", report.email)
        assertFalse(report.accountActive)
        assertEquals("No public index found without direct Gaia ID", report.accountStatus)
        assertFalse(report.hasData)
    }

    @Test
    fun invalidEmailReturnsInvalidStatus() = runBlocking {
        val report = GoogleMetadataExtractor.extract("notanemail")

        assertEquals("notanemail", report.email)
        assertFalse(report.accountActive)
        assertEquals("Invalid email format", report.accountStatus)
    }

    @Test
    fun extractGaiaIdForNameFromPayloadMatchesContributorBlock() {
        val payload = """
            )]}'
            [["Alex Smith","https://lh3.googleusercontent.com/a-/ALV-UjXQDpAjnL_J6SetH4i4640oWBD52JydylGfaB8XyKRxgqaRpTTD3g=s120-c-rp-mo-br100",["https://www.google.com/maps/contrib/123456789012345678901?hl=en-GB"],"123456789012345678901"]]
        """.trimIndent()

        val gaiaId = GoogleMetadataExtractor.extractGaiaIdForNameFromPayload(payload, "Alex Smith")
        assertEquals("123456789012345678901", gaiaId)
    }

    @Test
    fun intelBaseDemoPersonaIsRejectedEvenWhenTargetEmailIsEchoed() {
        val html = """
            <html><body>
            Full name Alex Magri
            <input value="jordan.blake@example.com">
            amagri customer3146 customer-demo Customer Demo
            IntelBase HQ 100 Market St, San Francisco
            IntelBase is a great OSINT tool!
            </body></html>
        """.trimIndent()

        assertTrue(
            GoogleMetadataExtractor.isIntelBaseDemoOnly(
                html = html,
                targetEmail = "jordan.blake@example.com"
            )
        )

        val parsed = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
            html = html,
            targetEmail = "jordan.blake@example.com"
        )
        assertEquals(null, parsed.fullName)
        assertTrue(parsed.reviews.isEmpty())
        assertTrue(parsed.playGamesUsername.isNullOrBlank())
    }

    @Test
    fun intelBaseDemoPersonaIsAllowedWhenDemoAccountItselfIsRequested() {
        val html = "Full name Alex Magri · amagri · customer3146 · customer-demo"

        assertFalse(
            GoogleMetadataExtractor.isIntelBaseDemoOnly(
                html = html,
                targetEmail = "customer3146@gmail.com"
            )
        )
    }

    @Test
    fun parseIntelBaseNamesFoundSummary() {
        val html = """
            <html><body>
            <div>EMAIL</div><div>jordan.blake@example.com</div>
            <div>FIRST SEEN</div><div>Aug 1, 2023</div>
            <div>LAST SEEN</div><div>Nov 9, 2026</div>
            <div>SUMMARY</div>
            <div>Names Found</div>
            <div>Alex Morgan <span>LinkedIn</span></div>
            <div>Alex Morgan <span>MapMyWalk</span></div>
            <div>Alex Morgan <span>Google</span></div>
            <div>Emails Found</div>
            </body></html>
        """.trimIndent()

        val parsed = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
            html = html,
            targetEmail = "jordan.blake@example.com",
            expectedName = "Alex Morgan"
        )

        assertEquals("Alex Morgan", parsed.fullName)
        assertEquals("2023-08-01", parsed.firstSeenDate)
        assertEquals("2026-11-09", parsed.lastSeenDate)
    }

    @Test
    fun parseIntelBaseHeaderFirstAndLastSeenDates() {
        val html = """
            <html><body>
            <div>FIRST SEEN</div><div>Aug 1, 2023</div>
            <div>LAST SEEN</div><div>Nov 9, 2026</div>
            <div>Display Name Alex Morgan</div>
            </body></html>
        """.trimIndent()

        val parsed = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
            html = html,
            targetEmail = "jordan.blake@example.com",
            expectedName = "Alex Morgan"
        )

        assertEquals("2023-08-01", parsed.firstSeenDate)
        assertEquals("2026-11-09", parsed.lastSeenDate)
    }

    @Test
    fun parseIntelBaseLivePlayGamesCardFormat() {
        val html = """
            <html><body>
            <div>Display Name Alex Morgan</div>
            <a href="https://www.google.com/maps/contrib/123456789012345678901">Google Maps</a>
            <div>Found on Google Play Games</div>
            <button>demo_player_86 Google Play Games</button>
            <div>9 Nov 2026 Last Active · Google Play Games</div>
            <div>3 Sept 2026 Last Level Up · Google Play Games</div>
            <div>Level 42</div>
            <div>XP 12,345</div>
            </body></html>
        """.trimIndent()

        val parsed = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
            html = html,
            targetEmail = "jordan.blake@example.com",
            expectedName = "Alex Morgan"
        )

        assertEquals("Alex Morgan", parsed.fullName)
        assertEquals("123456789012345678901", parsed.gaiaId)
        assertEquals("demo_player_86", parsed.playGamesUsername)
        assertEquals("9 Nov 2026", parsed.playGamesLastActive)
        assertEquals("3 Sept 2026", parsed.playGamesLastLevelUp)
        assertEquals(42, parsed.playGamesLevel)
        assertEquals("12,345", parsed.playGamesXp)
    }

    @Test
    fun parseGoogleMapsContributorCardsWithCurrentClasses() {
        val html = """
            <div class="jftiEf fontBodyMedium">
              <div class="d4r55 fontTitleSmall">Example Cafe</div>
              <div class="RfnDt xJVozb">1 Test Street, Testville TS1 1AA</div>
              <span class="kvMYJc" role="img" aria-label="4 stars"></span>
              <span class="rsqaWe">Edited 3 days ago</span>
              <span class="wiI7pd">Great coffee and quick service.</span>
              <div class="CDe7pd">
                <span class="fontTitleSmall">Response from the owner</span>
                <span class="wiI7pd">Thanks for visiting.</span>
              </div>
            </div>
        """.trimIndent()

        val parsed = GoogleMetadataExtractor.parseReviewsFromContribHtml(
            html = html,
            gaiaId = "123456789012345678901"
        )

        assertEquals(1, parsed.size)
        assertEquals("Example Cafe", parsed[0].title)
        assertEquals("1 Test Street, Testville TS1 1AA", parsed[0].address)
        assertEquals("4 stars", parsed[0].ratingLabel)
        assertEquals("Edited 3 days ago", parsed[0].dateLabel)
        assertEquals("Great coffee and quick service.", parsed[0].commentText)
        assertEquals("Thanks for visiting.", parsed[0].ownerReply)
    }

    @Test
    fun parseLocationHistoryMasJsonExtractsReviewsCommentsAndLocations() {
        // Build a representative `)]}'\n[...]` JSON structure matching `/locationhistory/preview/mas`
        val root = org.json.JSONArray()
        for (i in 0..45) root.put(org.json.JSONObject.NULL)

        // root[16]: Contributor profile
        val profileArr = org.json.JSONArray().apply {
            put("Alex Smith")
            val avatarContainer = org.json.JSONArray().apply {
                for (i in 0..5) put(org.json.JSONObject.NULL)
                put(org.json.JSONArray().put("https://lh3.googleusercontent.com/a-/avatar123"))
            }
            put(avatarContainer)
        }
        root.put(16, profileArr)

        // root[45][0]: Reviews list
        val reviewItem = org.json.JSONArray().apply {
            put("id-1")
            val placeOuter = org.json.JSONArray().apply {
                val placeInner = org.json.JSONArray().apply {
                    put("0x0:0x1")
                    put(org.json.JSONObject.NULL)
                    put(org.json.JSONObject.NULL)
                    put(org.json.JSONObject.NULL)
                    put("City Taxi Service")
                    put("123 Main St, London EC1A 1BB")
                }
                put(placeInner)
            }
            put(placeOuter)
            val revBlock = org.json.JSONArray().apply {
                put("rev-id")
                val timeBlock = org.json.JSONArray().apply {
                    put(org.json.JSONObject.NULL)
                    put(org.json.JSONObject.NULL)
                    put(1716546539453766L)
                    put(1716546539453766L)
                    put(org.json.JSONObject.NULL)
                    put(org.json.JSONObject.NULL)
                    put("Edited 10 months ago")
                }
                put(timeBlock)
                val ratingBlock = org.json.JSONArray().apply {
                    put(org.json.JSONArray().put(3))
                    for (i in 1..14) put(org.json.JSONObject.NULL)
                    val textArr = org.json.JSONArray().apply {
                        put(org.json.JSONArray().put("Great service overall."))
                    }
                    put(textArr)
                }
                put(ratingBlock)
                put(org.json.JSONObject.NULL)
                val shareBlock = org.json.JSONArray().apply {
                    put(org.json.JSONObject.NULL)
                    put(org.json.JSONObject.NULL)
                    put(org.json.JSONObject.NULL)
                    put("https://www.google.com/maps/reviews/data=!4m8!14m7!1m6!2m5!1sChdDSUhNMG9n")
                }
                put(shareBlock)
            }
            put(revBlock)
        }
        val reviewsWrapper = org.json.JSONArray().put(org.json.JSONArray().put(reviewItem))
        root.put(45, reviewsWrapper)

        val rawResponse = ")]}'\n" + root.toString()
        val parsed = GoogleMetadataExtractor.parseLocationHistoryMasJson("123456789012345678901", rawResponse)

        assertNotNull(parsed)
        assertEquals("Alex Smith", parsed!!.fullName)
        assertTrue(parsed.mappedLocations.contains("123 Main St, London EC1A 1BB, United Kingdom"))
        assertEquals(1, parsed.reviews.size)
        assertEquals("City Taxi Service", parsed.reviews[0].title)
        assertEquals("3/5 stars", parsed.reviews[0].ratingLabel)
        assertTrue(parsed.reviews[0].commentText.contains("Great service"))
    }
}
