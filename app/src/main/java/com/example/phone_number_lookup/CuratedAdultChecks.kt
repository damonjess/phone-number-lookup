package com.example.phone_number_lookup

import com.example.phone_number_lookup.OsintDatasets.SRC_CURATED

/**
 * Verified adult-site username probes.
 *
 * Upstream adult entries are often out of date, bot-walled or redirect to a homepage for every
 * name. Each probe here was checked against a live account and a made-up control name. Sites
 * that sit behind bot walls, age checks or soft-404 homepages are listed in
 * [OsintDatasets.DEAD_OR_BLOCKED_DOMAINS] instead.
 */
object CuratedAdultChecks {

    val PROBES: List<SiteProbe> = listOf(
        pornhubPornstar(),
        pornhubModel(),
        xvideos(),
        xnxx(),
        xHamster(),
        xHamsterPornstar(),
        stripchat(),
        fansly(),
        coomer(),
        redGifs(),
        eporner(),
        tnaflix(),
        pornpics(),
        watchMeMore(),
        arsmate(),
        inkBunny(),
        slackHoles(),
        cowboys4Angels(),
        datezone(),
        zmarsa(),
        muyzorras(),
        sukebei(),
        zbiornik(),
        kaufmich(),
        fabSwingers(),
        xpaja()
    )

    private fun pornhubPornstar() = SiteProbe(
        name = "Pornhub (Pornstar)",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.pornhub.com/pornstar/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.pornhub.com/pornstar/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("class=\"topProfileHeader\""),
        missingCodes = setOf(301, 302, 404),
        missingStrings = listOf("<title>Page Not Found</title>"),
        missingUrls = emptyList(),
        knownAccount = "riley-reid"
    )

    private fun pornhubModel() = SiteProbe(
        name = "Pornhub (Model)",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.pornhub.com/model/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.pornhub.com/model/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("class=\"topProfileHeader\""),
        missingCodes = setOf(301, 302, 404),
        missingStrings = listOf("<title>Page Not Found</title>"),
        missingUrls = emptyList(),
        knownAccount = "sexyc4u"
    )

