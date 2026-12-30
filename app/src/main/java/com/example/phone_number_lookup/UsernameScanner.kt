package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Live username enumeration across the merged site databases.
 *
 * Every row in the merged list is an *actual scan*: we send a real HTTP request to the
 * site's documented check endpoint and classify the response. Nothing here just opens
 * a browser tab.
 *
 * Coverage comes from [OsintDatasets], which merges the community lists the Termux
 * tools use (WhatsMyName + Sherlock + Tookie-OSINT). A site appearing in more than one
 * list is probed once.
 *
 * Accuracy measures:
 *  - Sites are scanned in [SitePriority] order, so Quick/Standard scans cover popular sites
 *    instead of whichever categories sort first alphabetically.
 *  - Every hit is re-checked with a made-up username ([HitVerifier]). A site that says
 *    "found" for that too answers yes to everything, so its hit is discarded.
 *  - [scanWithVariants] also tries likely spellings of the handle on the most popular sites.
 */
data class UsernameHit(
    val site: String,
    val category: String,
    val source: String,
    val profileUrl: String,
    val statusCode: Int = 200,
    val finalUrl: String = "",
    val evidence: String = "Matched a site-specific positive marker",
    val confidence: String = "Medium",
    val verificationStatus: String = "Matched",
    /** The spelling that produced this hit (differs from the typed name for variant matches). */
    val queriedName: String = ""
) {
    /** True when the hit is on an adult site. Adult hits are listed before other hits. */
    val isAdult: Boolean get() = OsintDatasets.isAdultCategory(category)
}

/** Adult hits first, then the rest by category and site name. */
internal val ADULT_FIRST_HIT_ORDER: Comparator<UsernameHit> =
    compareBy({ if (it.isAdult) 0 else 1 }, { it.category.lowercase() }, { it.site.lowercase() })

data class UsernameScanOutcome(
    val sitesChecked: Int,
    val confirmed: List<UsernameHit>,
    /** How many sites each source contributed to the merged database. */
    val datasetSizes: Map<String, Int> = emptyMap(),
    /** How many sites gave no usable answer (same as [issues].size). */
    val unreachable: Int = 0,
    /** Sites that said "found" even for a made-up username, so their hits were thrown away. */
    val discarded: List<String> = emptyList(),
    /** Every spelling that was searched, original first. */
    val namesChecked: List<String> = emptyList(),
    /** Sites that couldn't be checked automatically, with the reason, so they can be retried or opened by hand. */
    val issues: List<SiteIssue> = emptyList(),
    /** Canonical site names that returned a definitive FOUND or NOT_FOUND answer. */
    val answeredSites: Set<String> = emptySet(),
    /** Canonical SiteKeys that returned a definitive FOUND or NOT_FOUND answer. */
    val answeredKeys: Set<String> = emptySet()
) {
    val databasesLoaded: Boolean get() = sitesChecked > 0
}

data class UsernameRetryOutcome(
    val confirmed: List<UsernameHit> = emptyList(),
    val issues: List<SiteIssue> = emptyList(),
    val discarded: List<String> = emptyList()
)

object UsernameScanner {

    /** How many sites each bundled database is currently contributing. */
    fun datasetBreakdown(): Map<String, Int> =
        OsintDatasets.cachedUsernameBreakdown()

    internal class SiteScan(
        val hits: List<UsernameHit>,
        val discarded: List<String>,
        val issues: List<SiteIssue>,
        val answeredSites: Set<String>,
        val answeredKeys: Set<String>
    )

    /**
     * Failures where a second request shaped like a same-site page visit sometimes gets through.
     * Bot-check pages are not retried: [ResilientProbe] already reports them as blocked instead
     * of working around them.
     */
    private val HEADER_RETRY = setOf(
        ProbeFailure.FORBIDDEN, ProbeFailure.RATE_LIMITED,
        ProbeFailure.SERVER_ERROR, ProbeFailure.HTTP_ERROR
    )

    /** Failures where the site did answer, but the answer needs a positive control to interpret. */
    private val CONTROL_CHECK = setOf(ProbeFailure.INCONCLUSIVE, ProbeFailure.HTTP_ERROR)

    private fun hasKnownAccount(site: SiteProbe, name: String): Boolean {
        val known = site.knownAccount
        return !known.isNullOrBlank() && !known.equals(name, ignoreCase = true)
    }

