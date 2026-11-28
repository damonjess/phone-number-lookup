package com.example.phone_number_lookup

import com.example.phone_number_lookup.OsintDatasets.SRC_CURATED

object CuratedEmailChecks {

    val PROBES: List<SiteProbe> = listOf(
        microsoftAccount(),
        chessCom(),
        gravatar(),
        duolingo(),
        wordpress(),
        spotify(),
        github(),
        keybase(),
        openPgpKeys(),
        ubuntuPgpKeys(),
        protonMailPks(),
        twitter(),
        pinterest(),
        tumblr(),
        patreon(),
        letterboxd(),
        lastFm(),
        eventbrite(),
        evernote(),
        samsung(),
        xing(),
        strava(),
        figma(),
        codecademy()
    )

    /**
     * Checks if any email address (Gmail, Yahoo, Outlook, custom domain) is registered
     * as a Microsoft / Xbox / Skype / OneDrive account.
     */
    private fun microsoftAccount() = SiteProbe(
        name = "Microsoft / Xbox / Skype",
        category = "tech",
        source = SRC_CURATED,
        method = "POST",
        urlTemplate = "https://login.live.com/GetCredentialType.srf",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://account.microsoft.com/",
        headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
        bodyTemplate = "{\"username\":\"{account}\",\"isOtherIdpSupported\":true,\"checkPhones\":false,\"isRemoteNGCSupported\":true,\"isCookieBannerShown\":false,\"isFidoSupported\":true}",
        foundCodes = setOf(200),
        foundStrings = listOf("\"IfExistsResult\":0", "\"IfExistsResult\":5", "\"IfExistsResult\":6"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"IfExistsResult\":1"),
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
        missingStrings = listOf("No key found", "Invalid"),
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

    private fun keybase() = SiteProbe(
        name = "Keybase",
        category = "tech",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://keybase.io/_/api/1.0/user/lookup.json?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://keybase.io/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"basics\":"),
        missingCodes = setOf(400, 404),
        missingStrings = listOf("\"them\":[]", "\"them\":[null]", "\"status\":{\"code\":100"),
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

    private fun tumblr() = SiteProbe(
        name = "Tumblr",
        category = "blog",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.tumblr.com/svc/account/register_check?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.tumblr.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"email_taken\":true", "\"taken\":true"),
        missingCodes = setOf(404),
        missingStrings = listOf("\"email_taken\":false", "\"taken\":false"),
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

    private fun pinterest() = SiteProbe(
        name = "Pinterest",
        category = "social",
        source = SRC_CURATED,
        method = "GET",
        urlTemplate = "https://www.pinterest.com/_ngapi/v3/check_email/?email={account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "https://www.pinterest.com/",
        headers = mapOf("Accept" to "application/json"),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("\"exists\":true", "\"is_taken\":true"),
        missingCodes = setOf(200),
        missingStrings = listOf("\"exists\":false", "\"is_taken\":false"),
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
