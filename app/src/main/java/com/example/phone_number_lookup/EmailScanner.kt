package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** A credential entry (plaintext, hash, or upstream server-redacted sample) recovered from public dumps. */
data class LeakedCredential(
    val email: String,
    val password: String,
    val source: String,
    val format: String = EmailScanner.classifyCredentialFormat(password),
    val isMasked: Boolean = format == "Redacted by Source API" || format == "Masked Sample"
)

/** Password storage strength and exposed credential-field metrics from XposedOrNot & LeakCheck. */
data class PasswordStorageMetrics(
    val plainTextCount: Int = 0,
    val easyToCrackCount: Int = 0,
    val strongHashCount: Int = 0,
    val unknownCount: Int = 0,
    val leakCheckExposedFields: List<String> = emptyList(),
    val perBreachRisk: Map<String, String> = emptyMap()
) {
    val hasMetrics: Boolean
        get() = plainTextCount > 0 || easyToCrackCount > 0 || strongHashCount > 0 ||
            unknownCount > 0 || leakCheckExposedFields.isNotEmpty() || perBreachRisk.isNotEmpty()

    fun summaryLabels(): List<String> = buildList {
        if (plainTextCount > 0) add("$plainTextCount PlainText")
        if (easyToCrackCount > 0) add("$easyToCrackCount Easy-to-Crack")
        if (strongHashCount > 0) add("$strongHashCount Strong Hash")
        if (unknownCount > 0) add("$unknownCount Unknown Storage")
    }
}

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
    val stealerUserServices: Int = 0,
    /** Extracted email:password pairs and stealer samples from COMB, Pastebin, Web & HudsonRock. */
    val leakedCredentials: List<LeakedCredential> = emptyList(),
    /** Password storage strength & field exposure metrics from XposedOrNot and LeakCheck. */
    val passwordMetrics: PasswordStorageMetrics = PasswordStorageMetrics(),
    /** Phone numbers & masked recovery hints recovered from paste dumps & breach records. */
    val extractedPhones: List<AttributedValue> = emptyList(),
    /** Physical / street / postal addresses recovered from paste dumps & breach records. */
    val extractedAddresses: List<AttributedValue> = emptyList()
)

object EmailScanner {

