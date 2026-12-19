package com.example.phone_number_lookup

import android.content.Context
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class PilotTargetType {
    AUTO,
    PHONE,
    EMAIL,
    USERNAME,
    NAME
}

data class PilotContext(
    val locationHint: String? = null,
    val knownAliases: List<String> = emptyList(),
    val appContext: Context? = null
)

enum class ConfidenceLevel {
    HIGH,
    MEDIUM,
    LOW
}

data class SourcedFinding(
    val id: String = UUID.randomUUID().toString().take(8),
    val category: String,
    val claim: String,
    val sourceName: String,
    val sourceUrl: String? = null,
    val confidence: ConfidenceLevel = ConfidenceLevel.HIGH,
    val timestamp: Long = System.currentTimeMillis()
)

data class PilotAgentStatus(
    val agentId: String,
    val agentName: String,
    val question: String,
    val statusText: String,
    val countBadge: String? = null,
    val isRunning: Boolean = false,
    val isComplete: Boolean = false,
    val timeAgo: String = "now",
    val findingsCount: Int = 0
)

/** Wall-clock duration of a pilot run, e.g. "8s" or "1m 12s". */
internal fun formatPilotDuration(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return when {
        minutes > 0 -> "${minutes}m ${seconds}s"
        totalSeconds > 0 -> "${totalSeconds}s"
        else -> "under 1s"
    }
}

/** Elapsed label for a completed agent row; the six agents run in parallel. */
private fun elapsedLabel(startedAt: Long): String =
    formatPilotDuration(System.currentTimeMillis() - startedAt)

data class PilotMediaPhoto(
    val url: String,
    val source: String,
    val label: String
)

data class PilotInvestigationReport(
    val investigationId: String = UUID.randomUUID().toString().take(8).uppercase(Locale.US),
    val target: String = "",
    val detectedType: PilotTargetType = PilotTargetType.AUTO,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    val isRunning: Boolean = false,
    val agentStatuses: List<PilotAgentStatus> = emptyList(),
    // Agent 1: Identity Resolution
    val resolvedNames: List<AttributedValue> = emptyList(),
    val resolvedAliases: List<AttributedValue> = emptyList(),
    val linkedEmails: List<String> = emptyList(),
    val linkedPhones: List<String> = emptyList(),
    // Agent 2: Digital Footprint & Registrations
    val linkedAccounts: List<PhoneAccountHit> = emptyList(),
    // Agent 3: Breach Intelligence
    val breachRecords: List<BreachDetail> = emptyList(),
    val totalBreachCount: Int = 0,
    // Agent 4: Public Records & Filings
    val publicRecords: List<AttributedValue> = emptyList(),
    // Agent 5: Location & Telecom Telemetry
    val locations: List<AttributedValue> = emptyList(),
    val telecomCarrier: String? = null,
    val telecomLineType: String? = null,
    val riskVerdict: RiskVerdict? = null,
    // Agent 6: Media & Visual Recovery
    val recoveredPhotos: List<PilotMediaPhoto> = emptyList(),
    // Agent 7: Messaging & Telegram (Workstation FastAPI bridge)
    val messagingApps: List<MessagingAppLinkage> = emptyList(),
    val telegramPhotoBase64: String? = null,
    // Unified Sourced Findings
    val findings: List<SourcedFinding> = emptyList(),
    val rawMarkdownReport: String = "",
    val aiSummary: String? = null,
    val aiRiskLevel: String? = null,
    // Live progress in thousandths of one step, so a partly finished source counts too.
    val progressDone: Int = 0,
    val progressTotal: Int = 0,
    val progressLabel: String? = null
)

/**
 * Live progress for one Pilot run. Every source is one step. A source that reports its own
 * site count fills its step in small parts, so the percentage is always the share of work
 * that really finished.
 */
internal class PilotRunProgress(
    private val initialReport: PilotInvestigationReport,
    private val onUpdate: (PilotInvestigationReport) -> Unit,
    totalSteps: Int,
    initialLabel: String
) {
    private val stepMillis = IntArray(totalSteps.coerceAtLeast(1))
    // One unit per source, unless the source reports its own site count. Then it weighs that
    // count, so a 300-site scan is not treated like a single quick lookup.
    private val stepWeights = IntArray(stepMillis.size) { 1 }
    private var label: String = initialLabel
    private var lastEmitAt = 0L

    init {
        emit(force = true)
    }

    /** Reports [done] of [total] answers inside one source step. */
    fun part(step: Int, done: Int, total: Int, text: String) {
        if (step !in stepMillis.indices || total <= 0) return
        val value = ((done.toFloat() / total.toFloat()) * 1000f).toInt().coerceIn(0, 1000)
        var changed = false
        var finished = false
        var newWeight = false
        synchronized(this) {
            if (total > stepWeights[step]) {
                stepWeights[step] = total
                changed = true
                newWeight = true
            }
            if (value > stepMillis[step] || value >= 1000) {
                stepMillis[step] = value
                label = text
                changed = true
                finished = value >= 1000
            }
        }
        // A newly known site total changes the scale, so show it at once.
        if (changed) emit(force = finished || newWeight)
    }

    /** Marks one source step as finished. */
    fun complete(step: Int, text: String) {
        if (step !in stepMillis.indices) return
        synchronized(this) {
            stepMillis[step] = 1000
            label = text
        }
        emit(force = true)
    }

    private fun emit(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastEmitAt < 120L) return
        lastEmitAt = now
        val doneMillis: Int
        val totalMillis: Int
        val text: String
        synchronized(this) {
            doneMillis = stepMillis.indices.sumOf { stepMillis[it] * stepWeights[it] }
            totalMillis = stepWeights.sum() * 1000
            text = label
        }
        onUpdate(
            initialReport.copy(
                progressDone = doneMillis,
                progressTotal = totalMillis,
                progressLabel = text
            )
        )
    }
}

object OsintPilotEngine {

    fun detectTargetType(input: String): PilotTargetType {
        val trimmed = input.trim()
        if (trimmed.contains("@") && trimmed.contains(".")) return PilotTargetType.EMAIL
        val digitCount = trimmed.count { it.isDigit() }
        if (digitCount >= 7 && (trimmed.startsWith("+") || trimmed.startsWith("0") || digitCount > trimmed.length / 2)) {
            return PilotTargetType.PHONE
        }
        if (trimmed.contains(" ") && !trimmed.startsWith("@")) {
            return PilotTargetType.NAME
        }
        return PilotTargetType.USERNAME
    }

    suspend fun investigate(
        query: String,
        explicitType: PilotTargetType = PilotTargetType.AUTO,
        context: PilotContext = PilotContext(),
        onUpdate: (PilotInvestigationReport) -> Unit
    ): PilotInvestigationReport = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val detected = if (explicitType == PilotTargetType.AUTO) detectTargetType(cleanQuery) else explicitType
        val investigationId = UUID.randomUUID().toString().take(8).uppercase(Locale.US)
        val startedAt = System.currentTimeMillis()

        val initialAgents = listOf(
            PilotAgentStatus("agent_id", "Identity Resolution Agent", "Who is this, really?", "Analyzing core identity markers & aliases…", isRunning = true),
            PilotAgentStatus("agent_footprint", "Digital Footprint Agent", "Where are they active?", "Probing accounts & platform registrations…", isRunning = true),
            PilotAgentStatus("agent_breach", "Breach Intelligence Agent", "What has already leaked?", "Querying breach catalogues & credential leaks…", isRunning = true),
            PilotAgentStatus("agent_records", "Public Records Agent", "What do the public records say?", "Scanning comments, reviews, registries & DNS…", isRunning = true),
            PilotAgentStatus("agent_telecom", "Telecom & Telemetry Agent", "Where can they be reached?", "Mapping address history, network carrier & telemetry…", isRunning = true),
            PilotAgentStatus("agent_media", "Media & Visual Agent", "What do they look like?", "Recovering profile avatars, photos & visual presence…", isRunning = true)
        )

        val currentReport = PilotInvestigationReport(
            investigationId = investigationId,
            target = cleanQuery,
            detectedType = detected,
            startedAt = startedAt,
            isRunning = true,
            agentStatuses = initialAgents
        )
        onUpdate(currentReport)

        val rawReport = when (detected) {
            PilotTargetType.PHONE -> investigatePhone(cleanQuery, context, currentReport, onUpdate)
            PilotTargetType.EMAIL -> investigateEmail(cleanQuery, context, currentReport, onUpdate)
            PilotTargetType.USERNAME -> investigateUsername(cleanQuery, context, currentReport, onUpdate)
            PilotTargetType.NAME -> investigateName(cleanQuery, context, currentReport, onUpdate)
            PilotTargetType.AUTO -> investigatePhone(cleanQuery, context, currentReport, onUpdate)
        }

