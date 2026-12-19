package com.example.phone_number_lookup

/** A scanner-neutral confidence band. It describes evidence quality, not identity certainty. */
enum class EvidenceConfidence { HIGH, MODERATE, LOW, UNVERIFIED, UNKNOWN }

enum class EvidenceKind {
    ACCOUNT, PROFILE, NAME, USERNAME, LOCATION, AVATAR, LINK,
    BREACH, ACTIVITY, PHONE_REPUTATION, DOMAIN, NETWORK
}

enum class EvidenceSourceState {
    RESULTS, NO_RESULTS, PARTIAL, BLOCKED, ERROR, SKIPPED, CHECKING, NOT_CHECKED, UNKNOWN
}

data class UnifiedEvidenceItem(
    val id: String,
    val kind: EvidenceKind,
    val title: String,
    val value: String,
    val source: String,
    val confidence: EvidenceConfidence = EvidenceConfidence.UNKNOWN,
    val detail: String = "",
    val url: String? = null,
    val observedAt: Long? = null,
)

data class UnifiedSourceStatus(
    val source: String,
    val state: EvidenceSourceState,
    val detail: String,
    val resultCount: Int? = null,
)

data class UnifiedScanEvidence(
    val target: String,
    val scanType: String,
    val startedAt: Long,
    val items: List<UnifiedEvidenceItem>,
    val sources: List<UnifiedSourceStatus>,
)

object UnifiedEvidenceBuilder {
    fun confidence(label: String?): EvidenceConfidence {
        val value = label.orEmpty().lowercase()
        return when {
            "high" in value -> EvidenceConfidence.HIGH
            "moderate" in value || "medium" in value -> EvidenceConfidence.MODERATE
            "low" in value -> EvidenceConfidence.LOW
            "unverified" in value || "upstream" in value || "possible" in value -> EvidenceConfidence.UNVERIFIED
            "none" in value || "uncertain" in value || value.isBlank() -> EvidenceConfidence.UNKNOWN
            else -> EvidenceConfidence.UNKNOWN
        }
    }

    fun username(
        target: String,
        startedAt: Long,
        hits: List<UsernameHit>,
        sitesChecked: Int,
        datasetSizes: Map<String, Int>,
        issues: List<SiteIssue>,
        discarded: Int,
        isScanning: Boolean,
        identity: IdentityEnrichmentReport?,
        isIdentityScanning: Boolean,
    ): UnifiedScanEvidence {
        val items = hits.map { hit ->
            item(
                kind = EvidenceKind.PROFILE,
                title = hit.site,
                value = hit.queriedName.ifBlank { target },
                source = hit.source,
                confidence = confidence(hit.confidence),
                detail = "${hit.verificationStatus} · ${hit.evidence}",
                url = hit.profileUrl,
                id = "profile|${hit.site}|${hit.profileUrl}",
            )
        }.toMutableList()
        identity?.keybaseDisplayName?.let { items += item(EvidenceKind.NAME, it, it, "Keybase", EvidenceConfidence.MODERATE, "Public identity metadata") }
        identity?.keybaseProofs.orEmpty().forEach { proof -> items += item(EvidenceKind.LINK, "${proof.service} proof", proof.handle, "Keybase", EvidenceConfidence.HIGH, "Published identity proof link", proof.proofUrl) }
        identity?.pgpRecords.orEmpty().forEach { pgp -> items += item(EvidenceKind.LINK, "OpenPGP key ${pgp.keyId}", pgp.uids.joinToString(", "), pgp.source, EvidenceConfidence.MODERATE, listOfNotNull(pgp.createdDate?.let { "created $it" }, pgp.source).joinToString(" · ")) }
        identity?.waybackSnapshots.orEmpty().forEach { wb -> items += item(EvidenceKind.ACTIVITY, "Archive snapshots", "${wb.snapshotCount} captures", "Internet Archive", EvidenceConfidence.MODERATE, "${wb.firstSeen ?: "?"} to ${wb.lastSeen ?: "?"}", wb.latestArchiveUrl) }
        identity?.avatarUrls.orEmpty().forEach { avatar -> items += item(EvidenceKind.AVATAR, "Profile photo", avatar.value, "unavatar.io", EvidenceConfidence.MODERATE, "Public profile image (${avatar.source})", avatar.value) }
        identity?.hudsonRockHits.orEmpty().forEach { hit ->
            val detail = listOfNotNull(hit.stealerFamily, hit.dateCompromised, hit.ip, hit.computerName, hit.operatingSystem).joinToString(" · ")
            items += item(EvidenceKind.BREACH, "Hudson Rock stealer log", detail.ifBlank { "Infostealer record" }, "Hudson Rock Cavalier", EvidenceConfidence.HIGH, "Infostealer infection record linked to this username; confirm the device belongs to the person.", "https://cavalier.hudsonrock.com/", id = "stealer|${hit.dateCompromised}|${hit.ip}|${hit.computerName}")
        }
        val statuses = datasetSizes.map { (name, count) ->
            UnifiedSourceStatus(name, EvidenceSourceState.RESULTS, "$count site definitions loaded", count)
        }.toMutableList()
        statuses += UnifiedSourceStatus(
            "Live profile checks",
            when {
                isScanning -> EvidenceSourceState.CHECKING
                sitesChecked == 0 -> EvidenceSourceState.UNKNOWN
                issues.isNotEmpty() -> EvidenceSourceState.PARTIAL
                hits.isNotEmpty() -> EvidenceSourceState.RESULTS
                else -> EvidenceSourceState.NO_RESULTS
            },
            when {
                isScanning -> "Checking public profiles; positive hits are control-tested against a made-up username."
                sitesChecked == 0 -> "No site checks completed; this is not a negative result."
                else -> "$sitesChecked sites checked; ${hits.size} control-tested profile matches, ${issues.size} inconclusive, $discarded false-positive controls discarded."
            },
            hits.size,
        )
        if (issues.isNotEmpty()) statuses += UnifiedSourceStatus(
            "Retryable / inconclusive sites", EvidenceSourceState.PARTIAL,
            "${issues.size} sites need attention; retryable failures are available in the source issue list.", issues.size
        )
        statuses += UnifiedSourceStatus("Keybase / OpenPGP / archive enrichment", when { isIdentityScanning -> EvidenceSourceState.CHECKING; identity == null -> EvidenceSourceState.NOT_CHECKED; identity.hasData -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isIdentityScanning -> "Checking public proofs and archive metadata."; identity == null -> "Not checked."; identity.hasData -> "${identity.keybaseProofs.size} Keybase proof(s), ${identity.pgpRecords.size} key(s), ${identity.waybackSnapshots.size} archive summary/summaries."; else -> "No enrichment records returned; provider no-match responses and transport failures are not separately retained." })
        statuses += UnifiedSourceStatus("unavatar profile photos", when { isIdentityScanning -> EvidenceSourceState.CHECKING; identity == null -> EvidenceSourceState.NOT_CHECKED; identity.avatarUrls.isNotEmpty() -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isIdentityScanning -> "Looking up public profile photos."; identity == null -> "Not checked."; identity.avatarUrls.isNotEmpty() -> "${identity.avatarUrls.size} profile photo(s) returned."; else -> "No photo returned, or no confirmed site matched a supported unavatar provider." }, identity?.avatarUrls?.size)
        statuses += UnifiedSourceStatus("Hudson Rock stealer logs", when { isIdentityScanning -> EvidenceSourceState.CHECKING; identity == null -> EvidenceSourceState.NOT_CHECKED; identity.hudsonRockHits.isNotEmpty() -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isIdentityScanning -> "Checking Hudson Rock Cavalier for this username."; identity == null -> "Not checked."; identity.hudsonRockHits.isNotEmpty() -> "${identity.hudsonRockHits.size} infostealer record(s) returned; these are username matches, not proof of ownership."; else -> "No infostealer record returned for this username." }, identity?.hudsonRockHits?.size)
        return UnifiedScanEvidence(target, "Username", startedAt, items, statuses)
    }