    private fun xvideos() = SiteProbe(
        name = "XVideos",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.xvideos.com/profiles/{account}/feed/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.xvideos.com/profiles/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"result\":true"),
        missingCodes = setOf(404, 410),
        missingStrings = listOf("\"message\":\"Unknown user\""),
        missingUrls = emptyList()
    )

    private fun xnxx() = SiteProbe(
        name = "XNXX",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.xnxx.com/mobile/profile/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.xnxx.com/mobile/profile/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("<table id=\"profile\">"),
        missingCodes = setOf(400, 404),
        missingStrings = listOf("<title>Bad request"),
        missingUrls = emptyList(),
        knownAccount = "lia-lin"
    )

    private fun xHamster() = SiteProbe(
        name = "xHamster",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://xhamster.com/users/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://xhamster.com/users/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        // The profile page renders in JavaScript and its old text marker is gone. A missing
        // user answers 404, which is the site's own signal that the account does not exist.
        foundCodes = setOf(200),
        foundStrings = emptyList(),
        missingCodes = setOf(404),
        missingStrings = listOf("User not found</title>", "User not found"),
        missingUrls = emptyList(),
        knownAccount = "john"
    )

    private fun xHamsterPornstar() = SiteProbe(
        name = "xHamster (Pornstar)",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://xhamster.com/pornstars/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://xhamster.com/pornstars/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/pornstars/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Page not found"),
        missingUrls = emptyList()
    )

    private fun stripchat() = SiteProbe(
        name = "Stripchat",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://stripchat.com/api/front/users/checkUsername?username={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://stripchat.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(400),
        foundStrings = listOf("\"error\":\"This username already exists\""),
        missingCodes = setOf(200),
        missingStrings = listOf("[]"),
        missingUrls = emptyList(),
        knownAccount = "DulcieRichard"
    )

    private fun fansly() = SiteProbe(
        name = "Fansly",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://apiv3.fansly.com/api/v1/account?usernames={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://fansly.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"id\":"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"response\":[]", "\"response\": []"),
        missingUrls = emptyList(),
        knownAccount = "Mikomin"
    )

    private fun coomer() = SiteProbe(
        name = "Coomer (OnlyFans)",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        // Coomer serves one page for the whole SPA, so profile existence comes from its API.
        // The API key is the lowercase onlyfans username. DDoS-Guard refuses JSON Accept, but
        // lets requests through when they ask for text/css.
        urlTemplate = "https://coomer.st/api/v1/onlyfans/user/{account}/profile",
        accountMode = AccountMode.LOWERCASE,
        profileTemplate = "https://coomer.st/onlyfans/user/{account}",
        headers = mapOf("Accept" to "text/css"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"service\":\"onlyfans\""),
        missingCodes = setOf(404),
        missingStrings = listOf("Creator not found."),
        missingUrls = emptyList(),
        knownAccount = "amouranth"
    )

    private fun redGifs() = SiteProbe(
        name = "RedGIFs",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.redgifs.com/v1/users/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.redgifs.com/users/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"name\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"status\":404"),
        missingUrls = emptyList(),
        knownAccount = "Jose-Roberto-Rasi"
    )

    private fun eporner() = SiteProbe(
        name = "EPORNER",
        category = "nsfw",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://www.eporner.com/xhr/check/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.eporner.com/profile/{account}/",
        headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8"
        ),
        bodyTemplate = "xhr=1&act=check_login&login={account}",
        foundCodes = setOf(200),
        foundStrings = listOf("This login already exists"),
        missingCodes = setOf(200),
        missingStrings = listOf("Login name available"),
        missingUrls = emptyList(),
        knownAccount = "LAM_2030"
    )

    private fun tnaflix() = SiteProbe(
        name = "TNAFlix",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.tnaflix.com/profile/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.tnaflix.com/profile/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/profile/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("Welcome to our most secret page"),
        missingUrls = emptyList()
    )

    private fun pornpics() = SiteProbe(
        name = "Pornpics",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.pornpics.com/pornstars/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.pornpics.com/pornstars/{account}/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/pornstars/{account}"),
        missingCodes = setOf(301, 302, 404),
        missingStrings = listOf("Page not found"),
        missingUrls = emptyList()
    )

    private fun watchMeMore() = SiteProbe(
        name = "WatchMeMore",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://watchmemore.com/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://watchmemore.com/{account}/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"dateCreated\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"Account not exists\""),
        missingUrls = emptyList(),
        knownAccount = "ladykingaxxx"
    )

    private fun arsmate() = SiteProbe(
        name = "Arsmate",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://arsmate.com/api/creators/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://arsmate.com/{account}",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"success\":true"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList(),
        knownAccount = "Angelic"
    )

    private fun inkBunny() = SiteProbe(
        name = "InkBunny",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://inkbunny.net/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://inkbunny.net/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("Profile | Inkbunny"),
        missingCodes = setOf(302, 404),
        missingStrings = listOf("<title>Members | Inkbunny"),
        missingUrls = emptyList(),
        knownAccount = "AdminBunny"
    )

    private fun slackHoles() = SiteProbe(
        name = "SlackHoles",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://slackholes.com/actor/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://slackholes.com/actor/{account}/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("actor/{account}"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList(),
        knownAccount = "alexbreecooper"
    )

    private fun cowboys4Angels() = SiteProbe(
        name = "cowboys4angels",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://cowboys4angels.com/cowboy/{account}/",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://cowboys4angels.com/cowboy/{account}/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/cowboy/{account}"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList(),
        knownAccount = "jaxjames"
    )

    private fun datezone() = SiteProbe(
        name = "datezone",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://en.datezone.com/users/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://en.datezone.com/users/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/users/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("<title>Page not found</title>"),
        missingUrls = emptyList(),
        knownAccount = "maniektwist"
    )

    private fun zmarsa() = SiteProbe(
        name = "zmarsa.com",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://zmarsa.com/uzytkownik/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://zmarsa.com/uzytkownik/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/uzytkownik/{account}", "Statystyki"),
        missingCodes = setOf(404),
        missingStrings = listOf("<title>Error 404 - zMarsa.com"),
        missingUrls = emptyList(),
        knownAccount = "janek"
    )

    private fun muyzorras() = SiteProbe(
        name = "MUYZORRAS",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.muyzorras.com/usuarios/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.muyzorras.com/usuarios/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        // Some names redirect from /usuarios/<name> to a channel at /canales/<name>.
        foundStrings = listOf("/usuarios/{account}", "/canales/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("<title>Error 404"),
        missingUrls = emptyList(),
        knownAccount = "anuel"
    )

    private fun sukebei() = SiteProbe(
        name = "sukebei.nyaa.si",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://sukebei.nyaa.si/user/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://sukebei.nyaa.si/user/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/user/{account}"),
        missingCodes = setOf(404),
        missingStrings = listOf("404 Not Found"),
        missingUrls = emptyList(),
        knownAccount = "kouhy76"
    )

    private fun zbiornik() = SiteProbe(
        name = "Zbiornik",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://mini.zbiornik.com/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://mini.zbiornik.com/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/{account}"),
        missingCodes = setOf(301, 404),
        missingStrings = emptyList(),
        // Unknown names redirect to the member search page instead of returning a 404.
        missingUrls = listOf("/ludzie/szukaj"),
        knownAccount = "69uzytkownik69"
    )

    private fun kaufmich() = SiteProbe(
        name = "Kaufmich",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.kaufmich.com/p/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.kaufmich.com/p/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/p/{account}"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )

    private fun fabSwingers() = SiteProbe(
        name = "FabSwingers",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.fabswingers.com/profile/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.fabswingers.com/profile/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/profile/{account}"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )

    private fun xpaja() = SiteProbe(
        name = "XPaja",
        category = "nsfw",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.xpaja.net/user/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.xpaja.net/user/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("/user/{account}"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )
}