    private fun coolingDownResult(site: SiteProbe, name: String): ProbeResult = ProbeResult(
        site = site,
        verdict = ProbeVerdict.UNKNOWN,
        profileUrl = OsintDatasets.profileUrlFor(site, name),
        statusCode = 429,
        evidence = "Rate-limited: this site is cooling down after a 429",
        failure = ProbeFailure.RATE_LIMITED
    )

    /** Same probe, but sent the way a browser would when following a link within the site. */
    private fun sameOriginVariant(site: SiteProbe): SiteProbe {
        val origin = runCatchingCancellable {
            java.net.URI(site.urlTemplate.replace("{account}", "x"))
        }.getOrNull()?.takeIf { !it.host.isNullOrBlank() }?.let { "${it.scheme ?: "https"}://${it.host}/" }
        val extra = LinkedHashMap<String, String>()
        extra["User-Agent"] = ScanHttp.BROWSER_PROFILES[1].userAgent
        if (origin != null) {
            extra["Referer"] = origin
            extra["Sec-Fetch-Site"] = "same-origin"
        }
        return site.copy(headers = extra + site.headers)
    }

    /**
     * Gives an unanswered site one more, differently-shaped chance before it is reported:
     *  1. 403 / 429 / 5xx / odd 4xx: wait out a short back-off (before taking a concurrency
     *     slot), then retry as a same-site navigation (Referer + a different browser
     *     identity). Some sites only refuse cold, referer-less hits.
     *  2. A page without the expected marker (or an odd 4xx): load the dataset's known-existing
     *     account. If that one shows the marker, the probe works and this user's page genuinely
     *     isn't a profile, so it is NOT_FOUND with that evidence. If the known account also fails,
     *     the site definition is out of date and the site stays reported.
     * Timeouts already got their one longer retry inside [ResilientProbe], and bot-check pages
     * are reported as blocked rather than retried, so neither gets a further request here.
     * Nothing is ever marked "not found" without a real answer from the site.
     */
    private suspend fun recoverIfNeeded(
        first: ProbeResult,
        name: String,
        semaphore: Semaphore
    ): ProbeResult {
        if (first.verdict != ProbeVerdict.UNKNOWN) return first
        val failure = first.failure
        val retrySameOrigin = failure in HEADER_RETRY
        val checkKnownAccount = failure == ProbeFailure.INCONCLUSIVE && hasKnownAccount(first.site, name)
        if (!retrySameOrigin && !checkKnownAccount) return first

        if (retrySameOrigin) {
            val backoffKind = if (failure == ProbeFailure.RATE_LIMITED) ProbeFailure.RATE_LIMITED else ProbeFailure.SERVER_ERROR
            delay(ResilientProbe.backoffMs(backoffKind))
        }
        val hostKey = HostGate.hostKey(first.site.urlTemplate)
        if (retrySameOrigin && HostGate.cooldownLeftMs(hostKey) > 0L) return first

        var current = first
        if (retrySameOrigin) {
            val retried = HostGate.runOrNull(hostKey) {
                semaphore.withPermit {
                    OsintDatasets.evaluate(sameOriginVariant(first.site), name, timeoutMs = 10_000)
                        .copy(site = first.site)
                }
            } ?: return first
            if (retried.verdict != ProbeVerdict.UNKNOWN) {
                return retried.copy(evidence = retried.evidence + " • answered on same-site retry")
            }
            current = retried
        }

        if (current.failure in CONTROL_CHECK && hasKnownAccount(first.site, name)) {
            val known = first.site.knownAccount!!
            val control = HostGate.runOrNull(hostKey) {
                semaphore.withPermit { OsintDatasets.evaluate(first.site, known, timeoutMs = 10_000) }
            }
            if (control?.verdict == ProbeVerdict.FOUND) {
                return current.copy(
                    verdict = ProbeVerdict.NOT_FOUND,
                    failure = null,
                    evidence = "Known account \"$known\" shows the profile marker; this name does not " +
                        "(HTTP ${current.statusCode})"
                )
            }
        }
        return current
    }

    /** One site's final answer, plus its control probe when the first answer was a hit. */
    private class ProbedSite(val result: ProbeResult, val control: ProbeResult? = null)

    /**
     * Probes [sites] for [name], then control-checks every hit. Each site's first check,
     * recovery and control probe run inline so a slow site never holds up a whole extra
     * phase, and the recovery back-off wait runs before a concurrency slot is taken.
     */
    internal suspend fun scanSites(
        sites: List<SiteProbe>,
        name: String,
        concurrency: Int,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): SiteScan = withContext(Dispatchers.IO) {
        scanSitesOnIo(sites, name, concurrency, onProgress)
    }

