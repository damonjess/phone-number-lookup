package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.math.BigInteger

// ---------------------------------------------------------------------------
// GreyNoise Community — free, keyless internet-scan noise lookup (10/day per IP)
// ---------------------------------------------------------------------------

data class GreyNoiseSummary(
    val ip: String,
    val noise: Boolean = false,
    val riot: Boolean = false,
    val classification: String? = null,
    val name: String? = null,
    val link: String? = null,
    val lastSeen: String? = null,
    val message: String? = null
) {
    val hasData: Boolean get() = noise || riot || classification != null || name != null
}

object GreyNoiseCommunity {
    suspend fun lookup(ip: String): GreyNoiseSummary? = withContext(Dispatchers.IO) {
        val response = ScanHttp.get(
            url = "https://api.greynoise.io/v3/community/${ScanHttp.encode(ip)}",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 60_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(ip, response.body)
    }

    internal fun parse(ip: String, body: String): GreyNoiseSummary? = runCatchingCancellable {
        val root = JSONObject(body)
        val message = optStringOrNull(root, "message")
        if (message != null && message.contains("not found", ignoreCase = true)) return null
        val noise = root.optBoolean("noise", false)
        val riot = root.optBoolean("riot", false)
        val classification = optStringOrNull(root, "classification")
        val name = optStringOrNull(root, "name")
        if (!noise && !riot && classification == null && name == null && message == null) return null
        GreyNoiseSummary(
            ip = optStringOrNull(root, "ip") ?: ip,
            noise = noise,
            riot = riot,
            classification = classification,
            name = name,
            link = optStringOrNull(root, "link"),
            lastSeen = optStringOrNull(root, "last_seen"),
            message = message
        )
    }.getOrNull()
}

// ---------------------------------------------------------------------------
// HackerTarget — free, keyless reverse IP and host search (about 20 calls/day)
// ---------------------------------------------------------------------------

data class HackerTargetHost(val host: String, val ip: String)

internal data class HackerTargetCall<T>(
    val items: List<T> = emptyList(),
    val error: String? = null,
    val answered: Boolean = false
)

data class HackerTargetSummary(
    val reverseIpHosts: List<String> = emptyList(),
    val reverseIpError: String? = null,
    val reverseIpAnswered: Boolean = false,
    val hostSearch: List<HackerTargetHost> = emptyList(),
    val hostSearchError: String? = null,
    val hostSearchAnswered: Boolean = false
) {
    val anyAnswered: Boolean get() = reverseIpAnswered || hostSearchAnswered
    val hasData: Boolean get() = reverseIpHosts.isNotEmpty() || hostSearch.isNotEmpty()
    val wasAttempted: Boolean get() = anyAnswered || reverseIpError != null || hostSearchError != null
}

object HackerTarget {
    suspend fun lookup(domain: String, ip: String?): HackerTargetSummary? = coroutineScope {
        val reverseDef = async {
            if (ip.isNullOrBlank()) null else withContext(Dispatchers.IO) { fetchReverse(ip) }
        }
        val hostDef = async {
            withContext(Dispatchers.IO) { fetchHostSearch(domain) }
        }
        val reverse = reverseDef.await()
        val host = hostDef.await()
        HackerTargetSummary(
            reverseIpHosts = reverse?.items.orEmpty(),
            reverseIpError = reverse?.error,
            reverseIpAnswered = reverse?.answered == true,
            hostSearch = host.items,
            hostSearchError = host.error,
            hostSearchAnswered = host.answered
        )
    }

    private fun fetchReverse(ip: String): HackerTargetCall<String> {
        val response = ScanHttp.get(
            url = "https://api.hackertarget.com/reverseiplookup/?q=${ScanHttp.encode(ip)}",
            timeoutMs = 15_000,
            headers = mapOf("Accept" to "text/plain"),
            maxBodyChars = 250_000
        )
        if (!response.isOk || response.body.isBlank()) {
            return HackerTargetCall(error = "HackerTarget did not answer (network error or timeout).", answered = false)
        }
        return parseReverseIp(response.body)
    }

    private fun fetchHostSearch(domain: String): HackerTargetCall<HackerTargetHost> {
        val response = ScanHttp.get(
            url = "https://api.hackertarget.com/hostsearch/?q=${ScanHttp.encode(domain)}",
            timeoutMs = 15_000,
            headers = mapOf("Accept" to "text/plain"),
            maxBodyChars = 250_000
        )
        if (!response.isOk || response.body.isBlank()) {
            return HackerTargetCall(error = "HackerTarget did not answer (network error or timeout).", answered = false)
        }
        return parseHostSearch(response.body)
    }

