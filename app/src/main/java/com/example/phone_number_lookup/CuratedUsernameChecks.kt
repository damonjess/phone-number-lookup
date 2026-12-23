package com.example.phone_number_lookup

import com.example.phone_number_lookup.OsintDatasets.SRC_CURATED

/**
 * Curated, API-first username probes that override broken or bot-blocked HTML entries
 * from WhatsMyName, Sherlock, and Tookie.
 */
object CuratedUsernameChecks {

    val PROBES: List<SiteProbe> = listOf(
        github(),
        reddit(),
        instagram(),
        facebook(),
        threads(),
        snapchat(),
        twitterX(),
        bluesky(),
        tiktok(),
        youtube(),
        steam(),
        twitch(),
        chessCom(),
        lichess(),
        gitlab(),
        keybase(),
        soundcloud(),
        vimeo(),
        dailymotion(),
        devTo(),
        hackerNews(),
        duolingo(),
        mastodonSocial(),
        gravatar(),
        myFitnessPal(),
        strava(),
        medium(),
        telegram(),
        minecraft(),
        scratch(),
        dockerHub(),
        letterboxd(),
        pinterest(),
        linktree(),
        substack(),
        kick(),
        kofi(),
        buyMeACoffee(),
        gumroad(),
        patreon(),
        huggingFace(),
        replit(),
        leetcode(),
        tryHackMe(),
        pypi(),
        npm(),
        cratesIo(),
        hashnode(),
        lastFm(),
        bandcamp(),
        mixcloud(),
        myAnimeList(),
        untappd(),
        behance(),
        dribbble(),
        giphy(),
        roblox(),
        wikipedia(),
        rubyGems()
    )

    private fun instagram() = SiteProbe(
        name = "Instagram",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.instagram.com/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.instagram.com/{account}/",
        headers = mapOf(
            "Accept" to "text/html,application/xhtml+xml",
            "Accept-Language" to "en-GB,en;q=0.9"
        ),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("(@{account})", "instagram.com/{account}", "\"username\":\"{account}\""),
        missingCodes = setOf(404),
        missingStrings = listOf(
            "Sorry, this page isn't available",
            "Page Not Found",
            "<title>Instagram</title>",
            "<title>Login • Instagram</title>"
        ),
        missingUrls = listOf("instagram.com/accounts/login")
    )