        val aiEnrichedReport = OsintAiSynthesizer.enrichReportWithAi(rawReport)
        onUpdate(aiEnrichedReport)
        aiEnrichedReport
    }

    private suspend fun investigatePhone(
        phone: String,
        context: PilotContext,
        initialReport: PilotInvestigationReport,
        onUpdate: (PilotInvestigationReport) -> Unit
    ): PilotInvestigationReport = coroutineScope {
        val normalized = PhoneNumberUtils.normalize(phone)
        val localFormat = if (normalized.startsWith("+44")) "0" + normalized.removePrefix("+44") else normalized
        val formats = PhoneNumberUtils.getFormattedFormats(normalized, localFormat)
        val e164 = formats.e164

        val findings = mutableListOf<SourcedFinding>()
        val photos = mutableListOf<PilotMediaPhoto>()
        val accounts = mutableListOf<PhoneAccountHit>()
        val names = mutableListOf<AttributedValue>()
        val aliases = mutableListOf<AttributedValue>()
        val discoveredEmails = mutableListOf<String>()
        val locations = mutableListOf<AttributedValue>()
        val publicRecords = mutableListOf<AttributedValue>()
        val breaches = mutableListOf<BreachDetail>()

        val progress = PilotRunProgress(initialReport, onUpdate, totalSteps = 5, initialLabel = "Checking number sources")

        val carrierHint = PhoneDirectoryScraper.lookupUkOriginalCarrier(localFormat)
        val areaHint = PhoneNumberUtils.getAreaInfo(normalized)
        val lineType = PhoneNumberUtils.getLineType(normalized)
        val facts = NumberFactsProvider.from(normalized)

        val footprintDef = async {
            withTimeoutOrNull(25_000L) {
                runCatchingCancellable { PhoneDirectoryScraper.scrapePhoneFootprint(normalized) }.getOrNull()
            }
        }
        val spamDef = async {
            withTimeoutOrNull(20_000L) {
                runCatchingCancellable { SpamScanner.lookup(normalized) }.getOrNull()
            }
        }
        val reputationDef = async {
            withTimeoutOrNull(20_000L) {
                runCatchingCancellable { PhoneReputation.lookup(normalized) }.getOrDefault(emptyList())
            }.orEmpty()
        }
        val builtInDef = async {
            withTimeoutOrNull(20_000L) {
                runCatchingCancellable { PhoneInfogaBuiltIn.run(normalized) }.getOrNull()
            }
        }
        val unifiedDef = async {
            withTimeoutOrNull(35_000L) {
                val prefetchedSpam = spamDef.await()
                val prefetchedReputation = reputationDef.await()
                runCatchingCancellable {
                    PhoneReputationAndOsintEngine.analyzePhoneNumber(
                        normalized,
                        prefetchedSpam = prefetchedSpam,
                        prefetchedReputation = prefetchedReputation
                    )
                }.getOrNull()
            }
        }

        val spamReport = spamDef.await()
        progress.complete(1, "Caller report source answered")
        val reputationReports = reputationDef.await()
        progress.complete(2, "Reputation sources answered")
        val unified = unifiedDef.await()
        progress.complete(4, "Unified phone intelligence answered")
        val verdict = RiskAssessor.assess(facts, spam = spamReport, reputation = reputationReports, userStatus = null, stillChecking = false)

        carrierHint?.let {
            findings += SourcedFinding(category = "Telemetry", claim = "Telecom Carrier Allocation: $it", sourceName = "Ofcom UK Allocation Plan", confidence = ConfidenceLevel.HIGH)
        }
        areaHint?.let {
            findings += SourcedFinding(category = "Location", claim = "Numbering Geography: $it", sourceName = "Telecom Routing Exchange", confidence = ConfidenceLevel.HIGH)
            locations += AttributedValue(it, "Area Code Exchange")
        }
        findings += SourcedFinding(category = "Telemetry", claim = "Line Classification: $lineType (${verdict.headline})", sourceName = "Numbering Assessment", confidence = ConfidenceLevel.HIGH)

        spamReport?.let { sp ->
            if (sp.score != null) {
                publicRecords += AttributedValue("Tellows Score ${sp.scoreLabel} (${sp.riskLabel}) • ${sp.searches ?: 0} searches", sp.source)
                findings += SourcedFinding(category = "Public Record", claim = "Tellows Score ${sp.scoreLabel} (${sp.riskLabel})", sourceName = sp.source, confidence = ConfidenceLevel.HIGH)
            }
            sp.callerName?.let { cn ->
                names += AttributedValue(cn, sp.source)
                findings += SourcedFinding(category = "Identity", claim = "Reported Caller Name: $cn", sourceName = sp.source, confidence = ConfidenceLevel.HIGH)
            }
            sp.location?.let { loc ->
                locations += AttributedValue(loc, sp.source)
            }
        }

        val builtIn = builtInDef.await()
        progress.complete(3, "PhoneInfoga answered")
        builtIn?.scans?.firstOrNull { it.scanner == "ovh" }?.let { ovh ->
            ovh.message?.let { msg ->
                findings += SourcedFinding(category = "Telemetry", claim = msg, sourceName = "OVH Telecom API", confidence = ConfidenceLevel.HIGH)
            }
        }

        val messaging = mutableListOf<MessagingAppLinkage>()
        val fastApi = unified?.fastApiResult
        unified?.let { u ->
            messaging.addAll(u.messagingApps)

            u.reputation.communityCallerNames.forEach { names += it }
            u.reputation.userComments.forEach { c ->
                publicRecords += AttributedValue("${c.source}: ${c.comment}", c.source)
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "${c.source} (${c.authorOrCategory}): ${c.comment}",
                    sourceName = c.source,
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
            if (u.reputation.totalUserReports > 0 || u.reputation.severity != SpamSeverity.NEUTRAL) {
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = "Caller reputation: ${u.reputation.severity.label} • ${u.reputation.totalUserReports} report(s) • ${u.reputation.totalLookups} lookup(s)",
                    sourceName = "tellows & regional caller databases",
                    confidence = ConfidenceLevel.HIGH
                )
            }
            findings += SourcedFinding(
                category = "Telemetry",
                claim = "Composite risk score: ${u.riskScore}/100 (grade ${u.riskGrade})",
                sourceName = "Phone Threat Engine",
                confidence = ConfidenceLevel.MEDIUM
            )

            u.webPages.forEach { page ->
                publicRecords += AttributedValue("${page.title} — ${page.snippet.take(140)}", page.url)
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "${page.title}: ${page.snippet.take(140)}",
                    sourceName = page.source,
                    sourceUrl = page.url,
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
            u.corporateFilings.forEach { filing ->
                publicRecords += AttributedValue("[${filing.category}] ${filing.title} — ${filing.detail}", filing.url)
                filing.addressOrLocation?.let { locations += AttributedValue(it, filing.category) }
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "${filing.title}: ${filing.detail}",
                    sourceName = filing.category,
                    sourceUrl = filing.url,
                    confidence = ConfidenceLevel.HIGH
                )
            }
            u.discoveredNames.forEach { n ->
                names += n
                findings += SourcedFinding(category = "Identity", claim = "Discovered Name: ${n.value}", sourceName = n.source, confidence = ConfidenceLevel.MEDIUM)
            }
            u.discoveredEmails.forEach { em ->
                discoveredEmails += em.value
                findings += SourcedFinding(category = "Identity", claim = "Linked Email: ${em.value}", sourceName = em.source, confidence = ConfidenceLevel.MEDIUM)
            }
            u.discoveredAddresses.forEach { addr ->
                locations += addr
                findings += SourcedFinding(category = "Location", claim = "Discovered Location: ${addr.value}", sourceName = addr.source, confidence = ConfidenceLevel.MEDIUM)
            }
            u.discoveredSocials.forEach { social ->
                aliases += AttributedValue("@${social.handle}", social.platform)
                accounts += PhoneAccountHit(social.platform, "Public Profile", "Handle: @${social.handle}", social.url, confirmed = true)
                findings += SourcedFinding(
                    category = "Registration",
                    claim = "Public ${social.platform} Profile: @${social.handle}",
                    sourceName = social.platform,
                    sourceUrl = social.url,
                    confidence = ConfidenceLevel.HIGH
                )
            }
            u.maskedPivotReport.unmaskedCandidates.filter { it.confidenceScore >= 80 }.forEach { cand ->
                discoveredEmails += cand.resolvedEmail
                findings += SourcedFinding(
                    category = "Identity",
                    claim = "Unmasked Email: ${cand.resolvedEmail} (from ${cand.maskedHint}, ${cand.confidenceScore}% match)",
                    sourceName = "Masked Email Pivot",
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
            u.aiSummary?.takeIf { it.isNotBlank() }?.let { ai ->
                publicRecords += AttributedValue("Workstation AI Synthesis [${u.aiRiskLevel ?: "INFO"}]: ${ai.take(400)}", "Workstation FastAPI Bridge")
                findings += SourcedFinding(
                    category = "AI Synthesis",
                    claim = "[${u.aiRiskLevel ?: "INFO"}] ${ai.take(400)}",
                    sourceName = "Workstation FastAPI Bridge",
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
            u.fastApiResult?.let { fa ->
                if (fa.breachChecked) {
                    fa.breaches.forEach { bName ->
                        breaches += BreachDetail(
                            name = bName,
                            description = "Breach exposure reported by the workstation bridge for $e164",
                            dataClasses = listOf("Phone-linked breach record"),
                            verified = true
                        )
                        findings += SourcedFinding(category = "Breach", claim = "Breach exposure: $bName", sourceName = "Workstation FastAPI Bridge", confidence = ConfidenceLevel.HIGH)
                    }
                    if (fa.breaches.isEmpty() && fa.breachCount > 0) {
                        findings += SourcedFinding(category = "Breach", claim = "Breach check reported ${fa.breachCount} exposure(s)", sourceName = "Workstation FastAPI Bridge", confidence = ConfidenceLevel.HIGH)
                    }
                }
                if (fa.hlrChecked) {
                    val hlr = "HLR: ${fa.hlrLiveStatus ?: "Unknown"} • Network: ${fa.hlrCurrentNetwork ?: "N/A"} • Ported: ${if (fa.hlrIsPorted) "Yes" else "No"} • Roaming: ${if (fa.hlrIsRoaming) "Yes" else "No"}"
                    findings += SourcedFinding(category = "Telemetry", claim = hlr, sourceName = "Workstation FastAPI Bridge (HLR)", confidence = ConfidenceLevel.HIGH)
                }
                fa.tcName?.let { names += AttributedValue(it, "Truecaller Address Book") }
                fa.tcEmail?.let { discoveredEmails += it }
                fa.tcCity?.let { locations += AttributedValue(it, "Truecaller Location") }
                fa.tcCarrier?.let { findings += SourcedFinding(category = "Telemetry", claim = "Truecaller carrier: $it", sourceName = "Truecaller", confidence = ConfidenceLevel.MEDIUM) }
                fa.tcSpamScore?.let { score ->
                    findings += SourcedFinding(
                        category = "Telemetry",
                        claim = "Truecaller spam score: $score" + (fa.tcSpamType?.let { " ($it)" } ?: ""),
                        sourceName = "Truecaller",
                        confidence = ConfidenceLevel.MEDIUM
                    )
                }
            }
            u.ofcomLive?.let { block ->
                val detail = buildString {
                    append("Ofcom block ${block.block}: ${block.status}")
                    block.provider?.let { append(" • holder $it") }
                    block.allocationDate?.let { append(" • allocated $it") }
                }
                publicRecords += AttributedValue(detail, "Ofcom Numbering Data")
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = detail,
                    sourceName = "Ofcom Numbering Data",
                    sourceUrl = block.sourceUrl.takeIf { it.isNotBlank() },
                    confidence = ConfidenceLevel.HIGH
                )
            }
            u.usComplaints?.takeIf { it.checked }?.let { c ->
                if (c.ftcTotal > 0) {
                    val detail = buildString {
                        append("FTC Do Not Call complaints: ${c.ftcTotal}")
                        if (c.ftcRobocalls > 0) append(" (${c.ftcRobocalls} robocall)")
                        if (c.ftcStatesReporting > 0) append(" • ${c.ftcStatesReporting} states reporting")
                        c.ftcFirstSeen?.let { append(" • first $it") }
                        c.ftcLastSeen?.let { append(" • latest $it") }
                        val top = c.ftcTopSubjects.take(3).joinToString(", ") { "${it.label} (${it.count})" }
                        if (top.isNotBlank()) append(" • top: $top")
                    }
                    publicRecords += AttributedValue(detail, "FTC Do Not Call (via USACallerLookup)")
                    findings += SourcedFinding(
                        category = "Public Record",
                        claim = detail,
                        sourceName = "FTC Do Not Call complaints",
                        sourceUrl = "https://www.donotcall.gov/",
                        confidence = ConfidenceLevel.MEDIUM
                    )
                }
                if (c.fccTotal > 0) {
                    val detail = buildString {
                        append("FCC unwanted-call complaints: ${c.fccTotal}")
                        c.fccFirstSeen?.let { append(" • first $it") }
                        c.fccLastSeen?.let { append(" • latest $it") }
                        val top = c.fccTopIssues.take(3).joinToString(", ") { "${it.label} (${it.count})" }
                        if (top.isNotBlank()) append(" • top: $top")
                    }
                    publicRecords += AttributedValue(detail, "FCC Consumer Complaints")
                    findings += SourcedFinding(
                        category = "Public Record",
                        claim = detail,
                        sourceName = "FCC Consumer Complaints",
                        sourceUrl = "https://opendata.fcc.gov/resource/vakf-fz8e.json",
                        confidence = ConfidenceLevel.MEDIUM
                    )
                }
            }
            u.whoCalls?.let { wc ->
                val detail = buildString {
                    append("whocalls.app: ${wc.verdictLabel ?: "Answered"}")
                    wc.numberType?.let { append(" • type $it") }
                    (wc.region ?: wc.country)?.let { append(" • $it") }
                    append(" • ${wc.reviews} review(s)")
                    if (wc.reports30d > 0) append(" • ${wc.reports30d} in the last 30 days")
                    wc.trustScore?.let { append(" • trust score $it") }
                }
                publicRecords += AttributedValue(detail, "whocalls.app")
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = detail,
                    sourceName = "whocalls.app",
                    sourceUrl = wc.profileUrl,
                    confidence = ConfidenceLevel.MEDIUM
                )
                if (wc.summary.isNotBlank()) {
                    findings += SourcedFinding(
                        category = "Telemetry",
                        claim = "whocalls.app summary: ${wc.summary.take(240)}",
                        sourceName = "whocalls.app (unverified community data)",
                        sourceUrl = wc.profileUrl,
                        confidence = ConfidenceLevel.LOW
                    )
                }
                wc.license?.takeIf { it.isNotBlank() }?.let { note ->
                    findings += SourcedFinding(
                        category = "Telemetry",
                        claim = "whocalls.app licence: ${note.take(200)}",
                        sourceName = "whocalls.app licence",
                        sourceUrl = wc.profileUrl,
                        confidence = ConfidenceLevel.LOW
                    )
                }
            }
            u.shadyCall?.let { sc ->
                val detail = buildString {
                    append("ShadyCall: ${sc.verdictLabel ?: "Answered"}")
                    sc.score?.let { append(" • score $it") }
                    sc.typeLabel?.let { append(" • $it") }
                    sc.location?.let { append(" • $it") }
                    append(" • ${sc.reports} report(s), ${sc.complaints} complaint(s)")
                    if (sc.ftcComplaints > 0 || sc.fccComplaints > 0) append(" • FTC ${sc.ftcComplaints} / FCC ${sc.fccComplaints}")
                    sc.topSubject?.let { append(" • top subject: ${it.take(80)}") }
                }
                publicRecords += AttributedValue(detail, "ShadyCall")
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = detail,
                    sourceName = "ShadyCall",
                    sourceUrl = sc.url,
                    confidence = ConfidenceLevel.MEDIUM
                )
                sc.attribution?.takeIf { it.isNotBlank() }?.let { note ->
                    findings += SourcedFinding(
                        category = "Telemetry",
                        claim = "ShadyCall note: ${note.take(220)}",
                        sourceName = "ShadyCall attribution",
                        sourceUrl = sc.url,
                        confidence = ConfidenceLevel.LOW
                    )
                }
            }
            u.nanpaArea?.let { n ->
                val detail = "NANPA area code ${n.npa}: ${n.summaryLabel()}" +
                    (n.assignmentDate?.let { " • assigned $it" } ?: "") +
                    (n.overlay?.takeIf { it.isNotBlank() }?.let { " • overlay $it" } ?: "")
                publicRecords += AttributedValue(detail, "NANPA Numbering Data")
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = detail,
                    sourceName = "NANPA Numbering Data",
                    sourceUrl = NanpaNumberingData.SOURCE_URL,
                    confidence = ConfidenceLevel.HIGH
                )
            }
        }
        mergeWorkstationMessaging(
            fastApi = fastApi,
            e164 = e164,
            messaging = messaging,
            accounts = accounts,
            names = names,
            aliases = aliases,
            findings = findings
        )

        val footprint = footprintDef.await()
        progress.complete(0, "Directory and web scrape answered")
        footprint?.let { fp ->
            accounts.addAll(fp.accountRegistrations)
            fp.accountRegistrations.forEach { hit ->
                findings += SourcedFinding(
                    category = "Registration",
                    claim = "${hit.platform}: ${hit.detail}",
                    sourceName = hit.platform,
                    sourceUrl = hit.url,
                    confidence = if (hit.confirmed) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM
                )
            }

            names.addAll(fp.discoveredNames)
            locations.addAll(fp.discoveredLocations)
            aliases.addAll(fp.discoveredHandles)
            discoveredEmails.addAll(fp.discoveredEmails.map { it.value })

            fp.discoveredNames.forEach {
                findings += SourcedFinding(category = "Identity", claim = "Discovered Name: ${it.value}", sourceName = it.source, confidence = ConfidenceLevel.HIGH)
            }
            fp.discoveredHandles.forEach {
                accounts += PhoneAccountHit(it.source, "Discovered Social Link", it.value, it.value.takeIf { u -> u.startsWith("http") }, confirmed = true)
                findings += SourcedFinding(category = "Registration", claim = "Discovered Social / Handle: ${it.value}", sourceName = it.source, sourceUrl = it.value.takeIf { u -> u.startsWith("http") }, confidence = ConfidenceLevel.HIGH)
            }
            fp.discoveredLocations.forEach {
                findings += SourcedFinding(category = "Location", claim = "Discovered Location: ${it.value}", sourceName = it.source, confidence = ConfidenceLevel.MEDIUM)
            }
            fp.businessMatches.forEach {
                publicRecords += it
                findings += SourcedFinding(category = "Public Record", claim = "OpenStreetMap Registered Entity: ${it.value}", sourceName = it.source, confidence = ConfidenceLevel.HIGH)
            }
            fp.directoryReports.forEach { dir ->
                val commentsSummary = if (dir.userComments.isNotEmpty()) " — \"${dir.userComments.first().take(120)}\"" else ""
                publicRecords += AttributedValue("${dir.source}: ${dir.verdictLabel ?: "Listed"} (${dir.reportCount ?: "${dir.userComments.size} comments"})$commentsSummary", dir.source)
                findings += SourcedFinding(category = "Public Record", claim = "${dir.source}: ${dir.callerName ?: dir.callerCategory ?: dir.verdictLabel ?: "Listed"}$commentsSummary", sourceName = dir.source, sourceUrl = dir.url, confidence = ConfidenceLevel.HIGH)
            }
            fp.crawledPages.forEach { page ->
                publicRecords += AttributedValue("${page.pageTitle}: \"…${page.contextSnippet.take(140)}…\"", page.url)
                findings += SourcedFinding(category = "Public Record", claim = "Web Page Mention (${page.pageTitle}): \"${page.contextSnippet.take(140)}\"", sourceName = hostOf(page.url), sourceUrl = page.url, confidence = ConfidenceLevel.HIGH)
            }
            fp.extraWebResults.take(15).forEach { web ->
                if (fp.crawledPages.none { it.url == web.url }) {
                    publicRecords += AttributedValue("${web.title} — ${web.snippet.take(140)}", web.url)
                    findings += SourcedFinding(category = "Public Record", claim = "${web.title}: ${web.snippet.take(140)}", sourceName = web.source, sourceUrl = web.url, confidence = ConfidenceLevel.MEDIUM)
                }
            }

            // Pivot on discovered email address if real (not masked)
            val topEmail = fp.discoveredEmails.map { it.value }.firstOrNull { !it.contains("*") }
            if (!topEmail.isNullOrBlank()) {
                findings += SourcedFinding(category = "Identity", claim = "Linked Email Address: $topEmail", sourceName = "Web / Directory Extraction", confidence = ConfidenceLevel.HIGH)
                val emailOutcome = runCatchingCancellable { EmailRegistrationScanner.scan(topEmail) }.getOrNull()
                emailOutcome?.registered?.forEach { reg ->
                    accounts += PhoneAccountHit(
                        platform = "${reg.site} (via $topEmail)",
                        status = "Registered response",
                        detail = reg.evidence,
                        url = reg.profileUrl,
                        confirmed = true
                    )
                    findings += SourcedFinding(category = "Registration", claim = "Active Account on ${reg.site} via $topEmail", sourceName = reg.site, sourceUrl = reg.profileUrl, confidence = ConfidenceLevel.HIGH)
                }
                val realBreachReport = runCatchingCancellable { EmailScanner.check(topEmail) }.getOrNull()
                if (realBreachReport != null) {
                    breaches.addAll(synthesizeBreachDetails(realBreachReport))
                }
            }

            val tgHit = fp.accountRegistrations.firstOrNull { it.platform.equals("Telegram", ignoreCase = true) && it.confirmed }
            if (tgHit?.url != null) {
                photos += PilotMediaPhoto(tgHit.url, "Telegram", "Telegram Profile Link & Avatar")
            }
        }

        reputationReports.filter { it.hasReports }.forEach { rep ->
            val sampleText = rep.samples.firstOrNull()?.let { " — \"$it\"" }.orEmpty()
            publicRecords += AttributedValue("${rep.source}: ${rep.reportCount} report(s)$sampleText", rep.url)
            findings += SourcedFinding(
                category = "Public Record",
                claim = "${rep.source}: ${rep.reportCount} community report(s)$sampleText",
                sourceName = rep.source,
                sourceUrl = rep.url,
                confidence = ConfidenceLevel.HIGH
            )
        }

        val dedupAccounts = deduplicateAccounts(accounts)
        val dedupBreaches = breaches.distinctBy { it.name.lowercase() }
        val finalStatuses = listOf(
            PilotAgentStatus("agent_id", "Identity Resolution Agent", "Who is this, really?", "Resolved names, handles and linked emails from directories, bridge & web pages", countBadge = "${names.size + aliases.size} identities", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = names.size + aliases.size + discoveredEmails.size),
            PilotAgentStatus("agent_footprint", "Digital Footprint Agent", "Where are they active?", "Probed directory registrations, messaging apps, Companies House, web pages & PhoneInfoga", countBadge = "${dedupAccounts.size} accounts", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupAccounts.size),
            PilotAgentStatus("agent_breach", "Breach Intelligence Agent", "What has already leaked?", if (dedupBreaches.isNotEmpty()) "Identified ${dedupBreaches.size} breach exposures via linked email or bridge" else "No linked email or bridge breach exposures detected", countBadge = "${dedupBreaches.size} breaches", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupBreaches.size),
            PilotAgentStatus("agent_records", "Public Records Agent", "What do the public records say?", "Analyzed caller directories, Companies House, open web pages & crawled pages", countBadge = "${publicRecords.size} records", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = publicRecords.size),
            PilotAgentStatus("agent_telecom", "Telecom & Telemetry Agent", "Where can they be reached?", "Carrier block, Ofcom allocation, OVH VoIP, HLR & area code mapped", countBadge = "${locations.distinctBy { it.value.lowercase() }.size} locations", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = locations.size + 2),
            PilotAgentStatus("agent_media", "Media & Visual Agent", "What do they look like?", if (photos.isNotEmpty()) "Recovered ${photos.size} visual profiles" else "No direct public avatar exposed", countBadge = "${photos.size} photos", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = photos.size)
        )

        val dedupFindings = findings.distinctBy { "${it.category}|${it.claim}|${it.sourceName}|${it.sourceUrl}" }
        val finalReport = initialReport.copy(
            finishedAt = System.currentTimeMillis(),
            isRunning = false,
            agentStatuses = finalStatuses,
            resolvedNames = names.distinctBy { it.value.lowercase() },
            resolvedAliases = aliases.distinctBy { it.value.lowercase() },
            linkedEmails = discoveredEmails.distinct(),
            linkedPhones = listOf(e164, localFormat).distinct(),
            linkedAccounts = dedupAccounts,
            breachRecords = dedupBreaches,
            totalBreachCount = dedupBreaches.size,
            publicRecords = publicRecords.distinctBy { it.value.lowercase() },
            locations = locations.distinctBy { it.value.lowercase() },
            telecomCarrier = carrierHint,
            telecomLineType = lineType,
            riskVerdict = verdict,
            recoveredPhotos = photos.distinctBy { it.url },
            messagingApps = messaging.distinctBy { it.platform.lowercase() },
            telegramPhotoBase64 = fastApi?.tgPhotoBase64,
            findings = dedupFindings,
            rawMarkdownReport = buildMarkdown(initialReport.investigationId, phone, "PHONE", finalStatuses, dedupFindings, messaging)
        )
        onUpdate(finalReport)
        finalReport
    }

    private suspend fun investigateEmail(
        email: String,
        context: PilotContext,
        initialReport: PilotInvestigationReport,
        onUpdate: (PilotInvestigationReport) -> Unit
    ): PilotInvestigationReport = coroutineScope {
        val cleanEmail = email.trim().lowercase()
        val localPart = cleanEmail.substringBefore('@')
        val domain = cleanEmail.substringAfter('@')

        val findings = mutableListOf<SourcedFinding>()
        val photos = mutableListOf<PilotMediaPhoto>()
        val accounts = mutableListOf<PhoneAccountHit>()
        val names = mutableListOf<AttributedValue>()
        val aliases = mutableListOf<AttributedValue>()
        val locations = mutableListOf<AttributedValue>()
        val publicRecords = mutableListOf<AttributedValue>()
        val breaches = mutableListOf<BreachDetail>()
        val phones = mutableListOf<String>()
        val discoveredEmails = mutableListOf(cleanEmail)

        val progress = PilotRunProgress(initialReport, onUpdate, totalSteps = 13, initialLabel = "Checking email sources")

        context.locationHint?.let {
            locations += AttributedValue(it, "User Context Hint")
        }
        context.knownAliases.forEach {
            aliases += AttributedValue("@$it", "User Context Hint")
        }

        // 1. Deep Multi-source Email Attribution
        val attrDef = async {
            runCatchingCancellable { EmailAttributionEngine.analyze(cleanEmail) }.getOrNull()
        }

        // 2. Real-time Breach & Infostealer Database Queries (XposedOrNot, HudsonRock, COMB, Pastebin)
        val breachDef = async {
            runCatchingCancellable { EmailScanner.check(cleanEmail) }.getOrNull()
        }

        // 3. Identity Enrichment (Keybase, Ubuntu PGP, Wayback Machine)
        val enrichDef = async {
            runCatchingCancellable { IdentityEnricher.enrich(cleanEmail, isEmail = true) }.getOrNull()
        }

        // 4. Direct Email Registrations (Curated + Blackbird + optional Python Holehe)
        val regDef = async {
            val native = runCatchingCancellable {
                EmailRegistrationScanner.scan(cleanEmail) { checked, total ->
                    progress.part(3, checked, total, "Registration sites checked: $checked of $total")
                }
            }.getOrNull()
            val holehe = context.appContext?.let { app ->
                runCatchingCancellable { PythonOsintBridge.scanEmailHolehePython(app, cleanEmail) }.getOrNull()
            }
            val combined = buildList {
                native?.registered?.let { addAll(it) }
                holehe?.registered?.let { addAll(it) }
            }.distinctBy { "${it.site.lowercase()}|${it.verificationStatus}" }
            combined
        }

        // 5. Handle-to-Username Scan across 300+ sites (WhatsMyName, Sherlock, Maigret, SocialAnalyzer, Blackbird, PublicProfileApis)
        val handleScanDef = async {
            if (localPart.length >= 4) {
                val ktScan = runCatchingCancellable {
                    UsernameScanner.scanWithVariants(
                        localPart,
                        limit = UsernameScanner.STANDARD_LIMIT,
                        onProgress = { checked, total ->
                            progress.part(4, checked, total, "Profile sites checked: $checked of $total")
                        }
                    ).confirmed
                }.getOrDefault(emptyList())
                val pyScan = context.appContext?.let { app ->
                    runCatchingCancellable {
                        PythonOsintBridge.scanUsername(app, localPart, PythonToolMode.ALL_PYTHON, UsernameScanner.STANDARD_LIMIT).confirmed
                    }.getOrDefault(emptyList())
                }.orEmpty()
                val apiScan = runCatchingCancellable { PublicProfileApis.lookup(localPart) }.getOrDefault(emptyList())
                (ktScan + pyScan + apiScan)
                    .map { hit -> hit.copy(profileUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)) }
                    .distinctBy { it.profileUrl.lowercase().trimEnd('/') }
            } else emptyList()
        }

        // 6. Email Domain Quality + Network OSINT
        val emailDomainDef = async {
            runCatchingCancellable { EmailDomainScanner.check(cleanEmail) }.getOrNull()
        }
        val domainDef = async {
            runCatchingCancellable { DomainNetworkOsint.scan(domain) }.getOrNull()
        }

        // 7. Gravatar visual recovery
        val md5Email = md5(cleanEmail)
        val gravatarUrl = "https://www.gravatar.com/avatar/$md5Email?s=400&d=404"
        val gravatarCheck = async {
            val resp = ScanHttp.get(gravatarUrl, timeoutMs = 6_000)
            if (resp.code == 200) {
                PilotMediaPhoto(gravatarUrl, "Gravatar", "Public Gravatar Profile Image")
            } else null
        }

        val socialMediaDef = async {
            val att = attrDef.await()
            val discoveredNames = att?.namesFound?.map { it.value }?.distinct().orEmpty()
            val discoveredHandles = att?.usernamesFound?.map { it.value.removePrefix("@") }?.distinct().orEmpty()
            runCatchingCancellable {
                SocialMediaEmailScraper.scanForEmail(
                    email = cleanEmail,
                    exactHandles = listOf(localPart) + discoveredHandles,
                    fullNames = discoveredNames,
                    locationHint = context.locationHint
                )
            }.getOrDefault(emptyList())
        }

        // Await Attribution + Handle Hits
        val attribution = attrDef.await()
        progress.complete(0, "Email attribution answered")
        val handleUsernameHits = handleScanDef.await()
        progress.complete(4, "Profile sites answered")

        // Public name registries run once a plausible real name is known.
        val earlyRegistryName = attribution?.namesFound
            ?.map { it.value }
            ?.firstOrNull {
                OsintProfileValidator.isPlausibleRealPersonName(it, localPart, allowHandleSpelling = true)
            }
        var registriesDef: Deferred<RegistrySearchReport?>? = if (earlyRegistryName != null) {
            async { searchNameRegistries(earlyRegistryName) }
        } else null

        // 8. Run DeepProfileScraper across the handle + discovered usernames + confirmed handle hits!
        val allHandlesToEnrich = buildList {
            if (localPart.length >= 4) add(localPart)
            context.knownAliases.forEach { if (it.length >= 4) add(it) }
            attribution?.usernamesFound?.forEach {
                val cleanH = it.value.removePrefix("@").trim()
                if (cleanH.length >= 4 && !cleanH.contains(' ')) add(cleanH)
            }
        }.distinctBy { it.lowercase() }.take(5)

        // Run Free Public Records, Breach PII/Password Patterns, Alias Correlation & Address Timeline in parallel
        val deepRecordsDef = async {
            runCatchingCancellable {
                FreePublicRecordsAndBreachIntel.enrichTarget(
                    email = cleanEmail,
                    username = localPart,
                    fullName = attribution?.namesFound?.firstOrNull()?.value,
                    discoveredHandles = allHandlesToEnrich,
                    existingLocations = attribution?.locationsFound.orEmpty(),
                    existingTimeline = attribution?.timeline.orEmpty()
                )
            }.getOrNull()
        }

        val deepDossiersDef = async {
            allHandlesToEnrich.mapIndexed { index, h ->
                async {
                    val hitsForHandle = if (index == 0) handleUsernameHits else emptyList()
                    runCatchingCancellable { DeepProfileScraper.scrapeUsernameDossier(h, hitsForHandle) }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten().distinctBy { "${it.platform.lowercase()}|${it.profileUrl.lowercase().trimEnd('/')}" }
        }

        // 9. Google & Web Comment Scraper (using all discovered names, handles, and locations)
        val commentsDef = async {
            val discoveredNames = attribution?.namesFound?.map { it.value }?.distinct().orEmpty()
            val discoveredLocations = (attribution?.locationsFound?.map { it.value }.orEmpty() + listOfNotNull(context.locationHint)).distinct()
            runCatchingCancellable {
                GoogleCommentScraper.scrapeForEmail(
                    email = cleanEmail,
                    knownDisplayNames = discoveredNames,
                    knownHandles = allHandlesToEnrich,
                    knownLocations = discoveredLocations
                )
            }.getOrNull()
        }

        val facebookDef = async {
            val localPart = cleanEmail.substringBefore('@')
            val discoveredHandles = attribution?.usernamesFound?.map { it.value.removePrefix("@") }?.distinct().orEmpty()
            val primaryHandle = discoveredHandles.firstOrNull() ?: localPart
            runCatchingCancellable {
                OpenWebOsintScraper.scrapeFacebookFootprint(cleanEmail, primaryHandle)
            }.getOrDefault(emptyList())
        }

        val deepPublicRecords = deepRecordsDef.await()
        progress.complete(12, "Public records answered")
        deepPublicRecords?.let { records ->
            // 1. Add Exposed PII & Password Storage Patterns to Breach Agent
            if (records.piiSummary.exposedFields.isNotEmpty()) {
                val piiClaim = "Exposed PII Classes across breaches: ${records.piiSummary.exposedFields.joinToString(", ")}"
                publicRecords += AttributedValue(piiClaim, "LeakCheck & XposedOrNot")
                findings += SourcedFinding(category = "Breach", claim = piiClaim, sourceName = "Breach PII Analytics", confidence = ConfidenceLevel.HIGH)
            }
            records.piiSummary.passwordPatterns.forEach { pattern ->
                findings += SourcedFinding(category = "Breach", claim = "Password Storage Pattern: $pattern", sourceName = "XposedOrNot Metrics", confidence = ConfidenceLevel.HIGH)
            }
            records.piiSummary.stealerUsernameHits.forEach { sh ->
                findings += SourcedFinding(category = "Breach", claim = sh, sourceName = "HudsonRock Username Cavalier", confidence = ConfidenceLevel.HIGH)
            }

            // 2. Add Corporate Registries, Court Filings, Official Gazette & Postcode Records
            records.filings.forEach { filing ->
                publicRecords += AttributedValue("[${filing.category}] ${filing.title} — ${filing.detail}", filing.url)
                filing.addressOrLocation?.let { addr ->
                    locations += AttributedValue(addr, filing.category)
                }
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "${filing.title}: ${filing.detail}",
                    sourceName = filing.category,
                    sourceUrl = filing.url,
                    confidence = ConfidenceLevel.HIGH
                )
            }

            // 3. Add Alias Correlations & Associates
            records.aliasCorrelations.forEach { corr ->
                findings += SourcedFinding(
                    category = "Identity",
                    claim = "Alias Correlation (@${corr.handleA} ↔ @${corr.handleB}): ${corr.reason} (${corr.confidenceScore}% match)",
                    sourceName = "Alias Graph Engine",
                    confidence = ConfidenceLevel.HIGH
                )
            }
            records.associates.forEach { assoc ->
                names += assoc
                findings += SourcedFinding(category = "Identity", claim = "Associated Officer / Entity: ${assoc.value}", sourceName = assoc.source, confidence = ConfidenceLevel.MEDIUM)
            }
        }

        // Process Attribution
        attribution?.let { att ->
            names.addAll(att.namesFound)
            att.namesFound.forEach {
                findings += SourcedFinding(category = "Identity", claim = "Discovered Name: ${it.value}", sourceName = it.source, confidence = ConfidenceLevel.HIGH)
            }
            aliases.addAll(att.usernamesFound)
            att.usernamesFound.forEach {
                findings += SourcedFinding(category = "Identity", claim = "Associated Username: ${it.value}", sourceName = it.source, confidence = ConfidenceLevel.HIGH)
            }
            att.profileLinks.forEach { link ->
                val cleanUrl = OsintDatasets.cleanProfileUrl(link.platform, link.url)
                accounts += PhoneAccountHit(link.platform, "Public Profile", "Handle: ${link.handle}", cleanUrl, confirmed = true)
                findings += SourcedFinding(category = "Registration", claim = "Public ${link.platform} Profile: ${link.handle}", sourceName = link.platform, sourceUrl = cleanUrl, confidence = ConfidenceLevel.HIGH)
            }
            locations.addAll(att.locationsFound)
            att.locationsFound.forEach { loc ->
                findings += SourcedFinding(category = "Location", claim = "Location / Telemetry: ${loc.value}", sourceName = loc.source, confidence = ConfidenceLevel.HIGH)
            }
            phones.addAll(att.phonesFound.map { it.value })
            att.phonesFound.forEach { p ->
                findings += SourcedFinding(category = "Identity", claim = "Discovered Recovery / Contact Phone: ${p.value}", sourceName = p.source, confidence = ConfidenceLevel.HIGH)
            }
            att.avatarUrls.forEach { av ->
                photos += PilotMediaPhoto(av, "Profile Photo", "Public Profile Picture")
                findings += SourcedFinding(category = "Media", claim = "Profile Photo Recovered", sourceName = "Public Avatar", sourceUrl = av, confidence = ConfidenceLevel.HIGH)
            }
            att.stealerProfile?.let { st ->
                val stealerClaim = buildString {
                    append("Infostealer capture on ${st.operatingSystem ?: "Windows"}")
                    st.computerUsername?.let { append(" • Machine User: \"$it\"") }
                    st.maskedIp?.let { append(" • Masked IP: $it") }
                    st.dateCompromised?.let { append(" • Compromised: $it") }
                    if (st.antiviruses.isNotEmpty()) append(" • AV: ${st.antiviruses.joinToString(", ")}")
                }
                publicRecords += AttributedValue(stealerClaim, "HudsonRock Cavalier")
                findings += SourcedFinding(category = "Breach", claim = stealerClaim, sourceName = "HudsonRock Infostealer Logs", confidence = ConfidenceLevel.HIGH)
            }
        }

        // Process Direct Email Registrations (Curated + Blackbird + Holehe)
        val registrations = regDef.await()
        progress.complete(3, "Registration sites answered")
        registrations.forEach { hit ->
            val cleanUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)
            if (OsintDatasets.isBlockedOrAdultSite(hit.site, cleanUrl)) return@forEach
            val isConfirmed = hit.verificationStatus == "Registered response"
            accounts += PhoneAccountHit(
                platform = hit.site,
                status = hit.verificationStatus,
                detail = "${hit.source} • ${hit.evidence}",
                url = cleanUrl,
                confirmed = isConfirmed
            )
            // Extract any Holehe recovery phone from evidence
            if ("Recovery phone: " in hit.evidence) {
                val rPhone = hit.evidence.substringAfter("Recovery phone: ").substringBefore(" |").substringBefore(" •").trim()
                if (rPhone.isNotBlank()) phones += rPhone
            }
            findings += SourcedFinding(
                category = "Registration",
                claim = "${hit.site} (${hit.verificationStatus}): ${hit.evidence}",
                sourceName = "${hit.site} (${hit.source})",
                sourceUrl = cleanUrl,
                confidence = if (isConfirmed) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM
            )
        }

        // Process 300+ Site Username Handle Correlations
        val validatedHandleHits = handleUsernameHits.filter { hit ->
            val cleanUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)
            val handle = hit.queriedName.ifBlank { localPart }
            hit.verificationStatus == "Matched" &&
            OsintProfileValidator.hasValidProfilePath(cleanUrl) &&
            !OsintDatasets.isBlockedOrAdultSite(hit.site, cleanUrl, hit.category) &&
            OsintProfileValidator.isValidPlatformUsername(hit.site, handle, cleanUrl) &&
            !OsintProfileValidator.isBoilerplateOrMismatchedDossier(
                siteOrTitle = hit.site,
                handle = handle,
                scrapedName = null,
                scrapedBio = null,
                details = hit.evidence
            )
        }
        validatedHandleHits.forEach { hit ->
            val cleanUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)
            val isConfirmed = hit.verificationStatus == "Matched"
            accounts += PhoneAccountHit(
                platform = "${hit.site} (@${hit.queriedName.ifBlank { localPart }})",
                status = hit.verificationStatus,
                detail = "Category: ${hit.category} • Source: ${hit.source} • ${hit.evidence}",
                url = cleanUrl,
                confirmed = isConfirmed
            )
            findings += SourcedFinding(
                category = "Registration",
                claim = "Handle @${hit.queriedName.ifBlank { localPart }} matched on ${hit.site} (${hit.category})",
                sourceName = "${hit.site} (${hit.source})",
                sourceUrl = cleanUrl,
                confidence = if (isConfirmed) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM
            )
        }

        // Process Deep Profile Dossiers (TikTok, YouTube, Reddit, Steam, Telegram, SoundCloud, GitHub, etc.)
        val dossiers = deepDossiersDef.await()
        progress.complete(9, "Deep profile APIs answered")
        val validatedDeepDossiers = dossiers.filter { card ->
            OsintProfileValidator.hasValidProfilePath(card.profileUrl) &&
            OsintProfileValidator.isValidPlatformUsername(card.platform, card.handle, card.profileUrl) &&
            !OsintProfileValidator.isBoilerplateOrMismatchedDossier(
                siteOrTitle = card.platform,
                handle = card.handle,
                scrapedName = card.displayName,
                scrapedBio = card.bio,
                details = null
            )
        }
        validatedDeepDossiers.forEach { card ->
            val cleanUrl = OsintDatasets.cleanProfileUrl(card.platform, card.profileUrl)
            val detailParts = buildList {
                card.displayName?.let { add("Name: $it") }
                card.statsSummary?.let { add(it) }
                card.createdDate?.let { add("Joined: $it") }
                card.location?.let { add("Location: $it") }
                card.bio?.let { add("Bio: \"${it.take(160)}\"") }
                if (card.externalLinks.isNotEmpty()) add("Links: ${card.externalLinks.joinToString(", ")}")
            }.joinToString(" • ").ifBlank { "Public profile for @${card.handle}" }

            accounts += PhoneAccountHit(
                platform = "${card.platform} (@${card.handle})",
                status = "Enriched Dossier",
                detail = detailParts,
                url = cleanUrl,
                confirmed = true
            )
            card.displayName?.let { names += AttributedValue(it, "${card.platform} (@${card.handle})") }
            card.location?.let { locations += AttributedValue(it, "${card.platform} (@${card.handle})") }
            card.discoveredEmails.forEach { discoveredEmails += it }
            card.discoveredPhones.forEach { phones += it }
            card.avatarUrl?.let { av ->
                photos += PilotMediaPhoto(av, card.platform, "${card.platform} (@${card.handle})")
            }
            findings += SourcedFinding(
                category = "Registration",
                claim = "${card.platform} (@${card.handle}): $detailParts",
                sourceName = card.platform,
                sourceUrl = cleanUrl,
                confidence = ConfidenceLevel.HIGH
            )
        }

        val socialMedia = socialMediaDef.await()
        progress.complete(8, "Social media pages answered")
        socialMedia.forEach { social ->
            accounts += PhoneAccountHit(
                platform = "${social.platform} (${social.matchedIdentifier})",
                status = if (social.verifiedByEmail) "Email Match" else "Handle Match",
                detail = "${social.handleOrTitle} — ${social.snippet}",
                url = social.url,
                confirmed = true
            )
            findings += SourcedFinding(
                category = "Registration",
                claim = "${social.platform} (${social.matchedIdentifier}): ${social.handleOrTitle} — ${social.snippet}",
                sourceName = social.platform,
                sourceUrl = social.url,
                confidence = if (social.verifiedByEmail) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM
            )
        }

        val facebookHits = facebookDef.await()
        progress.complete(11, "Facebook index answered")
        facebookHits.forEach { fb ->
            accounts += PhoneAccountHit(
                platform = "Facebook (Public Index)",
                status = "Web Footprint Match",
                detail = "${fb.title} — ${fb.snippet}",
                url = fb.url,
                confirmed = true
            )
            publicRecords += AttributedValue("[Facebook] ${fb.title} — ${fb.snippet}", fb.url)
            findings += SourcedFinding(
                category = "Registration",
                claim = "Facebook public reference: ${fb.title} — ${fb.snippet}",
                sourceName = "Facebook Web Dork",
                sourceUrl = fb.url,
                confidence = ConfidenceLevel.MEDIUM
            )
        }

        // Process Breaches (Synthesizing BreachDetail for ALL breachNames including Naz.API, AlienStealerLogs, HudsonRock, COMB, Pastebin)
        val breachOutcome = breachDef.await()
        progress.complete(1, "Breach catalogues answered")
        breachOutcome?.let { bo ->
            val allSynthesized = synthesizeBreachDetails(bo)
            breaches.addAll(allSynthesized)
            bo.breachNames.forEach { bName ->
                findings += SourcedFinding(
                    category = "Breach",
                    claim = "Security Breach / Leak Exposure: $bName",
                    sourceName = "Breach & Stealer Intelligence",
                    confidence = ConfidenceLevel.HIGH
                )
            }
        }

        // Process Identity Enrichment (Keybase, PGP, Wayback Machine)
        val enrichment = enrichDef.await()
        progress.complete(2, "Identity enrichment answered")
        enrichment?.let { en ->
            en.keybaseDisplayName?.let {
                names += AttributedValue(it, "Keybase Profile")
                findings += SourcedFinding(category = "Identity", claim = "Keybase Display Name: $it", sourceName = "Keybase", sourceUrl = "https://keybase.io/", confidence = ConfidenceLevel.HIGH)
            }
            en.keybaseBio?.let {
                findings += SourcedFinding(category = "Identity", claim = "Keybase Bio: $it", sourceName = "Keybase", confidence = ConfidenceLevel.HIGH)
            }
            en.keybaseProofs.forEach { proof ->
                accounts += PhoneAccountHit(proof.service, "Cryptographically Verified", "@${proof.handle}", proof.proofUrl, confirmed = true)
                findings += SourcedFinding(category = "Registration", claim = "Verified ${proof.service} handle: @${proof.handle}", sourceName = "Keybase Proofs", sourceUrl = proof.proofUrl, confidence = ConfidenceLevel.HIGH)
            }
            en.pgpRecords.forEach { pgp ->
                publicRecords += AttributedValue("PGP Key ${pgp.keyId} (${pgp.uids.joinToString(", ")})", pgp.source)
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "PGP Public Key ID: ${pgp.keyId} (${pgp.source}) • UIDs: ${pgp.uids.joinToString(", ")}",
                    sourceName = pgp.source,
                    sourceUrl = when {
                        pgp.source.contains("keys.openpgp.org", ignoreCase = true) -> "https://keys.openpgp.org/"
                        pgp.source.startsWith("WKD", ignoreCase = true) -> null
                        else -> "https://keyserver.ubuntu.com/pks/lookup?search=$cleanEmail&op=index"
                    },
                    confidence = ConfidenceLevel.HIGH
                )
            }
            en.waybackSnapshots.forEach { wb ->
                publicRecords += AttributedValue("Wayback Archive: ${wb.targetUrl} (${wb.snapshotCount} snapshots, ${wb.firstSeen ?: "?"} → ${wb.lastSeen ?: "?"})", wb.latestArchiveUrl ?: "Internet Archive")
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "Wayback Machine Archive for ${wb.targetUrl}: ${wb.snapshotCount} captures (${wb.firstSeen ?: "?"} to ${wb.lastSeen ?: "?"})",
                    sourceName = "Internet Archive CDX",
                    sourceUrl = wb.latestArchiveUrl,
                    confidence = ConfidenceLevel.HIGH
                )
            }
            en.avatarUrls.forEach { avatar ->
                photos += PilotMediaPhoto(avatar.value, "unavatar.io", "Profile photo (${avatar.source})")
                findings += SourcedFinding(
                    category = "Media",
                    claim = "Profile photo via unavatar (${avatar.source})",
                    sourceName = "unavatar.io",
                    sourceUrl = avatar.value,
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
        }

        // Process Email Domain & Network OSINT
        val emailDomain = emailDomainDef.await()
        progress.complete(5, "Email domain checks answered")
        emailDomain?.let { ed ->
            val dnsBits = buildList {
                add("SPF: ${ed.spf}")
                add("DMARC: ${ed.dmarc}")
                if (ed.dkimChecked || ed.dkimSelectors.isNotEmpty()) {
                    add("DKIM: " + if (ed.dkimSelectors.isEmpty()) "none found" else ed.dkimSelectors.joinToString(","))
                } else {
                    add("DKIM: unknown")
                }
                ed.mtaSts?.let { add("MTA-STS: " + (if (it) (ed.mtaStsMode ?: "present") else "missing")) }
                if (ed.caaChecked) add("CAA: ${ed.caaRecords.size}") else add("CAA: unknown")
                ed.dnssec?.let { add("DNSSEC: $it") }
            }
            val summary = "Mail Provider: ${ed.mxProvider ?: domain} • Quality Score: ${ed.qualityScore ?: "N/A"}/100 • ${dnsBits.joinToString(" • ")}"
            publicRecords += AttributedValue(summary, "Email DNS Security")
            ed.reasons.forEach { r ->
                findings += SourcedFinding(category = "Telemetry", claim = r, sourceName = "Email Domain Scanner", confidence = ConfidenceLevel.HIGH)
            }
        }
        val domainReport = domainDef.await()
        progress.complete(6, "Domain network checks answered")
        domainReport?.let { dom ->
            if (dom.mxRecords.isNotEmpty()) {
                publicRecords += AttributedValue("MX Records: ${dom.mxRecords.joinToString(", ")}", "DNS")
            }
            dom.rdap?.registrar?.let { reg ->
                publicRecords += AttributedValue("Domain Registrar: $reg (Registered: ${dom.rdap.registeredDate ?: "Unknown"})", "RDAP")
            }
            dom.passiveDns.take(10).forEach { rec ->
                publicRecords += AttributedValue(
                    "Passive DNS: ${rec.query} → ${rec.answer} (${rec.rrType}${rec.lastSeen?.let { ", last seen $it" } ?: ""})",
                    "mnemonic PassiveDNS"
                )
            }
            if (dom.passiveDns.isNotEmpty()) {
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = "Passive DNS history: ${dom.passiveDns.size} record(s) across ${dom.passiveDns.map { it.answer }.distinct().size} answer(s)",
                    sourceName = "mnemonic PassiveDNS",
                    sourceUrl = "https://passivedns.mnemonic.no/",
                    confidence = ConfidenceLevel.HIGH
                )
                dom.passiveDns.map { it.answer }.distinct().take(8).forEach { answer ->
                    findings += SourcedFinding(
                        category = "Telemetry",
                        claim = "Historical DNS answer: $answer",
                        sourceName = "mnemonic PassiveDNS",
                        confidence = ConfidenceLevel.MEDIUM
                    )
                }
            }
            dom.passiveDnsReverse.take(8).forEach { rec ->
                publicRecords += AttributedValue(
                    "Reverse passive DNS: ${rec.query} → ${rec.answer} (${rec.rrType})",
                    "mnemonic PassiveDNS"
                )
            }
            dom.websiteChecks?.let { web ->
                if (web.hasData) {
                    web.observatory?.let { obs ->
                        findings += SourcedFinding(
                            category = "Telemetry",
                            claim = "MDN HTTP Observatory: grade ${obs.grade ?: "?"} (${obs.score ?: 0}/100)",
                            sourceName = "MDN HTTP Observatory",
                            sourceUrl = "https://developer.mozilla.org/en-US/observatory?host=$domain",
                            confidence = ConfidenceLevel.HIGH
                        )
                    }
                    web.sslLabs?.let { ssl ->
                        findings += SourcedFinding(
                            category = "Telemetry",
                            claim = "SSL Labs TLS grade: ${ssl.grade ?: "?"} • ${ssl.status}",
                            sourceName = "Qualys SSL Labs",
                            sourceUrl = "https://www.ssllabs.com/ssltest/analyze.html?d=$domain",
                            confidence = ConfidenceLevel.HIGH
                        )
                    }
                    web.securityTxt?.takeIf { it.present }?.let { sec ->
                        val detail = buildString {
                            append("security.txt present")
                            if (sec.contacts.isNotEmpty()) append(" • contacts: ${sec.contacts.take(2).joinToString(", ")}")
                            sec.policy?.let { append(" • policy: $it") }
                            sec.expires?.let { append(" • expires: $it") }
                        }
                        findings += SourcedFinding(category = "Telemetry", claim = detail, sourceName = "security.txt", sourceUrl = "https://$domain/.well-known/security.txt", confidence = ConfidenceLevel.MEDIUM)
                    }
                    web.robots?.takeIf { it.present }?.let { robots ->
                        val detail = "robots.txt present • ${robots.disallowCount} disallow / ${robots.allowCount} allow • ${robots.sitemaps.size} sitemap link(s)"
                        findings += SourcedFinding(category = "Telemetry", claim = detail, sourceName = "robots.txt", sourceUrl = "https://$domain/robots.txt", confidence = ConfidenceLevel.LOW)
                    }
                    if (web.sitemapUrlCount > 0) {
                        val sample = web.sitemapSample.firstOrNull()
                        findings += SourcedFinding(
                            category = "Telemetry",
                            claim = "Sitemap lists ${web.sitemapUrlCount} URL(s)" + (sample?.let { ", e.g. $it" } ?: ""),
                            sourceName = "Sitemap",
                            sourceUrl = sample,
                            confidence = ConfidenceLevel.LOW
                        )
                    }
                }
            }
            dom.networkRegistry?.takeIf { it.hasData }?.let { reg ->
                val bits = buildList {
                    reg.asnNumber?.let { asn -> add("AS$asn" + (reg.holder?.let { " ($it)" } ?: "")) }
                    reg.prefix?.let { add("prefix $it") }
                    reg.peeringName?.let { name ->
                        val extras = listOfNotNull(
                            reg.peeringOrgId?.let { "org $it" },
                            reg.peeringType,
                            reg.peeringTraffic,
                            reg.peeringIxCount?.let { "$it IX" },
                            reg.peeringFacCount?.let { "$it facilities" },
                            reg.peeringPolicy?.let { "policy $it" }
                        ).joinToString(" · ")
                        add("PeeringDB: $name" + (if (extras.isNotBlank()) " ($extras)" else ""))
                    }
                }
                if (bits.isNotEmpty()) {
                    val detail = "Network registry: ${bits.joinToString(" · ")}"
                    publicRecords += AttributedValue(detail, "RIPEstat / PeeringDB")
                    findings += SourcedFinding(
                        category = "Telemetry",
                        claim = detail,
                        sourceName = "RIPEstat / PeeringDB",
                        sourceUrl = reg.peeringWebsite ?: "https://stat.ripe.net/",
                        confidence = ConfidenceLevel.HIGH
                    )
                }
            }
            dom.certSpotter?.takeIf { it.hasData }?.let { cs ->
                val issuers = cs.certs.mapNotNull { it.issuer }.distinct()
                val detail = "Cert Spotter: ${cs.certs.size} certificate(s), ${cs.subdomains.size} subdomain(s)" +
                    (if (issuers.isNotEmpty()) " · issuers: ${issuers.take(4).joinToString(", ")}" else "")
                publicRecords += AttributedValue(detail, "Cert Spotter")
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = detail,
                    sourceName = "Cert Spotter",
                    sourceUrl = "https://api.certspotter.com/",
                    confidence = ConfidenceLevel.MEDIUM
                )
                cs.subdomains.take(6).forEach { sub ->
                    findings += SourcedFinding(
                        category = "Telemetry",
                        claim = "Cert Spotter subdomain: $sub",
                        sourceName = "Cert Spotter",
                        confidence = ConfidenceLevel.MEDIUM
                    )
                }
            }
            dom.commonCrawl?.takeIf { it.hasData }?.let { cc ->
                val detail = "Common Crawl ${cc.indexId}: ${cc.captures.size} indexed URL(s)"
                publicRecords += AttributedValue(detail, "Common Crawl")
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = detail + cc.captures.firstOrNull()?.let { " · e.g. ${it.url}" }.orEmpty(),
                    sourceName = "Common Crawl",
                    sourceUrl = cc.indexUrl,
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
            dom.ipRdap?.takeIf { it.hasData }?.let { owner ->
                val detail = "IP RDAP owner: " + listOfNotNull(
                    owner.name,
                    owner.handle?.let { "handle $it" },
                    owner.country,
                    owner.orgNames.take(2).joinToString(", ").takeIf { it.isNotBlank() },
                    owner.startAddress?.let { "$it – ${owner.endAddress ?: "?"}" }
                ).joinToString(" · ")
                publicRecords += AttributedValue(detail, "IANA RDAP bootstrap")
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = detail,
                    sourceName = "IP RDAP (IANA bootstrap)",
                    sourceUrl = owner.link,
                    confidence = ConfidenceLevel.HIGH
                )
            }
            dom.greyNoise?.takeIf { it.hasData }?.let { gn ->
                val detail = "GreyNoise: " + listOfNotNull(
                    if (gn.noise) "internet scanner noise" else null,
                    if (gn.riot) "common business service (RIOT)" else null,
                    gn.classification,
                    gn.name,
                    gn.lastSeen?.let { "last seen $it" }
                ).joinToString(" · ")
                publicRecords += AttributedValue(detail, "GreyNoise Community")
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = detail,
                    sourceName = "GreyNoise Community",
                    sourceUrl = gn.link,
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
            dom.hackerTarget?.takeIf { it.hasData }?.let { ht ->
                val detail = buildString {
                    append("HackerTarget:")
                    if (ht.reverseIpHosts.isNotEmpty()) {
                        append(" ${ht.reverseIpHosts.size} reverse-IP host(s) e.g. ${ht.reverseIpHosts.take(3).joinToString(", ")}")
                    }
                    if (ht.hostSearch.isNotEmpty()) {
                        append(" • host search: ${ht.hostSearch.take(4).joinToString(", ") { "${it.host} → ${it.ip}" }}")
                    }
                }
                publicRecords += AttributedValue(detail, "HackerTarget")
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = detail,
                    sourceName = "HackerTarget",
                    sourceUrl = "https://hackertarget.com/",
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
        }

        // Process Gravatar Photo
        val gravatar = gravatarCheck.await()
        progress.complete(7, "Gravatar lookup answered")
        gravatar?.let { gravatarPhoto ->
            photos += gravatarPhoto
            findings += SourcedFinding(category = "Media", claim = "Gravatar Face Profile Picture Recovered", sourceName = "Gravatar", sourceUrl = gravatarUrl, confidence = ConfidenceLevel.HIGH)
        }

        // Process Google & Web Comments
        val commentReport = commentsDef.await()
        progress.complete(10, "Comment search answered")
        commentReport?.comments?.forEach { hit ->
            publicRecords += AttributedValue("[${hit.platform}] ${hit.title} (${hit.authorMatch}): \"${hit.commentSnippet.take(180)}\"", hit.url)
            findings += SourcedFinding(
                category = "Public Record",
                claim = "Comment on ${hit.platform} (${hit.authorMatch}): ${hit.title} — \"${hit.commentSnippet.take(180)}\"",
                sourceName = hit.sourceEngine,
                sourceUrl = hit.url,
                confidence = if (hit.authorMatch.equals(cleanEmail, ignoreCase = true)) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM
            )
        }

        val finalRegistryName = buildList {
            addAll(attribution?.namesFound.orEmpty().map { it.value })
            attribution?.googleMetadata?.fullName?.let { add(it) }
            addAll(names.map { it.value })
        }.distinctBy { it.lowercase() }
            .firstOrNull {
                OsintProfileValidator.isPlausibleRealPersonName(it, localPart, allowHandleSpelling = true)
            }
        val emailRegistries = registriesDef?.await() ?: finalRegistryName?.let { searchNameRegistries(it) }
        appendNameRegistryFindings(emailRegistries, publicRecords, findings)

        val dedupAccounts = deduplicateAccounts(accounts)
        val dedupNames = names.distinctBy { it.value.lowercase() }
        val dedupAliases = aliases.distinctBy { it.value.removePrefix("@").lowercase() }
        val dedupLocations = locations.distinctBy { it.value.lowercase() }
        val dedupPhotos = photos.distinctBy { it.url }

        val finalStatuses = listOf(
            PilotAgentStatus("agent_id", "Identity Resolution Agent", "Who is this, really?", "Resolved ${dedupNames.size} name(s), ${dedupAliases.size} username alias(es) & ${phones.distinct().size} phone(s)", countBadge = "${dedupNames.size + dedupAliases.size} identities", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupNames.size + dedupAliases.size + phones.distinct().size),
            PilotAgentStatus("agent_footprint", "Digital Footprint Agent", "Where are they active?", "Probed email registrations, 300+ username sites & 24+ deep profile APIs", countBadge = "${dedupAccounts.size} accounts", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupAccounts.size),
            PilotAgentStatus("agent_breach", "Breach Intelligence Agent", "What has already leaked?", if (breaches.isNotEmpty()) "Identified ${breaches.size} breach & infostealer exposures" else "Zero direct credential exposures detected", countBadge = "${breaches.size} breaches", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = breaches.size),
            PilotAgentStatus("agent_records", "Public Records Agent", "What do the public records say?", "Analyzed Google comments, Maps reviews, Wayback archives, DNS & PGP keys", countBadge = "${publicRecords.size} records", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = publicRecords.size),
            PilotAgentStatus("agent_telecom", "Telecom & Telemetry Agent", "Where can they be reached?", "Mapped locations, stealer IP geolocation, timezones & mail routing", countBadge = "${dedupLocations.size} locations", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupLocations.size),
            PilotAgentStatus("agent_media", "Media & Visual Agent", "What do they look like?", if (dedupPhotos.isNotEmpty()) "Recovered ${dedupPhotos.size} visual profile avatars" else "No public avatar returned", countBadge = "${dedupPhotos.size} photos", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupPhotos.size)
        )

        val finalReport = initialReport.copy(
            finishedAt = System.currentTimeMillis(),
            isRunning = false,
            agentStatuses = finalStatuses,
            resolvedNames = dedupNames,
            resolvedAliases = dedupAliases,
            linkedEmails = discoveredEmails.distinct(),
            linkedPhones = phones.distinct(),
            linkedAccounts = dedupAccounts,
            breachRecords = breaches,
            totalBreachCount = breaches.size,
            publicRecords = publicRecords.distinctBy { it.value.lowercase() },
            locations = dedupLocations,
            recoveredPhotos = dedupPhotos,
            findings = findings,
            rawMarkdownReport = buildMarkdown(initialReport.investigationId, cleanEmail, "EMAIL", finalStatuses, findings)
        )
        onUpdate(finalReport)
        finalReport
    }

    private suspend fun investigateUsername(
        username: String,
        context: PilotContext,
        initialReport: PilotInvestigationReport,
        onUpdate: (PilotInvestigationReport) -> Unit
    ): PilotInvestigationReport = coroutineScope {
        val clean = username.trim().removePrefix("@")
        val findings = mutableListOf<SourcedFinding>()
        val photos = mutableListOf<PilotMediaPhoto>()
        val accounts = mutableListOf<PhoneAccountHit>()
        val names = mutableListOf<AttributedValue>()
        val aliases = mutableListOf(AttributedValue("@$clean", "Target Handle"))
        val discoveredEmails = mutableListOf<String>()
        val discoveredPhones = mutableListOf<String>()
        val locations = mutableListOf<AttributedValue>()
        val publicRecords = mutableListOf<AttributedValue>()
        val breaches = mutableListOf<BreachDetail>()

        context.locationHint?.let { locations += AttributedValue(it, "User Context Hint") }
        context.knownAliases.forEach { aliases += AttributedValue("@$it", "User Context Hint") }

        val progress = PilotRunProgress(initialReport, onUpdate, totalSteps = 7, initialLabel = "Checking profile sources")

        // 2. Username Scanning across 300+ databases + embedded Python engines + PublicProfileApis
        val userScanDef = async {
            val ktHits = runCatchingCancellable {
                UsernameScanner.scanWithVariants(
                    clean,
                    limit = UsernameScanner.STANDARD_LIMIT,
                    onProgress = { checked, total ->
                        progress.part(1, checked, total, "Profile sites checked: $checked of $total")
                    }
                ).confirmed
            }.getOrDefault(emptyList())
            val pyHits = context.appContext?.let { app ->
                runCatchingCancellable {
                    PythonOsintBridge.scanUsername(app, clean, PythonToolMode.ALL_PYTHON, UsernameScanner.STANDARD_LIMIT).confirmed
                }.getOrDefault(emptyList())
            }.orEmpty()
            val apiHits = runCatchingCancellable { PublicProfileApis.lookup(clean) }.getOrDefault(emptyList())
            (ktHits + pyHits + apiHits)
                .map { hit -> hit.copy(profileUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)) }
                .distinctBy { it.profileUrl.lowercase().trimEnd('/') }
        }

        // 3. Multi-Engine Open Web, Forum & Google Maps Comment Scraper for Usernames
        val webDef = async {
            runCatchingCancellable { OpenWebOsintScraper.scrapeAll(listOf(clean, "\"$clean\"")) }.getOrNull()
        }
        val commentsDef = async {
            runCatchingCancellable {
                GoogleCommentScraper.scrapeForEmail(
                    email = "$clean@gmail.com", // Fallback query builder for handle comments
                    knownDisplayNames = emptyList(),
                    knownHandles = listOf(clean),
                    knownLocations = locations.map { it.value }
                )
            }.getOrNull()
        }

        val confirmedHits = userScanDef.await()
        // Only hits with a definitive control check become accounts and high-confidence findings.
        val matchedHits = confirmedHits.filter {
            it.verificationStatus == "Matched" &&
                !OsintDatasets.isBlockedOrAdultSite(it.site, it.profileUrl, it.category)
        }
        progress.complete(1, "Profile sites answered")

        // 1. Identity & Keybase / PGP / Wayback + unavatar profile photos + Hudson Rock stealer logs
        val enrichDef = async {
            runCatchingCancellable {
                IdentityEnricher.enrich(
                    clean,
                    isEmail = false,
                    knownSites = matchedHits.map { it.site }.distinct()
                )
            }.getOrNull()
        }

        // 4. Deep Profile Dossiers across 24+ APIs and OpenGraph HTML
        val dossiersDef = async {
            runCatchingCancellable { DeepProfileScraper.scanUsernameDossierWithFallback(clean, matchedHits) }.getOrDefault(emptyList())
        }

        val enrichment = enrichDef.await()
        progress.complete(0, "Identity enrichment answered")
        enrichment?.let { en ->
            en.keybaseDisplayName?.let {
                names += AttributedValue(it, "Keybase Profile")
                findings += SourcedFinding(category = "Identity", claim = "Display Name: $it", sourceName = "Keybase", sourceUrl = "https://keybase.io/$clean", confidence = ConfidenceLevel.HIGH)
            }
            en.keybaseProofs.forEach { proof ->
                accounts += PhoneAccountHit(proof.service, "Cryptographically Verified", "@${proof.handle}", proof.proofUrl, confirmed = true)
                aliases += AttributedValue("@${proof.handle}", proof.service)
                findings += SourcedFinding(category = "Registration", claim = "Verified ${proof.service} Account: @${proof.handle}", sourceName = "Keybase Proofs", sourceUrl = proof.proofUrl, confidence = ConfidenceLevel.HIGH)
            }
            en.waybackSnapshots.forEach { wb ->
                publicRecords += AttributedValue("Wayback Archive: ${wb.targetUrl} (${wb.snapshotCount} snapshots, ${wb.firstSeen ?: "?"} → ${wb.lastSeen ?: "?"})", wb.latestArchiveUrl ?: "Internet Archive")
                findings += SourcedFinding(category = "Public Record", claim = "Wayback Machine Archive: ${wb.targetUrl} (${wb.snapshotCount} snapshots)", sourceName = "Internet Archive", sourceUrl = wb.latestArchiveUrl, confidence = ConfidenceLevel.HIGH)
            }
            en.avatarUrls.forEach { avatar ->
                photos += PilotMediaPhoto(avatar.value, "unavatar.io", "Profile photo (${avatar.source})")
                findings += SourcedFinding(
                    category = "Media",
                    claim = "Profile photo via unavatar (${avatar.source})",
                    sourceName = "unavatar.io",
                    sourceUrl = avatar.value,
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
            en.hudsonRockHits.forEach { hit ->
                val detail = listOfNotNull(
                    hit.stealerFamily?.let { "infostealer $it" },
                    hit.dateCompromised?.let { "date $it" },
                    hit.ip?.let { "IP $it" },
                    hit.computerName?.let { "device ${it.take(40)}" },
                    hit.operatingSystem?.let { "OS $it" },
                    hit.topPasswords.take(3).takeIf { it.isNotEmpty() }?.let { pw -> "top passwords: ${pw.joinToString(", ")}" }
                ).joinToString(" • ")
                breaches += BreachDetail(
                    name = "Hudson Rock Infostealer Log" + (hit.stealerFamily?.let { " ($it)" } ?: ""),
                    breachDate = hit.dateCompromised,
                    description = "Credential stealer infection linked to this username" + (if (detail.isNotBlank()) ": $detail" else ""),
                    dataClasses = listOf("Stealer log credentials", "Device and IP metadata"),
                    verified = true
                )
                findings += SourcedFinding(
                    category = "Breach",
                    claim = "Hudson Rock stealer log: $detail",
                    sourceName = "Hudson Rock Cavalier",
                    sourceUrl = "https://cavalier.hudsonrock.com/",
                    confidence = ConfidenceLevel.HIGH
                )
            }
        }

        val validatedConfirmedHits = matchedHits.filter { hit ->
            val cleanUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)
            OsintProfileValidator.hasValidProfilePath(cleanUrl) &&
            OsintProfileValidator.isValidPlatformUsername(hit.site, clean, cleanUrl)
        }
        validatedConfirmedHits.forEach { hit ->
            val cleanUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)
            accounts += PhoneAccountHit(
                platform = hit.site,
                status = hit.verificationStatus,
                detail = "Category: ${hit.category} • Source: ${hit.source} • ${hit.evidence}",
                url = cleanUrl,
                confirmed = hit.verificationStatus == "Matched"
            )
            findings += SourcedFinding(
                category = "Registration",
                claim = "Active Account on ${hit.site} (${hit.category})",
                sourceName = "${hit.site} (${hit.source})",
                sourceUrl = cleanUrl,
                confidence = ConfidenceLevel.HIGH
            )
        }

        val dossiers = dossiersDef.await()
        progress.complete(4, "Deep profile APIs answered")
        val validatedDossiers = dossiers.filter { card ->
            OsintProfileValidator.hasValidProfilePath(card.profileUrl) &&
            OsintProfileValidator.isValidPlatformUsername(card.platform, card.handle, card.profileUrl) &&
            !OsintProfileValidator.isBoilerplateOrMismatchedDossier(
                siteOrTitle = card.platform,
                handle = card.handle,
                scrapedName = card.displayName,
                scrapedBio = card.bio,
                details = null
            )
        }
        validatedDossiers.forEach { card ->
            val cleanUrl = OsintDatasets.cleanProfileUrl(card.platform, card.profileUrl)
            val detailParts = buildList {
                card.displayName?.let { add("Name: $it") }
                card.statsSummary?.let { add(it) }
                card.createdDate?.let { add("Joined: $it") }
                card.location?.let { add("Location: $it") }
                card.bio?.let { add("Bio: \"${it.take(160)}\"") }
                if (card.externalLinks.isNotEmpty()) add("Links: ${card.externalLinks.joinToString(", ")}")
            }.joinToString(" • ").ifBlank { "Public profile for @${card.handle}" }

            accounts += PhoneAccountHit(
                platform = "${card.platform} (@${card.handle})",
                status = "Enriched Dossier",
                detail = detailParts,
                url = cleanUrl,
                confirmed = true
            )
            card.displayName?.let {
                names += AttributedValue(it, card.platform)
                findings += SourcedFinding(category = "Identity", claim = "Display Name on ${card.platform}: $it", sourceName = card.platform, sourceUrl = cleanUrl, confidence = ConfidenceLevel.HIGH)
            }
            card.location?.let {
                locations += AttributedValue(it, card.platform)
                findings += SourcedFinding(category = "Location", claim = "Location on ${card.platform}: $it", sourceName = card.platform, sourceUrl = cleanUrl, confidence = ConfidenceLevel.HIGH)
            }
            card.discoveredEmails.forEach { e ->
                discoveredEmails += e
                findings += SourcedFinding(category = "Identity", claim = "Discovered Email on ${card.platform}: $e", sourceName = card.platform, sourceUrl = cleanUrl, confidence = ConfidenceLevel.HIGH)
            }
            card.discoveredPhones.forEach { p ->
                discoveredPhones += p
                findings += SourcedFinding(category = "Identity", claim = "Discovered Phone on ${card.platform}: $p", sourceName = card.platform, sourceUrl = cleanUrl, confidence = ConfidenceLevel.HIGH)
            }
            card.avatarUrl?.let { av ->
                photos += PilotMediaPhoto(av, card.platform, "${card.platform} (@${card.handle})")
            }
            findings += SourcedFinding(
                category = "Registration",
                claim = "${card.platform} Dossier: $detailParts",
                sourceName = card.platform,
                sourceUrl = cleanUrl,
                confidence = ConfidenceLevel.HIGH
            )
        }

        val webResult = webDef.await()
        progress.complete(2, "Open web pages answered")
        webResult?.let { web ->
            discoveredEmails.addAll(web.extractedEmails.map { it.value })
            discoveredPhones.addAll(web.extractedPhones.map { it.value })
            aliases.addAll(web.extractedHandles)
            locations.addAll(web.extractedLocations)
            web.results.take(20).forEach { r ->
                publicRecords += AttributedValue("[${r.source}] ${r.title} — ${r.snippet.take(140)}", r.url)
                findings += SourcedFinding(category = "Public Record", claim = "${r.title}: ${r.snippet.take(140)}", sourceName = r.source, sourceUrl = r.url, confidence = ConfidenceLevel.MEDIUM)
            }
        }

        val commentHits = commentsDef.await()
        progress.complete(3, "Comment search answered")
        commentHits?.comments?.forEach { hit ->
            publicRecords += AttributedValue("[Google Maps / Web] ${hit.title}: \"${hit.commentSnippet.take(160)}\"", hit.url)
            findings += SourcedFinding(
                category = "Public Record",
                claim = "Review/Comment by @$clean on ${hit.platform}: \"${hit.commentSnippet.take(160)}\"",
                sourceName = hit.sourceEngine,
                sourceUrl = hit.url,
                confidence = ConfidenceLevel.HIGH
            )
        }

        // Only query corporate registries (Companies House) if a resolved name looks like a real human name, not a spaced handle ("Deez Nutz")
        val verifiedPersonName = names
            .map { it.value }
            .firstOrNull { OsintProfileValidator.isPlausibleRealPersonName(it, clean) }

        val registriesDef = async {
            if (verifiedPersonName == null) null
            else withTimeoutOrNull(30_000L) {
                runCatchingCancellable { NameRegistries.search(verifiedPersonName) }.getOrNull()
            }
        }

        val deepRecordsDef = async {
            runCatchingCancellable {
                FreePublicRecordsAndBreachIntel.enrichTarget(
                    email = discoveredEmails.firstOrNull(),
                    username = clean,
                    fullName = verifiedPersonName,
                    discoveredHandles = aliases.map { it.value.removePrefix("@") },
                    existingLocations = locations
                )
            }.getOrNull()
        }
        val linkedEmailBreachDef = async {
            discoveredEmails.distinct().take(2).mapNotNull { emailHit ->
                val br = runCatchingCancellable { EmailScanner.check(emailHit) }.getOrNull() ?: return@mapNotNull null
                emailHit to br
            }
        }

        val deepPublicRecords = deepRecordsDef.await()
        progress.complete(5, "Public records answered")
        deepPublicRecords?.let { records ->
            if (records.piiSummary.exposedFields.isNotEmpty()) {
                val piiClaim = "Exposed PII Classes for @$clean: ${records.piiSummary.exposedFields.joinToString(", ")}"
                publicRecords += AttributedValue(piiClaim, "LeakCheck Public API")
                findings += SourcedFinding(category = "Breach", claim = piiClaim, sourceName = "LeakCheck Public API", confidence = ConfidenceLevel.HIGH)
            }
            records.piiSummary.leakCheckSources.forEach { src ->
                breaches += BreachDetail(
                    name = src.substringBefore(" (").trim(),
                    breachDate = src.substringAfter("(", "").removeSuffix(")").takeIf { it.isNotBlank() },
                    description = "LeakCheck breach record for @$clean: $src",
                    dataClasses = records.piiSummary.exposedFields.ifEmpty { listOf("Username", "Credentials") },
                    verified = true
                )
                findings += SourcedFinding(category = "Breach", claim = "Username @$clean exposed in $src", sourceName = "LeakCheck Public API", confidence = ConfidenceLevel.HIGH)
            }
            records.piiSummary.stealerUsernameHits.forEach { sh ->
                breaches += BreachDetail(
                    name = "HudsonRock Infostealer Log",
                    description = sh,
                    dataClasses = listOf("Username", "Saved Credentials", "System Telemetry"),
                    verified = true
                )
                findings += SourcedFinding(category = "Breach", claim = sh, sourceName = "HudsonRock Username Cavalier", confidence = ConfidenceLevel.HIGH)
            }
            val validFilings = records.filings.filter { filing ->
                val isCorporate = filing.category.contains("Corporate", ignoreCase = true) ||
                    filing.category.contains("Companies House", ignoreCase = true)
                if (!isCorporate) {
                    true
                } else if (verifiedPersonName == null) {
                    false
                } else {
                    val combinedFiling = "${filing.title} ${filing.detail}".lowercase()
                    verifiedPersonName.lowercase().split(Regex("""\s+""")).all { token ->
                        combinedFiling.contains(token)
                    }
                }
            }

            validFilings.forEach { filing ->
                publicRecords += AttributedValue("[${filing.category}] ${filing.title} — ${filing.detail}", filing.url)
                filing.addressOrLocation?.let { addr -> locations += AttributedValue(addr, filing.category) }
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "${filing.title}: ${filing.detail}",
                    sourceName = filing.category,
                    sourceUrl = filing.url,
                    confidence = ConfidenceLevel.HIGH
                )
            }
            records.aliasCorrelations.forEach { corr ->
                findings += SourcedFinding(
                    category = "Identity",
                    claim = "Alias Correlation (@${corr.handleA} ↔ @${corr.handleB}): ${corr.reason} (${corr.confidenceScore}% match)",
                    sourceName = "Alias Graph Engine",
                    confidence = ConfidenceLevel.HIGH
                )
            }
            records.associates.forEach { assoc ->
                names += assoc
                findings += SourcedFinding(category = "Identity", claim = "Associated Officer / Entity: ${assoc.value}", sourceName = assoc.source, confidence = ConfidenceLevel.MEDIUM)
            }
        }

        // Cross-pivot: If an email was discovered for this username, check full email breaches
        linkedEmailBreachDef.await().forEach { (emailHit, br) ->
            breaches.addAll(synthesizeBreachDetails(br))
            br.breachNames.forEach { bName ->
                findings += SourcedFinding(category = "Breach", claim = "Breach via linked email ($emailHit): $bName", sourceName = "Breach Intelligence", confidence = ConfidenceLevel.HIGH)
            }
        }
        progress.complete(6, "Linked email breach checks answered")

        val usernameRegistries = registriesDef.await()
        appendNameRegistryFindings(usernameRegistries, publicRecords, findings)

        val dedupAccounts = deduplicateAccounts(accounts)
        val dedupBreaches = breaches.distinctBy { it.name.lowercase() }
        val dedupPhotos = photos.distinctBy { it.url }

        val finalStatuses = listOf(
            PilotAgentStatus("agent_id", "Identity Resolution Agent", "Who is this, really?", "Resolved ${names.distinctBy { it.value.lowercase() }.size} name(s), ${aliases.distinctBy { it.value.lowercase() }.size} alias(es) & ${discoveredEmails.distinct().size} email(s)", countBadge = "${names.distinctBy { it.value.lowercase() }.size} names", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = names.size + aliases.size + discoveredEmails.size),
            PilotAgentStatus("agent_footprint", "Digital Footprint Agent", "Where are they active?", "Scanned 300+ platforms & 27+ deep profile APIs", countBadge = "${dedupAccounts.size} accounts", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupAccounts.size),
            PilotAgentStatus("agent_breach", "Breach Intelligence Agent", "What has already leaked?", if (dedupBreaches.isNotEmpty()) "Identified ${dedupBreaches.size} breach & stealer exposures" else "No breach exposures found", countBadge = "${dedupBreaches.size} breaches", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupBreaches.size),
            PilotAgentStatus("agent_records", "Public Records Agent", "What do the public records say?", "Cross-referenced Companies House, Gazette, Case Law, Wayback & web records", countBadge = "${publicRecords.size} records", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = publicRecords.size),
            PilotAgentStatus("agent_telecom", "Telecom & Telemetry Agent", "Where can they be reached?", "Mapped profile locations, postcodes & contact signals", countBadge = "${locations.distinctBy { it.value.lowercase() }.size} locations", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = locations.size + discoveredPhones.size),
            PilotAgentStatus("agent_media", "Media & Visual Agent", "What do they look like?", if (dedupPhotos.isNotEmpty()) "Recovered ${dedupPhotos.size} profile avatars" else "No avatar found", countBadge = "${dedupPhotos.size} photos", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupPhotos.size)
        )

        val finalReport = initialReport.copy(
            finishedAt = System.currentTimeMillis(),
            isRunning = false,
            agentStatuses = finalStatuses,
            resolvedNames = names.distinctBy { it.value.lowercase() },
            resolvedAliases = aliases.distinctBy { it.value.removePrefix("@").lowercase() },
            linkedEmails = discoveredEmails.distinct(),
            linkedPhones = discoveredPhones.distinct(),
            linkedAccounts = dedupAccounts,
            breachRecords = dedupBreaches,
            totalBreachCount = dedupBreaches.size,
            publicRecords = publicRecords.distinctBy { it.value.lowercase() },
            locations = locations.distinctBy { it.value.lowercase() },
            recoveredPhotos = dedupPhotos,
            findings = findings,
            rawMarkdownReport = buildMarkdown(initialReport.investigationId, username, "USERNAME", finalStatuses, findings)
        )
        onUpdate(finalReport)
        finalReport
    }

    private suspend fun investigateName(
        name: String,
        context: PilotContext,
        initialReport: PilotInvestigationReport,
        onUpdate: (PilotInvestigationReport) -> Unit
    ): PilotInvestigationReport = coroutineScope {
        val findings = mutableListOf<SourcedFinding>()
        val photos = mutableListOf<PilotMediaPhoto>()
        val accounts = mutableListOf<PhoneAccountHit>()
        val names = mutableListOf(AttributedValue(name, "Target Query"))
        val aliases = mutableListOf<AttributedValue>()
        val locations = mutableListOf<AttributedValue>()
        val discoveredEmails = mutableListOf<String>()
        val discoveredPhones = mutableListOf<String>()
        val publicRecords = mutableListOf<AttributedValue>()
        val breaches = mutableListOf<BreachDetail>()

        context.locationHint?.let { locations += AttributedValue(it, "User Context Hint") }
        context.knownAliases.forEach { aliases += AttributedValue("@$it", "User Context Hint") }

        val progress = PilotRunProgress(initialReport, onUpdate, totalSteps = 6, initialLabel = "Checking name sources")

        val query = "\"$name\" ${context.locationHint.orEmpty()}".trim()
        val webDef = async {
            runCatchingCancellable {
                OpenWebOsintScraper.scrapeAll(
                    listOf(
                        query,
                        "\"$name\" (site:linkedin.com/in OR site:company-information.service.gov.uk OR site:thegazette.co.uk OR site:github.com)"
                    )
                )
            }.getOrNull()
        }
        val ghUsersDef = async {
            runCatchingCancellable { GitHubOsint.searchUsers(name, limit = 5) }.getOrDefault(emptyList())
        }
        val sanctionsDef = async {
            withTimeoutOrNull(60_000L) {
                runCatchingCancellable { SanctionsScreener.screen(name, context.appContext) }.getOrNull()
            }
        }
        val registriesDef = async {
            withTimeoutOrNull(30_000L) {
                runCatchingCancellable { NameRegistries.search(name) }.getOrNull()
            }
        }

        // Run Real-Time Public Records (UK Companies House, Official Gazette, UK National Archives Case Law, GLEIF)
        val deepRecordsDef = async {
            FreePublicRecordsAndBreachIntel.enrichTarget(
                fullName = name,
                discoveredHandles = context.knownAliases,
                existingLocations = locations
            )
        }

        val ghUsers = ghUsersDef.await()
        progress.complete(1, "GitHub search answered")
        ghUsers.forEach { u ->
            accounts += PhoneAccountHit("GitHub (@${u.login})", "Matched Name Search", "GitHub user matching \"$name\"", u.htmlUrl, confirmed = true)
            aliases += AttributedValue("@${u.login}", "GitHub")
            if (u.avatarUrl.startsWith("http")) {
                photos += PilotMediaPhoto(u.avatarUrl, "GitHub", "@${u.login}")
            }
            findings += SourcedFinding(category = "Registration", claim = "GitHub Profile matching \"$name\": @${u.login}", sourceName = "GitHub Search", sourceUrl = u.htmlUrl, confidence = ConfidenceLevel.MEDIUM)
        }

        val nameWeb = webDef.await()
        progress.complete(0, "Open web pages answered")
        nameWeb?.let { web ->
            discoveredEmails.addAll(web.extractedEmails.map { it.value })
            discoveredPhones.addAll(web.extractedPhones.map { it.value })
            aliases.addAll(web.extractedHandles)
            locations.addAll(web.extractedLocations)
            web.results.forEach { item ->
                publicRecords += AttributedValue("[${item.source}] ${item.title} — ${item.snippet.take(140)}", item.url)
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = item.title + (if (item.snippet.isNotBlank()) " — ${item.snippet.take(140)}" else ""),
                    sourceName = item.source,
                    sourceUrl = item.url,
                    confidence = ConfidenceLevel.HIGH
                )
            }
        }

        val deepPublicRecords = deepRecordsDef.await()
        progress.complete(2, "Public records answered")
        deepPublicRecords.filings.forEach { filing ->
            publicRecords += AttributedValue("[${filing.category}] ${filing.title} — ${filing.detail}", filing.url)
            filing.addressOrLocation?.let { addr ->
                locations += AttributedValue(addr, filing.category)
                findings += SourcedFinding(category = "Location", claim = "Registered Filing Address: $addr", sourceName = filing.category, sourceUrl = filing.url, confidence = ConfidenceLevel.HIGH)
            }
            findings += SourcedFinding(
                category = "Public Record",
                claim = "${filing.title}: ${filing.detail}",
                sourceName = filing.category,
                sourceUrl = filing.url,
                confidence = ConfidenceLevel.HIGH
            )
        }
        deepPublicRecords.associates.forEach { assoc ->
            names += assoc
            findings += SourcedFinding(category = "Identity", claim = "Associated Officer / Entity: ${assoc.value}", sourceName = assoc.source, confidence = ConfidenceLevel.MEDIUM)
        }
        deepPublicRecords.aliasCorrelations.forEach { corr ->
            findings += SourcedFinding(
                category = "Identity",
                claim = "Alias Correlation (@${corr.handleA} ↔ @${corr.handleB}): ${corr.reason} (${corr.confidenceScore}% match)",
                sourceName = "Alias Graph Engine",
                confidence = ConfidenceLevel.HIGH
            )
        }

        // If web or public records uncovered an email address for this person, check breaches automatically
        discoveredEmails.distinct().take(2).forEach { emailHit ->
            val br = runCatchingCancellable { EmailScanner.check(emailHit) }.getOrNull()
            if (br != null) {
                breaches.addAll(synthesizeBreachDetails(br))
                br.breachNames.forEach { bName ->
                    findings += SourcedFinding(category = "Breach", claim = "Breach via discovered email ($emailHit): $bName", sourceName = "Breach Intelligence", confidence = ConfidenceLevel.HIGH)
                }
            }
        }
        progress.complete(3, "Linked email breach checks answered")

        val sanctions = sanctionsDef.await()
        progress.complete(4, "Sanctions screening answered")
        sanctions?.let { screen ->
            screen.matches.forEach { m ->
                val isInterpol = m.listName.startsWith("Interpol", ignoreCase = true)
                val detail = buildString {
                    append(if (isInterpol) "Interpol public notice match" else "Sanctions list match")
                    append(" (${m.listName}): ${m.entityName}")
                    if (m.aliases.isNotEmpty()) append(" • aliases: ${m.aliases.joinToString(", ")}")
                    m.birthDate?.let { append(" • DOB: $it") }
                    if (m.countries.isNotEmpty()) append(" • countries: ${m.countries.joinToString(", ")}")
                    if (m.addresses.isNotEmpty()) append(" • addresses: ${m.addresses.take(2).joinToString("; ").take(120)}")
                    if (m.identifiers.isNotEmpty()) append(" • IDs: ${m.identifiers.take(2).joinToString("; ").take(80)}")
                    if (m.sanctionSummary.isNotBlank()) append(" • ${m.sanctionSummary.take(140)}")
                    append(" • ${m.matchReason}")
                }
                publicRecords += AttributedValue(detail, if (isInterpol) "Interpol public notices" else "OpenSanctions / ${m.listName}")
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = detail,
                    sourceName = if (isInterpol) "Interpol public notices" else "Sanctions list: ${m.listName}",
                    sourceUrl = m.entityUrl.takeIf { it.isNotBlank() },
                    confidence = if (m.matchReason.startsWith("Exact")) ConfidenceLevel.HIGH else ConfidenceLevel.LOW
                )
            }
            if (screen.matches.isNotEmpty()) {
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "Sanctions and Interpol screening: ${screen.matches.size} possible name match(es) across ${screen.listsChecked.size} list(s). A name match is not proof of identity; confirm date of birth and country.",
                    sourceName = "OpenSanctions bulk data & Interpol public notices",
                    sourceUrl = "https://www.opensanctions.org/",
                    confidence = ConfidenceLevel.MEDIUM
                )
            } else if (screen.listsChecked.isNotEmpty()) {
                findings += SourcedFinding(
                    category = "Public Record",
                    claim = "Sanctions and Interpol screening: no name match in ${screen.listsChecked.joinToString(", ")}",
                    sourceName = "OpenSanctions bulk data & Interpol public notices",
                    sourceUrl = "https://www.opensanctions.org/",
                    confidence = ConfidenceLevel.MEDIUM
                )
            }
        }

        val registries = registriesDef.await()
        progress.complete(5, "Public registries answered")
        appendNameRegistryFindings(registries, publicRecords, findings)

        val dedupAccounts = deduplicateAccounts(accounts)
        val dedupBreaches = breaches.distinctBy { it.name.lowercase() }
        val dedupLocations = locations.distinctBy { it.value.lowercase() }

        val finalStatuses = listOf(
            PilotAgentStatus("agent_id", "Identity Resolution Agent", "Who is this, really?", "Searched corporate officers, associates, GitHub & public web", countBadge = "${names.size + aliases.size} identities", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = names.size + aliases.size),
            PilotAgentStatus("agent_footprint", "Digital Footprint Agent", "Where are they active?", "Checked LinkedIn, GitHub & public social indexes", countBadge = "${dedupAccounts.size} profiles", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupAccounts.size),
            PilotAgentStatus("agent_breach", "Breach Intelligence Agent", "What has already leaked?", if (dedupBreaches.isNotEmpty()) "Identified ${dedupBreaches.size} breach records via discovered email" else "No direct email breach records exposed", countBadge = "${dedupBreaches.size} breaches", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupBreaches.size),
            PilotAgentStatus("agent_records", "Public Records Agent", "What do the public records say?", "Queried Companies House, Gazette, Case Law, GLEIF, SEC EDGAR, NPPES, Wikidata, ICIJ Offshore Leaks, sanctions & Interpol", countBadge = "${publicRecords.size} filings", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = publicRecords.size),
            PilotAgentStatus("agent_telecom", "Telecom & Telemetry Agent", "Where can they be reached?", "Extracted registered correspondence addresses, postcodes & phones", countBadge = "${dedupLocations.size} locations", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = dedupLocations.size + discoveredPhones.size),
            PilotAgentStatus("agent_media", "Media & Visual Agent", "What do they look like?", "Recovered ${photos.size} profile avatars", countBadge = "${photos.size} photos", isRunning = false, isComplete = true, timeAgo = elapsedLabel(initialReport.startedAt), findingsCount = photos.size)
        )

        val finalReport = initialReport.copy(
            finishedAt = System.currentTimeMillis(),
            isRunning = false,
            agentStatuses = finalStatuses,
            resolvedNames = names.distinctBy { it.value.lowercase() },
            resolvedAliases = aliases.distinctBy { it.value.lowercase() },
            linkedEmails = discoveredEmails.distinct(),
            linkedPhones = discoveredPhones.distinct(),
            linkedAccounts = dedupAccounts,
            breachRecords = dedupBreaches,
            totalBreachCount = dedupBreaches.size,
            locations = dedupLocations,
            recoveredPhotos = photos.distinctBy { it.url },
            publicRecords = publicRecords.distinctBy { it.value.lowercase() },
            findings = findings,
            rawMarkdownReport = buildMarkdown(initialReport.investigationId, name, "NAME", finalStatuses, findings)
        )
        onUpdate(finalReport)
        finalReport
    }

    /**
     * Ensures every breach in `BreachReport.breachNames` (including Naz.API, AlienStealerLogs,
     * HudsonRock Infostealer Logs, COMB, and Pastebin Dumps) is represented as a `BreachDetail`
     * card even if it is not listed in the HIBP `BreachCatalog`.
     */
    private fun synthesizeBreachDetails(bo: BreachReport): List<BreachDetail> {
        val out = bo.details.toMutableList()
        bo.breachNames.forEach { rawName ->
            val baseName = rawName.substringBefore(" (").trim()
            val alreadyInCatalog = out.any {
                it.name.equals(baseName, ignoreCase = true) ||
                    rawName.contains(it.name, ignoreCase = true)
            }
            if (!alreadyInCatalog) {
                val dateHint = Regex("""\b(20\d{2}(?:-\d{2}-\d{2})?)\b""").find(rawName)?.groupValues?.get(1)
                val insideParens = rawName.substringAfter("(", "").removeSuffix(")").trim()
                val dataClasses = when {
                    rawName.startsWith("Infostealer Log", ignoreCase = true) ->
                        listOf("Infostealer Malware Log", "Saved Credentials", "System Telemetry")
                    rawName.startsWith("COMB", ignoreCase = true) ->
                        listOf("Email addresses", "Historical Credential Compilation")
                    rawName.startsWith("Public Pastebin", ignoreCase = true) ->
                        listOf("Public Pastebin Dump Mention")
                    insideParens.contains("•") ->
                        insideParens.substringAfter("•").split(",").map { it.trim() }.filter { it.isNotBlank() }
                    else -> listOf("Email addresses", "Exposed breach record")
                }
                out += BreachDetail(
                    name = baseName,
                    breachDate = dateHint,
                    description = rawName,
                    dataClasses = dataClasses,
                    verified = true
                )
            }
        }
        return out.distinctBy { it.name.lowercase() }
    }

    /**
     * Merges accounts by platform + URL while preferring entries with richer details (e.g. Enriched Dossier).
     * Filters out false positives, invalid username formats, root redirects, and generic boilerplate dossiers.
     */
    private fun deduplicateAccounts(accounts: List<PhoneAccountHit>): List<PhoneAccountHit> {
        val validatedAccounts = accounts.filter { hit ->
            val inlineHandle = hit.platform.substringAfter("(@", "").substringBefore(")", "").ifBlank { null }
            !OsintDatasets.isBlockedOrAdultSite(hit.platform.substringBefore(" (@"), hit.url.orEmpty()) &&
            OsintProfileValidator.hasValidProfilePath(hit.url) &&
            OsintProfileValidator.isValidPlatformUsername(
                siteOrTitle = hit.platform,
                username = inlineHandle,
                url = hit.url
            ) &&
            !OsintProfileValidator.isBoilerplateOrMismatchedDossier(
                siteOrTitle = hit.platform,
                handle = inlineHandle,
                scrapedName = null,
                scrapedBio = null,
                details = hit.detail
            )
        }
        val map = LinkedHashMap<String, PhoneAccountHit>()
        for (acc in validatedAccounts) {
            val key = OsintProfileValidator.canonicalPlatformKey(acc.platform, acc.url)
            val existing = map[key]
            if (existing == null) {
                map[key] = acc
            } else {
                val preferNew = (acc.status == "Enriched Dossier" && existing.status != "Enriched Dossier") ||
                    (acc.status == existing.status && acc.detail.length > existing.detail.length)
                if (preferNew) {
                    map[key] = acc
                }
            }
        }
        return map.values.sortedWith(
            compareByDescending<PhoneAccountHit> { it.status == "Enriched Dossier" }
                .thenByDescending { it.confirmed }
                .thenBy { it.platform.lowercase() }
        )
    }

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun hostOf(url: String): String =
        runCatchingCancellable { java.net.URI(url).host?.removePrefix("www.") }.getOrNull() ?: "Web Source"

    private fun mergeWorkstationMessaging(
        fastApi: FastApiPhoneResult?,
        e164: String,
        messaging: MutableList<MessagingAppLinkage>,
        accounts: MutableList<PhoneAccountHit>,
        names: MutableList<AttributedValue>,
        aliases: MutableList<AttributedValue>,
        findings: MutableList<SourcedFinding>
    ) {
        val digits = e164.removePrefix("+")
        val phoneLink = "tg://resolve?phone=$digits"
        val existingTgIndex = messaging.indexOfFirst { it.platform.equals("Telegram", ignoreCase = true) }

        if (fastApi == null || !fastApi.serverReachable) {
            if (existingTgIndex < 0) {
                messaging += MessagingAppLinkage(
                    platform = "Telegram",
                    status = "MTProto check unavailable — Workstation FastAPI bridge unreachable",
                    checkUrl = phoneLink,
                    verifiedPresence = false
                )
            }
            findings += SourcedFinding(
                category = "Registration",
                claim = "Telegram MTProto check could not run because the Workstation FastAPI bridge was unreachable",
                sourceName = "Workstation FastAPI Bridge",
                confidence = ConfidenceLevel.LOW
            )
            return
        }

        if (!fastApi.tgRegistered) {
            val notLinked = MessagingAppLinkage(
                platform = "Telegram",
                status = "No account linked to this number (MTProto contact check)",
                checkUrl = phoneLink,
                verifiedPresence = false,
                absentConfirmed = true
            )
            if (existingTgIndex >= 0) messaging[existingTgIndex] = notLinked else messaging += notLinked
            findings += SourcedFinding(
                category = "Registration",
                claim = "Telegram: no registered account linked to $e164",
                sourceName = "Workstation FastAPI Bridge (MTProto)",
                confidence = ConfidenceLevel.HIGH
            )
        } else {
            val details = buildList {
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
                fastApi.tgBirthday?.let { add("DOB: $it") }
                fastApi.tgBusinessLocation?.let { add("Business Loc: $it") }
                if (fastApi.tgCommonChatsCount > 0) add("Shared Groups: ${fastApi.tgCommonChatsCount}")
                if (fastApi.tgHasPinnedStories) add("Stories: Active/Pinned")
                if (fastApi.tgIsPremium) add("Badge: Telegram Premium")
                if (fastApi.tgIsVerified) add("Badge: Verified")
                if (fastApi.tgIsScam || fastApi.tgIsFake) add("ALERT: Flagged Scam/Fake")
            }.joinToString(" • ")

            val deepLink = when {
                !fastApi.tgUsername.isNullOrBlank() -> "tg://resolve?domain=${fastApi.tgUsername}"
                fastApi.tgUserId != null -> "tg://openmessage?user_id=${fastApi.tgUserId}"
                else -> phoneLink
            }

            val verifiedTg = MessagingAppLinkage(
                platform = "Telegram",
                status = "Verified via MTProto Contact Sync",
                displayName = details.ifBlank { "Registered Telegram User" },
                bioOrStatus = fastApi.tgBio,
                checkUrl = deepLink,
                verifiedPresence = true,
                linkOnly = false,
                avatarBase64 = fastApi.tgPhotoBase64
            )
            if (existingTgIndex >= 0) messaging[existingTgIndex] = verifiedTg else messaging += verifiedTg

            accounts += PhoneAccountHit(
                platform = fastApi.tgUsername?.let { "Telegram (@$it)" } ?: "Telegram",
                status = "Verified via MTProto",
                detail = details.ifBlank { "Registered Telegram user with no public profile fields" },
                url = fastApi.tgUsername?.let { "https://t.me/$it" },
                confirmed = true
            )

            fastApi.tgFullName?.let { fullName ->
                names += AttributedValue(fullName, "Telegram MTProto")
                findings += SourcedFinding(
                    category = "Identity",
                    claim = "Telegram Display Name: $fullName",
                    sourceName = "Workstation FastAPI Bridge (MTProto)",
                    sourceUrl = fastApi.tgUsername?.let { "https://t.me/$it" },
                    confidence = ConfidenceLevel.HIGH
                )
            }
            fastApi.tgUsername?.let { username ->
                aliases += AttributedValue("@$username", "Telegram MTProto")
                findings += SourcedFinding(
                    category = "Registration",
                    claim = "Telegram account @$username is registered to $e164",
                    sourceName = "Workstation FastAPI Bridge (MTProto)",
                    sourceUrl = "https://t.me/$username",
                    confidence = ConfidenceLevel.HIGH
                )
            }
            fastApi.tgBio?.let { bio ->
                findings += SourcedFinding(
                    category = "Identity",
                    claim = "Telegram Bio: $bio",
                    sourceName = "Workstation FastAPI Bridge (MTProto)",
                    confidence = ConfidenceLevel.HIGH
                )
            }
            fastApi.tgLastSeen?.let { lastSeen ->
                findings += SourcedFinding(
                    category = "Telemetry",
                    claim = "Telegram Last Seen: $lastSeen",
                    sourceName = "Workstation FastAPI Bridge (MTProto)",
                    confidence = ConfidenceLevel.HIGH
                )
            }
            if (fastApi.tgIsScam || fastApi.tgIsFake) {
                findings += SourcedFinding(
                    category = "Risk",
                    claim = "Telegram account is flagged as ${if (fastApi.tgIsScam) "scam" else "fake"}",
                    sourceName = "Workstation FastAPI Bridge (MTProto)",
                    confidence = ConfidenceLevel.HIGH
                )
            }
        }

        fastApi.signalDeepLink?.let { link ->
            if (messaging.none { it.platform.equals("Signal", ignoreCase = true) }) {
                messaging += MessagingAppLinkage(
                    platform = "Signal",
                    status = "Chat link only — Signal presence is not checked",
                    checkUrl = link,
                    verifiedPresence = false,
                    linkOnly = true
                )
            }
        }
        fastApi.viberDeepLink?.let { link ->
            if (messaging.none { it.platform.equals("Viber", ignoreCase = true) }) {
                messaging += MessagingAppLinkage(
                    platform = "Viber",
                    status = "Chat link only — Viber presence is not checked",
                    checkUrl = link,
                    verifiedPresence = false,
                    linkOnly = true
                )
            }
        }
    }

    private suspend fun searchNameRegistries(name: String): RegistrySearchReport? =
        withTimeoutOrNull(30_000L) {
            runCatchingCancellable { NameRegistries.search(name) }.getOrNull()
        }

    /** Adds Offshore Leaks, SEC EDGAR, NPPES and Wikidata results to a Pilot report. */
    private fun appendNameRegistryFindings(
        report: RegistrySearchReport?,
        publicRecords: MutableList<AttributedValue>,
        findings: MutableList<SourcedFinding>
    ) {
        if (report == null) return
        report.offshoreLeaks.forEach { hit ->
            val desc = if (hit.description.isNotBlank()) " — ${hit.description.take(160)}" else ""
            val detail = "Offshore Leaks (${hit.recordType}): ${hit.name}$desc"
            publicRecords += AttributedValue(detail, "ICIJ Offshore Leaks")
            findings += SourcedFinding(
                category = "Public Record",
                claim = detail,
                sourceName = "ICIJ Offshore Leaks",
                sourceUrl = hit.url,
                confidence = if (hit.match) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM
            )
        }
        report.secEdgar.forEach { hit ->
            val date = hit.filingDate?.let { ", $it" }.orEmpty()
            val desc = if (hit.description.isNotBlank()) " — ${hit.description.take(100)}" else ""
            val detail = "SEC EDGAR filing (Form ${hit.form}$date): ${hit.parties.take(2).joinToString(" / ")}$desc"
            publicRecords += AttributedValue(detail, "SEC EDGAR")
            findings += SourcedFinding(
                category = "Public Record",
                claim = detail,
                sourceName = "SEC EDGAR full-text search",
                sourceUrl = hit.url,
                confidence = ConfidenceLevel.MEDIUM
            )
        }
        report.nppes.forEach { hit ->
            val parts = buildList {
                add("NPPES NPI ${hit.npi}: ${hit.displayName}")
                hit.specialty?.let { add(it) }
                hit.location?.let { add(it) }
                hit.phone?.let { add("tel $it") }
                hit.enumerationDate?.let { add("enumerated $it") }
                if (hit.status.isNotBlank()) add("status ${hit.status}")
            }
            val detail = parts.joinToString(" • ")
            publicRecords += AttributedValue(detail, "NPPES NPI Registry")
            findings += SourcedFinding(
                category = "Public Record",
                claim = detail,
                sourceName = "NPPES NPI Registry",
                sourceUrl = hit.url,
                confidence = ConfidenceLevel.MEDIUM
            )
        }
        report.wikidata.forEach { hit ->
            val desc = if (hit.description.isNotBlank()) " — ${hit.description.take(140)}" else ""
            val detail = "Wikidata ${hit.id}: ${hit.label}$desc"
            publicRecords += AttributedValue(detail, "Wikidata")
            findings += SourcedFinding(
                category = "Public Record",
                claim = detail,
                sourceName = "Wikidata entity search",
                sourceUrl = hit.url,
                confidence = ConfidenceLevel.MEDIUM
            )
        }
        if (report.checkedCount > 0) {
            findings += SourcedFinding(
                category = "Public Record",
                claim = "Public registries for \"${report.name}\": ${report.offshoreLeaks.size} Offshore Leaks hit(s), ${report.secEdgar.size} SEC filing(s), ${report.nppes.size} NPI record(s), ${report.wikidata.size} Wikidata entit(ies). A name match is a lead, not proof of identity.",
                sourceName = "Public registries",
                confidence = ConfidenceLevel.MEDIUM
            )
        }
    }

    private fun buildMarkdown(
        id: String,
        target: String,
        type: String,
        agents: List<PilotAgentStatus>,
        findings: List<SourcedFinding>,
        messaging: List<MessagingAppLinkage> = emptyList()
    ): String = buildString {
        appendLine("# OSINT Pilot — Automated Intelligence Investigation Report")
        appendLine("**Investigation ID:** #$id")
        appendLine("**Target:** `$target` ($type)")
        appendLine("**Generated:** ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        appendLine("**Platform:** OSINT Pilot On-Device Autonomous Engine")
        appendLine()
        appendLine("---")
        appendLine()
        appendLine("## Agent Status & Investigation Timeline")
        agents.forEach { agent ->
            appendLine("- **${agent.agentName}** [${agent.question}]: ${agent.statusText} (${agent.countBadge ?: "Completed"})")
        }
        appendLine()
        if (messaging.isNotEmpty()) {
            appendLine("## Messaging & Telegram Intelligence (FastAPI Bridge)")
            messaging.forEach { app ->
                appendLine("- **${app.platform}** [${app.statusLabel}]: ${app.status}")
                app.displayName?.takeIf { it.isNotBlank() }?.let { appendLine("  - Profile: $it") }
                app.bioOrStatus?.takeIf { it.isNotBlank() }?.let { appendLine("  - Bio: $it") }
                appendLine("  - Link: ${app.checkUrl}")
            }
            appendLine()
        }
        appendLine("---")
        appendLine()
        appendLine("## Sourced Findings (${findings.size} Total)")
        findings.groupBy { it.category }.forEach { (cat, items) ->
            appendLine("### $cat (${items.size})")
            items.forEach { f ->
                val link = if (f.sourceUrl != null) " [Source Link](${f.sourceUrl})" else ""
                appendLine("- [${f.confidence}] **${f.sourceName}**: ${f.claim}$link")
            }
            appendLine()
        }
        appendLine("---")
        appendLine("*Report certified and compiled by OSINT Pilot*")
    }
}

