package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.Normalizer

// ---------------------------------------------------------------------------
// Interpol public notices — free, keyless JSON API (unofficial, may block bots)
// ---------------------------------------------------------------------------

data class InterpolNotice(
    val entityId: String,
    val fullName: String,
    val forename: String? = null,
    val surname: String? = null,
    val dateOfBirth: String? = null,
    val nationalities: List<String> = emptyList(),
    val url: String
)

data class InterpolSearchReport(
    val checked: Boolean = true,
    val notices: List<InterpolNotice> = emptyList(),
    val noticeTotal: Int = notices.size
)

object InterpolNotices {
    private const val ENDPOINT = "https://ws-public.interpol.int/notices/v1/red"

    /**
     * Searches public Interpol Red Notices by family name and keeps only notices where every
     * word of the query appears in the notice name. A name match is a lead, not proof of identity.
     */
    suspend fun search(name: String): InterpolSearchReport? = withContext(Dispatchers.IO) {
        val tokens = name.trim().split(Regex("\\s+")).filter { it.length >= 2 }
        if (tokens.isEmpty()) return@withContext InterpolSearchReport()
        val surname = tokens.last()
        val url = "$ENDPOINT?name=${ScanHttp.encode(surname)}&resultPerPage=25"
        val response = ScanHttp.get(
            url = url,
            timeoutMs = 12_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 400_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(response.body, query = name)
    }

    internal fun parse(body: String, query: String = ""): InterpolSearchReport? = runCatchingCancellable {
        val root = JSONObject(body)
        val arr = root.optJSONObject("_embedded")?.optJSONArray("notices") ?: return@runCatchingCancellable InterpolSearchReport()
        val all = mutableListOf<InterpolNotice>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val surname = jsonText(item, "name")
            val forename = jsonText(item, "forename")
            val fullName = listOfNotNull(forename, surname).joinToString(" ").trim()
            if (fullName.isBlank()) continue
            val nationalities = mutableListOf<String>()
            item.optJSONArray("nationalities")?.let { nat ->
                for (j in 0 until nat.length()) {
                    nat.optString(j).trim().takeIf { it.isNotBlank() }?.let { nationalities += it }
                }
            }
            val entityId = jsonText(item, "entity_id") ?: continue
            val href = item.optJSONObject("_links")?.optJSONObject("self")?.let { jsonText(it, "href") }
                ?: "$ENDPOINT/${entityId.replace('/', '-')}"
            all += InterpolNotice(
                entityId = entityId,
                fullName = fullName,
                forename = forename,
                surname = surname,
                dateOfBirth = jsonText(item, "date_of_birth"),
                nationalities = nationalities.take(4),
                url = href
            )
        }
        val queryTokens = query.trim().split(Regex("\\s+"))
            .map { normalizeToken(it) }
            .filter { it.length >= 2 }
            // A middle name in the query may be missing from the notice. For multi-word queries,
            // require at least two matching words instead of all words.
        val requiredMatches = if (queryTokens.size <= 1) queryTokens.size else 2
        val filtered = if (queryTokens.isEmpty()) all else all.filter { notice ->
            val haystack = normalizeToken(notice.fullName)
            queryTokens.count { haystack.contains(it) } >= requiredMatches
        }
        InterpolSearchReport(
            checked = true,
            notices = filtered.take(8),
            noticeTotal = root.optInt("total", all.size)
        )
    }.getOrNull()

    private fun normalizeToken(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
}

// ---------------------------------------------------------------------------
// HM Land Registry Price Paid Data — free, keyless SPARQL sales by UK postcode
// ---------------------------------------------------------------------------

data class LandRegistrySale(
    val price: Int,
    val date: String,
    val propertyType: String? = null,
    val newBuild: Boolean? = null,
    val tenure: String? = null,
    val category: String? = null
)

data class LandRegistrySalesReport(
    val postcode: String,
    val sales: List<LandRegistrySale> = emptyList(),
    val medianPrice: Int? = null
) {
    val hasData: Boolean get() = sales.isNotEmpty()
    val latest: LandRegistrySale? get() = sales.firstOrNull()
    val sourceUrl: String get() = "https://landregistry.data.gov.uk/app/ppd/ppd_data?postcode=${ScanHttp.encode(postcode)}"
}

object LandRegistryPricePaid {
    private const val ENDPOINT = "https://landregistry.data.gov.uk/landregistry/query"
    private const val MAX_SALES = 100

