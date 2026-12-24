package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Account-registration discovery for an email address.
 *
 * This is the job the Holehe and Blackbird Python modules do. Instead of shelling out to
 * them we ask the services directly: each check hits the site's own signup / availability /
 * status endpoint and reads the answer ("this address is already taken"), which is exactly
 * how those tools work under the hood.
 */
data class RegistrationHit(
    val site: String,
    val category: String,
    val source: String,
    val profileUrl: String,
    val statusCode: Int,
    val finalUrl: String = "",
    val evidence: String = "Matched a site-specific positive marker",
    val confidence: String = "Medium",
    val verificationStatus: String = "Registered response"
)

data class EmailRegistrationOutcome(
    val email: String,
    val sitesChecked: Int,
    val registered: List<RegistrationHit>,
    val unreachable: Int = 0,
    val error: String? = null,
    val discarded: List<String> = emptyList(),
    val notice: String? = null,
    val issues: List<SiteIssue> = emptyList()
)

object EmailRegistrationScanner {

    private val ROLE_MAILBOX_PREFIXES = setOf(
        "founders", "founder", "admin", "administrator", "info", "contact",
        "support", "help", "sales", "team", "hello", "hi", "office", "press",
        "media", "security", "billing", "legal", "careers", "hr", "jobs",
        "enquiries", "inquiries", "mail", "webmaster", "privacy", "ceo"
    )

    private val FREE_EMAIL_PROVIDERS = setOf(
        "gmail.com", "googlemail.com", "yahoo.com", "yahoo.co.uk", "outlook.com",
        "hotmail.com", "hotmail.co.uk", "live.com", "msn.com", "icloud.com",
        "me.com", "aol.com", "protonmail.com", "proton.me", "zoho.com",
        "gmx.com", "mail.com", "yandex.com"
    )

    private val SITE_NAME_SUFFIXES = listOf("keyserver", "email", "com", "net", "org", "co", "uk", "io")

    /**
     * Normalised key for a site name so native hits and Holehe hits for the same service
     * collapse to one result: "Twitter / X" vs "twitter", "WordPress.com" vs "wordpress",
     * "ProtonMail Keyserver" vs "protonmail".
     */
    internal fun siteKey(name: String): String {
        val base = name.substringBefore(" / ").substringBefore(" (").lowercase().filter { it.isLetterOrDigit() }
        var key = base
        for (suffix in SITE_NAME_SUFFIXES) {
            if (key.length > suffix.length + 2 && key.endsWith(suffix)) {
                key = key.dropLast(suffix.length)
                break
            }
        }
        return key
    }

    /** The part of the address before the `@`, used for the handle-side scan. */
    fun localPart(email: String): String? {
        val clean = email.trim().lowercase()
        val local = clean.substringBefore('@').trim()
        val domain = clean.substringAfter('@', "").trim()
        if (local.length < 2 || !clean.contains('@')) return null

        // If it's a role mailbox (e.g. founders@xerj.org), pivot to the custom domain brand ("xerj")
        if (local in ROLE_MAILBOX_PREFIXES) {
            if (domain.isNotBlank() && domain !in FREE_EMAIL_PROVIDERS) {
                val domainBrand = domain.substringBefore('.')
                if (domainBrand.length >= 3) return domainBrand
            }
            return null
        }
        return local
    }

    suspend fun scan(
        email: String,
        concurrency: Int = 16,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): EmailRegistrationOutcome = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (!EmailScanner.isValidEmailAddress(clean)) {
            return@withContext EmailRegistrationOutcome(
                email = clean, sitesChecked = 0, registered = emptyList(),
                error = "Enter a valid email address"
            )
        }

        val probes = OsintDatasets.loadEmailDatabase()
        if (probes.isEmpty()) {
            return@withContext EmailRegistrationOutcome(
                email = clean, sitesChecked = 0, registered = emptyList(),
                error = "Could not load the registration-check database. Check your connection."
            )
        }

        val semaphore = Semaphore(concurrency)
        val counter = AtomicInteger(0)
        // Control checks for found sites run after the main pass, so they count as work too.
        val totalUnits = AtomicInteger(probes.size)
        val unreachable = AtomicInteger(0)

        val results = probes.map { probe ->
            async {
                val result = HostGate.runOrNull(HostGate.hostKey(probe.urlTemplate)) {
                    semaphore.withPermit {
                        ResilientProbe.evaluate(probe, clean, timeoutMs = 12_000)
                    }
                } ?: coolingDownResult(probe, clean)
                if (result.verdict == ProbeVerdict.UNKNOWN) unreachable.incrementAndGet()
                onProgress(counter.incrementAndGet(), totalUnits.get())
                result
            }
        }.awaitAll()

