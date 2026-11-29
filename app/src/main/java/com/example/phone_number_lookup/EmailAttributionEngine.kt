package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class AttributedValue(
    val value: String,
    val source: String
)

data class AttributedProfileLink(
    val handle: String,
    val platform: String,
    val url: String
)

data class TimelineEvent(
    val date: String,
    val label: String,
    val source: String
)

data class StealerSubjectProfile(
    val computerUsername: String?,
    val maskedIp: String?,
    val operatingSystem: String?,
    val dateCompromised: String?,
    val antiviruses: List<String> = emptyList(),
    val allUsernames: List<String> = emptyList(),
    val allMaskedIps: List<String> = emptyList(),
    val allDates: List<String> = emptyList()
)

data class GitHubUserProfile(
    val createdAt: String? = null,
    val updatedAt: String? = null
)

data class EmailAttributionReport(
    val email: String,
    val namesFound: List<AttributedValue> = emptyList(),
    val usernamesFound: List<AttributedValue> = emptyList(),
    val profileLinks: List<AttributedProfileLink> = emptyList(),
    val locationsFound: List<AttributedValue> = emptyList(),
    val phonesFound: List<AttributedValue> = emptyList(),
    val avatarUrls: List<String> = emptyList(),
    val timeline: List<TimelineEvent> = emptyList(),
    val stealerProfile: StealerSubjectProfile? = null,
    val googleMetadata: GoogleAccountMetadata? = null,
    val firstSeen: String? = null,
    val lastSeen: String? = null
) {
    fun firstSeen(breachReport: BreachReport? = null): String? {
        val allDates = buildList {
            firstSeen?.let { add(it) }
            timeline.forEach { add(it.date) }
            breachReport?.details.orEmpty().mapNotNull { it.breachDate }.forEach { add(it) }
            breachReport?.breachNames.orEmpty().mapNotNull { name ->
                Regex("""\b(20\d{2}(?:-\d{2}-\d{2})?)\b""").find(name)?.groupValues?.get(1)
            }.forEach { add(it) }
        }
        return allDates.mapNotNull { raw ->
            EmailAttributionEngine.emailDateSortKey(raw)?.let { key -> raw to key }
        }.minByOrNull { it.second }?.first
    }

    fun lastSeen(breachReport: BreachReport? = null): String? {
        val allDates = buildList {
            lastSeen?.let { add(it) }
            googleMetadata?.playGamesLastActive?.let { add(it) }
            googleMetadata?.lastUpdated?.let { add(it) }
            timeline.filterNot { it.label == "Compromised in Stealer Log" }.forEach { add(it.date) }
            breachReport?.details.orEmpty().mapNotNull { it.breachDate }.forEach { add(it) }
            breachReport?.breachNames.orEmpty().mapNotNull { name ->
                Regex("""\b(20\d{2}(?:-\d{2}-\d{2})?)\b""").find(name)?.groupValues?.get(1)
            }.forEach { add(it) }
        }
        return allDates.mapNotNull { raw ->
            EmailAttributionEngine.emailDateSortKey(raw)?.let { key -> raw to key }
        }.maxByOrNull { it.second }?.first
    }

    val hasData: Boolean
        get() = namesFound.isNotEmpty() ||
            usernamesFound.isNotEmpty() ||
            profileLinks.isNotEmpty() ||
            locationsFound.isNotEmpty() ||
            phonesFound.isNotEmpty() ||
            timeline.isNotEmpty() ||
            stealerProfile != null
}

object EmailAttributionEngine {

    private val GITHUB_HEADERS = mapOf("Accept" to "application/vnd.github+json")
    private val githubEmailCache = ConcurrentHashMap<String, GitHubEmailMatch>()

