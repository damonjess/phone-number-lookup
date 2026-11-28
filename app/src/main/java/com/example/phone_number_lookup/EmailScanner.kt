package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class BreachReport(
    val email: String,
    val breached: Boolean,
    val breachNames: List<String>,
    val error: String? = null,
    val checkedAt: Long = System.currentTimeMillis(),
    /** Catalogue metadata (date, domain, size, description) for the named breaches. */
    val details: List<BreachDetail> = emptyList(),
    /** Device/OS/IP metadata recovered from infostealer records (HudsonRock Cavalier). */
    val stealers: List<StealerRecord> = emptyList(),
    /** How many corporate and personal services the stealer logs tie this address to. */
    val stealerCorporateServices: Int = 0,
    val stealerUserServices: Int = 0
)

object EmailScanner {

    suspend fun check(email: String): BreachReport = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (clean.isEmpty() || !clean.contains("@")) {
            return@withContext BreachReport(clean, false, emptyList(), "Enter a valid email address")
        }

        val encoded = URLEncoder.encode(clean, "UTF-8")

        val basicDeferred = async {
            ScanHttp.get("https://api.xposedornot.com/v1/check-email/$encoded", timeoutMs = 15_000)
        }
        val analyticsDeferred = async {
            ScanHttp.get("https://api.xposedornot.com/v1/breach-analytics?email=$encoded", timeoutMs = 15_000)
        }
        val hudsonRockDeferred = async {
            checkHudsonRockStealers(encoded)
        }
        val combDeferred = async {
            checkProxyNovaCombCount(encoded)
        }
        val pasteDeferred = async {
            checkPastebinDumps(encoded)
        }

        val response = basicDeferred.await()
        val analyticsResponse = analyticsDeferred.await()
        val hudsonRock = hudsonRockDeferred.await()
        val stealerFindings = hudsonRock.findings

        if (response.isNetworkError && stealerFindings.isEmpty()) {
            return@withContext BreachReport(clean, false, emptyList(), "Network error contacting breach databases")
        }
        if (response.code == 429 && stealerFindings.isEmpty()) {
            return@withContext BreachReport(clean, false, emptyList(), "XposedOrNot rate limit reached. Wait a minute and try again.")
        }
        if (response.code >= 500 && stealerFindings.isEmpty()) {
            return@withContext BreachReport(clean, false, emptyList(), "XposedOrNot is having problems (HTTP ${response.code}). Try again later.")
        }

        val baseReport = if (response.code == 404 || response.body.isBlank()) {
            BreachReport(clean, false, emptyList())
        } else {
            parseBreach(clean, response.body)
        }

        val detailedDetails = if (analyticsResponse.isOk && analyticsResponse.body.isNotBlank()) {
            parseDetailedAnalytics(analyticsResponse.body)
        } else {
            emptyMap()
        }

        val enrichedList = baseReport.breachNames.map { name ->
            detailedDetails[name.lowercase()] ?: name
        } + stealerFindings + combDeferred.await() + pasteDeferred.await()

