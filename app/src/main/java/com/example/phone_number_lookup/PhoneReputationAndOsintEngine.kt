package com.example.phone_number_lookup

import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.Phonenumber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Like [runCatching], but lets coroutine cancellation pass through so a cancelled run stops. */
internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

enum class SpamSeverity(val label: String) {
    SAFE("Safe"),
    NEUTRAL("Neutral"),
    TELEMARKETER("Telemarketer"),
    SILENT_CALL("Silent Call"),
    DEBT_COLLECTOR("Debt Collector"),
    SCAM_FRAUD("Scam/Fraud")
}

data class CommunityUserComment(
    val source: String,
    val authorOrCategory: String,
    val comment: String,
    val date: String? = null,
    val ratingTag: String? = null
)

data class SpamReputationSummary(
    val severity: SpamSeverity = SpamSeverity.NEUTRAL,
    val totalLookups: Int = 0,
    val totalUserReports: Int = 0,
    val interestTrend: String = "Normal",
    val communityCallerNames: List<AttributedValue> = emptyList(),
    val userComments: List<CommunityUserComment> = emptyList()
)

data class TelecomProfile(
    val e164Format: String,
    val nationalFormat: String,
    val compactNational: String,
    val internationalSpaced: String,
    val countryCode: String,
    val lineType: String,
    val isPossibleVoipOrVirtual: Boolean,
    val searchVariations: List<String>
)

data class MessagingAppLinkage(
    val platform: String,
    val status: String,
    val displayName: String? = null,
    val bioOrStatus: String? = null,
    val checkUrl: String,
    val verifiedPresence: Boolean,
    val avatarBase64: String? = null,
    /** True for a chat link that was not checked for presence. It is not an account finding. */
    val linkOnly: Boolean = false,
    /** True when a real check found no linked account for this number. */
    val absentConfirmed: Boolean = false
) {
    val statusLabel: String
        get() = when {
            verifiedPresence -> "VERIFIED"
            linkOnly -> "CHAT LINK"
            absentConfirmed -> "NOT LINKED"
            else -> "NOT VERIFIED"
        }
}

data class SourceHealthItem(
    val sourceName: String,
    val status: String,
    val confidence: String,
    val detail: String,
    val url: String? = null
)

fun phoneBreachLine(report: UnifiedPhoneIntelligenceReport): String =
    if (report.breachCount > 0) {
        "Breaches Found (${report.breachCount}): ${report.breaches.joinToString(", ")}"
    } else if (report.breachChecked) {
        "Breach Check: Clean (0 exposures found)"
    } else {
        "Breach Check: Not checked (workstation bridge not connected or returned no breach data)"
    }

data class UnifiedPhoneIntelligenceReport(
    val telecom: TelecomProfile,
    val riskScore: Int,
    val riskGrade: String,
    val reputation: SpamReputationSummary,
    val webPages: List<SearchResultItem>,
    val corporateFilings: List<PublicRecordFiling>,
    val discoveredEmails: List<AttributedValue>,
    val discoveredNames: List<AttributedValue>,
    val discoveredAddresses: List<AttributedValue>,
    val discoveredSocials: List<AttributedProfileLink>,
    val messagingApps: List<MessagingAppLinkage>,
    val sourceHealth: List<SourceHealthItem>,
    val maskedPivotReport: MaskedPivotReport = MaskedPivotReport(),
    val fastApiResult: FastApiPhoneResult? = null,
    val telegramPhotoBase64: String? = null,
    val breachChecked: Boolean = fastApiResult?.breachChecked ?: false,
    val breachCount: Int = fastApiResult?.breachCount ?: 0,
    val breaches: List<String> = fastApiResult?.breaches ?: emptyList(),
    val hlrChecked: Boolean = fastApiResult?.hlrChecked ?: false,
    val hlrLiveStatus: String? = fastApiResult?.hlrLiveStatus,
    val hlrCurrentNetwork: String? = fastApiResult?.hlrCurrentNetwork,
    val hlrIsPorted: Boolean = fastApiResult?.hlrIsPorted ?: false,
    val hlrIsRoaming: Boolean = fastApiResult?.hlrIsRoaming ?: false,
    val signalDeepLink: String? = fastApiResult?.signalDeepLink,
    val viberDeepLink: String? = fastApiResult?.viberDeepLink,
    val aiEnabled: Boolean = fastApiResult?.aiEnabled ?: false,
    val aiSummary: String? = fastApiResult?.aiSummary,
    val aiRiskLevel: String? = fastApiResult?.aiRiskLevel,
    val usComplaints: UsPhoneComplaintsReport? = null,
    val ofcomLive: OfcomNumberBlock? = null,
    val whoCalls: WhoCallsReport? = null,
    val shadyCall: ShadyCallReport? = null,
    val nanpaArea: NanpaAreaCode? = null
)

object PhoneReputationAndOsintEngine {