object OsintProfileValidator {

    private val GENERIC_BOILERPLATE_MARKERS = listOf(
        "calendly connects and simplifies",
        "your personal flight logbook",
        "keeping track on where and how you have flown",
        "log in to see",
        "page not found",
        "sign up for free",
        "couldn't find this page",
        "the link you followed may be broken",
        "error 404",
        "sorry, the page you were looking for doesn't exist",
        "try going to duolingo.com",
        "free adult live webcams"
    )

    fun canonicalPlatformKey(siteOrTitle: String, url: String?): String {
        val raw = siteOrTitle
            .substringBefore(" (@")
            .substringBefore(" (via ")
            .substringBefore(" (")
            .trim()
            .lowercase()
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("my.")

        return when {
            raw in listOf("twitter", "twitter.com", "x", "x.com") -> "x_twitter"
            raw.startsWith("twitch") -> "twitch"
            raw.startsWith("chess") -> "chess.com"
            raw.startsWith("mastodon") -> "mastodon"
            raw.startsWith("duolingo") -> "duolingo"
            raw.startsWith("bluesky") || raw.contains("bsky") -> "bluesky"
            raw.startsWith("telegram") || raw == "t.me" -> "telegram"
            raw.startsWith("soundcloud") -> "soundcloud"
            raw.startsWith("snapchat") -> "snapchat"
            raw.startsWith("lichess") -> "lichess"
            raw.isNotBlank() -> raw.removeSuffix(".com").removeSuffix(".org").removeSuffix(".tv")
            else -> url?.lowercase()?.substringAfter("://")?.substringBefore("/")?.removePrefix("www.").orEmpty()
        }
    }

