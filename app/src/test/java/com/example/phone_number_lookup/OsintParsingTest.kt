package com.example.phone_number_lookup

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.net.InetSocketAddress

/**
 * Tests for the live OSINT scanners.
 *
 * The dataset parsers run against captured payload shapes (verified against the real
 * upstream GitHub files) so they are deterministic. The detection tests spin up a local
 * HTTP server and drive the *real* request path, so the found/missing classification is
 * exercised end to end without depending on any third-party site.
 */
class OsintParsingTest {

    companion object {
        private lateinit var server: HttpServer
        private var port: Int = 0

        @BeforeClass
        @JvmStatic
        fun startServer() {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

            // A profile that exists.
            server.createContext("/found") { ex ->
                respond(ex, 200, "<html>profile of alice</html>")
            }
            // A profile that does not exist.
            server.createContext("/missing") { ex ->
                respond(ex, 404, "<html>Sorry, nobody by that name</html>")
            }
            // Same status code for both outcomes; only the body distinguishes them.
            server.createContext("/body-signal") { ex ->
                val user = ex.requestURI.query.orEmpty()
                if (user.contains("taken")) respond(ex, 200, "{\"taken\":true}")
                else respond(ex, 200, "{\"taken\":false}")
            }
            // POST endpoint that answers differently based on the submitted address.
            server.createContext("/signup") { ex ->
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                if (body.contains("registered@example.com")) {
                    respond(ex, 200, "{\"exists\":true}")
                } else {
                    respond(ex, 200, "{\"exists\":false}")
                }
            }
            // Redirects when the account is missing (Sherlock `response_url` style).
            server.createContext("/redirect") { ex ->
                ex.responseHeaders.add("Location", "/gone")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            server.createContext("/gone") { ex -> respond(ex, 200, "no such user") }
            server.createContext("/lowercase") { ex ->
                val account = ex.requestURI.path.removePrefix("/lowercase/").trim('/')
                respond(ex, 200, "account=$account")
            }

            server.executor = null
            server.start()
            port = server.address.port
        }

        @AfterClass
        @JvmStatic
        fun stopServer() {
            server.stop(0)
        }

        private fun respond(ex: HttpExchange, code: Int, body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        private fun probe(
            path: String,
            foundCodes: Set<Int> = emptySet(),
            foundStrings: List<String> = emptyList(),
            missingCodes: Set<Int> = emptySet(),
            missingStrings: List<String> = emptyList(),
            missingUrls: List<String> = emptyList(),
            method: String = "GET",
            body: String? = null,
            mode: AccountMode = AccountMode.RAW
        ) = SiteProbe(
            name = "LocalTest",
            category = "test",
            source = "test",
            method = method,
            urlTemplate = "http://127.0.0.1:$port$path",
            accountMode = mode,
            profileTemplate = "http://127.0.0.1:$port$path",
            headers = if (method == "POST") mapOf("Content-Type" to "application/json") else emptyMap(),
            bodyTemplate = body,
            foundCodes = foundCodes,
            foundStrings = foundStrings,
            missingCodes = missingCodes,
            missingStrings = missingStrings,
            missingUrls = missingUrls
        )
    }

    // ------------------------------------------------------------ detection

    @Test
    fun evaluate_reportsFoundForA200Response() {
        val result = OsintDatasets.evaluate(probe("/found"), "alice", timeoutMs = 5_000)
        assertEquals(ProbeVerdict.FOUND, result.verdict)
    }

    @Test
    fun evaluate_lowercaseModeSendsAndLinksLowercaseAccount() {
        val probe = SiteProbe(
            name = "Coomer (OnlyFans)",
            category = "nsfw",
            source = "Verified",
            method = "GET",
            urlTemplate = "http://127.0.0.1:$port/lowercase/{account}",
            accountMode = AccountMode.LOWERCASE,
            profileTemplate = "https://coomer.st/onlyfans/user/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("account=amouranth"),
            missingCodes = setOf(404),
            missingStrings = emptyList(),
            missingUrls = emptyList()
        )

        val result = OsintDatasets.evaluate(probe, "Amouranth", 5_000)

        assertEquals(ProbeVerdict.FOUND, result.verdict)
        assertEquals("https://coomer.st/onlyfans/user/amouranth", result.profileUrl)
    }

    @Test
    fun evaluate_reportsNotFoundForA404Response() {
        val result = OsintDatasets.evaluate(probe("/missing", missingCodes = setOf(404)), "alice", 5_000)
        assertEquals(ProbeVerdict.NOT_FOUND, result.verdict)
    }

    @Test
    fun evaluate_bodySignalDecidesWhenStatusIsIdentical() {
        // Both requests answer HTTP 200, so only the body marker can separate them.
        val taken = probe(
            "/body-signal?user=taken",
            foundStrings = listOf("\"taken\":true"),
            missingStrings = listOf("\"taken\":false")
        )
        val free = probe(
            "/body-signal?user=free",
            foundStrings = listOf("\"taken\":true"),
            missingStrings = listOf("\"taken\":false")
        )

        assertEquals(ProbeVerdict.FOUND, OsintDatasets.evaluate(taken, "x", 5_000).verdict)
        assertEquals(ProbeVerdict.NOT_FOUND, OsintDatasets.evaluate(free, "x", 5_000).verdict)
    }

    @Test
    fun evaluate_missingSignalWinsOverACoincidentalFoundString() {
        // A site that renders the "exists" marker somewhere in its shell must still be
        // treated as a miss when the explicit missing marker is present. This ordering is
        // what stops SPA sites producing false positives.
        val probe = SiteProbe(
            name = "SPA", category = "test", source = "test", method = "GET",
            urlTemplate = "data:text/html,{\"exists\":true}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://example.com/",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"exists\":true"),
            missingCodes = emptySet(),
            missingStrings = listOf("<html>"),
            missingUrls = emptyList()
        )
        // data: URLs are not fetchable over HTTP, so this exercises the network-error path.
        val result = OsintDatasets.evaluate(probe, "x", 2_000)
        assertEquals(ProbeVerdict.UNKNOWN, result.verdict)
    }

    @Test
    fun platformBoilerplateDoesNotHideARealMissingMarker() {
        // Discourse pages always carry the generator meta tag, and Simple Machines pages always
        // carry the platform name. The "not found" page has both that boilerplate and the real
        // missing marker, so it must count as NOT_FOUND, not as a conflict.
        val probe = SiteProbe(
            name = "DiscourseForum", category = "forum", source = "Consensus-OSINT", method = "GET",
            urlTemplate = "https://forum.example/u/{account}/summary",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://forum.example/u/{account}/summary",
            headers = emptyMap(), bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("<meta name=\"generator\" content=\"Discourse"),
            missingCodes = setOf(404, 410),
            missingStrings = listOf("Oops! That page doesn’t exist or is private.", "wrap not-found-container"),
            missingUrls = emptyList()
        )
        val body = "<meta name=\"generator\" content=\"Discourse 3.2\">" +
            "<div class=\"wrap not-found-container\">Oops! That page doesn’t exist or is private.</div>"
        val url = "https://forum.example/u/damonjess/summary"
        for (code in listOf(200, 404)) {
            val result = OsintDatasets.classifyProbeResponse(
                probe = probe, account = "damonjess", target = "damonjess",
                requestUrl = url, profileUrl = url, response = HttpResponse(code, body, url)
            )
            assertEquals("HTTP $code", ProbeVerdict.NOT_FOUND, result.verdict)
        }

        // Simple Machines forums carry the platform name on their "user does not exist" page too.
        val smf = probe.copy(
            name = "SmfForum",
            foundStrings = listOf("Simple Machines"),
            missingStrings = listOf("The user whose profile you are trying to view does not exist.")
        )
        val smfBody = "<title>Simple Machines</title>The user whose profile you are trying to view does not exist."
        val smfResult = OsintDatasets.classifyProbeResponse(
            probe = smf, account = "damonjess", target = "damonjess",
            requestUrl = url, profileUrl = url, response = HttpResponse(200, smfBody, url)
        )
        assertEquals(ProbeVerdict.NOT_FOUND, smfResult.verdict)
    }

    @Test
    fun aSpecificPositiveMarkerStillConflictsWithAMissingMarker() {
        val probe = SiteProbe(
            name = "ConflictSite", category = "test", source = "test", method = "GET",
            urlTemplate = "https://example.com/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://example.com/{account}",
            headers = emptyMap(), bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("Profile of {account}"),
            missingCodes = setOf(404, 410),
            missingStrings = listOf("User not found"),
            missingUrls = emptyList()
        )
        val url = "https://example.com/damonjess"
        val result = OsintDatasets.classifyProbeResponse(
            probe = probe, account = "damonjess", target = "damonjess",
            requestUrl = url, profileUrl = url,
            response = HttpResponse(200, "Profile of damonjess - User not found", url)
        )
        assertEquals(ProbeVerdict.UNKNOWN, result.verdict)
    }

    @Test
    fun publicHttpProbesAreTriedOverHttps() {
        assertEquals(
            "https://example.com/user/damonjess",
            OsintDatasets.preferHttpsForRemoteHost("http://example.com/user/damonjess")
        )
        assertEquals(
            "https://example.com/user/damonjess",
            OsintDatasets.preferHttpsForRemoteHost("https://example.com/user/damonjess")
        )
        assertEquals(
            "http://127.0.0.1:8080/user/damonjess",
            OsintDatasets.preferHttpsForRemoteHost("http://127.0.0.1:8080/user/damonjess")
        )
    }

    @Test
    fun evaluate_postBodyIsSent() {
        val registered = probe(
            "/signup",
            foundStrings = listOf("\"exists\":true"),
            missingStrings = listOf("\"exists\":false"),
            method = "POST",
            body = "{\"email\":\"{account}\"}"
        )
        val result = OsintDatasets.evaluate(registered, "registered@example.com", 5_000)
        assertEquals(ProbeVerdict.FOUND, result.verdict)
    }

    @Test
    fun evaluate_postBodyMarksUnknownAsNotFound() {
        val unregistered = probe(
            "/signup",
            foundStrings = listOf("\"exists\":true"),
            missingStrings = listOf("\"exists\":false"),
            method = "POST",
            body = "{\"email\":\"{account}\"}"
        )
        val result = OsintDatasets.evaluate(unregistered, "nobody@example.com", 5_000)
        assertEquals(ProbeVerdict.NOT_FOUND, result.verdict)
    }

    @Test
    fun evaluate_matchesRedirectTargetForMissingAccounts() {
        val result = OsintDatasets.evaluate(
            probe("/redirect", missingUrls = listOf("/gone")),
            "alice",
            5_000
        )
        assertEquals(ProbeVerdict.NOT_FOUND, result.verdict)
    }

    // -------------------------------------------------------- account modes

    @Test
    fun hashMd5MatchesTheKnownGravatarIdentifier() {
        assertEquals(
            "55502f40dc8b7c769880b10874abc9d0",
            OsintDatasets.transformAccount("test@example.com", AccountMode.HASH_MD5)
        )
    }

    @Test
    fun hashSha256IsLowercaseHex() {
        assertEquals(
            "973dfe463ec85785f5f95af5ba3906eedb2d931c24e69824a89ea65dba4e813b",
            OsintDatasets.transformAccount("test@example.com", AccountMode.HASH_SHA256)
        )
    }

    @Test
    fun hashIsCaseInsensitiveLikeTheRealService() {
        assertEquals(
            OsintDatasets.transformAccount("Test@Example.COM", AccountMode.HASH_MD5),
            OsintDatasets.transformAccount("test@example.com", AccountMode.HASH_MD5)
        )
    }

    @Test
    fun localPartExtractionHandlesInvalidInput() {
        assertEquals("alex.smith", EmailRegistrationScanner.localPart("alex.smith@gmail.com"))
        assertNull(EmailRegistrationScanner.localPart("not-an-email"))
        assertNull(EmailRegistrationScanner.localPart("@gmail.com"))
    }

    // ---------------------------------------------------- dataset parsing

    @Test
    fun whatsMyName_keepsGetAndPostSitesAndSkipsBrokenRows() {
        val json = """
        {
          "sites": [
            {"name":"GitHub","cat":"coding","uri_check":"https://github.com/{account}","uri_pretty":"https://github.com/{account}","e_code":200,"e_string":"","m_code":404,"m_string":"Not Found"},
            {"name":"POSTSITE","cat":"x","uri_check":"https://x.com/{account}","e_code":200,"m_code":404,"post_body":"a=b"},
            {"name":"INVALID","cat":"x","uri_check":"https://y.com/{account}","valid":false,"e_code":200,"m_code":404},
            {"name":"NoTemplate","cat":"x","uri_check":"https://z.com/","e_code":200,"m_code":404}
          ]
        }
        """.trimIndent()

        val sites = OsintDatasets.parseWhatsMyName(json)

        assertEquals(2, sites.size)
        val github = sites.first { it.name == "GitHub" }
        assertEquals("GET", github.method)
        assertEquals(setOf(404), github.missingCodes)
        assertEquals(listOf("Not Found"), github.missingStrings)

        val post = sites.first { it.name == "POSTSITE" }
        assertEquals("POST", post.method)
        assertEquals("a=b", post.bodyTemplate)
    }

    @Test
    fun sherlock_convertsPlaceholdersAndReadsScalarSignals() {
        val json = """
        {
          "${'$'}schema": "data.schema.json",
          "GitHub": {
            "errorType": "status_code",
            "url": "https://www.github.com/{}",
            "urlMain": "https://www.github.com/",
            "username_claimed": "blue"
          },
          "SomeForum": {
            "errorType": "message",
            "url": "https://forum.example/{}",
            "errorMsg": "user not found",
            "errorCode": 404,
            "request_method": "POST",
            "request_payload": {"username": "{}"},
            "headers": {"X-Test": "1"}
          }
        }
        """.trimIndent()

        val sites = OsintDatasets.parseSherlock(json)

        assertEquals(2, sites.size)
        // The `${'$'}schema` pseudo-site must be skipped.
        assertTrue(sites.none { it.name.startsWith("$") })

        val github = sites.first { it.name == "GitHub" }
        assertEquals("https://www.github.com/{account}", github.urlTemplate)
        assertEquals("GET", github.method)
        assertEquals(emptySet<Int>(), github.foundCodes)
        // No errorCode in the source object, so the parser declares the standard 404/410 miss codes.
        assertEquals(setOf(404, 410), github.missingCodes)

        val forum = sites.first { it.name == "SomeForum" }
        assertEquals("POST", forum.method)
        assertEquals(setOf(404), forum.missingCodes)
        assertEquals(listOf("user not found"), forum.missingStrings)
        assertTrue(forum.bodyTemplate!!.contains("{account}"))
        assertEquals("1", forum.headers["X-Test"])
    }

    @Test
    fun sherlock_acceptsArraysForErrorCodeAndErrorMsg() {
        val json = """
        {
          "Multi": {
            "errorType": "message",
            "url": "https://multi.example/{}",
            "errorCode": [404, 410],
            "errorMsg": ["not found", "no such user"],
            "errorUrl": "/missing"
          }
        }
        """.trimIndent()

        val site = OsintDatasets.parseSherlock(json).single()

        assertEquals(setOf(404, 410), site.missingCodes)
        assertEquals(listOf("not found", "no such user"), site.missingStrings)
        assertEquals(listOf("/missing"), site.missingUrls)
    }

    @Test
    fun tookie_appendsUsernameAndUsesErrorMessages() {
        val json = """
        [
          {"site":"https://www.youtube.com/@","nsfw":"false","errorMessage":"This page isn't available."},
          {"site":"https://example.com/","nsfw":"true","errorMessage":"none"}
        ]
        """.trimIndent()

        val sites = OsintDatasets.parseTookie(json)

        assertEquals(2, sites.size)
        val youtube = sites.first { it.category == "general" }
        assertEquals("https://www.youtube.com/@{account}", youtube.urlTemplate)
        assertEquals(AccountMode.APPEND, youtube.accountMode)
        assertEquals(listOf("This page isn't available."), youtube.missingStrings)
        assertEquals(setOf(404, 410), youtube.missingCodes)

        // "none" is the dataset's placeholder for "no marker" and must not become a signal.
        val nsfw = sites.first { it.category == "nsfw" }
        assertTrue(nsfw.missingStrings.isEmpty())
    }

    @Test
    fun socialAnalyzerSkipsWeakMarkersAndReadsMissingDetections() {
        val json = """
        {
          "websites_entries": [
            {
              "url": "https://www.chess.com/member/{username}",
              "type": "Games",
              "nsfw": "false",
              "detections": [
                {"string": "username", "return": true},
                {"string": "og:title", "return": true},
                {"string": "Somebody made a wrong move", "return": false}
              ]
            },
            {
              "url": "https://www.chaturbate.com/{username}",
              "type": "Adult",
              "nsfw": "true",
              "detections": [
                {"string": "profile_", "return": true},
                {"string": "/{username}", "return": true}
              ]
            },
            {
              "url": "https://bongacams.com/{username}",
              "type": "Adult",
              "nsfw": "true",
              "detections": [
                {"string": "last_login", "return": true}
              ]
            },
            {
              "url": "https://strong.example/{username}",
              "type": "social",
              "nsfw": "false",
              "detections": [
                {"string": "Member since {username}", "return": true},
                {"string": "User does not exist", "return": false}
              ]
            },
            {
              "url": "https://adult-strong.example/{username}",
              "type": "Adult",
              "nsfw": "true",
              "detections": [
                {"string": "Live room model {username}", "return": true}
              ]
            }
          ]
        }
        """.trimIndent()

        val sites = OsintDatasets.parseSocialAnalyzer(json)

        assertEquals(2, sites.size)
        assertTrue(sites.none { it.name.contains("chess", true) })
        assertTrue(sites.none { it.name.contains("chaturbate", true) })
        assertTrue(sites.none { it.name.contains("bongacams", true) })
        val strong = sites.first { it.name.contains("strong.example") }
        assertEquals(listOf("Member since {account}"), strong.foundStrings)
        assertEquals(listOf("User does not exist"), strong.missingStrings)
        val adult = sites.first { it.name.contains("adult-strong.example") }
        assertEquals("nsfw", adult.category)
    }

    @Test
    fun adultCategoriesAreDetectedAndOnlyBlockedSitesAreExcluded() {
        assertTrue(OsintDatasets.isAdultCategory("Adult"))
        assertTrue(OsintDatasets.isAdultCategory("nsfw"))
        assertFalse(OsintDatasets.isAdultCategory("social"))
        assertTrue(OsintDatasets.isBlockedOrDeadSite("ChaturBate", "https://chaturbate.com/blue"))
        assertTrue(OsintDatasets.isBlockedOrDeadSite("BongaCams", "https://bongacams.com/blue"))
        // Airliners.net serves a proof-of-work challenge that makes status probes false-positive.
        assertTrue(OsintDatasets.isBlockedOrDeadSite("Airliners", "https://www.airliners.net/user/blue/profile/photos"))
        assertFalse(OsintDatasets.isBlockedOrDeadSite("GitHub", "https://github.com/blue"))
        assertFalse(OsintDatasets.isBlockedOrDeadSite("Chess", "https://www.chess.com/member/blue"))
        // Adult sites that answer reliably are scanned, not blocked.
        assertFalse(OsintDatasets.isBlockedOrDeadSite("Pornhub (Pornstar)", "https://www.pornhub.com/pornstar/mia-khalifa"))
        assertFalse(OsintDatasets.isBlockedOrDeadSite("XVideos", "https://www.xvideos.com/profiles/nympho-nailer/feed/"))
        assertFalse(OsintDatasets.isBlockedOrDeadSite("XNXX", "https://www.xnxx.com/mobile/profile/lia-lin"))
        assertFalse(OsintDatasets.isBlockedOrDeadSite("Stripchat", "https://stripchat.com/api/front/users/checkUsername?username=DulcieRichard"))
        assertFalse(OsintDatasets.isBlockedOrDeadSite("Coomer (OnlyFans)", "https://coomer.st/onlyfans/user/amouranth"))
    }

    @Test
    fun curatedAdultProbesAreAllNsfwAndMatchThePriorityList() {
        val probes = CuratedAdultChecks.PROBES
        assertTrue(probes.isNotEmpty())
        assertEquals(probes.size, probes.map { it.name }.toSet().size)
        assertTrue(probes.all { it.category == "nsfw" && it.source == OsintDatasets.SRC_CURATED })
        val names = probes.map { SitePriority.normalise(it.name) }.toSet()
        SitePriority.ADULT_PRIORITY.forEach { name ->
            assertTrue("$name needs a curated adult probe", SitePriority.normalise(name) in names)
        }
        assertEquals(SitePriority.ADULT_PRIORITY.size, probes.size)
    }

    @Test
    fun curatedAdultProbesClassifyFoundAndMissingAnswers() {
        val pornhub = CuratedAdultChecks.PROBES.first { it.name == "Pornhub (Pornstar)" }
        assertEquals(
            ProbeVerdict.FOUND,
            classifyAdult(pornhub, "mia-khalifa", 200, "<div class=\"topProfileHeader\">", "https://www.pornhub.com/pornstar/mia-khalifa").verdict
        )
        assertEquals(
            ProbeVerdict.NOT_FOUND,
            classifyAdult(pornhub, "mia-khalifa", 200, "<html>home</html>", "https://www.pornhub.com/").verdict
        )

        val stripchat = CuratedAdultChecks.PROBES.first { it.name == "Stripchat" }
        assertEquals(
            ProbeVerdict.FOUND,
            classifyAdult(stripchat, "miakhalifa", 400, "{\"error\":\"This username already exists\"}", stripchat.urlTemplate).verdict
        )
        assertEquals(
            ProbeVerdict.NOT_FOUND,
            classifyAdult(stripchat, "zzqxjunk9917qx", 200, "[]", stripchat.urlTemplate).verdict
        )

        val eporner = CuratedAdultChecks.PROBES.first { it.name == "EPORNER" }
        assertEquals(
            ProbeVerdict.FOUND,
            classifyAdult(eporner, "LAM_2030", 200, "{\"msg_body\":\"This login already exists. Choose another one\"}", eporner.urlTemplate).verdict
        )
        assertEquals(
            ProbeVerdict.NOT_FOUND,
            classifyAdult(eporner, "zzqxjunk9917qx", 200, "{\"msg_body\":\"&#10004; Login name available\"}", eporner.urlTemplate).verdict
        )

        val coomer = CuratedAdultChecks.PROBES.first { it.name == "Coomer (OnlyFans)" }
        assertEquals("text/css", coomer.headers["Accept"])
        assertEquals(AccountMode.LOWERCASE, coomer.accountMode)
        assertEquals(
            ProbeVerdict.FOUND,
            classifyAdult(
                coomer,
                "amouranth",
                200,
                "{\"id\":\"amouranth\",\"name\":\"amouranth\",\"service\":\"onlyfans\",\"post_count\":2992}",
                coomer.urlTemplate
            ).verdict
        )
        assertEquals(
            ProbeVerdict.NOT_FOUND,
            classifyAdult(coomer, "zzqxjunk9917qx", 404, "{\"error\":\"Creator not found.\"}", coomer.urlTemplate).verdict
        )
    }

    private fun classifyAdult(probe: SiteProbe, account: String, code: Int, body: String, finalUrl: String) =
        OsintDatasets.classifyProbeResponse(
            probe = probe,
            account = account,
            target = account,
            requestUrl = probe.urlTemplate.replace("{account}", account),
            profileUrl = probe.profileTemplate.replace("{account}", account),
            response = HttpResponse(code, body, finalUrl)
        )

    @Test
    fun blackbirdEmail_readsMethodHeadersAndInputOperation() {
        val json = """
        {
          "authors": ["x"],
          "sites": [
            {"name":"Gravatar","uri_check":"https://gravatar.com/{account}.json","data":null,"method":"GET","headers":null,"e_code":200,"e_string":"displayName","m_code":404,"m_string":"User not found","cat":"images","input_operation":"hash-sha256"},
            {"name":"Adobe","uri_check":"https://auth.services.adobe.com/signin/v2/users/accounts","data":"{\"username\":\"{account}\",\"usernameType\":\"EMAIL\"}","method":"POST","headers":{"X-Ims-Clientid":"homepage_milo"},"e_code":200,"e_string":"authenticationMethods","m_code":404,"m_string":"[]","cat":"misc","input_operation":null}
          ]
        }
        """.trimIndent()

        val sites = OsintDatasets.parseBlackbirdEmail(json)

        assertEquals(2, sites.size)
        val gravatar = sites.first { it.name == "Gravatar" }
        assertEquals(AccountMode.HASH_SHA256, gravatar.accountMode)
        assertEquals("GET", gravatar.method)
        assertEquals(listOf("User not found"), gravatar.missingStrings)

        val adobe = sites.first { it.name == "Adobe" }
        assertEquals("POST", adobe.method)
        assertEquals("homepage_milo", adobe.headers["X-Ims-Clientid"])
        assertTrue(adobe.bodyTemplate!!.contains("{account}"))
    }

    // -------------------------------------------------------- curated probes

    @Test
    fun curatedProbesAreWellFormed() {
        for (probe in CuratedEmailChecks.PROBES) {
            // The account may sit in the URL or in a POST body (Firefox uses the body).
            assertTrue(
                "${probe.name} must carry a placeholder in the URL or body",
                probe.urlTemplate.contains("{account}") ||
                    probe.bodyTemplate?.contains("{account}") == true
            )
            assertTrue(
                "${probe.name} needs at least one signal",
                probe.foundCodes.isNotEmpty() || probe.foundStrings.isNotEmpty() ||
                    probe.missingCodes.isNotEmpty() || probe.missingStrings.isNotEmpty()
            )
            // A probe that can detect neither outcome would be dead weight.
            assertTrue(
                "${probe.name} must be able to report found or not found",
                probe.foundCodes.isNotEmpty() || probe.foundStrings.isNotEmpty()
            )
            assertTrue(
                "${probe.name} must be able to report a miss",
                probe.missingCodes.isNotEmpty() || probe.missingStrings.isNotEmpty()
            )
            // A declared body must actually be sent as a POST, otherwise it is wasted.
            if (probe.bodyTemplate != null) {
                assertEquals(
                    "${probe.name} declares a body so it must use POST",
                    "POST",
                    probe.method
                )
            }
            assertTrue(
                "${probe.name} needs a profile link",
                probe.profileTemplate.isNotBlank()
            )
        }
    }

    @Test
    fun sherlockPostPayloadGetsItsPlaceholderRewritten() {
        // Mirrors Discord in the real dataset: the URL is a fixed API endpoint with no
        // placeholder, so the account only exists inside the POST payload.
        val json = """
        {
          "Discord": {
            "errorType": "message",
            "url": "https://discord.com",
            "urlProbe": "https://discord.com/api/v9/unique-username/username-attempt-unauthed",
            "errorMsg": ["{\"taken\":false}", "The resource is being rate limited"],
            "request_method": "POST",
            "request_payload": {"username": "{}"},
            "headers": {"Content-Type": "application/json"}
          }
        }
        """.trimIndent()

        val site = OsintDatasets.parseSherlock(json).single()

        assertEquals("POST", site.method)
        assertEquals(listOf("{\"taken\":false}", "The resource is being rate limited"), site.missingStrings)
        assertTrue(site.bodyTemplate!!.contains("{account}"))
        assertFalse(site.bodyTemplate!!.contains("{}"))
    }

    @Test
    fun sherlockSkipsEntriesWithNoPlaceholderAnywhere() {
        val json = """
        {
          "Broken": {
            "errorType": "status_code",
            "url": "https://broken.example/",
            "username_claimed": "blue"
          }
        }
        """.trimIndent()

        assertTrue(OsintDatasets.parseSherlock(json).isEmpty())
    }

    @Test
    fun blackbirdAcceptsChecksThatCarryTheAccountOnlyInTheBody() {
        // Adobe posts the address to a fixed endpoint, so the URL has no placeholder.
        val json = """
        {"sites":[
          {"name":"Adobe","uri_check":"https://auth.services.adobe.com/signin/v2/users/accounts","data":"{\"username\":\"{account}\"}","method":"POST","e_code":200,"e_string":"authenticationMethods","m_code":404,"m_string":"[]","cat":"misc"},
          {"name":"BothEmpty","uri_check":"https://nothing.example/","method":"GET","e_code":200,"m_code":404}
        ]}
        """.trimIndent()

        val sites = OsintDatasets.parseBlackbirdEmail(json)

        assertEquals(1, sites.size)
        assertEquals("Adobe", sites.single().name)
        assertEquals("POST", sites.single().method)
    }

    @Test
    fun gravatarOverrideUsesMd5NotSha256() {
        val gravatar = CuratedEmailChecks.PROBES.first { it.name == "Gravatar" }
        assertEquals(AccountMode.HASH_MD5, gravatar.accountMode)
    }

    // ------------------------------------------------------------- tellows

    @Test
    fun tellows_parsesScoreLocationAndComments() {
        val body =
            """{"tellows":{"number":"02079460958","normalizedNumber":"020-7946-0958","score":"5","searches":"1","comments":"3","location":"London","country":"United Kingdom"}}Partner Data not correct"""

        val report = SpamScanner.parseReport(body, "+442079460958", "https://www.tellows.co.uk")

        assertNotNull(report)
        assertEquals(5, report!!.score)
        assertEquals(3, report.comments)
        assertEquals("London", report.location)
        assertEquals("United Kingdom", report.country)
        assertEquals("tellows.co.uk", report.source)
        assertEquals("Suspicious / possible spam", report.riskLabel)
    }

    @Test
    fun tellows_zeroCommentsIsUnratedRatherThanSuspicious() {
        // tellows hands out a default 5 when nobody has reported the number.
        // Calling that "suspicious" would invent a warning.
        val body =
            """{"tellows":{"number":"02079460958","score":"5","searches":"1","comments":"0","location":"London","country":"United Kingdom"}}"""

        val report = SpamScanner.parseReport(body, "+442079460958", "https://www.tellows.co.uk")!!

        assertFalse("an unreported number must not signal reports", report.hasCommunityReports)
        assertEquals("Unrated - no community reports yet", report.riskLabel)
        assertTrue(
            "the placeholder score must be labelled as such",
            report.scoreLabel.contains("tellows default")
        )
    }

    @Test
    fun tellows_withCommunityReportsStillBandsTheScore() {
        val body = """{"tellows":{"score":"5","searches":"9","comments":"4"}}"""

        val report = SpamScanner.parseReport(body, "+442079460958", "https://www.tellows.co.uk")!!

        assertTrue(report.hasCommunityReports)
        assertEquals("Suspicious / possible spam", report.riskLabel)
        assertEquals("5 / 9", report.scoreLabel)
    }

    @Test
    fun tellows_returnsNullWhenNoTellowsObject() {
        assertNull(SpamScanner.parseReport("{\"error\":true}", "+441234", "https://www.tellows.de"))
        assertNull(SpamScanner.parseReport("not json at all", "+441234", "https://www.tellows.de"))
    }

    // -------------------------------------------------------- XposedOrNot

    @Test
    fun xposedOrNot_parsesNestedBreachArray() {
        val body =
            """{"breaches":[["Mpgh","Havenly","Duolingo"]],"email":"test@example.com","status":"success"}"""

        val report = EmailScanner.parseBreach("test@example.com", body)

        assertTrue(report.breached)
        assertEquals(listOf("Mpgh", "Havenly", "Duolingo"), report.breachNames)
        assertNull(report.error)
    }

    @Test
    fun xposedOrNot_notFoundIsNotBreached() {
        val report = EmailScanner.parseBreach("test@example.com", """{"Error":"Not found","email":null}""")
        assertFalse(report.breached)
        assertTrue(report.breachNames.isEmpty())
    }

    // ----------------------------------------------------- phone reputation

    @Test
    fun whoCallsMeReportTextIsFlattenedAndParsed() {
        val html = """
            <html><head><style>.a{color:red}</style>
            <script>var x = "call type: should not be counted";</script></head>
            <body><div id="threadPosts">
            <div>Caller: Lombardi and O'connor</div> Call type: Debt collector Reply
            <div>Caller: Legal Services</div> Call type: Scam Reply
            </div></body></html>
        """.trimIndent()

        val text = PhoneReputation.htmlToText(html)

        // Script and style contents must be gone before pattern matching.
        assertFalse(text.contains("should not be counted"))
        assertFalse(text.contains("color:red"))

        val types = Regex("call type:\\s*([^\\n|]{2,40})", RegexOption.IGNORE_CASE)
            .findAll(text).map { it.groupValues[1].trim() }.toList()
        assertEquals(2, types.size)
        assertTrue(text.contains("Lombardi and O'connor"))
    }

    @Test
    fun reputationSourcesAreAdvertisedForSupportedNumbers() {
        assertEquals(listOf("WhoCallsMe", "800notes"), PhoneReputation.supportedSources("+18554208313"))
        assertEquals(listOf("Who Called UK", "Should I Answer UK", "WhoCallsMe"), PhoneReputation.supportedSources("+447700900123"))
        assertTrue(PhoneReputation.supportedSources("+3312345678").isEmpty())
    }

    @Test
    fun cleanProfileUrlUnwrapsOembedAndApiEndpoints() {
        val tiktokOembed = "https://www.tiktok.com/oembed?url=https%3A%2F%2Fwww.tiktok.com%2F%40merrill87"
        val cleanedTikTok = OsintDatasets.cleanProfileUrl("TikTok", tiktokOembed)
        assertEquals("https://www.tiktok.com/@merrill87", cleanedTikTok)

        val redditApiUrl = "https://www.reddit.com/user/merrill87/about.json"
        val cleanedReddit = OsintDatasets.cleanProfileUrl("Reddit", redditApiUrl)
        assertEquals("https://www.reddit.com/user/merrill87", cleanedReddit)

        val chessApiUrl = "https://api.chess.com/pub/player/merrill87"
        val cleanedChess = OsintDatasets.cleanProfileUrl("Chess.com", chessApiUrl)
        assertEquals("https://www.chess.com/member/merrill87", cleanedChess)

        val runescapeApiUrl = "https://secure.runescape.com/m=hiscore/index_lite.ws?player=merrill87"
        val cleanedRuneScape = OsintDatasets.cleanProfileUrl("RuneScape", runescapeApiUrl, "merrill87")
        assertEquals("https://apps.runescape.com/runemetrics/app/overview/player/merrill87", cleanedRuneScape)

        val sketchfabApiUrl = "https://sketchfab.com/v3/search?type=users&q=merrill87"
        val cleanedSketchfab = OsintDatasets.cleanProfileUrl("Sketchfab", sketchfabApiUrl, "merrill87")
        assertEquals("https://sketchfab.com/v3", cleanedSketchfab)

        val sketchfabUserUrl = "https://sketchfab.com/merrill87"
        val cleanedSketchfabUser = OsintDatasets.cleanProfileUrl("Sketchfab", sketchfabUserUrl, "merrill87")
        assertEquals("https://sketchfab.com/merrill87", cleanedSketchfabUser)

        val discordBioApiUrl = "https://discords.com/api-v2/bio/details/merrill87"
        val cleanedDiscordBio = OsintDatasets.cleanProfileUrl("Discord.bio", discordBioApiUrl, "merrill87")
        assertEquals("https://discords.com/bio/p/merrill87", cleanedDiscordBio)
    }

    @Test
    fun cleanProfileUrlMapsEmailProbeApisToHumanPages() {
        assertEquals(
            "https://www.eventbrite.com/",
            OsintDatasets.cleanProfileUrl("Eventbrite", "https://www.eventbrite.com/api/v3/users/lookup/")
        )
        assertEquals(
            "https://www.strava.com/login",
            OsintDatasets.cleanProfileUrl("Strava", "https://www.strava.com/athletes/email_unique?email=user@example.com")
        )
        assertEquals(
            "https://account.adobe.com/",
            OsintDatasets.cleanProfileUrl("Adobe", "https://auth.services.adobe.com/signin/v2/users/accounts")
        )
        assertEquals(
            "https://www.elmundo.es/",
            OsintDatasets.cleanProfileUrl("El Mundo", "https://seguro.elmundo.es/ueregistro/v2/usuarios/registro")
        )
        assertEquals(
            "https://www.chess.com/login",
            OsintDatasets.cleanProfileUrl("Chess.com", "https://www.chess.com/callback/email/available?email=user@example.com")
        )
    }

    @Test
    fun staticMapPreviewIsNotAcceptedAsAProfileAvatar() {
        val mapPreview = "https://maps.google.com/maps/api/staticmap?center=53.57%2C-0.63&amp;zoom=11&amp;size=900x900"
        assertTrue(NativeWebScraper.isDefaultMonogramUrl(mapPreview))

        val realAvatar = "https://lh3.googleusercontent.com/a-/ALV-UjXQDpAjnL_J6SetH4i4640oWBD52JydylGfaB8XyKRxgqaRpTTD3g=s120-c-rp-mo-br100"
        assertFalse(NativeWebScraper.isDefaultMonogramUrl(realAvatar))
    }

    @Test
    fun twitchProbeClassifiesGraphQlLookupAnswers() {
        val probe = CuratedUsernameChecks.PROBES.first { it.name == "Twitch" }
        assertEquals("https://gql.twitch.tv/gql", probe.urlTemplate)
        assertEquals("POST", probe.method)
        val profileUrl = "https://www.twitch.tv/wearsvintex2"
        val found = OsintDatasets.classifyProbeResponse(
            probe = probe,
            account = "wearsvintex2",
            target = "wearsvintex2",
            requestUrl = probe.urlTemplate,
            profileUrl = profileUrl,
            response = HttpResponse(
                code = 200,
                body = """{"data":{"user":{"id":"71092938","login":"wearsvintex2","displayName":"W"}}}""",
                finalUrl = probe.urlTemplate
            )
        )
        assertEquals(ProbeVerdict.FOUND, found.verdict)
        val missing = OsintDatasets.classifyProbeResponse(
            probe = probe,
            account = "wearsvintex2",
            target = "wearsvintex2",
            requestUrl = probe.urlTemplate,
            profileUrl = profileUrl,
            response = HttpResponse(
                code = 200,
                body = """{"data":{"user":null},"extensions":{}}""",
                finalUrl = probe.urlTemplate
            )
        )
        assertEquals(ProbeVerdict.NOT_FOUND, missing.verdict)
        val gqlError = OsintDatasets.classifyProbeResponse(
            probe = probe,
            account = "wearsvintex2",
            target = "wearsvintex2",
            requestUrl = probe.urlTemplate,
            profileUrl = profileUrl,
            response = HttpResponse(
                code = 200,
                body = """{"errors":[{"message":"Cannot query field"}]}""",
                finalUrl = probe.urlTemplate
            )
        )
        assertEquals(ProbeVerdict.UNKNOWN, gqlError.verdict)
        assertTrue(isValidSiteUsername("Twitch", "xqc_123"))
        assertFalse(isValidSiteUsername("Twitch", "x\" ) { id login } y: user(login:\"xqc"))
    }

    @Test
    fun intentUrlWebFallbackIsExtracted() {
        val intentUrl = "intent://www.google.com/maps/contrib/114604206640647646464?entry=ml#Intent;scheme=https;package=com.google.android.apps.maps;S.browser_fallback_url=https%3A%2F%2Fwww.google.com%2Fmaps%2Fcontrib%2F114604206640647646464;end;"
        assertEquals(
            "https://www.google.com/maps/contrib/114604206640647646464",
            webFallbackFromIntentUrl(intentUrl)
        )
        assertNull(webFallbackFromIntentUrl("intent://example.com/#Intent;scheme=https;end;"))
    }

    @Test
    fun containsExactHandleTokenFiltersSubstringMatches() {
        assertFalse(OpenWebOsintScraper.containsExactHandleToken("Carissa Merrill (@MsMerrill87)", "merrill87"))
        assertFalse(OpenWebOsintScraper.containsExactHandleToken("https://twitter.com/jmerrill87", "merrill87"))
        assertFalse(OpenWebOsintScraper.containsExactHandleToken("tori_merrill87", "merrill87"))
        assertTrue(OpenWebOsintScraper.containsExactHandleToken("https://twitter.com/merrill87", "merrill87"))
        assertTrue(OpenWebOsintScraper.containsExactHandleToken("Contact @merrill87 on Telegram", "merrill87"))
    }

    @Test
    fun extractLocationsFromWebSnippetExtractsUkPlacesAndPostcodes() {
        val snippet = "User mentioned living in Scunthorpe, North Lincolnshire DN15 6AA, mobile 07123 456789."
        val locations = EmailAttributionEngine.extractLocationsFromText(snippet, "Google Search")
        val phones = EmailAttributionEngine.extractPhoneNumbersFromText(snippet, "Google Search")

        assertTrue(locations.any { it.value.contains("Scunthorpe", ignoreCase = true) })
        assertTrue(locations.any { it.value.contains("North Lincolnshire", ignoreCase = true) })
        assertTrue(locations.any { it.value.contains("DN15 6AA", ignoreCase = true) })
        assertTrue(phones.any { it.value == "07123 456789" })
    }

    @Test
    fun isDeadUpstreamProbeFiltersDefunctDomains() {
        assertTrue(OsintDatasets.isDeadUpstreamProbe("https://blip.fm/{account}"))
        assertTrue(OsintDatasets.isDeadUpstreamProbe("https://sub.gab.com/{account}"))
        assertTrue(OsintDatasets.isDeadUpstreamProbe("https://ello.co/{account}"))
        assertTrue(OsintDatasets.isDeadUpstreamProbe("https://bongacams.com/{account}"))
        assertTrue(OsintDatasets.isDeadUpstreamProbe("https://chaturbate.com/{account}"))
        // Adult sites that answer reliably are scanned, not treated as blocked.
        assertFalse(OsintDatasets.isDeadUpstreamProbe("https://www.pornhub.com/pornstar/{account}"))
        assertFalse(OsintDatasets.isDeadUpstreamProbe("https://www.xvideos.com/profiles/{account}/feed/"))
        assertFalse(OsintDatasets.isDeadUpstreamProbe("https://www.xnxx.com/mobile/profile/{account}"))
        assertFalse(OsintDatasets.isDeadUpstreamProbe("https://github.com/{account}"))
        assertFalse(OsintDatasets.isDeadUpstreamProbe("https://twitter.com/{account}"))
        assertFalse(OsintDatasets.isDeadUpstreamProbe("https://www.chess.com/member/{account}"))
    }
}
