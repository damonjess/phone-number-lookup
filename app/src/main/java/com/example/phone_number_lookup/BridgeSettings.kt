package com.example.phone_number_lookup

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.net.URI
import java.net.URISyntaxException

/**
 * Single source of truth for the optional PC bridge (phone_osint_server.py on the user's PC).
 *
 * The address and the optional shared secret live in SharedPreferences so the user can change
 * them from the app without a rebuild. [validateBaseUrl] allows plain http:// only for hosts on
 * the local network or a Tailscale network; every other address must use https://.
 */
object BridgeSettings {

    const val PREFS_NAME = "pc_bridge_prefs"
    const val DEFAULT_BASE_URL = "http://192.168.1.190:8099"
    const val TOKEN_HEADER = "X-Bridge-Token"

    private const val KEY_BASE_URL = "base_url"
    private const val KEY_TOKEN = "bridge_token"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var cachedBaseUrl: String = DEFAULT_BASE_URL

    @Volatile
    private var cachedToken: String = ""

    /** Call once from Application/Activity startup. Safe to call more than once. */
    fun init(context: Context) {
        val app = context.applicationContext
        val p = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        val storedUrl = normalizeBaseUrl(p.getString(KEY_BASE_URL, null) ?: DEFAULT_BASE_URL)
        cachedBaseUrl = if (validateBaseUrl(storedUrl) == null) storedUrl else DEFAULT_BASE_URL
        cachedToken = p.getString(KEY_TOKEN, null)?.trim().orEmpty()
    }

    /** Saved bridge base URL, without a trailing slash. Invalid values are ignored by the setter. */
    var baseUrl: String
        get() = cachedBaseUrl
        set(value) {
            val normalized = normalizeBaseUrl(value)
            if (validateBaseUrl(normalized) != null) return
            cachedBaseUrl = normalized
            prefs?.edit { putString(KEY_BASE_URL, normalized) }
        }

    /** Optional shared secret. Sent as [TOKEN_HEADER] on every bridge request when set. */
    var token: String
        get() = cachedToken
        set(value) {
            cachedToken = value.trim()
            prefs?.edit { putString(KEY_TOKEN, cachedToken) }
        }

    /** Adds http:// when the user leaves it out, then trims spaces and trailing slashes. */
    fun normalizeBaseUrl(raw: String): String {
        var value = raw.trim()
        if (value.isEmpty()) return ""
        if (!value.contains("://")) value = "http://$value"
        while (value.endsWith("/")) value = value.dropLast(1)
        return value
    }

    /** Returns a user-facing error message, or null when the address is usable. */
    fun validateBaseUrl(raw: String): String? {
        val value = normalizeBaseUrl(raw)
        if (value.isEmpty()) return "Enter the PC bridge address, for example http://192.168.1.20:8099 or https://my-pc.example.com."

        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return "That is not a valid address."
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return "Use an https:// or http:// address."
        }
        val host = uri.host?.lowercase().orEmpty().trim('[', ']')
        if (host.isEmpty()) {
            return "The address needs a host name or IP, for example http://192.168.1.20:8099."
        }
        if (uri.fragment != null) return "Remove the # part from the address."
        if (uri.query != null) return "Remove the ? part from the address."
        val port = uri.port
        if (port != -1 && port !in 1..65535) return "The port number must be between 1 and 65535."
        if (scheme == "http" && !isLocalOrPrivateHost(host)) {
            return "Plain http:// is only allowed for a PC on your local network or Tailscale. Use https:// for other hosts."
        }
        return null
    }

    fun isCleartext(url: String): Boolean =
        normalizeBaseUrl(url).startsWith("http://", ignoreCase = true)

    /** Headers for a given token, kept pure so unit tests do not need Android. */
    fun bridgeHeaders(token: String): Map<String, String> =
        token.trim().takeIf { it.isNotEmpty() }?.let { mapOf(TOKEN_HEADER to it) } ?: emptyMap()

    /** Extra headers to attach to every bridge request. */
    fun headers(): Map<String, String> = bridgeHeaders(cachedToken)

    /** URL of the Pilot AI synthesis endpoint on the configured bridge. */
    fun aiSynthesisUrlFor(baseUrl: String): String =
        "${normalizeBaseUrl(baseUrl)}/api/v1/pilot-ai-synthesis"

    fun aiSynthesisUrl(): String = aiSynthesisUrlFor(cachedBaseUrl)

    /** True for loopback, private LAN ranges, Tailscale and local-only host names. */
    internal fun isLocalOrPrivateHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1" || h == "0:0:0:0:0:0:0:1") return true
        if (h.endsWith(".local") || h.endsWith(".localhost") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        // Tailscale MagicDNS names are reachable only through the encrypted tailnet.
        if (h.endsWith(".ts.net")) return true

        if (h.contains(':')) {
            // IPv6 link-local (fe80::/10) and unique local (fc00::/7) addresses.
            return h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb") ||
                h.startsWith("fc") || h.startsWith("fd")
        }

        val parts = h.split('.')
        if (parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it in '0'..'9' } && p.toIntOrNull()?.let { it in 0..255 } == true }) {
            val first = parts[0].toInt()
            val second = parts[1].toInt()
            return first == 10 || first == 127 ||
                (first == 192 && second == 168) ||
                (first == 169 && second == 254) ||
                (first == 172 && second in 16..31) ||
                (first == 100 && second in 64..127)
        }

        // A single-label name such as "mypc" or "workstation" is resolved on the local network.
        return parts.size == 1
    }
}