    internal fun parseReverseIp(body: String): HackerTargetCall<String> {
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val error = apiError(lines)
        if (error != null) return HackerTargetCall(error = error, answered = false)
        val hosts = lines
            .filter { !it.contains(' ') }
            .filter { it.contains('.') }
            .distinct()
            .take(30)
        return HackerTargetCall(items = hosts, answered = true)
    }

    internal fun parseHostSearch(body: String): HackerTargetCall<HackerTargetHost> {
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val error = apiError(lines)
        if (error != null) return HackerTargetCall(error = error, answered = false)
        val hosts = lines.mapNotNull { line ->
            val host = line.substringBefore(',').trim().lowercase()
            val ip = line.substringAfter(',', "").trim()
            if (host.isBlank() || ip.isBlank() || ' ' in host) null else HackerTargetHost(host, ip)
        }.distinctBy { "${it.host}|${it.ip}" }.take(30)
        return HackerTargetCall(items = hosts, answered = true)
    }

    /** HackerTarget sends plain-text quota and error messages instead of a JSON error. */
    private fun apiError(lines: List<String>): String? {
        if (lines.isEmpty()) return null
        val first = lines.first().lowercase()
        return when {
            first.startsWith("error") -> lines.first().take(120)
            "api count exceeded" in first || "quota" in first || "membership" in first -> lines.first().take(120)
            lines.size == 1 && !lines.first().contains('.') && !lines.first().contains(',') -> lines.first().take(120)
            else -> null
        }
    }
}

// ---------------------------------------------------------------------------
// IANA RDAP bootstrap — free, keyless network-owner lookup for an IP address
// ---------------------------------------------------------------------------

data class IpRdapOwner(
    val ip: String,
    val handle: String? = null,
    val name: String? = null,
    val country: String? = null,
    val startAddress: String? = null,
    val endAddress: String? = null,
    val ipVersion: String? = null,
    val orgNames: List<String> = emptyList(),
    val contactEmails: List<String> = emptyList(),
    val registered: String? = null,
    val lastChanged: String? = null,
    val link: String? = null
) {
    val hasData: Boolean get() = handle != null || name != null || orgNames.isNotEmpty() || startAddress != null
}

object IanaRdap {
    private const val V4_BOOTSTRAP = "https://data.iana.org/rdap/ipv4.json"
    private const val V6_BOOTSTRAP = "https://data.iana.org/rdap/ipv6.json"
    private const val TTL_MS = 24L * 60 * 60 * 1000

    private data class CachedBootstrap(val fetchedAt: Long, val body: String)
    @Volatile private var v4Cache: CachedBootstrap? = null
    @Volatile private var v6Cache: CachedBootstrap? = null

    suspend fun lookup(ip: String): IpRdapOwner? = withContext(Dispatchers.IO) {
        val clean = ip.trim()
        val isV6 = ':' in clean
        if (!isV6 && !clean.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))) return@withContext null
        val bootstrap = loadBootstrap(isV6) ?: return@withContext null
        val base = rdapBaseFor(clean, bootstrap) ?: return@withContext null
        val url = base.trimEnd('/') + "/ip/${ScanHttp.encode(clean)}"
        val response = ScanHttp.get(
            url = url,
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/rdap+json, application/json"),
            maxBodyChars = 400_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(clean, response.body)
    }

    private fun loadBootstrap(isV6: Boolean): String? {
        val cached = if (isV6) v6Cache else v4Cache
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt < TTL_MS) return cached.body
        val response = ScanHttp.get(
            url = if (isV6) V6_BOOTSTRAP else V4_BOOTSTRAP,
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 400_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        val entry = CachedBootstrap(System.currentTimeMillis(), response.body)
        if (isV6) v6Cache = entry else v4Cache = entry
        return response.body
    }