    private suspend fun scanSitesOnIo(
        sites: List<SiteProbe>,
        name: String,
        concurrency: Int,
        onProgress: (done: Int, total: Int) -> Unit
    ): SiteScan = coroutineScope {
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        // One unit per site, covering its first check, recovery and control probe, so
        // progress never reaches 100% while any site answer is still being settled.
        val total = sites.size
        val doneUnits = AtomicInteger(0)
        fun reportProgress() {
            onProgress(doneUnits.incrementAndGet(), total)
        }

        val probed = sites.map { site ->
            async {
                val result = scanOneSite(site, name, semaphore)
                reportProgress()
                result
            }
        }.awaitAll()
        val results = probed.map { it.result }

        // A domain that no longer resolves cannot host a profile. Only trust that when other
        // sites did answer, so a phone that is simply offline still sees its failures.
        val networkUp = results.count {
            it.verdict != ProbeVerdict.UNKNOWN && it.statusCode > 0 && !it.evidence.startsWith("Filtered out: invalid")
        } >= 5

        val answeredResults = results.filter { it.verdict != ProbeVerdict.UNKNOWN }
        val answeredSites = answeredResults
            .flatMap { listOf(PythonOsintBridge.canonicalSiteKey(it.site.name), PythonOsintBridge.canonicalUrlHostKey(it.profileUrl)) }
            .filter { it.isNotEmpty() }
            .toSet()
        val answeredKeys = answeredResults
            .mapNotNull { SiteKey.of(it.profileUrl).takeIf(String::isNotEmpty) }
            .toSet()

        val issues = results
            .filter {
                it.verdict == ProbeVerdict.UNKNOWN &&
                    !OsintDatasets.isDeadOrBlockedSite(it.site.name, it.site.urlTemplate, it.site.profileTemplate) &&
                    !(networkUp && it.failure == ProbeFailure.NETWORK && it.evidence.contains("(DNS)"))
            }
            .map { SiteIssue(it.site.name, it.profileUrl, it.failure ?: ProbeFailure.INCONCLUSIVE, it.evidence) }
            .filterNot { iss ->
                PythonOsintBridge.canonicalSiteKey(iss.site) in answeredSites ||
                    PythonOsintBridge.canonicalUrlHostKey(iss.profileUrl) in answeredSites ||
                    SiteKey.of(iss.profileUrl).let { k -> k.isNotEmpty() && k in answeredKeys }
            }

        val kept = ArrayList<UsernameHit>()
        val dropped = ArrayList<String>()
        probed.forEach { site ->
            val hit = site.result
            if (hit.verdict != ProbeVerdict.FOUND) return@forEach
            val control = site.control ?: coolingDownResult(hit.site, name)
            when (HitVerifier.controlOutcome(control.verdict)) {
                HitVerifier.ControlOutcome.DISCARDED -> dropped += hit.site.name
                HitVerifier.ControlOutcome.PASSED -> kept += toHit(hit, name)
                // A control that could not answer must not turn a hit into a confirmed match.
                HitVerifier.ControlOutcome.INCONCLUSIVE -> kept += toHit(hit, name, controlInconclusive = true)
            }
        }

        SiteScan(
            hits = kept,
            discarded = dropped,
            issues = issues,
            answeredSites = answeredSites,
            answeredKeys = answeredKeys
        )
    }

