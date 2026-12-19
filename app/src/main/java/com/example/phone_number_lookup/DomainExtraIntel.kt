package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

// ---------------------------------------------------------------------------
// RIPEstat + PeeringDB network registry data for an IP address
// ---------------------------------------------------------------------------

data class NetworkRegistryInfo(
    val asnNumber: Int? = null,
    val holder: String? = null,
    val prefix: String? = null,
    val peeringName: String? = null,
    val peeringOrgId: Int? = null,
    val peeringWebsite: String? = null,
    val peeringType: String? = null,
    val peeringTraffic: String? = null,
    val peeringIxCount: Int? = null,
    val peeringFacCount: Int? = null,
    val peeringPolicy: String? = null
) {
    val asnLabel: String? get() = asnNumber?.let { "AS$it" }
    val hasData: Boolean
        get() = asnNumber != null || !prefix.isNullOrBlank() || !peeringName.isNullOrBlank()
}

object NetworkRegistry {
    private const val UA = "PhoneNumberLookup/1.0 (Android OSINT app)"

    suspend fun inspect(ip: String): NetworkRegistryInfo? = withContext(Dispatchers.IO) {
        val clean = ip.trim()
        if (clean.isBlank()) return@withContext null
        val url = "https://stat.ripe.net/data/prefix-overview/data.json" +
            "?resource=${ScanHttp.encode(clean)}&sourceapp=phonenumberlookup"
        val response = ScanHttp.get(
            url,
            timeoutMs = 12_000,
            headers = mapOf("Accept" to "application/json", "User-Agent" to UA),
            maxBodyChars = 200_000
        )
        val base = if (response.isOk && response.body.isNotBlank()) {
            parseRipeStat(response.body)
        } else null
        if (base == null) return@withContext null
        val asn = base.asnNumber ?: return@withContext base
        val peeringUrl = "https://www.peeringdb.com/api/net?asn=$asn"
        val peeringResponse = ScanHttp.get(
            peeringUrl,
            timeoutMs = 12_000,
            headers = mapOf("Accept" to "application/json", "User-Agent" to UA),
            maxBodyChars = 300_000
        )
        val peering = if (peeringResponse.isOk && peeringResponse.body.isNotBlank()) {
            parsePeeringDb(peeringResponse.body)
        } else null
        return@withContext if (peering == null) base else base.copy(
            peeringName = peering.peeringName,
            peeringOrgId = peering.peeringOrgId,
            peeringWebsite = peering.peeringWebsite,
            peeringType = peering.peeringType,
            peeringTraffic = peering.peeringTraffic,
            peeringIxCount = peering.peeringIxCount,
            peeringFacCount = peering.peeringFacCount,
            peeringPolicy = peering.peeringPolicy
        )
    }

    internal fun parseRipeStat(body: String): NetworkRegistryInfo? {
        return try {
            val root = JSONObject(body)
            if (!root.optString("status").equals("ok", ignoreCase = true)) return null
            val data = root.optJSONObject("data") ?: return null
            val asns = data.optJSONArray("asns")
            val firstAsn = if (asns != null && asns.length() > 0) asns.optJSONObject(0) else null
            val asnNumber = firstAsn?.optInt("asn", 0)?.takeIf { it > 0 }
            val holder = firstAsn?.optString("holder")?.trim()?.takeIf { it.isNotBlank() }
            val prefix = data.optString("resource").trim().takeIf { it.isNotBlank() }
            if (asnNumber == null && prefix == null) return null
            NetworkRegistryInfo(asnNumber = asnNumber, holder = holder, prefix = prefix)
        } catch (_: Exception) {
            null
        }
    }

