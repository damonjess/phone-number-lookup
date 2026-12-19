package com.example.phone_number_lookup

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import java.util.Locale

data class SanctionsMatch(
    val listName: String,
    val entityName: String,
    val entityId: String,
    val aliases: List<String> = emptyList(),
    val birthDate: String? = null,
    val countries: List<String> = emptyList(),
    val addresses: List<String> = emptyList(),
    val identifiers: List<String> = emptyList(),
    val sanctionSummary: String = "",
    val entityUrl: String = "",
    val matchReason: String = ""
)

data class SanctionsScreenReport(
    val query: String,
    val matches: List<SanctionsMatch> = emptyList(),
    val listsChecked: List<String> = emptyList(),
    val listsFailed: List<String> = emptyList()
)

/**
 * Screens a person or entity name against the free OpenSanctions bulk files for the
 * US OFAC SDN, US OFAC Consolidated, EU Consolidated, UK Sanctions List and UN Security
 * Council lists. It also queries the free Interpol public Red Notice endpoint.
 * No API key is needed. Files are cached on disk for 7 days when a Context is available.
 * A name match is an investigative lead, not proof of identity.
 */
object SanctionsScreener {
    private data class Source(val key: String, val label: String, val url: String)

    private val SOURCES = listOf(
        Source("us_ofac_sdn", "US OFAC SDN", "https://data.opensanctions.org/datasets/latest/us_ofac_sdn/targets.simple.csv"),
        Source("us_ofac_cons", "US OFAC Consolidated", "https://data.opensanctions.org/datasets/latest/us_ofac_cons/targets.simple.csv"),
        Source("eu_fsf", "EU Consolidated List", "https://data.opensanctions.org/datasets/latest/eu_fsf/targets.simple.csv"),
        Source("gb_fcdo_sanctions", "UK Sanctions List", "https://data.opensanctions.org/datasets/latest/gb_fcdo_sanctions/targets.simple.csv"),
        Source("un_sc_sanctions", "UN Security Council", "https://data.opensanctions.org/datasets/latest/un_sc_sanctions/targets.simple.csv")
    )

    private const val TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_BODY = 12_000_000

    suspend fun screen(name: String, context: Context? = null): SanctionsScreenReport =
        withContext(Dispatchers.IO) {
            val query = name.trim()
            val queryTokens = normalize(query).split(' ').filter { it.isNotBlank() }
            if (queryTokens.isEmpty() || query.length < 3) {
                return@withContext SanctionsScreenReport(query = query)
            }

            coroutineScope {
                val results = SOURCES.map { source ->
                    async {
                        val (matches, ok) = screenSource(source, context, query)
                        Triple(source.label, matches, ok)
                    }
                }.awaitAll()
                val interpolDef = async { runCatchingCancellable { InterpolNotices.search(query) }.getOrNull() }
                val interpol = interpolDef.await()
                val interpolMatches = interpol?.notices.orEmpty().map { notice ->
                    SanctionsMatch(
                        listName = "Interpol Red Notice",
                        entityName = notice.fullName,
                        entityId = notice.entityId,
                        birthDate = notice.dateOfBirth,
                        countries = notice.nationalities,
                        entityUrl = notice.url,
                        sanctionSummary = "Public Interpol Red Notice. A name match is a lead, not proof of identity.",
                        matchReason = "Interpol name search match"
                    )
                }

                val allMatches = (results.flatMap { it.second } + interpolMatches)
                    .distinctBy { "${it.listName}|${it.entityId}|${it.entityName.lowercase()}" }
                    .sortedBy { if (it.matchReason.startsWith("Exact")) 0 else 1 }
                    .take(12)

                SanctionsScreenReport(
                    query = query,
                    matches = allMatches,
                    listsChecked = results.filter { it.third }.map { it.first } + if (interpol != null) listOf("Interpol Red Notices") else emptyList(),
                    listsFailed = results.filterNot { it.third }.map { it.first } + if (interpol == null) listOf("Interpol Red Notices") else emptyList()
                )
            }
        }