    private val TAG_STRIP = Regex("<[^>]*>")
    private val WS_CLEAN = Regex("\\s+")
    private val EMAIL_REGEX = Regex("""[a-zA-Z0-9._%+-]{2,64}@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,12}""")
    private val UK_POSTCODE_REGEX = Regex("""\b([A-Z]{1,2}\d[A-Z\d]?\s+\d[A-Z]{2})\b""", RegexOption.IGNORE_CASE)
    private val SOCIAL_URL_REGEX = Regex(
        """https?://(?:www\.)?(?:x\.com|twitter\.com|linkedin\.com/in|facebook\.com|instagram\.com|github\.com|t\.me|tiktok\.com/@)[a-zA-Z0-9_./@-]+""",
        RegexOption.IGNORE_CASE
    )

    suspend fun analyzePhoneNumber(
        rawNumber: String,
        defaultRegion: String = "GB",
        prefetchedSpam: SpamReport? = null,
        prefetchedReputation: List<ReputationReport>? = null
    ): UnifiedPhoneIntelligenceReport = withContext(Dispatchers.IO) {
        val telecom = buildTelecomProfile(rawNumber, defaultRegion)
        val sourceHealth = java.util.Collections.synchronizedList(mutableListOf<SourceHealthItem>())

        coroutineScope {
            // 1. Community Spam & Caller ID Directories (tellows + regional databases)
            val spamDef = async {
                prefetchedSpam ?: runCatchingCancellable { SpamScanner.lookup(telecom.e164Format) }.getOrNull()
            }
            val reputationDef = async {
                prefetchedReputation ?: runCatchingCancellable { PhoneReputation.lookup(telecom.e164Format) }.getOrDefault(emptyList())
            }

            // 2. Open Web Intelligence & Companies House Corporate Dorking
            val webHitsDef = async {
                withTimeoutOrNull(10_000L) { scrapeOpenWebVariations(telecom, sourceHealth) }.orEmpty()
            }
            val corporateDef = async {
                withTimeoutOrNull(8_000L) { searchCompaniesHouseForPhone(telecom, sourceHealth) }.orEmpty()
            }

            // 3. Messaging App Probes (WhatsApp, Telegram & Gravatar; Skype is a chat link only)
            val messagingDef = async {
                withTimeoutOrNull(12_000L) { probeMessagingPlatforms(telecom, sourceHealth) }.orEmpty()
            }

            // 4. Local FastAPI workstation bridge (Telegram MTProto + Truecaller, HLR, AI)
            val fastApiDef = async {
                // The bridge itself allows 15s for Telegram, Truecaller and HLR work.
                withTimeoutOrNull(20_000L) {
                    LocalFastApiPhoneBridge.queryWorkstation(telecom.e164Format, telecom.countryCode)
                } ?: FastApiPhoneResult(serverReachable = false)
            }

            // 5. US FTC/FCC complaint counts (+1 numbers only) and live Ofcom block holder (+44 numbers)
            val complaintsDef = async {
                if (telecom.e164Format.startsWith("+1")) {
                    withTimeoutOrNull(16_000L) { UsPhoneComplaints.lookup(telecom.e164Format) }
                } else null
            }
            val ofcomDef = async {
                if (telecom.e164Format.startsWith("+44")) {
                    withTimeoutOrNull(15_000L) { OfcomNumberingData.lookup(telecom.e164Format) }
                } else null
            }

            // 6. Keyless caller reports (whocalls.app, ShadyCall) and NANPA area-code data (+1 numbers)
            val whoCallsDef = async {
                withTimeoutOrNull(12_000L) { WhoCallsApp.lookup(telecom.e164Format) }
            }
            val shadyCallDef = async {
                withTimeoutOrNull(12_000L) { ShadyCall.lookup(telecom.e164Format) }
            }
            val nanpaDef = async {
                if (telecom.e164Format.startsWith("+1")) {
                    withTimeoutOrNull(15_000L) { NanpaNumberingData.lookup(telecom.e164Format) }
                } else null
            }

            val spamReport = spamDef.await()
            val reputationReports = reputationDef.await()
            val mergedReputation = buildReputationSummary(spamReport, reputationReports)
            addReputationHealth(sourceHealth, spamReport, reputationReports)
            val webPages = webHitsDef.await()
            val corporateFilings = corporateDef.await()
            val messagingApps = messagingDef.await()
            val fastApi = fastApiDef.await()
            val usComplaints = complaintsDef.await()
            val ofcomLive = ofcomDef.await()
            val whoCalls = whoCallsDef.await()
            val shadyCall = shadyCallDef.await()
            val nanpaArea = nanpaDef.await()
            if (ofcomLive != null) {
                sourceHealth += SourceHealthItem(
                    sourceName = "Ofcom Numbering Data",
                    status = "OK",
                    confidence = "High",
                    detail = "${ofcomLive.block}: ${ofcomLive.status}${ofcomLive.provider?.let { " • $it" } ?: ""}",
                    url = ofcomLive.sourceUrl
                )
            } else if (telecom.e164Format.startsWith("+44")) {
                sourceHealth += SourceHealthItem(
                    sourceName = "Ofcom Numbering Data",
                    status = "Unavailable",
                    confidence = "Medium",
                    detail = "Could not load the Ofcom numbering file for this range"
                )
            }
            if (usComplaints?.checked == true) {
                sourceHealth += SourceHealthItem(
                    sourceName = "FTC & FCC Complaints",
                    status = "OK",
                    confidence = "Medium",
                    detail = "FTC Do Not Call: ${usComplaints.ftcTotal} • FCC unwanted calls: ${usComplaints.fccTotal}",
                    url = "https://opendata.fcc.gov/resource/vakf-fz8e.json"
                )
            }
            sourceHealth += SourceHealthItem(
                sourceName = "whocalls.app",
                status = if (whoCalls != null) "OK" else "Unavailable",
                confidence = "Medium",
                detail = if (whoCalls != null) {
                    "${whoCalls.verdictLabel ?: "Answered"} • ${whoCalls.reviews} review(s) • community data is unverified"
                } else "whocalls.app did not answer this time",
                url = whoCalls?.profileUrl
            )
            sourceHealth += SourceHealthItem(
                sourceName = "ShadyCall",
                status = if (shadyCall != null) "OK" else "Unavailable",
                confidence = "Medium",
                detail = if (shadyCall != null) {
                    "${shadyCall.verdictLabel ?: "Answered"} • ${shadyCall.reports} report(s) • complaint counts are unverified"
                } else "ShadyCall did not answer this time",
                url = shadyCall?.url
            )
            if (telecom.e164Format.startsWith("+1")) {
                sourceHealth += SourceHealthItem(
                    sourceName = "NANPA Numbering Data",
                    status = if (nanpaArea != null) "OK" else "Unavailable",
                    confidence = "High",
                    detail = if (nanpaArea != null) {
                        "Area code ${nanpaArea.npa}: ${nanpaArea.summaryLabel()}"
                    } else "Could not load the NANPA area-code file for this number",
                    url = if (nanpaArea != null) NanpaNumberingData.SOURCE_URL else null
                )
            }

            // 4. Extract Entities with Strict Proximity Validation (Eliminates Screwfix/Gov.uk spam noise)
            val emails = mutableListOf<AttributedValue>()
            val names = mutableListOf<AttributedValue>()
            val addresses = mutableListOf<AttributedValue>()
            val socials = mutableListOf<AttributedProfileLink>()

            names.addAll(mergedReputation.communityCallerNames)

            corporateFilings.forEach { filing ->
                names += AttributedValue(filing.title, filing.category)
                filing.addressOrLocation?.let { addresses += AttributedValue(it, filing.category) }
            }

            for (page in webPages) {
                val blob = "${page.title} ${page.snippet}"

                EMAIL_REGEX.findAll(blob).forEach { m ->
                    val em = m.value.lowercase().trimEnd('.')
                    if (!em.endsWith(".png") && !em.endsWith(".jpg")) {
                        emails += AttributedValue(em, page.title.take(45).ifBlank { page.url })
                    }
                }

                UK_POSTCODE_REGEX.findAll(blob).forEach { m ->
                    addresses += AttributedValue(m.groupValues[1].uppercase(), "Web Listing")
                }

                SOCIAL_URL_REGEX.findAll("$blob ${page.url}").forEach { m ->
                    val url = m.value.trimEnd('/', '"', '\'', ')')
                    val platform = SocialMediaEmailScraper.detectSocialPlatform(url) ?: "Social Profile"
                    val handle = url.substringAfterLast('/').removePrefix("@")
                    if (handle.length >= 3) {
                        socials += AttributedProfileLink(handle = handle, platform = platform, url = url)
                    }
                }

                extractEntityNameFromTitle(page.title, telecom)?.let { extractedName ->
                    names += AttributedValue(extractedName, "Web Footprint")
                }
            }

            // Merge workstation findings before the masked-email pivot so any name or @handle it
            // uncovers is fed into the unmasker too.
            if (fastApi.serverReachable) {
                sourceHealth += SourceHealthItem(
                    sourceName = "Workstation FastAPI Bridge",
                    status = "OK",
                    confidence = "High",
                    detail = "Connected to Linux Mint workstation (Telegram: ${if (fastApi.tgRegistered) "Registered" else "Not Registered"})"
                )

                // Truecaller identity, email, city & carrier
                fastApi.tcName?.let { names += AttributedValue(it, "Truecaller Address Book") }
                fastApi.tcEmail?.let { emails += AttributedValue(it, "Truecaller Profile") }
                fastApi.tcCity?.let { addresses += AttributedValue(it, "Truecaller Location") }

                // Telegram MTProto identity & handle
                fastApi.tgFullName?.let { names += AttributedValue(it, "Telegram MTProto") }
                fastApi.tgUsername?.let { handle ->
                    socials += AttributedProfileLink(
                        handle = handle,
                        platform = "Telegram",
                        url = "https://t.me/$handle"
                    )
                }
            } else {
                sourceHealth += SourceHealthItem(
                    sourceName = "Workstation FastAPI Bridge",
                    status = "OFFLINE",
                    confidence = "Unverified",
                    detail = "Could not reach http://192.168.1.190:8099"
                )
            }

            val finalMessagingApps = messagingApps.toMutableList()
            if (fastApi.tgRegistered) {
                val existingTgIndex = finalMessagingApps.indexOfFirst { it.platform == "Telegram" }
                val tgDetails = buildList {
                    fastApi.tgFullName?.let { add("Profile: $it") }
                    fastApi.tgUsername?.let { add("@$it") }
                    add("Seen: ${fastApi.tgLastSeen ?: "Unknown"}")
                    fastApi.tgUserId?.let { add("ID: $it") }
                    fastApi.tgEstimatedCreated?.let { add("Est. Created: $it") }
                    fastApi.tgDcRegion?.let { add("DC: $it") }
                    if (fastApi.tgHasPhoto) {
                        val photoMeta = buildString {
                            append("Photos: ${fastApi.tgPhotoCount.coerceAtLeast(1)}")
                            fastApi.tgLatestPhotoDate?.let { append(" (Latest: $it)") }
                        }
                        add(photoMeta)
                    }
                    fastApi.tgBio?.let { add("Bio: $it") }
                    fastApi.tgBirthday?.let { add("DOB: $it") }
                    fastApi.tgBusinessLocation?.let { add("Business Loc: $it") }
                    if (fastApi.tgCommonChatsCount > 0) add("Shared Groups: ${fastApi.tgCommonChatsCount}")
                    if (fastApi.tgHasPinnedStories) add("Stories: Active/Pinned")
                    if (fastApi.tgIsPremium) add("Badge: Telegram Premium")
                    if (fastApi.tgIsScam || fastApi.tgIsFake) add("ALERT: Flagged Scam/Fake")
                }.joinToString(" • ")

                val digitsOnlyPhone = telecom.e164Format.removePrefix("+")
                val telegramDeepLink = when {
                    !fastApi.tgUsername.isNullOrBlank() -> "tg://resolve?domain=${fastApi.tgUsername}"
                    fastApi.tgUserId != null -> "tg://openmessage?user_id=${fastApi.tgUserId}"
                    else -> "tg://resolve?phone=$digitsOnlyPhone"
                }

                val defaultTgApp = MessagingAppLinkage(
                    platform = "Telegram",
                    status = "Pending",
                    checkUrl = telegramDeepLink,
                    verifiedPresence = false
                )

                val tgAppToUpdate = if (existingTgIndex >= 0) finalMessagingApps[existingTgIndex] else defaultTgApp

                val updatedTgApp = tgAppToUpdate.copy(
                    status = "Verified via MTProto Contact Sync",
                    displayName = tgDetails.ifBlank { "Registered Telegram User" },
                    bioOrStatus = fastApi.tgBio ?: tgAppToUpdate.bioOrStatus,
                    checkUrl = telegramDeepLink,
                    verifiedPresence = true,
                    linkOnly = false,
                    avatarBase64 = fastApi.tgPhotoBase64
                )

                if (existingTgIndex >= 0) {
                    finalMessagingApps[existingTgIndex] = updatedTgApp
                } else {
                    finalMessagingApps.add(updatedTgApp)
                }
            }

            fastApi.signalDeepLink?.let { link ->
                if (finalMessagingApps.none { it.platform.equals("Signal", ignoreCase = true) }) {
                    finalMessagingApps.add(
                        MessagingAppLinkage(
                            platform = "Signal",
                            status = "Chat link only — Signal presence is not checked",
                            checkUrl = link,
                            verifiedPresence = false,
                            linkOnly = true
                        )
                    )
                }
            }
            fastApi.viberDeepLink?.let { link ->
                if (finalMessagingApps.none { it.platform.equals("Viber", ignoreCase = true) }) {
                    finalMessagingApps.add(
                        MessagingAppLinkage(
                            platform = "Viber",
                            status = "Chat link only — Viber presence is not checked",
                            checkUrl = link,
                            verifiedPresence = false,
                            linkOnly = true
                        )
                    )
                }
            }

            val (riskScore, riskGrade) = computeThreatScore(telecom, mergedReputation)

            val pivotReport = MaskedEmailPivotEngine.runPivot(
                e164Phone = telecom.e164Format,
                compactNationalPhone = telecom.compactNational,
                discoveredNames = names.distinctBy { it.value.lowercase() },
                discoveredHandles = socials.map { it.handle }.distinct(),
                discoveredEmails = emails.distinctBy { it.value.lowercase() },
                webSnippets = webPages.map { "${it.title} ${it.snippet}" }
            )

            // Promote high-confidence unmasked emails directly into discoveredEmails
            pivotReport.unmaskedCandidates
                .filter { it.confidenceScore >= 80 }
                .forEach { unmasked ->
                    emails += AttributedValue(
                        value = unmasked.resolvedEmail,
                        source = "Unmasked from ${unmasked.maskedHint} (${unmasked.confidenceScore}%)"
                    )
                }

            UnifiedPhoneIntelligenceReport(
                telecom = telecom,
                riskScore = riskScore,
                riskGrade = riskGrade,
                reputation = mergedReputation,
                webPages = webPages,
                corporateFilings = corporateFilings,
                discoveredEmails = emails.distinctBy { it.value.lowercase() },
                discoveredNames = names.distinctBy { it.value.lowercase() },
                discoveredAddresses = addresses.distinctBy { it.value.lowercase() },
                discoveredSocials = socials.distinctBy { it.url.lowercase() },
                messagingApps = finalMessagingApps,
                sourceHealth = sourceHealth.toList(),
                maskedPivotReport = pivotReport,
                fastApiResult = fastApi,
                telegramPhotoBase64 = fastApi.tgPhotoBase64,
                breachChecked = fastApi.breachChecked,
                breachCount = fastApi.breachCount,
                breaches = fastApi.breaches,
                hlrChecked = fastApi.hlrChecked,
                hlrLiveStatus = fastApi.hlrLiveStatus,
                hlrCurrentNetwork = fastApi.hlrCurrentNetwork,
                hlrIsPorted = fastApi.hlrIsPorted,
                hlrIsRoaming = fastApi.hlrIsRoaming,
                signalDeepLink = fastApi.signalDeepLink,
                viberDeepLink = fastApi.viberDeepLink,
                aiEnabled = fastApi.aiEnabled,
                aiSummary = fastApi.aiSummary,
                aiRiskLevel = fastApi.aiRiskLevel,
                usComplaints = usComplaints,
                ofcomLive = ofcomLive,
                whoCalls = whoCalls,
                shadyCall = shadyCall,
                nanpaArea = nanpaArea
            )
        }
    }