    /** First probe, optional recovery, and (for a hit) its control probe for one site. */
    private suspend fun scanOneSite(
        site: SiteProbe,
        name: String,
        semaphore: Semaphore
    ): ProbedSite {
        if (!isValidSiteUsername(site.name, name) ||
            OsintDatasets.isDeadOrBlockedSite(site.name, site.urlTemplate, site.profileTemplate)
        ) {
            return ProbedSite(
                ProbeResult(
                    site = site,
                    verdict = ProbeVerdict.NOT_FOUND,
                    profileUrl = OsintDatasets.profileUrlFor(site, name),
                    statusCode = 200,
                    evidence = "Filtered out: invalid or dead site for ${site.name}"
                )
            )
        }
        val hostKey = HostGate.hostKey(site.urlTemplate)
        if (ScanFilterConfig.isManualOnlyHost(hostKey) || ScanFilterConfig.isManualOnlyHost(site.name)) {
            val pUrl = OsintDatasets.profileUrlFor(site, name)
            return ProbedSite(
                ProbeResult(
                    site = site,
                    verdict = ProbeVerdict.UNKNOWN,
                    profileUrl = pUrl,
                    statusCode = 403,
                    evidence = "Manual check required for login-walled target",
                    failure = ProbeFailure.CHALLENGE
                )
            )
        }

        // Space out requests to the same website first, then take a concurrency slot.
        // The deadline covers only the request itself, never the wait for a slot.
        var result = HostGate.runOrNull(hostKey) {
            semaphore.withPermit {
                withTimeoutOrNull(PROBE_DEADLINE_MS) {
                    ResilientProbe.evaluate(site, name, timeoutMs = 6_000)
                } ?: ProbeResult(
                    site = site,
                    verdict = ProbeVerdict.UNKNOWN,
                    profileUrl = OsintDatasets.profileUrlFor(site, name),
                    statusCode = -1,
                    evidence = "No answer before the probe deadline",
                    failure = ProbeFailure.NETWORK
                )
            }
        } ?: coolingDownResult(site, name)

        // Give an unanswered site one more, differently-shaped chance before it is reported.
        // See [recoverIfNeeded] for what is (and is not) tried.
        result = recoverIfNeeded(result, name, semaphore)

        val control = if (result.verdict == ProbeVerdict.FOUND) {
            HostGate.runOrNull(hostKey) {
                semaphore.withPermit {
                    OsintDatasets.evaluate(site, HitVerifier.randomUsername(), timeoutMs = 6_000)
                }
            } ?: coolingDownResult(site, name)
        } else {
            null
        }
        return ProbedSite(result, control)
    }

    /**
     * Scans up to [limit] sites for [username]. Requests run [concurrency] at a time so
     * we stay polite to the target sites, and [onProgress] reports `checked/total` so the
     * UI can show a live counter.
     */
    suspend fun scan(
        username: String,
        limit: Int = DEFAULT_LIMIT,
        concurrency: Int = DEFAULT_CONCURRENCY,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): UsernameScanOutcome = withContext(Dispatchers.IO) {
        val clean = username.trim().removePrefix("@")
        if (clean.isEmpty()) return@withContext UsernameScanOutcome(0, emptyList())

        val all = OsintDatasets.loadUsernameDatabases()
        if (all.isEmpty()) return@withContext UsernameScanOutcome(0, emptyList())

        val ordered = SitePriority.prioritise(all)
        val sites = if (limit <= 0) ordered else ordered.take(limit)

        val scanned = scanSites(sites, clean, concurrency, onProgress)

        UsernameScanOutcome(
            sitesChecked = sites.size,
            confirmed = scanned.hits.sortedWith(ADULT_FIRST_HIT_ORDER),
            // Counted from the list actually used, so it is right even when a download was partial.
            datasetSizes = all.groupingBy { it.source }.eachCount(),
            unreachable = scanned.issues.size,
            discarded = scanned.discarded,
            namesChecked = listOf(clean),
            issues = scanned.issues,
            answeredSites = scanned.answeredSites,
            answeredKeys = scanned.answeredKeys
        )
    }

    /**
     * Host keys of the native probes that [scan] selects for [limit] (0 = every site).
     * Used to keep the embedded Python tools from probing the same hosts again in one scan.
     */
    suspend fun probedHostKeys(limit: Int): Set<String> = withContext(Dispatchers.IO) {
        val all = OsintDatasets.loadUsernameDatabases()
        if (all.isEmpty()) return@withContext emptySet()
        // A full sweep covers every site, so sorting first would only waste time.
        val sites = if (limit <= 0) all else SitePriority.prioritise(all).take(limit)
        sites.map { HostGate.canonicalKey(it.urlTemplate) }.toSet()
    }