    fun cleanDisplayName(rawName: String?, platform: String): String? {
        if (rawName.isNullOrBlank()) return null
        val cleaned = rawName
            .replace(Regex("""(?i)^steam community\s*::\s*"""), "")
            .replace(Regex("""(?i)\s*[—\-|•]\s*(dev community profile|strava athlete profile|linktree|duolingo|tiktok|soundcloud).*$"""), "")
            .replace(Regex("""(?i)\s*\|\s*linktree$"""), "")
            .trim()
        if (cleaned.length <= 2) return null
        return cleaned
    }

    private val NON_LEGAL_NAME_TOKENS = setOf(
        "dj", "mc", "lil", "big", "king", "queen", "lord", "lady", "sir",
        "mr", "mrs", "ms", "dr", "prof", "the", "real", "official", "itz",
        "iam", "its", "gaming", "gamer", "tv", "yt", "ttv", "uk", "usa",
        "vip", "pro", "bot", "dev", "admin", "user", "anon", "crypto", "nft"
    )

    fun isPlausibleRealPersonName(
        candidate: String,
        targetUsername: String,
        allowHandleSpelling: Boolean = false
    ): Boolean {
        val trimmed = candidate.trim()
        if (' ' !in trimmed) return false
        if (trimmed.any { it.isDigit() || it in listOf(':', '|', '(', ')', '[', ']', '@', '_', '/', '-', '.') }) return false

        val words = trimmed.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.size !in 2..3) return false