    internal fun parsePeeringDb(body: String): NetworkRegistryInfo? {
        return try {
            val data = JSONObject(body).optJSONArray("data") ?: return null
            val net = data.optJSONObject(0) ?: return null
            val name = net.optString("name").trim().takeIf { it.isNotBlank() }
            if (name == null) return null
            NetworkRegistryInfo(
                peeringName = name,
                peeringOrgId = net.optInt("org_id", 0).takeIf { it > 0 },
                peeringWebsite = net.optString("website").trim().takeIf { it.isNotBlank() },
                peeringType = net.optString("info_type").trim().takeIf { it.isNotBlank() },
                peeringTraffic = net.optString("info_traffic").trim().takeIf { it.isNotBlank() },
                peeringIxCount = net.optInt("ix_count", -1).takeIf { it >= 0 },
                peeringFacCount = net.optInt("fac_count", -1).takeIf { it >= 0 },
                peeringPolicy = net.optString("policy_general").trim().takeIf { it.isNotBlank() }
            )
        } catch (_: Exception) {
            null
        }
    }
}

// ---------------------------------------------------------------------------
// Cert Spotter certificate transparency summary (free, keyless, low limit)
// ---------------------------------------------------------------------------

data class CertSpotterCert(
    val dnsNames: List<String>,
    val issuer: String?,
    val notBefore: String?,
    val notAfter: String?,
    val revoked: Boolean
)

data class CertSpotterSummary(
    val certs: List<CertSpotterCert> = emptyList(),
    val subdomains: List<String> = emptyList()
) {
    val hasData: Boolean get() = certs.isNotEmpty() || subdomains.isNotEmpty()
}

object CertSpotter {
    private const val UA = "PhoneNumberLookup/1.0 (Android OSINT app)"
    private const val CACHE_TTL_MS = 30L * 60 * 1000
    private val cache = ConcurrentHashMap<String, Pair<Long, CertSpotterSummary>>()

    suspend fun lookup(domain: String): CertSpotterSummary? = withContext(Dispatchers.IO) {
        val clean = domain.trim().lowercase()
        if (clean.isBlank() || '.' !in clean) return@withContext null
        cache[clean]?.let { (savedAt, value) ->
            if (System.currentTimeMillis() - savedAt < CACHE_TTL_MS) return@withContext value
        }
        val url = "https://api.certspotter.com/v1/issuances?domain=${ScanHttp.encode(clean)}" +
            "&include_subdomains=true&expand=dns_names&expand=issuer"
        val response = ScanHttp.get(
            url,
            timeoutMs = 16_000,
            headers = mapOf("Accept" to "application/json", "User-Agent" to UA),
            maxBodyChars = 1_500_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        val parsed = parse(response.body, clean) ?: return@withContext null
        cache[clean] = System.currentTimeMillis() to parsed
        parsed
    }

    internal fun parse(body: String, domain: String): CertSpotterSummary? {
        return try {
            val arr = JSONArray(body)
            val certs = ArrayList<CertSpotterCert>()
            val subdomains = LinkedHashSet<String>()
            val limit = minOf(arr.length(), 30)
            for (i in 0 until limit) {
                val item = arr.optJSONObject(i) ?: continue
                val names = item.optJSONArray("dns_names")?.let { na ->
                    (0 until na.length()).mapNotNull { j ->
                        na.optString(j).trim().lowercase().takeIf { it.isNotBlank() }
                    }
                }.orEmpty()
                for (name in names) {
                    val clean = name.removePrefix("*.").trim()
                    if (clean.endsWith(".$domain") && clean != domain && !clean.contains(' ')) {
                        subdomains += clean
                    }
                }
                val issuerObj = item.optJSONObject("issuer")
                val issuer = issuerObj?.optString("friendly_name")?.trim()?.takeIf { it.isNotBlank() }
                    ?: issuerObj?.optString("name")?.trim()?.takeIf { it.isNotBlank() }
                certs += CertSpotterCert(
                    dnsNames = names.take(6),
                    issuer = issuer,
                    notBefore = item.optString("not_before").substringBefore('T').takeIf { it.isNotBlank() },
                    notAfter = item.optString("not_after").substringBefore('T').takeIf { it.isNotBlank() },
                    revoked = item.optBoolean("revoked", false)
                )
            }
            CertSpotterSummary(
                certs = certs.take(10),
                subdomains = subdomains.sorted().take(40)
            )
        } catch (_: Exception) {
            null
        }
    }
}

// ---------------------------------------------------------------------------
// Common Crawl index lookup (free, keyless; latest monthly index)
// ---------------------------------------------------------------------------

data class CommonCrawlCapture(
    val url: String,
    val timestamp: String,
    val status: String?,
    val mime: String?
)

data class CommonCrawlSummary(
    val indexId: String,
    val indexUrl: String,
    val captures: List<CommonCrawlCapture> = emptyList()
) {
    val hasData: Boolean get() = captures.isNotEmpty()
}

object CommonCrawlIndex {
    private const val UA = "PhoneNumberLookup/1.0 (Android OSINT app)"
    private const val COLL_INFO = "https://index.commoncrawl.org/collinfo.json"
    private const val INDEX_TTL_MS = 24L * 60 * 60 * 1000
    private const val DOMAIN_TTL_MS = 30L * 60 * 1000