    private fun facebook() = SiteProbe(
        name = "Facebook",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.facebook.com/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.facebook.com/{account}",
        headers = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "en-GB,en;q=0.9"
        ),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf(
            "facebook.com/{account}\"",
            "facebook.com/{account}/\"",
            "facebook.com\\/{account}",
            "\"vanity\":\"{account}\"",
            "fb://profile/",
            "fb://page/"
        ),
        missingCodes = setOf(404),
        missingStrings = listOf(
            "This content isn't available right now",
            "The link you followed may be broken",
            "Page Not Found"
        ),
        missingUrls = emptyList()
    )

    private fun threads() = SiteProbe(
        name = "Threads",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.threads.com/@{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.threads.com/@{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("(@{account})", "threads.com/@{account}", "threads.net/@{account}", "\"username\":\"{account}\""),
        missingCodes = setOf(404),
        missingStrings = listOf(
            "Sorry, this page isn't available",
            "Page not found",
            "<title>Threads</title>"
        ),
        missingUrls = emptyList()
    )

    private fun snapchat() = SiteProbe(
        name = "Snapchat",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.snapchat.com/add/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.snapchat.com/add/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("on Snapchat!", "\"snapcodeImageUrl\""),
        missingCodes = setOf(404),
        missingStrings = listOf("Sorry, This Content Was Not Found", "Page Not Found"),
        missingUrls = emptyList()
    )

    private fun twitterX() = SiteProbe(
        name = "X / Twitter",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://syndication.twitter.com/srv/timeline-profile/screen-name/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://x.com/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml,application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"screen_name\":\"{account}\"", "twitter.com/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf(
            "This account doesn’t exist",
            "User is suspended",
            "\"entries\":[]",
            "\"user\":null"
        ),
        missingUrls = emptyList()
    )

    private fun github() = SiteProbe(
        name = "GitHub",
        category = "coding",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.github.com/users/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://github.com/{account}",
        headers = mapOf("Accept" to "application/vnd.github+json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"login\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"Not Found\""),
        missingUrls = emptyList()
    )

    private fun reddit() = SiteProbe(
        name = "Reddit",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.reddit.com/user/{account}/about.json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.reddit.com/user/{account}",
        headers = mapOf(
            "Accept" to "application/json",
            "User-Agent" to "android:com.example.phone_number_lookup:v2.0 (by /u/osint_scanner)"
        ),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"kind\": \"t2\"", "\"kind\":\"t2\""),
        missingCodes = setOf(404),
        missingStrings = listOf("\"error\": 404", "\"error\":404", "\"is_suspended\": true", "\"message\": \"Not Found\""),
        missingUrls = emptyList()
    )

    private fun bluesky() = SiteProbe(
        name = "Bluesky",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://public.api.bsky.app/xrpc/app.bsky.actor.getProfile?actor={account}.bsky.social",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://bsky.app/profile/{account}.bsky.social",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"did\":"),
        missingCodes = setOf(400, 404),
        missingStrings = listOf("Profile not found", "InvalidRequest"),
        missingUrls = emptyList()
    )

    private fun tiktok() = SiteProbe(
        name = "TikTok",
        category = "video",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.tiktok.com/@{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.tiktok.com/@{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"uniqueId\":\"{account}\""),
        missingCodes = setOf(404),
        missingStrings = listOf("\"statusCode\":10221", "\"statusCode\":10202", "Couldn't find this account"),
        missingUrls = emptyList()
    )

    private fun youtube() = SiteProbe(
        name = "YouTube",
        category = "video",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.youtube.com/oembed?url=https://www.youtube.com/@{account}&format=json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.youtube.com/@{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"author_name\":"),
        missingCodes = setOf(400, 404),
        missingStrings = listOf("Not Found", "Bad Request"),
        missingUrls = emptyList()
    )

    private fun steam() = SiteProbe(
        name = "Steam",
        category = "gaming",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://steamcommunity.com/id/{account}?xml=1",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://steamcommunity.com/id/{account}",
        headers = mapOf("Accept" to "application/xml,text/xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("<steamID64>"),
        missingCodes = setOf(404),
        missingStrings = listOf("The specified profile could not be found"),
        missingUrls = emptyList()
    )

    // Twitch pages are client-rendered and echo the requested handle in canonical/alternate
    // links even for missing accounts, so HTML markers cannot tell real profiles apart.
    // The public GraphQL lookup returns "user": null for a missing login.
    private fun twitch() = SiteProbe(
        name = "Twitch",
        category = "video",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://gql.twitch.tv/gql",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.twitch.tv/{account}",
        headers = mapOf(
            "Client-ID" to "kimne78kx3ncx6brgo4mv6wki5h1ko",
            "Content-Type" to "application/json",
            "Accept" to "application/json"
        ),
        bodyTemplate = """{"query":"query { user(login: \"{account}\") { id login displayName } }"}""",
        foundCodes = setOf(200),
        foundStrings = listOf("\"login\":\""),
        // Only the explicit "user":null marker means missing; an unexpected 200 payload
        // (for example a GraphQL error) stays UNKNOWN.
        missingCodes = emptySet(),
        missingStrings = listOf("\"user\":null"),
        missingUrls = emptyList()
    )

    private fun chessCom() = SiteProbe(
        name = "Chess.com",
        category = "gaming",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.chess.com/pub/player/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.chess.com/member/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"player_id\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("User not found"),
        missingUrls = emptyList()
    )

    private fun lichess() = SiteProbe(
        name = "Lichess",
        category = "gaming",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://lichess.org/api/user/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://lichess.org/@/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"username\":"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )

    private fun gitlab() = SiteProbe(
        name = "GitLab",
        category = "coding",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://gitlab.com/api/v4/users?username={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://gitlab.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"username\":\""),
        missingCodes = setOf(404),
        missingStrings = listOf("[]"),
        missingUrls = emptyList()
    )

    private fun keybase() = SiteProbe(
        name = "Keybase",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://keybase.io/_/api/1.0/user/lookup.json?usernames={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://keybase.io/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"basics\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"them\":[null]"),
        missingUrls = emptyList()
    )

    private fun soundcloud() = SiteProbe(
        name = "SoundCloud",
        category = "music",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://soundcloud.com/oembed?url=https://soundcloud.com/{account}&format=json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://soundcloud.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"author_name\":"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )

    private fun vimeo() = SiteProbe(
        name = "Vimeo",
        category = "video",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://vimeo.com/api/v2/{account}/info.json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://vimeo.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"display_name\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("not found"),
        missingUrls = emptyList()
    )

    private fun dailymotion() = SiteProbe(
        name = "Dailymotion",
        category = "video",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.dailymotion.com/user/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.dailymotion.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"screenname\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"error\":"),
        missingUrls = emptyList()
    )

    private fun devTo() = SiteProbe(
        name = "DEV Community",
        category = "coding",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://dev.to/api/users/by_username?url={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://dev.to/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"username\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"error\":"),
        missingUrls = emptyList()
    )

    private fun hackerNews() = SiteProbe(
        name = "HackerNews",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://hacker-news.firebaseio.com/v0/user/{account}.json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://news.ycombinator.com/user?id={account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"id\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("null"),
        missingUrls = emptyList()
    )

    private fun duolingo() = SiteProbe(
        name = "Duolingo",
        category = "hobby",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.duolingo.com/2017-06-30/users?username={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.duolingo.com/profile/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"streak\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"users\":[]"),
        missingUrls = emptyList()
    )

    private fun mastodonSocial() = SiteProbe(
        name = "Mastodon (mastodon.social)",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://mastodon.social/api/v1/accounts/lookup?acct={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://mastodon.social/@{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"acct\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("Record not found"),
        missingUrls = emptyList()
    )

    private fun gravatar() = SiteProbe(
        name = "Gravatar",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://en.gravatar.com/{account}.json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://gravatar.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"preferredUsername\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("User not found"),
        missingUrls = emptyList()
    )

    private fun myFitnessPal() = SiteProbe(
        name = "MyFitnessPal",
        category = "hobby",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.myfitnesspal.com/profile/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.myfitnesspal.com/profile/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("This Username Is Invalid", "Page Not Found"),
        missingUrls = emptyList()
    )

    private fun strava() = SiteProbe(
        name = "Strava",
        category = "hobby",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.strava.com/athletes/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.strava.com/athletes/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("strava.com/athletes/"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page Not Found"),
        missingUrls = emptyList()
    )

    private fun medium() = SiteProbe(
        name = "Medium",
        category = "blog",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://medium.com/feed/@{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://medium.com/@{account}",
        headers = mapOf("Accept" to "application/rss+xml,application/xml,text/xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("<rss", "<channel>"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )

    private fun telegram() = SiteProbe(
        name = "Telegram",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://t.me/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://t.me/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("tgme_page_title"),
        missingCodes = setOf(404),
        missingStrings = listOf("tgme_icon_user", "tgme_page_icon_user", "noindex, nofollow"),
        missingUrls = emptyList()
    )

    private fun minecraft() = SiteProbe(
        name = "Minecraft",
        category = "gaming",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.mojang.com/users/profiles/minecraft/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://namemc.com/profile/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"id\""),
        missingCodes = setOf(204, 404),
        missingStrings = listOf("Couldn't find any profile"),
        missingUrls = emptyList()
    )

    private fun scratch() = SiteProbe(
        name = "Scratch",
        category = "coding",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.scratch.mit.edu/users/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://scratch.mit.edu/users/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"history\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"code\":\"ResourceNotFound\""),
        missingUrls = emptyList()
    )

    private fun dockerHub() = SiteProbe(
        name = "Docker Hub",
        category = "coding",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://hub.docker.com/v2/users/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://hub.docker.com/u/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"username\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("Object not found"),
        missingUrls = emptyList()
    )

    private fun letterboxd() = SiteProbe(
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
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )

    private fun pinterest() = SiteProbe(
        name = "Pinterest",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.pinterest.com/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.pinterest.com/{account}/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"username\":\"{account}\""),
        missingCodes = setOf(404),
        missingStrings = listOf("User not found"),
        missingUrls = emptyList()
    )

    private fun linktree() = SiteProbe(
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
        foundStrings = listOf("\"username\":\"{account}\""),
        missingCodes = setOf(404),
        missingStrings = listOf("The page you’re looking for doesn’t exist"),
        missingUrls = emptyList()
    )

    private fun substack() = SiteProbe(
        name = "Substack",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://substack.com/@{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://substack.com/@{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("substack.com/@"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page not found"),
        missingUrls = emptyList()
    )

    private fun kick() = SiteProbe(
        name = "Kick",
        category = "gaming",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://kick.com/api/v2/channels/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://kick.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"id\":", "\"user\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("Not Found"),
        missingUrls = emptyList()
    )

    private fun kofi() = SiteProbe(
        name = "Ko-fi",
        category = "creator",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://ko-fi.com/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://ko-fi.com/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("ko-fi.com/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page Not Found"),
        missingUrls = emptyList()
    )

    private fun buyMeACoffee() = SiteProbe(
        name = "BuyMeACoffee",
        category = "creator",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://buymeacoffee.com/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://buymeacoffee.com/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("buymeacoffee.com/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page not found"),
        missingUrls = emptyList()
    )

    private fun gumroad() = SiteProbe(
        name = "Gumroad",
        category = "creator",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://{account}.gumroad.com",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://{account}.gumroad.com",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("gumroad.com"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page not found"),
        missingUrls = emptyList()
    )

    private fun patreon() = SiteProbe(
        name = "Patreon",
        category = "creator",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.patreon.com/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.patreon.com/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("patreon.com/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("This page could not be found"),
        missingUrls = emptyList()
    )

    private fun huggingFace() = SiteProbe(
        name = "HuggingFace",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://huggingface.co/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://huggingface.co/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("huggingface.co/"),
        missingCodes = setOf(404),
        missingStrings = listOf("404"),
        missingUrls = emptyList()
    )

    private fun replit() = SiteProbe(
        name = "Replit",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://replit.com/@{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://replit.com/@{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("replit.com/@{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Not Found"),
        missingUrls = emptyList()
    )

    private fun leetcode() = SiteProbe(
        name = "LeetCode",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://leetcode.com/u/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://leetcode.com/u/{account}/",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("leetcode.com/u/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page Not Found"),
        missingUrls = emptyList()
    )

    private fun tryHackMe() = SiteProbe(
        name = "TryHackMe",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://tryhackme.com/api/v2/public-profile?username={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://tryhackme.com/r/p/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"status\":\"success\""),
        missingCodes = setOf(404),
        missingStrings = listOf("false", "not found"),
        missingUrls = emptyList()
    )

    private fun pypi() = SiteProbe(
        name = "PyPI",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://pypi.org/user/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://pypi.org/user/{account}/",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("pypi.org/user/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("We looked everywhere"),
        missingUrls = emptyList()
    )

    private fun npm() = SiteProbe(
        name = "npm",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.npmjs.com/~{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.npmjs.com/~{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("npmjs.com/~{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Not Found"),
        missingUrls = emptyList()
    )

    private fun cratesIo() = SiteProbe(
        name = "Crates.io",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://crates.io/api/v1/users/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://crates.io/users/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"user\":{"),
        missingCodes = setOf(404),
        missingStrings = listOf("errors", "404"),
        missingUrls = emptyList()
    )

    private fun hashnode() = SiteProbe(
        name = "Hashnode",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://hashnode.com/@{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://hashnode.com/@{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("hashnode.com/@{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("404", "Page not found"),
        missingUrls = emptyList()
    )

    private fun lastFm() = SiteProbe(
        name = "Last.fm",
        category = "music",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.last.fm/user/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.last.fm/user/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("last.fm/user/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page Not Found"),
        missingUrls = emptyList()
    )

    private fun bandcamp() = SiteProbe(
        name = "Bandcamp",
        category = "music",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://bandcamp.com/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://bandcamp.com/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("bandcamp.com/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Sorry, that something isn’t here"),
        missingUrls = emptyList()
    )

    private fun mixcloud() = SiteProbe(
        name = "Mixcloud",
        category = "music",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.mixcloud.com/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.mixcloud.com/{account}/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"username\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("ResourceNotFound", "404"),
        missingUrls = emptyList()
    )

    private fun myAnimeList() = SiteProbe(
        name = "MyAnimeList",
        category = "hobby",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://myanimelist.net/profile/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://myanimelist.net/profile/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("myanimelist.net/profile/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("404 Not Found"),
        missingUrls = emptyList()
    )

    private fun untappd() = SiteProbe(
        name = "Untappd",
        category = "hobby",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://untappd.com/user/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://untappd.com/user/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("untappd.com/user/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page Not Found"),
        missingUrls = emptyList()
    )

    private fun behance() = SiteProbe(
        name = "Behance",
        category = "design",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.behance.net/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.behance.net/{account}",
        headers = mapOf(
            "Accept" to "text/html,application/xhtml+xml",
            "Cookie" to "ilo0=true; bcp=e1000000-0000-4000-8000-000000000001"
        ),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("behance.net/{account}", "\"entityOwners\":[{\"username"),
        missingCodes = setOf(404),
        missingStrings = listOf("Oops! We can’t find that page", "\"entityOwners\":[]"),
        missingUrls = emptyList()
    )

    private fun dribbble() = SiteProbe(
        name = "Dribbble",
        category = "design",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://dribbble.com/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://dribbble.com/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("dribbble.com/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Whoops, that page is gone"),
        missingUrls = emptyList()
    )

    private fun giphy() = SiteProbe(
        name = "Giphy",
        category = "media",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://giphy.com/channel/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://giphy.com/channel/{account}",
        headers = mapOf("Accept" to "text/html,application/xhtml+xml"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("giphy.com/channel/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Oops! There’s nothing here"),
        missingUrls = emptyList()
    )

    private fun roblox() = SiteProbe(
        name = "Roblox",
        category = "gaming",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://users.roblox.com/v1/usernames/users",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.roblox.com/search/users?keyword={account}",
        headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json"
        ),
        bodyTemplate = """{"usernames":["{account}"],"excludeBannedUsers":false}""",
        foundCodes = setOf(200),
        foundStrings = listOf("\"requestedUsername\""),
        missingCodes = setOf(404),
        missingStrings = listOf("\"data\":[]", "\"data\": []"),
        missingUrls = emptyList()
    )

    private fun wikipedia() = SiteProbe(
        name = "Wikipedia",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://en.wikipedia.org/w/api.php?action=query&meta=globaluserinfo&guiuser={account}&format=json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://en.wikipedia.org/wiki/User:{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"globaluserinfo\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"missing\":"),
        missingUrls = emptyList()
    )

    private fun rubyGems() = SiteProbe(
        name = "RubyGems",
        category = "coding",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://rubygems.org/api/v1/owners/{account}/gems.json",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://rubygems.org/profiles/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = emptyList(),
        missingCodes = setOf(404),
        missingStrings = listOf("Owner could not be found"),
        missingUrls = emptyList()
    )
}

fun checkFediverseAccount(instanceHost: String, username: String): HttpResponse {
    val cleanHost = instanceHost.removePrefix("https://").removeSuffix("/")
    val url = "https://$cleanHost/api/v1/accounts/lookup?acct=${ScanHttp.encode(username)}"
    return ScanHttp.get(
        url = url,
        timeoutMs = 8_000,
        headers = mapOf("Accept" to "application/json")
    )
}
