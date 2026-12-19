package com.example.phone_number_lookup

object OsintProfileValidator {

    private val GENERIC_BOILERPLATE_MARKERS = listOf(
        "calendly connects and simplifies",
        "your personal flight logbook",
        "keeping track on where and how you have flown",
        "log in to see",
        "page not found",
        "sign up for free",
        "couldn't find this page",
        "the link you followed may be broken",
        "error 404",
        "sorry, the page you were looking for doesn't exist",
        "try going to duolingo.com",
        "free adult live webcams"
    )

    fun canonicalPlatformKey(siteOrTitle: String, url: String?): String {
        val raw = siteOrTitle
            .substringBefore(" (@")
            .substringBefore(" (via ")
            .substringBefore(" (")
            .trim()
            .lowercase()
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("my.")

        return when {
            raw in listOf("twitter", "twitter.com", "x", "x.com") -> "x_twitter"
            raw.startsWith("twitch") -> "twitch"
            raw.startsWith("chess") -> "chess.com"
            raw.startsWith("mastodon") -> "mastodon"
            raw.startsWith("duolingo") -> "duolingo"
            raw.startsWith("bluesky") || raw.contains("bsky") -> "bluesky"
            raw.startsWith("telegram") || raw == "t.me" -> "telegram"
            raw.startsWith("soundcloud") -> "soundcloud"
            raw.startsWith("snapchat") -> "snapchat"
            raw.startsWith("lichess") -> "lichess"
            raw.isNotBlank() -> raw.removeSuffix(".com").removeSuffix(".org").removeSuffix(".tv")
            else -> url?.lowercase()?.substringAfter("://")?.substringBefore("/")?.removePrefix("www.").orEmpty()
        }
    }

    fun cleanDisplayName(rawName: String?, platform: String): String? {
        if (rawName.isNullOrBlank()) return null
        val cleaned = rawName
            .replace(Regex("""(?i)^steam community\s*::\s*"""), "")
            .replace(Regex("""(?i)\s*[—\-|•]\s*(dev community profile|strava athlete profile|linktree|duolingo|tiktok|soundcloud).*$"""), "")
            .replace(Regex("""(?i)\s*\|\s*linktree$"""), "")
            .trim()
        if (cleaned.length <= 2) return null
        return cleaned
    }

    private val NON_LEGAL_NAME_TOKENS = setOf(
        "dj", "mc", "lil", "big", "king", "queen", "lord", "lady", "sir",
        "mr", "mrs", "ms", "dr", "prof", "the", "real", "official", "itz",
        "iam", "its", "gaming", "gamer", "tv", "yt", "ttv", "uk", "usa",
        "vip", "pro", "bot", "dev", "admin", "user", "anon", "crypto", "nft"
    )

    fun isPlausibleRealPersonName(
        candidate: String,
        targetUsername: String,
        allowHandleSpelling: Boolean = false
    ): Boolean {
        val trimmed = candidate.trim()
        if (' ' !in trimmed) return false
        if (trimmed.any { it.isDigit() || it in listOf(':', '|', '(', ')', '[', ']', '@', '_', '/', '-', '.') }) return false

        val words = trimmed.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.size !in 2..3) return false

        // Require at least 3 letters per word (filters out "Dj", "CJ", initials, etc.)
        if (words.any { it.length < 3 }) return false

        // Reject stage names, titles, and handle keywords
        if (words.any { it.lowercase() in NON_LEGAL_NAME_TOKENS }) return false

        // Reject if the spaced name simply spells the username
        val collapsedName = trimmed.lowercase().filter { it.isLetter() }
        val handleLetters = targetUsername.lowercase().filter { it.isLetter() }
        if (!allowHandleSpelling && (collapsedName == handleLetters || handleLetters.startsWith(collapsedName))) {
            return false
        }
        return true
    }

    fun isValidPlatformUsername(siteOrTitle: String, username: String?, url: String?): Boolean {
        val lowerSite = siteOrTitle.lowercase()
        val candidate = username?.trim()?.removePrefix("@")
            ?: extractHandleFromUrl(url)
            ?: return true

        if (candidate.isBlank()) return false

        return when {
            lowerSite.contains("strava") -> !candidate.contains(".") && !candidate.contains(" ")
            lowerSite.contains("flightradar") -> Regex("^[a-zA-Z0-9_]{3,20}$").matches(candidate)
            lowerSite.contains("calendly") || lowerSite.contains("calendy") -> {
                !candidate.contains(".") && Regex("^[a-zA-Z0-9_-]{3,60}$").matches(candidate)
            }
            else -> true
        }
    }

    fun hasValidProfilePath(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val clean = url.trim().lowercase().removeSuffix("/")
        val pathAfterDomain = clean.substringAfter("://", "").substringAfter("/", "")
        if (pathAfterDomain.isBlank()) return false
        if (clean.contains("strava.com/athletes/") && pathAfterDomain.substringAfterLast("/").contains(".")) {
            return false
        }
        return true
    }

    fun isBoilerplateOrMismatchedDossier(
        siteOrTitle: String,
        handle: String?,
        scrapedName: String?,
        scrapedBio: String?,
        details: String?
    ): Boolean {
        val combined = listOfNotNull(scrapedName, scrapedBio, details)
            .joinToString(" ")
            .lowercase()

        if (GENERIC_BOILERPLATE_MARKERS.any { combined.contains(it) }) {
            return true
        }

        val lowerSite = siteOrTitle.lowercase()
        val cleanHandle = handle?.trim()?.removePrefix("@")?.lowercase().orEmpty()

        // Guard against Duolingo prefix search returning a different user (e.g. "example_user_two" for "example_user")
        if (lowerSite.contains("duolingo") && cleanHandle.isNotBlank()) {
            val checkName = scrapedName?.trim()?.lowercase().orEmpty()
            if (checkName.isNotBlank() && checkName != cleanHandle && checkName.startsWith(cleanHandle)) {
                return true
            }
            if (details != null && details.lowercase().contains("name: ${cleanHandle}") &&
                !details.lowercase().contains("name: $cleanHandle •") &&
                Regex("""name:\s*${Regex.escape(cleanHandle)}[a-z0-9_]+""").containsMatchIn(details.lowercase())
            ) {
                return true
            }
        }

        if (lowerSite.contains("strava") && cleanHandle.contains(".")) {
            return true
        }
        if (lowerSite.contains("strava") && !scrapedName.isNullOrBlank() && cleanHandle.isNotBlank()) {
            val athleteName = scrapedName.substringBefore("|").trim().lowercase()
            val handleTokens = cleanHandle.split(".", "_", "-").filter { it.length >= 3 }
            if (handleTokens.size >= 2 && athleteName.contains(" ") && !athleteName.contains(handleTokens.last())) {
                return true
            }
        }

        return false
    }

    private fun extractHandleFromUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val path = url.trim().removeSuffix("/").substringAfter("://", "").substringAfter("/", "")
        if (path.isBlank()) return null
        return path.substringAfterLast("/").takeIf { it.isNotBlank() }
    }
}