    /** Picks the most specific RDAP base URL for [ip] from an IANA bootstrap file. */
    internal fun rdapBaseFor(ip: String, bootstrapJson: String): String? = runCatchingCancellable {
        val target = ipToBigInt(ip) ?: return null
        val bits = if (':' in ip) 128 else 32
        val services = JSONObject(bootstrapJson).optJSONArray("services") ?: return null
        var bestLength = -1
        var bestBase: String? = null
        for (i in 0 until services.length()) {
            val entry = services.optJSONArray(i) ?: continue
            val prefixes = entry.optJSONArray(0) ?: continue
            val urls = entry.optJSONArray(1) ?: continue
            val base = (0 until urls.length())
                .mapNotNull { idx -> urls.optString(idx).trim().takeIf { it.startsWith("http") } }
                .firstOrNull() ?: continue
            for (j in 0 until prefixes.length()) {
                val cidr = prefixes.optString(j).trim()
                val slash = cidr.indexOf('/')
                if (slash <= 0) continue
                val network = ipToBigInt(cidr.substring(0, slash)) ?: continue
                val length = cidr.substring(slash + 1).toIntOrNull() ?: continue
                if (length < 0 || length > bits) continue
                if (prefixMatch(target, network, bits, length) && length > bestLength) {
                    bestLength = length
                    bestBase = base
                }
            }
        }
        bestBase
    }.getOrNull()

    internal fun parse(ip: String, body: String): IpRdapOwner? = runCatchingCancellable {
        val root = JSONObject(body)
        val orgNames = mutableListOf<String>()
        val emails = mutableListOf<String>()
        fun walk(entity: JSONObject, depth: Int) {
            if (depth > 3) return
            val vcard = entity.optJSONArray("vcardArray")?.optJSONArray(1)
            if (vcard != null) {
                for (i in 0 until vcard.length()) {
                    val entry = vcard.optJSONArray(i) ?: continue
                    val key = entry.optString(0)
                    val value = entry.opt(3)?.toString()?.trim().orEmpty()
                    if (value.isBlank()) continue
                    if (key == "fn" || key == "org") {
                        val clean = value.take(120)
                        if (clean !in orgNames) orgNames += clean
                    } else if (key == "email") {
                        val clean = value.take(120)
                        if (clean !in emails) emails += clean
                    }
                }
            }
            val nested = entity.optJSONArray("entities") ?: return
            for (i in 0 until nested.length()) {
                nested.optJSONObject(i)?.let { walk(it, depth + 1) }
            }
        }
        root.optJSONArray("entities")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { walk(it, 0) }
            }
        }
        var registered: String? = null
        var changed: String? = null
        root.optJSONArray("events")?.let { events ->
            for (i in 0 until events.length()) {
                val event = events.optJSONObject(i) ?: continue
                val action = event.optString("eventAction").lowercase()
                val date = event.optString("eventDate").substringBefore('T').takeIf { it.isNotBlank() }
                if (action == "registration") registered = date
                if (action.startsWith("last changed") || action.startsWith("last update")) changed = date
            }
        }
        val link = root.optJSONArray("links")?.optJSONObject(0)?.let { optStringOrNull(it, "href") }
            ?: "https://rdap.org/ip/$ip"
        val owner = IpRdapOwner(
            ip = ip,
            handle = optStringOrNull(root, "handle"),
            name = optStringOrNull(root, "name"),
            country = optStringOrNull(root, "country"),
            startAddress = optStringOrNull(root, "startAddress"),
            endAddress = optStringOrNull(root, "endAddress"),
            ipVersion = optStringOrNull(root, "ipVersion"),
            orgNames = orgNames.take(4),
            contactEmails = emails.take(3),
            registered = registered,
            lastChanged = changed,
            link = link
        )
        if (owner.hasData || owner.country != null || owner.registered != null) owner else null
    }.getOrNull()

    private fun prefixMatch(target: BigInteger, network: BigInteger, bits: Int, length: Int): Boolean {
        if (length == 0) return true
        val shift = bits - length
        return (target.shiftRight(shift)) == (network.shiftRight(shift))
    }

    private fun ipToBigInt(raw: String): BigInteger? {
        val clean = raw.trim()
        val isV4 = clean.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))
        val isV6 = ':' in clean && clean.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        if (!isV4 && !isV6) return null
        return runCatchingCancellable {
            val bytes = java.net.InetAddress.getByName(clean).address
            if (isV4 && bytes.size != 4) return null
            BigInteger(1, bytes)
        }.getOrNull()
    }
}

private fun optStringOrNull(obj: JSONObject, key: String): String? {
    if (!obj.has(key) || obj.isNull(key)) return null
    return obj.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
}
