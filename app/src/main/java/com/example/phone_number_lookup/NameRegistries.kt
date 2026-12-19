package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

// ---------------------------------------------------------------------------
// ICIJ Offshore Leaks Database (free OpenRefine reconciliation API)
// ---------------------------------------------------------------------------

data class OffshoreLeaksHit(
    val id: String,
    val name: String,
    val description: String,
    val recordType: String,
    val score: Double,
    val match: Boolean,
    val url: String
)

data class OffshoreLeaksReport(
    val hits: List<OffshoreLeaksHit> = emptyList()
) {
    val hasData: Boolean get() = hits.isNotEmpty()
}

object OffshoreLeaks {
    private const val ENDPOINT = "https://offshoreleaks.icij.org/api/v1/reconcile"
    private const val UA = "PhoneNumberLookup/1.0 (Android OSINT app)"
    private const val CACHE_TTL_MS = 30L * 60 * 1000
    private val cache = ConcurrentHashMap<String, Pair<Long, OffshoreLeaksReport>>()

    suspend fun search(name: String): OffshoreLeaksReport? = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.length < 3) return@withContext OffshoreLeaksReport()
        val key = clean.lowercase()
        cache[key]?.let { (savedAt, value) ->
            if (System.currentTimeMillis() - savedAt < CACHE_TTL_MS) return@withContext value
        }
        val body = JSONObject().put(
            "queries",
            JSONObject().put("q0", JSONObject().put("query", clean))
        ).toString()
        val response = ScanHttp.post(
            url = ENDPOINT,
            body = body,
            contentType = "application/json",
            timeoutMs = 20_000,
            headers = mapOf(
                "Accept" to "application/json",
                "User-Agent" to UA
            ),
            maxBodyChars = 300_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        val parsed = parse(response.body) ?: return@withContext null
        cache[key] = System.currentTimeMillis() to parsed
        parsed
    }

    internal fun parse(body: String): OffshoreLeaksReport? {
        return try {
            val root = JSONObject(body)
            val q0 = root.optJSONObject("q0") ?: return null
            val arr = q0.optJSONArray("result") ?: return OffshoreLeaksReport()
            val hits = (0 until arr.length()).mapNotNull { i ->
                val item = arr.optJSONObject(i) ?: return@mapNotNull null
                val hitName = item.optString("name").trim()
                val id = item.optString("id").trim()
                if (hitName.isBlank() || id.isBlank()) return@mapNotNull null
                val types = item.optJSONArray("types")
                val typeName = types?.optJSONObject(0)?.optString("name")?.trim().orEmpty()
                OffshoreLeaksHit(
                    id = id,
                    name = hitName,
                    description = item.optString("description").trim(),
                    recordType = typeName.ifBlank { "Node" },
                    score = item.optDouble("score", 0.0),
                    match = item.optBoolean("match", false),
                    url = "https://offshoreleaks.icij.org/nodes/$id"
                )
            }
            val ranked = hits.sortedWith(
                compareByDescending<OffshoreLeaksHit> { it.match }
                    .thenBy { typeRank(it.recordType) }
                    .thenByDescending { it.score }
            ).take(6)
            OffshoreLeaksReport(ranked)
        } catch (_: Exception) {
            null
        }
    }

    private fun typeRank(type: String): Int = when {
        type.contains("officer", ignoreCase = true) -> 0
        type.contains("entity", ignoreCase = true) -> 1
        type.contains("intermediary", ignoreCase = true) -> 2
        type.contains("address", ignoreCase = true) -> 4
        else -> 3
    }
}

// ---------------------------------------------------------------------------
// SEC EDGAR full-text search (free, keyless; needs a descriptive User-Agent)
// ---------------------------------------------------------------------------

data class SecEdgarHit(
    val adsh: String,
    val parties: List<String>,
    val form: String,
    val filingDate: String?,
    val description: String,
    val cik: String?,
    val url: String
)

object SecEdgar {
    private const val UA = "PhoneNumberLookup/1.0 (Android OSINT app)"
    private const val CACHE_TTL_MS = 30L * 60 * 1000
    private val cache = ConcurrentHashMap<String, Pair<Long, List<SecEdgarHit>>>()

