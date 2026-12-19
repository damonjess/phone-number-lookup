package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------------------
// whocalls.app — free, keyless phone evidence API (60 reads/minute per IP)
// ---------------------------------------------------------------------------

data class WhoCallsReport(
    val e164: String,
    val numberType: String? = null,
    val country: String? = null,
    val region: String? = null,
    val originalCarrier: String? = null,
    val verdictLabel: String? = null,
    val verdictCode: String? = null,
    val verdictTone: String? = null,
    val trustScore: Int? = null,
    val trustLevel: String? = null,
    val evidenceStrength: Int? = null,
    val evidenceLabel: String? = null,
    val evidenceVerified: Boolean = false,
    val evidenceSources: List<String> = emptyList(),
    val summary: String = "",
    val reviews: Int = 0,
    val reports30d: Int = 0,
    val license: String? = null,
    val profileUrl: String
) {
    val hasReports: Boolean get() = reviews > 0 || reports30d > 0
}

object WhoCallsApp {
    suspend fun lookup(e164: String): WhoCallsReport? = withContext(Dispatchers.IO) {
        val digits = e164.filter { it.isDigit() }
        if (digits.length < 7) return@withContext null
        val response = ScanHttp.get(
            url = "https://whocalls.app/api/v1/number/$digits",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 300_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(e164, response.body)
    }

    internal fun parse(e164: String, body: String): WhoCallsReport? = runCatchingCancellable {
        val root = JSONObject(body)
        val number = root.optJSONObject("number") ?: JSONObject()
        val verdict = root.optJSONObject("verdict") ?: JSONObject()
        val evidence = root.optJSONObject("evidence") ?: JSONObject()
        val stats = root.optJSONObject("stats") ?: JSONObject()
        val label = verdict.str("label")
        val summary = root.str("summary")
        val parsedNumber = number.str("e164") ?: e164
        if (label == null && summary == null && number.length() == 0) return null
        WhoCallsReport(
            e164 = parsedNumber,
            numberType = number.str("type"),
            country = number.str("country"),
            region = number.str("region"),
            originalCarrier = number.str("original_carrier"),
            verdictLabel = label,
            verdictCode = verdict.str("code"),
            verdictTone = verdict.str("tone"),
            trustScore = root.intOrNull("trust_score"),
            trustLevel = root.str("trust_level"),
            evidenceStrength = evidence.intOrNull("strength"),
            evidenceLabel = evidence.str("label"),
            evidenceVerified = evidence.optBoolean("verified", false),
            evidenceSources = parseEvidenceSources(evidence.optJSONArray("sources")),
            summary = summary ?: "",
            reviews = stats.optInt("reviews", 0),
            reports30d = stats.optInt("reports_30d", 0),
            license = root.str("license"),
            // The API returns the real public page URL; the old /number/<digits> pattern returns 404.
            profileUrl = root.str("url") ?: "https://whocalls.app/"
        )
    }.getOrNull()

    private fun parseEvidenceSources(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val item = arr.opt(i)) {
                is String -> item.trim().takeIf { it.isNotEmpty() }
                is JSONObject -> item.str("name") ?: item.str("label") ?: item.str("source") ?: item.str("title")
                else -> null
            }
        }.distinct().take(6)
    }
}

// ---------------------------------------------------------------------------
// ShadyCall — free, keyless US/international phone reputation API
// ---------------------------------------------------------------------------

data class ShadyCallReport(
    val verdict: String? = null,
    val verdictLabel: String? = null,
    val score: Int? = null,
    val complaints: Int = 0,
    val ftcComplaints: Int = 0,
    val fccComplaints: Int = 0,
    val robocallComplaints: Int = 0,
    val topSubject: String? = null,
    val lastComplaint: String? = null,
    val reports: Int = 0,
    val badReports: Int = 0,
    val safeReports: Int = 0,
    val typeLabel: String? = null,
    val location: String? = null,
    val carrier: String? = null,
    val lineType: String? = null,
    val callerNames: List<String> = emptyList(),
    val url: String? = null,
    val attribution: String? = null
) {
    val hasReports: Boolean
        get() = reports > 0 || complaints > 0 || ftcComplaints > 0 || fccComplaints > 0 || (score ?: 0) > 0
}

object ShadyCall {
    /** Public number endpoint from shadycall.com; no key is needed. The site asks for a link back to [ShadyCallReport.url]. */
    suspend fun lookup(e164: String): ShadyCallReport? = withContext(Dispatchers.IO) {
        val digits = e164.filter { it.isDigit() }
        if (digits.length < 7) return@withContext null
        val response = ScanHttp.get(
            url = "https://shadycall.com/api/v1/number/$digits",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 200_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(response.body)
    }

    internal fun parse(body: String): ShadyCallReport? = runCatchingCancellable {
        val root = JSONObject(body)
        if (!root.has("verdict") && !root.has("number")) return null
        val names = mutableListOf<String>()
        root.optJSONArray("callerNames")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                val name = when (item) {
                    is String -> item.trim()
                    is JSONObject -> item.str("name") ?: item.str("callerName") ?: item.str("value")
                    else -> null
                }
                if (!name.isNullOrBlank()) names += name.take(80)
            }
        }
        ShadyCallReport(
            verdict = root.str("verdict"),
            verdictLabel = root.str("verdictLabel"),
            score = root.intOrNull("score"),
            complaints = root.optInt("complaints", 0),
            ftcComplaints = root.optInt("ftcComplaints", 0),
            fccComplaints = root.optInt("fccComplaints", 0),
            robocallComplaints = root.optInt("robocallComplaints", 0),
            topSubject = root.str("topSubject"),
            lastComplaint = root.str("lastComplaint")?.substringBefore('T'),
            reports = root.optInt("reports", 0),
            badReports = root.optInt("badReports", 0),
            safeReports = root.optInt("safeReports", 0),
            typeLabel = root.str("typeLabel"),
            location = root.str("location"),
            carrier = root.str("carrier"),
            lineType = root.str("lineType"),
            callerNames = names.distinct().take(6),
            url = root.str("url"),
            attribution = root.str("attribution")
        )
    }.getOrNull()
}