    internal fun buildTelecomProfile(raw: String, defaultRegion: String): TelecomProfile {
        val util = PhoneNumberUtil.getInstance()
        val parsed: Phonenumber.PhoneNumber? = runCatchingCancellable {
            util.parse(raw.trim(), defaultRegion)
        }.getOrNull()

        if (parsed == null) {
            val digits = raw.replace(Regex("[^0-9+]"), "")
            val compact = if (digits.startsWith("+44")) "0" + digits.removePrefix("+44") else digits
            return TelecomProfile(
                e164Format = if (digits.startsWith("+")) digits else "+44${digits.removePrefix("0")}",
                nationalFormat = compact,
                compactNational = compact,
                internationalSpaced = digits,
                countryCode = defaultRegion,
                lineType = "Unknown / Unparsed",
                isPossibleVoipOrVirtual = false,
                searchVariations = listOf(digits, compact).distinct()
            )
        }

        val e164 = util.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
        val national = util.format(parsed, PhoneNumberUtil.PhoneNumberFormat.NATIONAL)
        val intl = util.format(parsed, PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL)
        val compactNat = national.replace(" ", "").replace("-", "")
        val region = util.getRegionCodeForNumber(parsed) ?: defaultRegion
        val numType = util.getNumberType(parsed)

        val lineTypeLabel = when (numType) {
            PhoneNumberUtil.PhoneNumberType.MOBILE -> "Mobile"
            PhoneNumberUtil.PhoneNumberType.FIXED_LINE -> "Fixed Line / Landline"
            PhoneNumberUtil.PhoneNumberType.VOIP -> "VoIP / Virtual Line"
            PhoneNumberUtil.PhoneNumberType.TOLL_FREE -> "Toll-Free"
            PhoneNumberUtil.PhoneNumberType.PERSONAL_NUMBER -> "Personal / Virtual Forwarding (070)"
            PhoneNumberUtil.PhoneNumberType.PREMIUM_RATE -> "Premium Rate"
            else -> "Standard Line"
        }

        val isVoip = numType == PhoneNumberUtil.PhoneNumberType.VOIP || numType == PhoneNumberUtil.PhoneNumberType.PERSONAL_NUMBER
        val variations = listOf(e164, national, compactNat, intl).map { it.trim() }.filter { it.length >= 7 }.distinct()

        return TelecomProfile(
            e164Format = e164,
            nationalFormat = national,
            compactNational = compactNat,
            internationalSpaced = intl,
            countryCode = region,
            lineType = lineTypeLabel,
            isPossibleVoipOrVirtual = isVoip,
            searchVariations = variations
        )
    }

