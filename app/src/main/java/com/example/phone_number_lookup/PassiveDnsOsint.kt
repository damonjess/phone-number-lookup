package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PassiveDnsRecord(
    val query: String,
    val answer: String,
    val rrType: String,
    val times: Int,
    val firstSeen: String? = null,
    val lastSeen: String? = null
)

/**
 * mnemonic PassiveDNS public API. No key is needed for public (TLP white) data.
 * Limits: 10 requests/minute, 1,000/day, 1,000 records per query.
 */
object MnemonicPassiveDns {
    suspend fun lookup(target: String, limit: Int = 40): List<PassiveDnsRecord> =
        withContext(Dispatchers.IO) {
            val clean = target.trim().lowercase()
            if (clean.isBlank()) return@withContext emptyList()
            val url = "https://api.mnemonic.no/pdns/v3/${ScanHttp.encode(clean)}?limit=$limit"
            val response = ScanHttp.get(
                url = url,
                timeoutMs = 10_000,
                headers = mapOf("Accept" to "application/json"),
                maxBodyChars = 600_000
            )
            if (!response.isOk || response.body.isBlank()) return@withContext emptyList()
            parse(response.body)
        }

    internal fun parse(body: String): List<PassiveDnsRecord> = runCatchingCancellable {
        val root = JSONObject(body)
        if (root.optInt("responseCode", 200) != 200) return emptyList()
        val data = root.optJSONArray("data") ?: return emptyList()
        (0 until data.length()).mapNotNull { i ->
            val item = data.optJSONObject(i) ?: return@mapNotNull null
            val query = item.optString("query").trim()
            val answer = item.optString("answer").trim()
            if (query.isBlank() || answer.isBlank()) return@mapNotNull null
            val first = item.optLong("firstSeenTimestamp", 0L).takeIf { it > 0L }
                ?: item.optLong("createdTimestamp", 0L)
            val last = item.optLong("lastSeenTimestamp", 0L).takeIf { it > 0L }
                ?: item.optLong("lastUpdatedTimestamp", 0L)
            PassiveDnsRecord(
                query = query,
                answer = answer,
                rrType = item.optString("rrtype").uppercase(),
                times = item.optInt("times", 0),
                firstSeen = epochDate(first),
                lastSeen = epochDate(last)
            )
        }.distinctBy { "${it.query}|${it.answer}|${it.rrType}" }
            .sortedByDescending { it.times }
            .take(40)
    }.getOrDefault(emptyList())

    private fun epochDate(value: Long): String? {
        if (value <= 0L) return null
        return runCatchingCancellable {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(value))
        }.getOrNull()
    }
}