    fun email(
        target: String,
        startedAt: Long,
        registrations: List<RegistrationHit>,
        registrationChecked: Int,
        registrationTotal: Int,
        registrationIssues: List<SiteIssue>,
        registrationDiscarded: Int,
        isRegistrationScanning: Boolean,
        registrationFailed: Boolean,
        breach: BreachReport?,
        isBreachScanning: Boolean,
        domain: EmailDomainReport?,
        isDomainScanning: Boolean,
        attribution: EmailAttributionReport?,
        isAttributionScanning: Boolean,
        handleHits: List<UsernameHit>,
        handleSitesChecked: Int,
        isHandleScanning: Boolean,
        identity: IdentityEnrichmentReport?,
        isIdentityScanning: Boolean,
    ): UnifiedScanEvidence {
        val items = mutableListOf<UnifiedEvidenceItem>()
        registrations.forEach { hit ->
            items += item(
                EvidenceKind.ACCOUNT, hit.site, target, hit.source,
                confidence(hit.confidence), "${hit.verificationStatus} · ${hit.evidence}", hit.profileUrl,
                id = "account|${hit.site}|${hit.source}",
            )
        }
        attribution?.namesFound.orEmpty().forEach { items += item(EvidenceKind.NAME, it.value, it.value, it.source, EvidenceConfidence.MODERATE, "Public profile metadata") }
        attribution?.usernamesFound.orEmpty().forEach { items += item(EvidenceKind.USERNAME, it.value, it.value, it.source, EvidenceConfidence.MODERATE, "Public profile metadata") }
        attribution?.phonesFound.orEmpty().forEach { items += item(EvidenceKind.PHONE_REPUTATION, it.value, it.value, it.source, EvidenceConfidence.MODERATE, "Public source phone number") }
        attribution?.locationsFound.orEmpty().forEach { items += item(EvidenceKind.LOCATION, it.value, it.value, it.source, EvidenceConfidence.MODERATE, "Public source location") }
        attribution?.avatarUrls.orEmpty().forEach { url -> items += item(EvidenceKind.AVATAR, "Profile image", url, "Public profile metadata", EvidenceConfidence.MODERATE, "Image URL returned by a public profile source", url) }
        attribution?.profileLinks.orEmpty().forEach { link -> items += item(EvidenceKind.LINK, link.platform, link.handle, link.platform, EvidenceConfidence.MODERATE, "Public profile link", link.url) }
        identity?.keybaseDisplayName?.let { items += item(EvidenceKind.NAME, it, it, "Keybase", EvidenceConfidence.MODERATE, "Public identity metadata") }
        identity?.keybaseProofs.orEmpty().forEach { proof -> items += item(EvidenceKind.LINK, "${proof.service} proof", proof.handle, "Keybase", EvidenceConfidence.HIGH, "Published identity proof link", proof.proofUrl) }
        identity?.pgpRecords.orEmpty().forEach { pgp -> items += item(EvidenceKind.LINK, "OpenPGP key ${pgp.keyId}", pgp.uids.joinToString(", "), pgp.source, EvidenceConfidence.MODERATE, listOfNotNull(pgp.createdDate?.let { "created $it" }, pgp.source).joinToString(" · ")) }
        identity?.waybackSnapshots.orEmpty().forEach { wb -> items += item(EvidenceKind.ACTIVITY, "Archive snapshots", "${wb.snapshotCount} captures", "Internet Archive", EvidenceConfidence.MODERATE, "${wb.firstSeen ?: "?"} to ${wb.lastSeen ?: "?"}", wb.latestArchiveUrl) }
        identity?.avatarUrls.orEmpty().forEach { avatar -> items += item(EvidenceKind.AVATAR, "Profile photo", avatar.value, "unavatar.io", EvidenceConfidence.MODERATE, "Public profile image (${avatar.source})", avatar.value) }
        breach?.orelys?.breaches.orEmpty().forEach { b ->
            val meta = listOfNotNull(b.breachDate, b.dataTypes.take(4).joinToString(", ").takeIf { it.isNotBlank() }).joinToString(" · ")
            items += item(EvidenceKind.BREACH, "Orelys: ${b.name}", meta.ifBlank { b.name }, "Orelys breach check", EvidenceConfidence.MODERATE, "Breach name and exposed data types (no values)", id = "orelys|${b.name}")
        }
        handleHits.forEach { hit -> items += item(EvidenceKind.PROFILE, hit.site, hit.queriedName, hit.source, confidence(hit.confidence), "Handle match; it does not by itself prove this email owns the profile.", hit.profileUrl) }
        attribution?.timeline.orEmpty().forEach { event -> items += item(EvidenceKind.ACTIVITY, event.label, event.date, event.source, EvidenceConfidence.MODERATE, "Publicly reported activity/date") }
        breach?.breachNames.orEmpty().forEach { name -> items += item(EvidenceKind.BREACH, name, name, "Breach lookup", EvidenceConfidence.MODERATE, "Reported breach record; exposed fields are not inferred", observedAt = breach?.checkedAt) }
        domain?.let { report ->
            report.mxProvider?.let { items += item(EvidenceKind.DOMAIN, "Mail provider", it, "Email-domain DNS", EvidenceConfidence.HIGH, "Inferred from returned MX records") }
            if (report.spf != null) items += item(EvidenceKind.DOMAIN, "SPF", report.spf.toString(), "Email-domain DNS", EvidenceConfidence.HIGH, "DNS TXT check")
            if (report.dmarc != null) items += item(EvidenceKind.DOMAIN, "DMARC", report.dmarc.toString(), "Email-domain DNS", EvidenceConfidence.HIGH, "DNS TXT check")
            if (report.dkimChecked || report.dkimSelectors.isNotEmpty()) {
                items += item(
                    EvidenceKind.DOMAIN,
                    "DKIM",
                    if (report.dkimSelectors.isEmpty()) "None found in common selectors" else report.dkimSelectors.joinToString(", "),
                    "Email-domain DNS",
                    EvidenceConfidence.HIGH,
                    "TXT records at selector._domainkey.${report.domain}"
                )
            }
            report.mtaSts?.let { present ->
                items += item(
                    EvidenceKind.DOMAIN,
                    "MTA-STS",
                    if (present) (report.mtaStsMode ?: "Present") else "Missing",
                    "Email-domain DNS",
                    EvidenceConfidence.HIGH,
                    "TXT record at _mta-sts.${report.domain} and policy file"
                )
            }
            if (report.caaRecords.isNotEmpty() || report.caaChecked) {
                items += item(
                    EvidenceKind.DOMAIN,
                    "CAA",
                    if (report.caaRecords.isEmpty()) "None" else report.caaRecords.joinToString("; ").take(160),
                    "Email-domain DNS",
                    EvidenceConfidence.HIGH,
                    "Certificate Authority Authorization records"
                )
            }
            report.dnssec?.let { signed ->
                items += item(
                    EvidenceKind.DOMAIN,
                    "DNSSEC",
                    if (signed) "DS/DNSKEY found" else "No DS/DNSKEY found",
                    "Email-domain DNS",
                    EvidenceConfidence.HIGH,
                    "DNSSEC delegation check for ${report.domain}"
                )
            }
            if (report.disifyChecked) {
                val detail = "disposable=${report.disifyDisposable} · dns=${report.disifyDns} · role=${report.disifyRole} · free=${report.disifyFree} · confidence=${report.disifyConfidence ?: 0}%" +
                    (if (report.disifySignals.isNotEmpty()) " · signals: ${report.disifySignals.joinToString(", ")}" else "")
                items += item(EvidenceKind.DOMAIN, "Disify email validation", detail, "disify.com", EvidenceConfidence.MODERATE, "Free disposable/role/DNS email checker", id = "disify|$target")
            }
            if (report.kickboxDisposable != null || report.debounceDisposable != null) {
                val detail = "Kickbox Open=${report.kickboxDisposable ?: "no answer"} · DeBounce=${report.debounceDisposable ?: "no answer"}"
                items += item(EvidenceKind.DOMAIN, "Extra disposable checks", detail, "Kickbox Open / DeBounce", EvidenceConfidence.MODERATE, "Free keyless disposable-domain checks", id = "keyless-disposable|$target")
            }
        }
        val sources = mutableListOf<UnifiedSourceStatus>()
        sources += UnifiedSourceStatus(
            "Email registration checks",
            when { isRegistrationScanning -> EvidenceSourceState.CHECKING; registrationFailed -> EvidenceSourceState.ERROR; registrationTotal == 0 -> EvidenceSourceState.UNKNOWN; registrationIssues.isNotEmpty() -> EvidenceSourceState.PARTIAL; registrations.any { it.verificationStatus == "Registered response" } -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS },
            when { isRegistrationScanning -> "Checked $registrationChecked of $registrationTotal endpoints so far."; registrationFailed -> "The endpoint scan failed before it could complete."; registrationTotal == 0 -> "No endpoint checks completed; no conclusion can be drawn."; else -> "$registrationTotal endpoints checked; ${registrations.count { it.verificationStatus == "Registered response" }} independently control-checked; ${registrations.count { it.verificationStatus != "Registered response" }} uncertain/upstream; $registrationDiscarded control false positives discarded." },
            registrations.size,
        )
        if (registrationIssues.isNotEmpty()) sources += UnifiedSourceStatus("Email endpoints with issues", EvidenceSourceState.PARTIAL, "${registrationIssues.size} endpoint(s) need retry or manual review.", registrationIssues.size)
        sources += UnifiedSourceStatus("Breach lookup", when { isBreachScanning -> EvidenceSourceState.CHECKING; breach == null -> EvidenceSourceState.NOT_CHECKED; breach.error != null -> EvidenceSourceState.ERROR; breach.breached -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isBreachScanning -> "Checking breach sources."; breach == null -> "Not checked."; breach.error != null -> breach.error; breach.breached -> "${breach.breachNames.size} record(s) returned."; else -> "No records returned by the queried sources; this is not proof that no breach exists." }, breach?.breachNames?.size)
        sources += UnifiedSourceStatus("Email domain signals", when { isDomainScanning -> EvidenceSourceState.CHECKING; domain == null -> EvidenceSourceState.NOT_CHECKED; domain.error != null -> EvidenceSourceState.PARTIAL; else -> EvidenceSourceState.RESULTS }, when { isDomainScanning -> "Checking mail/DNS signals."; domain == null -> "Not checked."; domain.error != null -> "Partial or unavailable: ${domain.error}"; else -> "Mail routing, SPF, DMARC, DKIM, MTA-STS, CAA and DNSSEC checked." })
        if (domain?.disifyChecked == true) {
            sources += UnifiedSourceStatus("Disify email validation", EvidenceSourceState.RESULTS, "Disposable=${domain.disifyDisposable} · DNS=${domain.disifyDns} · Role=${domain.disifyRole} · Free=${domain.disifyFree} · confidence ${domain.disifyConfidence ?: 0}%")
        }
        sources += UnifiedSourceStatus("Public identity attribution", when { isAttributionScanning -> EvidenceSourceState.CHECKING; attribution == null -> EvidenceSourceState.NOT_CHECKED; attribution.hasData -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isAttributionScanning -> "Checking public profile metadata."; attribution == null -> "Not checked."; attribution.hasData -> "${attribution.profileLinks.size} public links, ${attribution.namesFound.size} names, ${attribution.phonesFound.size} phone numbers, ${attribution.usernamesFound.size} usernames, ${attribution.locationsFound.size} locations."; else -> "No attribution record returned; provider no-match responses and transport failures are not separately retained." })
        sources += UnifiedSourceStatus("Email local-part username checks", when { isHandleScanning -> EvidenceSourceState.CHECKING; handleSitesChecked == 0 -> EvidenceSourceState.UNKNOWN; handleHits.isNotEmpty() -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isHandleScanning -> "Checking the part before @ as a possible username."; handleSitesChecked == 0 -> "No username checks completed."; else -> "$handleSitesChecked sites checked; matches are handle correlations, not proof of email ownership." }, handleHits.size)
        sources += UnifiedSourceStatus("Keybase / OpenPGP identity enrichment", when { isIdentityScanning -> EvidenceSourceState.CHECKING; identity == null -> EvidenceSourceState.NOT_CHECKED; identity.hasData -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isIdentityScanning -> "Checking public proofs and key records."; identity == null -> "Not checked."; identity.hasData -> "${identity.keybaseProofs.size} Keybase proof(s), ${identity.pgpRecords.size} PGP key(s)."; else -> "No enrichment record returned; provider no-match responses and transport failures are not separately retained." })
        if (identity?.avatarUrls?.isNotEmpty() == true) {
            sources += UnifiedSourceStatus("unavatar profile photos", EvidenceSourceState.RESULTS, "${identity.avatarUrls.size} profile photo(s) returned for this email address.")
        }
        return UnifiedScanEvidence(target, "Email", startedAt, items.distinctBy { it.id }, sources)
    }

