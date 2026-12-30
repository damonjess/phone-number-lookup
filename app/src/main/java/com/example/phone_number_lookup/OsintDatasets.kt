package com.example.phone_number_lookup

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

enum class AccountMode { RAW, LOWERCASE, HASH_MD5, HASH_SHA256, APPEND }

data class SiteProbe(
    val name: String,
    val category: String,
    val source: String,
    val method: String,
    val urlTemplate: String,
    val accountMode: AccountMode,
    val profileTemplate: String,
    val headers: Map<String, String>,
    val bodyTemplate: String?,
    val foundCodes: Set<Int>,
    val foundStrings: List<String>,
    val missingCodes: Set<Int>,
    val missingStrings: List<String>,
    val missingUrls: List<String>,
    /**
     * A username the dataset authors say exists on this site (WhatsMyName `known`, Sherlock
     * `username_claimed`, Maigret `usernameClaimed`). Used as a positive control so an unclear
     * answer can be settled with evidence instead of guessed.
     */
    val knownAccount: String? = null
)

enum class ProbeVerdict { FOUND, NOT_FOUND, UNKNOWN }



data class ProbeResult(
    val site: SiteProbe,
    val verdict: ProbeVerdict,
    val profileUrl: String,
    val statusCode: Int,
    val finalUrl: String = "",
    val evidence: String = "",
    /** Set when [verdict] is UNKNOWN: why no usable answer came back. */
    val failure: ProbeFailure? = null
)

object OsintDatasets {

    /**
     * Cap for one downloaded dataset. The Consensus-OSINT catalogue is about 14.5 MB and grows
     * over time; a body cut off at the cap is not valid JSON, so the cap must stay above it.
     */
    private const val DATASET_MAX_CHARS = 24_000_000

    @Volatile
    private var diskCache: DatasetCache? = null

    /** Enables the on-disk copy of the downloaded datasets; call once from the app. */
    fun init(context: Context) {
        if (diskCache == null) {
            diskCache = DatasetCache(context.applicationContext.filesDir.resolve("osint-datasets"))
        }
    }

    const val SRC_WMN = "WhatsMyName"
    const val SRC_SHERLOCK = "Sherlock"
    const val SRC_TOOKIE = "Tookie-OSINT"
    const val SRC_MAIGRET = "Maigret"
    const val SRC_SOCIAL_ANALYZER = "SocialAnalyzer"
    const val SRC_CONSENSUS = "Consensus-OSINT"
    const val SRC_BLACKBIRD = "Blackbird"
    const val SRC_CURATED = "Verified"

    const val WMN_URL =
        "https://raw.githubusercontent.com/WebBreacher/WhatsMyName/main/wmn-data.json"
    const val MAIGRET_URL =
        "https://raw.githubusercontent.com/soxoj/maigret/main/maigret/resources/data.json"
    const val SOCIAL_ANALYZER_URL =
        "https://raw.githubusercontent.com/qeeqbox/social-analyzer/main/data/sites.json"
    const val SHERLOCK_URL =
        "https://raw.githubusercontent.com/sherlock-project/sherlock/master/sherlock_project/resources/data.json"
    const val TOOKIE_URL =
        "https://raw.githubusercontent.com/Alfredredbird/tookie-osint/main/sites/sites.json"

    /**
     * A merged catalogue of 13,000+ community-checked sites from 19 open username tools
     * (user-scanner, Aliens Eye, Nexfil, DetectDee and others). Most are forums and community
     * sites that the other lists do not carry. About 14 MB; it is the largest dataset.
     */
    const val CONSENSUS_URL =
        "https://raw.githubusercontent.com/OSINT-Experts-Society/Consensus-OSINT/main/consensus_osint/data/sites.json"
    const val BLACKBIRD_EMAIL_URL =
        "https://raw.githubusercontent.com/p1ngul1n0/blackbird/main/data/email-data.json"

    // Defunct, ISP-blocked, or permanently unresponsive domains in upstream lists
    val DEAD_OR_BLOCKED_DOMAINS = setOf(
        // Proof-of-work browser challenge: every automated probe gets HTTP 202, which
        // Sherlock reports as a claimed profile, while the real profile page 404s.
        "airliners.net",
        "aminoapps.com",
        "blip.fm",
        "forum.3dnews.ru",
        "3dnews.ru",
        "chaos.social",
        "bitcoinforum.com",
        "keakr.com",
        "motherless.com",
        "mapify.travel",
        "ogu.gg",
        "pocketstars.com",
        "hubpages.com",
        "ask.fm",
        "vine.co",
        "periscope.tv",
        "pscp.tv",
        "myspace.com",
        "fotolog.com",
        "weheartit.com",
        "tinychat.com",
        "ello.co",
        "smashcast.tv",
        "mixer.com",
        "angel.co",
        "voat.co",
        "gab.com",
        "icq.com",
        "cohost.org",
        "post.news",
        "raidforums.com",
        "breached.vc",
        "cafemom.com",
        "virgool.io",
        "8tracks.com",
        "authorstream.com",
        "babyblog.ru",
        "bodyspace.bodybuilding.com",
        "buymeacoff.ee",
        "colourlovers.com",
        "dating.ru",
        "irc-galleria.net",
        "lushstories.com",
        "parler.com",
        "taringa.net",
        // Adult sites behind bot walls, age checks or soft-404 homepages. They cannot be
        // checked reliably and produced false matches or noise on every scan. Adult sites
        // that do answer reliably are scanned through [CuratedAdultChecks].
        "admireme.vip",
        "adultism.com",
        "allthingsworn.com",
        "apclips.com",
        "babepedia.com",
        "bdsmsingles.com",
        "beeg.com",
        "bentbox.co",
        "bongacams.com",
        "cam4.com",
        "camsoda.com",
        "chaturbate.com",
        "chyoa.com",
        "erome.com",
        "f-list.net",
        "fancentro.com",
        "fanslist.com",
        "fapello.com",
        "forumophilia.com",
        "hanime.tv",
        "heavy-r.com",
        "imagefap.com",
        "justfor.fans",
        "livejasmin.com",
        "manyvids.com",
        "modelhub.com",
        "myfreecams.com",
        "nonktube.com",
        "onlyfans.com",
        "pornopedia.com",
        "pussy.com",
        "redtube.com",
        "revealme.com",
        "rockettube.com",
        "seneporno.com",
        "sextpanther.com",
        "shemalestube.com",
        "shesfreaky.com",
        "showup.tv",
        "sofurry.com",
        "spankbang.com",
        "stars.avn.com",
        "subscribestar.adult",
        "thatpervert.com",
        "tryst.link",
        "watchmyfeed.com",
        "weasyl.com",
        "xrares.com",
        "babeshows.co.uk"
    )

    fun isFediverseProbe(probe: SiteProbe): Boolean {
        val nameLower = probe.name.lowercase()
        val urlLower = probe.urlTemplate.lowercase()
        return nameLower.contains("mastodon") ||
            nameLower.contains("fediverse") ||
            urlLower.contains("/api/v1/accounts/lookup") ||
            urlLower.contains("expressional.social") ||
            urlLower.contains("fosstodon.org")
    }