    @Volatile private var cachedIndex: Pair<String, String>? = null
    @Volatile private var cachedAt: Long = 0L
    private val domainCache = ConcurrentHashMap<String, Pair<Long, CommonCrawlSummary>>()

    suspend fun lookup(domain: String): CommonCrawlSummary? = withContext(Dispatchers.IO) {
        val clean = domain.trim().lowercase()
        if (clean.isBlank() || '.' !in clean) return@withContext null
        domainCache[clean]?.let { (savedAt, value) ->
            if (System.currentTimeMillis() - savedAt < DOMAIN_TTL_MS) return@withContext value
        }
        val index = latestIndex() ?: return@withContext null
        val queryUrl = "${index.second}?url=${ScanHttp.encode(clean)}%2F*&output=json&limit=10&collapse=urlkey"
        val response = ScanHttp.get(
            queryUrl,
            timeoutMs = 20_000,
            headers = mapOf("Accept" to "application/json", "User-Agent" to UA),
            maxBodyChars = 500_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        val captures = parseCaptures(response.body)
        val summary = CommonCrawlSummary(
            indexId = index.first,
            indexUrl = queryUrl,
            captures = captures
        )
        domainCache[clean] = System.currentTimeMillis() to summary
        summary
    }

    private fun latestIndex(): Pair<String, String>? {
        val cached = cachedIndex
        if (cached != null && System.currentTimeMillis() - cachedAt < INDEX_TTL_MS) return cached
        val response = ScanHttp.get(
            COLL_INFO,
            timeoutMs = 12_000,
            headers = mapOf("Accept" to "application/json", "User-Agent" to UA),
            maxBodyChars = 200_000
        )
        if (!response.isOk || response.body.isBlank()) return cached
        val parsed = parseCollInfo(response.body) ?: return cached
        cachedIndex = parsed
        cachedAt = System.currentTimeMillis()
        return parsed
    }

    internal fun parseCollInfo(body: String): Pair<String, String>? {
        return try {
            val arr = JSONArray(body)
            val first = arr.optJSONObject(0) ?: return null
            val id = first.optString("id").trim()
            val api = first.optString("cdx-api").trim()
            if (id.isBlank() || api.isBlank()) null else id to api
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseCaptures(body: String): List<CommonCrawlCapture> {
        val out = ArrayList<CommonCrawlCapture>()
        for (line in body.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("{")) continue
            try {
                val obj = JSONObject(trimmed)
                if (obj.has("error")) continue
                val url = obj.optString("url").trim()
                if (url.isBlank()) continue
                out += CommonCrawlCapture(
                    url = url,
                    timestamp = obj.optString("timestamp").trim(),
                    status = obj.optString("status").trim().takeIf { it.isNotBlank() },
                    mime = obj.optString("mime").trim().takeIf { it.isNotBlank() }
                )
                if (out.size >= 10) break
            } catch (_: Exception) {
                // Skip malformed lines from a partly failed index response.
            }
        }
        return out
    }
}