        val domain = clean.substringAfter('@')
        val found = results.filter { it.verdict == ProbeVerdict.FOUND }
        if (found.isNotEmpty()) {
            totalUnits.addAndGet(found.size)
            onProgress(counter.get(), totalUnits.get())
        }
        val (kept, dropped) = coroutineScope {
            val controlSemaphore = Semaphore(concurrency.coerceAtLeast(1))
            val controlResults = found.map { hit ->
                async {
                    val control = controlSemaphore.withPermit {
                        val fakeEmail = HitVerifier.randomLocalPart() + "@" + domain
                        HostGate.runOrNull(HostGate.hostKey(hit.site.urlTemplate)) {
                            ResilientProbe.evaluate(hit.site, fakeEmail, timeoutMs = 12_000)
                        } ?: coolingDownResult(hit.site, fakeEmail)
                    }
                    onProgress(counter.incrementAndGet(), totalUnits.get())
                    control
                }
            }.awaitAll()

            val keptList = ArrayList<Pair<ProbeResult, ProbeResult>>()
            val droppedList = ArrayList<String>()
            found.forEachIndexed { i, hit ->
                val control = controlResults[i]
                if (control.verdict == ProbeVerdict.FOUND) {
                    droppedList += hit.site.name
                } else {
                    keptList += hit to control
                }
            }
            keptList to droppedList
        }

        val registered = kept
            .map { (hit, control) ->
                val controlInconclusive = control.verdict == ProbeVerdict.UNKNOWN
                RegistrationHit(
                    site = hit.site.name,
                    category = hit.site.category,
                    source = hit.site.source,
                    profileUrl = OsintDatasets.cleanProfileUrl(hit.site.name, hit.profileUrl),
                    statusCode = hit.statusCode,
                    finalUrl = hit.finalUrl,
                    evidence = hit.evidence + if (controlInconclusive) " • control check inconclusive" else " • control check passed",
                    confidence = if (controlInconclusive) "Uncertain" else confidenceFor(hit),
                    verificationStatus = if (controlInconclusive) "Unavailable / uncertain" else "Registered response"
                )
            }
            .sortedWith(compareBy({ it.category.lowercase() }, { it.site.lowercase() }))

        val fullListLoaded = probes.any { it.source == OsintDatasets.SRC_BLACKBIRD }
        val issues = results
            .filter { it.verdict == ProbeVerdict.UNKNOWN }
            .map { result ->
                SiteIssue(
                    site = result.site.name,
                    profileUrl = result.profileUrl,
                    reason = result.failure ?: ProbeFailure.INCONCLUSIVE,
                    detail = result.evidence
                )
            }