    /**
     * Like [scan], and also tries likely spellings of [handle] (john.smith -> johnsmith, john_smith)
     * on the [variantSiteLimit] most popular sites.
     */
    suspend fun scanWithVariants(
        handle: String,
        limit: Int = DEFAULT_LIMIT,
        variantSiteLimit: Int = VARIANT_SITE_LIMIT,
        concurrency: Int = DEFAULT_CONCURRENCY,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): UsernameScanOutcome = withContext(Dispatchers.IO) {
        val names = UsernameVariants.fromHandle(handle)
        if (names.isEmpty()) return@withContext UsernameScanOutcome(0, emptyList())

        // The variant passes add sites and control checks. Keep one running total so the
        // progress bar cannot reach 100% while other spellings are still being checked.
        val mainDone = AtomicInteger(0)
        val mainTotal = AtomicInteger(0)
        val main = scan(names.first(), limit, concurrency) { checked, total ->
            mainDone.set(checked)
            mainTotal.set(total)
            onProgress(checked, total)
        }
        if (names.size == 1 || main.sitesChecked == 0) return@withContext main

        val popular = SitePriority.variantSites(OsintDatasets.loadUsernameDatabases(), variantSiteLimit)
        if (popular.isEmpty()) return@withContext main.copy(namesChecked = names)
        val baseDone = mainTotal.get().coerceAtLeast(mainDone.get())
        val extraDone = AtomicInteger(0)
        val extraTotal = AtomicInteger((names.size - 1) * popular.size)
        onProgress(baseDone, baseDone + extraTotal.get())

        val extraHits = ArrayList<UsernameHit>()
        val discarded = ArrayList(main.discarded)
        val issues = ArrayList(main.issues)

        for (name in names.drop(1)) {
            var variantDone = 0
            var variantTotal = popular.size
            val scanned = scanSites(popular, name, concurrency) { checked, total ->
                if (total > variantTotal) {
                    extraTotal.addAndGet(total - variantTotal)
                }
                variantDone = checked
                variantTotal = total
                onProgress(baseDone + extraDone.get() + checked, baseDone + extraTotal.get())
            }
            extraDone.addAndGet(variantDone.coerceAtLeast(variantTotal))
            onProgress(baseDone + extraDone.get(), baseDone + extraTotal.get())
            extraHits += scanned.hits
            discarded += scanned.discarded
            issues += scanned.issues
        }
        val allIssues = issues.distinctBy { it.site.lowercase() }

        return@withContext main.copy(
            confirmed = (main.confirmed + extraHits).sortedWith(ADULT_FIRST_HIT_ORDER),
            unreachable = allIssues.size,
            discarded = discarded.distinct(),
            namesChecked = names,
            issues = allIssues
        )
    }

    /**
     * Runs only the curated adult probes, including alternate spellings of [handle].
     * The Email tab uses this so its handle correlation covers the curated adult sites
     * without downloading and probing the full site database.
     */
    suspend fun scanCuratedAdult(
        handle: String,
        concurrency: Int = DEFAULT_CONCURRENCY,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): UsernameScanOutcome = withContext(Dispatchers.IO) {
        val names = UsernameVariants.fromHandle(handle)
        val sites = CuratedAdultChecks.PROBES
        if (names.isEmpty() || sites.isEmpty()) {
            return@withContext UsernameScanOutcome(0, emptyList())
        }
        val total = names.size * sites.size
        val hits = ArrayList<UsernameHit>()
        val issues = ArrayList<SiteIssue>()
        val discarded = ArrayList<String>()
        val answeredSites = HashSet<String>()
        val answeredKeys = HashSet<String>()
        var checked = 0
        for (name in names) {
            val scanned = scanSites(sites, name, concurrency)
            checked += sites.size
            onProgress(checked, total)
            hits += scanned.hits
            issues += scanned.issues
            discarded += scanned.discarded
            answeredSites += scanned.answeredSites
            answeredKeys += scanned.answeredKeys
        }
        val allIssues = issues.distinctBy { it.site.lowercase() }
        UsernameScanOutcome(
            sitesChecked = sites.size,
            confirmed = hits.sortedWith(ADULT_FIRST_HIT_ORDER),
            datasetSizes = mapOf(OsintDatasets.SRC_CURATED to sites.size),
            unreachable = allIssues.size,
            discarded = discarded.distinct(),
            namesChecked = names,
            issues = allIssues,
            answeredSites = answeredSites,
            answeredKeys = answeredKeys
        )
    }

    suspend fun recheck(username: String, siteName: String, profileUrl: String = ""): UsernameHit? =
        withContext(Dispatchers.IO) {
            val probe = OsintDatasets.findUsernameProbe(siteName, profileUrl, username)
                ?: return@withContext null
            val result = OsintDatasets.evaluate(probe, username, timeoutMs = 12_000)
            UsernameHit(
                site = result.site.name,
                category = result.site.category,
                source = result.site.source,
                profileUrl = result.profileUrl,
                statusCode = result.statusCode,
                finalUrl = result.finalUrl,
                evidence = result.evidence,
                confidence = confidenceFor(result),
                verificationStatus = statusFor(result),
                queriedName = username
            )
        }

