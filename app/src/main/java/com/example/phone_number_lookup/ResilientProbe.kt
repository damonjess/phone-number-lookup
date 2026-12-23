package com.example.phone_number_lookup

import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * One site check with a single sensible retry for failures that are usually temporary.
 *
 *  - timeouts / connection errors: try once more with a longer timeout
 *  - 429 and 5xx: wait a random moment, try once more unless the host is cooling down
 *  - a plain 401/403: try once more with a desktop-browser User-Agent
 *
 * Bot-check pages (Cloudflare, CAPTCHA) are NOT worked around: they are reported as such so the
 * profile can be opened in a normal browser instead.
 */
object ResilientProbe {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/126.0.0.0 Safari/537.36"

    /** Random pause before retrying a temporary failure, so many probes do not retry together. */
    internal fun backoffMs(failure: ProbeFailure, random: Random = Random.Default): Long = when (failure) {
        ProbeFailure.RATE_LIMITED -> random.nextLong(1_500L, 3_001L)
        ProbeFailure.SERVER_ERROR -> random.nextLong(500L, 1_501L)
        else -> 500L
    }

    suspend fun evaluate(
        probe: SiteProbe,
        account: String,
        timeoutMs: Int = 10_000,
        call: (SiteProbe, String, Int) -> ProbeResult = { p, a, t -> OsintDatasets.evaluate(p, a, t) },
        pause: suspend (Long) -> Unit = { delay(it) },
        random: Random = Random.Default,
    ): ProbeResult {
        val first = call(probe, account, timeoutMs)
        if (first.verdict != ProbeVerdict.UNKNOWN) return first
        val hostKey = HostGate.canonicalKey(probe.urlTemplate)

        return when (first.failure) {
            ProbeFailure.NETWORK -> {
                if (first.evidence.contains("(DNS)") || first.evidence.contains("(TLS)")) {
                    return first
                }
                pause(backoffMs(first.failure, random))
                call(probe, account, timeoutMs + timeoutMs / 2)
            }
            ProbeFailure.RATE_LIMITED -> {
                pause(backoffMs(first.failure, random))
                if (HostGate.cooldownLeftMs(hostKey) > 0L) first else call(probe, account, timeoutMs)
            }
            ProbeFailure.SERVER_ERROR -> {
                pause(backoffMs(first.failure, random))
                if (HostGate.cooldownLeftMs(hostKey) > 0L) first else call(probe, account, timeoutMs)
            }
            ProbeFailure.FORBIDDEN -> {
                val browserLike = probe.copy(headers = probe.headers + ("User-Agent" to DESKTOP_UA))
                call(browserLike, account, timeoutMs)
            }
            else -> first
        }
    }
}