        // Require at least 3 letters per word (filters out "Dj", "CJ", initials, etc.)
        if (words.any { it.length < 3 }) return false

        // Reject stage names, titles, and handle keywords
        if (words.any { it.lowercase() in NON_LEGAL_NAME_TOKENS }) return false

        // Reject if the spaced name simply spells the username
        val collapsedName = trimmed.lowercase().filter { it.isLetter() }
        val handleLetters = targetUsername.lowercase().filter { it.isLetter() }
        if (!allowHandleSpelling && (collapsedName == handleLetters || handleLetters.startsWith(collapsedName))) {
            return false
        }
        return true
    }

    fun isValidPlatformUsername(siteOrTitle: String, username: String?, url: String?): Boolean {
        val lowerSite = siteOrTitle.lowercase()
        val candidate = username?.trim()?.removePrefix("@")
            ?: extractHandleFromUrl(url)
            ?: return true

        if (candidate.isBlank()) return false

        return when {
            lowerSite.contains("strava") -> !candidate.contains(".") && !candidate.contains(" ")
            lowerSite.contains("flightradar") -> Regex("^[a-zA-Z0-9_]{3,20}$").matches(candidate)
            lowerSite.contains("calendly") || lowerSite.contains("calendy") -> {
                !candidate.contains(".") && Regex("^[a-zA-Z0-9_-]{3,60}$").matches(candidate)
            }
            else -> true
        }
    }

    fun hasValidProfilePath(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val clean = url.trim().lowercase().removeSuffix("/")
        val pathAfterDomain = clean.substringAfter("://", "").substringAfter("/", "")
        if (pathAfterDomain.isBlank()) return false
        if (clean.contains("strava.com/athletes/") && pathAfterDomain.substringAfterLast("/").contains(".")) {
            return false
        }
        return true
    }

    fun isBoilerplateOrMismatchedDossier(
        siteOrTitle: String,
        handle: String?,
        scrapedName: String?,
        scrapedBio: String?,
        details: String?
    ): Boolean {
        val combined = listOfNotNull(scrapedName, scrapedBio, details)
            .joinToString(" ")
            .lowercase()

        if (GENERIC_BOILERPLATE_MARKERS.any { combined.contains(it) }) {
            return true
        }

        val lowerSite = siteOrTitle.lowercase()
        val cleanHandle = handle?.trim()?.removePrefix("@")?.lowercase().orEmpty()

        // Guard against Duolingo prefix search returning a different user (e.g. "example_user_two" for "example_user")
        if (lowerSite.contains("duolingo") && cleanHandle.isNotBlank()) {
            val checkName = scrapedName?.trim()?.lowercase().orEmpty()
            if (checkName.isNotBlank() && checkName != cleanHandle && checkName.startsWith(cleanHandle)) {
                return true
            }
            if (details != null && details.lowercase().contains("name: ${cleanHandle}") &&
                !details.lowercase().contains("name: $cleanHandle •") &&
                Regex("""name:\s*${Regex.escape(cleanHandle)}[a-z0-9_]+""").containsMatchIn(details.lowercase())
            ) {
                return true
            }
        }

        if (lowerSite.contains("strava") && cleanHandle.contains(".")) {
            return true
        }
        if (lowerSite.contains("strava") && !scrapedName.isNullOrBlank() && cleanHandle.isNotBlank()) {
            val athleteName = scrapedName.substringBefore("|").trim().lowercase()
            val handleTokens = cleanHandle.split(".", "_", "-").filter { it.length >= 3 }
            if (handleTokens.size >= 2 && athleteName.contains(" ") && !athleteName.contains(handleTokens.last())) {
                return true
            }
        }

        return false
    }

    private fun extractHandleFromUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val path = url.trim().removeSuffix("/").substringAfter("://", "").substringAfter("/", "")
        if (path.isBlank()) return null
        return path.substringAfterLast("/").takeIf { it.isNotBlank() }
    }
}