        EmailRegistrationOutcome(
            email = clean,
            sitesChecked = probes.size,
            registered = registered,
            unreachable = unreachable.get(),
            discarded = dropped,
            issues = issues,
            notice = if (fullListLoaded) null else
                "Only ${probes.size} built-in checks ran because the full site list could not be downloaded."
        )
    }

    suspend fun retry(
        email: String,
        issues: List<SiteIssue>,
        concurrency: Int = 2
    ): EmailRegistrationOutcome = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (!EmailScanner.isValidEmailAddress(clean)) {
            return@withContext EmailRegistrationOutcome(clean, 0, emptyList(), error = "Enter a valid email address")
        }
        val retryable = issues.filter { it.retryable }
        if (retryable.isEmpty()) return@withContext EmailRegistrationOutcome(clean, 0, emptyList(), issues = issues)
        val wanted = retryable.map { it.site.lowercase() }.toSet()
        val probes = OsintDatasets.loadEmailDatabase().filter { it.name.lowercase() in wanted }
        val foundNames = probes.map { it.name.lowercase() }.toSet()
        val pending = (issues.filterNot { it.retryable } + retryable.filter { it.site.lowercase() !in foundNames }).toMutableList()
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        val results = coroutineScope {
            probes.map { probe ->
                async {
                    val result = HostGate.runOrNull(HostGate.hostKey(probe.urlTemplate)) {
                        semaphore.withPermit { ResilientProbe.evaluate(probe, clean, timeoutMs = 12_000) }
                    } ?: coolingDownResult(probe, clean)
                    probe to result
                }
            }.awaitAll()
        }
        val found = results.filter { it.second.verdict == ProbeVerdict.FOUND }
        val controls = coroutineScope {
            val controlSemaphore = Semaphore(concurrency.coerceAtLeast(1))
            found.map { (probe, _) ->
                async {
                    controlSemaphore.withPermit {
                        val fakeEmail = HitVerifier.randomLocalPart() + "@" + clean.substringAfter('@')
                        probe.name.lowercase() to (HostGate.runOrNull(HostGate.hostKey(probe.urlTemplate)) {
                            ResilientProbe.evaluate(probe, fakeEmail, timeoutMs = 12_000)
                        } ?: coolingDownResult(probe, fakeEmail))
                    }
                }
            }.awaitAll().toMap()
        }
        val hits = mutableListOf<RegistrationHit>()
        val discarded = mutableListOf<String>()
        val stillFailed = mutableListOf<SiteIssue>()
        results.forEach { (probe, result) ->
            when (result.verdict) {
                ProbeVerdict.NOT_FOUND -> Unit
                ProbeVerdict.UNKNOWN -> stillFailed += SiteIssue(
                    probe.name, result.profileUrl, result.failure ?: ProbeFailure.INCONCLUSIVE, result.evidence
                )
                ProbeVerdict.FOUND -> {
                    val control = controls[probe.name.lowercase()]
                    if (control?.verdict == ProbeVerdict.FOUND) {
                        discarded += probe.name
                    } else {
                        val controlUnknown = control?.verdict == ProbeVerdict.UNKNOWN
                        hits += RegistrationHit(
                            site = probe.name,
                            category = probe.category,
                            source = probe.source,
                            profileUrl = OsintDatasets.cleanProfileUrl(probe.name, result.profileUrl),
                            statusCode = result.statusCode,
                            finalUrl = result.finalUrl,
                            evidence = result.evidence + if (controlUnknown) " • control check inconclusive" else " • control check passed",
                            confidence = if (controlUnknown) "Uncertain" else confidenceFor(result),
                            verificationStatus = if (controlUnknown) "Unavailable / uncertain" else "Registered response"
                        )
                    }
                }
            }
        }
        val issuesLeft = (pending + stillFailed).distinctBy { it.site.lowercase() }
        EmailRegistrationOutcome(
            email = clean,
            sitesChecked = probes.size,
            registered = hits,
            unreachable = issuesLeft.size,
            discarded = discarded,
            issues = issuesLeft
        )
    }

    suspend fun recheck(email: String, siteName: String): RegistrationHit? = withContext(Dispatchers.IO) {
        val probe = OsintDatasets.findEmailProbe(siteName) ?: return@withContext null
        val result = HostGate.runOrNull(HostGate.hostKey(probe.urlTemplate)) {
            OsintDatasets.evaluate(probe, email, timeoutMs = 12_000)
        } ?: coolingDownResult(probe, email)
        if (result.verdict != ProbeVerdict.FOUND) {
            return@withContext RegistrationHit(
                site = result.site.name,
                category = result.site.category,
                source = result.site.source,
                profileUrl = result.profileUrl,
                statusCode = result.statusCode,
                finalUrl = result.finalUrl,
                evidence = result.evidence,
                confidence = confidenceFor(result),
                verificationStatus = when (result.verdict) {
                    ProbeVerdict.NOT_FOUND -> "Not found"
                    else -> "Unavailable / uncertain"
                }
            )
        }

        val domain = email.substringAfter('@')
        val control = HostGate.runOrNull(HostGate.hostKey(probe.urlTemplate)) {
            ResilientProbe.evaluate(probe, HitVerifier.randomLocalPart() + "@" + domain, timeoutMs = 12_000)
        } ?: coolingDownResult(probe, email)
        if (control.verdict == ProbeVerdict.FOUND) {
            return@withContext null
        }

        val controlInconclusive = control.verdict == ProbeVerdict.UNKNOWN
        RegistrationHit(
            site = result.site.name,
            category = result.site.category,
            source = result.site.source,
            profileUrl = OsintDatasets.cleanProfileUrl(result.site.name, result.profileUrl),
            statusCode = result.statusCode,
            finalUrl = result.finalUrl,
            evidence = result.evidence + if (controlInconclusive) " • control check inconclusive" else " • control check passed",
            confidence = if (controlInconclusive) "Uncertain" else confidenceFor(result),
            verificationStatus = if (controlInconclusive) "Unavailable / uncertain" else "Registered response"
        )
    }

    private fun coolingDownResult(probe: SiteProbe, email: String): ProbeResult {
        val profileUrl = OsintDatasets.cleanProfileUrl(
            probe.name,
            probe.profileTemplate.replace("{account}", email)
        )
        return ProbeResult(
            site = probe,
            verdict = ProbeVerdict.UNKNOWN,
            profileUrl = profileUrl,
            statusCode = 429,
            evidence = "Rate-limited: this site is cooling down after a 429",
            failure = ProbeFailure.RATE_LIMITED
        )
    }

    private fun confidenceFor(result: ProbeResult): String = when (result.verdict) {
        ProbeVerdict.FOUND -> if (result.evidence.contains("site-specific")) "High" else "Medium"
        ProbeVerdict.UNKNOWN -> "Uncertain"
        ProbeVerdict.NOT_FOUND -> "None"
    }
}