    fun isDeadOrBlockedSite(
        siteName: String,
        urlTemplate: String,
        profileTemplate: String = ""
    ): Boolean {
        val lowerUrl = urlTemplate.lowercase()
        val lowerProfile = profileTemplate.lowercase()
        val lowerName = siteName.lowercase().trim()

        val host = runCatchingCancellable { java.net.URI(lowerUrl).host }.getOrNull().orEmpty()
        if (ScanFilterConfig.isExcludedHost(host) ||
            ScanFilterConfig.isExcludedHost(lowerUrl) ||
            ScanFilterConfig.isExcludedHost(lowerName)
        ) {
            return true
        }

        return DEAD_OR_BLOCKED_DOMAINS.any { dead ->
            val deadBase = dead.substringBefore(".")
            lowerUrl.contains(dead) ||
                lowerProfile.contains(dead) ||
                lowerName == dead ||
                lowerName == deadBase
        }
    }

    fun isDeadUpstreamProbe(urlTemplate: String): Boolean =
        isDeadOrBlockedSite("", urlTemplate)

    private val ADULT_CATEGORY_MARKERS = listOf("nsfw", "adult", "porn", "webcam", "camming", "erotic", "xxx")

    /** True for categories used by adult sites. Adult sites are scanned like any other site. */
    fun isAdultCategory(category: String): Boolean {
        val lower = category.lowercase()
        return ADULT_CATEGORY_MARKERS.any { lower.contains(it) }
    }

    /** True when a site is dead or blocked by the scan list (never because it is adult). */
    fun isBlockedOrDeadSite(siteName: String, url: String): Boolean =
        isDeadOrBlockedSite(siteName, url, url)

