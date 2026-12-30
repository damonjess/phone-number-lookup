package com.example.phone_number_lookup

/**
 * Why a site check gave no usable answer. The old code lumped all of these together and the screen
 * called every one of them "blocked", including plain timeouts and pages that simply had no
 * profile marker. Telling them apart shows what can be retried and what needs a browser.
 */
enum class ProbeFailure {
    /** Timed out, DNS failure, connection reset. Usually temporary. */
    NETWORK,

    /** HTTP 429. Slow down and try again. */
    RATE_LIMITED,

    /** HTTP 401/403 with no bot-check page. Sometimes clears with a different browser identity. */
    FORBIDDEN,

    /** A bot-check page (Cloudflare, CAPTCHA...). The app does not try to get past these. */
    CHALLENGE,

    /** HTTP 5xx. Usually temporary. */
    SERVER_ERROR,

    /** Any other unexpected HTTP answer. */
    HTTP_ERROR,

    /** The page loaded but held neither a "found" nor a "missing" marker. */
    INCONCLUSIVE,
}



object ProbeFailures {

    /** Page text that only appears on bot-check pages, whatever the HTTP status. */
    private val STRONG_MARKERS = listOf(
        "cf-chl", "challenge-platform", "just a moment", "attention required! | cloudflare",
        "px-captcha", "datadome",
        // JavaScript proof-of-work check served instead of the page (seen on Airliners.net).
        "pow_challenge_data",
    )

    /** Wording that can also appear on ordinary pages, so it only counts alongside a refusal status. */
    private val WEAK_MARKERS = listOf(
        "captcha", "are you a robot", "unusual traffic", "verify you are human", "access denied",
    )

    private const val SCAN_CHARS = 60_000

    fun classify(code: Int, body: String, networkError: Boolean): ProbeFailure {
        if (networkError || code == -1) return ProbeFailure.NETWORK

        val text = body.take(SCAN_CHARS).lowercase()
        val refusal = code == 401 || code == 403 || code == 429 || code == 503
        val challenge = STRONG_MARKERS.any { it in text } || (refusal && WEAK_MARKERS.any { it in text })
        return when {
            challenge -> ProbeFailure.CHALLENGE
            code == 429 -> ProbeFailure.RATE_LIMITED
            code == 401 || code == 403 -> ProbeFailure.FORBIDDEN
            code in 500..599 -> ProbeFailure.SERVER_ERROR
            code in 200..299 -> ProbeFailure.INCONCLUSIVE
            else -> ProbeFailure.HTTP_ERROR
        }
    }

    /** "41 sites couldn't be checked automatically: 18 blocked by bot protection, 12 timed out, ..." */
    fun summarize(issues: List<SiteIssue>): String {
        if (issues.isEmpty()) return ""
        fun count(vararg reasons: ProbeFailure) = issues.count { it.reason in reasons }

        val parts = listOf(
            count(ProbeFailure.FORBIDDEN, ProbeFailure.CHALLENGE) to "blocked by bot protection",
            count(ProbeFailure.RATE_LIMITED) to "rate-limited",
            count(ProbeFailure.NETWORK) to "timed out or couldn't connect",
            count(ProbeFailure.SERVER_ERROR) to "had server errors",
            count(ProbeFailure.HTTP_ERROR) to "gave unexpected errors",
            count(ProbeFailure.INCONCLUSIVE) to "gave no clear answer",
        ).filter { it.first > 0 }.joinToString(", ") { "${it.first} ${it.second}" }

        val n = issues.size
        return "$n ${if (n == 1) "site" else "sites"} couldn't be checked automatically: $parts."
    }
}

/**
 * What a profile address really served. Upstream tools mark a site "found" from a status code
 * alone, so a page that is really an age check, a country block or a "no such profile" message
 * would otherwise reach the user as a result and fail when opened.
 */
enum class PageWall {
    NONE,

    /** Age check, country block or bot check shown instead of the profile. */
    VERIFICATION,

    /** The site itself says this profile does not exist. */
    NOT_FOUND,
}

object PageWalls {

    /** Wording that a real profile page does not carry. */
    private val VERIFICATION_MARKERS = listOf(
        "verify your age", "verifie a sua idade", "verificar a sua idade", "verifique a sua idade",
        "age verification", "adult verification", "you must be 18", "must be 18 or older",
        "access restricted", "temporarily block access", "not available in your country",
        "not available in your region", "pow_challenge_data",
    )

    private val NOT_FOUND_MARKERS = listOf(
        "this profile doesn't exist", "this profile does not exist",
        "this user doesn't exist", "this user does not exist",
        "user not found", "profile not found", "account not found", "no such user",
        // Pages that build with Next.js often put the record itself in the page data, with no
        // "not found" text in the HTML at all. A null record is a missing profile (CSSBattle).
        "\"player\":null", "\"player\": null",
    )

    private const val SCAN_CHARS = 200_000

    fun detect(body: String): PageWall {
        if (body.isEmpty()) return PageWall.NONE
        val text = body.take(SCAN_CHARS).lowercase()
        return when {
            NOT_FOUND_MARKERS.any { it in text } -> PageWall.NOT_FOUND
            VERIFICATION_MARKERS.any { it in text } -> PageWall.VERIFICATION
            else -> PageWall.NONE
        }
    }
}