object OsintAiSynthesizer {
    // Reads Gemini key securely from secrets.properties via BuildConfig (never committed to Git)
    private val LOCAL_GEMINI_API_KEY = BuildConfig.GEMINI_API_KEY
    private const val WORKSTATION_AI_URL = "http://192.168.1.190:8099/api/v1/pilot-ai-synthesis"

    suspend fun enrichReportWithAi(report: PilotInvestigationReport): PilotInvestigationReport {
        val (summary, risk) = withTimeoutOrNull(12_000L) {
            withContext(Dispatchers.IO) { requestAiSummary(report) }
        } ?: buildLocalFallbackSummary(report)

        val aiAgentStatus = PilotAgentStatus(
            agentId = "agent_ai",
            agentName = "AI Analyst",
            question = "What is the overall intelligence verdict?",
            statusText = summary,
            countBadge = "AI: $risk",
            isRunning = false,
            isComplete = true,
            timeAgo = elapsedLabel(report.startedAt),
            findingsCount = 1
        )
        val aiFinding = SourcedFinding(
            category = "AI Synthesis",
            claim = "[$risk EXPOSURE] $summary",
            sourceName = "OSINT Pilot AI Analyst",
            confidence = ConfidenceLevel.MEDIUM
        )

        return report.copy(
            aiSummary = summary,
            aiRiskLevel = risk,
            agentStatuses = listOf(aiAgentStatus) + report.agentStatuses,
            findings = listOf(aiFinding) + report.findings
        )
    }