    private fun screenSource(
        source: Source,
        context: Context?,
        query: String
    ): Pair<List<SanctionsMatch>, Boolean> {
        val body = loadCsv(source, context) ?: return emptyList<SanctionsMatch>() to false
        val matches = mutableListOf<SanctionsMatch>()
        var header = true
        for (row in parseCsvRows(body)) {
            if (header) {
                header = false
                continue
            }
            if (row.size < 3) continue
            val id = row.getOrNull(0).orEmpty().trim()
            val name = row.getOrNull(2).orEmpty().trim()
            if (name.isBlank()) continue
            val aliasRaw = row.getOrNull(3).orEmpty()
            val aliases = aliasRaw.split(';').map { it.trim() }.filter { it.isNotBlank() && !it.equals(name, true) }

            val bestReason = matchesName(query, name, aliases) ?: continue

            matches += SanctionsMatch(
                listName = source.label,
                entityName = name,
                entityId = id,
                aliases = aliases.take(6),
                birthDate = row.getOrNull(4).orEmpty().trim().takeIf { it.isNotBlank() },
                countries = row.getOrNull(5).orEmpty().split(';').map { it.trim() }.filter { it.isNotBlank() },
                addresses = row.getOrNull(6).orEmpty().split(';').map { it.trim() }.filter { it.isNotBlank() }.take(3),
                identifiers = row.getOrNull(7).orEmpty().split(';').map { it.trim() }.filter { it.isNotBlank() }.take(4),
                sanctionSummary = row.getOrNull(8).orEmpty().trim().take(220),
                entityUrl = if (id.isNotBlank()) "https://www.opensanctions.org/entities/$id/" else "https://www.opensanctions.org/",
                matchReason = bestReason
            )
            if (matches.size >= 40) break
        }
        val ranked = matches.sortedBy { if (it.matchReason.startsWith("Exact")) 0 else 1 }.take(8)
        return ranked to true
    }

    private fun loadCsv(source: Source, context: Context?): String? {
        val cacheFile = context?.let { ctx ->
            File(File(ctx.cacheDir, "sanctions"), "${source.key}.csv")
        }
        if (cacheFile != null && cacheFile.isFile) {
            val fresh = runCatchingCancellable {
                cacheFile.bufferedReader().use { reader ->
                    val savedAt = reader.readLine()?.trim()?.toLongOrNull() ?: 0L
                    if (System.currentTimeMillis() - savedAt > TTL_MS) return@use null
                    reader.readText()
                }
            }.getOrNull()
            if (!fresh.isNullOrBlank()) return fresh
        }
        val response = ScanHttp.get(
            url = source.url,
            timeoutMs = 25_000,
            headers = mapOf("Accept" to "text/csv,application/json"),
            maxBodyChars = MAX_BODY
        )
        if (!response.isOk || response.body.isBlank()) return null
        if (!response.body.contains("\"name\"")) return null
        if (cacheFile != null) {
            runCatchingCancellable {
                cacheFile.parentFile?.mkdirs()
                val temp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                temp.bufferedWriter().use { writer ->
                    writer.write("${System.currentTimeMillis()}\n")
                    writer.write(response.body)
                }
                if (!temp.renameTo(cacheFile)) {
                    cacheFile.delete()
                    temp.renameTo(cacheFile)
                }
            }
        }
        return response.body
    }

    private fun normalize(value: String): String {
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
        val stripped = decomposed.replace(Regex("\\p{M}+"), "")
        return stripped.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    /** Minimal RFC-4180 style reader that also handles newlines inside quoted fields. */
    internal fun parseCsvRows(body: String): Sequence<List<String>> = sequence {
        val field = StringBuilder()
        val row = ArrayList<String>()
        var inQuotes = false
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < body.length && body[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> Unit
                    '\n' -> {
                        row.add(field.toString())
                        field.setLength(0)
                        if (row.any { it.isNotEmpty() }) yield(row.toList())
                        row.clear()
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            if (row.any { it.isNotBlank() }) yield(row.toList())
        }
    }

    /** Pure matching helper used by tests: returns true when the name or an alias matches. */
    internal fun matchesName(query: String, name: String, aliases: List<String> = emptyList()): String? {
        val qn = normalize(query)
        if (qn.isBlank()) return null
        val qTokens = qn.split(' ').filter { it.isNotBlank() }
        if (normalize(name) == qn) return "Exact name match"
        if (aliases.any { normalize(it) == qn }) return "Exact alias match"
        if (qTokens.size >= 2) {
            for (candidate in listOf(name) + aliases) {
                val cTokens = normalize(candidate).split(' ').filter { it.isNotBlank() }
                if (cTokens.size >= qTokens.size && cTokens.containsAll(qTokens)) return "All name tokens match"
            }
        }
        return null
    }
}