    private val BCRYPT_REGEX = Regex("^\\\$2[aby]\\\$\\d{2}\\\$.{53}$")
    private val MD5_REGEX = Regex("^[0-9a-fA-F]{32}$")
    private val SHA1_REGEX = Regex("^[0-9a-fA-F]{40}$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val CRYPT_HASH_REGEX = Regex("^(\\\$[156]\\\$.+|\\\$argon2[id]*\\\$.+|pbkdf2_[a-z0-9]+\\\$.+|sha\\d+\\\$.+)", RegexOption.IGNORE_CASE)

    private val GENERIC_LOCAL_PARTS = setOf(
        "admin", "administrator", "contact", "support", "info", "sales",
        "hello", "office", "service", "billing", "security", "help", "mail", "user", "test"
    )

    internal fun classifyCredentialFormat(password: String, forceMasked: Boolean = false): String {
        val clean = password.trim()
        return when {
            forceMasked || clean.contains("••") || clean.contains("**") -> "Redacted by Source API"
            BCRYPT_REGEX.matches(clean) -> "Hash (bcrypt)"
            MD5_REGEX.matches(clean) -> "Hash (MD5)"
            SHA1_REGEX.matches(clean) -> "Hash (SHA-1)"
            SHA256_REGEX.matches(clean) -> "Hash (SHA-256)"
            CRYPT_HASH_REGEX.matches(clean) -> "Password Hash"
            else -> "Plaintext"
        }
    }

    suspend fun check(email: String): BreachReport = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (clean.isEmpty() || !clean.contains("@")) {
            return@withContext BreachReport(clean, false, emptyList(), "Enter a valid email address")
        }

        val encoded = URLEncoder.encode(clean, "UTF-8")
        val localPart = clean.substringBefore('@').trim()

        val basicDeferred = async {
            ScanHttp.get("https://api.xposedornot.com/v1/check-email/$encoded", timeoutMs = 15_000)
        }
        val analyticsDeferred = async {
            ScanHttp.get("https://api.xposedornot.com/v1/breach-analytics?email=$encoded", timeoutMs = 15_000)
        }
        val leakCheckDeferred = async {
            checkLeakCheckPublic(encoded)
        }
        val hudsonRockDeferred = async {
            checkHudsonRockStealers(clean, encoded)
        }
        val combDeferred = async {
            checkProxyNovaComb(clean, encoded)
        }
        val handleCombDeferred = async {
            checkProxyNovaHandleComb(clean, localPart)
        }
        val pasteDeferred = async {
            checkPastebinDumps(clean, encoded)
        }
        val webCredsDeferred = async {
            withTimeoutOrNull(7_000L) { checkWebCredentialSnippets(clean) } ?: PasteDumpResult()
        }

        val response = basicDeferred.await()
        val analyticsResponse = analyticsDeferred.await()
        val leakCheck = leakCheckDeferred.await()
        val hudsonRock = hudsonRockDeferred.await()
        val comb = combDeferred.await()
        val handleComb = handleCombDeferred.await()
        val paste = pasteDeferred.await()
        val webCreds = webCredsDeferred.await()

        val secondaryFindings = hudsonRock.findings + comb.findings + handleComb.findings +
            paste.findings + webCreds.findings + leakCheck.sources

        val candidatePool = comb.credentials + paste.credentials + webCreds.credentials +
            handleComb.allHandleCredentials
        val allCredentials = resolveAndUnmaskCredentials(
            credentials = comb.credentials + paste.credentials + webCreds.credentials +
                handleComb.surfacedCredentials + hudsonRock.credentials,
            candidatePool = candidatePool
        )

        if (response.isNetworkError && secondaryFindings.isEmpty() && allCredentials.isEmpty()) {
            return@withContext BreachReport(clean, false, emptyList(), "Network error contacting breach databases")
        }
        if (response.code == 429 && secondaryFindings.isEmpty() && allCredentials.isEmpty()) {
            return@withContext BreachReport(clean, false, emptyList(), "XposedOrNot rate limit reached. Wait a minute and try again.")
        }
        if (response.code >= 500 && secondaryFindings.isEmpty() && allCredentials.isEmpty()) {
            return@withContext BreachReport(clean, false, emptyList(), "XposedOrNot is having problems (HTTP ${response.code}). Try again later.")
        }

        val baseReport = if (!response.isOk || response.code == 404 || response.body.isBlank()) {
            BreachReport(clean, false, emptyList())
        } else {
            parseBreach(clean, response.body)
        }

        val detailedDetails = if (analyticsResponse.isOk && analyticsResponse.body.isNotBlank()) {
            parseDetailedAnalytics(analyticsResponse.body)
        } else {
            emptyMap()
        }

        val xonMetrics = if (analyticsResponse.isOk && analyticsResponse.body.isNotBlank()) {
            parseXposedOrNotPasswordMetrics(analyticsResponse.body)
        } else {
            PasswordStorageMetrics()
        }

        val mergedMetrics = xonMetrics.copy(
            leakCheckExposedFields = leakCheck.exposedFields
        )

        val enrichedList = baseReport.breachNames.map { name ->
            detailedDetails[name.lowercase()] ?: name
        } + hudsonRock.findings + comb.findings + handleComb.findings +
            paste.findings + webCreds.findings + leakCheck.sources

        val finalNames = distinctBreaches(enrichedList)
        val catalogDetails = BreachCatalog.lookup(finalNames)

        val extraBreachPhones = mutableListOf<AttributedValue>()
        extraBreachPhones += paste.phones
        extraBreachPhones += webCreds.phones
        catalogDetails.forEach { detail ->
            BreachExposureExtractor.phoneNumbersIn(detail.description).forEach { num ->
                extraBreachPhones += AttributedValue(num, "Breach Record (${detail.name})")
            }
        }
        hudsonRock.records.forEach { stealer ->
            listOfNotNull(stealer.computerName, stealer.ip, stealer.malware, stealer.family).forEach { field ->
                BreachExposureExtractor.phoneNumbersIn(field).forEach { num ->
                    extraBreachPhones += AttributedValue(num, "HudsonRock Stealer Log")
                }
            }
        }

        val dedupedPhones = extraBreachPhones
            .distinctBy { it.value.filter { c -> c.isDigit() || c == '*' }.ifEmpty { it.value.lowercase() } }
        val dedupedAddresses = (paste.addresses + webCreds.addresses)
            .distinctBy { it.value.lowercase().replace(Regex("\\s+"), " ").trim() }

        val isBreached = finalNames.isNotEmpty() || allCredentials.isNotEmpty()

        BreachReport(
            email = clean,
            breached = isBreached,
            breachNames = finalNames,
            error = if (!isBreached) baseReport.error else null,
            details = catalogDetails,
            stealers = hudsonRock.records,
            stealerCorporateServices = hudsonRock.corporateServices,
            stealerUserServices = hudsonRock.userServices,
            leakedCredentials = allCredentials,
            passwordMetrics = mergedMetrics,
            extractedPhones = dedupedPhones,
            extractedAddresses = dedupedAddresses
        )
    }

