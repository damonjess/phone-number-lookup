package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmailProbeClassificationTest {

    private fun probe(
        name: String = "TestSite",
        foundCodes: Set<Int> = setOf(200),
        foundStrings: List<String> = listOf("\"exists\":true"),
        missingCodes: Set<Int> = emptySet(),
        missingStrings: List<String> = listOf("\"exists\":false"),
    ) = SiteProbe(
        name = name,
        category = "test",
        source = "test",
        method = "GET",
        urlTemplate = "https://example.com/?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://example.com/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = foundCodes,
        foundStrings = foundStrings,
        missingCodes = missingCodes,
        missingStrings = missingStrings,
        missingUrls = emptyList()
    )

    private fun classify(site: SiteProbe, code: Int, body: String): ProbeResult =
        OsintDatasets.classifyProbeResponse(
            probe = site,
            account = "person@example.com",
            target = "person@example.com",
            requestUrl = site.urlTemplate,
            profileUrl = site.profileTemplate,
            response = HttpResponse(code, body, site.urlTemplate)
        )

    @Test
    fun undeclared404IsACheckFailureNotAnAbsentAccount() {
        val result = classify(probe(missingCodes = emptySet()), 404, "Not Found")

        assertEquals(ProbeVerdict.UNKNOWN, result.verdict)
        assertEquals(ProbeFailure.HTTP_ERROR, result.failure)
    }

    @Test
    fun undeclared410IsACheckFailureNotAnAbsentAccount() {
        val result = classify(probe(missingCodes = emptySet()), 410, "Gone")

        assertEquals(ProbeVerdict.UNKNOWN, result.verdict)
        assertEquals(ProbeFailure.HTTP_ERROR, result.failure)
    }

    @Test
    fun declared404IsNotFound() {
        val result = classify(probe(missingCodes = setOf(404)), 404, "Not Found")

        assertEquals(ProbeVerdict.NOT_FOUND, result.verdict)
        assertNull(result.failure)
    }

    @Test
    fun declared404WithMissingMarkerIsNotFound() {
        val result = classify(probe(missingCodes = setOf(404)), 404, "{\"exists\":false}")

        assertEquals(ProbeVerdict.NOT_FOUND, result.verdict)
    }

    @Test
    fun chessComRegisteredAddressUsesHttp226() {
        val chess = CuratedEmailChecks.PROBES.single { it.name == "Chess.com" }

        val registered = classify(chess, 226, "{\"isEmailAvailable\":false,\"reason\":\"Email In Use\"}")
        val available = classify(chess, 200, "{\"isEmailAvailable\":true,\"reason\":\"Email Available\"}")

        assertEquals(ProbeVerdict.FOUND, registered.verdict)
        assertEquals(ProbeVerdict.NOT_FOUND, available.verdict)
    }

    @Test
    fun chessComAvailableAddressOnHttp226IsNotAFalseHit() {
        val chess = CuratedEmailChecks.PROBES.single { it.name == "Chess.com" }

        val result = classify(chess, 226, "{\"isEmailAvailable\":true}")

        assertEquals(ProbeVerdict.NOT_FOUND, result.verdict)
    }

    @Test
    fun curatedEmailChecksAreOnlyTheLiveVerifiedProbes() {
        val expected = setOf(
            "Canva", "Chess.com", "GitHub", "Gravatar", "Hugging Face",
            "MyFitnessPal", "OpenPGP Keyserver", "ProtonMail Keyserver", "Spotify",
            "Twitter / X", "Ubuntu OpenPGP Server", "Wix", "WordPress.com"
        )

        assertEquals(expected, CuratedEmailChecks.PROBES.map { it.name }.toSet())
        assertEquals(CuratedEmailChecks.PROBES.size, CuratedEmailChecks.PROBES.map { it.name }.toSet().size)
    }

    @Test
    fun shared200MarkersStillDecideRegisteredAndAvailable() {
        val site = probe(foundStrings = listOf("\"emailExists\":true"), missingStrings = listOf("\"emailExists\":false"))

        assertEquals(ProbeVerdict.FOUND, classify(site, 200, "{\"emailExists\":true}").verdict)
        assertEquals(ProbeVerdict.NOT_FOUND, classify(site, 200, "{\"emailExists\":false}").verdict)
    }
}
