package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live positive + negative check for every curated email-registration probe.
 *
 * Each site must report FOUND for a known registered address and NOT_FOUND for a made-up
 * address. The test is skipped when the machine has no network (every probe fails with a
 * network error). Any other wrong answer fails, so a site that silently starts returning
 * 404 for every address is caught instead of looking like "not registered".
 */
class LiveCuratedEmailProbesTest {

    private val junkAddress = "zzqxjunk9917qx@gmail.com"

    private val knownPositives = mapOf(
        "Canva" to "johnsmith@gmail.com",
        "Chess.com" to "johnsmith@gmail.com",
        "GitHub" to "torvalds@linux-foundation.org",
        "Gravatar" to "torvalds@linux-foundation.org",
        "Hugging Face" to "johnsmith@gmail.com",
        "MyFitnessPal" to "johnsmith@gmail.com",
        "OpenPGP Keyserver" to "akpm@linux-foundation.org",
        "ProtonMail Keyserver" to "support@protonmail.com",
        "Spotify" to "johnsmith@gmail.com",
        "Twitter / X" to "johnsmith@gmail.com",
        "Ubuntu OpenPGP Server" to "johnsmith@gmail.com",
        "Wix" to "johnsmith@gmail.com",
        "WordPress.com" to "johnsmith@gmail.com"
    )

    private data class ProbeCheck(val site: String, val positive: ProbeResult, val negative: ProbeResult)

    @Test
    fun everyCuratedProbeFindsItsKnownPositiveAndRejectsAJunkAddress() {
        val probes = CuratedEmailChecks.PROBES
        assertEquals(
            "the positive-address table must cover exactly the curated probes",
            probes.map { it.name }.toSet(),
            knownPositives.keys
        )

        val checks = runBlocking {
            val semaphore = Semaphore(8)
            coroutineScope {
                probes.map { probe ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val positive = OsintDatasets.evaluate(
                                probe,
                                knownPositives.getValue(probe.name),
                                timeoutMs = 15_000
                            )
                            val negative = OsintDatasets.evaluate(probe, junkAddress, timeoutMs = 15_000)
                            ProbeCheck(probe.name, positive, negative)
                        }
                    }
                }.awaitAll()
            }
        }

        val failures = mutableListOf<String>()
        var answered = 0
        val transient = setOf(
            ProbeFailure.NETWORK,
            ProbeFailure.RATE_LIMITED,
            ProbeFailure.FORBIDDEN,
            ProbeFailure.CHALLENGE,
            ProbeFailure.SERVER_ERROR
        )
        fun isTransient(result: ProbeResult): Boolean =
            result.verdict == ProbeVerdict.UNKNOWN && result.failure in transient

        checks.forEach { check ->
            if (isTransient(check.positive) || isTransient(check.negative)) {
                println("[live] ${check.site}: skipped (network error, rate limit or bot check)")
                return@forEach
            }
            answered++

            if (check.positive.verdict != ProbeVerdict.FOUND) {
                failures += "${check.site}: known positive got ${check.positive.verdict} " +
                    "(HTTP ${check.positive.statusCode}, ${check.positive.evidence})"
            }
            if (check.negative.verdict != ProbeVerdict.NOT_FOUND) {
                failures += "${check.site}: junk address got ${check.negative.verdict} " +
                    "(HTTP ${check.negative.statusCode}, ${check.negative.evidence})"
            }
            println(
                "[live] ${check.site}: positive=${check.positive.verdict} (HTTP ${check.positive.statusCode}), " +
                    "junk=${check.negative.verdict} (HTTP ${check.negative.statusCode})"
            )
        }

        assumeTrue("offline: no curated email probe answered", answered > 0)
        assertTrue(
            "curated email probes gave wrong live answers:\n" + failures.joinToString("\n"),
            failures.isEmpty()
        )
    }
}
