package com.example.phone_number_lookup

import com.example.phone_number_lookup.OsintDatasets.SRC_CURATED

object CuratedEmailChecks {

    val PROBES: List<SiteProbe> = listOf(
        anyDo(),
        chessCom(),
        gravatar(),
        duolingo(),
        wordpress(),
        spotify(),
        github(),
        openPgpKeys(),
        ubuntuPgpKeys(),
        protonMailPks(),
        twitter(),
        patreon(),
        letterboxd(),
        lastFm(),
        eventbrite(),
        evernote(),
        samsung(),
        xing(),
        strava(),
        figma(),
        codecademy(),
        canva(),
        myFitnessPal(),
        wix(),
        huggingFace()
    )

    private fun canva() = SiteProbe(
        name = "Canva",
        category = "design",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://www.canva.com/_ajax/authnflow/user-authentication-methods",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.canva.com/",
        headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json, text/plain, */*",
            "Referer" to "https://www.canva.com/login",
            "X-Requested-With" to "XMLHttpRequest"
        ),
        bodyTemplate = "{\"C\":\"Linux / Chrome\",\"A?\":\"E\",\"L\":\"{account}\"}",
        foundCodes = setOf(200),
        foundStrings = listOf("\"B\":{\"A?\":\"A\""),
        missingCodes = setOf(200),
        missingStrings = listOf("\"B\":{\"A?\":\"B\""),
        missingUrls = emptyList()
    )

    private fun myFitnessPal() = SiteProbe(
        name = "MyFitnessPal",
        category = "fitness",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.myfitnesspal.com/api/idm/user-exists?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.myfitnesspal.com/",
        headers = mapOf(
            "Accept" to "application/json, text/plain, */*",
            "Referer" to "https://www.myfitnesspal.com/account/create"
        ),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"emailExists\":true"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"emailExists\":false"),
        missingUrls = emptyList()
    )

    private fun wix() = SiteProbe(
        name = "Wix",
        category = "design",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://users.wix.com/wix-users/v1/userAccountsByEmail",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.wix.com/",
        headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json, text/plain, */*",
            "x-wix-client-artifact-id" to "login-react-app",
            "Origin" to "https://users.wix.com",
            "Referer" to "https://users.wix.com/signin/signup"
        ),
        bodyTemplate = "{\"email\":\"{account}\"}",
        foundCodes = setOf(200),
        foundStrings = listOf("\"accountsData\":[{"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList()
    )

    private fun huggingFace() = SiteProbe(
        name = "Hugging Face",
        category = "tech",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://huggingface.co/api/check-user-email",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://huggingface.co/",
        headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "Referer" to "https://huggingface.co/join"
        ),
        bodyTemplate = "{\"email\":\"{account}\"}",
        foundCodes = setOf(200),
        foundStrings = listOf("already exists"),
        missingCodes = setOf(200),
        missingStrings = listOf("This email address is available."),
        missingUrls = emptyList()
    )

    private fun anyDo() = SiteProbe(
        name = "Any.do",
        category = "productivity",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://sm-prod2.any.do/check_email",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.any.do/",
        headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
        bodyTemplate = "{\"email\":\"{account}\"}",
        foundCodes = setOf(200),
        foundStrings = listOf("\"user_exists\":true", "\"user_exists\": true"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"user_exists\":false", "\"user_exists\": false"),
        missingUrls = emptyList()
    )

    private fun ubuntuPgpKeys() = SiteProbe(
        name = "Ubuntu OpenPGP Server",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://keyserver.ubuntu.com/pks/lookup?search={account}&options=mr&op=index",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://keyserver.ubuntu.com/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("pub:"),
        missingCodes = setOf(404),
        missingStrings = listOf("No results", "not found"),
        missingUrls = emptyList()
    )

    private fun protonMailPks() = SiteProbe(
        name = "ProtonMail Keyserver",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.protonmail.ch/pks/lookup?op=index&search={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://proton.me/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("pub:"),
        missingCodes = setOf(404, 400, 422),
        missingStrings = listOf("info:1:0", "No key found", "Invalid"),
        missingUrls = emptyList()
    )

    private fun chessCom() = SiteProbe(
        name = "Chess.com",
        category = "games",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.chess.com/callback/email/available?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.chess.com/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"isEmailAvailable\":false"),
        missingCodes = setOf(417),
        missingStrings = listOf("\"isEmailAvailable\":true"),
        missingUrls = emptyList()
    )

    private fun gravatar() = SiteProbe(
        name = "Gravatar",
        category = "images",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://gravatar.com/{account}.json",
        accountMode = AccountMode.HASH_MD5,
        profileTemplate = "https://gravatar.com/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = emptyList(),
        missingCodes = setOf(404),
        missingStrings = listOf("User not found"),
        missingUrls = emptyList()
    )

    private fun duolingo() = SiteProbe(
        name = "Duolingo",
        category = "learning",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.duolingo.com/2017-06-30/users?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.duolingo.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"username\":"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"users\":[]"),
        missingUrls = emptyList()
    )

    private fun wordpress() = SiteProbe(
        name = "WordPress.com",
        category = "blog",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://public-api.wordpress.com/rest/v1.1/users/{account}/auth-options",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://wordpress.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"passwordless\":"),
        missingCodes = setOf(400, 404),
        missingStrings = listOf("unknown_user", "invalid_user"),
        missingUrls = emptyList()
    )

    private fun spotify() = SiteProbe(
        name = "Spotify",
        category = "music",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://spclient.wg.spotify.com/signup/public/v1/account?validate=1&email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://open.spotify.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"status\":20", "\"status\": 20"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"status\":1,", "\"status\": 1,", "\"status\":0", "\"status\":130"),
        missingUrls = emptyList()
    )

    private fun github() = SiteProbe(
        name = "GitHub",
        category = "coding",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.github.com/search/users?q={account}+in:email",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://github.com/",
        headers = mapOf("Accept" to "application/vnd.github+json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"login\":"),
        missingCodes = setOf(404, 422),
        missingStrings = listOf("\"total_count\":0", "\"total_count\": 0"),
        missingUrls = emptyList()
    )

    private fun openPgpKeys() = SiteProbe(
        name = "OpenPGP Keyserver",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://keys.openpgp.org/vks/v1/by-email/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://keys.openpgp.org/",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("-----BEGIN PGP PUBLIC KEY BLOCK-----"),
        missingCodes = setOf(404),
        missingStrings = listOf("No key found", "not found"),
        missingUrls = emptyList()
    )

    private fun figma() = SiteProbe(
        name = "Figma",
        category = "design",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.figma.com/api/users/check_email?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.figma.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"exists\":false"),
        missingUrls = emptyList()
    )

    private fun letterboxd() = SiteProbe(
        name = "Letterboxd",
        category = "movies",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://letterboxd.com/user/check-email/?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://letterboxd.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true", "\"result\":false"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"exists\":false", "\"result\":true"),
        missingUrls = emptyList()
    )

    private fun twitter() = SiteProbe(
        name = "Twitter / X",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://api.twitter.com/i/users/email_available.json?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://x.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"taken\":true"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"taken\":false"),
        missingUrls = emptyList()
    )

    private fun patreon() = SiteProbe(
        name = "Patreon",
        category = "social",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://www.patreon.com/api/user/email",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.patreon.com/",
        headers = mapOf("Content-Type" to "application/json"),
        bodyTemplate = "{\"email\":\"{account}\"}",
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true"),
        missingCodes = setOf(200, 404),
        missingStrings = listOf("\"exists\":false"),
        missingUrls = emptyList()
    )

    private fun lastFm() = SiteProbe(
        name = "Last.fm",
        category = "music",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.last.fm/join/check_email?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.last.fm/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true", "\"taken\":true"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"exists\":false", "\"taken\":false"),
        missingUrls = emptyList()
    )

    private fun codecademy() = SiteProbe(
        name = "Codecademy",
        category = "learning",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.codecademy.com/api/v1/users/check_email?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.codecademy.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true"),
        missingCodes = setOf(200, 404),
        missingStrings = listOf("\"exists\":false"),
        missingUrls = emptyList()
    )

    private fun eventbrite() = SiteProbe(
        name = "Eventbrite",
        category = "events",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.eventbrite.com/api/v3/users/check_email/?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.eventbrite.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"is_registered\":true", "\"exists\":true"),
        missingCodes = setOf(200, 404),
        missingStrings = listOf("\"is_registered\":false", "\"exists\":false"),
        missingUrls = emptyList()
    )

    private fun evernote() = SiteProbe(
        name = "Evernote",
        category = "productivity",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.evernote.com/check_email?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://evernote.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"exists\":false"),
        missingUrls = emptyList()
    )

    private fun samsung() = SiteProbe(
        name = "Samsung",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://account.samsung.com/membership/checkEmailAuth?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://account.samsung.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"result\":\"DUPLICATE\"", "\"exists\":true"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"result\":\"SUCCESS\"", "\"exists\":false"),
        missingUrls = emptyList()
    )

    private fun xing() = SiteProbe(
        name = "Xing",
        category = "professional",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.xing.com/api/signup/check_email?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.xing.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true"),
        missingCodes = setOf(200, 404),
        missingStrings = listOf("\"exists\":false"),
        missingUrls = emptyList()
    )

    private fun strava() = SiteProbe(
        name = "Strava",
        category = "fitness",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.strava.com/athletes/check_email?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.strava.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true"),
        missingCodes = setOf(200, 404),
        missingStrings = listOf("\"exists\":false"),
        missingUrls = emptyList()
    )

}
