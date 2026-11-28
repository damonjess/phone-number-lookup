package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityClusterTest {

    private fun hit(site: String, url: String, evidence: String) = UsernameHit(
        site = site,
        category = "social",
        source = "Official API",
        profileUrl = url,
        evidence = evidence,
        verificationStatus = "Matched"
    )

    private fun card(platform: String, handle: String, name: String?) = EnrichedProfileCard(
        platform = platform,
        handle = handle,
        profileUrl = "https://$platform.example/$handle",
        displayName = name
    )

    @Test
    fun groupsTheSameDisplayNameAcrossTwoSites() {
        val clusters = IdentityClusters.build(
            hits = listOf(
                hit("GitHub", "https://github.com/blue", "name: Jane Doe · location: London"),
                hit("GitLab", "https://gitlab.com/blue", "name: jane  doe · joined 2019-04-02")
            ),
            handle = "blue"
        )

        assertEquals(1, clusters.size)
        assertEquals("Jane Doe", clusters.single().displayName)
        assertEquals(listOf("GitHub", "GitLab"), clusters.single().sites)
        assertEquals(listOf("London"), clusters.single().locations)
    }

    @Test
    fun mergesAScrapedDossierWithAnApiHit() {
        val clusters = IdentityClusters.build(
            hits = listOf(hit("Steam", "https://steamcommunity.com/id/blue", "name: Jane Doe")),
            profiles = listOf(card("TikTok", "blue", "Jane Doe")),
            handle = "blue"
        )

        assertEquals(1, clusters.size)
        assertEquals(setOf("Steam", "TikTok"), clusters.single().sites.toSet())
    }

    @Test
    fun ignoresANameThatIsJustTheSearchedHandle() {
        val clusters = IdentityClusters.build(
            hits = listOf(
                hit("GitHub", "https://github.com/blue", "name: blue"),
                hit("GitLab", "https://gitlab.com/blue", "name: Blue")
            ),
            handle = "blue"
        )

        assertTrue(clusters.isEmpty())
    }

    @Test
    fun needsTwoDistinctSites() {
        val clusters = IdentityClusters.build(
            hits = listOf(
                hit("GitHub", "https://github.com/blue", "name: Jane Doe"),
                hit("GitHub", "https://github.com/blue2", "name: Jane Doe")
            ),
            handle = "blue"
        )

        assertTrue(clusters.isEmpty())
    }

    @Test
    fun skipsGenericNamesAndEvidenceWithNoName() {
        val clusters = IdentityClusters.build(
            hits = listOf(
                hit("GitHub", "https://github.com/blue", "name: unknown"),
                hit("GitLab", "https://gitlab.com/blue", "name: Unknown"),
                hit("Codeberg", "https://codeberg.org/blue", "Matched a site-specific positive marker"),
                hit("Dev.to", "https://dev.to/blue", "name: Profile")
            ),
            handle = "blue"
        )

        assertTrue(clusters.isEmpty())
    }

    @Test
    fun biggestClusterComesFirst() {
        val clusters = IdentityClusters.build(
            hits = listOf(
                hit("GitHub", "https://github.com/blue", "name: Jane Doe"),
                hit("GitLab", "https://gitlab.com/blue", "name: Jane Doe"),
                hit("Codeberg", "https://codeberg.org/blue", "name: Jane Doe"),
                hit("Steam", "https://steamcommunity.com/id/blue", "name: J. Doe"),
                hit("Lichess", "https://lichess.org/@/blue", "name: J. Doe")
            ),
            handle = "blue"
        )

        assertEquals(listOf("Jane Doe", "J. Doe"), clusters.map { it.displayName })
    }

    @Test
    fun readsFactsFromEvidenceWithoutBeingFooledByOtherFields() {
        val (name, location) = IdentityClusters.factsFromEvidence(
            "name: Jane Doe · location: Berlin, DE · joined 2020-01-01"
        )
        assertEquals("Jane Doe", name)
        assertEquals("Berlin, DE", location)
    }
}
