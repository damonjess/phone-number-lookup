package com.example.phone_number_lookup

object ScanFilterConfig {

    val excludedHosts = setOf(
        "1337x.to",
        "breachsta.rs",
        "a.nti.social",
        "fedi.social",
        "brainscale.net"
    )

    // Sites where direct HTTP probing almost always hits a login wall or bot check
    val manualOnlyHosts = setOf(
        "linkedin.com",
        "pinterest.com",
        "ebay.com",
        "ebay.co.uk",
        "etsy.com",
        "imgur.com",
        "spotify.com"
    )

    fun shouldSkipDirectProbe(host: String): Boolean {
        val clean = host.removePrefix("www.").lowercase()
        return isExcludedHost(clean) || isManualOnlyHost(clean)
    }

    fun isExcludedHost(host: String): Boolean {
        val clean = host.removePrefix("www.").lowercase()
        return clean in excludedHosts || excludedHosts.any { clean == it || clean.endsWith(".$it") }
    }

    fun isManualOnlyHost(host: String): Boolean {
        val clean = host.removePrefix("www.").lowercase()
        return clean in manualOnlyHosts || manualOnlyHosts.any { clean == it || clean.endsWith(".$it") }
    }
}
