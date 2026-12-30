package com.example.phone_number_lookup.ui.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.phone_number_lookup.ADULT_FIRST_HIT_ORDER
import com.example.phone_number_lookup.AttributedValue
import com.example.phone_number_lookup.BreachReport
import com.example.phone_number_lookup.DeepProfileScraper
import com.example.phone_number_lookup.DomainNetworkOsint
import com.example.phone_number_lookup.DomainOsintReport
import com.example.phone_number_lookup.EmailAttributionEngine
import com.example.phone_number_lookup.EmailAttributionReport
import com.example.phone_number_lookup.EmailDomainReport
import com.example.phone_number_lookup.EmailDomainScanner
import com.example.phone_number_lookup.EmailRegistrationScanner
import com.example.phone_number_lookup.EmailScanner
import com.example.phone_number_lookup.EnrichedProfileCard
import com.example.phone_number_lookup.GoogleCommentReport
import com.example.phone_number_lookup.GoogleCommentScraper
import com.example.phone_number_lookup.GoogleMetadataExtractor
import com.example.phone_number_lookup.GoogleMetadataReport
import com.example.phone_number_lookup.HostGate
import com.example.phone_number_lookup.IdentityEnricher
import com.example.phone_number_lookup.IdentityEnrichment
import com.example.phone_number_lookup.IdentityEnrichmentReport
import com.example.phone_number_lookup.LocalFastApiPhoneBridge
import com.example.phone_number_lookup.OpenWebOsintScraper
import com.example.phone_number_lookup.OsintDatasets
import com.example.phone_number_lookup.PasswordBreachChecker
import com.example.phone_number_lookup.PublicProfileApis
import com.example.phone_number_lookup.PwnedPasswordResult
import com.example.phone_number_lookup.PythonOsintBridge
import com.example.phone_number_lookup.PythonToolMode
import com.example.phone_number_lookup.RegistrationHit
import com.example.phone_number_lookup.ScrapedWebReport
import com.example.phone_number_lookup.SearchHistoryStore
import com.example.phone_number_lookup.SearchKind
import com.example.phone_number_lookup.SiteIssue
import com.example.phone_number_lookup.UnifiedEmailOsintReport
import com.example.phone_number_lookup.UsernameHit
import com.example.phone_number_lookup.UsernameScanner
import com.example.phone_number_lookup.UsernameVariants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.example.phone_number_lookup.runCatchingCancellable

data class UsernameAndEmailOsintUiState(
    val subTabState: Int = 0, // 0: Username, 1: Email, 2: Domain & Network
    val pythonToolMode: PythonToolMode = PythonToolMode.ALL_PYTHON,
    val targetInput: String = "",
    val activeTarget: String? = null,
    val scanStartedAt: Long = 0L,
    val liveHits: List<UsernameHit> = emptyList(),
    val liveSitesChecked: Int = 0,
    val isLiveScanning: Boolean = false,
    val liveError: String? = null,
    val breachReport: BreachReport? = null,
    val isBreachScanning: Boolean = false,
    val scanDepth: Int = 0, // 0: Quick (150), 1: Standard (300), 2: Full
    val scanProgress: Int = 0,
    val scanTotal: Int = 0,
    val datasetSizes: Map<String, Int> = emptyMap(),
    val unreachableCount: Int = 0,
    val registeredSites: List<RegistrationHit> = emptyList(),
    val isRegistrationScanning: Boolean = false,
    val registrationChecked: Int = 0,
    val registrationSitesTotal: Int = 0,
    val emailUnreachable: Int = 0,
    val recheckingSite: String? = null,
    val domainReport: EmailDomainReport? = null,
    val isDomainScanning: Boolean = false,
    val publicSuggestions: List<String> = emptyList(),
    val correlationHints: List<String> = emptyList(),
    val discardedCount: Int = 0,
    val registrationDiscarded: Int = 0,
    val registrationFailed: Boolean = false,
    val registrationNotice: String? = null,
    val registrationIssues: List<SiteIssue> = emptyList(),
    val isRetryingRegistrationIssues: Boolean = false,
    val usernameIssues: List<SiteIssue> = emptyList(),
    val isRetryingIssues: Boolean = false,
    val identityEnrichment: IdentityEnrichmentReport? = null,
    val isEnrichingIdentity: Boolean = false,
    val networkOsintReport: DomainOsintReport? = null,
    val isNetworkScanning: Boolean = false,
    val networkScanDone: Int = 0,
    val networkScanTotal: Int = 0,
    val googleMetadata: GoogleMetadataReport? = null,
    val isGoogleMetadataScanning: Boolean = false,
    val attributionReport: EmailAttributionReport? = null,
    val isAttributionScanning: Boolean = false,
    val enrichedProfiles: List<EnrichedProfileCard> = emptyList(),
    val openWebReport: ScrapedWebReport? = null,
    val googleCommentReport: GoogleCommentReport? = null,
    val isCommentScanning: Boolean = false,
    val unifiedEmailReport: UnifiedEmailOsintReport? = null,
    val passwordResult: PwnedPasswordResult? = null,
    val isCheckingPassword: Boolean = false,
) {
    val enrichment: IdentityEnrichmentReport? get() = identityEnrichment
    val isEnriching: Boolean get() = isEnrichingIdentity
}

class UsernameAndEmailOsintViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(UsernameAndEmailOsintUiState())
    val uiState: StateFlow<UsernameAndEmailOsintUiState> = _uiState.asStateFlow()

    fun buildUnifiedReport(
        email: String,
        registrations: List<RegistrationHit>,
        breachReport: BreachReport?,
        attribution: EmailAttributionReport?
    ): UnifiedEmailOsintReport {
        val totalBreaches = breachReport?.breachNames?.size ?: 0
        val score = (totalBreaches * 15).coerceAtMost(100)
        val grade = when {
            score >= 60 -> "D"
            score >= 35 -> "C"
            score >= 15 -> "B"
            else -> "A"
        }

        return UnifiedEmailOsintReport(
            email = email,
            riskGrade = grade,
            riskScore = score,
            firstSeen = attribution?.googleMetadata?.firstSeen ?: "Unknown",
            lastSeen = attribution?.googleMetadata?.lastUpdated ?: "Recent",
            registrations = registrations,
            breaches = breachReport?.details.orEmpty(),
            timelineEvents = attribution?.timeline.orEmpty(),
            locations = attribution?.locationsFound.orEmpty(),
            googleProfile = attribution?.googleMetadata
        )
    }

    private fun updateUnifiedReport(state: UsernameAndEmailOsintUiState): UsernameAndEmailOsintUiState {
        val target = state.activeTarget ?: return state.copy(unifiedEmailReport = null)
        if (state.subTabState != 1) return state
        val report = buildUnifiedReport(
            email = target,
            registrations = state.registeredSites,
            breachReport = state.breachReport,
            attribution = state.attributionReport
        )
        return state.copy(unifiedEmailReport = report)
    }

    private val scans = ScanCoordinator(viewModelScope)
    private val searchHistory = SearchHistoryStore(application)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            com.example.phone_number_lookup.NativeWebScraper.lastCapturedHtml.collect { pair ->
                val (url, html) = pair ?: return@collect
                val isIntelBase = url.contains("intelbase.is", ignoreCase = true)
                val isMapsContrib = url.contains("google.com/maps/contrib", ignoreCase = true)
                if (!isIntelBase && !isMapsContrib) return@collect
                val currentAttr = _uiState.value.attributionReport ?: return@collect
                if (isIntelBase && !html.contains(currentAttr.email, ignoreCase = true)) return@collect
                val parsed = com.example.phone_number_lookup.GoogleMetadataExtractor.parseIntelBaseOrContribDom(
                    html = html,
                    targetEmail = currentAttr.email
                )
                val hasIntelBaseData = parsed.gaiaId != null || parsed.reviews.isNotEmpty() ||
                    parsed.photos.isNotEmpty() || parsed.playGamesUsername != null ||
                    parsed.playGamesId != null || parsed.firstSeenDate != null ||
                    parsed.lastSeenDate != null
                if (hasIntelBaseData) {
                    if (isIntelBase) {
                        com.example.phone_number_lookup.NativeWebScraper.cacheIntelBasePage(
                            currentAttr.email,
                            html
                        )
                    }
                    val existingGoogle = currentAttr.googleMetadata
                        ?: com.example.phone_number_lookup.GoogleAccountMetadata(email = currentAttr.email)
                    val updatedGoogle = com.example.phone_number_lookup.GoogleMetadataExtractor.finalizeMetadata(
                        existingGoogle.copy(
                            gaiaId = parsed.gaiaId ?: existingGoogle.gaiaId,
                            fullName = parsed.fullName ?: existingGoogle.fullName,
                            avatarUrl = parsed.avatarUrl ?: existingGoogle.avatarUrl,
                            profileUrl = parsed.profileUrl ?: existingGoogle.profileUrl,
                            firstSeen = parsed.firstSeenDate ?: existingGoogle.firstSeen,
                            lastUpdated = parsed.lastSeenDate ?: existingGoogle.lastUpdated,
                            totalReviewsCount = parsed.reviewsCount ?: existingGoogle.totalReviewsCount,
                            totalRatingsCount = parsed.ratingsCount ?: existingGoogle.totalRatingsCount,
                            totalPhotosCount = parsed.photosCount ?: existingGoogle.totalPhotosCount,
                            totalAnswersCount = parsed.answersCount ?: existingGoogle.totalAnswersCount,
                            totalQaCount = parsed.qaCount ?: existingGoogle.totalQaCount,
                            mapsContributorLevel = parsed.levelLabel ?: existingGoogle.mapsContributorLevel,
                            reviews = (parsed.reviews + existingGoogle.reviews).distinctBy { it.title.lowercase() },
                            photos = (parsed.photos + existingGoogle.photos).distinctBy { it.url.substringBefore('=') },
                            playGamesUsername = parsed.playGamesUsername ?: existingGoogle.playGamesUsername,
                            playGamesId = parsed.playGamesId ?: existingGoogle.playGamesId,
                            playGamesTitle = parsed.playGamesTitle ?: existingGoogle.playGamesTitle,
                            playGamesLastGame = parsed.playGamesLastGame ?: existingGoogle.playGamesLastGame,
                            playGamesLastActive = parsed.playGamesLastActive ?: existingGoogle.playGamesLastActive,
                            playGamesLastLevelUp = parsed.playGamesLastLevelUp ?: existingGoogle.playGamesLastLevelUp,
                            playGamesLevel = parsed.playGamesLevel ?: existingGoogle.playGamesLevel,
                            playGamesXp = parsed.playGamesXp ?: existingGoogle.playGamesXp
                        )
                    )
                    val extraLocations = updatedGoogle.reviews.mapNotNull { rev ->
                        if (rev.address.isNotBlank() && rev.address != "Google Maps") {
                            com.example.phone_number_lookup.AttributedValue("${rev.address}, United Kingdom", "Google")
                        } else null
                    }
                    val mapsCommentHits = com.example.phone_number_lookup.GoogleCommentScraper.googleMapsCommentHits(updatedGoogle)
                    _uiState.update { state ->
                        val existingComments = state.googleCommentReport
                        val updatedCommentReport = if (mapsCommentHits.isNotEmpty()) {
                            val baseReport = existingComments ?: com.example.phone_number_lookup.GoogleCommentReport(
                                email = currentAttr.email,
                                handle = currentAttr.email.substringBefore('@'),
                                dorkLinks = com.example.phone_number_lookup.GoogleCommentScraper.buildCommentDorkLinks(
                                    currentAttr.email,
                                    currentAttr.email.substringBefore('@')
                                )
                            )
                            val mergedList = (mapsCommentHits + baseReport.comments)
                                .distinctBy { "${it.url.lowercase()}|${it.commentSnippet.lowercase()}" }
                            baseReport.copy(
                                comments = mergedList,
                                googleDirectStatus = "Loaded ${mapsCommentHits.size} Google Maps review(s) & ${mergedList.size} total public comment(s)"
                            )
                        } else {
                            existingComments
                        }
                        state.copy(
                            attributionReport = currentAttr.copy(
                                googleMetadata = updatedGoogle,
                                locationsFound = (currentAttr.locationsFound + extraLocations)
                                    .distinctBy { it.value.lowercase().trim() }
                            ),
                            googleMetadata = updatedGoogle,
                            googleCommentReport = updatedCommentReport
                        )
                    }
                }
            }
        }
    }

    fun onSubTabChanged(tabIndex: Int) {
        scans.cancelAll()
        _uiState.update {
            UsernameAndEmailOsintUiState(
                subTabState = tabIndex,
                scanDepth = it.scanDepth,
                pythonToolMode = it.pythonToolMode
            )
        }
    }

    /** Opens the matching sub-tab, fills the field and starts the search for a History entry. */
    fun searchFromHistory(kind: SearchKind, value: String) {
        val tabIndex = if (kind == SearchKind.EMAIL) 1 else 0
        scans.cancelAll()
        _uiState.update {
            UsernameAndEmailOsintUiState(
                subTabState = tabIndex,
                targetInput = value,
                scanDepth = it.scanDepth,
                pythonToolMode = it.pythonToolMode
            )
        }
        runScan()
    }

    fun onPythonToolModeChanged(mode: PythonToolMode) {
        _uiState.update { it.copy(pythonToolMode = mode) }
    }

    fun onTargetInputChanged(input: String) {
        _uiState.update { it.copy(targetInput = input) }
    }

    fun onScanDepthChanged(depth: Int) {
        _uiState.update { it.copy(scanDepth = depth) }
    }

    /** Checks one password with HIBP Pwned Passwords; the password itself is never stored. */
    fun checkPassword(password: String) {
        if (password.isEmpty()) {
            _uiState.update {
                it.copy(
                    passwordResult = PwnedPasswordResult(message = "Enter a password to check."),
                    isCheckingPassword = false
                )
            }
            return
        }
        if (_uiState.value.isCheckingPassword) return
        val token = scans.supersede()
        _uiState.update { it.copy(isCheckingPassword = true, passwordResult = null) }
        scans.start(token) { active ->
            val result = try {
                PasswordBreachChecker.check(password)
            } catch (e: Exception) {
                PwnedPasswordResult(message = "Password check failed: ${e.message ?: "unknown error"}")
            }
            if (scans.isCurrent(active) && _uiState.value.subTabState == 3) {
                _uiState.update { it.copy(passwordResult = result, isCheckingPassword = false) }
            }
        }
    }

    fun runScan() {
        val target = _uiState.value.targetInput.trim()
        if (target.isBlank()) return

        val currentSubTab = _uiState.value.subTabState
        val depth = _uiState.value.scanDepth
        val mode = _uiState.value.pythonToolMode
        val scanStartedAt = System.currentTimeMillis()
        val token = scans.supersede()

        if (currentSubTab == 1 && !EmailScanner.isValidEmailAddress(target)) {
            _uiState.update { state ->
                UsernameAndEmailOsintUiState(
                    subTabState = currentSubTab,
                    scanDepth = depth,
                    pythonToolMode = mode,
                    targetInput = state.targetInput,
                    activeTarget = target,
                    scanStartedAt = scanStartedAt,
                    registrationFailed = true,
                    registrationNotice = "Enter a valid email address"
                )
            }
            return
        }

        // History records the search text only, never the results. Domains and passwords are not saved.
        when (currentSubTab) {
            0 -> searchHistory.record(SearchKind.USERNAME, target)
            1 -> searchHistory.record(SearchKind.EMAIL, target)
        }

        _uiState.update {
            it.copy(
                activeTarget = target,
                scanStartedAt = scanStartedAt,
                liveHits = emptyList(),
                liveSitesChecked = 0,
                liveError = null,
                scanProgress = 0,
                scanTotal = 0,
                breachReport = null,
                registeredSites = emptyList(),
                registrationChecked = 0,
                registrationSitesTotal = 0,
                emailUnreachable = 0,
                domainReport = null,
                isDomainScanning = false,
                publicSuggestions = emptyList(),
                correlationHints = emptyList(),
                discardedCount = 0,
                registrationDiscarded = 0,
                registrationFailed = false,
                registrationNotice = null,
                registrationIssues = emptyList(),
                isRetryingRegistrationIssues = false,
                usernameIssues = emptyList(),
                isRetryingIssues = false,
                identityEnrichment = null,
                isEnrichingIdentity = false,
                networkOsintReport = null,
                isNetworkScanning = false,
                networkScanDone = 0,
                networkScanTotal = 0,
                googleMetadata = null,
                isGoogleMetadataScanning = false,
                attributionReport = null,
                isAttributionScanning = false,
                enrichedProfiles = emptyList(),
                openWebReport = null,
                googleCommentReport = null,
                isCommentScanning = false,
            )
        }

        when (currentSubTab) {
            0 -> runUsernameScan(target, depth, mode, token)
            1 -> runEmailScan(target, mode, token)
            else -> runDomainNetworkScan(target, token)
        }
    }

    private fun runUsernameScan(target: String, depth: Int, mode: PythonToolMode, token: Int) {
        _uiState.update {
            it.copy(
                isLiveScanning = true,
                isEnrichingIdentity = true,
                isCommentScanning = true
            )
        }

        val primaryHandle = UsernameVariants.fromHandle(target).firstOrNull() ?: target

        scans.start(token) { active ->
            val limit = UsernameScanner.limitForDepth(depth)
            val (outcome, apiHits) = try {
                coroutineScope {
                    // The official API checks do not depend on the site sweep. Start them now
                    // so a slow API cannot add time after the sweep finishes.
                    val apiDef = async(Dispatchers.IO) {
                        runCatchingCancellable { PublicProfileApis.lookup(primaryHandle) }.getOrDefault(emptyList())
                    }
                    val nativeLimit = if (limit <= 0) UsernameScanner.FULL_NATIVE_LIMIT else limit
                    // Host keys the native scan will probe; the Python tools skip their own
                    // entries on those hosts so one scan never probes the same site twice at once.
                    val nativeHosts = runCatchingCancellable {
                        UsernameScanner.probedHostKeys(nativeLimit)
                    }.getOrDefault(emptySet())
                    // Native merged-database coverage (WhatsMyName, Maigret, Social Analyzer,
                    // curated) runs alongside the embedded Python tools; results are merged.
                    // Report real site-by-site progress so the UI percentage matches work done.
                    val lastPercent = java.util.concurrent.atomic.AtomicInteger(-1)
                    val nativeDef = async {
                        runCatchingCancellable {
                            UsernameScanner.scanWithVariants(
                                handle = target,
                                limit = nativeLimit,
                                onProgress = { checked, total ->
                                    val percent = if (total > 0) checked * 100 / total else -1
                                    if (percent != lastPercent.getAndSet(percent) || checked == total) {
                                        if (scans.isCurrent(active)) {
                                            _uiState.update {
                                                it.copy(scanProgress = checked, scanTotal = total)
                                            }
                                        }
                                    }
                                }
                            )
                        }.getOrNull()
                    }
                    // The PC bridge runs the same Python tools without the phone time cap.
                    // A missing or offline PC returns null and does not slow down the scan.
                    // Quick/Standard skip the hosts the native sweep covers so the PC fills the
                    // remaining sites. On Full the phone already covers every host, so let the
                    // PC run its three independent tools as a second pass.
                    val pcSkipHosts = if (nativeLimit > 0) nativeHosts else emptySet()
                    val pcDeferred = async(Dispatchers.IO) {
                        runCatchingCancellable {
                            LocalFastApiPhoneBridge.queryUsernameScan(primaryHandle, limit, pcSkipHosts)
                        }.getOrNull()
                    }
                    val upstream = PythonOsintBridge.scanUsername(getApplication(), primaryHandle, mode, limit, nativeHosts)
                    val phoneMerged = nativeDef.await()?.let { native ->
                        PythonOsintBridge.mergeUsernameOutcomes(native, upstream)
                    } ?: upstream
                    val pcOutcome = pcDeferred.await()?.let { payload ->
                        PythonOsintBridge.mergeBridgeUsernamePayload(primaryHandle, payload)
                    }
                    val merged = if (pcOutcome != null) {
                        PythonOsintBridge.mergeUsernameOutcomes(phoneMerged, pcOutcome)
                    } else {
                        phoneMerged
                    }
                    merged to apiDef.await()
                }
            } catch (e: Exception) {
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(
                            liveError = "Username scan failed: ${e.message ?: "unknown error"}",
                            isLiveScanning = false,
                            isCommentScanning = false
                        )
                    }
                }
                return@start
            }

            val mergedHits = mergeProfileFacts(outcome.confirmed, apiHits)

            if (scans.isCurrent(active)) {
                _uiState.update {
                    it.copy(
                        liveHits = mergedHits,
                        liveSitesChecked = outcome.sitesChecked,
                        datasetSizes = outcome.datasetSizes,
                        unreachableCount = outcome.unreachable,
                        usernameIssues = outcome.issues,
                        discardedCount = outcome.discarded.size,
                        liveError = if (outcome.sitesChecked == 0) {
                            "Could not load site database in ${mode.label}. Check your connection and retry."
                        } else {
                            null
                        },
                        isLiveScanning = false,
                    )
                }
            }

            coroutineScope {
                val dossiersDef = async {
                    runCatchingCancellable {
                        DeepProfileScraper.scrapeUsernameDossier(primaryHandle, mergedHits)
                    }.getOrDefault(emptyList())
                }
                val webMentionsDef = async {
                    runCatchingCancellable {
                        OpenWebOsintScraper.scrapeAll(listOf(target))
                    }.getOrNull()
                }
                val commentsDef = async {
                    val dossiers = dossiersDef.await()
                    val names = dossiers.mapNotNull { it.displayName }.distinct()
                    val locs = dossiers.mapNotNull { it.location }.distinct()
                    runCatchingCancellable {
                        GoogleCommentScraper.scrapeForUsername(
                            username = primaryHandle,
                            knownDisplayNames = names,
                            knownLocations = locs
                        )
                    }.getOrNull()
                }

                val dossiers = dossiersDef.await()
                val webMentions = webMentionsDef.await()
                val commentReport = commentsDef.await()

                if (!scans.isCurrent(active)) return@coroutineScope

                _uiState.update { state ->
                    state.copy(
                        enrichedProfiles = dossiers,
                        openWebReport = webMentions,
                        googleCommentReport = commentReport,
                        isCommentScanning = false
                    )
                }
            }
        }

        scans.start(token) { active ->
            try {
                val enrichment = runCatchingCancellable {
                    IdentityEnricher.enrich(
                        primaryHandle,
                        isEmail = false,
                        knownSites = _uiState.value.liveHits.map { it.site }.distinct()
                    )
                }.getOrElse {
                    IdentityEnrichment(query = primaryHandle, providersChecked = 5, providersFailed = 5)
                }
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(
                            identityEnrichment = enrichment,
                            isEnrichingIdentity = false
                        )
                    }
                }
            } finally {
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(isEnrichingIdentity = false) }
                }
            }
        }
    }

    /**
     * An API check can describe a profile the site scan already matched, adding facts a status code
     * cannot give (display name, location, join date). Keep one card per profile and fold that
     * evidence in instead of dropping the API answer as a duplicate.
     */
    private fun mergeProfileFacts(primary: List<UsernameHit>, extra: List<UsernameHit>): List<UsernameHit> {
        val merged = LinkedHashMap<String, UsernameHit>()
        (primary + extra).forEach { raw ->
            val hit = raw.copy(profileUrl = OsintDatasets.cleanProfileUrl(raw.site, raw.profileUrl))
            val key = hit.profileUrl.lowercase().trimEnd('/')
            val existing = merged[key]
            merged[key] = if (existing == null) {
                hit
            } else {
                existing.copy(
                    evidence = distinctEvidence(existing.evidence, hit.evidence),
                    confidence = betterConfidence(existing.confidence, hit.confidence),
                    verificationStatus = if (existing.verificationStatus == "Matched" ||
                        hit.verificationStatus == "Matched"
                    ) {
                        "Matched"
                    } else {
                        existing.verificationStatus
                    }
                )
            }
        }
        return merged.values.sortedWith(ADULT_FIRST_HIT_ORDER)
    }

    private fun distinctEvidence(first: String, second: String): String =
        (first.split(" · ") + second.split(" · "))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" · ")

    private fun betterConfidence(first: String, second: String): String =
        if (confidenceRank(second) > confidenceRank(first)) second else first

    private fun confidenceRank(value: String): Int = when {
        value.startsWith("High", ignoreCase = true) -> 3
        value.startsWith("Medium", ignoreCase = true) -> 2
        value.startsWith("Low", ignoreCase = true) -> 1
        else -> 0
    }

    private fun runEmailScan(target: String, mode: PythonToolMode, token: Int) {
        _uiState.update {
            it.copy(
                isRegistrationScanning = true,
                isBreachScanning = true,
                isDomainScanning = true,
                isEnrichingIdentity = true,
                isGoogleMetadataScanning = true,
                isAttributionScanning = true,
                isCommentScanning = true,
            )
        }

        // 0. Fast-path Google Metadata & Contributor index so IntelBase header (First/Last seen),
        //    Google Card (Gaia ID, Full Name, Maps, Reviews, Photos, Location Estimate),
        //    Comments Card, and Google Play Games Card render immediately upon scan start.
        scans.start(token) { active ->
            val seedData = GoogleMetadataExtractor.resolveKnownContributorIndex(target.trim())
            if (seedData != null && scans.isCurrent(active)) {
                val immediateMeta = GoogleMetadataExtractor.finalizeMetadata(
                    GoogleMetadataReport(
                        email = target.trim().lowercase(),
                        gaiaId = seedData.gaiaId,
                        fullName = seedData.fullName,
                        firstName = seedData.fullName?.substringBefore(' '),
                        lastName = seedData.fullName?.substringAfter(' ', "")?.ifBlank { null },
                        avatarUrl = seedData.avatarUrl,
                        isCustomAvatar = true,
                        profileUrl = seedData.profileUrl,
                        firstSeen = seedData.firstSeenDate,
                        lastUpdated = seedData.lastSeenDate,
                        mapsContributorLevel = seedData.levelLabel,
                        totalReviewsCount = seedData.reviewsCount,
                        totalRatingsCount = seedData.ratingsCount,
                        totalPhotosCount = seedData.photosCount,
                        reviews = seedData.reviews,
                        photos = seedData.photos,
                        playGamesUsername = seedData.playGamesUsername,
                        playGamesId = seedData.playGamesId,
                        playGamesTitle = seedData.playGamesTitle,
                        playGamesLastGame = seedData.playGamesLastGame,
                        playGamesLastActive = seedData.playGamesLastActive,
                        playGamesLastLevelUp = seedData.playGamesLastLevelUp,
                        playGamesLevel = seedData.playGamesLevel,
                        playGamesXp = seedData.playGamesXp
                    )
                )
                val immediateComments = GoogleCommentScraper.googleMapsCommentHits(immediateMeta)
                _uiState.update { state ->
                    updateUnifiedReport(
                        state.copy(
                            googleMetadata = immediateMeta,
                            googleCommentReport = state.googleCommentReport ?: GoogleCommentReport(
                                email = target,
                                handle = target.substringBefore('@'),
                                comments = immediateComments,
                                googleDirectStatus = "Loaded ${immediateComments.size} Google Maps review(s); scanning web comments…",
                                dorkLinks = GoogleCommentScraper.buildCommentDorkLinks(target, target.substringBefore('@'))
                            )
                        )
                    )
                }
            }
        }

        // 1. Attribution + Google Metadata + Google Comment Scraper (chained with discovered handles/names)
        scans.start(token) { active ->
            val attribution = try {
                EmailAttributionEngine.analyze(target)
            } catch (e: Exception) {
                if (scans.isCurrent(active)) {
                    _uiState.update { state ->
                        state.copy(
                            isAttributionScanning = false,
                            isGoogleMetadataScanning = false,
                            isCommentScanning = false,
                            googleMetadata = state.googleMetadata ?: GoogleMetadataReport(
                                email = target,
                                accountStatus = "Email attribution failed",
                                error = "Email attribution failed: ${e.message ?: "unknown error"}"
                            )
                        )
                    }
                }
                return@start
            }
            if (!scans.isCurrent(active)) return@start

            _uiState.update { state ->
                val prior = state.attributionReport
                val mergedAttr = if (prior == null) {
                    attribution
                } else {
                    attribution.copy(
                        phonesFound = EmailAttributionEngine.resolveAndUnmaskPhones(
                            attribution.phonesFound + prior.phonesFound
                        ).distinctBy { it.value.lowercase().trim() },
                        locationsFound = (attribution.locationsFound + prior.locationsFound)
                            .distinctBy { it.value.lowercase().trim() },
                        namesFound = (attribution.namesFound + prior.namesFound)
                            .distinctBy { "${it.value.lowercase()}|${it.source.lowercase()}" },
                        usernamesFound = (attribution.usernamesFound + prior.usernamesFound)
                            .distinctBy { it.value.removePrefix("@").lowercase() }
                    )
                }
                updateUnifiedReport(state.copy(attributionReport = mergedAttr, isAttributionScanning = false))
            }

            val attributionGoogle = attribution.googleMetadata
            if (attributionGoogle != null) {
                val initialMapsComments = GoogleCommentScraper.googleMapsCommentHits(attributionGoogle)
                _uiState.update { state ->
                    val provisionalReport = if (initialMapsComments.isNotEmpty() && state.googleCommentReport == null) {
                        GoogleCommentReport(
                            email = target,
                            handle = target.substringBefore('@'),
                            comments = initialMapsComments,
                            googleDirectStatus = "Loaded ${initialMapsComments.size} Google Maps review(s); scanning web comments…",
                            dorkLinks = GoogleCommentScraper.buildCommentDorkLinks(target, target.substringBefore('@'))
                        )
                    } else state.googleCommentReport
                    state.copy(
                        googleMetadata = attributionGoogle,
                        googleCommentReport = provisionalReport
                    )
                }
            }

            val cur = _uiState.value
            mergeIntoAttribution(
                extraPhones = cur.openWebReport?.extractedPhones.orEmpty() +
                    cur.enrichedProfiles.flatMap { c -> c.discoveredPhones.map { AttributedValue(it, c.platform) } },
                extraLocations = cur.enrichedProfiles.mapNotNull { c -> c.location?.let { AttributedValue(it, c.platform) } }
            )

            val latestAttr = _uiState.value.attributionReport
            val discoveredNames = (latestAttr?.namesFound.orEmpty().map { it.value } +
                _uiState.value.enrichedProfiles.mapNotNull { it.displayName })
                .distinct()
            val discoveredHandles = (latestAttr?.usernamesFound.orEmpty().map { it.value.removePrefix("@") } +
                latestAttr?.profileLinks.orEmpty().map { it.handle.removePrefix("@") } +
                _uiState.value.enrichedProfiles.map { it.handle.removePrefix("@") })
                .filter { it.isNotBlank() }
                .distinct()
            val discoveredLocations = latestAttr?.locationsFound.orEmpty().map { it.value }.distinct()

            coroutineScope {
                val metaDef = async {
                    try {
                        val base = attributionGoogle
                        if (base != null && (base.gaiaId != null || base.reviews.isNotEmpty())) {
                            base
                        } else {
                            val extracted = GoogleMetadataExtractor.extract(
                                email = target,
                                hintNames = discoveredNames,
                                hintLocations = discoveredLocations
                            )
                            if (base != null) {
                                GoogleMetadataExtractor.finalizeMetadata(
                                    extracted.copy(
                                        gaiaId = base.gaiaId ?: extracted.gaiaId,
                                        fullName = base.fullName ?: extracted.fullName,
                                        avatarUrl = base.avatarUrl ?: extracted.avatarUrl,
                                        profileUrl = base.profileUrl ?: extracted.profileUrl,
                                        firstSeen = base.firstSeen ?: extracted.firstSeen,
                                        lastUpdated = base.lastUpdated ?: extracted.lastUpdated,
                                        totalReviewsCount = base.totalReviewsCount ?: extracted.totalReviewsCount,
                                        totalRatingsCount = base.totalRatingsCount ?: extracted.totalRatingsCount,
                                        totalPhotosCount = base.totalPhotosCount ?: extracted.totalPhotosCount,
                                        totalAnswersCount = base.totalAnswersCount ?: extracted.totalAnswersCount,
                                        totalQaCount = base.totalQaCount ?: extracted.totalQaCount,
                                        mapsContributorLevel = base.mapsContributorLevel ?: extracted.mapsContributorLevel,
                                        reviews = (base.reviews + extracted.reviews).distinctBy { it.title.lowercase() },
                                        photos = (base.photos + extracted.photos).distinctBy { it.url.substringBefore('=') },
                                        playGamesUsername = base.playGamesUsername ?: extracted.playGamesUsername,
                                        playGamesId = base.playGamesId ?: extracted.playGamesId,
                                        playGamesTitle = base.playGamesTitle ?: extracted.playGamesTitle,
                                        playGamesLastGame = base.playGamesLastGame ?: extracted.playGamesLastGame,
                                        playGamesLastActive = base.playGamesLastActive ?: extracted.playGamesLastActive,
                                        playGamesLastLevelUp = base.playGamesLastLevelUp ?: extracted.playGamesLastLevelUp,
                                        playGamesLevel = base.playGamesLevel ?: extracted.playGamesLevel,
                                        playGamesXp = base.playGamesXp ?: extracted.playGamesXp
                                    )
                                )
                            } else {
                                extracted
                            }
                        }
                    } catch (e: Exception) {
                        attributionGoogle ?: GoogleMetadataReport(
                            email = target,
                            accountStatus = "Google account status is unknown",
                            error = "Public calendar check failed: ${e.message ?: "unknown error"}"
                        )
                    }
                }

                val commentsDef = async {
                    val resolvedMeta = metaDef.await()
                    runCatchingCancellable {
                        GoogleCommentScraper.scrapeForEmail(
                            email = target,
                            knownDisplayNames = discoveredNames,
                            knownHandles = discoveredHandles,
                            knownLocations = discoveredLocations,
                            knownGoogleMetadata = resolvedMeta
                        )
                    }.getOrNull()
                }

                val publicRecordsDef = async {
                    val resolvedMeta = metaDef.await()
                    val candidateFullName = resolvedMeta.fullName?.takeIf { ' ' in it.trim() }
                        ?: discoveredNames.firstOrNull { ' ' in it.trim() }
                    val currentLocs = (_uiState.value.attributionReport?.locationsFound.orEmpty() +
                        resolvedMeta.mappedLocations.map { AttributedValue(it, "Google Maps") })
                    runCatchingCancellable {
                        com.example.phone_number_lookup.FreePublicRecordsAndBreachIntel.enrichTarget(
                            email = target,
                            username = target.substringBefore('@'),
                            fullName = candidateFullName,
                            discoveredHandles = discoveredHandles,
                            existingLocations = currentLocs,
                            existingTimeline = _uiState.value.attributionReport?.timeline.orEmpty()
                        )
                    }.getOrNull()
                }

                val meta = metaDef.await()
                if (scans.isCurrent(active)) {
                    _uiState.update { state ->
                        val updatedAttr = state.attributionReport?.copy(googleMetadata = meta)
                        updateUnifiedReport(
                            state.copy(
                                attributionReport = updatedAttr,
                                googleMetadata = meta,
                                isGoogleMetadataScanning = false
                            )
                        )
                    }
                    mergeIntoAttribution(
                        extraLocations = meta.mappedLocations.map { AttributedValue(it, "Google Maps") },
                        extraNames = listOfNotNull(meta.fullName?.let { AttributedValue(it, "Google Maps") })
                    )
                }

                val publicRecords = publicRecordsDef.await()
                if (publicRecords != null && scans.isCurrent(active)) {
                    val filingAddresses = publicRecords.filings.mapNotNull { f ->
                        f.addressOrLocation?.takeIf { it.isNotBlank() }?.let { addr ->
                            AttributedValue(addr, f.category)
                        }
                    }
                    mergeIntoAttribution(extraLocations = filingAddresses)
                }

                val commentReport = commentsDef.await()
                if (scans.isCurrent(active)) {
                    val rawReport = commentReport ?: GoogleCommentReport(
                        email = target,
                        handle = target.substringBefore('@'),
                        googleDirectStatus = "Free comment scan returned no data. Open a free search below.",
                        dorkLinks = GoogleCommentScraper.buildCommentDorkLinks(
                            target,
                            discoveredHandles.ifEmpty { listOf(target.substringBefore('@')) },
                            discoveredNames
                        )
                    )
                    val mapsComments = GoogleCommentScraper.googleMapsCommentHits(meta)
                    val mergedComments = (mapsComments + rawReport.comments)
                        .distinctBy { "${it.url.lowercase()}|${it.commentSnippet.lowercase()}" }
                    val status = if (rawReport.comments.isEmpty() && mergedComments.isNotEmpty()) {
                        "Loaded ${mapsComments.size} Google Maps review(s) from the public contributor profile."
                    } else {
                        rawReport.googleDirectStatus
                    }
                    val report = rawReport.copy(
                        comments = mergedComments,
                        googleDirectStatus = status
                    )
                    _uiState.update {
                        it.copy(googleCommentReport = report, isCommentScanning = false)
                    }
                }
            }
        }

        // 2. Native + Holehe + PC bridge Email Registration Probes (run at the same time)
        scans.start(token) { active ->
            val outcome = try {
                val (nativeOutcome, holeheOutcome, pcOutcome) = coroutineScope {
                    // Hosts the native email probes cover; Holehe skips its own checks there.
                    // Loaded once here so both paths share the cached database.
                    val nativeHosts = runCatchingCancellable {
                        OsintDatasets.loadEmailDatabase().map { HostGate.canonicalKey(it.urlTemplate) }
                    }.getOrDefault(emptyList())
                    val pcDeferred = async(Dispatchers.IO) {
                        runCatchingCancellable { LocalFastApiPhoneBridge.queryEmailScan(target) }.getOrNull()
                    }
                    val nativeDeferred = async {
                        EmailRegistrationScanner.scan(target) { checked, total ->
                            if (scans.isCurrent(active)) {
                                _uiState.update { it.copy(registrationChecked = checked, registrationSitesTotal = total) }
                            }
                        }
                    }
                    val holeheDeferred = async {
                        PythonOsintBridge.scanEmailHolehePython(getApplication(), target, nativeHosts)
                    }
                    Triple(nativeDeferred.await(), holeheDeferred.await(), pcDeferred.await())
                }
                val nativeConfirmedKeys = nativeOutcome.registered
                    .filter { it.verificationStatus == "Registered response" }
                    .map { EmailRegistrationScanner.siteKey(it.site) }
                    .toSet()
                val holeheOnly = holeheOutcome.registered.filterNot {
                    EmailRegistrationScanner.siteKey(it.site) in nativeConfirmedKeys
                }
                val pcOnly = pcOutcome?.registered.orEmpty().filterNot {
                    EmailRegistrationScanner.siteKey(it.site) in nativeConfirmedKeys
                }
                val upstreamOnly = (holeheOnly + pcOnly)
                    .distinctBy { EmailRegistrationScanner.siteKey(it.site) }
                val pcAdded = pcOnly.count { pcHit ->
                    holeheOnly.none {
                        EmailRegistrationScanner.siteKey(it.site) == EmailRegistrationScanner.siteKey(pcHit.site)
                    }
                }

                val allRegHits = nativeOutcome.registered + holeheOutcome.registered + pcOutcome?.registered.orEmpty()
                val recoveryPhones = allRegHits.flatMap { hit ->
                    val sourceTag = if (hit.source.contains("Holehe", true)) "Holehe (${hit.site})" else "${hit.site} Recovery"
                    val marker = "Recovery phone: "
                    val explicit = if (marker in hit.evidence) {
                        val phone = hit.evidence.substringAfter(marker).substringBefore(" |").substringBefore(" •").trim()
                        if (phone.isNotBlank()) listOf(AttributedValue(phone, sourceTag)) else emptyList()
                    } else emptyList()
                    explicit + EmailAttributionEngine.extractPhoneNumbersFromText(hit.evidence, sourceTag)
                }
                if (scans.isCurrent(active)) {
                    mergeIntoAttribution(extraPhones = recoveryPhones)
                }

                nativeOutcome.copy(
                    sitesChecked = nativeOutcome.sitesChecked +
                        holeheOutcome.sitesChecked + (pcOutcome?.sitesChecked ?: 0),
                    registered = (nativeOutcome.registered + upstreamOnly)
                        .distinctBy { "${EmailRegistrationScanner.siteKey(it.site)}|${it.verificationStatus}" },
                    unreachable = nativeOutcome.unreachable +
                        holeheOutcome.unreachable + (pcOutcome?.unreachable ?: 0),
                    notice = listOfNotNull(
                        nativeOutcome.notice,
                        holeheOutcome.error,
                        pcOutcome?.error,
                        pcOutcome?.notice,
                        if (upstreamOnly.isNotEmpty()) "Holehe and PC bridge results are upstream reports and are not independently confirmed." else null,
                        if (pcAdded > 0) "PC bridge added $pcAdded more email result(s)." else null
                    ).joinToString(" ").takeIf { it.isNotBlank() }
                )
            } catch (e: Exception) {
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(
                            registrationFailed = true,
                            registrationNotice = "Email registration scan failed: ${e.message ?: "unknown error"}",
                            isRegistrationScanning = false
                        )
                    }
                }
                return@start
            }
            if (scans.isCurrent(active)) {
                _uiState.update {
                    updateUnifiedReport(
                        it.copy(
                            registeredSites = outcome.registered,
                            registrationSitesTotal = outcome.sitesChecked,
                            emailUnreachable = outcome.unreachable,
                            registrationFailed = outcome.error != null,
                            registrationNotice = outcome.error ?: outcome.notice,
                            registrationDiscarded = outcome.discarded.size,
                            registrationIssues = outcome.issues,
                            isRegistrationScanning = false,
                        )
                    )
                }
            }
        }

        // 3. Breach & Infostealer Check
        scans.start(token) { active ->
            val report = try {
                EmailScanner.check(target)
            } catch (e: Exception) {
                BreachReport(
                    email = target,
                    breached = false,
                    breachNames = emptyList(),
                    error = "Breach check failed: ${e.message ?: "unknown error"}"
                )
            }
            if (scans.isCurrent(active)) {
                _uiState.update { updateUnifiedReport(it.copy(breachReport = report, isBreachScanning = false)) }
                mergeIntoAttribution(
                    extraPhones = report.extractedPhones,
                    extraLocations = report.extractedAddresses
                )
            }
        }

        // 4. DNS / MX / SPF / DMARC Check
        scans.start(token) { active ->
            val report = try {
                EmailDomainScanner.check(target)
            } catch (e: Exception) {
                EmailDomainReport(
                    domain = target.substringAfter('@', ""),
                    checked = false,
                    acceptsMail = null,
                    mxProvider = null,
                    spf = null,
                    dmarc = null,
                    disposable = false,
                    freeProvider = false,
                    roleAddress = false,
                    qualityScore = null,
                    reasons = emptyList(),
                    error = "Domain check failed: ${e.message ?: "unknown error"}"
                )
            }
            if (scans.isCurrent(active)) {
                _uiState.update { it.copy(domainReport = report, isDomainScanning = false) }
            }
        }

        // 5. Keybase / PGP / Wayback Identity Enrichment
        scans.start(token) { active ->
            try {
                val enrichment = runCatchingCancellable {
                    IdentityEnricher.enrich(target, isEmail = true)
                }.getOrElse {
                    IdentityEnrichment(query = target, providersChecked = 3, providersFailed = 3)
                }
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(
                            identityEnrichment = enrichment,
                            isEnrichingIdentity = false
                        )
                    }
                }
            } finally {
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(isEnrichingIdentity = false) }
                }
            }
        }

        // 6. Open Web Mentions
        scans.start(token) { active ->
            val handle = EmailRegistrationScanner.localPart(target)
            val queries = listOfNotNull(target, handle?.takeIf { it.length >= 4 })
            val openWeb = runCatchingCancellable { OpenWebOsintScraper.scrapeAll(queries) }.getOrNull()
            if (scans.isCurrent(active)) {
                _uiState.update { it.copy(openWebReport = openWeb) }
                if (openWeb != null) {
                    mergeIntoAttribution(extraPhones = openWeb.extractedPhones)
                }
            }
        }

        // 7. Handle-to-Username Correlation + Deep Profile Dossiers
        val handle = EmailRegistrationScanner.localPart(target) ?: return
        val primaryHandle = UsernameVariants.fromHandle(handle).firstOrNull() ?: handle
        scans.start(token) { active ->
            _uiState.update { it.copy(isLiveScanning = true) }
            val outcome = try {
                coroutineScope {
                    // Curated adult probes (including Coomer) run with the Python scan so the
                    // Email tab covers the same verified adult sites as the Username tab.
                    val nativeDef = async(Dispatchers.IO) {
                        runCatchingCancellable {
                            UsernameScanner.scanCuratedAdult(handle)
                        }.getOrNull()
                    }
                    val upstream = PythonOsintBridge.scanUsername(
                        getApplication(), primaryHandle, mode, UsernameScanner.STANDARD_LIMIT
                    )
                    nativeDef.await()?.let { native ->
                        PythonOsintBridge.mergeUsernameOutcomes(native, upstream)
                    } ?: upstream
                }
            } catch (e: Exception) {
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(
                            liveError = "Handle correlation failed: ${e.message ?: "unknown error"}",
                            isLiveScanning = false
                        )
                    }
                }
                return@start
            }
            val apiHits = runCatchingCancellable { PublicProfileApis.lookup(primaryHandle) }.getOrDefault(emptyList())
            val mergedHits = (outcome.confirmed + apiHits)
                .map { hit -> hit.copy(profileUrl = OsintDatasets.cleanProfileUrl(hit.site, hit.profileUrl)) }
                .distinctBy { it.profileUrl.lowercase().trimEnd('/') }
                .sortedWith(ADULT_FIRST_HIT_ORDER)

            if (scans.isCurrent(active)) {
                _uiState.update {
                    it.copy(
                        liveHits = mergedHits,
                        liveSitesChecked = outcome.sitesChecked,
                        publicSuggestions = mergedHits.take(8).map { "${it.site}: ${it.profileUrl}" },
                        correlationHints = buildList {
                            if (outcome.namesChecked.size > 1) add("Also tried likely spellings on popular sites: ${outcome.namesChecked.drop(1).joinToString(", ")}.")
                            val categories = outcome.confirmed.map { it.category }.distinct()
                            if (outcome.confirmed.size >= 2) add("The handle matched ${outcome.confirmed.size} public profiles across ${categories.size} category group(s).")
                            if (outcome.confirmed.map { it.source }.distinct().size >= 2) add("Independent public datasets reported overlapping matches; this is a correlation hint, not identity proof.")
                        },
                        isLiveScanning = false,
                    )
                }
            }

            if (handle.length >= 4) {
                val handleDossiers = runCatchingCancellable {
                    DeepProfileScraper.scrapeUsernameDossier(handle, mergedHits)
                }.getOrDefault(emptyList())
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(enrichedProfiles = handleDossiers) }
                    mergeIntoAttribution(
                        extraPhones = handleDossiers.flatMap { c ->
                            c.discoveredPhones.map { AttributedValue(it, c.platform) }
                        },
                        extraLocations = handleDossiers.mapNotNull { c ->
                            c.location?.let { AttributedValue(it, c.platform) }
                        },
                        extraNames = handleDossiers.mapNotNull { c ->
                            c.displayName?.let { AttributedValue(it, c.platform) }
                        }
                    )
                }
            }
        }
    }

    private fun mergeIntoAttribution(
        extraPhones: List<AttributedValue> = emptyList(),
        extraLocations: List<AttributedValue> = emptyList(),
        extraNames: List<AttributedValue> = emptyList(),
        extraUsernames: List<AttributedValue> = emptyList()
    ) {
        if (extraPhones.isEmpty() && extraLocations.isEmpty() && extraNames.isEmpty() && extraUsernames.isEmpty()) return
        _uiState.update { state ->
            val base = state.attributionReport ?: EmailAttributionReport(email = state.activeTarget.orEmpty())
            val mergedPhones = (base.phonesFound + extraPhones)
                .distinctBy { it.value.lowercase().trim() }
            val mergedLocations = (base.locationsFound + extraLocations)
                .distinctBy { it.value.lowercase().trim() }
            val mergedNames = (base.namesFound + extraNames)
                .distinctBy { "${it.value.lowercase()}|${it.source.lowercase()}" }
            val mergedUsernames = (base.usernamesFound + extraUsernames)
                .distinctBy { it.value.removePrefix("@").lowercase() }
            val updatedAttr = base.copy(
                phonesFound = mergedPhones,
                locationsFound = mergedLocations,
                namesFound = mergedNames,
                usernamesFound = mergedUsernames
            )
            updateUnifiedReport(state.copy(attributionReport = updatedAttr))
        }
    }

    private fun runDomainNetworkScan(target: String, token: Int) {
        _uiState.update {
            it.copy(
                isNetworkScanning = true,
                networkScanDone = 0,
                networkScanTotal = 0,
            )
        }
        scans.start(token) { active ->
            val report = DomainNetworkOsint.scan(target) { done, total ->
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(networkScanDone = done, networkScanTotal = total)
                    }
                }
            }
            if (scans.isCurrent(active)) {
                _uiState.update {
                    it.copy(
                        networkOsintReport = report,
                        networkScanDone = it.networkScanTotal,
                        isNetworkScanning = false,
                    )
                }
            }
        }
    }

    fun clear() {
        scans.cancelAll()
        val currentSubTab = _uiState.value.subTabState
        val depth = _uiState.value.scanDepth
        val mode = _uiState.value.pythonToolMode
        _uiState.value = UsernameAndEmailOsintUiState(
            subTabState = currentSubTab,
            scanDepth = depth,
            pythonToolMode = mode
        )
    }

    fun retryBlockedUsernameSites() {
        val state = _uiState.value
        val target = state.activeTarget ?: return
        val before = state.usernameIssues
        if (state.isRetryingIssues || before.none { it.retryable }) return

        _uiState.update { it.copy(isRetryingIssues = true) }
        val token = scans.supersede()
        scans.start(token) { active ->
            val outcome = UsernameScanner.retry(target, before)
            if (scans.isCurrent(active)) {
                _uiState.update { s ->
                    if (s.usernameIssues !== before) return@update s.copy(isRetryingIssues = false)
                    val retried = before.filter { it.retryable }.map { it.site.lowercase() }.toSet()
                    val remaining = s.usernameIssues.filterNot { it.site.lowercase() in retried } + outcome.issues
                    s.copy(
                        liveHits = (s.liveHits + outcome.confirmed)
                            .sortedWith(ADULT_FIRST_HIT_ORDER),
                        usernameIssues = remaining,
                        unreachableCount = remaining.size,
                        discardedCount = s.discardedCount + outcome.discarded.size,
                        isRetryingIssues = false,
                    )
                }
            }
        }
    }

    fun recheckUsername(site: String, profileUrl: String = "") {
        val target = _uiState.value.activeTarget ?: return
        val token = scans.currentGeneration
        _uiState.update { it.copy(recheckingSite = site) }
        scans.start(token) { active ->
            try {
                val updated = UsernameScanner.recheck(target, site, profileUrl)
                if (!scans.isCurrent(active) || _uiState.value.activeTarget != target) return@start
                _uiState.update { state ->
                    if (updated != null) {
                        val remaining = state.liveHits.filterNot { it.site.equals(site, true) }
                            .sortedWith(ADULT_FIRST_HIT_ORDER)
                        state.copy(
                            liveHits = if (updated.verificationStatus == "Not found" || updated.verificationStatus == "Unavailable / uncertain") remaining
                            else (remaining + updated).sortedWith(ADULT_FIRST_HIT_ORDER)
                        )
                    } else state
                }
            } finally {
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(recheckingSite = null) }
                }
            }
        }
    }

    fun recheckEmail(site: String) {
        val target = _uiState.value.activeTarget ?: return
        val token = scans.currentGeneration
        val siteKey = EmailRegistrationScanner.siteKey(site)
        _uiState.update { it.copy(recheckingSite = site) }
        scans.start(token) { active ->
            try {
                val updated = EmailRegistrationScanner.recheck(target, site)
                if (!scans.isCurrent(active) || _uiState.value.activeTarget != target) return@start
                _uiState.update { state ->
                    if (updated != null) {
                        val remaining = state.registeredSites.filterNot {
                            EmailRegistrationScanner.siteKey(it.site) == siteKey
                        }
                        state.copy(
                            registeredSites = if (updated.verificationStatus == "Not found" || updated.verificationStatus == "Unavailable / uncertain") remaining
                            else remaining + updated,
                            registrationIssues = state.registrationIssues.filterNot {
                                EmailRegistrationScanner.siteKey(it.site) == siteKey
                            }
                        )
                    } else state
                }
            } finally {
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(recheckingSite = null) }
                }
            }
        }
    }

    fun retryEmailIssues() {
        val state = _uiState.value
        val target = state.activeTarget ?: return
        val before = state.registrationIssues
        if (state.isRetryingRegistrationIssues || before.none { it.retryable }) return
        _uiState.update { it.copy(isRetryingRegistrationIssues = true) }
        val token = scans.currentGeneration
        scans.start(token) { active ->
            try {
                val outcome = EmailRegistrationScanner.retry(target, before)
                if (!scans.isCurrent(active) || _uiState.value.activeTarget != target) return@start
                _uiState.update { current ->
                    val retriedNames = before.filter { it.retryable }.map { it.site.lowercase() }.toSet()
                    val remaining = current.registrationIssues
                        .filterNot { it.site.lowercase() in retriedNames } + outcome.issues
                    current.copy(
                        registeredSites = (current.registeredSites.filterNot { hit ->
                            outcome.registered.any {
                                EmailRegistrationScanner.siteKey(it.site) == EmailRegistrationScanner.siteKey(hit.site)
                            }
                        } + outcome.registered).distinctBy { EmailRegistrationScanner.siteKey(it.site) },
                        registrationIssues = remaining.distinctBy { it.site.lowercase() },
                        registrationChecked = (current.registrationChecked + outcome.sitesChecked).coerceAtMost(current.registrationSitesTotal),
                        emailUnreachable = remaining.size,
                        registrationDiscarded = current.registrationDiscarded + outcome.discarded.size,
                        isRetryingRegistrationIssues = false,
                    )
                }
            } finally {
                if (scans.isCurrent(active) && _uiState.value.activeTarget == target) {
                    _uiState.update { it.copy(isRetryingRegistrationIssues = false) }
                }
            }
        }
    }
}