    suspend fun analyze(email: String): EmailAttributionReport = withContext(Dispatchers.IO) {
        val clean = email.trim().lowercase()
        if (clean.isBlank() || !clean.contains('@')) {
            return@withContext EmailAttributionReport(clean)
        }

        val handle = clean.substringBefore('@')
        val localPart = handle
        val handleVariants = buildList {
            add(handle)
            addAll(UsernameVariants.fromHandle(handle))
        }.filter { isDistinctiveHandle(it) }.distinctBy { it.lowercase() }.take(3)

        val githubDef = async { lookupGitHubByEmail(clean) }
        val duolingoDef = async { lookupDuolingoByEmail(clean) }
        val gravatarDef = async { lookupGravatarByEmail(clean) }
        val hudsonDef = async { lookupHudsonRockProfile(clean) }
        val mfpDef = async { lookupMyFitnessPalHandle(handle) }
        val keybaseDef = async { lookupKeybase("email=${ScanHttp.encode(clean)}") }
        val openPgpDef = async { lookupOpenPgpKeysByEmail(clean) }
        val pgpKeysDef = async { IdentityEnricher.fetchPgpKeys(clean) }
        val protonPksDef = async { lookupProtonMailKeyCreation(clean) }
        val npmEmailDef = async { lookupNpmByEmail(clean) }
        val webSearchDef = async {
            OpenWebOsintScraper.scrapeAll(
                listOf(
                    clean,
                    handle,
                    "\"$clean\" (\"+44\" OR \"07\" OR \"phone\" OR \"mobile\" OR \"tel\")"
                )
            )
        }
        val instaPhoneDef = async { lookupInstagramRecoveryPhone(clean) }
        val msPhoneDef = async { lookupMicrosoftRecoveryPhones(clean) }
        val adobePhoneDef = async { lookupAdobeRecoveryPhones(clean) }
        val rdapContactDef = async { lookupCustomDomainRdapContact(clean) }
        val handleDef = if (handleVariants.isNotEmpty()) {
            async { handleVariants.flatMap { lookupProfilesByHandle(it) }.distinctBy { "${it.platform}|${it.username.lowercase()}" } }
        } else null

        val names = mutableListOf<AttributedValue>()
        val usernames = mutableListOf<AttributedValue>()
        val links = mutableListOf<AttributedProfileLink>()
        val locations = mutableListOf<AttributedValue>()
        val phones = mutableListOf<AttributedValue>()
        val avatars = mutableListOf<String>()
        val timeline = mutableListOf<TimelineEvent>()

        val localNameTokens = extractNameTokensFromIdentifier(localPart)
        if (localNameTokens.size >= 2) {
            names += AttributedValue("${localNameTokens[0]} ${localNameTokens[1]}", "Email Handle")
        }

        instaPhoneDef.await()?.let { phones += it }
        phones += msPhoneDef.await()
        phones += adobePhoneDef.await()

        githubDef.await()?.let { gh ->
            sanitizePersonName(gh.fullName)?.let { names += AttributedValue(it, "GitHub") }
            gh.extraNames.mapNotNull { sanitizePersonName(it) }.forEach { n -> names += AttributedValue(n, "GitHub Commits") }
            usernames += AttributedValue(gh.login, "GitHub")
            links += AttributedProfileLink(gh.login, "GitHub", gh.profileUrl)
            gh.location?.let { locations += AttributedValue(it, "GitHub") }
            gh.inferredTimezoneLocation?.let { locations += AttributedValue(it, "GitHub Commit Timezone") }
            gh.bio?.let { bio ->
                phones += extractPhoneNumbersFromText(bio, "GitHub Bio")
                locations += extractLocationsFromText(bio, "GitHub Bio")
            }
            gh.avatarUrl?.let { avatars += it }
            gh.createdAt?.let { timeline += TimelineEvent(it, "Creation Date", "GitHub") }
            gh.updatedAt?.let { timeline += TimelineEvent(it, "Last Public Activity", "GitHub") }
        }

        keybaseDef.await()?.let { kb ->
            sanitizePersonName(kb.fullName)?.let { names += AttributedValue(it, "Keybase") }
            usernames += AttributedValue(kb.username, "Keybase")
            kb.location?.let { locations += AttributedValue(it, "Keybase") }
            kb.bio?.let { bio ->
                phones += extractPhoneNumbersFromText(bio, "Keybase Bio")
                locations += extractLocationsFromText(bio, "Keybase Bio")
            }
            kb.avatarUrl?.let { avatars += it }
            links += kb.proofs
        }

        openPgpDef.await()?.let { pgp ->
            links += AttributedProfileLink(pgp.email, "OpenPGP Key", pgp.profileUrl)
            timeline += TimelineEvent("Public Key Verified", "OpenPGP Key Found", "OpenPGP Keyserver")
        }
        runCatching { pgpKeysDef.await() }.getOrNull()?.forEach { record ->
            record.createdDate?.let { timeline += TimelineEvent(it, "PGP Key Created", "Ubuntu OpenPGP") }
            record.uids.forEach { uid ->
                extractNameFromPgpUid(uid)?.let { name ->
                    sanitizePersonName(name)?.let { names += AttributedValue(it, "OpenPGP Key") }
                }
            }
        }
        protonPksDef.await()?.let { (createdDate, uidName) ->
            createdDate?.let { timeline += TimelineEvent(it, "ProtonMail Encryption Key Created", "ProtonMail PKS") }
            sanitizePersonName(uidName)?.let { names += AttributedValue(it, "ProtonMail PKS") }
        }

        npmEmailDef.await().forEach { npm ->
            usernames += AttributedValue(npm.username, "npm Registry")
            links += AttributedProfileLink(npm.username, "npm (${npm.packageName})", "https://www.npmjs.com/~${npm.username}")
            sanitizePersonName(npm.authorName)?.let { names += AttributedValue(it, "npm Registry") }
        }

        mfpDef.await()?.let { (mfpHandle, lastActiveDate) ->
            usernames += AttributedValue(mfpHandle, "MyFitnessPal")
            links += AttributedProfileLink(mfpHandle, "MyFitnessPal", "https://www.myfitnesspal.com/profile/$mfpHandle")
            lastActiveDate?.let { timeline += TimelineEvent(it, "Last Active", "MyFitnessPal") }
        }

        duolingoDef.await()?.let { duo ->
            sanitizePersonName(duo.fullName)?.let { names += AttributedValue(it, "Duolingo") }
            duo.username?.let { u ->
                usernames += AttributedValue(u, "Duolingo")
                links += AttributedProfileLink(u, "Duolingo", "https://www.duolingo.com/profile/$u")
            }
            duo.country?.let { locations += AttributedValue(it, "Duolingo") }
            duo.avatarUrl?.let { avatars += it }
            duo.createdDate?.let { timeline += TimelineEvent(it, "Joined", "Duolingo") }
        }

        gravatarDef.await()?.let { grav ->
            sanitizePersonName(grav.displayName)?.let { names += AttributedValue(it, "Gravatar") }
            grav.username?.let { u ->
                usernames += AttributedValue(u, "Gravatar")
                links += AttributedProfileLink(u, "Gravatar", grav.profileUrl ?: "https://gravatar.com/$u")
            }
            grav.location?.let { locations += AttributedValue(it, "Gravatar") }
            grav.phones.forEach { p -> phones += AttributedValue(p, "Gravatar") }
            grav.addresses.forEach { a -> locations += AttributedValue(a, "Gravatar") }
            grav.aboutMe?.let { bio ->
                phones += extractPhoneNumbersFromText(bio, "Gravatar Bio")
                locations += extractLocationsFromText(bio, "Gravatar Bio")
            }
            grav.avatarUrl?.let { avatars += it }
            links += grav.verifiedAccounts
        }

        rdapContactDef.await()?.let { rdap ->
            rdap.names.mapNotNull { sanitizePersonName(it) }.forEach { n ->
                names += AttributedValue(n, "RDAP Domain Registry")
            }
            rdap.phones.forEach { p -> phones += AttributedValue(p, "RDAP Domain Registry") }
            rdap.addresses.forEach { a -> locations += AttributedValue(a, "RDAP Domain Registry") }
        }

        val webReport = runCatching { webSearchDef.await() }.getOrNull()
        if (webReport != null) {
            phones += webReport.extractedPhones
            locations += webReport.extractedLocations
            webReport.results.forEach { result ->
                val blob = "${result.title} ${result.snippet}"
                phones += extractPhoneNumbersFromText(blob, result.source)
                locations += extractLocationsFromText(blob, result.source)
            }
        }

        handleDef?.await().orEmpty().forEach { profile ->
            sanitizePersonName(profile.name)?.let { names += AttributedValue(it, profile.platform) }
            usernames += AttributedValue(profile.username, profile.platform)
            links += AttributedProfileLink(profile.username, profile.platform, profile.profileUrl)
            profile.location?.let { locations += AttributedValue(it, profile.platform) }
            profile.avatarUrl?.let { avatars += it }
            profile.joined?.let { timeline += TimelineEvent(it, "Joined", profile.platform) }
            profile.lastActive?.let { timeline += TimelineEvent(it, "Last Active", profile.platform) }
        }

        val stealer = hudsonDef.await()
        if (stealer != null) {
            stealer.allUsernames.forEach { u ->
                if (!u.startsWith("DESKTOP-", ignoreCase = true) && !u.startsWith("LAPTOP-", ignoreCase = true)) {
                    usernames += AttributedValue(u, "Stealer Log")
                }
            }
            stealer.allDates.forEach { d ->
                timeline += TimelineEvent(d, "Compromised in Stealer Log", "HudsonRock")
            }
            stealer.allMaskedIps.forEach { ip ->
                if (ip.isNotBlank()) {
                    locations += AttributedValue(ip.trim(), "Stealer Log")
                }
            }
        }

        val pivotHandles = (usernames.map { it.value.removePrefix("@").trim() } + handleVariants)
            .filter { isDistinctiveHandle(it) }
            .distinctBy { it.lowercase() }
            .take(3)

        val discoveredRealNames = names.mapNotNull { sanitizePersonName(it.value) }.distinct()
        val socialHits = runCatching {
            SocialMediaEmailScraper.scanForEmail(
                email = clean,
                exactHandles = pivotHandles,
                fullNames = discoveredRealNames,
                locationHint = locations.firstOrNull()?.value
            )
        }.getOrDefault(emptyList())

        socialHits.forEach { hit ->
            val cleanHandle = extractCleanSocialHandle(hit.url, hit.matchedIdentifier, localPart)
            links += AttributedProfileLink(
                handle = cleanHandle,
                platform = hit.platform,
                url = hit.url
            )
            Regex("""(?:\+?\d[\d\s*()-]{6,18}\d)""").findAll(hit.snippet).forEach { m ->
                phones += AttributedValue(m.value.trim(), "${hit.platform} Recovery Hint")
            }
            phones += extractPhoneNumbersFromText(hit.snippet, hit.platform)
            locations += extractLocationsFromText(hit.snippet, hit.platform)
        }

        // STAGE 2: Single coordinated call to GoogleMetadataExtractor.extract (which internally coordinates WebView harvesting)
        val discoveredLocations = locations.map { it.value }.distinct()
        val google = runCatching {
            GoogleMetadataExtractor.extract(
                email = clean,
                hintNames = discoveredRealNames,
                hintLocations = discoveredLocations
            )
        }.getOrNull()

        if (google != null) {
            google.fullName?.takeIf { it.isNotBlank() }?.let { gName ->
                names += AttributedValue(gName.trim(), "Google")
            }
            google.playGamesUsername?.takeIf { it.isNotBlank() }?.let { pgUser ->
                usernames += AttributedValue(pgUser, "Google Play Games")
            }
            google.firstSeen?.takeIf { it.isNotBlank() }?.let { fs ->
                timeline += TimelineEvent(
                    date = normalizeDateToIso(fs),
                    label = "First Seen",
                    source = "Google"
                )
            }
            google.avatarUrl?.takeIf { it.isNotBlank() }?.let { gAvatar ->
                avatars += gAvatar
            }
            val gProfileUrl = google.profileUrl
                ?: google.gaiaId?.let { "https://www.google.com/maps/contrib/$it" }
            if (!gProfileUrl.isNullOrBlank()) {
                links += AttributedProfileLink(
                    handle = google.fullName ?: localPart,
                    platform = "Google",
                    url = gProfileUrl
                )
            }

            google.lastUpdated?.takeIf { it.isNotBlank() }?.let { lastSeen ->
                timeline += TimelineEvent(
                    date = normalizeDateToIso(lastSeen),
                    label = "Last Seen Date",
                    source = "Google"
                )
            }

            google.playGamesLastActive?.takeIf { it.isNotBlank() }?.let { pgActive ->
                timeline += TimelineEvent(
                    date = normalizeDateToIso(pgActive),
                    label = "Last Active",
                    source = "Google Play Games"
                )
            }
            google.playGamesLastLevelUp?.takeIf { it.isNotBlank() }?.let { pgLvl ->
                timeline += TimelineEvent(
                    date = normalizeDateToIso(pgLvl),
                    label = "Last Level Up",
                    source = "Google Play Games"
                )
            }

            google.reviews.forEach { rev ->
                if (rev.address.isNotBlank() && rev.address != "Google Maps") {
                    val formattedAddr = if (rev.address.contains("United Kingdom", ignoreCase = true) ||
                        rev.address.contains("UK", ignoreCase = true)
                    ) {
                        rev.address
                    } else {
                        "${rev.address}, United Kingdom"
                    }
                    locations += AttributedValue(formattedAddr, "Google")
                }
                val revDate = rev.timestampIso.ifBlank { rev.dateLabel }
                if (revDate.isNotBlank()) {
                    timeline += TimelineEvent(
                        date = normalizeDateToIso(revDate),
                        label = "Google Maps Review (${rev.title})",
                        source = "Google Maps"
                    )
                }
            }
        }

        phones.forEach { pv ->
            if (!pv.value.contains('*') && !pv.value.contains('•')) {
                val norm = PhoneNumberUtils.normalize(pv.value)
                val area = PhoneNumberUtils.getAreaInfo(norm)
                if (!area.isNullOrBlank()) {
                    locations += AttributedValue("$area, UK (from ${pv.value})", pv.source)
                }
            }
        }

        val hasVerifiedRealName = names.any { it.source != "Email Handle" && sanitizePersonName(it.value) != null }
        val filteredNames = names
            .filter { !hasVerifiedRealName || it.source != "Email Handle" }
            .mapNotNull { attr ->
                if (attr.source == "Google" && attr.value.isNotBlank()) attr
                else sanitizePersonName(attr.value)?.let { AttributedValue(it, attr.source) }
            }
            .distinctBy { it.value.lowercase() }

        val filteredPhones = resolveAndUnmaskPhones(phones)
            .distinctBy { it.value.filter { c -> c.isDigit() || c == '*' }.ifEmpty { it.value.lowercase() } }

        val filteredLocations = locations
            .filter { it.value.length >= 2 }
            .distinctBy { it.value.lowercase().trim() }

        val (cleanTimeline, resolvedFirstSeen, resolvedLastSeen) = buildCompleteTimelineAndBounds(
            rawTimeline = timeline,
            google = google
        )

        val unmaskedPhones = resolveAndUnmaskPhones(filteredPhones)

        EmailAttributionReport(
            email = clean,
            namesFound = filteredNames,
            usernamesFound = usernames.distinctBy { it.value.removePrefix("@").lowercase() },
            profileLinks = links.distinctBy { "${it.platform.lowercase()}|${it.url.lowercase()}" },
            locationsFound = filteredLocations.filterNot {
                it.value.startsWith("UTC+", ignoreCase = true) ||
                    it.value.startsWith("UTC-", ignoreCase = true) ||
                    it.value.startsWith("GMT", ignoreCase = true)
            },
            phonesFound = unmaskedPhones,
            avatarUrls = avatars.distinct(),
            timeline = cleanTimeline,
            stealerProfile = stealer,
            googleMetadata = google,
            firstSeen = resolvedFirstSeen,
            lastSeen = resolvedLastSeen
        )
    }

