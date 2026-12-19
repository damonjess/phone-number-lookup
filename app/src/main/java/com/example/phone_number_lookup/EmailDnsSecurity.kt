package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Extra email authentication records: DKIM, MTA-STS, CAA and DNSSEC. */
data class EmailDnsSecurity(
    val dkimSelectors: List<String> = emptyList(),
    val dkimChecked: Boolean = false,
    val mtaSts: Boolean? = null,
    val mtaStsMode: String? = null,
    val caaRecords: List<String> = emptyList(),
    val caaChecked: Boolean = false,
    val dnssec: Boolean? = null
)

/**
 * Free DNS-over-HTTPS checks. DKIM uses a list of common selectors because a domain
 * does not publish its selector names in DNS. A missing selector is not proof that
 * the domain does not sign mail.
 */
object EmailDnsSecurityInspector {
    private val COMMON_DKIM_SELECTORS = listOf(
        "default", "google", "selector1", "selector2", "k1", "k2", "s1", "s2", "mail", "dkim"
    )

    suspend fun inspect(domain: String): EmailDnsSecurity = withContext(Dispatchers.IO) {
        coroutineScope {
            val dkimDeferred = COMMON_DKIM_SELECTORS.map { selector ->
                async { selector to queryRecord("$selector._domainkey.$domain", "TXT") }
            }
            val mtaDeferred = async { queryRecord("_mta-sts.$domain", "TXT") }
            val caaDeferred = async { queryRecord(domain, "CAA") }
            val dsDeferred = async { queryRecord(domain, "DS") }
            val dnskeyDeferred = async { queryRecord(domain, "DNSKEY") }

            val dkimResults = dkimDeferred.awaitAll()
            val mtaTxt = mtaDeferred.await()
            val caa = caaDeferred.await()
            val ds = dsDeferred.await()
            val dnskey = dnskeyDeferred.await()

            val selectors = dkimResults
                .filter { (_, records) -> records?.any { isDkimRecord(it) } == true }
                .map { it.first }
            val mtaPresent = mtaTxt?.any { it.contains("v=STSv1", ignoreCase = true) } == true
            val mtaMode = if (mtaPresent) fetchMtaStsMode(domain) else null
            val dnssec = when {
                ds.orEmpty().isNotEmpty() || dnskey.orEmpty().isNotEmpty() -> true
                ds != null && dnskey != null -> false
                else -> null
            }

            EmailDnsSecurity(
                dkimSelectors = selectors,
                dkimChecked = dkimResults.all { it.second != null },
                mtaSts = if (mtaTxt != null) mtaPresent else null,
                mtaStsMode = mtaMode,
                caaRecords = caa.orEmpty(),
                caaChecked = caa != null,
                dnssec = dnssec
            )
        }
    }

    internal fun isDkimRecord(record: String): Boolean {
        val clean = record.replace("\"", "").trim()
        if (clean.contains("v=DKIM1", ignoreCase = true)) return true
        return clean.contains("p=", ignoreCase = true) && clean.contains("k=", ignoreCase = true)
    }

    internal fun parseMtaMode(body: String): String? = body.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("mode:", ignoreCase = true) }
        ?.substringAfter(':')
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }

    private fun fetchMtaStsMode(domain: String): String? {
        val response = ScanHttp.get(
            url = "https://mta-sts.$domain/.well-known/mta-sts.txt",
            timeoutMs = 6_000,
            headers = mapOf("Accept" to "text/plain")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return parseMtaMode(response.body)
    }

    /** Returns null when every resolver failed, and an empty list when DNS answered "no record". */
    private fun queryRecord(name: String, type: String): List<String>? {
        val encoded = ScanHttp.encode(name)
        val endpoints = listOf(
            "https://cloudflare-dns.com/dns-query?name=$encoded&type=$type",
            "https://dns.google/resolve?name=$encoded&type=$type"
        )
        for (url in endpoints) {
            val response = ScanHttp.get(
                url,
                timeoutMs = 8_000,
                headers = mapOf("Accept" to "application/dns-json")
            )
            if (!response.isOk || response.body.isBlank()) continue
            try {
                val root = JSONObject(response.body)
                val status = root.optInt("Status", -1)
                if (status == 3) return emptyList()
                if (status != 0) continue
                val answers = root.optJSONArray("Answer") ?: return emptyList()
                return (0 until answers.length()).mapNotNull { i ->
                    val raw = answers.optJSONObject(i)?.optString("data")?.trim().orEmpty()
                    val clean = if (type == "TXT") raw.replace("\"", "").trim() else raw
                    clean.takeIf { it.isNotBlank() }
                }
            } catch (_: Exception) {
                // Try the next resolver.
            }
        }
        return null
    }
}
