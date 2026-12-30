package com.example.phone_number_lookup

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Web proxy sites that fetch a page from a US server and show it inside their own domain.
 * Some adult sites hide content behind a UK age check; a US proxy site avoids that check.
 * [queryUrl] is the site's URL-box endpoint and [postBody] is the form body it expects.
 */
enum class WebProxySite(val label: String, val queryUrl: String, val server: String) {
    OFF("Off", "", ""),
    FOUR_EVERPROXY("4everproxy (US)", "https://www.4everproxy.com/query", "lv"),
    PROXY_AL("Proxy.al (US)", "https://www.proxy.al/query", "ny");

    val isEnabled: Boolean get() = this != OFF

    /** Form body that asks the proxy site to open [targetUrl] through its server. */
    fun postBody(targetUrl: String): String {
        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
        return "u=${encode(targetUrl)}&server_name=$server&selip=random&allowCookies=on"
    }

    companion object {
        /** Older builds saved this spelling before the enum name was fixed. */
        private const val LEGACY_FOUR_EVERPROXY = "FOUR_ERVERPROXY"

        /** Reads a saved site name. Missing or unknown names use the default (4everproxy). */
        fun fromStoredName(name: String?): WebProxySite = when (name) {
            null -> FOUR_EVERPROXY
            LEGACY_FOUR_EVERPROXY -> FOUR_EVERPROXY
            else -> entries.firstOrNull { it.name == name } ?: FOUR_EVERPROXY
        }
    }
}

/** Remembers which proxy website the in-app browser uses for adult result links. */
object WebProxySettings {
    private const val PREFS_NAME = "web_proxy_prefs"
    private const val KEY_SITE = "site"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var cached: WebProxySite = WebProxySite.FOUR_EVERPROXY

    /** Call once from Activity startup. Safe to call more than once. */
    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        cached = WebProxySite.fromStoredName(p.getString(KEY_SITE, null))
    }

    val site: WebProxySite
        get() = cached

    fun set(site: WebProxySite) {
        cached = site
        prefs?.edit { putString(KEY_SITE, site.name) }
    }
}

/**
 * Decides whether a link points to an adult site. Adult links open through the selected web
 * proxy site, on every screen that calls `openUrl`, so a UK age wall cannot hide the profile.
 *
 * Known adult sites are built in. Sites from the username datasets whose category is adult are
 * added with [registerProbes] when the datasets load.
 */
object AdultLinkPolicy {
    private val HOST_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://([^/?#]+)")

    private val KNOWN_ADULT_HOSTS = listOf(
        // Curated adult sites that the app scans.
        "pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "stripchat.com",
        "fansly.com", "coomer.st", "redgifs.com", "eporner.com", "tnaflix.com", "pornpics.com",
        "watchmemore.com", "arsmate.com", "inkbunny.net", "slackholes.com",
        "cowboys4angels.com", "datezone.com", "zmarsa.com", "muyzorras.com",
        "nyaa.si", "zbiornik.com", "kaufmich.com", "fabswingers.com", "xpaja.net",
        // Common adult sites found in upstream datasets.
        "onlyfans.com", "redtube.com", "youporn.com", "spankbang.com", "beeg.com",
        "motherless.com", "heavy-r.com", "hqporner.com", "erome.com", "fapello.com",
        "chaturbate.com", "bongacams.com", "cam4.com", "livejasmin.com",
        "myfreecams.com", "manyvids.com", "brazzers.com", "bangbros.com",
        "naughtyamerica.com", "realitykings.com", "mofos.com", "twistys.com",
        "txxx.com", "porntrex.com", "porn.com", "sex.com", "xmatch.com",
        "adultfriendfinder.com"
    )

    private val adultHosts = ConcurrentHashMap.newKeySet<String>()

    init {
        KNOWN_ADULT_HOSTS.forEach { registerHost(it) }
        registerProbes(CuratedAdultChecks.PROBES)
    }

    /** Adds the hosts of probes that have an adult category, such as nsfw dataset entries. */
    fun registerProbes(probes: List<SiteProbe>) {
        probes.forEach { probe ->
            if (OsintDatasets.isAdultCategory(probe.category)) {
                registerHost(hostOf(probe.profileTemplate))
                registerHost(hostOf(probe.urlTemplate))
            }
        }
    }

    /** True when [url] points to an adult site or a subdomain of one. */
    fun isAdultUrl(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host in adultHosts) return true
        return adultHosts.any { host.endsWith(".$it") }
    }

    private fun registerHost(host: String?) {
        val clean = host?.trim()?.lowercase()?.trimEnd('.')?.removePrefix("www.") ?: return
        if (clean.isNotEmpty() && '.' in clean) adultHosts.add(clean)
    }

    private fun hostOf(url: String): String? {
        val authority = HOST_REGEX.find(url.trim())?.groupValues?.getOrNull(1) ?: return null
        val host = authority.substringAfterLast('@').substringBefore(':').trimEnd('.')
        return host.lowercase().removePrefix("www.").ifEmpty { null }
    }
}