    val MODERN_VERIFIED_PROBES: List<SiteProbe> = listOf(
        SiteProbe(
            name = "Substack",
            category = "social",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://substack.com/@{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://substack.com/@{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("substack.com/@{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page not found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Letterboxd",
            category = "hobby",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://letterboxd.com/{account}/rss/",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://letterboxd.com/{account}/",
            headers = mapOf("Accept" to "application/rss+xml,application/xml"),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("<rss"),
            missingCodes = setOf(404),
            missingStrings = listOf("Sorry, we can’t find the page", "Letterboxd - Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Linktree",
            category = "social",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://linktr.ee/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://linktr.ee/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"username\":\"{account}\"", "linktr.ee/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("The page you’re looking for doesn’t exist"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "HuggingFace",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://huggingface.co/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://huggingface.co/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("huggingface.co/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("404 – Hugging Face", "Sorry, we can't find the page"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "TryHackMe",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://tryhackme.com/api/v2/public-profile?username={account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://tryhackme.com/p/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"_id\":"),
            missingCodes = setOf(404),
            missingStrings = listOf("\"data\":null", "\"status\":\"error\""),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Crates.io",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://crates.io/api/v1/users/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://crates.io/users/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"login\":"),
            missingCodes = setOf(404),
            missingStrings = listOf("\"errors\":"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "PyPI",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://pypi.org/user/{account}/",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://pypi.org/user/{account}/",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("/user/{account}/"),
            missingCodes = setOf(404),
            missingStrings = listOf("We looked everywhere but couldn't find this page"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "npm",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://www.npmjs.com/~{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://www.npmjs.com/~{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("/~{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Modrinth",
            category = "gaming",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://api.modrinth.com/v2/user/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://modrinth.com/user/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"username\":"),
            missingCodes = setOf(404),
            missingStrings = listOf("\"error\":\"not_found\""),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Monkeytype",
            category = "gaming",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://api.monkeytype.com/users/{account}/profile",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://monkeytype.com/profile/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"name\":\""),
            missingCodes = setOf(404),
            missingStrings = listOf("User not found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Codewars",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://www.codewars.com/api/v1/users/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://www.codewars.com/users/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"username\":"),
            missingCodes = setOf(404),
            missingStrings = listOf("\"success\":false"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Kick",
            category = "gaming",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://kick.com/api/v2/channels/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://kick.com/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"slug\":"),
            missingCodes = setOf(404),
            missingStrings = listOf("Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Mixcloud",
            category = "music",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://api.mixcloud.com/{account}/",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://www.mixcloud.com/{account}/",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"username\":"),
            missingCodes = setOf(404),
            missingStrings = listOf("ResourceNotFoundException"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Last.fm",
            category = "music",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://www.last.fm/user/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://www.last.fm/user/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("last.fm/user/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Bandcamp",
            category = "music",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://bandcamp.com/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://bandcamp.com/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("bandcamp.com/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Sorry, that something isn’t here"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "MyAnimeList",
            category = "hobby",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://myanimelist.net/profile/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://myanimelist.net/profile/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("myanimelist.net/profile/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("404 Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "AniList",
            category = "hobby",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://anilist.co/user/{account}/",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://anilist.co/user/{account}/",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("anilist.co/user/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Ko-fi",
            category = "creator",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://ko-fi.com/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://ko-fi.com/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("ko-fi.com/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "BuyMeACoffee",
            category = "creator",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://buymeacoffee.com/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://buymeacoffee.com/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("buymeacoffee.com/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page not found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Patreon",
            category = "creator",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://www.patreon.com/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://www.patreon.com/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("patreon.com/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("This page could not be found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Gumroad",
            category = "creator",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://{account}.gumroad.com",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://{account}.gumroad.com",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("gumroad.com"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page not found", "This page doesn't exist"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Dribbble",
            category = "design",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://dribbble.com/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://dribbble.com/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("dribbble.com/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Whoops, that page is gone"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Behance",
            category = "design",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://www.behance.net/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://www.behance.net/{account}",
            headers = mapOf(
                "Cookie" to "ilo0=true; bcp=e1000000-0000-4000-8000-000000000001"
            ),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("behance.net/{account}", "\"entityOwners\":[{\"username"),
            missingCodes = setOf(404),
            missingStrings = listOf("Oops! We can’t find that page", "\"entityOwners\":[]"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Unsplash",
            category = "photography",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://unsplash.com/@{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://unsplash.com/@{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("unsplash.com/@{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page not found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Giphy",
            category = "media",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://giphy.com/channel/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://giphy.com/channel/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("giphy.com/channel/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Oops! There’s nothing here"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Untappd",
            category = "hobby",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://untappd.com/user/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://untappd.com/user/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("untappd.com/user/{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page Not Found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Goodreads",
            category = "hobby",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://www.goodreads.com/{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://www.goodreads.com/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("goodreads.com/user/show/"),
            missingCodes = setOf(404),
            missingStrings = listOf("Page not found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Replit",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://replit.com/@{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://replit.com/@{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("@{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("Not Found", "Page not found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Hashnode",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://hashnode.com/@{account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://hashnode.com/@{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("hashnode.com/@{account}"),
            missingCodes = setOf(404),
            missingStrings = listOf("404", "Page not found"),
            missingUrls = emptyList()
        ),
        SiteProbe(
            name = "Keybase",
            category = "tech",
            source = SRC_CURATED,
            method = "GET",
            urlTemplate = "https://keybase.io/_/api/1.0/user/lookup.json?usernames={account}",
            accountMode = AccountMode.RAW,
            profileTemplate = "https://keybase.io/{account}",
            headers = emptyMap(),
            bodyTemplate = null,
            foundCodes = setOf(200),
            foundStrings = listOf("\"basics\":{\"username\":\"{account}\""),
            missingCodes = setOf(404),
            missingStrings = listOf("\"them\":[null]", "\"code\":100"),
            missingUrls = emptyList()
        )
    )

    private fun String.resolveMarker(account: String, target: String): String =
        replace("{account}", account).replace("{username}", account).replace("{}", account).replace("{target}", target)

    /**
     * [ScanHttp] blocks plain HTTP to public hosts, but many community list entries still use
     * `http://`. Try those sites over HTTPS instead of failing every check with
     * CLEARTEXT_BLOCKED. Local and private hosts keep their scheme.
     */
    internal fun preferHttpsForRemoteHost(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val host = runCatchingCancellable { java.net.URI(url).host }.getOrNull().orEmpty()
        if (host.isBlank() || BridgeSettings.isLocalOrPrivateHost(host)) return url
        return "https://" + url.substring("http://".length)
    }

    fun evaluate(probe: SiteProbe, account: String, timeoutMs: Int = 10_000): ProbeResult {
        val target = transformAccount(account, probe.accountMode)
        val url = preferHttpsForRemoteHost(probe.urlTemplate.replace("{account}", ScanHttp.encode(target)))
        val profileUrl = profileUrlFor(probe, account)

        // Pre-check: filter out invalid site-specific username formats
        if (!isValidSiteUsername(probe.name, account)) {
            return ProbeResult(
                probe, ProbeVerdict.NOT_FOUND, profileUrl, 200, "",
                "Filtered out: invalid username format for ${probe.name}"
            )
        }

        // Pre-check: prevent subdomain probes (https://{account}.site.com) from timing out on dots or underscores
        if (probe.urlTemplate.contains("://{account}.") && !Regex("^[a-zA-Z0-9-]+$").matches(account)) {
            return ProbeResult(
                probe, ProbeVerdict.NOT_FOUND, profileUrl, 200, "",
                "Filtered out: handle contains characters invalid for subdomain"
            )
        }

        if (isFediverseProbe(probe)) {
            val host = runCatchingCancellable { java.net.URI(probe.urlTemplate.replace("{account}", "x")).host }.getOrNull()
                ?: probe.urlTemplate.substringAfter("://").substringBefore('/')
            val resp = checkFediverseAccount(host, target)
            val fedProfileUrl = "https://$host/@$target"
            return when {
                resp.code == 200 && "\"id\"" in resp.body -> {
                    ProbeResult(probe, ProbeVerdict.FOUND, fedProfileUrl, 200, fedProfileUrl, "Matched Fediverse WebFinger account API")
                }
                resp.code == 404 -> {
                    ProbeResult(probe, ProbeVerdict.NOT_FOUND, fedProfileUrl, 404, fedProfileUrl, "HTTP 404 — account not found on $host")
                }
                resp.isNetworkError || resp.code >= 500 -> {
                    ProbeResult(
                        probe, ProbeVerdict.UNKNOWN, fedProfileUrl, resp.code, fedProfileUrl,
                        "Offline or unreachable Fediverse instance (${if (resp.isNetworkError) resp.errorKind else "HTTP " + resp.code})",
                        failure = if (resp.isNetworkError) ProbeFailure.NETWORK else ProbeFailure.SERVER_ERROR
                    )
                }
                else -> {
                    ProbeResult(
                        probe, ProbeVerdict.NOT_FOUND, fedProfileUrl, resp.code, fedProfileUrl,
                        "HTTP ${resp.code} — account not found or instance response unexpected"
                    )
                }
            }
        }

        val body = probe.bodyTemplate?.replace("{account}", target)
        // Status-only probes never look at page text past the failure classifier's scan window,
        // so a large page does not need to be downloaded in full for them.
        val maxBodyChars = if (needsFullBody(probe)) ScanHttp.DEFAULT_MAX_BODY_CHARS else STATUS_ONLY_MAX_BODY_CHARS

        val response = if (probe.method.equals("POST", ignoreCase = true)) {
            ScanHttp.post(url, body, timeoutMs = timeoutMs, headers = probe.headers, maxBodyChars = maxBodyChars)
        } else {
            ScanHttp.get(url, timeoutMs = timeoutMs, headers = probe.headers, maxBodyChars = maxBodyChars)
        }

        if (response.isNetworkError) {
            val detail = if (response.errorKind.isNotBlank()) {
                "Network error or timeout (${response.errorKind})"
            } else {
                "Network error or timeout"
            }
            return ProbeResult(
                probe, ProbeVerdict.UNKNOWN, profileUrl, -1, evidence = detail,
                failure = ProbeFailure.NETWORK
            )
        }

        return classifyProbeResponse(probe, account, target, url, profileUrl, response)
    }

    /** Body text the failure classifier can read; nothing past this window is inspected. */
    private const val STATUS_ONLY_MAX_BODY_CHARS = 60_000

    /** True when a probe's verdict or false-positive check can depend on body text. */
    private fun needsFullBody(probe: SiteProbe): Boolean =
        probe.foundStrings.isNotEmpty() || probe.missingStrings.isNotEmpty() || pageTextSensitiveSite(probe.name)

    /** Classifies one returned response. Positive site markers can override a shared missing HTTP code. */
    internal fun classifyProbeResponse(
        probe: SiteProbe,
        account: String,
        target: String,
        requestUrl: String,
        profileUrl: String,
        response: HttpResponse
    ): ProbeResult {
        val text = response.body
        val finalUrl = response.finalUrl

        val resolvedMissingStrings = probe.missingStrings.map { it.resolveMarker(account, target) }
        val resolvedMissingUrls = probe.missingUrls.map { it.resolveMarker(account, target) }
        val resolvedFoundStrings = probe.foundStrings.map { it.resolveMarker(account, target) }
        val matchedFoundStrings = resolvedFoundStrings.filter { it.isNotEmpty() && text.contains(it, ignoreCase = true) }
        val foundMarkerMatched = matchedFoundStrings.isNotEmpty()
        val missingMarkerMatched = resolvedMissingStrings.any { it.isNotEmpty() && text.contains(it, ignoreCase = true) }
        val resolvedMissingUrlMatched = resolvedMissingUrls.any { it.isNotEmpty() && finalUrl.contains(it, ignoreCase = true) }

        val hasFoundSignals = probe.foundCodes.isNotEmpty() || resolvedFoundStrings.isNotEmpty()
        val codeMatches = if (probe.foundCodes.isEmpty()) response.isOk else response.code in probe.foundCodes
        val stringMatches = resolvedFoundStrings.isEmpty() || foundMarkerMatched
        val found = codeMatches && stringMatches

        // Platform boilerplate (for example Discourse's generator meta tag or Simple Machines'
        // footer) appears on every page, including "user not found" pages. It cannot prove a
        // profile exists, so a real missing marker wins over it. Only a specific positive marker
        // that matches alongside a missing marker stays unresolved.
        val conflictingFoundMarker = matchedFoundStrings.any { !isPlatformBoilerplateMarker(it) }
        if (foundMarkerMatched && missingMarkerMatched && conflictingFoundMarker) {
            return ProbeResult(
                probe, ProbeVerdict.UNKNOWN, profileUrl, response.code, finalUrl,
                "Conflicting site-specific positive and negative markers",
                ProbeFailures.classify(response.code, text, networkError = false)
            )
        }

        // Some services use the same HTTP code for both outcomes. Honor a definitive
        // positive marker before treating that shared code as a missing account.
        val missing = missingMarkerMatched || resolvedMissingUrlMatched ||
            (response.code in probe.missingCodes && !found)
        if (missing) {
            val evidence = when {
                response.code == 404 -> "HTTP 404 — profile not found"
                resolvedMissingUrlMatched -> "Redirected to a missing or login page"
                else -> "Site-specific missing marker"
            }
            return ProbeResult(probe, ProbeVerdict.NOT_FOUND, profileUrl, response.code, finalUrl, evidence)
        }

        // A bare 404/410 means "not found" only when the site declares that code as a missing
        // answer (handled above). Otherwise a dead endpoint looks the same as a normal miss,
        // so fall through to UNKNOWN and report the check as failed.

        val pageTitle = if (pageTextSensitiveSite(probe.name)) extractPageTitle(text) else null
        val isFalsePositive = response.isOk && isFalsePositiveProfilePage(probe.name, account, finalUrl, pageTitle, text)
        val isSoftNotFound = !found && response.isOk && isSoft404Response(
            requestUrl, finalUrl, account, target, text, resolvedFoundStrings, resolvedMissingStrings
        )

        val verdict = when {
            isFalsePositive || isSoftNotFound -> ProbeVerdict.NOT_FOUND
            found -> ProbeVerdict.FOUND
            else -> ProbeVerdict.UNKNOWN
        }
        val evidence = when {
            isFalsePositive || isSoftNotFound -> "Filtered out: soft-404 / homepage redirect detected"
            found && resolvedFoundStrings.isNotEmpty() -> "Matched a site-specific positive marker"
            found && hasFoundSignals -> "Matched expected HTTP ${response.code} status"
            found -> "HTTP ${response.code} response; this site has no positive marker"
            response.isOk -> "HTTP ${response.code} response but positive marker not present"
            else -> "HTTP ${response.code} response"
        }
        val failure = if (verdict == ProbeVerdict.UNKNOWN) {
            ProbeFailures.classify(response.code, text, networkError = false)
        } else {
            null
        }
        return ProbeResult(probe, verdict, profileUrl, response.code, finalUrl, evidence, failure)
    }

    /** Positive markers that platform "not found" pages also carry, so they cannot prove a profile. */
    private val PLATFORM_BOILERPLATE_FOUND_MARKERS = listOf(
        "<meta name=\"generator\"",
        "simple machines",
    )

    private fun isPlatformBoilerplateMarker(marker: String): Boolean {
        val m = marker.trim().lowercase()
        return PLATFORM_BOILERPLATE_FOUND_MARKERS.any { m.startsWith(it) }
    }

    private val SOFT_404_MARKERS = listOf(
        "page not found",
        "user not found",
        "profile not found",
        "account not found",
        "member not found",
        "channel not found",
        "doesn't exist",
        "does not exist",
        "isn't available",
        "is not available",
        "404 not found",
        "error 404",
        "no such user",
        "couldn't find this",
        "could not be found"
    )

    private fun isSoft404Response(
        requestUrl: String,
        finalUrl: String,
        account: String,
        target: String,
        body: String,
        resolvedFoundStrings: List<String>,
        resolvedMissingStrings: List<String>
    ): Boolean {
        // 1. Redirected away from the requested username path (e.g. to /login, /404, /error, /home)
        if (finalUrl.isNotBlank() &&
            requestUrl.contains(target, ignoreCase = true) &&
            !finalUrl.contains(account, ignoreCase = true) &&
            !finalUrl.contains(target, ignoreCase = true)
        ) {
            return true
        }
        // 2. JSON API endpoint returned 200 OK without matching the required positive marker.
        // When the probe declares explicit negative markers for a JSON answer, an unexpected
        // payload (for example a GraphQL error) is not proof that the account is missing.
        val trimmed = body.trimStart()
        if (resolvedFoundStrings.isNotEmpty() && resolvedMissingStrings.isEmpty() &&
            (trimmed.startsWith("{") || trimmed.startsWith("["))
        ) {
            return true
        }
        // 3. Standard soft-404 phrases in the body
        val sample = body.take(30_000).lowercase()
        if (SOFT_404_MARKERS.any { it in sample }) {
            return true
        }
        return false
    }

    suspend fun findUsernameProbe(
        siteName: String,
        profileUrl: String? = null,
        username: String? = null
    ): SiteProbe? {
        val sites = loadUsernameDatabases()
        sites.firstOrNull { it.name.equals(siteName, ignoreCase = true) }?.let { return it }
        // Python-only hits (Tookie) can name a site that was merged away in favour of another
        // source with the same profile URL, so fall back to matching the rendered URL.
        if (profileUrl.isNullOrBlank() || username.isNullOrBlank()) return null
        val key = SiteKey.of(profileUrl)
        if (key.isEmpty()) return null
        return sites.firstOrNull { SiteKey.of(it.profileTemplate.replace("{account}", username)) == key }
    }

    suspend fun findEmailProbe(siteName: String): SiteProbe? =
        loadEmailDatabase().firstOrNull { it.name.equals(siteName, ignoreCase = true) }

    fun transformAccount(account: String, mode: AccountMode): String = when (mode) {
        AccountMode.RAW, AccountMode.APPEND -> account
        AccountMode.LOWERCASE -> account.trim().lowercase()
        AccountMode.HASH_MD5 -> hash("MD5", account)
        AccountMode.HASH_SHA256 -> hash("SHA-256", account)
    }

    /** Human profile URL for [probe], matching the account form sent to the site. */
    fun profileUrlFor(probe: SiteProbe, account: String): String {
        val profileAccount = if (probe.accountMode == AccountMode.LOWERCASE) {
            transformAccount(account, probe.accountMode)
        } else {
            account
        }
        return cleanProfileUrl(probe.name, probe.profileTemplate.replace("{account}", profileAccount))
    }

    private fun hash(algorithm: String, value: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        return digest.digest(value.trim().lowercase().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private val usernameLoadLock = Mutex()

    suspend fun loadUsernameDatabases(): List<SiteProbe> = withContext(Dispatchers.IO) {
        cachedUsername?.let { return@withContext it }
        // The tab runs the native and Python scans in parallel; without the lock both would
        // download the same datasets at once.
        usernameLoadLock.withLock {
            cachedUsername ?: loadUsernameDatabasesLocked()
        }
    }

    private suspend fun loadUsernameDatabasesLocked(): List<SiteProbe> {
        return coroutineScope {
            val wmn = async { fetch(WMN_URL)?.let { parseWhatsMyName(it) } ?: emptyList() }
            val maigret = async { fetch(MAIGRET_URL)?.let { parseMaigret(it) } ?: emptyList() }
            val socialAnalyzer = async { fetch(SOCIAL_ANALYZER_URL)?.let { parseSocialAnalyzer(it) } ?: emptyList() }
            val sherlock = async { fetch(SHERLOCK_URL)?.let { parseSherlock(it) } ?: emptyList() }
            val tookie = async { fetch(TOOKIE_URL)?.let { parseTookie(it) } ?: emptyList() }
            // The largest file gets a longer network timeout so a slow connection still loads it.
            val consensus = async { fetch(CONSENSUS_URL, timeoutMs = 45_000)?.let { parseConsensus(it) } ?: emptyList() }

            val fromWmn = wmn.await()
            val fromMaigret = maigret.await()
            val fromSocialAnalyzer = socialAnalyzer.await()
            val fromSherlock = sherlock.await()
            val fromTookie = tookie.await()
            val fromConsensus = consensus.await()
            val deduped = dedupe(
                CuratedAdultChecks.PROBES +
                    CuratedUsernameChecks.PROBES +
                    MODERN_VERIFIED_PROBES +
                    fromWmn +
                    fromMaigret +
                    fromSocialAnalyzer +
                    fromSherlock +
                    fromTookie +
                    fromConsensus,
                byProfile = true
            ).filterNot {
                isDeadOrBlockedSite(it.name, it.urlTemplate, it.profileTemplate) ||
                    (it.source != SRC_CURATED && it.name.trim().lowercase() in setOf("twitter", "twitter.com", "x", "x.com"))
            }
            // Adult links open through the proxy website; remember every adult host the
            // datasets can return, including sites outside the curated adult list.
            AdultLinkPolicy.registerProbes(deduped)
            if (fromWmn.isNotEmpty() && fromSherlock.isNotEmpty()) {
                cachedUsername = deduped
            }
            deduped
        }
    }

    @Volatile
    private var cachedUsername: List<SiteProbe>? = null

    fun cachedUsernameCount(): Int = cachedUsername?.size ?: 0

    fun cachedUsernameBreakdown(): Map<String, Int> =
        cachedUsername?.groupingBy { it.source }?.eachCount() ?: emptyMap()

    fun invalidateCache() {
        cachedUsername = null
        cachedEmail = null
        diskCache?.clear()
    }

    private fun fetch(url: String, timeoutMs: Int = 25_000): String? {
        val key = DatasetCache.keyFor(url)
        val now = System.currentTimeMillis()
        diskCache?.read(key, now)?.let { return it }

        val response = ScanHttp.get(url, timeoutMs = timeoutMs, maxBodyChars = DATASET_MAX_CHARS)
        if (response.isOk && response.body.isNotBlank()) {
            diskCache?.write(key, response.body, now)
            return response.body
        }
        // Offline: an expired copy still beats an empty database, it is just less current.
        return diskCache?.read(key, now, maxAgeMs = Long.MAX_VALUE)
    }

    internal data class SourceCount(val source: String, val sites: Int)

    private fun dedupe(sites: List<SiteProbe>, byProfile: Boolean = false): List<SiteProbe> =
        SiteKey.dedupe(sites, byProfile)

    internal fun parseWhatsMyName(json: String, sourceLabel: String = SRC_WMN): List<SiteProbe> {
        val out = ArrayList<SiteProbe>()
        try {
            val sites = JSONObject(json).optJSONArray("sites") ?: return emptyList()
            for (i in 0 until sites.length()) {
                val s = sites.optJSONObject(i) ?: continue
                if (s.has("valid") && !s.optBoolean("valid", true)) continue
                val uriCheck = s.optString("uri_check", "")
                if (!uriCheck.contains("{account}")) continue

                val postBody = s.optString("post_body", "")
                val eCode = s.optInt("e_code", 200)
                val mCode = s.optInt("m_code", 404)
                val headers = s.optJSONObject("headers").headerMap()

                out.add(
                    SiteProbe(
                        name = s.optString("name", "Unknown"),
                        category = s.optString("cat", "general"),
                        source = sourceLabel,
                        method = if (postBody.isNotEmpty()) "POST" else "GET",
                        urlTemplate = uriCheck,
                        accountMode = AccountMode.RAW,
                        profileTemplate = s.optString("uri_pretty", uriCheck).ifBlank { uriCheck },
                        headers = headers,
                        bodyTemplate = postBody.takeIf { it.isNotEmpty() },
                        foundCodes = if (eCode > 0) setOf(eCode) else emptySet(),
                        foundStrings = listOfNotNull(
                            s.optString("e_string", "").cleanSignal()
                        ),
                        missingCodes = if (mCode > 0) setOf(mCode) else emptySet(),
                        missingStrings = listOfNotNull(
                            s.optString("m_string", "").cleanSignal()
                        ),
                        missingUrls = emptyList(),
                        knownAccount = s.optJSONArray("known")?.optString(0)?.cleanSignal()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    internal fun parseMaigret(json: String): List<SiteProbe> {
        val out = ArrayList<SiteProbe>()
        try {
            val root = JSONObject(json)
            val sites = root.optJSONObject("sites") ?: root
            for (key in sites.keys()) {
                if (key.startsWith("$")) continue
                val s = sites.optJSONObject(key) ?: continue
                if (s.optBoolean("disabled", false)) continue

                val url = s.optString("url", "")
                val urlMain = s.optString("urlMain", "")
                val probeUrl = s.optString("urlProbe", "").ifBlank { url }
                if (!probeUrl.contains("{username}") && !probeUrl.contains("{}")) continue

                val checkType = s.optString("checkType", "status_code").lowercase()
                val presence = s.optStringList("presenseStrs")
                val absence = s.optStringList("absenceStrs")
                if (checkType == "message" && presence.isEmpty() && absence.isEmpty()) continue

                val template = probeUrl
                    .replace("{username}", "{account}")
                    .replace("{}", "{account}")
                    .replace("{urlMain}", urlMain.trimEnd('/'))

                val profileTemplate = url
                    .replace("{username}", "{account}")
                    .replace("{}", "{account}")
                    .replace("{urlMain}", urlMain.trimEnd('/'))
                    .ifBlank { template }

                val tags = s.optJSONArray("tags").stringList()
                val isNsfw = tags.any { tag ->
                    val lower = tag.lowercase()
                    lower == "nsfw" || lower == "porn" || lower == "adult" ||
                        lower == "webcam" || lower == "camming" || lower == "erotic" || lower == "xxx"
                }

                out.add(
                    SiteProbe(
                        name = key,
                        category = if (isNsfw) "nsfw" else (tags.firstOrNull() ?: "general"),
                        source = SRC_MAIGRET,
                        method = "GET",
                        urlTemplate = template,
                        accountMode = AccountMode.RAW,
                        profileTemplate = profileTemplate,
                        headers = s.optJSONObject("headers").headerMap(),
                        bodyTemplate = null,
                        foundCodes = if (checkType == "status_code") setOf(200) else emptySet(),
                        foundStrings = presence,
                        missingCodes = setOf(404, 410),
                        missingStrings = absence,
                        missingUrls = s.optStringList("errorUrl"),
                        knownAccount = s.optString("usernameClaimed", "").cleanSignal()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private val WEAK_SOCIAL_MARKERS = setOf(
        "username", "user", "account", "profile", "profile_", "og:title", "last_login",
        "login", "jpeg_room_image_url", "title"
    )

    /** Markers so generic that they appear on error, home and bot-check pages too. */
    private fun isWeakSocialMarker(marker: String): Boolean {
        val lower = marker.lowercase().trim()
        if (lower.isEmpty()) return true
        if (lower in WEAK_SOCIAL_MARKERS) return true
        val withoutAccount = lower.replace("{account}", "").trim('/', ' ', '_', '-', ':', '=')
        return withoutAccount.isEmpty() || withoutAccount in WEAK_SOCIAL_MARKERS
    }

    internal fun parseSocialAnalyzer(json: String): List<SiteProbe> {
        val out = ArrayList<SiteProbe>()
        try {
            val arr = JSONObject(json).optJSONArray("websites_entries") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val url = s.optString("url", "").trim()
                if (!url.contains("{username}")) continue
                val template = url.replace("{username}", "{account}")
                val detections = s.optJSONArray("detections") ?: continue
                val foundStrings = mutableListOf<String>()
                val missingStrings = mutableListOf<String>()
                for (j in 0 until detections.length()) {
                    val d = detections.optJSONObject(j) ?: continue
                    val str = d.optString("string", "").cleanSignal() ?: continue
                    when {
                        d.optString("return", "").equals("true", true) ->
                            foundStrings += str.replace("{username}", "{account}")
                        d.optString("return", "").equals("false", true) ->
                            missingStrings += str.replace("{username}", "{account}")
                    }
                }
                // Weak markers like "username" or "profile_" match error pages and generic
                // shells. Without one strong marker the site cannot support a reliable hit.
                val strongFound = foundStrings.filterNot { isWeakSocialMarker(it) }
                if (strongFound.isEmpty()) continue
                val label = hostLabel(template)
                val type = s.optString("type", "social").lowercase().ifBlank { "social" }
                val isNsfw = s.optString("nsfw", "").equals("true", true) || isAdultCategory(type)
                out.add(
                    SiteProbe(
                        name = label,
                        category = if (isNsfw) "nsfw" else type,
                        source = SRC_SOCIAL_ANALYZER,
                        method = "GET",
                        urlTemplate = template,
                        accountMode = AccountMode.RAW,
                        profileTemplate = template,
                        headers = emptyMap(),
                        bodyTemplate = null,
                        foundCodes = setOf(200),
                        foundStrings = strongFound,
                        missingCodes = setOf(404, 410),
                        missingStrings = missingStrings,
                        missingUrls = emptyList()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    internal fun parseSherlock(json: String): List<SiteProbe> {
        val out = ArrayList<SiteProbe>()
        try {
            val root = JSONObject(json)
            for (key in root.keys()) {
                if (key.startsWith("$")) continue
                val s = root.optJSONObject(key) ?: continue

                val url = s.optString("url", "")
                val probeUrl = s.optString("urlProbe", "").ifBlank { url }
                val method = s.optString("request_method", "GET").uppercase()

                val rawPayload = s.optJSONObject("request_payload")?.toString()
                    ?: s.optString("request_payload", "").cleanSignal()
                val hasPlaceholder = probeUrl.contains("{}") || url.contains("{}") ||
                    rawPayload?.contains("{}") == true
                if (!hasPlaceholder) continue

                val template = probeUrl.replace("{}", "{account}")
                val payload = rawPayload
                    ?.replace("{}", "{account}")
                    ?.takeIf { method == "POST" }

                val errorCodes = s.optIntSet("errorCode")
                val errorMsgs = s.optStringList("errorMsg")
                val errorUrls = s.optStringList("errorUrl")

                out.add(
                    SiteProbe(
                        name = key,
                        category = if (s.optBoolean("isNSFW", false)) {
                            "nsfw"
                        } else {
                            s.optJSONArray("tags").stringList().firstOrNull() ?: "general"
                        },
                        source = SRC_SHERLOCK,
                        method = if (method == "POST") "POST" else "GET",
                        urlTemplate = template,
                        accountMode = AccountMode.RAW,
                        profileTemplate = url.replace("{}", "{account}").ifBlank { template },
                        headers = s.optJSONObject("headers").headerMap(),
                        bodyTemplate = payload,
                        foundCodes = emptySet(),
                        foundStrings = emptyList(),
                        // Sherlock profiles answer HTTP 404 when no errorCode is declared.
                        missingCodes = errorCodes.ifEmpty { setOf(404, 410) },
                        missingStrings = errorMsgs,
                        missingUrls = errorUrls,
                        knownAccount = s.optString("username_claimed", "").cleanSignal()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    internal fun parseTookie(json: String): List<SiteProbe> {
        val out = ArrayList<SiteProbe>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val base = s.optString("site", "")
                if (base.isEmpty()) continue
                val nsfw = s.optString("nsfw", "false").equals("true", ignoreCase = true)
                val errorMessage = s.optString("errorMessage", "").cleanSignal()
                    ?.takeIf { !it.equals("none", ignoreCase = true) }

                out.add(
                    SiteProbe(
                        name = hostLabel(base),
                        category = if (nsfw) "nsfw" else "general",
                        source = SRC_TOOKIE,
                        method = "GET",
                        urlTemplate = base + "{account}",
                        accountMode = AccountMode.APPEND,
                        profileTemplate = base + "{account}",
                        headers = emptyMap(),
                        bodyTemplate = null,
                        foundCodes = emptySet(),
                        foundStrings = emptyList(),
                        // Tookie profile pages use the standard HTTP 404/410 for a missing account.
                        missingCodes = setOf(404, 410),
                        missingStrings = listOfNotNull(errorMessage),
                        missingUrls = emptyList()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    /**
     * Parses the Consensus-OSINT merged catalogue. Each entry carries its own detection rule:
     * `message` (a found string and/or a missing string), `status_code` (HTTP 200) or
     * `response_url`. Entries marked disabled, non-username IDs and the `profile_api` contracts
     * are skipped because the app has no matching checker for them.
     */
    internal fun parseConsensus(json: String): List<SiteProbe> {
        val out = ArrayList<SiteProbe>()
        try {
            val arr = JSONObject(json).optJSONArray("sites") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                if (s.optBoolean("disabled", false)) continue
                if (s.optCleanString("id_type") != "username") continue
                val detect = s.optJSONObject("detect") ?: continue
                val detectType = detect.optCleanString("type")?.lowercase() ?: continue
                if (detectType != "message" && detectType != "status_code" && detectType != "response_url") continue

                // Android's optString(key, fallback) returns the text "null" for a JSON null
                // (8,000+ Consensus rows write "url_probe": null), so read through the null-safe helper.
                val url = s.optCleanString("url").orEmpty()
                val probeUrl = s.optCleanString("url_probe") ?: url
                if (!probeUrl.contains("{username}")) continue
                val template = probeUrl.replace("{username}", "{account}")
                val profileTemplate = (if (url.contains("{username}")) url else probeUrl).replace("{username}", "{account}")

                val method = (s.optCleanString("method") ?: "GET").uppercase()
                val payload = if (method == "POST") {
                    s.optCleanString("payload")?.replace("{username}", "{account}")
                } else {
                    null
                }
                val category = s.optCleanString("category")?.lowercase() ?: "general"
                val nsfw = s.optBoolean("nsfw", false)
                val foundStatus = detect.optPositiveInt("found_status")
                val missingStatus = detect.optPositiveInt("missing_status")
                val missingCodes = setOf(404, 410) + setOfNotNull(missingStatus)

                out.add(
                    SiteProbe(
                        name = s.optCleanString("name") ?: hostLabel(template),
                        category = if (nsfw) "nsfw" else category,
                        source = SRC_CONSENSUS,
                        method = if (method == "POST") "POST" else "GET",
                        urlTemplate = template,
                        accountMode = AccountMode.RAW,
                        profileTemplate = profileTemplate,
                        headers = s.optJSONObject("headers").headerMap(),
                        bodyTemplate = payload,
                        foundCodes = setOf(foundStatus ?: 200),
                        foundStrings = detect.optStringList("found_strings").map { it.replace("{username}", "{account}") },
                        missingCodes = missingCodes,
                        missingStrings = detect.optStringList("missing_strings").map { it.replace("{username}", "{account}") },
                        missingUrls = emptyList(),
                        knownAccount = s.optCleanString("username_claimed")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private val UNRELIABLE_EMAIL_SITES = setOf(
        "olx", "imageshack", "picsart", "substack", "tumblr",
        "codepen", "gitlab", "replit", "figma", "imgur", "pornhub",
        "notion", "any.do", "anydo", "milanuncios", "netshoes",
        "myspace", "wattpad", "quora", "patreon", "pinterest"
    )

    suspend fun loadEmailDatabase(): List<SiteProbe> = withContext(Dispatchers.IO) {
        cachedEmail ?: run {
            val parsed = fetch(BLACKBIRD_EMAIL_URL)?.let { parseBlackbirdEmail(it) } ?: emptyList()
            val reliable = parsed.filterNot {
                it.name.trim().lowercase() in UNRELIABLE_EMAIL_SITES ||
                    isBlockedOrDeadSite(it.name, it.urlTemplate)
            }
            val merged = dedupe(CuratedEmailChecks.PROBES + reliable)
            if (parsed.isNotEmpty()) cachedEmail = merged
            merged
        }
    }

    @Volatile
    private var cachedEmail: List<SiteProbe>? = null

    internal fun parseBlackbirdEmail(json: String): List<SiteProbe> {
        val out = ArrayList<SiteProbe>()
        try {
            val sites = JSONObject(json).optJSONArray("sites") ?: return emptyList()
            for (i in 0 until sites.length()) {
                val s = sites.optJSONObject(i) ?: continue
                val uriCheck = s.optString("uri_check", "")
                val data = s.optString("data", "").cleanSignal()
                if (!uriCheck.contains("{account}") && data?.contains("{account}") != true) continue

                val op = when (s.optString("input_operation", "")) {
                    "hash-sha256" -> AccountMode.HASH_SHA256
                    "hash-md5" -> AccountMode.HASH_MD5
                    else -> AccountMode.RAW
                }
                val eCode = s.optInt("e_code", 200)
                val mCode = s.optInt("m_code", 404)
                val method = s.optString("method", "GET").uppercase()

                val siteName = s.optString("name", "Unknown")
                out.add(
                    SiteProbe(
                        name = siteName,
                        category = s.optString("cat", "general"),
                        source = SRC_BLACKBIRD,
                        method = if (method == "POST") "POST" else "GET",
                        urlTemplate = uriCheck,
                        accountMode = op,
                        profileTemplate = cleanProfileUrl(siteName, uriCheck),
                        headers = s.optJSONObject("headers").headerMap(),
                        bodyTemplate = data,
                        foundCodes = if (eCode > 0) setOf(eCode) else emptySet(),
                        foundStrings = listOfNotNull(s.optString("e_string", "").cleanSignal()),
                        missingCodes = if (mCode > 0) setOf(mCode) else emptySet(),
                        missingStrings = listOfNotNull(s.optString("m_string", "").cleanSignal()),
                        missingUrls = emptyList()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** Keep specific source records intact; profile-template cleanup may remove deep paths. */
    fun preserveSourceUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        return runCatchingCancellable {
            val uri = java.net.URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            trimmed.takeIf { scheme in setOf("http", "https") && !uri.host.isNullOrBlank() }
        }.getOrNull()
    }

    /**
     * Converts backend API / oEmbed probe URLs (from Blackbird, Sherlock, Tookie, or Curated probes)
     * into human-viewable web profile URLs before displaying or opening them in the In-App Browser.
     */
    fun cleanProfileUrl(siteName: String, rawUrl: String, accountHint: String = ""): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""

        // 1. Unwrap any oEmbed endpoint (?url=https://www.tiktok.com/@user, YouTube, SoundCloud, etc.)
        if (trimmed.contains("/oembed", ignoreCase = true) && trimmed.contains("url=")) {
            val embedded = trimmed.substringAfter("url=").substringBefore('&')
            val decoded = runCatchingCancellable { java.net.URLDecoder.decode(embedded, "UTF-8") }.getOrDefault(embedded)
            if (decoded.startsWith("http")) {
                return decoded
            }
        }

        val lower = trimmed.lowercase()
        val handle = accountHint.trim().removePrefix("@").ifBlank {
            trimmed.substringBefore('?').trimEnd('/').substringAfterLast('/').removePrefix("@")
        }

        // 2. Rewrite known JSON / XML / Syndication probe endpoints to human profile pages
        return when {
            // 1. Fix RuneScape raw highscores / stats JSON endpoint -> open official RuneScape player profile / highscores page
            lower.contains("runescape.com") && (lower.contains("index_lite") || lower.contains("json") || lower.contains("api")) ->
                "https://apps.runescape.com/runemetrics/app/overview/player/$handle"

            // 2. Fix Sketchfab internal API / search probe -> open official Sketchfab user profile
            lower.contains("sketchfab.com") -> {
                val cleanUser = trimmed.substringAfter("sketchfab.com/").substringBefore('/').substringBefore('?').ifBlank { handle }
                "https://sketchfab.com/$cleanUser"
            }

            "discords.com/api-v2/bio/details/" in lower -> {
                val user = trimmed.substringAfter("/bio/details/").substringBefore('?').substringBefore('/').ifBlank { handle }
                if (user.isNotBlank()) "https://discords.com/bio/p/$user" else "https://discord.bio/"
            }
            "tryhackme.com/api/v2/public-profile" in lower ->
                "https://tryhackme.com/p/${trimmed.substringAfter("username=").substringBefore('&')}"
            "crates.io/api/v1/users/" in lower ->
                "https://crates.io/users/$handle"
            "api.modrinth.com/v2/user/" in lower ->
                "https://modrinth.com/user/$handle"
            "api.monkeytype.com/users/" in lower ->
                "https://monkeytype.com/profile/${trimmed.substringAfter("/users/").substringBefore('/')}"
            "codewars.com/api/v1/users/" in lower ->
                "https://www.codewars.com/users/$handle"
            "kick.com/api/v2/channels/" in lower ->
                "https://kick.com/$handle"
            "api.mixcloud.com/" in lower ->
                "https://www.mixcloud.com/$handle/"
            "keybase.io/_/api/1.0/user/lookup" in lower ->
                "https://keybase.io/${trimmed.substringAfter("usernames=").substringBefore('&')}"
            "tiktok.com" in lower && "/oembed" in lower ->
                "https://www.tiktok.com/@$handle"
            "syndication.twitter.com" in lower ->
                "https://x.com/$handle"
            "reddit.com/user/" in lower && lower.endsWith("/about.json") ->
                trimmed.removeSuffix("/about.json").removeSuffix("about.json")
            "steamcommunity.com/id/" in lower && lower.endsWith("?xml=1") ->
                trimmed.substringBefore("?xml=1")
            "duolingo.com/2017-06-30/users" in lower ->
                "https://www.duolingo.com/profile/${trimmed.substringAfter("username=").substringBefore('&')}"
            "public.api.bsky.app" in lower ->
                "https://bsky.app/profile/${trimmed.substringAfter("actor=").substringBefore('&')}"
            "mastodon.social/api/v1/accounts/lookup" in lower ->
                "https://mastodon.social/@${trimmed.substringAfter("acct=").substringBefore('&')}"
            "lichess.org/api/user/" in lower ->
                "https://lichess.org/@/$handle"
            "api.chess.com/pub/player/" in lower ->
                "https://www.chess.com/member/$handle"
            "dev.to/api/users/by_username" in lower ->
                "https://dev.to/${trimmed.substringAfter("url=").substringBefore('&')}"
            "hacker-news.firebaseio.com/v0/user/" in lower ->
                "https://news.ycombinator.com/user?id=${handle.removeSuffix(".json")}"
            "hub.docker.com/v2/users/" in lower ->
                "https://hub.docker.com/u/$handle"
            "vimeo.com/api/v2/" in lower ->
                "https://vimeo.com/${trimmed.substringAfter("/api/v2/").substringBefore('/')}"
            "api.dailymotion.com/user/" in lower ->
                "https://www.dailymotion.com/$handle"
            "api.scratch.mit.edu/users/" in lower ->
                "https://scratch.mit.edu/users/$handle"
            "en.gravatar.com/" in lower && lower.endsWith(".json") ->
                "https://gravatar.com/${handle.removeSuffix(".json")}"
            // Email-registration probes call signup APIs. "Check these yourself" must open a
            // human page (sign in or home), not the JSON endpoint that refuses a browser GET.
            "eventbrite.com/api/" in lower ->
                "https://www.eventbrite.com/"
            "auth.services.adobe.com/signin/" in lower ->
                "https://account.adobe.com/"
            "strava.com/athletes/email_unique" in lower ->
                "https://www.strava.com/login"
            "seguro.elmundo.es/ueregistro" in lower ->
                "https://www.elmundo.es/"
            "chess.com/callback/email/available" in lower ->
                "https://www.chess.com/login"
            else -> trimmed
        }
    }

    private fun sanitizeProfile(template: String): String = cleanProfileUrl("", template)

    private fun hostLabel(url: String): String =
        url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            .substringBefore('/').substringBefore('?').ifBlank { url }

    private fun String.cleanSignal(): String? {
        val v = trim()
        return v.takeIf { it.isNotEmpty() && it != "null" && it != "none" }
    }

    private fun JSONObject?.headerMap(): Map<String, String> {
        val obj = this ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (key in obj.keys()) {
            obj.optString(key, "").cleanSignal()?.let { map[key] = it }
        }
        return map
    }

    private fun JSONArray?.stringList(): List<String> {
        val arr = this ?: return emptyList()
        val list = ArrayList<String>()
        for (i in 0 until arr.length()) {
            arr.opt(i)?.toString()?.cleanSignal()?.let { list.add(it) }
        }
        return list
    }

    private fun JSONObject?.optIntSet(key: String): Set<Int> {
        val obj = this ?: return emptySet()
        if (!obj.has(key) || obj.isNull(key)) return emptySet()
        val arr = obj.optJSONArray(key)
        if (arr != null) {
            val out = LinkedHashSet<Int>()
            for (i in 0 until arr.length()) {
                val v = arr.optInt(i, -1)
                if (v > 0) out.add(v)
            }
            return out
        }
        val single = obj.optInt(key, -1)
        return if (single > 0) setOf(single) else emptySet()
    }

    private fun JSONObject?.optStringList(key: String): List<String> {
        val obj = this ?: return emptyList()
        if (!obj.has(key) || obj.isNull(key)) return emptyList()
        obj.optJSONArray(key)?.let { return it.stringList() }
        return listOfNotNull(obj.optString(key, "").cleanSignal())
    }

    /** An HTTP status value from JSON, or null when the field is absent, null or not a real code. */
    private fun JSONObject.optPositiveInt(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return optInt(key, -1).takeIf { it in 100..599 }
    }

}

/**
 * Reads a string field, treating a JSON null, blank, "null" and "none" as absent. Android's
 * `optString(key, fallback)` returns the literal word "null" for a JSON null, unlike the
 * desktop org.json used by unit tests.
 */
internal fun JSONObject?.optCleanString(key: String): String? {
    val obj = this ?: return null
    if (!obj.has(key) || obj.isNull(key)) return null
    return obj.optString(key, "").trim().takeIf { it.isNotEmpty() && it != "null" && it != "none" }
}