    /**
     * Cross-correlates upstream-redacted samples (such as HudsonRock's `J********&`) against
     * unmasked passwords recovered from COMB, alias-COMB, Pastebin, or web paste snippets,
     * replacing any matched mask with its full plaintext password.
     */
    internal fun resolveAndUnmaskCredentials(
        credentials: List<LeakedCredential>,
        candidatePool: List<LeakedCredential> = credentials
    ): List<LeakedCredential> {
        val unmaskedCandidates = candidatePool.filter { !it.isMasked && it.password.isNotBlank() }
        val resolved = credentials.map { cred ->
            if (!cred.isMasked) return@map cred
            val match = unmaskedCandidates.firstOrNull { cand ->
                matchesPasswordMask(cred.password, cand.password)
            }
            if (match != null) {
                val fmt = classifyCredentialFormat(match.password)
                LeakedCredential(
                    email = cred.email,
                    password = match.password,
                    source = "${cred.source} (Unmasked via ${match.source})",
                    format = fmt,
                    isMasked = false
                )
            } else {
                cred
            }
        }
        return deduplicateCredentials(resolved)
    }

    internal fun matchesPasswordMask(masked: String, candidate: String): Boolean {
        val m = masked.trim()
        val c = candidate.trim()
        if (m.isEmpty() || c.isEmpty()) return false
        if (!m.any { it == '*' || it == '•' }) return m == c

        // 1. Exact character-for-character length match where '*' / '•' is a single-char wildcard
        if (m.length == c.length) {
            var allMatch = true
            for (i in m.indices) {
                val mc = m[i]
                if (mc != '*' && mc != '•' && mc != c[i]) {
                    allMatch = false
                    break
                }
            }
            if (allMatch) return true
        }

        // 2. Variable-length middle mask fallback (when source collapses middle to fixed asterisks)
        val firstMask = m.indexOfFirst { it == '*' || it == '•' }
        val lastMask = m.indexOfLast { it == '*' || it == '•' }
        val prefix = m.substring(0, firstMask)
        val suffix = m.substring(lastMask + 1)
        val maskSpan = m.substring(firstMask, lastMask + 1)
        if (prefix.isNotEmpty() && suffix.isNotEmpty() && maskSpan.all { it == '*' || it == '•' } && maskSpan.length >= 3) {
            if (c.length >= prefix.length + suffix.length + 1 && c.startsWith(prefix) && c.endsWith(suffix)) {
                return true
            }
        }
        return false
    }

