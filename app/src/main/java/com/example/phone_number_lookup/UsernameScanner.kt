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

    private class SiteScan(
        val hits: List<UsernameHit>,
        val discarded: List<String>,
        val issues: List<SiteIssue>,
        val answeredSites: Set<String>,
        val answeredKeys: Set<String>
    )

    /** Failures where a second request shaped like a same-site page visit sometimes gets through. */
    private val HEADER_RETRY = setOf(
        ProbeFailure.FORBIDDEN, ProbeFailure.CHALLENGE, ProbeFailure.RATE_LIMITED,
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
        profileUrl = OsintDatasets.cleanProfileUrl(site.name, site.profileTemplate.replace("{account}", name)),
        statusCode = 429,
        evidence = "Rate-limited: this site is cooling down after a 429",
        failure = ProbeFailure.RATE_LIMITED
    )

    private fun needsRecovery(r: ProbeResult, name: String): Boolean = when (r.failure) {
        in HEADER_RETRY -> true
        ProbeFailure.NETWORK -> r.evidence.contains("(TIMEOUT)")
        ProbeFailure.INCONCLUSIVE -> hasKnownAccount(r.site, name)
        else -> false
    }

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
     * One extra attempt for a site that gave no usable answer:
     *  1. 403 / bot page / 429 / 5xx / odd 4xx: wait, then retry as a same-site navigation
     *     (Referer + a different browser identity). Some sites only refuse cold, referer-less hits.
     *  2. Timeouts: retry once with a much longer timeout for slow servers.
     *  3. A page without the expected marker (or an odd 4xx): load the dataset's known-existing
     *     account. If that one shows the marker, the probe works and this user's page genuinely
     *     isn't a profile, so it is NOT_FOUND with that evidence. If the known account also fails,
     *     the site definition is out of date and the site stays reported.
     * Nothing is ever marked "not found" without a real answer from the site.
     */
    private suspend fun recover(first: ProbeResult, name: String): ProbeResult {
        var current = first
        val failure = first.failure
        if (failure in HEADER_RETRY) {
            val hostKey = HostGate.hostKey(first.site.urlTemplate)
            val backoffKind = if (failure == ProbeFailure.RATE_LIMITED) ProbeFailure.RATE_LIMITED else ProbeFailure.SERVER_ERROR
            delay(ResilientProbe.backoffMs(backoffKind))
            if (HostGate.cooldownLeftMs(hostKey) > 0L) return current
            val retried = OsintDatasets.evaluate(sameOriginVariant(first.site), name, timeoutMs = 10_000)
                .copy(site = first.site)
            if (retried.verdict != ProbeVerdict.UNKNOWN) {
                return retried.copy(evidence = retried.evidence + " • answered on same-site retry")
            }
            current = retried
        } else if (failure == ProbeFailure.NETWORK) {
            val retried = OsintDatasets.evaluate(first.site, name, timeoutMs = 15_000)
            if (retried.verdict != ProbeVerdict.UNKNOWN) return retried
            current = retried
        }

        if (current.failure in CONTROL_CHECK && hasKnownAccount(first.site, name)) {
            val known = first.site.knownAccount!!
            val control = OsintDatasets.evaluate(first.site, known, timeoutMs = 10_000)
            if (control.verdict == ProbeVerdict.FOUND) {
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

    /** Probes [sites] for [name], then control-checks every hit. */
    private suspend fun scanSites(
        sites: List<SiteProbe>,
        name: String,
        concurrency: Int,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): SiteScan = coroutineScope {
        val semaphore = Semaphore(concurrency)
        // Count every native check: the first pass, the recovery pass and the control
        // checks. The total grows when a later phase adds work, so progress never claims
        // the scan is done before this work is finished.
        val totalUnits = AtomicInteger(sites.size)
        val doneUnits = AtomicInteger(0)
        fun reportProgress() {
            onProgress(doneUnits.incrementAndGet(), totalUnits.get())
        }

        val firstPass = sites.map { site ->
            async {
                if (!isValidSiteUsername(site.name, name) ||
                    OsintDatasets.isDeadOrBlockedSite(site.name, site.urlTemplate, site.profileTemplate)
                ) {
                    reportProgress()
                    return@async ProbeResult(
                        site = site,
                        verdict = ProbeVerdict.NOT_FOUND,
                        profileUrl = OsintDatasets.cleanProfileUrl(site.name, site.profileTemplate.replace("{account}", name)),
                        statusCode = 200,
                        evidence = "Filtered out: invalid or dead site for ${site.name}"
                    )
                }
                val hostKey = HostGate.hostKey(site.urlTemplate)
                if (ScanFilterConfig.isManualOnlyHost(hostKey) || ScanFilterConfig.isManualOnlyHost(site.name)) {
                    reportProgress()
                    val pUrl = OsintDatasets.cleanProfileUrl(site.name, site.profileTemplate.replace("{account}", name))
                    return@async ProbeResult(
                        site = site,
                        verdict = ProbeVerdict.UNKNOWN,
                        profileUrl = pUrl,
                        statusCode = 403,
                        evidence = "Manual check required for login-walled target",
                        failure = ProbeFailure.CHALLENGE
                    )
                }
                // Space out requests to the same website first, then take a concurrency slot.
                // The deadline covers only the request itself, never the wait for a slot.
                val result = HostGate.runOrNull(hostKey) {
                    semaphore.withPermit {
                        withTimeoutOrNull(PROBE_DEADLINE_MS) {
                            ResilientProbe.evaluate(site, name, timeoutMs = 6_000)
                        } ?: ProbeResult(
                            site = site,
                            verdict = ProbeVerdict.UNKNOWN,
                            profileUrl = OsintDatasets.cleanProfileUrl(site.name, site.profileTemplate.replace("{account}", name)),
                            statusCode = -1,
                            evidence = "No answer before the probe deadline",
                            failure = ProbeFailure.NETWORK
                        )
                    }
                } ?: coolingDownResult(site, name)
                reportProgress()
                result
            }
        }.awaitAll()

        // Second pass: give every unanswered site one more, differently-shaped chance before it
        // is reported. See [recover] for what is (and is not) tried.
        val recoveryCount = firstPass.count { it.verdict == ProbeVerdict.UNKNOWN && needsRecovery(it, name) }
        if (recoveryCount > 0) {
            totalUnits.addAndGet(recoveryCount)
            onProgress(doneUnits.get(), totalUnits.get())
        }
        val results = firstPass.map { r ->
            async {
                if (r.verdict != ProbeVerdict.UNKNOWN || !needsRecovery(r, name)) {
                    r
                } else {
                    val recovered = HostGate.runOrNull(HostGate.hostKey(r.site.urlTemplate)) {
                        semaphore.withPermit {
                            withTimeoutOrNull(PROBE_DEADLINE_MS) { recover(r, name) } ?: r
                        }
                    } ?: r
                    reportProgress()
                    recovered
                }
            }
        }.awaitAll()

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

        val found = results.filter { it.verdict == ProbeVerdict.FOUND }
        if (found.isNotEmpty()) {
            totalUnits.addAndGet(found.size)
            onProgress(doneUnits.get(), totalUnits.get())
        }
        val controlResults = coroutineScope {
            val controlSemaphore = Semaphore(concurrency.coerceAtLeast(1))
            found.map { hit ->
                async {
                    val control = controlSemaphore.withPermit {
                        HostGate.runOrNull(HostGate.hostKey(hit.site.urlTemplate)) {
                            OsintDatasets.evaluate(hit.site, HitVerifier.randomUsername(), timeoutMs = 6_000)
                        } ?: coolingDownResult(hit.site, name)
                    }
                    reportProgress()
                    control
                }
            }.awaitAll()
        }
        val kept = ArrayList<UsernameHit>()
        val dropped = ArrayList<String>()
        found.forEachIndexed { index, hit ->
            when (HitVerifier.controlOutcome(controlResults[index].verdict)) {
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

    /**
     * Scans up to [limit] sites for [username]. Requests run [concurrency] at a time so
     * we stay polite to the target sites, and [onProgress] reports `checked/total` so the
     * UI can show a live counter.
     */
    suspend fun scan(
        username: String,
        limit: Int = DEFAULT_LIMIT,
        concurrency: Int = 16,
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
        val ordered = SitePriority.prioritise(all)
        val sites = if (limit <= 0) ordered else ordered.take(limit)
        sites.map { HostGate.canonicalKey(it.urlTemplate) }.toSet()
    }

    /**
     * Re-checks only the sites that failed for a temporary reason, more gently (2 at a time).
     * Bot-check pages and "no clear answer" sites are skipped because trying again gives the same result.
     */
    suspend fun retry(
        username: String,
        issues: List<SiteIssue>,
        concurrency: Int = 2
    ): UsernameScanOutcome = withContext(Dispatchers.IO) {
        val names = issues.filter { it.retryable }.map { it.site.lowercase() }.toSet()
        if (names.isEmpty()) return@withContext UsernameScanOutcome(0, emptyList())

        val probes = OsintDatasets.loadUsernameDatabases().filter { it.name.lowercase() in names }
        val scanned = scanSites(probes, username, concurrency)
        UsernameScanOutcome(
            sitesChecked = probes.size,
            confirmed = scanned.hits.sortedWith(ADULT_FIRST_HIT_ORDER),
            unreachable = scanned.issues.size,
            discarded = scanned.discarded,
            namesChecked = listOf(username),
            issues = scanned.issues
        )
    }

    /**
     * Like [scan], and also tries likely spellings of [handle] (john.smith -> johnsmith, john_smith)
     * on the [variantSiteLimit] most popular sites.
     */
    suspend fun scanWithVariants(
        handle: String,
        limit: Int = DEFAULT_LIMIT,
        variantSiteLimit: Int = VARIANT_SITE_LIMIT,
        concurrency: Int = 16,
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

    suspend fun retry(username: String, issues: List<SiteIssue>): UsernameRetryOutcome = withContext(Dispatchers.IO) {
        val retryable = issues.filter { it.retryable }
        if (retryable.isEmpty()) return@withContext UsernameRetryOutcome()

        val hits = mutableListOf<UsernameHit>()
        val newIssues = mutableListOf<SiteIssue>()
        val discarded = mutableListOf<String>()

        for (issue in retryable) {
            val probe = OsintDatasets.findUsernameProbe(issue.site, issue.profileUrl, username)
            if (probe == null) {
                newIssues += issue
                continue
            }
            if (!isValidSiteUsername(probe.name, username) ||
                OsintDatasets.isDeadOrBlockedSite(probe.name, probe.urlTemplate, probe.profileTemplate)
            ) {
                continue
            }
            val result = OsintDatasets.evaluate(probe, username, timeoutMs = 12_000)
            when (result.verdict) {
                ProbeVerdict.FOUND -> {
                    val controlVerdict = OsintDatasets.evaluate(probe, HitVerifier.randomUsername(), timeoutMs = 10_000).verdict
                    when (HitVerifier.controlOutcome(controlVerdict)) {
                        HitVerifier.ControlOutcome.DISCARDED -> discarded += result.site.name
                        HitVerifier.ControlOutcome.PASSED -> hits += toHit(result, username)
                        HitVerifier.ControlOutcome.INCONCLUSIVE -> hits += toHit(result, username, controlInconclusive = true)
                    }
                }
                ProbeVerdict.UNKNOWN -> {
                    newIssues += issue.copy(
                        reason = result.failure ?: ProbeFailure.NETWORK,
                        detail = "Retry failed (${result.evidence})"
                    )
                }
                ProbeVerdict.NOT_FOUND -> {
                    // Site answered; not found
                }
            }
        }
        UsernameRetryOutcome(confirmed = hits, issues = newIssues, discarded = discarded)
    }

    /** Total probes available across every merged database (0 until first load). */
    fun availableSiteCount(): Int = OsintDatasets.cachedUsernameCount()

    /** Sites scanned by each depth button. The labels in the UI are built from these. */
    /** Hard cap for one site check, including its retry. */
    private const val PROBE_DEADLINE_MS = 25_000L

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