    private fun buildLocalFallbackSummary(report: PilotInvestigationReport): Pair<String, String> {
        val risk = when {
            report.totalBreachCount >= 5 -> "HIGH"
            report.totalBreachCount >= 1 || report.linkedAccounts.size >= 15 -> "MEDIUM"
            else -> "LOW"
        }
        val primaryName = report.resolvedNames.firstOrNull()?.value ?: report.target
        val summary = "Target '${report.target}' ($primaryName) resolved across ${report.linkedAccounts.size} verified platforms " +
            "with ${report.totalBreachCount} credential/breach exposures and ${report.publicRecords.size} public records. " +
            "Overall digital footprint and credential exposure classified as $risk."
        return summary to risk
    }

    private fun requestAiSummary(report: PilotInvestigationReport): Pair<String, String>? {
        val namesStr = report.resolvedNames.take(5).joinToString(", ") { "${it.value} (${it.source})" }.ifBlank { "None" }
        val accountsStr = report.linkedAccounts.take(15).joinToString(", ") { it.platform }.ifBlank { "None" }
        val breachesStr = report.breachRecords.take(8).joinToString(", ") { it.name }.ifBlank { "None" }
        val locationsStr = report.locations.take(5).joinToString(", ") { it.value }.ifBlank { "None" }
        val topFindingsStr = report.findings.take(10).joinToString("; ") { "${it.sourceName}: ${it.claim}" }

        // 1. Try direct Gemini API if LOCAL_GEMINI_API_KEY is set
        if (LOCAL_GEMINI_API_KEY.isNotBlank()) {
            runCatchingCancellable {
                val prompt = "You are an OSINT analyst. Write a concise 2-to-3 sentence intelligence summary of this target " +
                    "based strictly on the verified findings below, then state a risk/exposure level (LOW, MEDIUM, or HIGH).\n" +
                    "Target: ${report.target} (${report.detectedType})\n" +
                    "Resolved Names: $namesStr\n" +
                    "Confirmed Accounts (${report.linkedAccounts.size}): $accountsStr\n" +
                    "Breaches (${report.totalBreachCount}): $breachesStr\n" +
                    "Locations: $locationsStr\n" +
                    "Findings: $topFindingsStr"

                val bodyJson = org.json.JSONObject().apply {
                    put("contents", org.json.JSONArray().put(
                        org.json.JSONObject().put("parts", org.json.JSONArray().put(
                            org.json.JSONObject().put("text", prompt)
                        ))
                    ))
                }.toString()

                val url = java.net.URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("x-goog-api-key", LOCAL_GEMINI_API_KEY)
                }
                try {
                    conn.outputStream.use { it.write(bodyJson.toByteArray()) }
                    val code = conn.responseCode
                    if (code == 200) {
                        val respText = conn.inputStream.bufferedReader().readText()
                        val json = org.json.JSONObject(respText)
                        val text = json.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text", "")
                            ?.trim()
                            .orEmpty()
                        if (text.isNotBlank()) {
                            val upper = text.uppercase()
                            val risk = if ("HIGH" in upper) "HIGH" else if ("MEDIUM" in upper) "MEDIUM" else "LOW"
                            android.util.Log.d("OsintAiSynthesizer", "Gemini synthesis succeeded (risk=$risk)")
                            return text to risk
                        }
                    } else {
                        val errText = conn.errorStream?.bufferedReader()?.readText() ?: ""
                        android.util.Log.w("OsintAiSynthesizer", "Gemini API HTTP $code: $errText")
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }

        // 2. Otherwise query the Linux Mint Workstation Bridge (192.168.1.190:8099)
        return runCatchingCancellable {
            val payload = org.json.JSONObject().apply {
                put("target", report.target)
                put("target_type", report.detectedType.name)
                put("names", namesStr)
                put("account_count", report.linkedAccounts.size)
                put("accounts", accountsStr)
                put("breach_count", report.totalBreachCount)
                put("breaches", breachesStr)
                put("locations", locationsStr)
                put("top_findings", topFindingsStr)
            }.toString()

            val url = java.net.URL(WORKSTATION_AI_URL)
            val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4000
                readTimeout = 6000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray()) }
                if (conn.responseCode == 200) {
                    val respText = conn.inputStream.bufferedReader().readText()
                    val json = org.json.JSONObject(respText)
                    if (json.optBoolean("enabled", false)) {
                        val summary = json.optString("summary", "").trim()
                        val risk = json.optString("risk_level", "LOW").trim()
                        if (summary.isNotBlank()) return summary to risk
                    }
                }
                null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}