    private suspend fun searchCompaniesHouseForPhone(
        telecom: TelecomProfile,
        health: MutableList<SourceHealthItem>
    ): List<PublicRecordFiling> {
        val query = telecom.compactNational
        val url = "https://find-and-update.company-information.service.gov.uk/search?q=${ScanHttp.encode(query)}"
        val resp = ScanHttp.get(url, timeoutMs = 7_000, maxBodyChars = 1_000_000)
        if (!resp.isOk || !resp.body.contains("results-list", ignoreCase = true)) {
            health += SourceHealthItem("Companies House", "No Match", "High", "No corporate filing matches phone number", url)
            return emptyList()
        }

        val results = mutableListOf<PublicRecordFiling>()
        val itemRegex = Regex("""<li[^>]*class=["'][^"']*type-company[^"']*["'][^>]*>(.*?)</li>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val linkRegex = Regex("""<a[^>]*href=["'](/company/[^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

        for (m in itemRegex.findAll(resp.body)) {
            val block = m.groupValues[1]
            val link = linkRegex.find(block) ?: continue
            val path = link.groupValues[1]
            val title = link.groupValues[2].cleanText()
            if (title.isBlank()) continue

            results += PublicRecordFiling(
                category = "Corporate Registry (Companies House)",
                title = title,
                detail = "Registered company mentioning phone number $query",
                url = "https://find-and-update.company-information.service.gov.uk$path"
            )
            if (results.size >= 3) break
        }

        health += SourceHealthItem(
            sourceName = "Companies House",
            status = if (results.isNotEmpty()) "Results" else "No Match",
            confidence = "High",
            detail = "${results.size} corporate filing match(es)",
            url = url
        )
        return results
    }

    private suspend fun scrapeOpenWebVariations(
        telecom: TelecomProfile,
        health: MutableList<SourceHealthItem>
    ): List<SearchResultItem> = coroutineScope {
        val numberQuery = telecom.searchVariations.firstOrNull() ?: telecom.compactNational
        val dork = "\"$numberQuery\" (contact OR phone OR tel OR mobile OR founder OR director)"

        val rawHits = MultiEngineSearch.searchAll(listOf(dork))

        // Keep only pages that really contain this number, and drop known index spam.
        val verifiedHits = rawHits.filter { item ->
            val isSpamDomain = item.url.contains("screwfix.com") ||
                item.url.contains("gov.uk/government/statistics") ||
                item.url.contains("cesurvey.dcms.gov.uk")
            !isSpamDomain && OpenWebOsintScraper.matchesPhoneNumber(
                "${item.title} ${item.snippet} ${item.url}",
                telecom.e164Format,
                telecom.compactNational
            )
        }.distinctBy { it.url.lowercase().trimEnd('/') }

        health += SourceHealthItem(
            sourceName = "Open Web OSINT Dorking",
            status = if (verifiedHits.isNotEmpty()) "Results" else "No Match",
            confidence = if (verifiedHits.isNotEmpty()) "High" else "Moderate",
            detail = "${verifiedHits.size} verified web page(s) (spam filtered)"
        )

        verifiedHits
    }

    private suspend fun probeMessagingPlatforms(
        telecom: TelecomProfile,
        health: MutableList<SourceHealthItem>
    ): List<MessagingAppLinkage> = coroutineScope {
        val cleanDigits = telecom.e164Format.removePrefix("+")
        val waUrl = "https://api.whatsapp.com/send/?phone=$cleanDigits"
        val tgUrl = "https://t.me/+${cleanDigits}"

        val waDef = async {
            withTimeoutOrNull(6_000L) {
                val waResp = ScanHttp.get(waUrl, timeoutMs = 5_000)
                Regex("""<h3[^>]*>(.*?)</h3>""", RegexOption.DOT_MATCHES_ALL)
                    .find(waResp.body)?.groupValues?.get(1)?.cleanText()
                    ?.takeUnless { it.isBlank() || it.contains("Continue to Chat", true) }
            }
        }
        val tgDef = async {
            withTimeoutOrNull(6_000L) {
                val tgResp = ScanHttp.get(tgUrl, timeoutMs = 5_000)
                val tgName = Regex("""<div[^>]*class=["'][^"']*tgme_page_title[^"']*["'][^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
                    .find(tgResp.body)?.groupValues?.get(1)?.cleanText()
                val tgBio = Regex("""<div[^>]*class=["'][^"']*tgme_page_description[^"']*["'][^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
                    .find(tgResp.body)?.groupValues?.get(1)?.cleanText()
                val tgHasProfile = !tgName.isNullOrBlank() && !tgResp.body.contains("tgme_page_icon_user")
                Triple(tgName, tgBio, tgHasProfile)
            }
        }
        val gravatarDef = async {
            withTimeoutOrNull(10_000L) { probeGravatarByPhone(telecom) }
        }
        val skypeApp = probeSkypeByPhone(telecom)

        val waTitle = waDef.await()
        val tg = tgDef.await()
        val tgName = tg?.first
        val tgBio = tg?.second
        val tgHasProfile = tg?.third == true
        val gravatarMatch = gravatarDef.await()

        val hasResults = tgHasProfile || waTitle != null || gravatarMatch != null
        health += SourceHealthItem(
            sourceName = "Messaging Probes",
            status = if (hasResults) "Results" else "Checked",
            confidence = "High",
            detail = "WhatsApp, Telegram & Gravatar evaluated; Skype is a chat link only"
        )

        buildList {
            add(
                MessagingAppLinkage(
                    platform = "WhatsApp",
                    status = if (waTitle != null) "Active Profile Name" else "Chat link only — WhatsApp presence is not confirmed",
                    displayName = waTitle,
                    checkUrl = "https://wa.me/$cleanDigits",
                    verifiedPresence = waTitle != null,
                    linkOnly = waTitle == null
                )
            )
            add(
                MessagingAppLinkage(
                    platform = "Telegram",
                    status = if (tgHasProfile) "Public Telegram Profile Found" else "Chat link only — Telegram presence is not checked",
                    displayName = tgName,
                    bioOrStatus = tgBio,
                    checkUrl = tgUrl,
                    verifiedPresence = tgHasProfile,
                    linkOnly = !tgHasProfile
                )
            )
            if (gravatarMatch != null) {
                add(gravatarMatch)
            }
            add(skypeApp)
        }
    }

    private suspend fun probeGravatarByPhone(telecom: TelecomProfile): MessagingAppLinkage? = coroutineScope {
        val formatsToTry = listOf(
            telecom.e164Format.lowercase().trim(),
            telecom.compactNational.lowercase().trim()
        ).distinct()
        val hashes = formatsToTry.flatMap { fmt -> listOf(sha256Hex(fmt), md5Hex(fmt)) }.distinct()

        hashes.map { hash ->
            async {
                val jsonUrl = "https://www.gravatar.com/$hash.json"
                val resp = ScanHttp.get(jsonUrl, timeoutMs = 4_000, headers = mapOf("User-Agent" to "Mozilla/5.0"))
                if (resp.isOk && resp.body.contains("entry")) {
                    val root = runCatchingCancellable { org.json.JSONObject(resp.body) }.getOrNull()
                    val entry = root?.optJSONArray("entry")?.optJSONObject(0)
                    if (entry != null) {
                        val displayName = entry.optString("displayName").takeIf { it.isNotBlank() }
                            ?: entry.optString("preferredUsername").takeIf { it.isNotBlank() }
                        val about = entry.optString("aboutMe").takeIf { it.isNotBlank() }
                        val profileUrl = entry.optString("profileUrl").ifBlank { "https://gravatar.com/$hash" }
                        MessagingAppLinkage(
                            platform = "Gravatar",
                            status = "Verified Identity Profile",
                            displayName = displayName ?: "Gravatar User",
                            bioOrStatus = about,
                            checkUrl = profileUrl,
                            verifiedPresence = true
                        )
                    } else null
                } else null
            }
        }.awaitAll().firstOrNull { it != null }
    }

    private fun probeSkypeByPhone(telecom: TelecomProfile): MessagingAppLinkage {
        val cleanDigits = telecom.e164Format.removePrefix("+")
        val skypeDeepLink = "skype:$cleanDigits?chat"

        return MessagingAppLinkage(
            platform = "Skype",
            status = "Chat link only — Skype presence is not checked",
            checkUrl = skypeDeepLink,
            verifiedPresence = false,
            linkOnly = true
        )
    }

    private fun md5Hex(input: String): String {
        val md = java.security.MessageDigest.getInstance("MD5")
        val digest = md.digest(input.lowercase().trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun sha256Hex(input: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val digest = md.digest(input.lowercase().trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun buildReputationSummary(
        spam: SpamReport?,
        reports: List<ReputationReport>
    ): SpamReputationSummary {
        val comments = mutableListOf<CommunityUserComment>()
        val callerNames = mutableListOf<AttributedValue>()
        var severity = SpamSeverity.NEUTRAL
        var totalReports = 0
        var totalLookups = 0

        spam?.let { s ->
            totalLookups += s.searches ?: 0
            totalReports += s.comments ?: 0
            s.callerName?.takeIf { it.isNotBlank() }?.let { callerNames += AttributedValue(it, s.source) }
            if (s.hasCommunityReports) {
                val sev = when (s.score ?: 0) {
                    9 -> SpamSeverity.SCAM_FRAUD
                    in 5..8 -> SpamSeverity.TELEMARKETER
                    else -> SpamSeverity.SAFE
                }
                severity = maxSeverity(severity, sev)
                comments += CommunityUserComment(
                    source = s.source,
                    authorOrCategory = s.callerType ?: "Caller report",
                    comment = "tellows score ${s.scoreLabel} (${s.riskLabel})",
                    ratingTag = s.riskLabel
                )
            } else if (s.hasSearchSpike) {
                comments += CommunityUserComment(
                    source = s.source,
                    authorOrCategory = "Lookup spike",
                    comment = "${s.searches} searches with no written comments",
                    ratingTag = "Emerging"
                )
            }
        }

        reports.filter { it.hasReports }.forEach { rep ->
            totalReports += rep.reportCount
            rep.callTypes.forEach { type -> severity = maxSeverity(severity, severityFromText(type)) }
            rep.samples.forEach { sample ->
                comments += CommunityUserComment(
                    source = rep.source,
                    authorOrCategory = rep.callTypes.firstOrNull() ?: "Community report",
                    comment = sample,
                    ratingTag = rep.callTypes.firstOrNull()
                )
            }
        }

        val trend = when {
            totalLookups >= 50 -> "High"
            totalLookups >= 15 -> "Elevated"
            else -> "Normal"
        }
        return SpamReputationSummary(
            severity = severity,
            totalLookups = totalLookups,
            totalUserReports = totalReports,
            interestTrend = trend,
            communityCallerNames = callerNames.distinctBy { it.value.lowercase() },
            userComments = comments
        )
    }

    private fun maxSeverity(a: SpamSeverity, b: SpamSeverity): SpamSeverity =
        if (b.ordinal > a.ordinal) b else a

    private fun severityFromText(text: String): SpamSeverity {
        val lower = text.lowercase()
        return when {
            listOf("scam", "fraud", "phish", "dangerous", "spoof", "wangiri", "lottery", "prize", "impersonat").any { it in lower } -> SpamSeverity.SCAM_FRAUD
            "debt" in lower -> SpamSeverity.DEBT_COLLECTOR
            "silent" in lower -> SpamSeverity.SILENT_CALL
            listOf("telemarket", "spam", "cold call", "cold-call", "unsolicited", "survey", "call centre", "call center", "harass", "nuisance", "robocall", "robo").any { it in lower } -> SpamSeverity.TELEMARKETER
            listOf("safe", "positive", "legitimate").any { it in lower } -> SpamSeverity.SAFE
            else -> SpamSeverity.NEUTRAL
        }
    }

    private fun addReputationHealth(
        health: MutableList<SourceHealthItem>,
        spam: SpamReport?,
        reports: List<ReputationReport>
    ) {
        health += SourceHealthItem(
            sourceName = "tellows",
            status = when {
                spam == null -> "No Response"
                spam.error != null -> "Error"
                spam.hasCommunityReports -> "Results"
                else -> "Checked"
            },
            confidence = if (spam?.hasCommunityReports == true) "High" else "Moderate",
            detail = when {
                spam == null -> "No response from tellows"
                spam.error != null -> spam.error
                spam.hasCommunityReports -> "Score ${spam.scoreLabel} • ${spam.comments ?: 0} report(s) • ${spam.searches ?: 0} searches"
                else -> "No community reports (${spam.searches ?: 0} searches)"
            }
        )
        reports.forEach { rep ->
            health += SourceHealthItem(
                sourceName = rep.source,
                status = when {
                    rep.error != null -> "Error"
                    rep.hasReports -> "Results"
                    else -> "No Match"
                },
                confidence = if (rep.hasReports) "High" else "Moderate",
                detail = when {
                    rep.error != null -> rep.error
                    rep.hasReports -> "${rep.reportCount} report(s)" + if (rep.callTypes.isNotEmpty()) " • ${rep.callTypes.take(3).joinToString(", ")}" else ""
                    else -> "No community reports"
                },
                url = rep.url
            )
        }
    }

    internal fun computeThreatScore(t: TelecomProfile, r: SpamReputationSummary): Pair<Int, String> {
        var score = 10
        score += when (r.severity) {
            SpamSeverity.SCAM_FRAUD -> 55
            SpamSeverity.DEBT_COLLECTOR -> 40
            SpamSeverity.TELEMARKETER -> 30
            SpamSeverity.SILENT_CALL -> 20
            SpamSeverity.NEUTRAL -> 0
            SpamSeverity.SAFE -> -5
        }
        score += r.totalUserReports.coerceAtMost(10) * 2
        score += when {
            r.totalLookups >= 50 -> 10
            r.totalLookups >= 15 -> 5
            else -> 0
        }
        if (t.isPossibleVoipOrVirtual) score += 10
        if (t.lineType.contains("Premium", true) || t.lineType.contains("Personal", true)) score += 15
        score = score.coerceIn(0, 100)
        val grade = when {
            score >= 75 -> "F"
            score >= 55 -> "D"
            score >= 35 -> "C"
            score >= 20 -> "B"
            else -> "A"
        }
        return score to grade
    }

    private fun extractEntityNameFromTitle(title: String, telecom: TelecomProfile): String? {
        val clean = title.substringBefore(" - ").substringBefore(" | ").trim()
        if (clean.length in 4..40 && !clean.contains("who called", true) && !clean.contains("phone", true)) return clean
        return null
    }

    private fun String.cleanText(): String = BreachCatalog.plainText(replace(TAG_STRIP, " ")).replace(WS_CLEAN, " ").trim()
}