        val finalNames = distinctBreaches(enrichedList)
        BreachReport(
            email = clean,
            breached = finalNames.isNotEmpty(),
            breachNames = finalNames,
            error = if (finalNames.isEmpty()) baseReport.error else null,
            details = BreachCatalog.lookup(finalNames),
            stealers = hudsonRock.records,
            stealerCorporateServices = hudsonRock.corporateServices,
            stealerUserServices = hudsonRock.userServices
        )
    }

    /**
     * Collapses the different spellings a feed uses for one breach ("Neiman Marcus" vs
     * "NeimanMarcus") while keeping each infostealer record separate, since two infections on
     * different dates are two records.
     */
    internal fun distinctBreaches(names: List<String>): List<String> = names.distinctBy { name ->
        if (name.startsWith("Infostealer Log", ignoreCase = true)) name.lowercase()
        else breachNameKey(name)
    }

    /** Extracts breach year and exposed data classes from XposedOrNot's breach-analytics response. */
    private fun parseDetailedAnalytics(body: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        runCatching {
            val root = JSONObject(body)
            val details = root.optJSONObject("ExposedBreaches")?.optJSONArray("breaches_details") ?: return emptyMap()
            for (i in 0 until details.length()) {
                val item = details.optJSONObject(i) ?: continue
                val breach = item.optString("breach").takeIf { it.isNotBlank() } ?: continue
                val year = item.optString("xposed_date").takeIf { it.isNotBlank() }
                val data = item.optString("xposed_data").replace(";", ", ").takeIf { it.isNotBlank() }
                val summary = buildString {
                    append(breach)
                    if (year != null || data != null) {
                        append(" (")
                        if (year != null) append(year)
                        if (year != null && data != null) append(" • ")
                        if (data != null) append(data)
                        append(")")
                    }
                }
                map[breach.lowercase()] = summary
            }
        }
        return map
    }

    internal data class HudsonRockStealers(
        val findings: List<String> = emptyList(),
        val records: List<StealerRecord> = emptyList(),
        val corporateServices: Int = 0,
        val userServices: Int = 0
    )

    /**
     * Queries HudsonRock's free Cavalier OSINT endpoint for infostealer infection records.
     * Passwords are deliberately never read, stored or displayed.
     */
    private fun checkHudsonRockStealers(encodedEmail: String): HudsonRockStealers {
        val response = ScanHttp.get(
            "https://cavalier.hudsonrock.com/api/json/v2/osint-tools/search-by-email?email=$encodedEmail",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return HudsonRockStealers()
        return runCatching {
            val root = JSONObject(response.body)
            val stealers = root.optJSONArray("stealers") ?: return HudsonRockStealers()
            val findings = mutableListOf<String>()
            val records = mutableListOf<StealerRecord>()
            for (i in 0 until stealers.length()) {
                val s = stealers.optJSONObject(i) ?: continue
                val date = s.optString("date_compromised").substringBefore('T')
                    .takeIf { it.isNotBlank() } ?: "unknown date"
                val os = s.optString("operating_system").takeIf { it.isNotBlank() }
                records += StealerRecord(
                    date = date,
                    operatingSystem = os,
                    computerName = s.optString("computer_name").takeIf { it.isNotBlank() },
                    ip = s.optString("ip").takeIf { it.isNotBlank() },
                    malware = s.optString("malware_path").takeIf { it.isNotBlank() },
                    antivirus = jsonArrayText(s.opt("antiviruses")),
                    family = s.optString("stealer_family").takeIf { it.isNotBlank() }
                )
                findings += "Infostealer Log (HudsonRock • $date${if (os != null) " • $os" else ""})"
            }
            HudsonRockStealers(
                findings = findings,
                records = records,
                corporateServices = root.optInt("total_corporate_services", 0),
                userServices = root.optInt("total_user_services", 0)
            )
        }.getOrDefault(HudsonRockStealers())
    }

    private fun jsonArrayText(value: Any?): String? = when (value) {
        is org.json.JSONArray -> (0 until value.length())
            .mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
            .joinToString(", ")
            .takeIf { it.isNotBlank() }
        is String -> value.takeIf { it.isNotBlank() }
        else -> null
    }

    /**
     * Checks ProxyNova's public COMB (Compilation of Many Breaches) endpoint for record presence.
     * Only reports the matched record count — never displays or stores any password strings.
     */
    private fun checkProxyNovaCombCount(encodedEmail: String): List<String> {
        val response = ScanHttp.get(
            "https://api.proxynova.com/comb?query=$encodedEmail&start=0&limit=5",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return emptyList()
        return runCatching {
            val count = JSONObject(response.body).optInt("count", 0)
            if (count > 0) {
                listOf("COMB Historical Credential Compilation ($count record${if (count == 1) "" else "s"} matched)")
            } else emptyList()
        }.getOrDefault(emptyList())
    }

    /**
     * Searches Psbdmp's public Pastebin dump index for pastes containing the email address.
     */
    private fun checkPastebinDumps(encodedEmail: String): List<String> {
        val response = ScanHttp.get(
            "https://psbdmp.ws/api/v3/search/$encodedEmail",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(response.body)
            val data = root.optJSONArray("data") ?: return emptyList()
            if (data.length() > 0) {
                listOf("Public Pastebin Dump Archive (${data.length()} paste${if (data.length() == 1) "" else "s"} matched)")
            } else emptyList()
        }.getOrDefault(emptyList())
    }

    internal fun parseBreach(email: String, body: String): BreachReport {
        return try {
            val root = JSONObject(body)
            if (root.has("Error")) {
                return BreachReport(email, false, emptyList())
            }
            val breaches = root.optJSONArray("breaches")
            val names = mutableListOf<String>()
            if (breaches != null) {
                for (i in 0 until breaches.length()) {
                    val inner: JSONArray? = breaches.optJSONArray(i)
                    if (inner != null) {
                        for (j in 0 until inner.length()) {
                            inner.optString(j).takeIf { it.isNotBlank() }?.let { names.add(it) }
                        }
                    } else {
                        breaches.optString(i).takeIf { it.isNotBlank() }?.let { names.add(it) }
                    }
                }
            }
            BreachReport(email, names.isNotEmpty(), names.distinct())
        } catch (_: Exception) {
            BreachReport(email, false, emptyList(), "Could not parse XposedOrNot response")
        }
    }
}