    suspend fun search(name: String): List<SecEdgarHit>? = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.length < 3) return@withContext emptyList()
        val key = clean.lowercase()
        cache[key]?.let { (savedAt, value) ->
            if (System.currentTimeMillis() - savedAt < CACHE_TTL_MS) return@withContext value
        }
        val query = ScanHttp.encode("\"$clean\"")
        val url = "https://efts.sec.gov/LATEST/search-index?q=$query&size=10"
        val response = ScanHttp.get(
            url,
            timeoutMs = 20_000,
            headers = mapOf("Accept" to "application/json", "User-Agent" to UA),
            maxBodyChars = 600_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        val parsed = parse(response.body) ?: return@withContext null
        cache[key] = System.currentTimeMillis() to parsed
        parsed
    }

    internal fun parse(body: String): List<SecEdgarHit>? {
        return try {
            val root = JSONObject(body)
            val hits = root.optJSONObject("hits")?.optJSONArray("hits") ?: return emptyList()
            val seen = HashSet<String>()
            val out = ArrayList<SecEdgarHit>()
            for (i in 0 until hits.length()) {
                val src = hits.optJSONObject(i)?.optJSONObject("_source") ?: continue
                val adsh = src.optString("adsh").trim()
                val namesArr = src.optJSONArray("display_names")
                val parties = mutableListOf<String>()
                if (namesArr != null) {
                    for (j in 0 until namesArr.length()) {
                        val value = namesArr.optString(j).replace(Regex("\\s+"), " ").trim()
                        if (value.isNotBlank()) parties += value
                    }
                }
                if (parties.isEmpty()) continue
                val key = adsh.ifBlank { parties.joinToString("|") + "|" + src.optString("form") }
                if (!seen.add(key)) continue
                val ciks = src.optJSONArray("ciks")
                val cikFromName = Regex("""CIK\s+(\d+)""", RegexOption.IGNORE_CASE)
                    .find(parties.first())?.groupValues?.get(1)
                val cik = cikFromName ?: ciks?.optString(0)?.trim()?.takeIf { it.isNotBlank() }
                val form = src.optString("form").trim()
                val date = src.optString("file_date").trim().takeIf { it.isNotBlank() }
                val adshPath = adsh.replace("-", "")
                val cikPath = cik?.trimStart('0')?.ifBlank { cik }
                val url = if (!cikPath.isNullOrBlank() && adshPath.isNotBlank()) {
                    "https://www.sec.gov/Archives/edgar/data/$cikPath/$adshPath/$adsh-index.htm"
                } else {
                    "https://efts.sec.gov/LATEST/search-index?q=${ScanHttp.encode("\"$parties\"")}"
                }
                out += SecEdgarHit(
                    adsh = adsh,
                    parties = parties.take(3),
                    form = form,
                    filingDate = date,
                    description = src.optString("file_description").trim(),
                    cik = cik,
                    url = url
                )
                if (out.size >= 8) break
            }
            out.sortedByDescending { it.filingDate.orEmpty() }.take(6)
        } catch (_: Exception) {
            null
        }
    }
}

// ---------------------------------------------------------------------------
// NPPES NPI Registry (US healthcare providers; free, keyless, v2.1)
// ---------------------------------------------------------------------------

data class NpiRegistryHit(
    val npi: String,
    val displayName: String,
    val status: String,
    val enumerationDate: String?,
    val specialty: String?,
    val location: String?,
    val phone: String?,
    val url: String
)

