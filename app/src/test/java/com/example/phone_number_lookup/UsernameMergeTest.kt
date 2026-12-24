package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsernameMergeTest {

    private fun hit(
        site: String,
        url: String,
        status: String = "Matched",
        confidence: String = "Medium",
        evidence: String = "matched",
        category: String = "social"
    ) = UsernameHit(
        site = site,
        category = category,
        source = "Sherlock",
        profileUrl = url,
        evidence = evidence,
        confidence = confidence,
        verificationStatus = status
    )

    @Test
    fun nativeHitWinsDedupeOverTheSameUpstreamProfile() {
        val native = UsernameScanOutcome(
            sitesChecked = 150,
            confirmed = listOf(hit("GitHub", "https://github.com/blue", evidence = "site-specific marker")),
            datasetSizes = mapOf("WhatsMyName" to 700)
        )
        val upstream = UsernameScanOutcome(
            sitesChecked = 400,
            confirmed = listOf(
                hit(
                    "GitHub",
                    "https://github.com/blue/",
                    status = "Upstream match (unverified)",
                    confidence = "Low"
                )
            ),
            datasetSizes = mapOf("Python: Sherlock" to 400)
        )

        val merged = PythonOsintBridge.mergeUsernameOutcomes(native, upstream)

        assertEquals(1, merged.confirmed.size)
        assertEquals("Matched", merged.confirmed.first().verificationStatus)
        assertEquals(550, merged.sitesChecked)
        assertEquals(700, merged.datasetSizes["WhatsMyName"])
        assertEquals(400, merged.datasetSizes["Python: Sherlock"])
    }

    @Test
    fun adultHitsComeBeforeOtherHits() {
        val native = UsernameScanOutcome(
            sitesChecked = 2,
            confirmed = listOf(
                hit("GitHub", "https://github.com/blue"),
                hit("XVideos", "https://www.xvideos.com/profiles/blue", category = "nsfw")
            )
        )
        val upstream = UsernameScanOutcome(
            sitesChecked = 2,
            confirmed = listOf(
                hit("Example Adult", "https://example-adult.com/blue", category = "adult"),
                hit("Reddit", "https://www.reddit.com/user/blue")
            )
        )

        val merged = PythonOsintBridge.mergeUsernameOutcomes(native, upstream)

        assertEquals(
            listOf("Example Adult", "XVideos", "GitHub", "Reddit"),
            merged.confirmed.map { it.site }
        )
        assertTrue(merged.confirmed.take(2).all { it.isAdult })
    }

    @Test
    fun controlCheckDecidesConfirmation() {
        val base = hit("Example", "https://example.com/blue")

        assertNull(PythonOsintBridge.classifyUpstreamHit(base, hasProbe = true, controlSaysFound = true))

        val verified = PythonOsintBridge.classifyUpstreamHit(base, hasProbe = true, controlSaysFound = false)!!
        assertEquals("Matched", verified.verificationStatus)
        assertTrue(verified.evidence.contains("control check passed"))

        val unverified = PythonOsintBridge.classifyUpstreamHit(base, hasProbe = false, controlSaysFound = false)!!
        assertEquals("Upstream match (unverified)", unverified.verificationStatus)
        assertTrue(unverified.evidence.contains("no local probe"))
    }

    @Test
    fun inconclusiveControlDoesNotConfirmUpstreamHit() {
        val base = hit("Example", "https://example.com/blue")
        val uncertain = PythonOsintBridge.classifyUpstreamHit(
            base,
            hasProbe = true,
            controlSaysFound = false,
            wall = PageWall.NONE,
            controlInconclusive = true
        )!!
        assertEquals("Upstream match (unverified)", uncertain.verificationStatus)
        assertTrue(uncertain.evidence.contains("control check inconclusive"))
    }

    @Test
    fun blockedAndAdultHitsAreRemovedDuringMerge() {
        val native = UsernameScanOutcome(
            sitesChecked = 100,
            confirmed = listOf(
                hit("ChaturBate", "https://chaturbate.com/blue"),
                hit("GitHub", "https://github.com/blue")
            )
        )
        val upstream = UsernameScanOutcome(
            sitesChecked = 100,
            confirmed = listOf(hit("BongaCams", "https://bongacams.com/blue"))
        )

        val merged = PythonOsintBridge.mergeUsernameOutcomes(native, upstream)

        assertEquals(listOf("GitHub"), merged.confirmed.map { it.site })
    }
}
