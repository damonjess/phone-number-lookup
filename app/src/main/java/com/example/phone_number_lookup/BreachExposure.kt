package com.example.phone_number_lookup

import com.google.i18n.phonenumbers.PhoneNumberUtil

/** One infostealer infection record, as returned by HudsonRock's Cavalier endpoint. */
data class StealerRecord(
    val date: String,
    val operatingSystem: String? = null,
    val computerName: String? = null,
    val ip: String? = null,
    val malware: String? = null,
    val antivirus: String? = null,
    val family: String? = null
)

/** A data class exposed by one or more breaches, e.g. "Phone numbers". */
data class ExposedDataGroup(val label: String, val breaches: List<String>)

/**
 * Identity of a breach independent of the feed's styling: "Neiman Marcus", "NeimanMarcus"
 * and "Neiman-Marcus" are the same record.
 */
internal fun breachNameKey(name: String): String =
    name.substringBefore('(').lowercase().filter { it.isLetterOrDigit() }

/**
 * What the breach feeds let us say beyond the breach names: the exposed data categories,
 * any literal phone numbers recovered from descriptions and stealer fields, and the
 * stealer device metadata itself. Only values the sources actually returned are kept.
 */
data class BreachExposure(
    val exposedGroups: List<ExposedDataGroup> = emptyList(),
    val phoneNumbers: List<String> = emptyList(),
    val stealerRecords: List<StealerRecord> = emptyList(),
    val analysedBreaches: Int = 0
) {
    val phoneExposureBreaches: List<String>
        get() = exposedGroups
            .firstOrNull { it.label.contains("phone", ignoreCase = true) }
            ?.breaches
            .orEmpty()

    val hasAnything: Boolean
        get() = exposedGroups.isNotEmpty() || phoneNumbers.isNotEmpty() || stealerRecords.isNotEmpty()
}

object BreachExposureExtractor {

    private val PHONE_CANDIDATE = Regex("""(?<![\w.])\+?\d[\d ().-]{8,}\d(?![\w.])""")
    private val DATE_ONLY = Regex("""\d{4}(-\d{2}-\d{2})?""")

    /** Words that identify a real exposed-data label rather than a year, count or OS. */
    private val DATA_CLASS_HINTS = listOf(
        "email", "password", "phone", "name", "address", "username", "ip address",
        "date of birth", "credit card", "bank", "geographic", "job", "social",
        "device", "passport", "security question", "password hint", "interest",
        "auth", "browsing", "purchase", "location"
    )

    private val util: PhoneNumberUtil = PhoneNumberUtil.getInstance()

    fun extract(report: BreachReport): BreachExposure {
        val fromCatalogue = report.details.flatMap { detail ->
            detail.dataClasses.map { dataClass -> dataClass to detail.name }
        }
        // XposedOrNot embeds the data classes in the name itself:
        // "Adobe (2013 • Email addresses, Password hints, Passwords)".
        val fromNames = report.breachNames.flatMap { name ->
            dataClassesFromName(name).map { dataClass -> dataClass to breachLabel(name) }
        }

        val groups = (fromCatalogue + fromNames)
            .groupBy({ it.first }, { it.second })
            .map { (label, names) ->
                // The catalogue and the analytics feed label the same breach differently.
                ExposedDataGroup(label, names.distinctBy { breachNameKey(it) })
            }
            .sortedByDescending { it.breaches.size }

        val numbers = LinkedHashSet<String>()
        report.details.forEach { detail -> numbers += phoneNumbersIn(detail.description) }
        report.breachNames.forEach { name -> numbers += phoneNumbersIn(name) }
        report.stealers.forEach { stealer ->
            listOfNotNull(
                stealer.computerName,
                stealer.ip,
                stealer.malware,
                stealer.antivirus,
                stealer.family
            ).forEach { field -> numbers += phoneNumbersIn(field) }
        }

        return BreachExposure(
            exposedGroups = groups,
            phoneNumbers = numbers.toList(),
            stealerRecords = report.stealers,
            analysedBreaches = report.breachNames.size
        )
    }

    private fun breachLabel(rawName: String): String =
        rawName.substringBefore('(').trim().ifBlank { rawName.take(48) }

    /**
     * Pulls exposed data classes out of an analytics label. Infostealer rows carry
     * dates and an OS in the same parenthetical, so only recognised data-class words
     * are kept.
     */
    internal fun dataClassesFromName(rawName: String): List<String> {
        if (rawName.startsWith("Infostealer Log", ignoreCase = true)) return emptyList()
        val inner = rawName.substringAfter('(', "").substringBefore(')')
        if (inner.isBlank()) return emptyList()
        return inner.split('•', ',')
            .map { it.trim() }
            .filter { it.isNotBlank() && !DATE_ONLY.matches(it) }
            .filter { part -> DATA_CLASS_HINTS.any { hint -> part.contains(hint, ignoreCase = true) } }
            .map { part -> part.replaceFirstChar { it.uppercase() } }
            .distinct()
    }

    /**
     * Pulls phone numbers out of free text. Conservative by design: a candidate needs
     * 10-15 digits and must satisfy libphonenumber, so dates and IDs are rejected.
     */
    internal fun phoneNumbersIn(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return PHONE_CANDIDATE.findAll(text).mapNotNull { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length !in 10..15) return@mapNotNull null
            val international = if (match.value.trimStart().startsWith("+")) "+$digits" else digits
            runCatchingCancellable {
                val parsed = util.parse(international, if (international.startsWith("+")) "ZZ" else "GB")
                if (!util.isPossibleNumber(parsed)) null
                else util.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
            }.getOrNull()
        }.distinct().toList()
    }
}
