package com.example.phone_number_lookup.ui.viewmodels

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.phone_number_lookup.DeepPhoneOsintReport
import com.example.phone_number_lookup.HistoryEntry
import com.example.phone_number_lookup.HistoryStore
import com.example.phone_number_lookup.NumberFactsProvider
import com.example.phone_number_lookup.PhoneDirectoryScraper
import com.example.phone_number_lookup.PhoneInfogaBuiltIn
import com.example.phone_number_lookup.PhoneInfogaClient
import com.example.phone_number_lookup.PhoneInfogaReport
import com.example.phone_number_lookup.PhoneNumberUtils
import com.example.phone_number_lookup.PhoneReputation
import com.example.phone_number_lookup.ReputationReport
import com.example.phone_number_lookup.RiskAssessor
import com.example.phone_number_lookup.RiskVerdict
import com.example.phone_number_lookup.SearchRepository
import com.example.phone_number_lookup.SearchResultItem
import com.example.phone_number_lookup.SourceHealth
import com.example.phone_number_lookup.SourceHealthResult
import com.example.phone_number_lookup.PhoneReputationAndOsintEngine
import com.example.phone_number_lookup.runCatchingCancellable
import com.example.phone_number_lookup.SpamReport
import com.example.phone_number_lookup.SpamScanner
import com.example.phone_number_lookup.UnifiedPhoneIntelligenceReport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PhoneLookupUiState(
    val phoneNumberInput: String = "",
    val resultNumber: String? = null,
    val scanStartedAt: Long = 0L,
    val searchResults: List<SearchResultItem> = emptyList(),
    val searchError: String? = null,
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    /** True when exact-number web search returned 0 hits and we fell back to the prefix block. */
    val isPrefixWebFallback: Boolean = false,
    val prefixSearched: String? = null,
    val spamReport: SpamReport? = null,
    val isSpamScanning: Boolean = false,
    val reputationReports: List<ReputationReport> = emptyList(),
    val isReputationScanning: Boolean = false,
    val history: List<HistoryEntry> = emptyList(),
    val verdict: RiskVerdict? = null,
    /** Address of the PhoneInfoga v2 server (kept across Clear and app restarts). */
    val phoneInfogaUrl: String = PhoneInfogaClient.DEFAULT_URL,
    val phoneInfogaReport: PhoneInfogaReport? = null,
    val isPhoneInfogaServerRunning: Boolean = false,
    val sourceHealth: List<SourceHealthResult> = emptyList(),
    val isCheckingHealth: Boolean = false,
    val deepFootprint: DeepPhoneOsintReport? = null,
    val isDeepFootprintScanning: Boolean = false,
    /** Real counters for the parallel phone checks, so the UI bar never guesses. */
    val scanSourcesDone: Int = 0,
    val scanSourcesTotal: Int = 0,
    val isLoading: Boolean = false,
    val phoneIntelligenceReport: UnifiedPhoneIntelligenceReport? = null,
)

class PhoneLookupViewModel(application: Application) : AndroidViewModel(application) {

    private val historyStore = HistoryStore(application)

    private val _uiState = MutableStateFlow(PhoneLookupUiState())
    val uiState: StateFlow<PhoneLookupUiState> = _uiState.asStateFlow()

    private val prefs: SharedPreferences? = runCatchingCancellable {
        application.getSharedPreferences("phoneinfoga_prefs", Context.MODE_PRIVATE)
    }.getOrNull()

    init {
        _uiState.update {
            it.copy(
                history = historyStore.load(),
                phoneInfogaUrl = prefs?.getString(KEY_PHONEINFOGA_URL, null) ?: PhoneInfogaClient.DEFAULT_URL
            )
        }
    }

    private val scans = ScanCoordinator(viewModelScope)
    private var phoneInfogaJob: Job? = null

    fun onPhoneNumberInputChanged(input: String) {
        _uiState.update { it.copy(phoneNumberInput = input) }
    }