    suspend fun lookup(postcode: String): LandRegistrySalesReport? = withContext(Dispatchers.IO) {
        val clean = normalizePostcode(postcode) ?: return@withContext null
        val query = buildQuery(clean)
        val response = ScanHttp.post(
            url = ENDPOINT,
            body = "query=${ScanHttp.encode(query)}",
            contentType = "application/x-www-form-urlencoded",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/sparql-results+json"),
            maxBodyChars = 500_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(clean, response.body)
    }

    internal fun normalizePostcode(raw: String): String? {
        val upper = raw.trim().uppercase().replace(Regex("\\s+"), " ")
        val compact = upper.replace(" ", "")
        if (!Regex("""[A-Z]{1,2}\d[A-Z\d]?\d[A-Z]{2}""").matches(compact)) return null
        return compact.dropLast(3) + " " + compact.takeLast(3)
    }

    internal fun buildQuery(postcode: String): String =
        """
        PREFIX ppd: <http://landregistry.data.gov.uk/def/ppi/>
        PREFIX lrcommon: <http://landregistry.data.gov.uk/def/common/>
        SELECT ?price ?date ?type ?newBuild ?tenure ?category WHERE {
          ?item ppd:propertyAddress ?addr .
          ?addr lrcommon:postcode "$postcode" .
          ?item ppd:pricePaid ?price ; ppd:transactionDate ?date ; ppd:propertyType ?type .
          OPTIONAL { ?item ppd:newBuild ?newBuild }
          OPTIONAL { ?item ppd:tenure ?tenure }
          OPTIONAL { ?item ppd:transactionCategory ?category }
        } ORDER BY DESC(?date) LIMIT $MAX_SALES
        """.trimIndent()

    internal fun parse(postcode: String, body: String): LandRegistrySalesReport? = runCatchingCancellable {
        val results = JSONObject(body).optJSONObject("results") ?: return null
        val bindings = results.optJSONArray("bindings") ?: return null
        val sales = mutableListOf<LandRegistrySale>()
        for (i in 0 until bindings.length()) {
            val row = bindings.optJSONObject(i) ?: continue
            val price = row.optJSONObject("price")?.optString("value")?.toIntOrNull() ?: continue
            val date = row.optJSONObject("date")?.optString("value")?.substringBefore('T') ?: continue
            val newBuildRaw = row.optJSONObject("newBuild")?.optString("value")?.lowercase()
            sales += LandRegistrySale(
                price = price,
                date = date,
                propertyType = shortUri(row.optJSONObject("type")?.optString("value")),
                newBuild = when {
                    newBuildRaw == null -> null
                    newBuildRaw.endsWith("true") || newBuildRaw == "1" -> true
                    newBuildRaw.endsWith("false") || newBuildRaw == "0" -> false
                    else -> null
                },
                tenure = shortUri(row.optJSONObject("tenure")?.optString("value")),
                category = shortUri(row.optJSONObject("category")?.optString("value"))
            )
        }
        val sorted = sales.sortedByDescending { it.date }.take(MAX_SALES)
        LandRegistrySalesReport(
            postcode = postcode,
            sales = sorted,
            medianPrice = medianOf(sorted.map { it.price })
        )
    }.getOrNull()

    internal fun medianOf(prices: List<Int>): Int? {
        if (prices.isEmpty()) return null
        val sorted = prices.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else ((sorted[mid - 1].toLong() + sorted[mid].toLong()) / 2).toInt()
    }

    private fun shortUri(value: String?): String? {
        val clean = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val tail = clean.substringAfterLast('/').substringAfterLast('#')
        return tail.takeIf { it.isNotBlank() }?.replace('-', ' ')
    }
}

private fun jsonText(obj: JSONObject, key: String): String? {
    if (!obj.has(key) || obj.isNull(key)) return null
    return obj.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
}
