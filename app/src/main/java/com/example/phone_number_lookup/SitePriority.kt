package com.example.phone_number_lookup

object SitePriority {

    private val TOP_SITES = listOf(
        "instagram", "facebook", "x", "xcom", "twitter", "tiktok", "youtube", "reddit", "github", "linkedin",
        "snapchat", "pinterest", "twitch", "steam", "steamcommunity", "spotify", "discord", "telegram",
        "soundcloud", "medium", "tumblr", "threads", "bluesky", "mastodon", "vk", "flickr", "vimeo",
        "patreon", "quora", "gitlab", "stackoverflow", "deviantart", "behance", "dribbble", "wordpress",
        "ebay", "etsy", "paypal", "cashapp", "venmo", "roblox", "xbox", "playstation", "epicgames",
        "chesscom", "lichess", "strava", "goodreads", "duolingo", "kaggle", "bandcamp", "lastfm", "imgur",
        "keybase", "hackernews", "devcommunity", "dockerhub", "minecraft", "scratch", "letterboxd", "linktree"
    )

    private val TOP_RANK: Map<String, Int> = TOP_SITES.withIndex().associate { (i, name) -> name to i }

    /**
     * Curated adult sites that answer reliably. They rank after the mainstream top sites so
     * Quick, Standard and Full scans all include them, while the Quick scan keeps its main
     * social and developer sites first.
     */
    internal val ADULT_PRIORITY = listOf(
        "Pornhub (Pornstar)", "Pornhub (Model)", "XVideos", "XNXX", "xHamster",
        "xHamster (Pornstar)", "Stripchat", "Fansly", "Coomer (OnlyFans)", "RedGIFs", "EPORNER", "TNAFlix",
        "Pornpics", "WatchMeMore", "Arsmate", "InkBunny", "SlackHoles", "cowboys4angels",
        "datezone", "zmarsa.com", "MUYZORRAS", "sukebei.nyaa.si", "Zbiornik", "Kaufmich",
        "FabSwingers", "XPaja"
    )
    private const val ADULT_BASE_RANK = 60

    private val ADULT_RANK: Map<String, Int> = buildMap {
        ADULT_PRIORITY.forEachIndexed { index, name ->
            val key = normalise(name)
            if (key !in this) put(key, index)
        }
    }

    internal fun adultPriority(name: String): Int? = ADULT_RANK[normalise(name)]

    private val DEMOTED_MARKERS = listOf("archiv", "imginn", "wayback", "scraper", "mirror")

    private const val PREFIX_MIN_LENGTH = 6
    private const val CATEGORY_BASE = 1_000

    internal fun normalise(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }

    internal fun topRank(name: String): Int? {
        val lower = name.lowercase()
        if (DEMOTED_MARKERS.any { it in lower }) return null
        val n = normalise(name)
        TOP_RANK[n]?.let { return it }
        // Only allow a bare domain suffix after the key ("github.com", "mastodon.social"), so
        // self-hosted clones such as "gitlab.genealogy.net" or "Mastodon-social_tchncs" are not
        // promoted ahead of the real platforms.
        return TOP_SITES.withIndex()
            .firstOrNull { (_, key) ->
                key.length >= PREFIX_MIN_LENGTH && n.startsWith(key) && n.removePrefix(key) in DOMAIN_SUFFIXES
            }
            ?.index
    }

    private val DOMAIN_SUFFIXES = setOf(
        "com", "net", "org", "io", "co", "tv", "gg", "me", "app", "social", "dev", "fm", "to",
        "couk", "comau", "ru", "de"
    )

    internal fun categoryWeight(category: String): Int {
        val c = category.lowercase()
        return when {
            "archiv" in c -> 30
            // Adult sites rank beside general social sites, so the larger upstream adult
            // catalogue also appears in Standard scans instead of only at the end of Full.
            "nsfw" in c || c.startsWith("xx") || "adult" in c -> 0
            "social" in c -> 0
            "video" in c || "stream" in c -> 1
            "gaming" in c || "game" in c -> 2
            "coding" in c || "tech" in c || "dev" in c -> 3
            "music" in c -> 4
            "image" in c || "photo" in c || "art" in c -> 5
            "shop" in c || "financ" in c || "crypto" in c -> 6
            "blog" in c || "forum" in c || "hobby" in c || "business" in c || "job" in c -> 7
            else -> 8
        }
    }

    fun rank(site: SiteProbe): Int {
        val tr = topRank(site.name)
        if (tr != null) {
            return if (site.source == OsintDatasets.SRC_CURATED) tr - 100 else tr
        }
        if (site.source == OsintDatasets.SRC_CURATED) {
            adultPriority(site.name)?.let { return ADULT_BASE_RANK + it }
        }
        return CATEGORY_BASE + categoryWeight(site.category)
    }

    private class RankedSite(val rank: Int, val name: String, val site: SiteProbe)

    fun prioritise(sites: List<SiteProbe>): List<SiteProbe> {
        if (sites.size <= 1) return sites
        // Work out each site's rank once. Calling rank() from the comparator would repeat
        // its top-site scan on every comparison (n log n times for a full sweep).
        val ranked = ArrayList<RankedSite>(sites.size)
        for (site in sites) ranked.add(RankedSite(rank(site), site.name.lowercase(), site))
        ranked.sortWith(compareBy({ it.rank }, { it.name }))
        return ranked.map { it.site }
    }

    /**
     * Sites for the extra spelling pass in [UsernameScanner.scanWithVariants]: the top sites
     * plus every curated adult probe (names with spaces or hyphens often differ on adult sites,
     * for example "mia-khalifa" on Pornhub and xHamster).
     */
    fun variantSites(sites: List<SiteProbe>, limit: Int): List<SiteProbe> {
        val ordered = prioritise(sites)
        val top = if (limit <= 0) emptyList() else ordered.take(limit)
        val topNames = top.map { it.name.trim().lowercase() }.toSet()
        val adult = sites
            .filter {
                it.source == OsintDatasets.SRC_CURATED &&
                    adultPriority(it.name) != null &&
                    it.name.trim().lowercase() !in topNames
            }
            .sortedBy { adultPriority(it.name) ?: Int.MAX_VALUE }
        return top + adult
    }
}
