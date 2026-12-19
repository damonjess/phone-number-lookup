package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class HttpObservatoryReport(
    val grade: String,
    val score: Int,
    val testsPassed: Int = 0,
    val testsFailed: Int = 0,
    val scannedAt: String? = null,
    val detailsUrl: String? = null
)

data class SslLabsSummary(
    val status: String,
    val grade: String? = null,
    val issuer: String? = null,
    val subject: String? = null,
    val validTo: Long? = null,
    val protocols: List<String> = emptyList()
)

data class RobotsTxtSummary(
    val present: Boolean,
    val sitemaps: List<String> = emptyList(),
    val disallowCount: Int = 0,
    val allowCount: Int = 0,
    val sampleDisallow: List<String> = emptyList()
)

data class SecurityTxtSummary(
    val present: Boolean,
    val contacts: List<String> = emptyList(),
    val policy: String? = null,
    val expires: String? = null,
    val canonical: String? = null
)

data class WebsiteChecksReport(
    val observatory: HttpObservatoryReport? = null,
    val sslLabs: SslLabsSummary? = null,
    val httpStatus: Int? = null,
    val headers: Map<String, String> = emptyMap(),
    val robots: RobotsTxtSummary? = null,
    val sitemapUrlCount: Int = 0,
    val sitemapSample: List<String> = emptyList(),
    val securityTxt: SecurityTxtSummary? = null
) {
    val hasData: Boolean
        get() = observatory != null || sslLabs != null || httpStatus != null ||
            headers.isNotEmpty() || robots?.present == true || sitemapUrlCount > 0 ||
            securityTxt?.present == true
}

/**
 * Free, keyless website checks for a domain:
 *  - MDN HTTP Observatory v2 security grade (POST, no key)
 *  - Qualys SSL Labs cached TLS summary (no key, single request only)
 *  - HTTP response headers (server/tech fingerprint)
 *  - robots.txt, sitemap.xml and /.well-known/security.txt
 */
object WebsiteInspector {

    private val HEADER_WHITELIST = listOf(
        "server", "x-powered-by", "via", "cf-ray", "x-vercel-id", "x-amz-cf-id",
        "x-generator", "content-type", "strict-transport-security",
        "content-security-policy", "x-frame-options", "x-content-type-options",
        "referrer-policy", "permissions-policy"
    )

    suspend fun inspect(domain: String): WebsiteChecksReport? = withContext(Dispatchers.IO) {
        val clean = domain.trim().lowercase().removePrefix("www.")
        if (clean.isBlank() || '.' !in clean) return@withContext null

        coroutineScope {
            val observatoryDef = async {
                withTimeoutOrNull(12_000L) { fetchObservatory(clean) }
            }
            val sslDef = async {
                withTimeoutOrNull(12_000L) { fetchSslLabs(clean) }
            }
            val pageDef = async {
                withTimeoutOrNull(12_000L) { fetchPageHeaders(clean) }
            }
            val robotsDef = async {
                withTimeoutOrNull(10_000L) { fetchRobots(clean) }
            }
            val securityDef = async {
                withTimeoutOrNull(10_000L) { fetchSecurityTxt(clean) }
            }

            val robots = robotsDef.await()
            val sitemapTarget = robots?.sitemaps?.firstOrNull() ?: "https://$clean/sitemap.xml"
            val sitemapDef = async {
                withTimeoutOrNull(10_000L) { fetchSitemap(sitemapTarget) }
            }

            val (status, headers) = pageDef.await() ?: (null to emptyMap())
            val sitemap = sitemapDef.await().orEmpty()

            WebsiteChecksReport(
                observatory = observatoryDef.await(),
                sslLabs = sslDef.await(),
                httpStatus = status,
                headers = headers,
                robots = robots,
                sitemapUrlCount = sitemap.size,
                sitemapSample = sitemap.take(15),
                securityTxt = securityDef.await()
            )
        }
    }