    private fun toHit(
        result: ProbeResult,
        name: String,
        controlInconclusive: Boolean = false
    ) = UsernameHit(
        site = result.site.name,
        category = result.site.category,
        source = result.site.source,
        profileUrl = result.profileUrl,
        statusCode = result.statusCode,
        finalUrl = result.finalUrl,
        evidence = result.evidence +
            if (controlInconclusive) " • control check inconclusive" else " • control check passed",
        confidence = if (controlInconclusive) "Uncertain" else confidenceFor(result),
        // The UI counts hits by this exact string, so only definitive control passes qualify.
        verificationStatus = if (controlInconclusive) "Unavailable / uncertain" else statusFor(result),
        queriedName = name
    )

    private fun confidenceFor(result: ProbeResult): String = when (result.verdict) {
        ProbeVerdict.FOUND -> if (result.evidence.contains("site-specific")) "High" else "Medium"
        ProbeVerdict.UNKNOWN -> "Uncertain"
        ProbeVerdict.NOT_FOUND -> "None"
    }

    private fun statusFor(result: ProbeResult): String = when (result.verdict) {
        ProbeVerdict.FOUND -> "Matched"
        ProbeVerdict.NOT_FOUND -> "Not found"
        ProbeVerdict.UNKNOWN -> "Unavailable / uncertain"
    }

    /**
     * Retries the sites that failed for a temporary reason. Uses the same parallel pipeline as
     * the first pass (with control checks and recovery) instead of walking the list one site at
     * a time, which used to take tens of minutes for a large full sweep.
     */
    suspend fun retry(username: String, issues: List<SiteIssue>): UsernameRetryOutcome = withContext(Dispatchers.IO) {
        retryWith(OsintDatasets.loadUsernameDatabases(), username, issues)
    }

    /** The retry pipeline without the database load, so tests can drive it with local probes. */
    internal suspend fun retryWith(
        allProbes: List<SiteProbe>,
        username: String,
        issues: List<SiteIssue>,
        concurrency: Int = RETRY_CONCURRENCY
    ): UsernameRetryOutcome {
        val retryable = issues.filter { it.retryable }
        if (retryable.isEmpty()) return UsernameRetryOutcome()

        val names = retryable.map { it.site.lowercase() }.toSet()
        val probes = allProbes.filter { it.name.lowercase() in names }
        val foundNames = probes.map { it.name.lowercase() }.toSet()
        // Keep the original issue when its probe definition is no longer in the database.
        val unknownSites = retryable.filter { it.site.lowercase() !in foundNames }
        val scanned = if (probes.isEmpty()) null else scanSites(probes, username, concurrency)

        return UsernameRetryOutcome(
            confirmed = scanned?.hits?.sortedWith(ADULT_FIRST_HIT_ORDER).orEmpty(),
            issues = unknownSites + scanned?.issues.orEmpty(),
            discarded = scanned?.discarded.orEmpty()
        )
    }

    /** Total probes available across every merged database (0 until first load). */
    fun availableSiteCount(): Int = OsintDatasets.cachedUsernameCount()

    /** Sites scanned by each depth button. The labels in the UI are built from these. */
    /** Deadline for one site check including its retry, where the check can be interrupted. */
    private const val PROBE_DEADLINE_MS = 25_000L

    /**
     * Requests in flight across different sites. A full sweep covers well over ten thousand
     * sites, and each host is still limited to one request at a time by [HostGate], so this
     * only controls how many different websites are checked in parallel.
     */
    const val DEFAULT_CONCURRENCY = 48

    /** Requests in flight while retrying temporary failures. */
    const val RETRY_CONCURRENCY = 16

    const val QUICK_LIMIT = 150
    const val DEFAULT_LIMIT = 300
    const val STANDARD_LIMIT = DEFAULT_LIMIT
    const val FULL_SCAN = 0

    /**
     * A full sweep probes every site in the merged database. 0 means "no cap", the same as
     * [FULL_SCAN]; [SitePriority] still decides the order, so popular sites answer first.
     */
    const val FULL_NATIVE_LIMIT = 0

    /** Maps the depth buttons (0 Quick, 1 Standard, 2 Full) to a site limit; 0 means every site. */
    fun limitForDepth(depth: Int): Int = when (depth) {
        0 -> QUICK_LIMIT
        1 -> STANDARD_LIMIT
        else -> FULL_SCAN
    }
    const val VARIANT_SITE_LIMIT = 40
}