// ---------------------------------------------------------------------------
// NANPA numbering data — free area-code file for the US, Canada and Caribbean
// ---------------------------------------------------------------------------

data class NanpaAreaCode(
    val npa: String,
    val typeOfCode: String? = null,
    val assignable: String? = null,
    val assigned: String? = null,
    val assignmentDate: String? = null,
    val use: String? = null,
    val location: String? = null,
    val country: String? = null,
    val inService: String? = null,
    val inServiceDate: String? = null,
    val status: String? = null,
    val overlay: String? = null,
    val parentNpa: String? = null,
    val timeZone: String? = null,
    val areaServed: String? = null,
    val notes: String? = null
) {
    fun summaryLabel(): String = listOfNotNull(
        typeOfCode?.takeIf { it.isNotBlank() },
        assigned?.takeIf { it.isNotBlank() }?.let { "assigned: $it" },
        location?.takeIf { it.isNotBlank() }?.let { loc ->
            val cc = country?.takeIf { c -> c.isNotBlank() && !c.equals(loc, ignoreCase = true) && c != "US" }
            if (cc != null) "$loc, $cc" else loc
        }
    ).joinToString(" · ")
}

object NanpaNumberingData {
    const val SOURCE_URL = "https://reports.nanpa.com/public/npa_report.csv"
    private const val TTL_MS = 24L * 60 * 60 * 1000
    private const val MAX_BODY = 500_000

    @Volatile
    private var cache: Pair<Long, Map<String, NanpaAreaCode>>? = null

    suspend fun lookup(e164: String): NanpaAreaCode? = withContext(Dispatchers.IO) {
        val digits = e164.filter { it.isDigit() }
        if (!digits.startsWith("1") || digits.length != 11) return@withContext null
        val rows = load() ?: return@withContext null
        rows[digits.substring(1, 4)]
    }

    private fun load(): Map<String, NanpaAreaCode>? {
        val cached = cache
        if (cached != null && System.currentTimeMillis() - cached.first < TTL_MS) return cached.second
        val response = ScanHttp.get(
            url = SOURCE_URL,
            timeoutMs = 12_000,
            headers = mapOf("Accept" to "text/csv"),
            maxBodyChars = MAX_BODY
        )
        if (!response.isOk || response.body.isBlank()) return null
        val parsed = parse(response.body)
        if (parsed.isEmpty()) return null
        cache = System.currentTimeMillis() to parsed
        return parsed
    }

    internal fun parse(body: String): Map<String, NanpaAreaCode> {
        val rows = SanctionsScreener.parseCsvRows(body).toList()
        val headerIndex = rows.indexOfFirst { it.firstOrNull()?.trim()?.equals("NPA_ID", ignoreCase = true) == true }
        if (headerIndex < 0) return emptyMap()
        val header = rows[headerIndex].map { it.trim().uppercase() }
        fun col(name: String) = header.indexOf(name)
        val npaCol = col("NPA_ID")
        val out = LinkedHashMap<String, NanpaAreaCode>()
        for (row in rows.drop(headerIndex + 1)) {
            if (row.size <= npaCol) continue
            val npa = row.getOrNull(npaCol)?.trim().orEmpty()
            if (!npa.matches(Regex("\\d{3}"))) continue
            fun cell(name: String): String? {
                val idx = col(name)
                if (idx < 0) return null
                return row.getOrNull(idx)?.trim()?.takeIf { it.isNotEmpty() }
            }
            if (npa in out) continue
            out[npa] = NanpaAreaCode(
                npa = npa,
                typeOfCode = cell("TYPE_OF_CODE"),
                assignable = cell("ASSIGNABLE"),
                assigned = cell("ASSIGNED"),
                assignmentDate = cell("ASSIGNMENT_DT"),
                use = cell("USE"),
                location = cell("LOCATION"),
                country = cell("COUNTRY"),
                inService = cell("IN_SERVICE"),
                inServiceDate = cell("IN_SERVICE_DT"),
                status = cell("STATUS"),
                overlay = cell("OVERLAY"),
                parentNpa = cell("PARENT_NPA_ID"),
                timeZone = cell("TIME_ZONE"),
                areaServed = cell("AREA_SERVED"),
                notes = cell("NOTES")
            )
        }
        return out
    }
}

private fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
}

private fun JSONObject.intOrNull(key: String): Int? = when (val value = opt(key)) {
    is Number -> value.toInt()
    is String -> value.trim().toIntOrNull()
    else -> null
}
