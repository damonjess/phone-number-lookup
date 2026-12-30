package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebProxySiteTest {

    @Test
    fun proxySitesUseTheirUsQueryEndpoints() {
        assertEquals("https://www.4everproxy.com/query", WebProxySite.FOUR_EVERPROXY.queryUrl)
        assertEquals("https://www.proxy.al/query", WebProxySite.PROXY_AL.queryUrl)
        assertEquals("", WebProxySite.OFF.queryUrl)
        assertTrue(WebProxySite.entries.contains(WebProxySite.OFF))
        assertFalse(WebProxySite.OFF.isEnabled)
        assertTrue(WebProxySite.FOUR_EVERPROXY.isEnabled)
    }

    @Test
    fun postBodyEncodesTheTargetAndSelectsAUsServer() {
        val fourEver = WebProxySite.FOUR_EVERPROXY.postBody(
            "https://www.xvideos.com/profiles/mia khalifa?x=1&y=2"
        )
        assertTrue(fourEver.startsWith("u=https%3A%2F%2Fwww.xvideos.com%2Fprofiles%2Fmia+khalifa%3Fx%3D1%26y%3D2&"))
        assertTrue(fourEver.contains("server_name=lv"))
        assertTrue(fourEver.contains("selip=random"))
        assertTrue(fourEver.contains("allowCookies=on"))

        val proxyAl = WebProxySite.PROXY_AL.postBody("https://www.eporner.com/profile/miakhalifa/")
        assertTrue(proxyAl.contains("server_name=ny"))
        assertTrue(proxyAl.contains("u=https%3A%2F%2Fwww.eporner.com%2Fprofile%2Fmiakhalifa%2F"))
    }

    @Test
    fun storedSiteNamesFallBackToDefault() {
        assertEquals(WebProxySite.PROXY_AL, WebProxySite.fromStoredName("PROXY_AL"))
        assertEquals(WebProxySite.OFF, WebProxySite.fromStoredName("OFF"))
        assertEquals(WebProxySite.FOUR_EVERPROXY, WebProxySite.fromStoredName(null))
        assertEquals(WebProxySite.FOUR_EVERPROXY, WebProxySite.fromStoredName("NOT_A_SITE"))
        // Older builds saved the enum with a typo; it still means 4everproxy.
        assertEquals(WebProxySite.FOUR_EVERPROXY, WebProxySite.fromStoredName("FOUR_ERVERPROXY"))
    }

    @Test
    fun adultLinksAreDetectedOnEverySurface() {
        assertTrue(AdultLinkPolicy.isAdultUrl("https://www.xvideos.com/profiles/miakhalifa"))
        assertTrue(AdultLinkPolicy.isAdultUrl("https://www.eporner.com/profile/miakhalifa/"))
        assertTrue(AdultLinkPolicy.isAdultUrl("https://en.datezone.com/users/miakhalifa"))
        assertTrue(AdultLinkPolicy.isAdultUrl("https://WWW.PORNHUB.COM/pornstar/mia-khalifa"))
        assertTrue(AdultLinkPolicy.isAdultUrl("https://coomer.st/onlyfans/user/amouranth"))
    }

    @Test
    fun nonAdultAndFakeAdultHostsStayDirect() {
        assertFalse(AdultLinkPolicy.isAdultUrl("https://www.google.com/search?q=xvideos.com"))
        assertFalse(AdultLinkPolicy.isAdultUrl("https://github.com/miakhalifa"))
        assertFalse(AdultLinkPolicy.isAdultUrl("https://xvideos.com.evil.test/profile"))
        assertFalse(AdultLinkPolicy.isAdultUrl("https://notpornhub.com/profile"))
        assertFalse(AdultLinkPolicy.isAdultUrl("viber://chat?number=123"))
        assertFalse(AdultLinkPolicy.isAdultUrl(""))
    }

    @Test
    fun adultDatasetProbesRegisterTheirHost() {
        fun probe(name: String, category: String, template: String) = SiteProbe(
            name = name,
            category = category,
            source = OsintDatasets.SRC_MAIGRET,
            method = "GET",
            urlTemplate = template,
            accountMode = AccountMode.RAW,
            profileTemplate = template,
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = emptyList(),
            missingCodes = setOf(404),
            missingStrings = emptyList(),
            missingUrls = emptyList()
        )
        AdultLinkPolicy.registerProbes(
            listOf(
                probe("Example Adult", "nsfw", "https://www.example-adult.test/u/{account}"),
                probe("Example Forum", "social", "https://www.example-forum.test/u/{account}")
            )
        )
        assertTrue(AdultLinkPolicy.isAdultUrl("https://example-adult.test/profile/mia"))
        assertTrue(AdultLinkPolicy.isAdultUrl("https://sub.example-adult.test/profile/mia"))
        assertFalse(AdultLinkPolicy.isAdultUrl("https://www.example-forum.test/profile/mia"))
    }
}
