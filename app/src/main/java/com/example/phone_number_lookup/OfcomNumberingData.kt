package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** One row from Ofcom's public number-block allocation files. */
data class OfcomNumberBlock(
    val block: String,
    val status: String,
    val provider: String? = null,
    val allocationDate: String? = null,
    val notes: String? = null,
    val dataset: String = "",
    val sourceUrl: String = ""
) {
    val isAllocated: Boolean get() = status.equals("Allocated", ignoreCase = true)
    val isReserved: Boolean get() = !isAllocated
}

/**
 * Ofcom's free weekly numbering data (CSV per number range). The file for the number's
 * range is downloaded and cached in memory for a day, then the longest matching block
 * prefix gives the current range holder and block status.
 */
object OfcomNumberingData {
    private const val BASE =
        "https://www.ofcom.org.uk/siteassets/resources/documents/phones-telecoms-and-internet/information-for-industry/numbering/regular-updates/telephone-numbers/"
    private const val TTL_MS = 24L * 60 * 60 * 1000
    private const val MAX_BODY = 6_000_000

    private data class CachedFile(val fetchedAt: Long, val rows: Map<String, OfcomNumberBlock>)
    private val cache = ConcurrentHashMap<String, CachedFile>()

    /** Accepts E.164 (+44...), local UK (07...) or 10-digit national forms. */
    internal fun nationalDigits(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        val national = when {
            digits.startsWith("44") && digits.length >= 11 -> "0" + digits.drop(2)
            digits.startsWith("0") -> digits
            digits.length == 10 -> "0$digits"
            else -> return null
        }
        if (national.length < 9) return null
        return national.drop(1)
    }

    internal fun fileFor(nationalDigits: String): String? = when {
        nationalDigits.startsWith("7") -> "s7.csv"
        nationalDigits.startsWith("2") -> "sabcde2.csv"
        nationalDigits.startsWith("3") -> "s3.csv"
        nationalDigits.startsWith("8") -> "s8.csv"
        nationalDigits.startsWith("9") -> "s9.csv"
        nationalDigits.startsWith("11") || nationalDigits.startsWith("12") -> "sabcde11_12.csv"
        nationalDigits.startsWith("13") -> "sabcde13.csv"
        nationalDigits.startsWith("14") -> "sabcde14.csv"
        nationalDigits.startsWith("15") -> "sabcde15.csv"
        nationalDigits.startsWith("16") -> "sabcde16.csv"
        nationalDigits.startsWith("17") -> "sabcde17.csv"
        nationalDigits.startsWith("18") -> "sabcde18.csv"
        nationalDigits.startsWith("19") -> "sabcde19.csv"
        nationalDigits.startsWith("1") -> "s1.csv"
        else -> null
    }

    suspend fun lookup(rawNumber: String): OfcomNumberBlock? = withContext(Dispatchers.IO) {
        val digits = nationalDigits(rawNumber) ?: return@withContext null
        val file = fileFor(digits) ?: return@withContext null
        val rows = loadRows(file) ?: return@withContext null
        val maxLen = minOf(digits.length, 8)
        for (len in maxLen downTo 3) {
            val match = rows[digits.take(len)]
            if (match != null) return@withContext match
        }
        null
    }

    private fun loadRows(file: String): Map<String, OfcomNumberBlock>? {
        val now = System.currentTimeMillis()
        cache[file]?.let { cached ->
            if (now - cached.fetchedAt <= TTL_MS) return cached.rows
        }
        val url = "$BASE$file?v=1"
        val response = ScanHttp.get(
            url = url,
            timeoutMs = 15_000,
            headers = mapOf("Accept" to "text/csv,*/*"),
            maxBodyChars = MAX_BODY
        )
        if (!response.isOk || response.body.isBlank()) return cache[file]?.rows
        val rows = parse(response.body, file, response.finalUrl.ifBlank { url })
        if (rows.isEmpty()) return cache[file]?.rows
        cache[file] = CachedFile(now, rows)
        return rows
    }

    internal fun parse(body: String, file: String = "", sourceUrl: String = ""): Map<String, OfcomNumberBlock> {
        val rows = HashMap<String, OfcomNumberBlock>()
        var header = true
        for (line in body.lineSequence()) {
            val clean = line.trim().trimEnd('\r')
            if (clean.isEmpty()) continue
            if (header) {
                header = false
                if (clean.startsWith("NMS", ignoreCase = true)) continue
            }
            val fields = splitCsvLine(clean)
            if (fields.size < 2) continue
            val blockLabel = fields[0].trim()
            val blockKey = blockLabel.filter { it.isDigit() }
            if (blockKey.length < 3) continue
            val status = fields.getOrNull(1).orEmpty().trim().ifBlank { "Unknown" }
            rows[blockKey] = OfcomNumberBlock(
                block = blockLabel,
                status = status,
                provider = fields.getOrNull(2).orEmpty().trim().takeIf { it.isNotBlank() },
                allocationDate = fields.getOrNull(4).orEmpty().trim().takeIf { it.isNotBlank() },
                notes = fields.getOrNull(5).orEmpty().trim().takeIf { it.isNotBlank() },
                dataset = "Ofcom numbering data ($file)",
                sourceUrl = sourceUrl
            )
        }
        return rows
    }

    private fun splitCsvLine(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cur.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        out.add(cur.toString())
                        cur.setLength(0)
                    }
                    else -> cur.append(c)
                }
            }
            i++
        }
        out.add(cur.toString())
        return out
    }
}