    fun scanNumber() {
        val input = _uiState.value.phoneNumberInput.trim()
        if (input.isBlank()) return

        _uiState.update {
            it.copy(
                resultNumber = input,
                scanStartedAt = System.currentTimeMillis(),
                hasSearched = true,
                isSearching = true,
                isSpamScanning = true,
                isReputationScanning = true,
                searchResults = emptyList(),
                searchError = null,
                isPrefixWebFallback = false,
                prefixSearched = null,
                spamReport = null,
                reputationReports = emptyList(),
                phoneInfogaReport = null,
                isPhoneInfogaServerRunning = false,
                deepFootprint = null,
                isDeepFootprintScanning = true,
                // Web search, caller reports, reputation sites, directory footprint and unified report.
                scanSourcesDone = 0,
                scanSourcesTotal = 5,
                isLoading = true,
                phoneIntelligenceReport = null,
            )
        }
        phoneInfogaJob?.cancel()

        val normalized = PhoneNumberUtils.normalize(input)
        val localFormat = if (normalized.startsWith("+44")) "0" + normalized.removePrefix("+44") else normalized
        val formats = PhoneNumberUtils.getFormattedFormats(normalized, localFormat)

        // Offline numbering-rule verdict appears instantly; online sources refine it below.
        refreshVerdict()

        val token = scans.supersede()
        val spamReady = CompletableDeferred<SpamReport?>()
        val reputationReady = CompletableDeferred<List<ReputationReport>>()

        scans.start(token) { active ->
            try {
                // Include UK 4+3+4 spacing (for 01/02/03/08 corporate numbers like 0344 481 2812) and 5+6 spacing
                val cleanLocal = localFormat.filter { it.isDigit() }
                val fourThreeFour = if (cleanLocal.length == 11 && cleanLocal.startsWith("0")) {
                    "${cleanLocal.substring(0, 4)} ${cleanLocal.substring(4, 7)} ${cleanLocal.substring(7)}"
                } else null
                val fiveSix = if (cleanLocal.length == 11 && cleanLocal.startsWith("0")) {
                    "${cleanLocal.substring(0, 5)} ${cleanLocal.substring(5)}"
                } else null

                val exactQueries = listOfNotNull(
                    localFormat,
                    fourThreeFour,
                    fiveSix,
                    formats.e164,
                    formats.international,
                    formats.national,
                    formats.rfc3966
                ).distinct()

                val primaryResponse = SearchRepository.searchPhoneNumber(exactQueries)
                val verifiedPrimary = cleanAndFilterPhoneResults(primaryResponse.results, normalized, localFormat)

                var results = verifiedPrimary
                var prefixFallback = false
                var prefixUsed: String? = null
                if (results.isEmpty() && primaryResponse.error == null) {
                    val prefixQueries = buildPrefixFallbackQueries(normalized, localFormat)
                    if (prefixQueries.isNotEmpty()) {
                        val prefixResponse = SearchRepository.searchPhoneNumber(prefixQueries)
                        val prefixDigits = prefixQueries.first().filter { it.isDigit() }.removePrefix("0")
                        val filtered = filterPrefixPhoneResults(prefixResponse.results, prefixDigits)
                        if (filtered.isNotEmpty()) {
                            results = filtered
                            prefixFallback = true
                            prefixUsed = prefixQueries.first()
                        }
                    }
                }

                if (scans.isCurrent(active)) {
                    _uiState.update { state ->
                        val merged = (results + state.searchResults)
                            .distinctBy { it.url.lowercase().trimEnd('/') }
                        state.copy(
                            searchResults = merged,
                            searchError = if (merged.isEmpty()) primaryResponse.error else null,
                            isSearching = false,
                            isPrefixWebFallback = prefixFallback,
                            prefixSearched = prefixUsed
                        )
                    }
                }
            } finally {
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(isSearching = false, scanSourcesDone = it.scanSourcesDone + 1)
                    }
                }
            }
        }

        scans.start(token) { active ->
            try {
                val report = SpamScanner.lookup(normalized)
                spamReady.complete(report)
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(spamReport = report, isSpamScanning = false) }
                    refreshVerdict()
                }
            } finally {
                if (!spamReady.isCompleted) spamReady.complete(null)
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(isSpamScanning = false, scanSourcesDone = it.scanSourcesDone + 1)
                    }
                    refreshVerdict()
                }
            }
        }

        scans.start(token) { active ->
            try {
                val reports = PhoneReputation.lookup(normalized)
                reputationReady.complete(reports)
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(reputationReports = reports, isReputationScanning = false) }
                    refreshVerdict()
                }
            } finally {
                if (!reputationReady.isCompleted) reputationReady.complete(emptyList())
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(isReputationScanning = false, scanSourcesDone = it.scanSourcesDone + 1)
                    }
                    refreshVerdict()
                }
            }
        }

        scans.start(token) { active ->
            try {
                val footprint = runCatchingCancellable {
                    PhoneDirectoryScraper.scrapePhoneFootprint(normalized)
                }.getOrNull()

                if (scans.isCurrent(active)) {
                    _uiState.update { state ->
                        val verifiedExtra = cleanAndFilterPhoneResults(
                            footprint?.extraWebResults.orEmpty(),
                            normalized,
                            localFormat
                        )
                        val mergedSearch = (state.searchResults + verifiedExtra)
                            .distinctBy { it.url.lowercase().trimEnd('/') }
                        val whoCalledRecovered = footprint?.directoryReports?.firstOrNull {
                            it.source.contains("Who-Called", ignoreCase = true)
                        }
                        val updatedReps = state.reputationReports.map { rep ->
                            if (rep.source.contains("Who Called", ignoreCase = true) && rep.error != null) {
                                if (whoCalledRecovered != null) {
                                    rep.copy(
                                        reportCount = whoCalledRecovered.userComments.size,
                                        samples = whoCalledRecovered.userComments,
                                        error = null
                                    )
                                } else {
                                    rep.copy(error = null)
                                }
                            } else rep
                        }
                        state.copy(
                            deepFootprint = footprint,
                            searchResults = mergedSearch,
                            reputationReports = updatedReps,
                            searchError = null,
                            isSearching = false,
                            isDeepFootprintScanning = false,
                            isPrefixWebFallback = state.isPrefixWebFallback
                        )
                    }
                    refreshVerdict()
                }
            } finally {
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(isDeepFootprintScanning = false, scanSourcesDone = it.scanSourcesDone + 1)
                    }
                    refreshVerdict()
                }
            }
        }

        scans.start(token) { active ->
            try {
                val prefetchedSpam = spamReady.await()
                val prefetchedReputation = reputationReady.await()
                val report = runCatchingCancellable {
                    PhoneReputationAndOsintEngine.analyzePhoneNumber(
                        normalized,
                        prefetchedSpam = prefetchedSpam,
                        prefetchedReputation = prefetchedReputation
                    )
                }.getOrNull()
                if (scans.isCurrent(active)) {
                    _uiState.update { it.copy(phoneIntelligenceReport = report, isLoading = false) }
                }
            } finally {
                if (scans.isCurrent(active)) {
                    _uiState.update {
                        it.copy(isLoading = false, scanSourcesDone = it.scanSourcesDone + 1)
                    }
                }
            }
        }

        runPhoneInfogaServer()
    }

    /**
     * Decodes numeric HTML entities like &#0183; and &#32; from Bing/web snippets
     * and keeps only results that actually contain the target phone number digits.
     */
    private fun cleanAndFilterPhoneResults(
        results: List<SearchResultItem>,
        normalized: String,
        localFormat: String
    ): List<SearchResultItem> {
        val coreDigits = localFormat.filter { it.isDigit() }.removePrefix("0")
        if (coreDigits.length < 7) return emptyList()
        val fullLocalDigits = "0$coreDigits"
        val e164Digits = normalized.filter { it.isDigit() }

        return results.mapNotNull { item ->
            val cleanTitle = decodeHtmlEntities(item.title)
            val cleanSnippet = decodeHtmlEntities(item.snippet)
            val combined = "$cleanTitle $cleanSnippet ${item.url}"

            // Reject CJK (Chinese/Japanese) fallback spam
            if (combined.count { it.code in 0x3040..0x30FF || it.code in 0x4E00..0x9FFF } > 3) {
                return@mapNotNull null
            }

            // Strip formatting separators (spaces, hyphens, parens, dots) and verify the number is actually on the page
            val collapsedDigits = combined.replace(Regex("""[\s\-().+]+"""), "")
            val hasExactNumber = collapsedDigits.contains(coreDigits) ||
                collapsedDigits.contains(fullLocalDigits) ||
                collapsedDigits.contains(e164Digits)

            if (!hasExactNumber) return@mapNotNull null

            item.copy(
                title = cleanTitle,
                snippet = cleanSnippet
            )
        }.distinctBy { it.url.lowercase().trimEnd('/') }
    }

    /** Keeps prefix-block results (e.g. "020 7946") that contain the searched prefix digits. */
    private fun filterPrefixPhoneResults(
        results: List<SearchResultItem>,
        prefixDigits: String
    ): List<SearchResultItem> {
        if (prefixDigits.length < 6) return emptyList()
        return results.mapNotNull { item ->
            val cleanTitle = decodeHtmlEntities(item.title)
            val cleanSnippet = decodeHtmlEntities(item.snippet)
            val combined = "$cleanTitle $cleanSnippet ${item.url}"
            if (combined.count { it.code in 0x3040..0x30FF || it.code in 0x4E00..0x9FFF } > 3) {
                return@mapNotNull null
            }
            val collapsedDigits = combined.replace(Regex("""[\s\-().+]+"""), "")
            if (!collapsedDigits.contains(prefixDigits)) return@mapNotNull null
            item.copy(title = cleanTitle, snippet = cleanSnippet)
        }.distinctBy { it.url.lowercase().trimEnd('/') }
    }

    private fun decodeHtmlEntities(input: String): String {
        if (input.isBlank()) return input
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""&#x([0-9a-fA-F]+);""")) { m ->
                m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: ""
            }
            .replace(Regex("""&#0*(\d+);""")) { m ->
                m.groupValues[1].toIntOrNull(10)?.toChar()?.toString() ?: ""
            }
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    internal fun buildPrefixFallbackQueries(normalized: String, localFormat: String): List<String> {
        val cleanDigits = localFormat.filter { it.isDigit() }
        if (!normalized.startsWith("+44") || cleanDigits.length < 7) return emptyList()

        return when {
            cleanDigits.startsWith("020") && cleanDigits.length >= 7 -> {
                val exchange = cleanDigits.substring(3, 7)
                listOf("020 $exchange", "020$exchange", "+44 20 $exchange")
            }
            (cleanDigits.startsWith("01") || cleanDigits.startsWith("02") || cleanDigits.startsWith("03")) && cleanDigits.length >= 7 -> {
                val prefix7 = cleanDigits.take(7)
                val formattedPrefix = "${cleanDigits.take(4)} ${cleanDigits.substring(4, 7)}"
                listOf(formattedPrefix, prefix7)
            }
            else -> emptyList()
        }
    }

    fun clear() {
        scans.cancelAll()
        phoneInfogaJob?.cancel()
        _uiState.value = PhoneLookupUiState(
            history = _uiState.value.history,
            phoneInfogaUrl = _uiState.value.phoneInfogaUrl
        )
    }

    fun saveCurrentToHistory(note: String) {
        val raw = _uiState.value.resultNumber ?: return
        val normalized = PhoneNumberUtils.normalize(raw)
        val label = PhoneNumberUtils.getAreaInfo(normalized) ?: PhoneNumberUtils.getCountry(normalized)
        _uiState.update { it.copy(history = historyStore.add(normalized, label, note)) }
        refreshVerdict()
    }

    fun clearHistory() {
        historyStore.clear()
        _uiState.update { it.copy(history = emptyList()) }
        refreshVerdict()
    }

    fun deleteHistoryEntry(id: Long) {
        _uiState.update { it.copy(history = historyStore.delete(id)) }
        refreshVerdict()
    }

    fun updateHistoryNote(id: Long, note: String) {
        _uiState.update { it.copy(history = historyStore.update(id, note = note)) }
    }

    fun updateHistoryStatus(id: Long, status: String) {
        _uiState.update { it.copy(history = historyStore.update(id, status = status)) }
        refreshVerdict()
    }

    fun rescanHistoryEntry(number: String) {
        onPhoneNumberInputChanged(number)
        scanNumber()
    }

    fun onPhoneInfogaUrlChanged(url: String) {
        prefs?.edit()?.putString(KEY_PHONEINFOGA_URL, url)?.apply()
        _uiState.update { it.copy(phoneInfogaUrl = url) }
    }

    fun runPhoneInfogaServer() {
        val state = _uiState.value
        val normalized = PhoneNumberUtils.normalize(state.resultNumber ?: state.phoneNumberInput)
        if (normalized.isBlank()) return

        val base = PhoneInfogaClient.normaliseBaseUrl(state.phoneInfogaUrl)
        phoneInfogaJob?.cancel()
        _uiState.update { it.copy(isPhoneInfogaServerRunning = true, phoneInfogaReport = null) }
        phoneInfogaJob = viewModelScope.launch {
            try {
                val serverReport = base?.let { PhoneInfogaClient.scan(it, normalized) }
                val report = if (serverReport != null && serverReport.error == null) {
                    serverReport
                } else {
                    val why = serverReport?.error ?: "No PhoneInfoga server address is set."
                    PhoneInfogaBuiltIn.run(normalized).let { builtIn ->
                        builtIn.copy(note = "No PhoneInfoga server was used ($why) so the built-in scanners ran instead.")
                    }
                }
                val current = PhoneNumberUtils.normalize(_uiState.value.resultNumber ?: _uiState.value.phoneNumberInput)
                if (current == normalized) {
                    _uiState.update { it.copy(phoneInfogaReport = report, isPhoneInfogaServerRunning = false) }
                }
            } finally {
                _uiState.update { it.copy(isPhoneInfogaServerRunning = false) }
            }
        }
    }

    fun runSourceHealth() {
        if (_uiState.value.isCheckingHealth) return
        _uiState.update { it.copy(isCheckingHealth = true, sourceHealth = emptyList()) }
        viewModelScope.launch {
            try {
                val results = SourceHealth.checkAll(_uiState.value.phoneInfogaUrl)
                _uiState.update { it.copy(sourceHealth = results, isCheckingHealth = false) }
            } finally {
                _uiState.update { it.copy(isCheckingHealth = false) }
            }
        }
    }

    private companion object {
        const val KEY_PHONEINFOGA_URL = "phoneinfoga_url"
    }

    private fun refreshVerdict() {
        _uiState.update { s ->
            val raw = s.resultNumber ?: return@update s
            val normalized = PhoneNumberUtils.normalize(raw)
            val userStatus = s.history.firstOrNull { it.number == normalized }?.status
            s.copy(
                verdict = RiskAssessor.assess(
                    facts = NumberFactsProvider.from(normalized),
                    spam = s.spamReport,
                    reputation = s.reputationReports,
                    userStatus = userStatus,
                    stillChecking = s.isSpamScanning || s.isReputationScanning || s.isDeepFootprintScanning,
                )
            )
        }
    }
}
