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

    private suspend fun mergeUsernamePayloads(username: String, payloads: List<String>): UsernameScanOutcome {
        var totalChecked = 0
        val hits = ArrayList<UsernameHit>()
        val discarded = ArrayList<String>()
        val issues = ArrayList<SiteIssue>()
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
                        discArr.optString(i).takeIf { it.isNotBlank() }?.let { discarded += it }
                    }
                }

                val issArr = root.optJSONArray("issues")
                if (issArr != null) {
                    for (i in 0 until issArr.length()) {
                        val iss = issArr.optJSONObject(i) ?: continue
                        val code = iss.optInt("code", 0)
                        val reason = when (code) {
                            0 -> ProbeFailure.NETWORK
                            401, 403 -> ProbeFailure.FORBIDDEN
                            429 -> ProbeFailure.RATE_LIMITED
                            in 500..599 -> ProbeFailure.SERVER_ERROR
                            else -> ProbeFailure.HTTP_ERROR
                        }
                        issues += SiteIssue(
                            site = displaySite(iss.optString("site", "Unknown")),
                            profileUrl = iss.optString("profileUrl", ""),
                            reason = reason,
                            detail = iss.optString("detail", "")
                        )
                    }
                }
            }
        }

        val (verifiedHits, controlDiscarded) = verifyUpstreamHits(username, hits)
        val dedupedHits = verifiedHits
            .distinctBy { SiteKey.of(it.profileUrl).ifEmpty { it.site.lowercase() } }
            .sortedWith(compareBy({ it.category.lowercase() }, { it.site.lowercase() }))

        return UsernameScanOutcome(
            sitesChecked = totalChecked,
            confirmed = dedupedHits,
            datasetSizes = datasetCounts,
            unreachable = issues.size,
            discarded = (discarded + controlDiscarded).distinct(),
            namesChecked = listOf(username),
            issues = issues.distinctBy { it.site.lowercase() }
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
                                timeoutMs = 10_000
                            ).verdict == ProbeVerdict.FOUND
                        }.getOrDefault(false)
                    }
                    classifyUpstreamHit(
                        hit,
                        hasProbe = probe != null,
                        controlSaysFound = controlSaysFound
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

    /** Null means the upstream hit failed its control check and must be discarded. */
    internal fun classifyUpstreamHit(
        hit: UsernameHit,
        hasProbe: Boolean,
        controlSaysFound: Boolean
    ): UsernameHit? = when {
        controlSaysFound -> null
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

    /**
     * Runs the native merged-database scan and an embedded-Python scan into one result.
     * Native hits come first so a control-checked match wins the dedupe over an upstream one.
     */
    internal fun mergeUsernameOutcomes(
        native: UsernameScanOutcome,
        upstream: UsernameScanOutcome
    ): UsernameScanOutcome {
        val issues = (native.issues + upstream.issues).distinctBy { it.site.lowercase() }
        val datasets = (native.datasetSizes.keys + upstream.datasetSizes.keys).associateWith { key ->
            (native.datasetSizes[key] ?: 0) + (upstream.datasetSizes[key] ?: 0)
        }
        return UsernameScanOutcome(
            sitesChecked = native.sitesChecked + upstream.sitesChecked,
            confirmed = (native.confirmed + upstream.confirmed)
                .distinctBy { SiteKey.of(it.profileUrl).ifEmpty { it.site.lowercase() } }
                .sortedWith(compareBy({ it.category.lowercase() }, { it.site.lowercase() })),
            datasetSizes = datasets,
            unreachable = issues.size,
            discarded = (native.discarded + upstream.discarded).distinct(),
            namesChecked = (native.namesChecked + upstream.namesChecked).distinct(),
            issues = issues
        )
    }
}