    fun phone(
        target: String,
        startedAt: Long,
        searchResults: List<SearchResultItem>,
        searchError: String?,
        isSearching: Boolean,
        spam: SpamReport?,
        isSpamScanning: Boolean,
        reputations: List<ReputationReport>,
        supportedReputationSources: List<String>,
        isReputationScanning: Boolean,
        phoneInfoga: PhoneInfogaReport?,
        isPhoneInfogaServerRunning: Boolean,
    ): UnifiedScanEvidence {
        val items = mutableListOf<UnifiedEvidenceItem>()
        searchResults.forEach { result -> items += item(EvidenceKind.PHONE_REPUTATION, result.title, result.snippet, result.source, EvidenceConfidence.LOW, "Search-index result; confirm the page directly.", result.url) }
        spam?.let { report ->
            if (report.score != null || report.comments != null) items += item(EvidenceKind.PHONE_REPUTATION, "tellows score ${report.scoreLabel}", report.riskLabel, report.source, confidence(report.confidenceLabel), "${report.comments ?: 0} community comments", observedAt = report.checkedAt)
        }
        reputations.filter { it.hasReports }.forEach { rep -> items += item(EvidenceKind.PHONE_REPUTATION, rep.source, "${rep.reportCount} community report(s)", rep.source, EvidenceConfidence.LOW, rep.samples.joinToString("; "), rep.url) }
        phoneInfoga?.scans.orEmpty().filter { it.status == PhoneInfogaStatus.OK }.forEach { scan ->
            scan.rows.forEach { (label, value) -> items += item(EvidenceKind.PHONE_REPUTATION, label, value, "PhoneInfoga · ${scan.scanner}", EvidenceConfidence.LOW, "Third-party scanner output") }
            scan.labeledLinks.forEach { (label, url) -> items += item(EvidenceKind.LINK, label, url, "PhoneInfoga · ${scan.scanner}", EvidenceConfidence.LOW, "Open the source to verify", url) }
            scan.links.filterNot { link -> scan.labeledLinks.any { it.second == link } }.forEach { url -> items += item(EvidenceKind.LINK, "PhoneInfoga link", url, "PhoneInfoga · ${scan.scanner}", EvidenceConfidence.LOW, "Open the source to verify", url) }
        }
        val sources = mutableListOf<UnifiedSourceStatus>()
        sources += UnifiedSourceStatus("Public web search", when { isSearching -> EvidenceSourceState.CHECKING; searchError?.contains("block", true) == true || searchError?.contains("bot check", true) == true -> EvidenceSourceState.BLOCKED; searchError != null -> EvidenceSourceState.ERROR; searchResults.isNotEmpty() -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isSearching -> "Search in progress."; searchError != null -> "$searchError No negative conclusion is possible."; searchResults.isNotEmpty() -> "${searchResults.size} indexed results returned; each needs manual source review."; else -> "No indexed results returned for this query." }, searchResults.size)
        if (supportedReputationSources.isEmpty()) sources += UnifiedSourceStatus("Regional crowd-report sources", EvidenceSourceState.SKIPPED, "No additional no-key source currently supports this number's region; this is not a no-report result.")
        sources += UnifiedSourceStatus("tellows", when { isSpamScanning -> EvidenceSourceState.CHECKING; spam == null -> EvidenceSourceState.NOT_CHECKED; spam.error != null -> EvidenceSourceState.ERROR; spam.hasCommunityReports -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isSpamScanning -> "Checking caller reports."; spam == null -> "Not checked."; spam.error != null -> spam.error; spam.hasCommunityReports -> "${spam.comments ?: 0} community comment(s); crowd reports are not identity proof."; else -> "No community reports; tellows default score is not evidence." }, spam?.comments)
        supportedReputationSources.forEach { source ->
            val rep = reputations.firstOrNull { it.source.equals(source, true) }
            sources += UnifiedSourceStatus(source, when { isReputationScanning -> EvidenceSourceState.CHECKING; rep == null -> EvidenceSourceState.UNKNOWN; rep.error != null -> EvidenceSourceState.ERROR; rep.hasReports -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isReputationScanning -> "Checking."; rep == null -> "Source did not return a result; no conclusion."; rep.error != null -> rep.error; rep.hasReports -> "${rep.reportCount} crowd report(s)."; else -> "No reports on this source." }, rep?.reportCount)
        }
        sources += UnifiedSourceStatus("PhoneInfoga", when { isPhoneInfogaServerRunning -> EvidenceSourceState.CHECKING; phoneInfoga == null -> EvidenceSourceState.NOT_CHECKED; phoneInfoga.error != null -> EvidenceSourceState.ERROR; phoneInfoga.scans.any { it.status == PhoneInfogaStatus.ERROR } -> EvidenceSourceState.PARTIAL; phoneInfoga.scans.any { it.status == PhoneInfogaStatus.OK && (it.rows.isNotEmpty() || it.links.isNotEmpty() || it.labeledLinks.isNotEmpty()) } -> EvidenceSourceState.RESULTS; phoneInfoga.scans.any { it.status == PhoneInfogaStatus.OK } -> EvidenceSourceState.NO_RESULTS; else -> EvidenceSourceState.SKIPPED }, when { isPhoneInfogaServerRunning -> "Running scanners."; phoneInfoga == null -> "Optional scan not run."; phoneInfoga.error != null -> phoneInfoga.error; else -> "${phoneInfoga.scans.count { it.status == PhoneInfogaStatus.OK }} ran, ${phoneInfoga.scans.count { it.status == PhoneInfogaStatus.SKIPPED }} skipped, ${phoneInfoga.scans.count { it.status == PhoneInfogaStatus.ERROR }} failed; a completed scanner may legitimately return no rows." }, phoneInfoga?.scans?.count { it.status == PhoneInfogaStatus.OK })
        return UnifiedScanEvidence(target, "Phone", startedAt, items.distinctBy { it.id }, sources)
    }

