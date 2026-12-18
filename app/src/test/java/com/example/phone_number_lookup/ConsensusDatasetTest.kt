package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parser tests for the Consensus-OSINT merged site catalogue. */
class ConsensusDatasetTest {

    private val sample = """
        {
          "sites": [
            {
              "id": "forum-one", "name": "Forum One",
              "url": "https://forum.example/u/{username}",
              "url_probe": null, "method": "GET", "headers": {},
              "detect": {"type": "message", "found_status": null,
                         "found_strings": ["Member: {username}"],
                         "missing_status": null,
                         "missing_strings": ["No user with that name"]},
              "category": "forum", "nsfw": false, "disabled": false,
              "id_type": "username", "sources": ["user-scanner"]
            },
            {
              "id": "json-site", "name": "Json Site",
              "url": "https://json.example/{username}",
              "url_probe": "https://json.example/api/users/{username}",
              "method": "GET", "headers": {},
              "detect": {"type": "status_code", "found_status": null,
                         "found_strings": [], "missing_status": 410,
                         "missing_strings": []},
              "category": "coding", "nsfw": false, "disabled": false,
              "id_type": "username", "sources": ["maigret"]
            },
            {
              "id": "post-site", "name": "Post Site",
              "url": "https://post.example/{username}",
              "url_probe": null, "method": "POST",
              "headers": {"Content-Type": "application/json"},
              "payload": "{\"username\":\"{username}\"}",
              "detect": {"type": "message", "found_status": 200,
                         "found_strings": ["taken"],
                         "missing_status": null, "missing_strings": []},
              "category": "social", "nsfw": false, "disabled": false,
              "id_type": "username", "sources": ["bundled"]
            },
            {
              "id": "adult-site", "name": "Adult Site",
              "url": "https://adult.example/{username}",
              "url_probe": null, "method": "GET", "headers": {},
              "detect": {"type": "status_code", "found_status": null,
                         "found_strings": [], "missing_status": null,
                         "missing_strings": []},
              "category": "social", "nsfw": true, "disabled": false,
              "id_type": "username", "sources": ["bundled"]
            },
            {
              "id": "off", "name": "Disabled Site",
              "url": "https://off.example/{username}",
              "url_probe": null, "method": "GET", "headers": {},
              "detect": {"type": "status_code", "found_status": null,
                         "found_strings": [], "missing_status": null,
                         "missing_strings": []},
              "category": "social", "nsfw": false, "disabled": true,
              "id_type": "username", "sources": ["maigret"]
            },
            {
              "id": "email-check", "name": "Email Check",
              "url": "https://mail.example/{username}",
              "url_probe": null, "method": "GET", "headers": {},
              "detect": {"type": "status_code", "found_status": null,
                         "found_strings": [], "missing_status": null,
                         "missing_strings": []},
              "category": "misc", "nsfw": false, "disabled": false,
              "id_type": "email", "sources": ["bundled"]
            },
            {
              "id": "contract", "name": "Contract Site",
              "url": "https://contract.example/u/{username}",
              "url_probe": "https://contract.example/u/{username}.json",
              "method": "GET", "headers": {},
              "detect": {"type": "profile_api", "contract": "discourse"},
              "category": "community", "nsfw": false, "disabled": false,
              "id_type": "username", "sources": ["maigret"]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun keepsOnlyUsernameSitesWithASupportedCheckType() {
        val sites = OsintDatasets.parseConsensus(sample)
        assertEquals(
            listOf("Adult Site", "Forum One", "Json Site", "Post Site"),
            sites.map { it.name }.sorted()
        )
        assertTrue(sites.all { it.source == OsintDatasets.SRC_CONSENSUS })
    }

    @Test
    fun messageSiteReadsFoundAndMissingMarkersAndReplacesUsername() {
        val site = OsintDatasets.parseConsensus(sample).first { it.name == "Forum One" }
        assertEquals("https://forum.example/u/{account}", site.urlTemplate)
        assertEquals("https://forum.example/u/{account}", site.profileTemplate)
        assertEquals(setOf(200), site.foundCodes)
        assertEquals(listOf("Member: {account}"), site.foundStrings)
        assertEquals(setOf(404, 410), site.missingCodes)
        assertEquals(listOf("No user with that name"), site.missingStrings)
        assertEquals("forum", site.category)
    }

    @Test
    fun probeUrlIsUsedForTheRequestAndTheProfileUrlForDisplay() {
        val site = OsintDatasets.parseConsensus(sample).first { it.name == "Json Site" }
        assertEquals("https://json.example/api/users/{account}", site.urlTemplate)
        assertEquals("https://json.example/{account}", site.profileTemplate)
        assertEquals(setOf(404, 410), site.missingCodes)
        assertEquals("coding", site.category)
    }

    @Test
    fun postSiteCarriesItsMethodHeadersAndPayload() {
        val site = OsintDatasets.parseConsensus(sample).first { it.name == "Post Site" }
        assertEquals("POST", site.method)
        assertEquals("{\"username\":\"{account}\"}", site.bodyTemplate)
        assertEquals("application/json", site.headers["Content-Type"])
        assertEquals(setOf(200), site.foundCodes)
        assertEquals(listOf("taken"), site.foundStrings)
    }

    @Test
    fun nsfwSitesAreMovedToTheNsfwCategory() {
        val site = OsintDatasets.parseConsensus(sample).first { it.name == "Adult Site" }
        assertEquals("nsfw", site.category)
        assertNull(site.bodyTemplate)
    }

    @Test
    fun jsonNullFieldsAreTreatedAsAbsentNotAsTheTextNull() {
        val json = """
            {"sites":[{
              "name": null, "url": "https://nullfields.example/{username}",
              "url_probe": null, "method": null, "payload": null,
              "headers": null, "category": null, "username_claimed": null,
              "detect": {"type": "status_code", "found_status": null,
                         "found_strings": [], "missing_status": null,
                         "missing_strings": []},
              "id_type": "username", "disabled": false, "nsfw": false
            }]}
        """.trimIndent()

        val site = OsintDatasets.parseConsensus(json).single()

        assertEquals("nullfields.example", site.name)
        assertEquals("https://nullfields.example/{account}", site.urlTemplate)
        assertEquals("GET", site.method)
        assertEquals("general", site.category)
        assertNull(site.knownAccount)
        assertNull(site.bodyTemplate)
    }

    @Test
    fun malformedJsonReturnsAnEmptyList() {
        assertTrue(OsintDatasets.parseConsensus("not json").isEmpty())
    }
}