    internal fun fetchObservatory(domain: String): HttpObservatoryReport? {
        val response = ScanHttp.post(
            url = "https://observatory-api.mdn.mozilla.net/api/v2/scan?host=${ScanHttp.encode(domain)}",
            body = null,
            contentType = null,
            timeoutMs = 12_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 100_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        return parseObservatory(response.body)
    }

    internal fun parseObservatory(body: String): HttpObservatoryReport? = runCatchingCancellable {
        val root = JSONObject(body)
        if (!root.isNull("error") && root.optString("error").isNotBlank()) return null
        val grade = root.optString("grade").trim().takeIf { it.isNotBlank() } ?: return null
        HttpObservatoryReport(
            grade = grade,
            score = root.optInt("score", 0),
            testsPassed = root.optInt("tests_passed", 0),
            testsFailed = root.optInt("tests_failed", 0),
            scannedAt = root.optString("scanned_at").substringBefore('T').takeIf { it.isNotBlank() },
            detailsUrl = root.optString("details_url").takeIf { it.isNotBlank() }
        )
    }.getOrNull()

    internal fun fetchSslLabs(domain: String): SslLabsSummary? {
        val response = ScanHttp.get(
            url = "https://api.ssllabs.com/api/v3/analyze?host=${ScanHttp.encode(domain)}&publish=off&all=done&fromCache=on",
            timeoutMs = 11_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 400_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        return parseSslLabs(response.body)
    }

    internal fun parseSslLabs(body: String): SslLabsSummary? = runCatchingCancellable {
        val root = JSONObject(body)
        val status = root.optString("status").takeIf { it.isNotBlank() } ?: return null
        if (status == "ERROR" || status == "DNS") {
            return SslLabsSummary(
                status = status,
                grade = null,
                subject = root.optString("statusMessage").takeIf { it.isNotBlank() }
            )
        }
        if (status != "READY") return null
        val endpoint = root.optJSONArray("endpoints")?.optJSONObject(0) ?: return null
        val details = endpoint.optJSONObject("details")
        val cert = details?.optJSONObject("cert")
        val protocols = mutableListOf<String>()
        details?.optJSONArray("protocols")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                if (p.optBoolean("enabled", false) || p.optInt("enabled", 0) == 1) {
                    p.optString("name").takeIf { it.isNotBlank() }?.let { protocols += it }
                }
            }
        }
        if (protocols.isEmpty()) {
            details?.optJSONObject("protocols")?.let { obj ->
                for (key in obj.keys()) {
                    val v = obj.opt(key)
                    val enabled = when (v) {
                        is Boolean -> v
                        is Int -> v == 1
                        is JSONObject -> v.optBoolean("enabled", false) || v.optInt("enabled", 0) == 1
                        else -> false
                    }
                    if (enabled) protocols += key
                }
            }
        }
        SslLabsSummary(
            status = status,
            grade = endpoint.optString("grade").takeIf { it.isNotBlank() && it != "null" },
            issuer = cert?.optString("issuerSubject")?.takeIf { it.isNotBlank() }
                ?: cert?.optString("issuerLabel")?.takeIf { it.isNotBlank() },
            subject = cert?.optString("subject")?.takeIf { it.isNotBlank() },
            validTo = cert?.optLong("notAfter", 0L)?.takeIf { it > 0L },
            protocols = protocols
        )
    }.getOrNull()

    internal fun fetchPageHeaders(domain: String): Pair<Int, Map<String, String>>? {
        val response = ScanHttp.get(
            url = "https://$domain/",
            timeoutMs = 11_000,
            maxBodyChars = 2_000
        )
        if (response.isNetworkError) return null
        val picked = LinkedHashMap<String, String>()
        HEADER_WHITELIST.forEach { key ->
            response.responseHeaders[key]?.trim()?.takeIf { it.isNotBlank() }?.let { value ->
                picked[key] = if (value.length > 300) value.take(300) + "…" else value
            }
        }
        return response.code to picked
    }

    internal fun parseRobots(body: String): RobotsTxtSummary {
        val sitemaps = mutableListOf<String>()
        val disallow = mutableListOf<String>()
        var allowCount = 0
        for (raw in body.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val key = line.substringBefore(':').trim().lowercase()
            val value = line.substringAfter(':', "").trim()
            when (key) {
                "sitemap" -> if (value.startsWith("http") && value !in sitemaps) sitemaps += value
                "disallow" -> if (value.isNotEmpty()) disallow += value
                "allow" -> if (value.isNotEmpty()) allowCount++
            }
        }
        return RobotsTxtSummary(
            present = true,
            sitemaps = sitemaps.take(5),
            disallowCount = disallow.size,
            allowCount = allowCount,
            sampleDisallow = disallow.take(10)
        )
    }

    internal fun fetchRobots(domain: String): RobotsTxtSummary? {
        val response = ScanHttp.get(
            url = "https://$domain/robots.txt",
            timeoutMs = 9_000,
            maxBodyChars = 200_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        if (response.body.trimStart().startsWith("<")) return null
        return parseRobots(response.body)
    }

    internal fun fetchSitemap(url: String): List<String> {
        val response = ScanHttp.get(url = url, timeoutMs = 9_000, maxBodyChars = 400_000)
        if (!response.isOk || response.body.isBlank()) return emptyList()
        return Regex("""<loc>\s*([^<\s]+)\s*</loc>""", RegexOption.IGNORE_CASE)
            .findAll(response.body)
            .mapNotNull { it.groupValues[1].trim().takeIf { loc -> loc.isNotBlank() } }
            .distinct()
            .take(100)
            .toList()
    }

    internal fun parseSecurityTxt(body: String): SecurityTxtSummary {
        val contacts = mutableListOf<String>()
        var policy: String? = null
        var expires: String? = null
        var canonical: String? = null
        for (raw in body.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val key = line.substringBefore(':').trim().lowercase()
            val value = line.substringAfter(':', "").trim()
            if (value.isBlank()) continue
            when (key) {
                "contact" -> if (value !in contacts) contacts += value
                "policy" -> policy = value
                "expires" -> expires = value
                "canonical" -> canonical = value
            }
        }
        return SecurityTxtSummary(
            present = contacts.isNotEmpty() || policy != null || expires != null,
            contacts = contacts.take(5),
            policy = policy,
            expires = expires,
            canonical = canonical
        )
    }

    internal fun fetchSecurityTxt(domain: String): SecurityTxtSummary? {
        val response = ScanHttp.get(
            url = "https://$domain/.well-known/security.txt",
            timeoutMs = 9_000,
            maxBodyChars = 40_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        if (response.body.trimStart().startsWith("<")) return null
        return parseSecurityTxt(response.body).takeIf { it.present }
    }
}
