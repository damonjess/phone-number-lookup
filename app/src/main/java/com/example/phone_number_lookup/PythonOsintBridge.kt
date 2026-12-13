package com.example.phone_number_lookup

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

enum class PythonToolMode(val label: String) {
    SHERLOCK_PY("Python: Sherlock"),
    TOOKIE_PY("Python: Tookie"),
    BLACKBIRD_PY("Python: Blackbird"),
    ALL_PYTHON("Python: All 3")
}

object PythonOsintBridge {

    fun ensureStarted(context: Context) {
        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(context.applicationContext))
            }
        } catch (_: Exception) {
            // Python is already initialized; safely ignore
        }
    }

    suspend fun scanUsername(
        context: Context,
        username: String,
        mode: PythonToolMode,
        limit: Int
    ): UsernameScanOutcome = withContext(Dispatchers.IO) {
        ensureStarted(context)
        val py = Python.getInstance()
        val module = py.getModule("upstream_osint")
        val effectiveLimit = if (limit <= 0) 0 else limit

        val payloads: List<String> = runCatching {
            kotlinx.coroutines.withTimeout(30_000L) {
                when (mode) {
                    PythonToolMode.SHERLOCK_PY -> listOf(
                        module.callAttr("run_sherlock_python", username, effectiveLimit).toString()
                    )
                    PythonToolMode.TOOKIE_PY -> listOf(
                        module.callAttr("run_tookie_python", username, effectiveLimit).toString()
                    )
                    PythonToolMode.BLACKBIRD_PY -> listOf(
                        module.callAttr("run_blackbird_python", username, false, effectiveLimit).toString()
                    )
                    PythonToolMode.ALL_PYTHON -> {
                        val raw = module.callAttr("run_all_python", username, effectiveLimit).toString()
                        val results = org.json.JSONArray(raw)
                        (0 until results.length()).map { results.getJSONObject(it).toString() }
                    }
                }
            }
        }.getOrDefault(emptyList())

        mergeUsernamePayloads(username, payloads)
    }

    suspend fun scanEmailBlackbirdPython(
        context: Context,
        email: String
    ): EmailRegistrationOutcome = withContext(Dispatchers.IO) {
        ensureStarted(context)
        val py = Python.getInstance()
        val module = py.getModule("upstream_osint")
        val raw = runCatching {
            kotlinx.coroutines.withTimeout(20_000L) {
                module.callAttr("run_blackbird_python", email, true, 0).toString()
            }
        }.getOrNull() ?: "{}"

        runCatching {
            val root = JSONObject(raw)
            val err = root.optString("error").takeIf { it.isNotBlank() }
            val sitesChecked = root.optInt("sitesChecked", 0)
            val hitsArr = root.optJSONArray("hits")
            val hits = mutableListOf<RegistrationHit>()
            if (hitsArr != null) {
                for (i in 0 until hitsArr.length()) {
                    val h = hitsArr.optJSONObject(i) ?: continue
                    val siteName = h.optString("site", "Unknown")
                    val rawUrl = h.optString("profileUrl", "")
                    hits += RegistrationHit(
                        site = siteName,
                        category = h.optString("category", "general"),
                        source = h.optString("source", "Python: Blackbird"),
                        profileUrl = OsintDatasets.cleanProfileUrl(siteName, rawUrl),
                        statusCode = h.optInt("statusCode", 200),
                        evidence = h.optString("evidence", "Matched via Python Blackbird"),
                        confidence = "Medium (Upstream Match)",
                        verificationStatus = "Registered response"
                    )
                }
            }
            val discardedArr = root.optJSONArray("discarded")
            val discarded = mutableListOf<String>()
            if (discardedArr != null) {
                for (i in 0 until discardedArr.length()) {
                    discardedArr.optString(i).takeIf { it.isNotBlank() }?.let(discarded::add)
                }
            }
            val verifiedHits = mutableListOf<RegistrationHit>()
            for (hit in hits) {
                val probe = OsintDatasets.findEmailProbe(hit.site)
                if (probe == null) {
                    verifiedHits += hit.copy(
                        evidence = "Blackbird reported a match, but this app has no matching native probe to verify it",
                        confidence = "Low (unverified upstream match)",
                        verificationStatus = "Upstream match (unverified)"
                    )
                    continue
                }
                val checked = EmailRegistrationScanner.recheck(email, hit.site)
                if (checked == null) {
                    discarded += hit.site
                } else {
                    verifiedHits += checked.copy(source = hit.source)
                }
            }
            val issuesCount = root.optJSONArray("issues")?.length() ?: 0

            EmailRegistrationOutcome(
                email = email,
                sitesChecked = sitesChecked,
                registered = verifiedHits,
                unreachable = issuesCount,
                error = err,
                discarded = discarded
            )
        }.getOrElse { ex ->
            EmailRegistrationOutcome(
                email = email,
                sitesChecked = 0,
                registered = emptyList(),
                error = "Python Blackbird error: ${ex.message}"
            )
        }
    }

    suspend fun scanEmailHolehePython(
        context: Context,
        email: String
    ): EmailRegistrationOutcome = withContext(Dispatchers.IO) {
        ensureStarted(context)
        val module = Python.getInstance().getModule("upstream_osint")
        runCatching {
            val root = kotlinx.coroutines.withTimeout(25_000L) {
                JSONObject(module.callAttr("run_holehe_email", email, 8).toString())
            }
            val hitsArr = root.optJSONArray("hits")
            val hits = mutableListOf<RegistrationHit>()
            if (hitsArr != null) {
                for (i in 0 until hitsArr.length()) {
                    val hit = hitsArr.optJSONObject(i) ?: continue
                    val site = hit.optString("site", "Unknown")
                    hits += RegistrationHit(
                        site = site,
                        category = "general",
                        source = "Holehe upstream",
                        profileUrl = OsintDatasets.cleanProfileUrl(site, hit.optString("profileUrl", "")),
                        statusCode = hit.optInt("statusCode", 200),
                        evidence = hit.optString("evidence", "Holehe upstream reported a match; not independently verified"),
                        confidence = "Unverified upstream report",
                        verificationStatus = "Upstream match (unverified)"
                    )
                }
            }
            EmailRegistrationOutcome(
                email = email,
                sitesChecked = root.optInt("sitesChecked", 0),
                registered = hits,
                unreachable = root.optJSONArray("issues")?.length() ?: 0,
                error = root.optString("error").takeIf { it.isNotBlank() }
            )
        }.getOrElse { ex ->
            EmailRegistrationOutcome(
                email = email,
                sitesChecked = 0,
                registered = emptyList(),
                error = "Holehe email scan failed: ${ex.message ?: "unknown error"}"
            )
        }
    }

    /**
     * Tookie reports a base URL such as "https://www.facebook.com/" as the site, which would
     * otherwise be shown as a truncated profile link and would never match a probe name for
     * rechecks. Keep proper site names, but reduce URL-shaped values to their host.
     */
    private fun displaySite(raw: String): String {
        val value = raw.trim()
        if (!value.startsWith("http://", ignoreCase = true) &&
            !value.startsWith("https://", ignoreCase = true)
        ) {
            return value.ifBlank { "Unknown" }
        }
        return value.substringAfter("://")
            .removePrefix("www.")
            .substringBefore('/')
            .substringBefore('?')
            .ifBlank { value }
    }

    private val COMMON_TLD_SUFFIXES = listOf(
        ".co.uk", ".com.au", ".com.br", ".co.jp", ".com", ".net", ".org", ".io", ".co",
        ".me", ".tv", ".gg", ".fm", ".to", ".app", ".dev", ".social", ".xyz", ".info",
        ".ru", ".de", ".uk", ".cz", ".pl", ".fr", ".es", ".it", ".br", ".jp", ".cn", ".in", ".ee", ".ly"
    )

    internal fun canonicalSiteKey(raw: String): String {
        var s = displaySite(raw).trim().lowercase()
        if (s.isEmpty()) return ""
        for (tld in COMMON_TLD_SUFFIXES) {
            if (s.endsWith(tld) && s.length > tld.length + 1) {
                s = s.removeSuffix(tld)
                break
            }
        }
        val norm = SitePriority.normalise(s)
        return when (norm) {
            "x", "twitter", "xtwitter", "twitterx", "xcom", "twittercom" -> "xtwitter"
            "t", "tme", "telegram", "telegramme" -> "telegram"
            "threads", "threadsnet", "threadscom" -> "threads"
            "steam", "steamcommunity" -> "steam"
            "linktr", "linktree" -> "linktree"
            "mastodon", "mastodonsocial" -> "mastodonsocial"
            else -> norm
        }
    }

    internal fun canonicalUrlHostKey(url: String): String {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return ""
        }
        val host = trimmed.substringAfter("://")
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
            .substringBefore('/')
            .substringBefore('?')
            .lowercase()
        return canonicalSiteKey(host)
    }

    private suspend fun mergeUsernamePayloads(username: String, payloads: List<String>): UsernameScanOutcome {
        var totalChecked = 0
        val hits = ArrayList<UsernameHit>()
        val discarded = ArrayList<String>()
        val issues = ArrayList<SiteIssue>()
        val answeredSites = HashSet<String>()
        val answeredKeys = HashSet<String>()
        val datasetCounts = LinkedHashMap<String, Int>()

        for (raw in payloads) {
            runCatching {
                val root = JSONObject(raw)
                val checked = root.optInt("sitesChecked", 0)
                totalChecked += checked

                val hitsArr = root.optJSONArray("hits")
                if (hitsArr != null) {
                    for (i in 0 until hitsArr.length()) {
                        val h = hitsArr.optJSONObject(i) ?: continue
                        val src = h.optString("source", "Python")
                        datasetCounts[src] = (datasetCounts[src] ?: 0) + 1
                        val site = displaySite(h.optString("site", "Unknown"))
                        val rawUrl = h.optString("profileUrl", "")
                        val cleanUrl = OsintDatasets.cleanProfileUrl(site, rawUrl, username)
                        canonicalSiteKey(site).takeIf { it.isNotEmpty() }?.let(answeredSites::add)
                        canonicalUrlHostKey(cleanUrl).takeIf { it.isNotEmpty() }?.let(answeredSites::add)
                        SiteKey.of(cleanUrl).takeIf { it.isNotEmpty() }?.let(answeredKeys::add)
                        if (!isValidSiteUsername(site, username)) continue
                        if (isFalsePositiveProfilePage(site, username, cleanUrl, null, null)) continue
                        hits += UsernameHit(
                            site = site,
                            category = h.optString("category", "general"),
                            source = src,
                            profileUrl = cleanUrl,
                            statusCode = h.optInt("statusCode", 200),
                            evidence = h.optString("evidence", "Matched in Python"),
                            confidence = "Medium (Upstream Match)",
                            verificationStatus = "Matched",
                            queriedName = username
                        )
                    }
                }

                val discArr = root.optJSONArray("discarded")
                if (discArr != null) {
                    for (i in 0 until discArr.length()) {
                        discArr.optString(i).takeIf { it.isNotBlank() }?.let {
                            discarded += it
                            canonicalSiteKey(it).takeIf(String::isNotEmpty)?.let(answeredSites::add)
                        }
                    }
                }

                val ansArr = root.optJSONArray("answered")
                if (ansArr != null) {
                    for (i in 0 until ansArr.length()) {
                        val ans = ansArr.optString(i).trim()
                        if (ans.isNotEmpty()) {
                            canonicalSiteKey(ans).takeIf(String::isNotEmpty)?.let(answeredSites::add)
                            if (ans.startsWith("http://", true) || ans.startsWith("https://", true)) {
                                canonicalUrlHostKey(ans).takeIf(String::isNotEmpty)?.let(answeredSites::add)
                                SiteKey.of(ans).takeIf(String::isNotEmpty)?.let(answeredKeys::add)
                            }
                        }
                    }
                }

                val issArr = root.optJSONArray("issues")
                if (issArr != null) {
                    for (i in 0 until issArr.length()) {
                        val iss = issArr.optJSONObject(i) ?: continue
                        val issueSite = displaySite(iss.optString("site", "Unknown"))
                        val issueUrl = iss.optString("profileUrl", "")
                        if (OsintDatasets.isDeadOrBlockedSite(issueSite, issueUrl)) continue
                        val code = iss.optInt("code", 0)
                        val reason = when (code) {
                            0 -> ProbeFailure.NETWORK
                            401, 403 -> ProbeFailure.FORBIDDEN
                            429 -> ProbeFailure.RATE_LIMITED
                            in 500..599 -> ProbeFailure.SERVER_ERROR
                            else -> ProbeFailure.HTTP_ERROR
                        }
                        issues += SiteIssue(
                            site = issueSite,
                            profileUrl = issueUrl,
                            reason = reason,
                            detail = iss.optString("detail", "")
                        )
                    }
                }
            }
        }

        val (verifiedHits, controlDiscarded) = verifyUpstreamHits(username, hits)
        // A page that says the profile is not there is not a result: drop it, the same way a
        // recheck removes a "Not found" row. Its site stays counted as answered.
        val dedupedHits = verifiedHits
            .filterNot { it.verificationStatus == "Not found" }
            .distinctBy { SiteKey.of(it.profileUrl).ifEmpty { it.site.lowercase() } }
            .sortedWith(compareBy({ it.category.lowercase() }, { it.site.lowercase() }))

        val resolvedSites = answeredSites +
            dedupedHits.map { canonicalSiteKey(it.site) } +
            dedupedHits.map { canonicalUrlHostKey(it.profileUrl) } +
            discarded.map { canonicalSiteKey(it) } +
            controlDiscarded.map { canonicalSiteKey(it) }
        val resolvedKeys = answeredKeys +
            dedupedHits.mapNotNull { SiteKey.of(it.profileUrl).takeIf(String::isNotEmpty) }
        val filteredIssues = issues
            .filterNot { iss ->
                canonicalSiteKey(iss.site) in resolvedSites ||
                    canonicalUrlHostKey(iss.profileUrl) in resolvedSites ||
                    SiteKey.of(iss.profileUrl).let { k -> k.isNotEmpty() && k in resolvedKeys }
            }
            .distinctBy { canonicalSiteKey(it.site).ifEmpty { SiteKey.of(it.profileUrl).ifEmpty { it.site.lowercase() } } }

        return UsernameScanOutcome(
            sitesChecked = totalChecked,
            confirmed = dedupedHits,
            datasetSizes = datasetCounts,
            unreachable = filteredIssues.size,
            discarded = (discarded + controlDiscarded).distinct(),
            namesChecked = listOf(username),
            issues = filteredIssues,
            answeredSites = resolvedSites.filter { it.isNotEmpty() }.toSet(),
            answeredKeys = resolvedKeys
        )
    }

    /**
     * Upstream tools report "found" from a status code alone. Re-probe the same site with a
     * made-up username wherever a native probe exists: a site that also answers "found" for an
     * impossible account has told us nothing, so its hit is discarded. Hits on sites with no
     * native probe stay visible but are labelled unverified instead of counted as matched.
     */
    private suspend fun verifyUpstreamHits(
        username: String,
        hits: List<UsernameHit>
    ): Pair<List<UsernameHit>, List<String>> = coroutineScope {
        // Load once: a failed dataset download would otherwise be retried for every hit.
        val sites = runCatching { OsintDatasets.loadUsernameDatabases() }.getOrDefault(emptyList())
        val semaphore = Semaphore(6)
        // One page read per hit that has no local probe, capped so a slow site cannot stall a scan.
        val pageBudget = AtomicInteger(MAX_PAGE_INSPECTIONS)
        val classified = hits.map { hit ->
            async {
                semaphore.withPermit {
                    val probe = findProbe(sites, hit, username)
                    val controlSaysFound = if (probe == null) {
                        false
                    } else {
                        runCatching {
                            OsintDatasets.evaluate(
                                probe,
                                HitVerifier.randomUsername(),
                                timeoutMs = 6_000
                            ).verdict == ProbeVerdict.FOUND
                        }.getOrDefault(false)
                    }
                    val wall = if (probe == null && pageBudget.getAndDecrement() > 0) {
                        inspectProfilePage(hit.profileUrl)
                    } else {
                        PageWall.NONE
                    }
                    classifyUpstreamHit(
                        hit,
                        hasProbe = probe != null,
                        controlSaysFound = controlSaysFound,
                        wall = wall
                    )
                }
            }
        }.awaitAll()
        val kept = classified.filterNotNull()
        val discarded = hits.filterIndexed { index, _ -> classified[index] == null }.map { it.site }
        kept to discarded
    }

    private fun findProbe(sites: List<SiteProbe>, hit: UsernameHit, username: String): SiteProbe? {
        sites.firstOrNull { it.name.equals(hit.site, ignoreCase = true) }?.let { return it }
        val key = SiteKey.of(hit.profileUrl)
        if (key.isEmpty()) return null
        return sites.firstOrNull { SiteKey.of(it.profileTemplate.replace("{account}", username)) == key }
    }

    /**
     * Reads a profile page once and reports what the site really served. A page that is an age
     * check, a country block or a "no such profile" message cannot support a match.
     */
    private suspend fun inspectProfilePage(url: String): PageWall {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return PageWall.NONE
        val response = runCatching { ScanHttp.get(url = url, timeoutMs = 6_000) }.getOrNull()
            ?: return PageWall.NONE
        // Only a page we could actually read can be judged. A refusal (403, Cloudflare, bot
        // check) says nothing about the profile: Medium, Behance and Letterboxd refuse the
        // app's request even for profiles that exist and open in a browser.
        if (response.isNetworkError || response.code !in 200..299) return PageWall.NONE
        return PageWalls.detect(response.body)
    }

    /** Null means the upstream hit failed its control check and must be discarded. */
    internal fun classifyUpstreamHit(
        hit: UsernameHit,
        hasProbe: Boolean,
        controlSaysFound: Boolean,
        wall: PageWall = PageWall.NONE
    ): UsernameHit? = when {
        controlSaysFound -> null
        wall == PageWall.NOT_FOUND -> hit.copy(
            evidence = hit.evidence + " • the page says this profile does not exist",
            confidence = "Low (the site says the profile is not there)",
            verificationStatus = "Not found"
        )
        wall == PageWall.VERIFICATION -> hit.copy(
            evidence = hit.evidence + " • the page shows an age, country or bot check instead of the profile",
            confidence = "Low (the profile page could not be seen)",
            verificationStatus = "Blocked / needs manual check"
        )
        hasProbe -> hit.copy(
            evidence = hit.evidence + " • control check passed",
            confidence = "Medium (control check passed)",
            // The UI counts "Matched" as confirmed, so only control-checked hits qualify.
            verificationStatus = "Matched"
        )
        else -> hit.copy(
            evidence = hit.evidence + " • no local probe to control-check this site",
            confidence = "Low (unverified upstream match)",
            verificationStatus = "Upstream match (unverified)"
        )
    }

    /** Page reads per scan; keeps the extra accuracy from slowing a scan down without limit. */
    private const val MAX_PAGE_INSPECTIONS = 12

    /**
     * Runs the native merged-database scan and an embedded-Python scan into one result.
     * Native hits come first so a control-checked match wins the dedupe over an upstream one.
     */
    internal fun mergeUsernameOutcomes(
        native: UsernameScanOutcome,
        upstream: UsernameScanOutcome
    ): UsernameScanOutcome {
        val confirmed = (native.confirmed + upstream.confirmed)
            .distinctBy { SiteKey.of(it.profileUrl).ifEmpty { it.site.lowercase() } }
            .sortedWith(compareBy({ it.category.lowercase() }, { it.site.lowercase() }))
        val allDiscarded = (native.discarded + upstream.discarded).distinct()
        val resolvedSites = native.answeredSites +
            upstream.answeredSites +
            confirmed.map { canonicalSiteKey(it.site) } +
            confirmed.map { canonicalUrlHostKey(it.profileUrl) } +
            allDiscarded.map { canonicalSiteKey(it) }
        val resolvedKeys = native.answeredKeys +
            upstream.answeredKeys +
            confirmed.mapNotNull { SiteKey.of(it.profileUrl).takeIf(String::isNotEmpty) }

        val issues = (native.issues + upstream.issues)
            .filterNot { iss ->
                OsintDatasets.isDeadOrBlockedSite(iss.site, iss.profileUrl) ||
                    canonicalSiteKey(iss.site) in resolvedSites ||
                    canonicalUrlHostKey(iss.profileUrl) in resolvedSites ||
                    SiteKey.of(iss.profileUrl).let { k -> k.isNotEmpty() && k in resolvedKeys }
            }
            .distinctBy { canonicalSiteKey(it.site).ifEmpty { SiteKey.of(it.profileUrl).ifEmpty { it.site.lowercase() } } }
        val datasets = (native.datasetSizes.keys + upstream.datasetSizes.keys).associateWith { key ->
            (native.datasetSizes[key] ?: 0) + (upstream.datasetSizes[key] ?: 0)
        }
        return UsernameScanOutcome(
            sitesChecked = native.sitesChecked + upstream.sitesChecked,
            confirmed = confirmed,
            datasetSizes = datasets,
            unreachable = issues.size,
            discarded = allDiscarded,
            namesChecked = (native.namesChecked + upstream.namesChecked).distinct(),
            issues = issues,
            answeredSites = resolvedSites.filter { it.isNotEmpty() }.toSet(),
            answeredKeys = resolvedKeys
        )
    }
}