    internal fun sanitizePersonName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val stripped = raw
            .substringBefore(" | ")
            .substringBefore(" - ")
            .substringBefore(" – ")
            .substringBefore(" — ")
            .substringBefore(" • ")
            .trim()

        if (stripped.length !in 5..40 || ' ' !in stripped) return null
        if (stripped.startsWith("DESKTOP-", true) || stripped.startsWith("LAPTOP-", true)) return null

        val lower = stripped.lowercase()
        val noiseKeywords = listOf(
            "giphy", "animated", "gifs", "substack", "profile", "github", "overview",
            "page not found", "sign in", "log in", "welcome", "official", "channel",
            "youtube", "instagram", "facebook", "twitter", "tiktok", "reddit"
        )
        if (noiseKeywords.any { lower.contains(it) }) return null

        val parts = stripped.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (parts.size !in 2..4) return null
        if (!parts.all { part -> part.all { c -> c.isLetter() || c == '-' || c == '\'' } }) return null

        return parts.joinToString(" ") { p ->
            p.lowercase().replaceFirstChar { it.titlecase() }
        }
    }

    private data class NpmEmailHit(val username: String, val authorName: String?, val packageName: String)

    private fun lookupNpmByEmail(email: String): List<NpmEmailHit> {
        val url = "https://registry.npmjs.org/-/v1/search?text=${ScanHttp.encode(email)}&size=5"
        val resp = ScanHttp.get(url, timeoutMs = 8_000, headers = mapOf("Accept" to "application/json"))
        if (!resp.isOk || resp.body.isBlank()) return emptyList()
        return runCatching {
            val objects = JSONObject(resp.body).optJSONArray("objects") ?: return emptyList()
            val hits = mutableListOf<NpmEmailHit>()
            for (i in 0 until objects.length()) {
                val pkg = objects.optJSONObject(i)?.optJSONObject("package") ?: continue
                val pkgName = pkg.optString("name")
                val authorName = pkg.optJSONObject("author")?.optString("name")?.takeIf { it.isNotBlank() }
                val maintainers = pkg.optJSONArray("maintainers") ?: continue
                for (j in 0 until maintainers.length()) {
                    val m = maintainers.optJSONObject(j) ?: continue
                    if (m.optString("email").equals(email, ignoreCase = true)) {
                        val user = m.optString("username").takeIf { it.isNotBlank() } ?: continue
                        hits += NpmEmailHit(user, authorName, pkgName)
                    }
                }
            }
            hits.distinctBy { it.username.lowercase() }
        }.getOrDefault(emptyList())
    }

    private fun lookupProtonMailKeyCreation(email: String): Pair<String?, String?>? {
        val url = "https://api.protonmail.ch/pks/lookup?op=index&search=${ScanHttp.encode(email)}"
        val resp = ScanHttp.get(url, timeoutMs = 8_000)
        if (!resp.isOk || !resp.body.contains("pub:")) return null
        val records = IdentityEnricher.parsePgpMachineReadable(resp.body)
        val first = records.firstOrNull() ?: return null
        val uidName = first.uids.firstNotNullOfOrNull { extractNameFromPgpUid(it) }
        return first.createdDate to uidName
    }

    internal fun resolveMaskedIpLocation(maskedIp: String): String? {
        val parts = maskedIp.trim().split('.')
        if (parts.size != 4) return null
        val p0 = parts[0].toIntOrNull() ?: return null
        val p1 = parts[1].toIntOrNull() ?: return null
        val candidateIp = "$p0.$p1.${parts[2].toIntOrNull() ?: 1}.${parts[3].toIntOrNull() ?: 1}"

        val resp = ScanHttp.get("https://ipwho.is/$candidateIp", timeoutMs = 6_000, headers = mapOf("Accept" to "application/json"))
        if (!resp.isOk || resp.body.isBlank()) return null
        return runCatching {
            val json = JSONObject(resp.body)
            if (!json.optBoolean("success", false)) return null
            val country = json.optString("country").takeIf { it.isNotBlank() } ?: return null
            val region = json.optString("region").takeIf { it.isNotBlank() }?.replace(Regex("""\s*\[.*?\]"""), "")?.trim()
            val city = json.optString("city").takeIf { it.isNotBlank() }
            buildString {
                if (city != null) append("$city, ")
                if (region != null && region != city) append("$region, ")
                append(country)
            }
        }.getOrNull()
    }

    private val COUNTRY_DIAL_PREFIX = mapOf(
        "UK" to "+44", "GB" to "+44", "US" to "+1", "CA" to "+1", "AU" to "+61",
        "NZ" to "+64", "IE" to "+353", "DE" to "+49", "FR" to "+33", "ES" to "+34",
        "IT" to "+39", "NL" to "+31", "BE" to "+32", "CH" to "+41", "AT" to "+43",
        "SE" to "+46", "NO" to "+47", "DK" to "+45", "FI" to "+358", "PL" to "+48",
        "PT" to "+351", "GR" to "+30", "IN" to "+91", "BR" to "+55", "MX" to "+52",
        "ZA" to "+27", "SG" to "+65", "JP" to "+81", "KR" to "+82", "AE" to "+971"
    )

    private val MS_SFT_REGEXES = listOf(
        Regex("""name=["']PPFT["'][^>]*value=\\?["']([^"'\\]{40,})\\?["']""", RegexOption.IGNORE_CASE),
        Regex("""value=\\["']([^"\\]{50,})\\["']"""),
        Regex(""""sFT"\s*:\s*"([^"]{40,})""""),
        Regex("""sFTTag\s*:\s*['"][^'"]*value=\\?["']([^"'\\]{40,})""")
    )
    private val MS_UAID_REGEX = Regex("""uaid=([0-9a-fA-F-]{32,})""")

    /**
     * Passively queries Microsoft Live's `GetCredentialType.srf` endpoint (`otcSent = false`,
     * never sends a code) to discover SMS recovery phone hints (`clearDigits`, `ctryISO`, `display`)
     * linked to the target email address.
     */
    private fun lookupMicrosoftRecoveryPhones(email: String): List<AttributedValue> {
        val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        val initResp = ScanHttp.get(
            url = "https://login.live.com/",
            timeoutMs = 8_000,
            headers = mapOf("User-Agent" to desktopUa)
        )
        if (!initResp.isOk || initResp.body.isBlank()) return emptyList()

        val flowToken = MS_SFT_REGEXES.firstNotNullOfOrNull { rx ->
            rx.find(initResp.body)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        } ?: return emptyList()

        val uaid = MS_UAID_REGEX.find(initResp.body)?.groupValues?.get(1)
            ?: initResp.cookies["uaid"]
            ?: MS_UAID_REGEX.find(initResp.finalUrl)?.groupValues?.get(1)
            ?: return emptyList()

        val cookieHeader = initResp.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val payload = JSONObject().apply {
            put("username", email)
            put("uaid", uaid)
            put("isOtherIdpSupported", true)
            put("checkPhones", true)
            put("isRemoteNGCSupported", true)
            put("isCookieBannerShown", false)
            put("isFidoSupported", true)
            put("forceotclogin", true)
            put("isExternalFederationDisallowed", false)
            put("isRemoteConnectSupported", false)
            put("federationFlags", 0)
            put("isSignup", false)
            put("flowToken", flowToken)
        }.toString()

        val postHeaders = buildMap {
            put("User-Agent", desktopUa)
            put("Origin", "https://login.live.com")
            put("Referer", initResp.finalUrl.ifBlank { "https://login.live.com/" })
            put("Accept", "application/json")
            if (cookieHeader.isNotBlank()) put("Cookie", cookieHeader)
        }

        val credResp = ScanHttp.post(
            url = "https://login.live.com/GetCredentialType.srf?uaid=$uaid",
            body = payload,
            contentType = "application/json",
            timeoutMs = 8_000,
            headers = postHeaders
        )
        if (!credResp.isOk || credResp.body.isBlank()) return emptyList()
        return parseMicrosoftCredentialTypePhones(credResp.body)
    }

    internal fun parseMicrosoftCredentialTypePhones(body: String): List<AttributedValue> {
        return runCatching {
            val root = JSONObject(body)
            val creds = root.optJSONObject("Credentials") ?: return emptyList()
            val proofs = creds.optJSONArray("OtcLoginEligibleProofs") ?: return emptyList()
            val out = mutableListOf<AttributedValue>()

            for (i in 0 until proofs.length()) {
                val p = proofs.optJSONObject(i) ?: continue
                val type = p.optInt("type", -1)
                val display = p.optString("display").trim()
                val ctryIso = p.optString("ctryISO").trim().uppercase()
                val clearDigits = p.optString("clearDigits").trim()

                val looksLikePhoneProof = (type == 3) ||
                    (display.isNotBlank() && '@' !in display && display.any { it.isDigit() })
                if (!looksLikePhoneProof) continue

                val rawMask = when {
                    display.isNotBlank() && '@' !in display -> display
                    clearDigits.isNotBlank() -> "*********$clearDigits"
                    else -> continue
                }
                val dialPrefix = COUNTRY_DIAL_PREFIX[ctryIso]
                val formatted = if (dialPrefix != null && !rawMask.startsWith("+")) {
                    "$dialPrefix $rawMask"
                } else {
                    rawMask
                }
                val regionLabel = if (ctryIso.isNotBlank()) " ($ctryIso)" else ""
                out += AttributedValue(
                    value = formatted,
                    source = "Microsoft Account Recovery$regionLabel"
                )
            }
            out.distinctBy { it.value }
        }.getOrDefault(emptyList())
    }

    /**
     * Passively queries Adobe's authentication challenge metadata (`purpose=passwordRecovery`,
     * GET-only, sends zero codes) for any `securityPhoneNumber` or `primaryPhoneNumber`.
     */
    private fun lookupAdobeRecoveryPhones(email: String): List<AttributedValue> {
        val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        val statePayload = JSONObject().apply {
            put("username", email)
            put("accountType", "individual")
        }.toString()
        val baseHeaders = mapOf(
            "User-Agent" to desktopUa,
            "Accept" to "application/json, text/plain, */*",
            "X-IMS-CLIENTID" to "adobedotcom2",
            "Origin" to "https://auth.services.adobe.com"
        )
        val step1 = ScanHttp.post(
            url = "https://auth.services.adobe.com/signin/v1/authenticationstate",
            body = statePayload,
            contentType = "application/json;charset=utf-8",
            timeoutMs = 7_000,
            headers = baseHeaders
        )
        if (!step1.isOk || step1.body.isBlank()) return emptyList()
        val encryptedState = step1.responseHeaders["x-ims-authentication-state-encrypted"]
            ?.takeIf { it.isNotBlank() }
            ?: return emptyList()

        val step2 = ScanHttp.get(
            url = "https://auth.services.adobe.com/signin/v2/challenges?purpose=passwordRecovery",
            timeoutMs = 7_000,
            headers = baseHeaders + ("X-IMS-Authentication-State-Encrypted" to encryptedState)
        )
        if (!step2.isOk || step2.body.isBlank()) return emptyList()
        return parseAdobeChallengesPhones(step2.body)
    }

    internal fun parseAdobeChallengesPhones(body: String): List<AttributedValue> {
        return runCatching {
            val json = JSONObject(body)
            if (json.has("errorCode")) return emptyList()
            val out = mutableListOf<AttributedValue>()
            for (field in listOf("securityPhoneNumber", "primaryPhoneNumber")) {
                if (!json.isNull(field)) {
                    val v = json.optString(field).trim()
                    if (v.isNotBlank() && v != "null") {
                        out += AttributedValue(v, "Adobe Account Recovery")
                    }
                }
            }
            out.distinctBy { it.value }
        }.getOrDefault(emptyList())
    }

    private fun lookupInstagramRecoveryPhone(email: String): AttributedValue? {
        val encoded = ScanHttp.encode(email)
        val resetPage = ScanHttp.get(
            "https://www.instagram.com/accounts/password/reset/",
            timeoutMs = 6_000,
            headers = mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
        )
        val csrf = resetPage.cookies["csrftoken"] ?: "missing"
        val cookieHeader = resetPage.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val reqHeaders = buildMap {
            put("X-CSRFToken", csrf)
            put("X-IG-App-ID", "936619743392459")
            put("X-Requested-With", "XMLHttpRequest")
            put("Referer", "https://www.instagram.com/accounts/password/reset/")
            put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            if (cookieHeader.isNotBlank()) put("Cookie", cookieHeader)
        }
        val resp = ScanHttp.post(
            "https://www.instagram.com/api/v1/users/lookup/",
            "q=$encoded",
            contentType = "application/x-www-form-urlencoded",
            timeoutMs = 7_000,
            headers = reqHeaders
        )
        if (resp.isOk && resp.body.isNotBlank()) {
            runCatching {
                val json = JSONObject(resp.body)
                val phone = json.optString("obfuscated_phone").takeIf { it.isNotBlank() && it != "null" }
                    ?: json.optJSONObject("user")?.optString("obfuscated_phone")?.takeIf { it.isNotBlank() && it != "null" }
                if (phone != null) {
                    return AttributedValue(phone, "Instagram Recovery")
                }
            }
        }
        return null
    }

    private fun lookupMyFitnessPalHandle(handle: String): Pair<String, String?>? {
        if (handle.length < 3) return null
        val url = "https://www.myfitnesspal.com/profile/${ScanHttp.encode(handle)}"
        val resp = ScanHttp.get(url, timeoutMs = 8_000)
        if (resp.isOk && !resp.body.contains("This Username Is Invalid", true) &&
            resp.body.contains(handle, ignoreCase = true)
        ) {
            val lastActive = Regex("""Last\s+Active[:\s]+([A-Za-z0-9 ,-]+202\d)""", RegexOption.IGNORE_CASE)
                .find(resp.body)?.groupValues?.get(1)?.let { normalizeDateToIso(it) }
            return handle to lastActive
        }
        return null
    }

    private data class GitHubEmailMatch(
        val login: String,
        val fullName: String?,
        val profileUrl: String,
        val avatarUrl: String?,
        val createdAt: String?,
        val updatedAt: String?,
        val location: String? = null,
        val bio: String? = null,
        val inferredTimezoneLocation: String? = null,
        val extraNames: List<String> = emptyList()
    )

    private fun lookupGitHubByEmail(email: String): GitHubEmailMatch? {
        githubEmailCache[email]?.let { return it }

        val encoded = ScanHttp.encode(email)
        var login: String? = null
        var commitAuthorName: String? = null
        var commitTzLocation: String? = null
        var latestCommitDate: String? = null
        val extraNames = LinkedHashSet<String>()

        for (qualifier in listOf("author-email", "committer-email")) {
            val commitResp = ScanHttp.get(
                "https://api.github.com/search/commits?per_page=10&sort=author-date&order=desc&q=$qualifier:$encoded",
                timeoutMs = 9_000,
                headers = GITHUB_HEADERS
            )
            if (commitResp.isOk && commitResp.body.isNotBlank()) {
                runCatching {
                    val items = JSONObject(commitResp.body).optJSONArray("items")
                    if (items != null && items.length() > 0) {
                        for (i in 0 until items.length()) {
                            val item = items.optJSONObject(i) ?: continue
                            if (login == null) {
                                login = item.optJSONObject("author")?.optString("login")?.takeIf { it.isNotBlank() }
                                    ?: item.optJSONObject("committer")?.optString("login")?.takeIf { it.isNotBlank() }
                            }
                            val authorObj = item.optJSONObject("commit")?.optJSONObject("author")
                            val dateStr = authorObj?.optString("date").orEmpty()
                            if (dateStr.length >= 10) {
                                val iso = dateStr.take(10)
                                if (latestCommitDate == null || iso > latestCommitDate!!) {
                                    latestCommitDate = iso
                                }
                            }
                            if (commitTzLocation == null && dateStr.length >= 6) {
                                commitTzLocation = mapIsoOffsetToRegionHint(dateStr.takeLast(6))
                            }
                            val nameCandidate = authorObj?.optString("name")?.trim()
                            if (!nameCandidate.isNullOrBlank() && !nameCandidate.equals(login, ignoreCase = true)) {
                                if (commitAuthorName == null || (' ' in nameCandidate && ' ' !in commitAuthorName)) {
                                    commitAuthorName = nameCandidate
                                } else {
                                    extraNames += nameCandidate
                                }
                            } else if (commitAuthorName == null && !nameCandidate.isNullOrBlank()) {
                                commitAuthorName = nameCandidate
                            }
                        }
                    }
                }
            }
            if (login != null) break
        }

        if (login == null) {
            val userSearch = ScanHttp.get(
                "https://api.github.com/search/users?per_page=1&q=$encoded+in:email",
                timeoutMs = 8_000,
                headers = GITHUB_HEADERS
            )
            if (userSearch.isOk && userSearch.body.isNotBlank()) {
                runCatching {
                    val items = JSONObject(userSearch.body).optJSONArray("items")
                    if (items != null && items.length() > 0) {
                        login = items.optJSONObject(0)?.optString("login")?.takeIf { it.isNotBlank() }
                    }
                }
            }
        }

        // Fallback when api.github.com is rate-limited (HTTP 403): search web engines for "$email" site:github.com
        if (login == null) {
            val dork = "\"$email\" site:github.com"
            val webHits = runCatching { OpenWebOsintScraper.scrapeBraveHtml(dork) + OpenWebOsintScraper.scrapeBingHtml(dork) }.getOrDefault(emptyList())
            for (hit in webHits) {
                val m = Regex("""github\.com/([A-Za-z0-9-]+)""").find(hit.url)
                val candidate = m?.groupValues?.get(1)
                if (!candidate.isNullOrBlank() && candidate.lowercase() !in setOf("search", "topics", "orgs", "issues", "pulls", "login", "join")) {
                    login = candidate
                    break
                }
            }
        }

        val resolvedLogin = login ?: return null

        var latestEventDate: String? = latestCommitDate
        val eventsResp = ScanHttp.get(
            "https://api.github.com/users/${ScanHttp.encode(resolvedLogin)}/events/public?per_page=15",
            timeoutMs = 7_500,
            headers = GITHUB_HEADERS
        )
        if (eventsResp.isOk && eventsResp.body.isNotBlank()) {
            runCatching {
                val evArr = JSONArray(eventsResp.body)
                val evDate = evArr.optJSONObject(0)?.optString("created_at")?.substringBefore('T')?.takeIf { it.isNotBlank() }
                if (evDate != null && (latestEventDate == null || evDate > latestEventDate!!)) {
                    latestEventDate = evDate
                }
                GitHubOsint.extractCommitIdentities(evArr).forEach { id ->
                    val namePart = id.substringBefore('<').trim()
                    if (namePart.isNotBlank() && !namePart.equals(resolvedLogin, ignoreCase = true)) {
                        extraNames += namePart
                    }
                }
            }
        }

        val profileResp = ScanHttp.get(
            "https://api.github.com/users/${ScanHttp.encode(resolvedLogin)}",
            timeoutMs = 8_000,
            headers = GITHUB_HEADERS
        )
        if (!profileResp.isOk || profileResp.body.isBlank()) {
            // Public HTML fallback when api.github.com/users/{login} returns 403 rate-limit
            val htmlFallback = scrapePublicGitHubHtmlProfile(resolvedLogin, commitAuthorName, latestEventDate, commitTzLocation, extraNames.toList())
            if (htmlFallback != null) {
                githubEmailCache[email] = htmlFallback
            }
            return htmlFallback
        }

        return runCatching {
            val root = JSONObject(profileResp.body)
            val rawProfileName = root.optString("name").takeIf { it.isNotBlank() && it != "null" }
            val bestName = when {
                rawProfileName != null && ' ' in rawProfileName -> rawProfileName
                commitAuthorName != null && ' ' in commitAuthorName -> commitAuthorName
                else -> rawProfileName ?: commitAuthorName
            }
            GitHubEmailMatch(
                login = root.optString("login", resolvedLogin),
                fullName = bestName,
                profileUrl = root.optString("html_url", "https://github.com/$resolvedLogin"),
                avatarUrl = root.optString("avatar_url").takeIf { it.isNotBlank() },
                createdAt = root.optString("created_at").substringBefore('T').takeIf { it.isNotBlank() },
                updatedAt = latestEventDate ?: root.optString("updated_at").substringBefore('T').takeIf { it.isNotBlank() },
                location = root.optString("location").takeIf { it.isNotBlank() && it != "null" },
                bio = root.optString("bio").takeIf { it.isNotBlank() && it != "null" },
                inferredTimezoneLocation = commitTzLocation,
                extraNames = extraNames.toList()
            ).also { githubEmailCache[email] = it }
        }.getOrNull()
    }

    /**
     * Scrapes `https://github.com/{login}` directly over HTML when `api.github.com` is rate-limited (HTTP 403).
     */
    private fun scrapePublicGitHubHtmlProfile(
        login: String,
        commitAuthorName: String?,
        latestEventDate: String?,
        commitTzLocation: String?,
        extraNames: List<String>
    ): GitHubEmailMatch? {
        val url = "https://github.com/${ScanHttp.encode(login)}"
        val resp = ScanHttp.get(url, timeoutMs = 8_000)
        if (!resp.isOk || resp.body.isBlank()) {
            return GitHubEmailMatch(
                login = login,
                fullName = commitAuthorName,
                profileUrl = url,
                avatarUrl = null,
                createdAt = null,
                updatedAt = latestEventDate,
                inferredTimezoneLocation = commitTzLocation,
                extraNames = extraNames
            )
        }
        val html = resp.body
        val htmlName = Regex("""itemprop=["']name["'][^>]*>\s*([^<\n]+)\s*<""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
        val location = Regex("""itemprop=["']homeLocation["'][^>]*>.*?<span[^>]*>([^<]+)</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
        val avatar = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.takeIf { it.startsWith("http") }
        val latestDateInHtml = Regex("""datetime=["'](202\d-\d{2}-\d{2})T""").findAll(html)
            .map { it.groupValues[1] }
            .maxOrNull()

        return GitHubEmailMatch(
            login = login,
            fullName = commitAuthorName ?: htmlName,
            profileUrl = url,
            avatarUrl = avatar,
            createdAt = null,
            updatedAt = latestEventDate ?: latestDateInHtml,
            location = location,
            inferredTimezoneLocation = commitTzLocation,
            extraNames = extraNames
        )
    }

    private fun mapIsoOffsetToRegionHint(offset: String): String? = when (offset) {
        "+00:00", "-00:00" -> "UTC+00:00 (UK / Ireland / Portugal GMT)"
        "+01:00" -> "UTC+01:00 (UK BST / Western & Central Europe)"
        "+02:00" -> "UTC+02:00 (Eastern Europe / CEST)"
        "-04:00", "-05:00" -> "UTC$offset (US / Canada Eastern)"
        "-07:00", "-08:00" -> "UTC$offset (US / Canada Pacific)"
        else -> if (offset.startsWith("+") || offset.startsWith("-")) "Timezone UTC$offset" else null
    }

    private data class DuolingoEmailMatch(
        val username: String?,
        val fullName: String?,
        val avatarUrl: String?,
        val createdDate: String?,
        val country: String? = null
    )

    private fun lookupDuolingoByEmail(email: String): DuolingoEmailMatch? {
        val resp = ScanHttp.get(
            "https://www.duolingo.com/2017-06-30/users?email=${ScanHttp.encode(email)}",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!resp.isOk || resp.body.isBlank()) return null
        return runCatching {
            val users = JSONObject(resp.body).optJSONArray("users") ?: return null
            val u = users.optJSONObject(0) ?: return null
            val username = u.optString("username").takeIf { it.isNotBlank() && it != "null" }
            val name = u.optString("name").takeIf { it.isNotBlank() && it != "null" }
            val picture = u.optString("picture").takeIf { it.isNotBlank() && it != "null" }
            val country = u.optString("learningLanguage").takeIf { it.isNotBlank() && it != "null" }?.let { "Duolingo lang: $it" }
            val creationTs = u.optLong("creationDate", 0L)
            val created = if (creationTs > 0L) {
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(java.util.Date(creationTs * 1000L))
            } else null
            if (username == null && name == null) return null
            DuolingoEmailMatch(username, name, picture, created, country)
        }.getOrNull()
    }

    private data class GravatarEmailMatch(
        val displayName: String?,
        val username: String?,
        val profileUrl: String?,
        val avatarUrl: String?,
        val verifiedAccounts: List<AttributedProfileLink>,
        val location: String? = null,
        val aboutMe: String? = null,
        val phones: List<String> = emptyList(),
        val addresses: List<String> = emptyList()
    )

    private fun lookupGravatarByEmail(email: String): GravatarEmailMatch? {
        val md5 = OsintDatasets.transformAccount(email, AccountMode.HASH_MD5)
        val resp = ScanHttp.get("https://en.gravatar.com/$md5.json", timeoutMs = 8_000)
        if (!resp.isOk || resp.body.isBlank()) return null
        return runCatching {
            val entry = JSONObject(resp.body).optJSONArray("entry")?.optJSONObject(0) ?: return null
            val formattedName = entry.optJSONObject("name")?.optString("formatted")?.takeIf { it.isNotBlank() }
            val displayName = formattedName ?: entry.optString("displayName").takeIf { it.isNotBlank() }
            val username = entry.optString("preferredUsername").takeIf { it.isNotBlank() }
            val profileUrl = entry.optString("profileUrl").takeIf { it.isNotBlank() }
            val thumbnail = entry.optString("thumbnailUrl").takeIf { it.isNotBlank() }
            val location = entry.optString("currentLocation").takeIf { it.isNotBlank() }

            val orgs = entry.optJSONArray("organizations")
            val jobSummary = if (orgs != null && orgs.length() > 0) {
                val firstOrg = orgs.optJSONObject(0)
                val title = firstOrg?.optString("title")?.takeIf { it.isNotBlank() }
                val orgName = firstOrg?.optString("name")?.takeIf { it.isNotBlank() }
                listOfNotNull(title, orgName).joinToString(" at ").takeIf { it.isNotBlank() }
            } else null

            val rawAbout = entry.optString("aboutMe").takeIf { it.isNotBlank() }
            val aboutMe = listOfNotNull(
                jobSummary?.let { "Role: $it" },
                rawAbout
            ).joinToString(" • ").takeIf { it.isNotBlank() }

            val gravPhones = mutableListOf<String>()
            val phoneArr = entry.optJSONArray("phoneNumbers")
            if (phoneArr != null) {
                for (i in 0 until phoneArr.length()) {
                    val pObj = phoneArr.optJSONObject(i) ?: continue
                    val pVal = pObj.optString("value").trim()
                    if (pVal.isNotBlank() && pVal != "null") gravPhones += pVal
                }
            }

            val gravAddresses = mutableListOf<String>()
            val addrArr = entry.optJSONArray("addresses")
            if (addrArr != null) {
                for (i in 0 until addrArr.length()) {
                    val aObj = addrArr.optJSONObject(i) ?: continue
                    val formatted = aObj.optString("formatted").replace("\n", ", ").trim()
                    if (formatted.isNotBlank() && formatted != "null") gravAddresses += formatted
                }
            }

            val linked = mutableListOf<AttributedProfileLink>()
            val accounts = entry.optJSONArray("accounts")
            if (accounts != null) {
                for (i in 0 until accounts.length()) {
                    val acc = accounts.optJSONObject(i) ?: continue
                    val domain = acc.optString("shortname").takeIf { it.isNotBlank() } ?: "External"
                    val url = acc.optString("url").takeIf { it.isNotBlank() } ?: continue
                    val handle = acc.optString("username").ifBlank { username ?: domain }
                    linked += AttributedProfileLink(handle, domain, url)
                }
            }
            GravatarEmailMatch(
                displayName = displayName,
                username = username,
                profileUrl = profileUrl,
                avatarUrl = thumbnail,
                verifiedAccounts = linked,
                location = location,
                aboutMe = aboutMe,
                phones = gravPhones.distinct(),
                addresses = gravAddresses.distinct()
            )
        }.getOrNull()
    }

    private val CONSUMER_EMAIL_DOMAINS = setOf(
        "gmail.com", "googlemail.com", "outlook.com", "hotmail.com", "hotmail.co.uk",
        "live.com", "live.co.uk", "msn.com", "yahoo.com", "yahoo.co.uk", "ymail.com",
        "icloud.com", "me.com", "mac.com", "proton.me", "protonmail.com", "pm.me",
        "aol.com", "gmx.com", "gmx.co.uk", "mail.com", "zoho.com", "fastmail.com",
        "tutanota.com", "tuta.io", "btinternet.com", "sky.com", "virginmedia.com", "talktalk.net"
    )

    internal data class RdapContactInfo(
        val names: List<String> = emptyList(),
        val phones: List<String> = emptyList(),
        val addresses: List<String> = emptyList()
    )

    private fun lookupCustomDomainRdapContact(email: String): RdapContactInfo? {
        val domain = email.substringAfter('@', "").trim().lowercase()
        if (domain.isBlank() || '.' !in domain || domain in CONSUMER_EMAIL_DOMAINS) return null
        val resp = ScanHttp.get(
            "https://rdap.org/domain/${ScanHttp.encode(domain)}",
            timeoutMs = 6_000,
            headers = mapOf("Accept" to "application/rdap+json, application/json")
        )
        if (!resp.isOk || resp.body.isBlank()) return null
        return parseRdapContacts(resp.body)
    }

    internal fun parseRdapContacts(body: String): RdapContactInfo? {
        return runCatching {
            val root = JSONObject(body)
            val entities = root.optJSONArray("entities") ?: return null
            val names = mutableListOf<String>()
            val phones = mutableListOf<String>()
            val addresses = mutableListOf<String>()

            fun inspectEntity(ent: JSONObject) {
                val roles = ent.optJSONArray("roles")
                val isAbuseOrRegistrar = roles != null && (0 until roles.length()).all { idx ->
                    val r = roles.optString(idx).lowercase()
                    r == "registrar" || r == "abuse"
                }
                if (!isAbuseOrRegistrar) {
                    val vcard = ent.optJSONArray("vcardArray")?.optJSONArray(1)
                    if (vcard != null) {
                        for (i in 0 until vcard.length()) {
                            val prop = vcard.optJSONArray(i) ?: continue
                            val propName = prop.optString(0).lowercase()
                            val params = prop.optJSONObject(1)
                            when (propName) {
                                "fn" -> {
                                    val fn = prop.optString(3).trim()
                                    if (fn.isNotBlank() && !fn.contains("REDACTED", true) && !fn.contains("PRIVACY", true)) {
                                        names += fn
                                    }
                                }
                                "tel" -> {
                                    val tel = prop.optString(3).removePrefix("tel:").trim()
                                    val digits = tel.filter { it.isDigit() }
                                    if (digits.length in 7..15 && !tel.contains("REDACTED", true)) {
                                        phones += tel
                                    }
                                }
                                "adr" -> {
                                    val label = params?.optString("label")?.replace("\n", ", ")?.trim()
                                    val addrParts = prop.optJSONArray(3)
                                    val structured = if (addrParts != null) {
                                        (0 until addrParts.length())
                                            .mapNotNull { idx ->
                                                val v = addrParts.opt(idx)
                                                when (v) {
                                                    is JSONArray -> (0 until v.length()).mapNotNull { j -> v.optString(j).takeIf(String::isNotBlank) }.joinToString(", ")
                                                    is String -> v.trim().takeIf { it.isNotBlank() }
                                                    else -> null
                                                }
                                            }
                                            .joinToString(", ")
                                    } else ""
                                    val candidate = (label?.takeIf { it.isNotBlank() } ?: structured).trim()
                                    if (candidate.length >= 5 && !candidate.contains("REDACTED", true) && !candidate.contains("PRIVACY", true)) {
                                        addresses += candidate
                                    }
                                }
                            }
                        }
                    }
                }
                val nested = ent.optJSONArray("entities")
                if (nested != null) {
                    for (k in 0 until nested.length()) {
                        nested.optJSONObject(k)?.let { inspectEntity(it) }
                    }
                }
            }

            for (i in 0 until entities.length()) {
                entities.optJSONObject(i)?.let { inspectEntity(it) }
            }
            if (names.isEmpty() && phones.isEmpty() && addresses.isEmpty()) null
            else RdapContactInfo(names.distinct(), phones.distinct(), addresses.distinct())
        }.getOrNull()
    }

    private val MASKED_PHONE_REGEX = Regex("""(?:\+\d{1,4}[\s.-]*)?(?:[\*•xX]{2,12}[-\s.]*)+\d{2,4}""")
    private val INT_PHONE_REGEX = Regex("""\+\d{1,4}[-.\s]?\(?\d{1,4}\)?[-.\s]?\d{2,4}[-.\s]?\d{3,6}""")
    private val UK_MOBILE_REGEX = Regex("""\b07\d{3}[\s.-]?\d{3}[\s.-]?\d{3}\b|\b07\d{9}\b""")
    private val UK_LANDLINE_REGEX = Regex("""\b0(?:1\d{2,4}|2[03489]|3\d{2}|800)[\s.-]?\d{3,4}[\s.-]?\d{3,4}\b""")

    private val UK_LOCATION_KEYWORDS = Regex(
        """\b(Scunthorpe|North Lincolnshire|Lincolnshire|Humberside|Barton-upon-Humber|Grimsby|Hull|Cottingham|Doncaster|Sheffield|Leeds|Yorkshire|Manchester|London|Birmingham|Liverpool|Nottingham|Bristol|Newcastle|Glasgow|Edinburgh|Cardiff|Belfast|United Kingdom|England|Scotland|Wales)\b""",
        RegexOption.IGNORE_CASE
    )
    private val UK_POSTCODE_REGEX = Regex("""\b([A-Z]{1,2}\d[A-Z\d]?\s+\d[A-Z]{2})\b""")
    private val FULL_UK_ADDRESS_REGEX = Regex(
        """\b(\d+[\w\s]+(?:Rd|Road|St|Street|Ave|Avenue|Lane|Way|Close|Drive|Dr|Court|Ct|High St),?[\w\s,]+(?:[A-Z]{1,2}\d[A-Z\d]?\s+\d[A-Z]{2})(?:,\s*(?:United Kingdom|UK))?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CITY_REGION_COUNTRY_REGEX = Regex(
        """\b([A-Z][a-z]+(?:[\s-][A-Z][a-z]+)*,\s*(?:England|Scotland|Wales|Northern Ireland|Yorkshire|Humberside|Lincolnshire),\s*(?:United Kingdom|UK))\b""",
        RegexOption.IGNORE_CASE
    )

    internal fun resolveAndUnmaskPhones(rawPhones: List<AttributedValue>): List<AttributedValue> {
        val fullPhones = rawPhones.filter { !it.value.contains('*') }
        val maskedPhones = rawPhones.filter { it.value.contains('*') }

        val resolved = mutableListOf<AttributedValue>()
        resolved.addAll(fullPhones)

        for (masked in maskedPhones) {
            val digitsAndStars = masked.value.replace(Regex("[^0-9+*]"), "")
            val suffixDigits = digitsAndStars.substringAfterLast('*')
            val prefixDigits = digitsAndStars.substringBefore('*').removePrefix("+")

            val matchingFull = if (suffixDigits.length >= 2) {
                fullPhones.firstOrNull { full ->
                    val cleanFull = full.value.replace(Regex("[^0-9]"), "")
                    cleanFull.endsWith(suffixDigits) &&
                        (prefixDigits.isEmpty() || cleanFull.startsWith(prefixDigits) || cleanFull.startsWith("0"))
                }
            } else null

            if (matchingFull != null) {
                resolved += AttributedValue(
                    value = matchingFull.value,
                    source = "${masked.source} (Unmasked via ${matchingFull.source})"
                )
            } else {
                resolved += masked
            }
        }

        return resolved.distinctBy { "${it.value.replace(" ", "")}|${it.source.lowercase()}" }
    }

    internal fun extractPhoneNumbersFromText(text: String, sourceName: String): List<AttributedValue> {
        val out = mutableListOf<AttributedValue>()
        MASKED_PHONE_REGEX.findAll(text).forEach { m ->
            val num = m.value.trim()
            if (num.length >= 6) out += AttributedValue(num, sourceName)
        }
        INT_PHONE_REGEX.findAll(text).forEach { m ->
            val num = m.value.trim()
            val digits = num.filter { it.isDigit() }
            if (digits.length in 10..15 && !num.contains("-202")) {
                out += AttributedValue(num, sourceName)
            }
        }
        UK_MOBILE_REGEX.findAll(text).forEach { m ->
            out += AttributedValue(m.value.trim(), sourceName)
        }
        UK_LANDLINE_REGEX.findAll(text).forEach { m ->
            val digits = m.value.filter { it.isDigit() }
            if (digits.length in 10..11) {
                out += AttributedValue(m.value.trim(), sourceName)
            }
        }
        return out
    }

    private val GENERAL_STREET_ADDRESS_REGEX = Regex(
        """\b(\d{1,5}\s+[A-Za-z0-9.'-]+(?:\s+[A-Za-z0-9.'-]+){0,4}\s+(?:Street|St|Road|Rd|Avenue|Ave|Lane|Ln|Drive|Dr|Close|Way|Court|Ct|Place|Pl|Boulevard|Blvd|Terrace|Gardens|Grove|Crescent|Square|Parkway|Pkwy)(?:,\s*[A-Za-z0-9 .'-]{2,35}){0,3}(?:,?\s*[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}|\s+\d{5}(?:-\d{4})?)?)\b""",
        RegexOption.IGNORE_CASE
    )

    internal fun extractLocationsFromText(text: String, sourceName: String): List<AttributedValue> {
        if (text.isBlank()) return emptyList()
        val out = mutableListOf<AttributedValue>()
        FULL_UK_ADDRESS_REGEX.findAll(text).forEach { m ->
            out += AttributedValue(m.value.trim().replace(Regex("\\s+"), " "), sourceName)
        }
        GENERAL_STREET_ADDRESS_REGEX.findAll(text).forEach { m ->
            val street = m.groupValues[1].trim().replace(Regex("\\s+"), " ").trimEnd(',')
            if (out.none { it.value.contains(street, ignoreCase = true) || street.contains(it.value, ignoreCase = true) }) {
                out += AttributedValue(street, sourceName)
            }
        }
        CITY_REGION_COUNTRY_REGEX.findAll(text).forEach { m ->
            out += AttributedValue(m.value.trim().replace(Regex("\\s+"), " "), sourceName)
        }
        UK_LOCATION_KEYWORDS.findAll(text).forEach { m ->
            val loc = m.value.trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            if (out.none { it.value.contains(loc, ignoreCase = true) }) {
                out += AttributedValue(loc, sourceName)
            }
        }
        UK_POSTCODE_REGEX.findAll(text).forEach { m ->
            val pc = m.value.trim()
            if (out.none { it.value.contains(pc, ignoreCase = true) }) {
                out += AttributedValue("UK Postcode: $pc", sourceName)
            }
        }
        return out
    }

    private val KNOWN_NAME_PARTS = listOf(
        "david", "daniel", "damon", "dylan", "darren", "dean", "declan", "dominic",
        "taylor", "jessica", "jess", "alex", "alexander", "john", "smith", "kirby",
        "james", "michael", "robert", "william", "chris", "christopher", "matthew",
        "thomas", "andrew", "joshua", "ryan", "liam", "jack", "harry", "oliver", "charlie",
        "george", "lucas", "henry", "lewis", "scott", "adam", "luke", "nathan", "connor",
        "callum", "aaron", "benjamin", "samuel", "joseph", "edward", "peter", "paul", "mark",
        "steven", "stephen", "kevin", "brian", "jason", "jeff", "gary", "timothy", "jose",
        "larry", "jeffrey", "frank", "eric", "anna", "sarah", "emma", "laura", "hannah",
        "sophie", "chloe", "emily", "grace", "alice", "rachel", "rebecca", "katie", "amy",
        "claire", "helen", "nicola", "lisa", "karen", "michelle", "amanda", "melissa",
        "tara", "costello",
        "jones", "williams", "brown", "davies", "wilson", "evans", "johnson",
        "roberts", "walker", "wright", "robinson", "thompson", "white", "hughes", "edwards",
        "green", "hall", "wood", "harris", "martin", "jackson", "clarke", "clark", "turner",
        "hill", "moore", "cooper", "ward", "morris", "king", "watson", "baker", "harrison"
    ).map { it.lowercase() }.distinct().sortedByDescending { it.length }

    internal fun extractNameTokensFromIdentifier(handle: String): List<String> {
        val clean = handle.trim().replace(Regex("\\d+$"), "").replace(Regex("[-._]+"), " ")
        val tokens = clean.split(' ').map { it.trim().lowercase() }.filter { it.length >= 3 }
        if (tokens.size == 1) {
            val single = tokens[0]
            for (part in KNOWN_NAME_PARTS) {
                if (single.startsWith(part) && single.length - part.length >= 3) {
                    val rest = single.substring(part.length)
                    return listOf(
                        part.replaceFirstChar { it.titlecase() },
                        rest.replaceFirstChar { it.titlecase() }
                    )
                } else if (single.endsWith(part) && single.length - part.length >= 3) {
                    val prefix = single.substring(0, single.length - part.length)
                    return listOf(
                        prefix.replaceFirstChar { it.titlecase() },
                        part.replaceFirstChar { it.titlecase() }
                    )
                }
            }
        }
        return tokens.map { it.replaceFirstChar { c -> c.titlecase() } }
    }

    internal fun extractNameFromPgpUid(uid: String): String? {
        val beforeAngle = uid.substringBefore('<').trim()
        if (beforeAngle.isNotBlank() && ' ' in beforeAngle && !beforeAngle.contains('@')) {
            return beforeAngle
        }
        return null
    }

    private fun isDistinctiveHandle(handle: String): Boolean {
        val value = handle.trim().lowercase()
        if (value.length < 4) return false
        if (value.all { it.isDigit() } || value.all { it in "._-+" }) return false
        return value !in setOf(
            "info", "admin", "support", "contact", "sales", "hello", "office", "mail",
            "email", "team", "help", "billing", "accounts", "noreply", "no-reply", "postmaster"
        )
    }

    private data class HandleProfile(
        val platform: String,
        val username: String,
        val profileUrl: String,
        val name: String?,
        val location: String?,
        val avatarUrl: String?,
        val joined: String?,
        val lastActive: String?
    )

    private fun lookupProfilesByHandle(handle: String): List<HandleProfile> {
        val encoded = ScanHttp.encode(handle)
        val profiles = mutableListOf<HandleProfile>()

        val github = ScanHttp.get(
            "https://api.github.com/users/$encoded",
            timeoutMs = 8_000,
            headers = GITHUB_HEADERS
        )
        if (github.isOk && github.body.isNotBlank()) {
            runCatching {
                val root = JSONObject(github.body)
                val login = root.optString("login").takeIf { it.isNotBlank() } ?: return@runCatching
                profiles += HandleProfile(
                    platform = "GitHub",
                    username = login,
                    profileUrl = root.optString("html_url", "https://github.com/$login"),
                    name = root.optString("name").takeIf { it.isNotBlank() && it != "null" },
                    location = root.optString("location").takeIf { it.isNotBlank() && it != "null" },
                    avatarUrl = root.optString("avatar_url").takeIf { it.isNotBlank() },
                    joined = root.optString("created_at").substringBefore('T').takeIf { it.isNotBlank() },
                    lastActive = root.optString("updated_at").substringBefore('T').takeIf { it.isNotBlank() }
                )
            }
        }

        val keybase = lookupKeybase("username=$encoded")
        keybase?.let { kb ->
            profiles += HandleProfile(
                platform = "Keybase",
                username = kb.username,
                profileUrl = kb.profileUrl,
                name = kb.fullName,
                location = kb.location,
                avatarUrl = kb.avatarUrl,
                joined = null,
                lastActive = null
            )
        }

        return profiles
    }

    private fun lookupHudsonRockProfile(email: String): StealerSubjectProfile? {
        val resp = ScanHttp.get(
            "https://cavalier.hudsonrock.com/api/json/v2/osint-tools/search-by-email?email=${ScanHttp.encode(email)}",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!resp.isOk || resp.body.isBlank()) return null
        return runCatching {
            val stealers = JSONObject(resp.body).optJSONArray("stealers") ?: return null
            if (stealers.length() == 0) return null

            val allUsers = LinkedHashSet<String>()
            val allIps = LinkedHashSet<String>()
            val allDates = LinkedHashSet<String>()
            val allAvs = LinkedHashSet<String>()
            var primaryOs: String? = null

            for (i in 0 until stealers.length()) {
                val s = stealers.optJSONObject(i) ?: continue
                s.optString("username").takeIf { it.isNotBlank() && it != "null" }?.let { allUsers += it }
                s.optString("computer_name").takeIf { it.isNotBlank() && it != "null" }?.let { allUsers += it }
                s.optString("ip").takeIf { it.isNotBlank() && it != "null" }?.let { allIps += it }
                s.optString("date_compromised").substringBefore('T').takeIf { it.isNotBlank() }?.let { allDates += it }
                if (primaryOs == null) {
                    primaryOs = s.optString("operating_system").takeIf { it.isNotBlank() && it != "null" }
                }
                val avArr = s.optJSONArray("antiviruses")
                if (avArr != null) {
                    for (j in 0 until avArr.length()) {
                        avArr.optString(j).takeIf { a -> a.isNotBlank() }?.let { allAvs += it }
                    }
                }
            }

            StealerSubjectProfile(
                computerUsername = allUsers.firstOrNull(),
                maskedIp = allIps.firstOrNull(),
                operatingSystem = primaryOs,
                dateCompromised = allDates.firstOrNull(),
                antiviruses = allAvs.toList(),
                allUsernames = allUsers.toList(),
                allMaskedIps = allIps.toList(),
                allDates = allDates.toList()
            )
        }.getOrNull()
    }

    private data class KeybaseEmailMatch(
        val username: String,
        val fullName: String?,
        val profileUrl: String,
        val avatarUrl: String?,
        val bio: String?,
        val proofs: List<AttributedProfileLink>,
        val location: String? = null
    )

    private fun lookupKeybase(query: String): KeybaseEmailMatch? {
        val url = "https://keybase.io/_/api/1.0/user/lookup.json?$query"
        val resp = ScanHttp.get(url, timeoutMs = 8_000, headers = mapOf("Accept" to "application/json"))
        if (!resp.isOk || resp.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(resp.body)
            val them = root.optJSONArray("them") ?: return null
            if (them.length() == 0) return null
            val user = them.optJSONObject(0) ?: return null
            val basics = user.optJSONObject("basics") ?: return null
            val username = basics.optString("username").takeIf { it.isNotBlank() } ?: return null
            val profile = user.optJSONObject("profile")
            val fullName = profile?.optString("full_name")?.takeIf { it.isNotBlank() }
            val bio = profile?.optString("bio")?.takeIf { it.isNotBlank() }
            val location = profile?.optString("location")?.takeIf { it.isNotBlank() }
            val avatar = user.optJSONObject("pictures")?.optJSONObject("primary")?.optString("url")?.takeIf { it.isNotBlank() }

            val proofLinks = mutableListOf<AttributedProfileLink>()
            proofLinks += AttributedProfileLink(username, "Keybase", "https://keybase.io/$username")

            val proofsSummary = user.optJSONObject("proofs_summary")
            val allProofs = proofsSummary?.optJSONArray("all")
            if (allProofs != null) {
                for (i in 0 until allProofs.length()) {
                    val p = allProofs.optJSONObject(i) ?: continue
                    val type = p.optString("proof_type").takeIf { it.isNotBlank() } ?: continue
                    val valName = p.optString("nametag").takeIf { it.isNotBlank() } ?: continue
                    val pUrl = p.optString("service_url").takeIf { it.isNotBlank() }
                        ?: "https://keybase.io/$username"
                    proofLinks += AttributedProfileLink(valName, "Keybase Proof ($type)", pUrl)
                }
            }
            KeybaseEmailMatch(username, fullName, "https://keybase.io/$username", avatar, bio, proofLinks, location)
        }.getOrNull()
    }

    private data class OpenPgpEmailMatch(
        val email: String,
        val keyFound: Boolean,
        val profileUrl: String
    )

    private fun lookupOpenPgpKeysByEmail(email: String): OpenPgpEmailMatch? {
        val url = "https://keys.openpgp.org/vks/v1/by-email/${ScanHttp.encode(email)}"
        val resp = ScanHttp.get(url, timeoutMs = 8_000)
        if (resp.isOk && resp.body.contains("-----BEGIN PGP PUBLIC KEY BLOCK-----")) {
            return OpenPgpEmailMatch(email, true, "https://keys.openpgp.org/search?q=${ScanHttp.encode(email)}")
        }
        return null
    }

    internal fun extractCleanSocialHandle(
        url: String,
        matchedIdentifier: String,
        fallbackLocalPart: String
    ): String {
        val cleanPath = url.substringBefore('?').trimEnd('/')
        val slug = cleanPath.substringAfterLast('/')
            .removePrefix("@")
            .trim()
        if (slug.length in 3..35 &&
            !slug.contains(' ') &&
            slug.lowercase() !in setOf("public", "people", "posts", "search", "login", "watch", "channel")
        ) {
            return slug
        }
        val idClean = matchedIdentifier.removePrefix("@").trim()
        return if ('@' in idClean || ' ' in idClean) fallbackLocalPart else idClean
    }

    internal fun normalizeDateToIso(raw: String): String {
        val clean = raw.trim()
            .removePrefix("Edited ")
            .removePrefix("edited ")
            .replace("Sept ", "Sep ")
            .trim()
        if (Regex("""^\d{4}-\d{2}-\d{2}""").containsMatchIn(clean)) {
            return clean.take(10)
        }

        val relMatch = Regex("""^(\d+|a|an)\s+(day|week|month|year)s?\s+ago$""", RegexOption.IGNORE_CASE)
            .find(clean)
        if (relMatch != null) {
            val amount = relMatch.groupValues[1].toIntOrNull() ?: 1
            val unit = relMatch.groupValues[2].lowercase()
            val cal = java.util.Calendar.getInstance()
            when {
                unit.startsWith("day") -> cal.add(java.util.Calendar.DAY_OF_YEAR, -amount)
                unit.startsWith("week") -> cal.add(java.util.Calendar.WEEK_OF_YEAR, -amount)
                unit.startsWith("month") -> cal.add(java.util.Calendar.MONTH, -amount)
                unit.startsWith("year") -> cal.add(java.util.Calendar.YEAR, -amount)
            }
            return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(cal.time)
        }

        val patterns = listOf(
            "d MMM yyyy",
            "dd MMM yyyy",
            "MMM d, yyyy",
            "MMM dd, yyyy",
            "MMMM d, yyyy",
            "yyyy/MM/dd"
        )
        for (p in patterns) {
            try {
                val parsed = java.text.SimpleDateFormat(p, java.util.Locale.US).parse(clean)
                if (parsed != null) {
                    return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(parsed)
                }
            } catch (_: Exception) {
            }
        }
        return clean
    }

    private val OSINT_MONTH_NUMBERS = mapOf(
        "jan" to "01", "january" to "01",
        "feb" to "02", "february" to "02",
        "mar" to "03", "march" to "03",
        "apr" to "04", "april" to "04",
        "may" to "05",
        "jun" to "06", "june" to "06",
        "jul" to "07", "july" to "07",
        "aug" to "08", "august" to "08",
        "sep" to "09", "sept" to "09", "september" to "09",
        "oct" to "10", "october" to "10",
        "nov" to "11", "november" to "11",
        "dec" to "12", "december" to "12"
    )

    internal fun emailDateSortKey(raw: String?): String? {
        var clean = raw?.trim()
            ?.removePrefix("Edited ")
            ?.removePrefix("edited ")
            ?.trim() ?: return null
        if (clean.isEmpty()) return null
        clean = normalizeDateToIso(clean)

        Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})""").find(clean)?.let {
            val year = it.groupValues[1]
            val month = it.groupValues[2].toIntOrNull() ?: return null
            val day = it.groupValues[3].toIntOrNull() ?: return null
            if (month !in 1..12 || day !in 1..31) return null
            return "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
        }
        Regex("""^(\d{4})-(\d{1,2})$""").find(clean)?.let {
            val month = it.groupValues[2].toIntOrNull() ?: return null
            if (month !in 1..12) return null
            return "${it.groupValues[1]}-${month.toString().padStart(2, '0')}-00"
        }
        Regex("""^(\d{4})$""").find(clean)?.let { return "${it.groupValues[1]}-00-00" }

        Regex("""^(\d{1,2})[,\s]+([A-Za-z]{3,9})[,\s]+(\d{4})$""").find(clean)?.let {
            return textDateKey(it.groupValues[1], it.groupValues[2], it.groupValues[3])
        }
        Regex("""^([A-Za-z]{3,9})\s+(\d{1,2}),?\s+(\d{4})$""").find(clean)?.let {
            return textDateKey(it.groupValues[2], it.groupValues[1], it.groupValues[3])
        }
        Regex("""^([A-Za-z]{3,9})\s+(\d{4})$""").find(clean)?.let {
            val month = OSINT_MONTH_NUMBERS[it.groupValues[1].lowercase()] ?: return null
            return "${it.groupValues[2]}-$month-00"
        }
        return null
    }

    private fun textDateKey(dayRaw: String, monthRaw: String, yearRaw: String): String? {
        val day = dayRaw.toIntOrNull() ?: return null
        val month = OSINT_MONTH_NUMBERS[monthRaw.lowercase()] ?: return null
        if (day !in 1..31 || !Regex("""^\d{4}$""").matches(yearRaw)) return null
        return "$yearRaw-$month-${day.toString().padStart(2, '0')}"
    }

    internal fun buildCompleteTimelineAndBounds(
        rawTimeline: List<TimelineEvent>,
        google: GoogleAccountMetadata?,
        githubUser: GitHubUserProfile? = null
    ): Triple<List<TimelineEvent>, String?, String?> {
        val merged = mutableListOf<TimelineEvent>()
        merged.addAll(rawTimeline)

        google?.lastUpdated?.takeIf { it.isNotBlank() }?.let { gLast ->
            merged += TimelineEvent(
                date = normalizeDateToIso(gLast),
                label = "Last Seen Date",
                source = "Google"
            )
        }

        githubUser?.updatedAt?.take(10)?.takeIf { it.length == 10 }?.let { ghUp ->
            merged += TimelineEvent(
                date = ghUp,
                label = "Last Public Activity",
                source = "GitHub"
            )
        }
        githubUser?.createdAt?.take(10)?.takeIf { it.length == 10 }?.let { ghCr ->
            merged += TimelineEvent(
                date = ghCr,
                label = "Creation Date",
                source = "GitHub"
            )
        }

        val normalized = merged
            .map { ev -> ev.copy(date = normalizeDateToIso(ev.date)) }
            .filter { it.date.isNotBlank() }
            .distinctBy { "${it.date}|${it.label.lowercase()}|${it.source.lowercase()}" }
            .sortedByDescending { it.date }

        val isoRegex = Regex("""^\d{4}-\d{2}-\d{2}$""")
        val validIsoDates = normalized.map { it.date }.filter { isoRegex.matches(it) }.sorted()

        val isoFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val outFmt = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US)

        fun formatHuman(iso: String): String = runCatching {
            val parsed = isoFmt.parse(iso)
            if (parsed != null) outFmt.format(parsed) else iso
        }.getOrDefault(iso)

        val firstSeenStr = validIsoDates.firstOrNull()?.let { formatHuman(it) }
        val lastSeenStr = validIsoDates.lastOrNull()?.let { formatHuman(it) }

        return Triple(normalized, firstSeenStr, lastSeenStr)
    }

    internal fun resolveFirstAndLastSeen(
        timeline: List<TimelineEvent>,
        googleLastUpdated: String? = null
    ): Pair<String?, String?> {
        val isoFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val displayFormat = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US)

        val allIsoDates = buildList {
            timeline.forEach { ev ->
                val iso = normalizeDateToIso(ev.date)
                if (Regex("""^\d{4}-\d{2}-\d{2}$""").matches(iso)) add(iso)
            }
            googleLastUpdated?.let { gDate ->
                val iso = normalizeDateToIso(gDate)
                if (Regex("""^\d{4}-\d{2}-\d{2}$""").matches(iso)) add(iso)
            }
        }.distinct().sorted()

        if (allIsoDates.isEmpty()) return null to null

        fun toDisplay(iso: String): String =
            runCatching {
                val d = isoFormat.parse(iso)
                if (d != null) displayFormat.format(d) else iso
            }.getOrDefault(iso)

        val earliest = toDisplay(allIsoDates.first())
        val latest = toDisplay(allIsoDates.last())
        return earliest to latest
    }
}