    fun domain(target: String, startedAt: Long, report: DomainOsintReport?, isScanning: Boolean): UnifiedScanEvidence {
        val items = mutableListOf<UnifiedEvidenceItem>()
        report?.let { data ->
            data.aRecords.forEach { items += item(EvidenceKind.NETWORK, "A record", it, "Cloudflare DNS", EvidenceConfidence.HIGH, "DNS response") }
            data.aaaaRecords.forEach { items += item(EvidenceKind.NETWORK, "AAAA record", it, "Cloudflare DNS", EvidenceConfidence.HIGH, "DNS response") }
            data.mxRecords.forEach { items += item(EvidenceKind.DOMAIN, "MX record", it, "Cloudflare DNS", EvidenceConfidence.HIGH, "DNS response") }
            data.nsRecords.forEach { items += item(EvidenceKind.DOMAIN, "Nameserver", it, "Cloudflare DNS", EvidenceConfidence.HIGH, "DNS response") }
            data.txtRecords.take(12).forEach { record -> items += item(EvidenceKind.DOMAIN, if ("spf" in record.lowercase()) "SPF TXT" else if ("dmarc" in record.lowercase()) "DMARC TXT" else "TXT record", record, "Cloudflare DNS", EvidenceConfidence.HIGH, "DNS TXT response") }
            data.emailSecurity?.let { sec ->
                if (sec.dkimSelectors.isNotEmpty()) {
                    items += item(EvidenceKind.DOMAIN, "DKIM selectors", sec.dkimSelectors.joinToString(", "), "Email-domain DNS", EvidenceConfidence.HIGH, "TXT records at selector._domainkey.${data.domain}")
                }
                sec.mtaSts?.let { present ->
                    items += item(EvidenceKind.DOMAIN, "MTA-STS", if (present) (sec.mtaStsMode ?: "Present") else "Missing", "Email-domain DNS", EvidenceConfidence.HIGH, "TXT record at _mta-sts.${data.domain} and policy file")
                }
                if (sec.caaRecords.isNotEmpty() || sec.caaChecked) {
                    items += item(EvidenceKind.DOMAIN, "CAA", if (sec.caaRecords.isEmpty()) "None" else sec.caaRecords.joinToString("; ").take(160), "Email-domain DNS", EvidenceConfidence.HIGH, "Certificate Authority Authorization records")
                }
                sec.dnssec?.let { signed ->
                    items += item(EvidenceKind.DOMAIN, "DNSSEC", if (signed) "DS/DNSKEY found" else "No DS/DNSKEY found", "Email-domain DNS", EvidenceConfidence.HIGH, "DNSSEC delegation check for ${data.domain}")
                }
            }
            data.rdap?.let { rdap ->
                rdap.registrar?.let { items += item(EvidenceKind.DOMAIN, "Registrar", it, "RDAP", EvidenceConfidence.HIGH, "Domain registration data") }
                rdap.registeredDate?.let { items += item(EvidenceKind.ACTIVITY, "Domain registered", it, "RDAP", EvidenceConfidence.HIGH, "Registry event date") }
                rdap.expirationDate?.let { items += item(EvidenceKind.ACTIVITY, "Domain expires", it, "RDAP", EvidenceConfidence.HIGH, "Registry event date") }
                rdap.nameservers.forEach { items += item(EvidenceKind.DOMAIN, "RDAP nameserver", it, "RDAP", EvidenceConfidence.HIGH, "Domain registration data") }
            }
            data.subdomains.forEach { items += item(EvidenceKind.NETWORK, "Subdomain", it, "Certificate Transparency", EvidenceConfidence.MODERATE, "Certificate log entry") }
            data.shodanHost?.let { host ->
                host.ports.forEach { items += item(EvidenceKind.NETWORK, "Open port", it.toString(), "Shodan InternetDB", EvidenceConfidence.MODERATE, "Indexed host data") }
                host.vulns.forEach { items += item(EvidenceKind.NETWORK, "Vulnerability reference", it, "Shodan InternetDB", EvidenceConfidence.MODERATE, "Indexed vulnerability tag") }
                host.hostnames.forEach { items += item(EvidenceKind.NETWORK, "Observed hostname", it, "Shodan InternetDB", EvidenceConfidence.MODERATE, "Indexed host data") }
                host.cpes.forEach { items += item(EvidenceKind.NETWORK, "Service fingerprint", it, "Shodan InternetDB", EvidenceConfidence.MODERATE, "Indexed CPE") }
                host.tags.forEach { items += item(EvidenceKind.NETWORK, "Host tag", it, "Shodan InternetDB", EvidenceConfidence.MODERATE, "Indexed host tag") }
            }
            data.ipInfo?.let { info ->
                info.reverseDns.forEach { items += item(EvidenceKind.NETWORK, "Reverse DNS", it, "Cloudflare DNS", EvidenceConfidence.HIGH, "PTR record for ${info.ip}") }
                val place = info.placeLabel()
                if (place.isNotBlank()) items += item(EvidenceKind.LOCATION, "Hosting location", place, "ipwho.is", EvidenceConfidence.MODERATE, "Approximate location of the server, not a person")
                info.org?.let { items += item(EvidenceKind.NETWORK, "IP organisation", it, "ipwho.is", EvidenceConfidence.MODERATE, "Network owner for ${info.ip}") }
                info.asn?.let { items += item(EvidenceKind.NETWORK, "ASN", it, "ipwho.is", EvidenceConfidence.MODERATE, "Autonomous system for ${info.ip}") }
            }
            data.ipRdap?.takeIf { it.hasData }?.let { owner ->
                val value = listOfNotNull(
                    owner.name,
                    owner.handle?.let { "handle $it" },
                    owner.country,
                    owner.orgNames.take(2).joinToString(", ").takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                items += item(
                    EvidenceKind.NETWORK,
                    "IP RDAP owner",
                    value.ifBlank { owner.ip },
                    "IANA RDAP bootstrap",
                    EvidenceConfidence.HIGH,
                    listOfNotNull(
                        owner.startAddress?.let { "$it – ${owner.endAddress ?: "?"}" },
                        owner.registered?.let { "registered $it" }
                    ).joinToString(" · "),
                    owner.link
                )
            }
            data.greyNoise?.takeIf { it.hasData }?.let { gn ->
                items += item(
                    EvidenceKind.NETWORK,
                    "GreyNoise community",
                    listOfNotNull(
                        if (gn.noise) "internet scanner noise" else null,
                        if (gn.riot) "common business service" else null,
                        gn.classification,
                        gn.name
                    ).joinToString(" · ").ifBlank { gn.ip },
                    "GreyNoise Community",
                    EvidenceConfidence.MODERATE,
                    listOfNotNull(gn.lastSeen?.let { "last seen $it" }, "Unauthenticated community data (10 requests a day per IP)").joinToString(" · "),
                    gn.link
                )
            }
            data.hackerTarget?.takeIf { it.hasData }?.let { ht ->
                ht.reverseIpHosts.take(10).forEach { host ->
                    items += item(EvidenceKind.NETWORK, "Reverse IP host", host, "HackerTarget", EvidenceConfidence.MODERATE, "Other hosts that share this IP address; shared hosting is common", id = "hackertarget-rev|$host")
                }
                ht.hostSearch.take(10).forEach { row ->
                    items += item(EvidenceKind.NETWORK, "Host search", "${row.host} → ${row.ip}", "HackerTarget", EvidenceConfidence.MODERATE, "Host names returned for this domain; keyless quota is about 20 calls a day", id = "hackertarget-host|${row.host}|${row.ip}")
                }
            }
            data.networkRegistry?.takeIf { it.hasData }?.let { reg ->
                reg.asnNumber?.let { asn ->
                    items += item(
                        EvidenceKind.NETWORK,
                        "ASN registry",
                        "AS$asn" + (reg.holder?.let { " · $it" } ?: ""),
                        "RIPEstat",
                        EvidenceConfidence.HIGH,
                        "Announced prefix: ${reg.prefix ?: "unknown"}"
                    )
                }
                reg.peeringName?.let { name ->
                    val extras = listOfNotNull(
                        reg.peeringOrgId?.let { "org $it" },
                        reg.peeringType,
                        reg.peeringTraffic,
                        reg.peeringIxCount?.let { "$it IX" },
                        reg.peeringFacCount?.let { "$it facilities" },
                        reg.peeringPolicy?.let { "policy $it" }
                    ).joinToString(" · ")
                    items += item(
                        EvidenceKind.NETWORK,
                        "PeeringDB network",
                        name,
                        "PeeringDB",
                        EvidenceConfidence.HIGH,
                        extras,
                        reg.peeringWebsite
                    )
                }
            }
            data.certSpotter?.takeIf { it.hasData }?.let { cs ->
                val issuers = cs.certs.mapNotNull { it.issuer }.distinct().joinToString(", ")
                items += item(
                    EvidenceKind.DOMAIN,
                    "Cert Spotter certificates",
                    "${cs.certs.size} certificate(s) · ${cs.subdomains.size} subdomain(s)",
                    "Cert Spotter",
                    EvidenceConfidence.MODERATE,
                    if (issuers.isNotBlank()) "Issuers: $issuers" else "Certificate transparency issuances"
                )
                cs.subdomains.take(10).forEach { sub ->
                    items += item(
                        EvidenceKind.NETWORK,
                        "Cert Spotter subdomain",
                        sub,
                        "Cert Spotter",
                        EvidenceConfidence.MODERATE,
                        "Name found in recent certificate issuances",
                        id = "certspotter|$sub"
                    )
                }
            }
            data.commonCrawl?.takeIf { it.hasData }?.let { cc ->
                items += item(
                    EvidenceKind.ACTIVITY,
                    "Common Crawl captures",
                    "${cc.captures.size} indexed URL(s)",
                    "Common Crawl",
                    EvidenceConfidence.MODERATE,
                    "Index ${cc.indexId}",
                    cc.indexUrl
                )
                cc.captures.take(6).forEach { cap ->
                    items += item(
                        EvidenceKind.ACTIVITY,
                        "Common Crawl URL",
                        cap.url,
                        "Common Crawl",
                        EvidenceConfidence.MODERATE,
                        listOfNotNull(cap.timestamp, cap.status?.let { "HTTP $it" }, cap.mime).joinToString(" · "),
                        id = "commoncrawl|${cap.url}|${cap.timestamp}"
                    )
                }
            }
            data.wayback?.let { wayback -> items += item(EvidenceKind.ACTIVITY, "Archive snapshots", "${wayback.snapshotCount} captures", "Internet Archive", EvidenceConfidence.MODERATE, "${wayback.firstSeen ?: "?"} to ${wayback.lastSeen ?: "?"}", wayback.latestArchiveUrl) }
            data.passiveDns.take(12).forEach { rec ->
                val span = listOfNotNull(rec.firstSeen, rec.lastSeen).joinToString(" to ")
                items += item(EvidenceKind.NETWORK, "Passive DNS ${rec.rrType}", "${rec.query} → ${rec.answer}", "mnemonic PassiveDNS", EvidenceConfidence.HIGH, "Seen ${rec.times} time(s)" + (if (span.isNotBlank()) " · $span" else ""), id = "pdns|${rec.query}|${rec.answer}|${rec.rrType}")
            }
            data.passiveDnsReverse.take(8).forEach { rec ->
                items += item(EvidenceKind.NETWORK, "Reverse passive DNS ${rec.rrType}", "${rec.query} → ${rec.answer}", "mnemonic PassiveDNS", EvidenceConfidence.HIGH, "Seen ${rec.times} time(s); other domains that shared this IP", id = "rpdns|${rec.query}|${rec.answer}|${rec.rrType}")
            }
            data.websiteChecks?.let { web ->
                web.observatory?.let { obs -> items += item(EvidenceKind.DOMAIN, "MDN HTTP Observatory", "Grade ${obs.grade} (${obs.score}/100)", "MDN Observatory", EvidenceConfidence.HIGH, "${obs.testsPassed} passed · ${obs.testsFailed} failed", obs.detailsUrl) }
                web.sslLabs?.let { ssl -> items += item(EvidenceKind.DOMAIN, "SSL Labs TLS", "${ssl.status}${ssl.grade?.let { " · grade $it" } ?: ""}", "Qualys SSL Labs", EvidenceConfidence.HIGH, listOfNotNull(ssl.issuer, ssl.subject).joinToString(" · ")) }
                web.httpStatus?.let { code ->
                    val hdr = web.headers.entries.take(8).joinToString(" · ") { "${it.key}: ${it.value}" }
                    items += item(EvidenceKind.DOMAIN, "HTTP status $code", hdr.ifBlank { "No fingerprint headers returned" }, "Website headers", EvidenceConfidence.MODERATE, "Response headers from the public homepage")
                }
                web.robots?.takeIf { it.present }?.let { robots -> items += item(EvidenceKind.DOMAIN, "robots.txt", "${robots.disallowCount} disallow · ${robots.allowCount} allow", "robots.txt", EvidenceConfidence.MODERATE, "Sitemaps: ${robots.sitemaps.joinToString(", ").ifBlank { "none listed" }}") }
                web.securityTxt?.takeIf { it.present }?.let { sec -> items += item(EvidenceKind.DOMAIN, "security.txt", sec.contacts.joinToString(", ").ifBlank { "present" }, "security.txt", EvidenceConfidence.MODERATE, listOfNotNull(sec.policy, sec.expires?.let { "expires $it" }).joinToString(" · ")) }
                if (web.sitemapUrlCount > 0) items += item(EvidenceKind.DOMAIN, "Sitemap", "${web.sitemapUrlCount} URL(s)", "Sitemap", EvidenceConfidence.LOW, web.sitemapSample.take(3).joinToString(", "))
            }
        }
        val sources = if (report?.error != null) listOf(UnifiedSourceStatus("Domain and network checks", EvidenceSourceState.ERROR, report.error)) else listOf(
            UnifiedSourceStatus("DNS records", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.aRecords.isNotEmpty() || report.aaaaRecords.isNotEmpty() || report.mxRecords.isNotEmpty() || report.nsRecords.isNotEmpty() -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isScanning -> "Querying DNS."; report == null -> "Not checked."; else -> "Empty DNS fields mean no answer was captured; this build does not yet separate authoritative no-answer responses from DNS transport errors." }),
            UnifiedSourceStatus("RDAP / registration", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.rdap != null -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, if (report?.rdap != null) "Registration data returned." else "No RDAP record captured; absence is not confirmed."),
            UnifiedSourceStatus("Certificate Transparency", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.subdomains.isNotEmpty() -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, if (report?.subdomains?.isNotEmpty() == true) "${report.subdomains.size} subdomain(s) returned." else "No names captured or the source was unavailable; these cases are not yet separated."),
            UnifiedSourceStatus("Shodan InternetDB", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.shodanHost != null -> EvidenceSourceState.RESULTS; report.aRecords.isEmpty() -> EvidenceSourceState.SKIPPED; else -> EvidenceSourceState.UNKNOWN }, when { report?.aRecords?.isEmpty() == true -> "Skipped because no IPv4 address was captured."; report?.shodanHost != null -> "Host data returned."; else -> "No host data captured; not a verified clean result." }),
            UnifiedSourceStatus("IP intelligence (ipwho.is)", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.ipInfo != null -> EvidenceSourceState.RESULTS; report.aRecords.isEmpty() -> EvidenceSourceState.SKIPPED; else -> EvidenceSourceState.UNKNOWN }, when { report?.aRecords?.isEmpty() == true -> "Skipped because no IPv4 address was captured."; report?.ipInfo != null -> "Reverse DNS and hosting network returned."; else -> "No IP data captured; not a verified clean result." }),
            UnifiedSourceStatus("Internet Archive", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.wayback != null -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, if (report?.wayback != null) "Archive summary returned." else "No summary captured or source unavailable."),
            UnifiedSourceStatus("mnemonic PassiveDNS", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.passiveDns.isNotEmpty() || report.passiveDnsReverse.isNotEmpty() -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isScanning -> "Querying historical DNS."; report == null -> "Not checked."; report.passiveDns.isNotEmpty() || report.passiveDnsReverse.isNotEmpty() -> "${report.passiveDns.size} DNS history record(s), ${report.passiveDnsReverse.size} reverse-IP record(s)."; else -> "No passive DNS records returned for this domain or its IPv4 address." }, report?.let { it.passiveDns.size + it.passiveDnsReverse.size }),
            UnifiedSourceStatus("Email DNS security", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.emailSecurity != null -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isScanning -> "Checking DKIM, MTA-STS, CAA and DNSSEC."; report == null -> "Not checked."; report.emailSecurity != null -> "DKIM, MTA-STS, CAA and DNSSEC checks returned."; else -> "Email DNS security checks did not answer." }),
            UnifiedSourceStatus("Website checks", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.websiteChecks?.hasData == true -> EvidenceSourceState.RESULTS; else -> EvidenceSourceState.NO_RESULTS }, when { isScanning -> "Checking Observatory, SSL Labs, headers, robots.txt, sitemap and security.txt."; report == null -> "Not checked."; report.websiteChecks?.hasData == true -> "Website security and metadata checks returned data."; else -> "No website checks returned data." }),
            UnifiedSourceStatus("RIPEstat / PeeringDB", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.networkRegistry != null -> EvidenceSourceState.RESULTS; report.aRecords.isEmpty() -> EvidenceSourceState.SKIPPED; else -> EvidenceSourceState.UNKNOWN }, when { report?.aRecords?.isEmpty() == true -> "Skipped because no IPv4 address was captured."; report?.networkRegistry != null -> "ASN, announced prefix and PeeringDB network data returned."; else -> "No network registry data captured." }),
            UnifiedSourceStatus("Cert Spotter", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.certSpotter?.hasData == true -> EvidenceSourceState.RESULTS; report.certSpotter != null -> EvidenceSourceState.NO_RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isScanning -> "Checking certificate transparency issuances."; report == null -> "Not checked."; report.certSpotter?.hasData == true -> "${report.certSpotter.certs.size} certificate(s), ${report.certSpotter.subdomains.size} subdomain(s)."; report.certSpotter != null -> "No certificates returned (possibly the anonymous rate limit)."; else -> "Cert Spotter did not answer." }),
            UnifiedSourceStatus("Common Crawl", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.commonCrawl?.hasData == true -> EvidenceSourceState.RESULTS; report.commonCrawl != null -> EvidenceSourceState.NO_RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isScanning -> "Checking the latest Common Crawl index."; report == null -> "Not checked."; report.commonCrawl?.hasData == true -> "${report.commonCrawl.captures.size} indexed URL(s) in ${report.commonCrawl.indexId}."; report.commonCrawl != null -> "No indexed URLs in the latest Common Crawl index."; else -> "The Common Crawl index did not answer (rate limit or timeout)." }),
            UnifiedSourceStatus("IP RDAP (IANA bootstrap)", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.ipRdap != null -> EvidenceSourceState.RESULTS; report.aRecords.isEmpty() -> EvidenceSourceState.SKIPPED; else -> EvidenceSourceState.UNKNOWN }, when { report?.aRecords?.isEmpty() == true -> "Skipped because no IPv4 address was captured."; report?.ipRdap != null -> "Network owner data returned."; else -> "IP RDAP did not answer." }),
            UnifiedSourceStatus("GreyNoise Community", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.greyNoise?.hasData == true -> EvidenceSourceState.RESULTS; report.greyNoise != null -> EvidenceSourceState.NO_RESULTS; report.aRecords.isEmpty() -> EvidenceSourceState.SKIPPED; else -> EvidenceSourceState.UNKNOWN }, when { report?.aRecords?.isEmpty() == true -> "Skipped because no IPv4 address was captured."; report?.greyNoise?.hasData == true -> "GreyNoise returned classification data."; report?.greyNoise != null -> "No scanner noise record for this IP."; else -> "GreyNoise did not answer (rate limit or timeout)." }),
            UnifiedSourceStatus("HackerTarget", when { isScanning -> EvidenceSourceState.CHECKING; report == null -> EvidenceSourceState.NOT_CHECKED; report.hackerTarget?.hasData == true -> EvidenceSourceState.RESULTS; report.hackerTarget != null && report.hackerTarget.anyAnswered -> EvidenceSourceState.NO_RESULTS; else -> EvidenceSourceState.UNKNOWN }, when { isScanning -> "Checking reverse IP and host search."; report == null -> "Not checked."; report.hackerTarget?.hasData == true -> "Reverse IP and host search data returned."; report.hackerTarget != null && report.hackerTarget.anyAnswered -> "HackerTarget answered with no hosts."; else -> "HackerTarget did not answer or the daily quota is used up." }),
        )
        return UnifiedScanEvidence(target, "Domain / network", startedAt, items.distinctBy { it.id }, sources)
    }

    private fun item(
        kind: EvidenceKind,
        title: String,
        value: String,
        source: String,
        confidence: EvidenceConfidence,
        detail: String,
        url: String? = null,
        observedAt: Long? = null,
        id: String = "${kind.name}|$title|$source|$value",
    ) = UnifiedEvidenceItem(id.lowercase(), kind, title, value, source, confidence, detail, url, observedAt)
}