    private fun deduplicateCredentials(list: List<LeakedCredential>): List<LeakedCredential> {
        val map = LinkedHashMap<String, LeakedCredential>()
        for (cred in list) {
            val key = "${cred.email.lowercase()}|${cred.password}"
            val existing = map[key]
            if (existing == null || (existing.isMasked && !cred.isMasked)) {
                map[key] = cred
            }
        }
        return map.values.toList()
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

    /** Extracts password storage strength metrics & per-breach password risk from XposedOrNot. */
    internal fun parseXposedOrNotPasswordMetrics(body: String): PasswordStorageMetrics {
        return runCatching {
            val root = JSONObject(body)
            val pwdStrength = root.optJSONObject("BreachMetrics")
                ?.optJSONArray("passwords_strength")
                ?.optJSONObject(0)
            val plain = pwdStrength?.optInt("PlainText", 0) ?: 0
            val easy = pwdStrength?.optInt("EasyToCrack", 0) ?: 0
            val strong = pwdStrength?.optInt("StrongHash", 0) ?: 0
            val unknown = pwdStrength?.optInt("Unknown", 0) ?: 0

            val perBreach = LinkedHashMap<String, String>()
            val details = root.optJSONObject("ExposedBreaches")?.optJSONArray("breaches_details")
            if (details != null) {
                for (i in 0 until details.length()) {
                    val d = details.optJSONObject(i) ?: continue
                    val name = d.optString("breach").takeIf { it.isNotBlank() } ?: continue
                    val rawRisk = d.optString("password_risk").trim().lowercase()
                    val label = when (rawRisk) {
                        "plaintext" -> "PlainText"
                        "easytocrack" -> "Easy-to-Crack"
                        "hardtocrack", "stronghash" -> "Strong Hash"
                        "unknown" -> "Unknown"
                        else -> null
                    }
                    if (label != null) {
                        perBreach[name] = label
                    }
                }
            }

            PasswordStorageMetrics(
                plainTextCount = plain,
                easyToCrackCount = easy,
                strongHashCount = strong,
                unknownCount = unknown,
                perBreachRisk = perBreach
            )
        }.getOrDefault(PasswordStorageMetrics())
    }

    internal data class LeakCheckResult(
        val exposedFields: List<String> = emptyList(),
        val sources: List<String> = emptyList()
    )

    private fun checkLeakCheckPublic(encodedEmail: String): LeakCheckResult {
        val resp = ScanHttp.get(
            "https://leakcheck.io/api/public?check=$encodedEmail",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!resp.isOk || resp.body.isBlank()) return LeakCheckResult()
        return parseLeakCheckPublic(resp.body)
    }

    internal fun parseLeakCheckPublic(body: String): LeakCheckResult {
        return runCatching {
            val root = JSONObject(body)
            if (!root.optBoolean("success", false)) return LeakCheckResult()
            val fields = mutableListOf<String>()
            val fieldsArr = root.optJSONArray("fields")
            if (fieldsArr != null) {
                for (i in 0 until fieldsArr.length()) {
                    fieldsArr.optString(i).takeIf { it.isNotBlank() }?.let { fields += it }
                }
            }
            val sources = mutableListOf<String>()
            val sourcesArr = root.optJSONArray("sources")
            if (sourcesArr != null) {
                for (i in 0 until sourcesArr.length()) {
                    val s = sourcesArr.optJSONObject(i) ?: continue
                    val name = s.optString("name").takeIf { it.isNotBlank() } ?: continue
                    val date = s.optString("date").takeIf { it.isNotBlank() }
                    sources += if (date != null) "$name ($date)" else name
                }
            }
            LeakCheckResult(
                exposedFields = fields.distinct(),
                sources = sources.distinct()
            )
        }.getOrDefault(LeakCheckResult())
    }

    internal data class HudsonRockStealers(
        val findings: List<String> = emptyList(),
        val records: List<StealerRecord> = emptyList(),
        val credentials: List<LeakedCredential> = emptyList(),
        val corporateServices: Int = 0,
        val userServices: Int = 0
    )

    /**
     * Queries HudsonRock's free Cavalier OSINT endpoint for infostealer infection records
     * and any masked password samples returned in stealer telemetry.
     */
    private fun checkHudsonRockStealers(cleanEmail: String, encodedEmail: String): HudsonRockStealers {
        val response = ScanHttp.get(
            "https://cavalier.hudsonrock.com/api/json/v2/osint-tools/search-by-email?email=$encodedEmail",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return HudsonRockStealers()
        return parseHudsonRockStealers(cleanEmail, response.body)
    }

    internal fun parseHudsonRockStealers(cleanEmail: String, body: String): HudsonRockStealers {
        return runCatching {
            val root = JSONObject(body)
            val stealers = root.optJSONArray("stealers") ?: return HudsonRockStealers()
            val findings = mutableListOf<String>()
            val records = mutableListOf<StealerRecord>()
            val credentials = mutableListOf<LeakedCredential>()

            fun collectPasswordArray(arr: JSONArray?, sourceLabel: String) {
                if (arr == null) return
                for (j in 0 until arr.length()) {
                    val pwd = arr.optString(j).trim()
                    if (pwd.isNotBlank() && pwd != "null") {
                        val fmt = classifyCredentialFormat(pwd, forceMasked = pwd.contains('*') || pwd.contains('•'))
                        credentials += LeakedCredential(
                            email = cleanEmail,
                            password = pwd,
                            source = sourceLabel,
                            format = fmt,
                            isMasked = fmt == "Redacted by Source API" || fmt == "Masked Sample"
                        )
                    }
                }
            }

            collectPasswordArray(root.optJSONArray("top_passwords"), "HudsonRock Cavalier")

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
                collectPasswordArray(s.optJSONArray("top_passwords"), "HudsonRock Cavalier ($date)")
                findings += "Infostealer Log (HudsonRock • $date${if (os != null) " • $os" else ""})"
            }
            HudsonRockStealers(
                findings = findings,
                records = records,
                credentials = credentials,
                corporateServices = root.optInt("total_corporate_services", 0),
                userServices = root.optInt("total_user_services", 0)
            )
        }.getOrDefault(HudsonRockStealers())
    }

    private fun jsonArrayText(value: Any?): String? = when (value) {
        is JSONArray -> (0 until value.length())
            .mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
            .joinToString(", ")
            .takeIf { it.isNotBlank() }
        is String -> value.takeIf { it.isNotBlank() }
        else -> null
    }

    internal data class CombResult(
        val findings: List<String> = emptyList(),
        val credentials: List<LeakedCredential> = emptyList()
    )

    /**
     * Queries ProxyNova's public COMB (Compilation of Many Breaches) endpoint and extracts
     * matching email:password pairs from the returned `lines` array.
     */
    private fun checkProxyNovaComb(cleanEmail: String, encodedEmail: String): CombResult {
        val response = ScanHttp.get(
            "https://api.proxynova.com/comb?query=$encodedEmail&start=0&limit=100",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return CombResult()
        return parseProxyNovaComb(cleanEmail, response.body)
    }

    internal fun parseProxyNovaComb(cleanEmail: String, body: String): CombResult {
        return runCatching {
            val root = JSONObject(body)
            val count = root.optInt("count", 0)
            val lines = root.optJSONArray("lines")
            val credentials = mutableListOf<LeakedCredential>()

            if (lines != null) {
                for (i in 0 until lines.length()) {
                    val rawLine = lines.optString(i).trim()
                    if (rawLine.isEmpty()) continue
                    parseCombCredentialLine(cleanEmail, rawLine)?.let { credentials += it }
                }
            }

            val deduped = deduplicateCredentials(credentials)
            val findings = when {
                deduped.isNotEmpty() -> listOf(
                    "COMB Historical Credential Compilation (${deduped.size} credential${if (deduped.size == 1) "" else "s"} extracted)"
                )
                count > 0 -> listOf(
                    "COMB Historical Credential Compilation ($count record${if (count == 1) "" else "s"} matched)"
                )
                else -> emptyList()
            }
            CombResult(findings = findings, credentials = deduped)
        }.getOrDefault(CombResult())
    }

    internal fun parseCombCredentialLine(cleanEmail: String, rawLine: String): LeakedCredential? {
        val trimmed = rawLine.trim()
        if (trimmed.length <= cleanEmail.length + 1) return null
        if (!trimmed.startsWith(cleanEmail, ignoreCase = true)) return null
        val sep = trimmed[cleanEmail.length]
        if (sep != ':' && sep != ';' && sep != '|' && sep != '\t') return null
        val matchedEmail = trimmed.substring(0, cleanEmail.length)
        val pwd = trimmed.substring(cleanEmail.length + 1).trim()
        if (pwd.isBlank() || pwd.equals("null", ignoreCase = true)) return null
        return LeakedCredential(
            email = matchedEmail,
            password = pwd,
            source = "ProxyNova COMB"
        )
    }

    internal data class HandleCombResult(
        val findings: List<String> = emptyList(),
        val surfacedCredentials: List<LeakedCredential> = emptyList(),
        val allHandleCredentials: List<LeakedCredential> = emptyList()
    )

    /**
     * Queries ProxyNova COMB by the email's local-part handle when distinctive (`length >= 6`)
     * to recover plaintext credentials from sibling email providers or username-only lines,
     * which can also unmask server-redacted HudsonRock password samples.
     */
    private fun checkProxyNovaHandleComb(cleanEmail: String, localPart: String): HandleCombResult {
        val cleanHandle = localPart.trim()
        if (cleanHandle.length < 6 || cleanHandle.lowercase() in GENERIC_LOCAL_PARTS) {
            return HandleCombResult()
        }
        val encodedHandle = URLEncoder.encode(cleanHandle, "UTF-8")
        val response = ScanHttp.get(
            "https://api.proxynova.com/comb?query=$encodedHandle&start=0&limit=100",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return HandleCombResult()
        return parseProxyNovaHandleComb(cleanEmail, cleanHandle, response.body)
    }

    internal fun parseProxyNovaHandleComb(
        cleanEmail: String,
        localPart: String,
        body: String
    ): HandleCombResult {
        return runCatching {
            val lines = JSONObject(body).optJSONArray("lines") ?: return HandleCombResult()
            val exactEmailCreds = mutableListOf<LeakedCredential>()
            val siblingHandleCreds = mutableListOf<LeakedCredential>()

            for (i in 0 until lines.length()) {
                val raw = lines.optString(i).trim()
                if (raw.isEmpty()) continue
                val sepIdx = raw.indexOfAny(charArrayOf(':', ';', '|', '\t'))
                if (sepIdx <= 0 || sepIdx >= raw.lastIndex) continue
                val identity = raw.substring(0, sepIdx).trim()
                val pwd = raw.substring(sepIdx + 1).trim()
                if (pwd.isBlank() || pwd.equals("null", ignoreCase = true)) continue

                if (identity.equals(cleanEmail, ignoreCase = true)) {
                    exactEmailCreds += LeakedCredential(
                        email = identity,
                        password = pwd,
                        source = "ProxyNova COMB"
                    )
                } else {
                    val idLocal = identity.substringBefore('@')
                    if (idLocal.equals(localPart, ignoreCase = true)) {
                        siblingHandleCreds += LeakedCredential(
                            email = identity,
                            password = pwd,
                            source = "ProxyNova COMB (Handle Reuse)"
                        )
                    }
                }
            }

            val isDistinctiveHandle = localPart.length >= 7 &&
                (localPart.any { it.isDigit() } || '_' in localPart || '.' in localPart || localPart.length >= 10)
            val surfaced = deduplicateCredentials(
                exactEmailCreds + if (isDistinctiveHandle) siblingHandleCreds.take(5) else emptyList()
            )
            val allHandle = deduplicateCredentials(exactEmailCreds + siblingHandleCreds)
            val findings = if (exactEmailCreds.isEmpty() && isDistinctiveHandle && siblingHandleCreds.isNotEmpty()) {
                listOf("COMB Handle Reuse (@$localPart • ${siblingHandleCreds.size} sibling credential(s))")
            } else emptyList()

            HandleCombResult(
                findings = findings,
                surfacedCredentials = surfaced,
                allHandleCredentials = allHandle
            )
        }.getOrDefault(HandleCombResult())
    }

    internal data class PasteDumpResult(
        val findings: List<String> = emptyList(),
        val credentials: List<LeakedCredential> = emptyList(),
        val phones: List<AttributedValue> = emptyList(),
        val addresses: List<AttributedValue> = emptyList()
    )

    /**
     * Searches Psbdmp's public Pastebin dump index (with `.cc` mirror fallback) for pastes
     * containing the email address and extracts email:password pairs, phones, and addresses.
     */
    private fun checkPastebinDumps(cleanEmail: String, encodedEmail: String): PasteDumpResult {
        var activeHost = "https://psbdmp.ws"
        var response = ScanHttp.get(
            "$activeHost/api/v3/search/$encodedEmail",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) {
            activeHost = "https://psbdmp.cc"
            response = ScanHttp.get(
                "$activeHost/api/v3/search/$encodedEmail",
                timeoutMs = 7_000,
                headers = mapOf("Accept" to "application/json")
            )
        }
        if (!response.isOk || response.body.isBlank()) return PasteDumpResult()
        val initial = parsePastebinSearch(cleanEmail, response.body)

        val extraCreds = mutableListOf<LeakedCredential>()
        val extraPhones = mutableListOf<AttributedValue>()
        val extraAddresses = mutableListOf<AttributedValue>()

        for (pasteId in initial.pasteIdsToInspect.take(3)) {
            val dumpResp = ScanHttp.get(
                "$activeHost/api/v3/dump/$pasteId",
                timeoutMs = 5_000,
                maxBodyChars = 250_000,
                headers = mapOf("Accept" to "application/json, text/plain;q=0.9")
            )
            if (dumpResp.isOk && dumpResp.body.isNotBlank()) {
                val dumpText = extractDumpBodyText(dumpResp.body)
                val sourceLabel = "Pastebin Dump ($pasteId)"
                extraCreds += extractCredentialsFromText(
                    cleanEmail = cleanEmail,
                    text = dumpText,
                    source = sourceLabel
                )
                val (p, a) = extractTargetPhonesAndAddresses(cleanEmail, dumpText, sourceLabel)
                extraPhones += p
                extraAddresses += a
            }
        }

        val combinedCreds = deduplicateCredentials(initial.credentials + extraCreds)
        val combinedPhones = (initial.phones + extraPhones)
            .distinctBy { it.value.filter { c -> c.isDigit() || c == '*' }.ifEmpty { it.value.lowercase() } }
        val combinedAddresses = (initial.addresses + extraAddresses)
            .distinctBy { it.value.lowercase().replace(Regex("\\s+"), " ").trim() }

        return PasteDumpResult(
            findings = initial.findings,
            credentials = combinedCreds,
            phones = combinedPhones,
            addresses = combinedAddresses
        )
    }

    /**
     * Searches indexed open-web snippets & GitHub issues/commits for `email:password` combo lines.
     */
    private suspend fun checkWebCredentialSnippets(cleanEmail: String): PasteDumpResult = kotlinx.coroutines.coroutineScope {
        val dork = "\"$cleanEmail:\""
        val braveDef = async { runCatching { OpenWebOsintScraper.scrapeBraveHtml(dork) }.getOrDefault(emptyList()) }
        val bingDef = async { runCatching { OpenWebOsintScraper.scrapeBingHtml(dork) }.getOrDefault(emptyList()) }
        val ghDef = async { runCatching { OpenWebOsintScraper.scrapeGitHubIssuesAndCommits(cleanEmail) }.getOrDefault(emptyList()) }

        val items = braveDef.await() + bingDef.await() + ghDef.await()
        if (items.isEmpty()) return@coroutineScope PasteDumpResult()

        val creds = mutableListOf<LeakedCredential>()
        val phones = mutableListOf<AttributedValue>()
        val addresses = mutableListOf<AttributedValue>()

        for (item in items) {
            val combinedText = "${item.title}\n${item.snippet}"
            val src = "Web / Paste Index (${item.source})"
            creds += extractCredentialsFromText(cleanEmail, combinedText, src)
            val (p, a) = extractTargetPhonesAndAddresses(cleanEmail, combinedText, src)
            phones += p
            addresses += a
        }

        val dedupedCreds = deduplicateCredentials(creds)
        PasteDumpResult(
            findings = if (dedupedCreds.isNotEmpty()) {
                listOf("Indexed Web Credential Dump (${dedupedCreds.size} credential${if (dedupedCreds.size == 1) "" else "s"} extracted)")
            } else emptyList(),
            credentials = dedupedCreds,
            phones = phones.distinctBy { it.value.filter { c -> c.isDigit() || c == '*' }.ifEmpty { it.value.lowercase() } },
            addresses = addresses.distinctBy { it.value.lowercase().replace(Regex("\\s+"), " ").trim() }
        )
    }

    internal data class ParsedPastebinSearch(
        val findings: List<String> = emptyList(),
        val credentials: List<LeakedCredential> = emptyList(),
        val phones: List<AttributedValue> = emptyList(),
        val addresses: List<AttributedValue> = emptyList(),
        val pasteIdsToInspect: List<String> = emptyList()
    )

    internal fun parsePastebinSearch(cleanEmail: String, body: String): ParsedPastebinSearch {
        return runCatching {
            val trimmed = body.trim()
            val data: JSONArray = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                else -> JSONObject(trimmed).optJSONArray("data") ?: return ParsedPastebinSearch()
            }
            if (data.length() == 0) return ParsedPastebinSearch()

            val credentials = mutableListOf<LeakedCredential>()
            val phones = mutableListOf<AttributedValue>()
            val addresses = mutableListOf<AttributedValue>()
            val idsToFetch = mutableListOf<String>()

            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                val sourceLabel = if (id.isNotBlank()) "Pastebin Dump ($id)" else "Pastebin Dump"
                val inlineText = listOf(
                    item.optString("text"),
                    item.optString("content"),
                    item.optString("preview")
                ).firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()

                if (inlineText.isNotBlank()) {
                    val foundInline = extractCredentialsFromText(cleanEmail, inlineText, sourceLabel)
                    val (inlinePhones, inlineAddresses) = extractTargetPhonesAndAddresses(cleanEmail, inlineText, sourceLabel)
                    credentials += foundInline
                    phones += inlinePhones
                    addresses += inlineAddresses
                    if (foundInline.isEmpty() && inlinePhones.isEmpty() && inlineAddresses.isEmpty() && id.isNotBlank()) {
                        idsToFetch += id
                    }
                } else if (id.isNotBlank()) {
                    idsToFetch += id
                }
            }

            val pasteCount = data.length()
            val findings = listOf(
                "Public Pastebin Dump Archive ($pasteCount paste${if (pasteCount == 1) "" else "s"} matched)"
            )
            ParsedPastebinSearch(
                findings = findings,
                credentials = deduplicateCredentials(credentials),
                phones = phones.distinctBy { it.value.filter { c -> c.isDigit() || c == '*' }.ifEmpty { it.value.lowercase() } },
                addresses = addresses.distinctBy { it.value.lowercase().replace(Regex("\\s+"), " ").trim() },
                pasteIdsToInspect = idsToFetch.distinct()
            )
        }.getOrDefault(ParsedPastebinSearch())
    }

    private val KV_PHONE_REGEX = Regex(
        """(?i)["']?(?:phone|phone_number|mobile|tel|telephone)["']?\s*[:=]\s*["']?(\+?[\d*•xX()\s.-]{7,22})["']?"""
    )
    private val KV_ADDR_REGEX = Regex(
        """(?i)["']?(?:address|street|street_address|billing_address|shipping_address|home_address)["']?\s*[:=]\s*["']([^"'\r\n]{5,120})["']"""
    )
    private val KV_POSTCODE_REGEX = Regex(
        """(?i)["']?(?:postcode|postal_code|zip|zipcode)["']?\s*[:=]\s*["']?([A-Za-z0-9 -]{4,12})["']?"""
    )
    private val KV_CITY_REGEX = Regex(
        """(?i)["']?city["']?\s*[:=]\s*["']([A-Za-z .'-]{2,40})["']"""
    )
    private val STREET_LINE_REGEX = Regex(
        """\b(\d{1,5}\s+[A-Za-z0-9.'-]+(?:\s+[A-Za-z0-9.'-]+){0,4}\s+(?:Street|St|Road|Rd|Avenue|Ave|Lane|Ln|Drive|Dr|Close|Way|Court|Ct|Place|Pl|Boulevard|Blvd|Terrace|Gardens|Grove|Crescent|Square|Parkway|Pkwy)(?:,\s*[A-Za-z0-9 .'-]{2,35}){0,3}(?:,?\s*[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}|\s+\d{5}(?:-\d{4})?)?)\b""",
        RegexOption.IGNORE_CASE
    )

    private val ANY_EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    /**
     * Extracts phone numbers and physical/postal addresses scoped strictly to records or
     * surrounding lines containing [cleanEmail] inside a paste/breach text snippet.
     */
    internal fun extractTargetPhonesAndAddresses(
        cleanEmail: String,
        text: String,
        source: String
    ): Pair<List<AttributedValue>, List<AttributedValue>> {
        if (text.isBlank() || cleanEmail.isBlank()) return emptyList<AttributedValue>() to emptyList()
        val windows = mutableListOf<String>()

        // 1. Capture flat JSON objects containing cleanEmail without crossing object boundaries
        Regex("""\{[^{}]{0,800}${Regex.escape(cleanEmail)}[^{}]{0,800}\}""", RegexOption.IGNORE_CASE)
            .findAll(text)
            .forEach { m ->
                val block = m.value
                val emailsInBlock = ANY_EMAIL_REGEX.findAll(block).map { it.value.lowercase() }.distinct().toList()
                if (emailsInBlock.all { it == cleanEmail.lowercase() }) {
                    windows += block
                }
            }

        // 2. Capture line-scoped windows, stopping before any line that belongs to a different email or JSON record
        val lines = text.lines()
        fun hasOtherEmail(line: String): Boolean =
            ANY_EMAIL_REGEX.findAll(line).any { !it.value.equals(cleanEmail, ignoreCase = true) }

        for (i in lines.indices) {
            val current = lines[i]
            if (!current.contains(cleanEmail, ignoreCase = true) || hasOtherEmail(current)) continue
            val isSingleLineJson = current.trim().startsWith("{") && current.trim().endsWith("}")
            if (isSingleLineJson) {
                windows += current
                continue
            }
            val collected = mutableListOf<String>()
            for (up in (i - 1) downTo (i - 2).coerceAtLeast(0)) {
                val prev = lines[up]
                if (hasOtherEmail(prev) || prev.trim().endsWith("}")) break
                collected.add(0, prev)
                if (prev.trim().startsWith("{")) break
            }
            collected += current
            for (down in (i + 1)..(i + 3).coerceAtMost(lines.lastIndex)) {
                val next = lines[down]
                if (hasOtherEmail(next) || next.trim().startsWith("{")) break
                collected += next
                if (next.trim().endsWith("}")) break
            }
            windows += collected.joinToString("\n")
        }

        if (windows.isEmpty()) return emptyList<AttributedValue>() to emptyList()

        val phones = mutableListOf<AttributedValue>()
        val addresses = mutableListOf<AttributedValue>()

        for (window in windows) {
            KV_PHONE_REGEX.findAll(window).forEach { m ->
                val raw = m.groupValues[1].trim()
                val digits = raw.filter { it.isDigit() }
                if (digits.length in 7..15 || raw.contains('*')) {
                    phones += AttributedValue(raw, source)
                }
            }
            BreachExposureExtractor.phoneNumbersIn(window).forEach { e164 ->
                phones += AttributedValue(e164, source)
            }
            phones += EmailAttributionEngine.extractPhoneNumbersFromText(window, source)

            val kvStreet = KV_ADDR_REGEX.find(window)?.groupValues?.get(1)?.trim()
            val kvCity = KV_CITY_REGEX.find(window)?.groupValues?.get(1)?.trim()
            val kvPostal = KV_POSTCODE_REGEX.find(window)?.groupValues?.get(1)?.trim()

            if (!kvStreet.isNullOrBlank()) {
                val combined = listOfNotNull(
                    kvStreet,
                    kvCity?.takeIf { !kvStreet.contains(it, ignoreCase = true) },
                    kvPostal?.takeIf { !kvStreet.contains(it, ignoreCase = true) }
                ).joinToString(", ")
                addresses += AttributedValue(combined, source)
            } else if (!kvPostal.isNullOrBlank() && !kvCity.isNullOrBlank()) {
                addresses += AttributedValue("$kvCity, $kvPostal", source)
            }

            STREET_LINE_REGEX.findAll(window).forEach { m ->
                val addr = m.groupValues[1].replace(Regex("\\s+"), " ").trim().trimEnd(',')
                if (addr.length >= 8) {
                    addresses += AttributedValue(addr, source)
                }
            }
            EmailAttributionEngine.extractLocationsFromText(window, source).forEach { loc ->
                addresses += loc
            }
        }

        val cleanPhones = phones.distinctBy {
            it.value.filter { c -> c.isDigit() || c == '*' }.ifEmpty { it.value.lowercase() }
        }
        val cleanAddresses = addresses.distinctBy {
            it.value.lowercase().replace(Regex("\\s+"), " ").trim()
        }
        return cleanPhones to cleanAddresses
    }

    private fun extractDumpBodyText(rawBody: String): String {
        val trimmed = rawBody.trim()
        if (!trimmed.startsWith("{")) return rawBody
        return runCatching {
            val obj = JSONObject(trimmed)
            listOf(
                obj.optString("content"),
                obj.optString("data"),
                obj.optString("text")
            ).firstOrNull { it.isNotBlank() && it != "null" } ?: rawBody
        }.getOrDefault(rawBody)
    }

    /**
     * Extracts `email:password` (or `;` / `|` delimited) credential pairs for [cleanEmail]
     * from unstructured paste/dump snippets.
     */
    internal fun extractCredentialsFromText(
        cleanEmail: String,
        text: String,
        source: String
    ): List<LeakedCredential> {
        if (text.isBlank() || cleanEmail.isBlank()) return emptyList()
        val pattern = Regex(
            """(?i)(?<![A-Za-z0-9._%+-])(${Regex.escape(cleanEmail)})\s*[:;|]\s*([^\r\n\t ]{1,128})"""
        )
        val out = mutableListOf<LeakedCredential>()
        for (match in pattern.findAll(text)) {
            val matchedEmail = match.groupValues[1]
            val candidatePwd = match.groupValues[2]
                .substringBefore('<')
                .substringBefore('"')
                .substringBefore('\'')
                .trimEnd(',', ';', '|')
                .trim()
            if (candidatePwd.isBlank() || candidatePwd.equals("null", ignoreCase = true)) continue
            if (candidatePwd.startsWith("//")) continue // Reject URL-like schemes
            out += LeakedCredential(
                email = matchedEmail,
                password = candidatePwd,
                source = source
            )
        }
        return deduplicateCredentials(out)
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