object NppesRegistry {
    suspend fun search(name: String): List<NpiRegistryHit>? = withContext(Dispatchers.IO) {
        val tokens = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return@withContext emptyList()
        val params = buildString {
            append("https://npiregistry.cms.hhs.gov/api/?version=2.1&limit=10")
            if (tokens.size >= 2) {
                append("&first_name=").append(ScanHttp.encode(tokens.first()))
                append("&last_name=").append(ScanHttp.encode(tokens.last()))
            } else {
                append("&organization_name=").append(ScanHttp.encode(tokens.first()))
            }
        }
        val response = ScanHttp.get(
            params,
            timeoutMs = 18_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 600_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(response.body)
    }

    internal fun parse(body: String): List<NpiRegistryHit>? {
        return try {
            val root = JSONObject(body)
            val results = root.optJSONArray("results") ?: return emptyList()
            val out = ArrayList<NpiRegistryHit>()
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val basic = item.optJSONObject("basic") ?: JSONObject()
                val npi = item.optString("number").trim()
                if (npi.isBlank()) continue
                val org = basic.optString("organization_name").trim().takeIf { it.isNotBlank() && it != "--" }
                val first = basic.optString("first_name").trim()
                val middle = basic.optString("middle_name").trim()
                val last = basic.optString("last_name").trim()
                val credential = basic.optString("credential").trim().takeIf { it.isNotBlank() && it != "--" }.orEmpty()
                val display = org ?: listOf(first, middle, last)
                    .filter { it.isNotBlank() && it != "--" }
                    .joinToString(" ")
                    .ifBlank { "NPI $npi" }
                val fullName = if (org == null && credential.isNotBlank()) "$display, $credential" else display
                val addresses = item.optJSONArray("addresses")
                var location: String? = null
                var phone: String? = null
                var fallbackAddress: String? = null
                if (addresses != null) {
                    for (j in 0 until addresses.length()) {
                        val addr = addresses.optJSONObject(j) ?: continue
                        val formatted = listOf(
                            addr.optString("address_1").trim(),
                            listOf(addr.optString("city").trim(), addr.optString("state").trim())
                                .filter { it.isNotBlank() }.joinToString(", "),
                            addr.optString("postal_code").trim()
                        ).filter { it.isNotBlank() }.joinToString(", ")
                        val phoneValue = addr.optString("telephone_number").trim().takeIf { it.isNotBlank() }
                        if (addr.optString("address_purpose").equals("LOCATION", ignoreCase = true)) {
                            if (location == null && formatted.isNotBlank()) location = formatted
                            if (phone == null) phone = phoneValue
                        } else if (fallbackAddress == null && formatted.isNotBlank()) {
                            fallbackAddress = formatted
                            if (phone == null) phone = phoneValue
                        }
                    }
                }
                val specialty = primaryTaxonomy(item)
                out += NpiRegistryHit(
                    npi = npi,
                    displayName = fullName,
                    status = basic.optString("status").trim(),
                    enumerationDate = basic.optString("enumeration_date").trim().takeIf { it.isNotBlank() },
                    specialty = specialty,
                    location = location ?: fallbackAddress,
                    phone = phone,
                    url = "https://npiregistry.cms.hhs.gov/provider-view/$npi"
                )
            }
            out.sortedByDescending { it.status.equals("A", ignoreCase = true) }.take(8)
        } catch (_: Exception) {
            null
        }
    }

    private fun primaryTaxonomy(item: JSONObject): String? {
        val arr = item.optJSONArray("taxonomies") ?: return null
        var first: JSONObject? = null
        for (i in 0 until arr.length()) {
            val tax = arr.optJSONObject(i) ?: continue
            if (first == null) first = tax
            if (tax.optBoolean("primary", false)) return formatTaxonomy(tax)
        }
        return first?.let { formatTaxonomy(it) }
    }

    private fun formatTaxonomy(tax: JSONObject): String? {
        val desc = tax.optString("desc").trim()
        if (desc.isBlank()) return null
        val state = tax.optString("state").trim()
        return if (state.isNotBlank()) "$desc ($state)" else desc
    }
}

// ---------------------------------------------------------------------------
// Wikidata entity search (free, keyless; needs a descriptive User-Agent)
// ---------------------------------------------------------------------------

data class WikidataHit(
    val id: String,
    val label: String,
    val description: String,
    val url: String
)

object WikidataLookup {
    private const val UA = "PhoneNumberLookup/1.0 (Android OSINT app)"
    private const val CACHE_TTL_MS = 30L * 60 * 1000
    private val cache = ConcurrentHashMap<String, Pair<Long, List<WikidataHit>>>()

    suspend fun search(query: String, limit: Int = 5): List<WikidataHit>? = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()
        val key = "${clean.lowercase()}|$limit"
        cache[key]?.let { (savedAt, value) ->
            if (System.currentTimeMillis() - savedAt < CACHE_TTL_MS) return@withContext value
        }
        val url = "https://www.wikidata.org/w/api.php?action=wbsearchentities" +
            "&search=${ScanHttp.encode(clean)}&language=en&uselang=en&format=json&limit=$limit"
        val response = ScanHttp.get(
            url,
            timeoutMs = 15_000,
            headers = mapOf("Accept" to "application/json", "User-Agent" to UA),
            maxBodyChars = 200_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        val parsed = parse(response.body) ?: return@withContext null
        if (parsed.isNotEmpty()) cache[key] = System.currentTimeMillis() to parsed
        parsed
    }

    internal fun parse(body: String): List<WikidataHit>? {
        return try {
            val root = JSONObject(body)
            val search = root.optJSONArray("search") ?: return emptyList()
            val out = ArrayList<WikidataHit>()
            for (i in 0 until search.length()) {
                val item = search.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                val label = item.optString("label").trim().ifBlank {
                    item.optJSONObject("display")?.optJSONObject("label")?.optString("value")?.trim().orEmpty()
                }
                if (id.isBlank() || label.isBlank()) continue
                val desc = item.optString("description").trim().ifBlank {
                    item.optJSONObject("display")?.optJSONObject("description")?.optString("value")?.trim().orEmpty()
                }
                out += WikidataHit(
                    id = id,
                    label = label,
                    description = desc,
                    url = "https://www.wikidata.org/wiki/$id"
                )
            }
            out.distinctBy { it.id }.take(6)
        } catch (_: Exception) {
            null
        }
    }
}

// ---------------------------------------------------------------------------
// Combined name-registry lookup used by OSINT Pilot investigations
// ---------------------------------------------------------------------------

data class RegistrySearchReport(
    val name: String,
    val offshoreLeaks: List<OffshoreLeaksHit> = emptyList(),
    val secEdgar: List<SecEdgarHit> = emptyList(),
    val nppes: List<NpiRegistryHit> = emptyList(),
    val wikidata: List<WikidataHit> = emptyList(),
    val offshoreLeaksChecked: Boolean = false,
    val secEdgarChecked: Boolean = false,
    val nppesChecked: Boolean = false,
    val wikidataChecked: Boolean = false
) {
    val hasData: Boolean
        get() = offshoreLeaks.isNotEmpty() || secEdgar.isNotEmpty() ||
            nppes.isNotEmpty() || wikidata.isNotEmpty()

    val checkedCount: Int
        get() = listOf(offshoreLeaksChecked, secEdgarChecked, nppesChecked, wikidataChecked).count { it }
}

object NameRegistries {
    suspend fun search(name: String): RegistrySearchReport? = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.length < 3) return@withContext null
        coroutineScope {
            val offshoreDef = async {
                withTimeoutOrNull(22_000L) {
                    runCatchingCancellable { OffshoreLeaks.search(clean) }.getOrNull()
                }
            }
            val secDef = async {
                withTimeoutOrNull(22_000L) {
                    runCatchingCancellable { SecEdgar.search(clean) }.getOrNull()
                }
            }
            val nppesDef = async {
                withTimeoutOrNull(20_000L) {
                    runCatchingCancellable { NppesRegistry.search(clean) }.getOrNull()
                }
            }
            val wikidataDef = async {
                withTimeoutOrNull(18_000L) {
                    runCatchingCancellable { WikidataLookup.search(clean) }.getOrNull()
                }
            }
            val offshore = offshoreDef.await()
            val sec = secDef.await()
            val nppes = nppesDef.await()
            val wikidata = wikidataDef.await()
            RegistrySearchReport(
                name = clean,
                offshoreLeaks = offshore?.hits.orEmpty(),
                secEdgar = sec.orEmpty(),
                nppes = nppes.orEmpty(),
                wikidata = wikidata.orEmpty(),
                offshoreLeaksChecked = offshore != null,
                secEdgarChecked = sec != null,
                nppesChecked = nppes != null,
                wikidataChecked = wikidata != null
            )
        }
    }
}
