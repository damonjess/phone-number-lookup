package com.example.phone_number_lookup.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.phone_number_lookup.AttributedProfileLink
import com.example.phone_number_lookup.AttributedValue
import com.example.phone_number_lookup.EmailLinkedAccounts
import com.example.phone_number_lookup.EmailProfileSummaryBuilder
import com.example.phone_number_lookup.EmailRegistrationScanner
import com.example.phone_number_lookup.IdentityCluster
import com.example.phone_number_lookup.IdentityClusters
import com.example.phone_number_lookup.OsintDatasets
import com.example.phone_number_lookup.IdentityEnrichment
import com.example.phone_number_lookup.IdentityEnrichmentReport
import com.example.phone_number_lookup.HistorySearchRequest
import com.example.phone_number_lookup.OsintPdfExporter
import com.example.phone_number_lookup.OsintTools
import com.example.phone_number_lookup.PdfSection
import com.example.phone_number_lookup.PythonOsintBridge
import com.example.phone_number_lookup.PythonToolMode
import com.example.phone_number_lookup.UnifiedEvidenceBuilder
import com.example.phone_number_lookup.UsernameScanner
import com.example.phone_number_lookup.ui.components.AppButton
import com.example.phone_number_lookup.ui.viewmodels.UsernameAndEmailOsintUiState
import com.example.phone_number_lookup.ui.components.DorkLauncherCard
import com.example.phone_number_lookup.ui.components.EmailActivityTimelineSection
import com.example.phone_number_lookup.ui.components.EmailBreachDetailsSection
import com.example.phone_number_lookup.ui.components.EmailIdentitySummarySection
import com.example.phone_number_lookup.ui.components.EmailIntelDashboard
import com.example.phone_number_lookup.ui.components.EmailLinkedAccountsSection
import com.example.phone_number_lookup.ui.components.EmailProfileStatsRow
import com.example.phone_number_lookup.ui.components.EmailProfileSummaryCard
import com.example.phone_number_lookup.ui.components.EnrichedProfilesSection
import com.example.phone_number_lookup.ui.components.GoogleCommentsSection
import com.example.phone_number_lookup.ui.components.IssuesSection
import com.example.phone_number_lookup.ui.components.LoadingRow
import com.example.phone_number_lookup.ui.components.EmailScanPrivacyNotice
import com.example.phone_number_lookup.ui.components.Notice
import com.example.phone_number_lookup.ui.components.NumberedLinksHubCard
import com.example.phone_number_lookup.ui.components.OpenWebMentionsSection
import com.example.phone_number_lookup.ui.components.OsintResultCard
import com.example.phone_number_lookup.ui.components.OsintToolSectionCard
import com.example.phone_number_lookup.ui.components.Pill
import com.example.phone_number_lookup.ui.components.ResultRow
import com.example.phone_number_lookup.ui.components.ScanProgressBar
import com.example.phone_number_lookup.ui.components.ScreenHeader
import com.example.phone_number_lookup.ui.components.SearchField
import com.example.phone_number_lookup.ui.components.SegmentedTabs
import com.example.phone_number_lookup.ui.components.Space
import com.example.phone_number_lookup.ui.components.SubHeading
import com.example.phone_number_lookup.ui.components.Tone
import com.example.phone_number_lookup.ui.components.UnifiedEvidenceCard
import com.example.phone_number_lookup.ui.components.UsernameProfileSummaryCard
import com.example.phone_number_lookup.ui.components.openUrl
import com.example.phone_number_lookup.ui.viewmodels.UsernameAndEmailOsintViewModel
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun UsernameAndEmailOsintScreen(
    viewModel: UsernameAndEmailOsintViewModel = viewModel(),
    modifier: Modifier = Modifier,
    historyRequest: HistorySearchRequest? = null,
    onHistoryRequestHandled: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val evidenceDateFormatter = remember(locale) { SimpleDateFormat("yyyy-MM-dd HH:mm", locale) }
    LaunchedEffect(Unit) {
        com.example.phone_number_lookup.NativeWebScraper.init(context)
    }
    LaunchedEffect(historyRequest) {
        val request = historyRequest ?: return@LaunchedEffect
        viewModel.searchFromHistory(request.kind, request.value)
        onHistoryRequestHandled()
    }
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.Start
    ) {
        ScreenHeader(
            eyebrow = "Profiles",
            title = "Follow the handle",
            subtitle = "Username, email, domain and password checks against public sources, run from this device."
        )

        SegmentedTabs(
            options = listOf("Username", "Email", "Domain & IP", "Password"),
            selectedIndex = uiState.subTabState,
            onSelect = { viewModel.onSubTabChanged(it) },
            modifier = Modifier.padding(bottom = Space.md),
        )

        if (uiState.subTabState == 3) {
            PasswordBreachSection(
                isLoading = uiState.isCheckingPassword,
                result = uiState.passwordResult,
                onCheck = { viewModel.checkPassword(it) },
            )
        } else {

        if (uiState.subTabState == 0) {
            Text(
                text = "PYTHON ENGINE",
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = Space.sm, bottom = 6.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = Space.md),
                horizontalArrangement = Arrangement.spacedBy(Space.sm)
            ) {
                PythonToolMode.entries.forEach { mode ->
                    FilterChip(
                        selected = uiState.pythonToolMode == mode,
                        onClick = { viewModel.onPythonToolModeChanged(mode) },
                        label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }
            SegmentedTabs(
                options = listOf(
                    "Quick ${UsernameScanner.QUICK_LIMIT}",
                    "Standard ${UsernameScanner.STANDARD_LIMIT}",
                    "Full sweep"
                ),
                selectedIndex = uiState.scanDepth,
                onSelect = { viewModel.onScanDepthChanged(it) },
                modifier = Modifier.padding(bottom = Space.md),
            )
            if (uiState.scanDepth == 2) {
                Text(
                    text = "Full sweep checks every site in the loaded database, usually several thousand. It can take a long time; keep the app open while it runs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Space.md)
                )
            }
        } else if (uiState.subTabState == 1) {
            Text(
                text = "EMAIL ENGINE · BLACKBIRD & MULTI-SOURCE RECON",
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = Space.sm, bottom = Space.md)
            )
        }

        val inputLabel = when (uiState.subTabState) {
            0 -> "Enter Username or Name (e.g. alex_smith or Mia Khalifa)"
            1 -> "Enter Email (e.g. name@example.com)"
            else -> "Enter Domain (e.g. example.com)"
        }
        val inputPlaceholder = when (uiState.subTabState) {
            0 -> "e.g. alex_smith, john_doe or Mia Khalifa"
            1 -> "e.g. name@example.com"
            else -> "e.g. github.com or company.co.uk"
        }
        val buttonLabel = when (uiState.subTabState) {
            0 -> "Run Live Username Scanner"
            1 -> "Run Live Breach & Email Check"
            else -> "Run Domain, Subdomain & Shodan Recon"
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focusState ->
                    if (focusState.hasFocus) {
                        coroutineScope.launch {
                            delay(180)
                            scrollState.animateScrollTo(420)
                        }
                    }
                }
        ) {
            SearchField(
                value = uiState.targetInput,
                onValueChange = { viewModel.onTargetInputChanged(it) },
                label = inputLabel,
                placeholder = inputPlaceholder,
                onSearch = { viewModel.runScan() },
                trailing = {
                    if (uiState.targetInput.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onTargetInputChanged("") }) {
                            Icon(imageVector = Icons.Default.Clear, contentDescription = "Clear input")
                        }
                    }
                },
            )
        }

        Spacer(Modifier.height(Space.md))

        AppButton(
            text = buttonLabel,
            onClick = { viewModel.runScan() },
            modifier = Modifier.fillMaxWidth(),
        )

        if (uiState.subTabState == 1) {
            Spacer(Modifier.height(Space.md))
            EmailScanPrivacyNotice()
        }

        // The run progress stays next to the button, so it is visible without scrolling
        // through the result cards below.
        val topScanDone = when {
            uiState.subTabState == 0 && uiState.isLiveScanning && uiState.scanTotal > 0 -> uiState.scanProgress
            uiState.subTabState == 1 && uiState.isRegistrationScanning && uiState.registrationSitesTotal > 0 -> uiState.registrationChecked
            uiState.subTabState == 2 && uiState.isNetworkScanning && uiState.networkScanTotal > 0 -> uiState.networkScanDone
            else -> null
        }
        val topScanTotal = when {
            uiState.subTabState == 0 && uiState.isLiveScanning && uiState.scanTotal > 0 -> uiState.scanTotal
            uiState.subTabState == 1 && uiState.isRegistrationScanning && uiState.registrationSitesTotal > 0 -> uiState.registrationSitesTotal
            uiState.subTabState == 2 && uiState.isNetworkScanning && uiState.networkScanTotal > 0 -> uiState.networkScanTotal
            else -> null
        }
        if (topScanDone != null && topScanTotal != null) {
            Spacer(Modifier.height(Space.md))
            ScanProgressBar(
                done = topScanDone,
                total = topScanTotal,
                label = when {
                    uiState.subTabState == 1 && topScanDone >= topScanTotal -> "Endpoints done · finishing email checks"
                    uiState.subTabState == 1 -> "Checking signup endpoints"
                    uiState.subTabState == 2 && topScanDone >= topScanTotal -> "Checks done · finishing report"
                    uiState.subTabState == 2 -> "Checking domain and network sources"
                    topScanDone >= topScanTotal -> "Site checks done · verifying results"
                    else -> "Checking public profiles"
                },
                detail = when (uiState.subTabState) {
                    1 -> "$topScanDone of $topScanTotal checks finished."
                    2 -> "$topScanDone of $topScanTotal checks answered."
                    else -> "Finished $topScanDone of $topScanTotal checks."
                },
                startedAt = uiState.scanStartedAt,
                finishingCapMs = when (uiState.subTabState) {
                    0 -> PythonOsintBridge.USERNAME_PYTHON_TIMEOUT_MS
                    1 -> PythonOsintBridge.HOLEHE_PYTHON_TIMEOUT_MS
                    else -> null
                },
                finishingExtraMs = when (uiState.subTabState) {
                    0 -> PythonOsintBridge.USERNAME_TAIL_EXTRA_MS
                    1 -> PythonOsintBridge.HOLEHE_TAIL_EXTRA_MS
                    else -> 0L
                },
            )
        } else if (uiState.subTabState == 0 && uiState.isLiveScanning) {
            Spacer(Modifier.height(Space.md))
            LoadingRow("Downloading site databases…")
        } else if (uiState.subTabState == 1 && uiState.isRegistrationScanning) {
            Spacer(Modifier.height(Space.md))
            LoadingRow("Checking signup endpoints…")
        } else if (uiState.subTabState == 2 && uiState.isNetworkScanning) {
            Spacer(Modifier.height(Space.md))
            LoadingRow("Running domain, subdomain and network checks…")
        }

        Spacer(Modifier.height(Space.xl))

        uiState.activeTarget?.let { target ->
            when (uiState.subTabState) {
                0 -> {
                    val adultHits = uiState.liveHits.filter { it.isAdult }
                    val otherHits = uiState.liveHits.filterNot { it.isAdult }
                    if (adultHits.isNotEmpty()) {
                        OsintToolSectionCard(
                            toolTitle = "Adult Results ($target)",
                            subtitle = "${countLabel(adultHits.count { it.verificationStatus == "Matched" }, "matched profile", "matched profiles")} · ${countLabel(adultHits.size, "result", "results")} on adult sites · shown first",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            adultHits.forEach { hit ->
                                OsintResultCard(
                                    site = hit.site,
                                    source = hit.source,
                                    verificationStatus = hit.verificationStatus,
                                    confidence = hit.confidence,
                                    evidence = hit.evidence,
                                    isRechecking = uiState.recheckingSite == hit.site,
                                    onClick = { openUrl(context, hit.profileUrl) },
                                    onRecheck = { viewModel.recheckUsername(hit.site, hit.profileUrl) },
                                    modifier = Modifier.padding(vertical = 3.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    UsernameProfileSummaryCard(
                        handle = target,
                        hits = uiState.liveHits,
                        sitesChecked = uiState.liveSitesChecked,
                        isLoading = uiState.isLiveScanning,
                    )
                    val identityClusters = remember(uiState.liveHits, uiState.enrichedProfiles) {
                        IdentityClusters.build(
                            hits = uiState.liveHits,
                            profiles = uiState.enrichedProfiles,
                            handle = target
                        )
                    }
                    if (identityClusters.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        IdentityClusterSection(identityClusters)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    UnifiedEvidenceCard(
                        report = UnifiedEvidenceBuilder.username(
                            target = target,
                            startedAt = uiState.scanStartedAt,
                            hits = uiState.liveHits,
                            sitesChecked = uiState.liveSitesChecked,
                            datasetSizes = uiState.datasetSizes,
                            issues = uiState.usernameIssues,
                            discarded = uiState.discardedCount,
                            isScanning = uiState.isLiveScanning,
                            identity = uiState.identityEnrichment,
                            isIdentityScanning = uiState.isEnrichingIdentity,
                        ),
                        onOpenUrl = { openUrl(context, it) },
                    )
                    Spacer(Modifier.height(16.dp))

                    val mergedCommentReport = remember(uiState.googleCommentReport, uiState.googleMetadata, uiState.attributionReport) {
                        val base = uiState.googleCommentReport
                        val gMeta = uiState.googleMetadata ?: uiState.attributionReport?.googleMetadata
                        val mapReviewHits = gMeta?.reviews.orEmpty().map { rev ->
                            com.example.phone_number_lookup.CommentHit(
                                platform = "Google Maps Review",
                                title = "${rev.title} (${rev.ratingLabel})",
                                commentSnippet = rev.commentText.ifBlank { "Reviewed ${rev.title} at ${rev.address}" },
                                url = rev.reviewUrl.ifBlank { gMeta?.profileUrl.orEmpty() },
                                authorMatch = target,
                                date = rev.dateLabel.ifBlank { rev.timestampIso },
                                sourceEngine = "Google Maps Contributor"
                            )
                        }
                        if (base != null) {
                            base.copy(comments = (mapReviewHits + base.comments).distinctBy { "${it.title}|${it.url}" })
                        } else if (mapReviewHits.isNotEmpty()) {
                            com.example.phone_number_lookup.GoogleCommentReport(
                                email = target,
                                handle = target.substringBefore('@'),
                                comments = mapReviewHits,
                                googleDirectStatus = "Recovered ${mapReviewHits.size} Google Maps review(s)"
                            )
                        } else null
                    }

                    if (mergedCommentReport != null || uiState.isCommentScanning) {
                        GoogleCommentsSection(
                            report = mergedCommentReport,
                            isLoading = uiState.isCommentScanning,
                            onOpenUrl = { openUrl(context, it) },
                            modifier = Modifier.padding(vertical = 6.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    if (uiState.enrichedProfiles.isNotEmpty()) {
                        EnrichedProfilesSection(
                            profiles = uiState.enrichedProfiles,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    if (uiState.openWebReport != null) {
                        OpenWebMentionsSection(
                            report = uiState.openWebReport,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    OsintToolSectionCard(
                        toolTitle = "Live Username Scan ($target)",
                        subtitle = if (uiState.liveSitesChecked > 0)
                            "Checked ${uiState.liveSitesChecked} sites across the merged public site databases"
                        else "Real HTTP checks across the merged site databases",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        when {
                            uiState.isLiveScanning && uiState.scanTotal > 0 -> ScanProgressBar(
                                done = uiState.scanProgress,
                                total = uiState.scanTotal,
                                label = if (uiState.scanProgress >= uiState.scanTotal) {
                                    "Site checks done · verifying results"
                                } else {
                                    "Checking public profiles"
                                },
                                detail = "Finished ${uiState.scanProgress} of ${uiState.scanTotal} checks.",
                                startedAt = uiState.scanStartedAt,
                                finishingCapMs = PythonOsintBridge.USERNAME_PYTHON_TIMEOUT_MS,
                                finishingExtraMs = PythonOsintBridge.USERNAME_TAIL_EXTRA_MS,
                            )
                            uiState.isLiveScanning -> LoadingRow("Downloading site databases…")
                            uiState.liveError != null -> Notice(uiState.liveError!!, tone = Tone.DANGER)
                            uiState.liveHits.isEmpty() -> Column {
                                Text(
                                    "No public profiles matched this username.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "Scanned ${uiState.liveSitesChecked} sites" +
                                        (if (uiState.unreachableCount > 0) ", ${uiState.unreachableCount} couldn't be checked" else "") +
                                        (if (uiState.discardedCount > 0) ", ${uiState.discardedCount} ignored as unreliable" else "") + ".",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    softWrap = true
                                )
                                IssuesSection(
                                    issues = uiState.usernameIssues,
                                    isRetrying = uiState.isRetryingIssues,
                                    onRetry = viewModel::retryBlockedUsernameSites,
                                    onOpen = { url -> openUrl(context, url) },
                                    username = uiState.activeTarget ?: uiState.targetInput
                                )
                            }
                            else -> {
                                Text(
                                    "${countLabel(otherHits.count { it.verificationStatus == "Matched" }, "matched profile", "matched profiles")} · ${countLabel(otherHits.size, "result", "results")}",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium,
                                    softWrap = true,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                                if (adultHits.isNotEmpty()) {
                                    Text(
                                        "${countLabel(adultHits.size, "adult result", "adult results")} shown at the top.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        softWrap = true,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                }
                                if (uiState.discardedCount > 0) {
                                    Text(
                                        "${countLabel(uiState.discardedCount, "site", "sites")} said \"found\" for a made-up username too, so they were ignored as unreliable.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        softWrap = true,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                }
                                IssuesSection(
                                    issues = uiState.usernameIssues,
                                    isRetrying = uiState.isRetryingIssues,
                                    onRetry = viewModel::retryBlockedUsernameSites,
                                    onOpen = { url -> openUrl(context, url) },
                                    username = uiState.activeTarget ?: uiState.targetInput
                                )
                                if (otherHits.isEmpty()) {
                                    Text(
                                        "No other public profiles matched this username.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        softWrap = true,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    )
                                }
                                otherHits.forEach { hit ->
                                    OsintResultCard(
                                        site = hit.site,
                                        source = hit.source,
                                        verificationStatus = hit.verificationStatus,
                                        confidence = hit.confidence,
                                        evidence = hit.evidence,
                                        isRechecking = uiState.recheckingSite == hit.site,
                                        onClick = { openUrl(context, hit.profileUrl) },
                                        onRecheck = { viewModel.recheckUsername(hit.site, hit.profileUrl) },
                                        modifier = Modifier.padding(vertical = 3.dp),
                                    )
                                }
                                val sourceCounts = otherHits.groupingBy { it.source }.eachCount()
                                if (sourceCounts.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        "Found via: " + sourceCounts.entries.joinToString(", ") { "${it.key} ${it.value}" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        softWrap = true
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    IdentityEnrichmentSection(
                        uiState = uiState,
                        onOpenUrl = { openUrl(context, it) }
                    )

                    val usernameLinks = buildList {
                        uiState.liveHits.filter { it.isAdult }.forEach { add("${it.site} (${it.source})" to it.profileUrl) }
                        uiState.enrichedProfiles.forEach { add("Dossier: ${it.platform} (@${it.handle})" to it.profileUrl) }
                        uiState.liveHits.filterNot { it.isAdult }.forEach { add("${it.site} (${it.source})" to it.profileUrl) }
                        uiState.identityEnrichment?.keybaseProofs?.forEach {
                            if (it.proofUrl.startsWith("http")) add("Keybase ${it.service}: ${it.handle}" to it.proofUrl)
                        }
                        uiState.identityEnrichment?.waybackSnapshots?.forEach { wb ->
                            wb.latestArchiveUrl?.let { url -> add("Wayback Archive: ${wb.targetUrl}" to url) }
                        }
                        uiState.openWebReport?.results?.forEach { add("Web Mention (${it.source}): ${it.title}" to it.url) }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    NumberedLinksHubCard(
                        title = "Matched Profile Links ($target)",
                        links = usernameLinks,
                        onExportPdf = {
                            OsintPdfExporter.exportReport(
                                context = context,
                                title = "Username OSINT Report",
                                target = target,
                                sections = buildList {
                                    if (uiState.enrichedProfiles.isNotEmpty()) {
                                        add(
                                            PdfSection(
                                                "Deep Profile Dossiers (${uiState.enrichedProfiles.size})",
                                                uiState.enrichedProfiles.map { c ->
                                                    "${c.platform} (@${c.handle}): ${listOfNotNull(c.displayName, c.location, c.statsSummary, c.bio).joinToString(" • ")} (${c.profileUrl})"
                                                }
                                            )
                                        )
                                    }
                                    add(
                                        PdfSection(
                                            "Confirmed Accounts (${uiState.liveHits.size})",
                                            uiState.liveHits.mapIndexed { i, hit ->
                                                "${i + 1}. ${hit.site} [${hit.category}] - ${hit.profileUrl} (${hit.evidence})"
                                            }
                                        )
                                    )
                                    add(
                                        PdfSection(
                                            "Keybase & OpenPGP Proofs",
                                            buildList {
                                                uiState.identityEnrichment?.keybaseProofs?.forEach {
                                                    add("Keybase ${it.service}: ${it.handle} (${it.proofUrl})")
                                                }
                                                uiState.identityEnrichment?.pgpRecords?.forEach {
                                                    add("PGP Key ${it.keyId}: ${it.uids.joinToString(", ")}")
                                                }
                                            }
                                        )
                                    )
                                    add(
                                        PdfSection(
                                            "Wayback Machine Snapshots",
                                            uiState.identityEnrichment?.waybackSnapshots?.map {
                                                "${it.targetUrl}: ${it.snapshotCount} captures (${it.firstSeen}..${it.lastSeen}) -> ${it.latestArchiveUrl}"
                                            }.orEmpty()
                                        )
                                    )
                                }
                            )
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    DorkLauncherCard(
                        title = "Tookie-OSINT (brib.py) & IntelBase Launchers",
                        subtitle = "Broad alias footprinting across paste sites, forums & IntelBase",
                        dorks = OsintTools.getTookieBribDorks(target) + OsintTools.getIntelBaseDork(target)
                    )
                }

                1 -> {
                    val emailLoading = uiState.isRegistrationScanning || uiState.isBreachScanning ||
                        uiState.isEnrichingIdentity || uiState.isAttributionScanning || uiState.isGoogleMetadataScanning

                    val effectiveGoogle = uiState.googleMetadata ?: uiState.attributionReport?.googleMetadata
                    val resolvedFirstSeen = effectiveGoogle?.firstSeen ?: uiState.attributionReport?.firstSeen
                    val resolvedLastSeen = effectiveGoogle?.lastUpdated ?: uiState.attributionReport?.lastSeen

                    val mergedCommentReport = remember(uiState.googleCommentReport, uiState.googleMetadata, uiState.attributionReport) {
                        val base = uiState.googleCommentReport
                        val gMeta = uiState.googleMetadata ?: uiState.attributionReport?.googleMetadata
                        val mapReviewHits = gMeta?.reviews.orEmpty().map { rev ->
                            com.example.phone_number_lookup.CommentHit(
                                platform = "Google Maps Review",
                                title = "${rev.title} (${rev.ratingLabel})",
                                commentSnippet = rev.commentText.ifBlank { "Reviewed ${rev.title} at ${rev.address}" },
                                url = rev.reviewUrl.ifBlank { gMeta?.profileUrl.orEmpty() },
                                authorMatch = target,
                                date = rev.dateLabel.ifBlank { rev.timestampIso },
                                sourceEngine = "Google Maps Contributor"
                            )
                        }
                        if (base != null) {
                            base.copy(comments = (mapReviewHits + base.comments).distinctBy { "${it.title}|${it.url}" })
                        } else if (mapReviewHits.isNotEmpty()) {
                            com.example.phone_number_lookup.GoogleCommentReport(
                                email = target,
                                handle = target.substringBefore('@'),
                                comments = mapReviewHits,
                                googleDirectStatus = "Recovered ${mapReviewHits.size} Google Maps review(s)"
                            )
                        } else null
                    }

                    // 1. Primary IntelBase Dashboard (Top of screen, full IntelBase layout)
                    EmailIntelDashboard(
                        target = target,
                        attribution = uiState.attributionReport,
                        registrations = uiState.registeredSites,
                        handleHits = uiState.liveHits,
                        breachReport = uiState.breachReport,
                        isLoading = emailLoading,
                        onOpenUrl = { openUrl(context, it) },
                        unifiedReport = uiState.unifiedEmailReport,
                        googleMetadata = effectiveGoogle,
                        enrichedProfiles = uiState.enrichedProfiles,
                        firstSeen = resolvedFirstSeen,
                        lastSeen = resolvedLastSeen,
                        googleCommentReport = mergedCommentReport,
                        isCommentScanning = uiState.isCommentScanning
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    UnifiedEvidenceCard(
                        report = UnifiedEvidenceBuilder.email(
                            target = target,
                            startedAt = uiState.scanStartedAt,
                            registrations = uiState.registeredSites,
                            registrationChecked = uiState.registrationChecked,
                            registrationTotal = uiState.registrationSitesTotal,
                            registrationIssues = uiState.registrationIssues,
                            registrationDiscarded = uiState.registrationDiscarded,
                            isRegistrationScanning = uiState.isRegistrationScanning,
                            registrationFailed = uiState.registrationFailed,
                            breach = uiState.breachReport,
                            isBreachScanning = uiState.isBreachScanning,
                            domain = uiState.domainReport,
                            isDomainScanning = uiState.isDomainScanning,
                            attribution = uiState.attributionReport,
                            isAttributionScanning = uiState.isAttributionScanning,
                            handleHits = uiState.liveHits,
                            handleSitesChecked = uiState.liveSitesChecked,
                            isHandleScanning = uiState.isLiveScanning,
                            identity = uiState.identityEnrichment,
                            isIdentityScanning = uiState.isEnrichingIdentity,
                        ),
                        onOpenUrl = { openUrl(context, it) },
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    if (uiState.enrichedProfiles.isNotEmpty()) {
                        EnrichedProfilesSection(
                            profiles = uiState.enrichedProfiles,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    if (uiState.openWebReport != null) {
                        OpenWebMentionsSection(
                            report = uiState.openWebReport,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    uiState.domainReport?.let { domain ->
                        val breachCount = uiState.breachReport?.breachNames?.size ?: 0
                        val regCount = uiState.registeredSites.size
                        val handleHitsCount = uiState.liveHits.size
                        val proofCount = (uiState.identityEnrichment?.keybaseProofs?.size ?: 0) +
                            (uiState.identityEnrichment?.pgpRecords?.size ?: 0)

                        OsintToolSectionCard(
                            toolTitle = "Digital Footprint Intelligence Summary",
                            subtitle = "Aggregated identity metrics and exposure overview for $target",
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            ResultRow("Domain accepts mail", if (domain.acceptsMail == true) "Yes — MX records found" else "Unverified")
                            ResultRow("Mail Provider (MX)", domain.mxProvider ?: "Standard MX Gateway")
                            ResultRow("Reported Registrations", "$regCount platform(s) reported via signup flow")
                            ResultRow("Handle Cross-Matches", "$handleHitsCount profile(s) found via username reuse")
                            ResultRow("Breach & Infostealer Logs", "$breachCount exposure record(s)")
                            ResultRow("Verified Cryptographic Proofs", "$proofCount Keybase/PGP proof(s)")
                            ResultRow("Domain Quality Score", "${domain.qualityScore ?: 50} / 100")

                            if (domain.disposable) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    "⚠️ Warning: This email address is hosted on a disposable/burner domain blocklist.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold,
                                    softWrap = true
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    if (uiState.isGoogleMetadataScanning) {
                        OsintToolSectionCard(
                            toolTitle = "Google Account Status",
                            subtitle = "Evaluating public Google account indicators for $target",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("Evaluating account status...", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    uiState.googleMetadata?.let { meta ->
                        OsintToolSectionCard(
                            toolTitle = "Google Account Status",
                            subtitle = "Public status check for $target",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            ResultRow("Google Account Status", meta.accountStatus)
                            meta.fullName?.let { ResultRow("Full Name", it) }
                            meta.gaiaId?.let { ResultRow("Gaia ID", it) }
                            if (meta.activeServices.isNotEmpty()) {
                                ResultRow("Active Google Services", meta.activeServices.joinToString(", "))
                            }
                            if (meta.mappedLocations.isNotEmpty()) {
                                ResultRow("Mapped Locations", meta.mappedLocations.joinToString("\n"))
                            }
                            meta.playGamesSummary?.let {
                                ResultRow("Google Play Games", it)
                            }

                            if (meta.reviews.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Recent Google Maps Reviews",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                meta.reviews.forEach { rev ->
                                    val dateSuffix = if (rev.dateLabel.isNotBlank()) " • ${rev.dateLabel}" else ""
                                    Text(
                                        text = "• ${rev.title} (${rev.ratingLabel}$dateSuffix) - ${rev.address}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (rev.commentText.isNotBlank()) FontWeight.SemiBold else FontWeight.Normal,
                                        softWrap = true,
                                        modifier = Modifier.padding(vertical = 1.dp)
                                    )
                                    if (rev.commentText.isNotBlank()) {
                                        Text(
                                            text = "  \"${rev.commentText}\"",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            softWrap = true,
                                            modifier = Modifier.padding(start = 12.dp, bottom = 3.dp)
                                        )
                                    }
                                }
                            }

                            meta.profileUrl?.let { url ->
                                Spacer(modifier = Modifier.height(6.dp))
                                TextButton(onClick = { openUrl(context, url) }) {
                                    Text("Open Google Maps Contributor Profile ↗")
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    uiState.attributionReport?.let { attr ->
                        OsintToolSectionCard(
                            toolTitle = "Summary & Attribution ($target)",
                            subtitle = buildString {
                                append("Cross-platform identity attribution")
                                attr.firstSeen?.let { append(" • First seen: $it") }
                                attr.lastSeen?.let { append(" • Last seen: $it") }
                            },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            val confirmedRegistered = uiState.registeredSites.filter { it.verificationStatus == "Registered response" }
                            val allNames = attr.namesFound
                            val allUsernames = buildList {
                                addAll(attr.usernamesFound)
                                uiState.liveHits.forEach { hit ->
                                    add(AttributedValue(hit.queriedName.ifBlank { target.substringBefore('@') }, hit.site))
                                }
                            }.distinctBy { "${it.value.lowercase()}|${it.source.lowercase()}" }

                            val combinedLinks = buildList {
                                addAll(attr.profileLinks)
                                uiState.liveHits.forEach { hit ->
                                    add(
                                        AttributedProfileLink(
                                            handle = hit.queriedName.ifBlank { target.substringBefore('@') },
                                            platform = hit.site,
                                            url = hit.profileUrl
                                        )
                                    )
                                }
                            }.distinctBy { it.url.lowercase() }

                            val hasAnyAttributionData = confirmedRegistered.isNotEmpty() ||
                                allNames.isNotEmpty() ||
                                allUsernames.isNotEmpty() ||
                                attr.phonesFound.isNotEmpty() ||
                                attr.locationsFound.isNotEmpty() ||
                                combinedLinks.isNotEmpty() ||
                                attr.timeline.isNotEmpty() ||
                                attr.stealerProfile != null

                            if (!hasAnyAttributionData) {
                                Notice(
                                    "No public identity attribution records, social handles, or verified account registrations were found for $target.",
                                    tone = Tone.NEUTRAL
                                )
                            } else {
                                if (confirmedRegistered.isNotEmpty()) {
                                    SubHeading("Confirmed Accounts & Services")
                                    confirmedRegistered.forEach { reg ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "• ${reg.site} (${reg.category.replaceFirstChar { it.uppercase() }})",
                                                style = MaterialTheme.typography.bodySmall,
                                                softWrap = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (reg.profileUrl.isNotBlank() && reg.profileUrl.startsWith("http")) {
                                                TextButton(onClick = { openUrl(context, reg.profileUrl) }) {
                                                    Text("Open ↗")
                                                }
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                if (allNames.isNotEmpty()) {
                                    SubHeading("Names found")
                                    allNames.forEach { n ->
                                        Text(
                                            text = "• ${n.value} (${n.source})",
                                            style = MaterialTheme.typography.bodySmall,
                                            softWrap = true
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                if (allUsernames.isNotEmpty()) {
                                    SubHeading("Usernames")
                                    allUsernames.forEach { u ->
                                        Text(
                                            text = "• ${u.value} (${u.source})",
                                            style = MaterialTheme.typography.bodySmall,
                                            softWrap = true
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                if (attr.phonesFound.isNotEmpty()) {
                                    SubHeading("Phone numbers")
                                    attr.phonesFound.forEach { p ->
                                        Text(
                                            text = "• ${p.value} (${p.source})",
                                            style = MaterialTheme.typography.bodySmall,
                                            softWrap = true
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                if (attr.locationsFound.isNotEmpty()) {
                                    SubHeading("Locations")
                                    attr.locationsFound.forEach { loc ->
                                        Text(
                                            text = "• ${loc.value} (${loc.source})",
                                            style = MaterialTheme.typography.bodySmall,
                                            softWrap = true
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                if (combinedLinks.isNotEmpty()) {
                                    SubHeading("Profile links")
                                    combinedLinks.forEach { link ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "• ${link.handle} (${link.platform})",
                                                style = MaterialTheme.typography.bodySmall,
                                                softWrap = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(onClick = { openUrl(context, link.url) }) {
                                                Text("Open ↗")
                                            }
                                        }
                                    }
                                }

                                if (attr.timeline.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    SubHeading("Activity timeline")
                                    attr.timeline.forEach { ev ->
                                        Text(
                                            text = "• ${ev.date} — ${ev.label} · ${ev.source}",
                                            style = MaterialTheme.typography.bodySmall,
                                            softWrap = true
                                        )
                                    }
                                }

                                attr.stealerProfile?.let { sp ->
                                    SubHeading("Infostealer profile · HudsonRock")
                                    val usersLabel = sp.allUsernames.ifEmpty { listOfNotNull(sp.computerUsername) }.joinToString(", ")
                                    val ipsLabel = sp.allMaskedIps.ifEmpty { listOfNotNull(sp.maskedIp) }.joinToString(", ")
                                    val datesLabel = sp.allDates.ifEmpty { listOfNotNull(sp.dateCompromised) }.joinToString(", ")
                                    if (usersLabel.isNotBlank()) ResultRow("Username / Host", usersLabel)
                                    if (ipsLabel.isNotBlank()) ResultRow("IP Address(es)", ipsLabel)
                                    sp.operatingSystem?.let { ResultRow("Operating System", it) }
                                    if (datesLabel.isNotBlank()) ResultRow("Compromise Date(s)", datesLabel)
                                    if (sp.antiviruses.isNotEmpty()) ResultRow("Antivirus", sp.antiviruses.joinToString(", "))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    OsintToolSectionCard(
                        toolTitle = "Accounts Registered ($target)",
                        subtitle = "Signup endpoints queried directly for this address",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        when {
                            uiState.isRegistrationScanning && uiState.registrationSitesTotal > 0 -> ScanProgressBar(
                                done = uiState.registrationChecked,
                                total = uiState.registrationSitesTotal,
                                label = if (uiState.registrationChecked >= uiState.registrationSitesTotal) {
                                    "Endpoints done · finishing Python checks"
                                } else {
                                    "Checking signup endpoints"
                                },
                                detail = "${uiState.registrationChecked} of ${uiState.registrationSitesTotal} checks finished.",
                                startedAt = uiState.scanStartedAt,
                                finishingCapMs = PythonOsintBridge.HOLEHE_PYTHON_TIMEOUT_MS,
                                finishingExtraMs = PythonOsintBridge.HOLEHE_TAIL_EXTRA_MS,
                            )
                            uiState.isRegistrationScanning -> LoadingRow("Checking signup endpoints…")
                            uiState.registrationFailed -> Notice(
                                uiState.registrationNotice ?: "The account check could not run. Try again.",
                                tone = Tone.DANGER,
                            )
                            uiState.registeredSites.isEmpty() -> Notice(
                                "No service reported an existing account for this address.",
                                tone = Tone.NEUTRAL,
                            )
                            else -> {
                                Text(
                                    "${countLabel(uiState.registeredSites.count { it.verificationStatus == "Registered response" }, "reported registration", "reported registrations")} · ${countLabel(uiState.registeredSites.size, "result", "results")}",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium,
                                    softWrap = true,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                                uiState.registeredSites.forEach { hit ->
                                    OsintResultCard(
                                        site = hit.site,
                                        source = hit.source,
                                        verificationStatus = hit.verificationStatus,
                                        confidence = hit.confidence,
                                        evidence = hit.evidence,
                                        isRechecking = uiState.recheckingSite == hit.site,
                                        onClick = { openUrl(context, hit.profileUrl) },
                                        onRecheck = { viewModel.recheckEmail(hit.site) },
                                        modifier = Modifier.padding(vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        if (!uiState.isRegistrationScanning && !uiState.registrationFailed && uiState.registrationNotice != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                uiState.registrationNotice!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                softWrap = true
                            )
                        }
                        if (uiState.registrationDiscarded > 0 && !uiState.isRegistrationScanning) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "${countLabel(uiState.registrationDiscarded, "site", "sites")} also said an account exists for a made-up address, so they were ignored as unreliable.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                softWrap = true
                            )
                        }
                        IssuesSection(
                            issues = uiState.registrationIssues,
                            isRetrying = uiState.isRetryingRegistrationIssues,
                            onRetry = viewModel::retryEmailIssues,
                            onOpen = { url -> openUrl(context, url) },
                            username = uiState.activeTarget ?: uiState.targetInput
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    OsintToolSectionCard(
                        toolTitle = "Email Domain Intelligence",
                        subtitle = "DNS, mail authentication and a local reputation check",
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        when {
                            uiState.isDomainScanning -> LoadingRow("Checking MX, SPF, DMARC & Gravatar records…")
                            uiState.domainReport?.error != null -> Notice(
                                uiState.domainReport!!.error!!,
                                tone = Tone.DANGER,
                            )
                            uiState.domainReport != null -> {
                                val domain = uiState.domainReport!!
                                ResultRow("Domain", domain.domain)
                                ResultRow("Accepts mail", domain.acceptsMail?.toString() ?: "Unknown")
                                ResultRow("MX provider", domain.mxProvider ?: "Not returned")
                                ResultRow("SPF", domain.spf?.toString() ?: "Unknown")
                                ResultRow("DMARC", domain.dmarc?.toString() ?: "Unknown")
                                ResultRow(
                                    "DKIM",
                                    when {
                                        domain.dkimSelectors.isNotEmpty() -> domain.dkimSelectors.joinToString(", ")
                                        domain.dkimChecked -> "None found in common selectors"
                                        else -> "Unknown"
                                    }
                                )
                                ResultRow(
                                    "MTA-STS",
                                    when (domain.mtaSts) {
                                        true -> "Yes" + (domain.mtaStsMode?.let { " (mode: $it)" } ?: "")
                                        false -> "No"
                                        null -> "Unknown"
                                    }
                                )
                                ResultRow(
                                    "CAA",
                                    when {
                                        domain.caaRecords.isNotEmpty() -> domain.caaRecords.joinToString("; ").take(160)
                                        domain.caaChecked -> "None"
                                        else -> "Unknown"
                                    }
                                )
                                ResultRow(
                                    "DNSSEC",
                                    when (domain.dnssec) {
                                        true -> "Yes (DS/DNSKEY found)"
                                        false -> "No DS/DNSKEY found"
                                        null -> "Unknown"
                                    }
                                )
                                ResultRow("Free provider", domain.freeProvider.toString())
                                ResultRow("Disposable-like", domain.disposable.toString())
                                ResultRow("Role mailbox", domain.roleAddress.toString())
                                if (domain.disifyChecked) {
                                    SubHeading("Disify email validation")
                                    ResultRow("Disposable", domain.disifyDisposable?.toString() ?: "Unknown")
                                    ResultRow("DNS valid", domain.disifyDns?.toString() ?: "Unknown")
                                    ResultRow("Role address", domain.disifyRole?.toString() ?: "Unknown")
                                    ResultRow("Free provider", domain.disifyFree?.toString() ?: "Unknown")
                                    ResultRow("Disify confidence", domain.disifyConfidence?.let { "$it%" } ?: "Unknown")
                                    if (domain.disifySignals.isNotEmpty()) {
                                        ResultRow("Disify signals", domain.disifySignals.joinToString(", "))
                                    }
                                }
                                if (domain.kickboxDisposable != null || domain.debounceDisposable != null) {
                                    SubHeading("Extra disposable checks (keyless)")
                                    domain.kickboxDisposable?.let { ResultRow("Kickbox Open", if (it) "Disposable" else "Not disposable") }
                                    domain.debounceDisposable?.let { ResultRow("DeBounce", if (it) "Disposable" else "Not disposable") }
                                }
                                domain.qualityScore?.let { ResultRow("Local quality assessment", "$it / 100") }
                                if (domain.reasons.isNotEmpty()) {
                                    SubHeading("Why")
                                    domain.reasons.forEach { reason ->
                                        Text(
                                            "• $reason",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            softWrap = true,
                                            modifier = Modifier.padding(vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    OsintToolSectionCard(
                        toolTitle = "Live Breach & Infostealer Check ($target)",
                        subtitle = "Real breach lookup via XposedOrNot, LeakCheck, HudsonRock & COMB",
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ) {
                        val report = uiState.breachReport
                        when {
                            uiState.isBreachScanning -> Row(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("Checking breach & infostealer databases...", style = MaterialTheme.typography.bodyMedium)
                            }
                            report == null -> Text(
                                "Run a scan to check this email against known data breaches.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            report.error != null -> Text(report.error, style = MaterialTheme.typography.bodyMedium, softWrap = true)
                            report.breached -> {
                                Text(
                                    "Exposed in ${report.breachNames.size} record(s)" +
                                        if (report.leakedCredentials.isNotEmpty()) " • ${report.leakedCredentials.size} leaked credential(s)" else ":",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                                if (report.leakedCredentials.isNotEmpty() || report.passwordMetrics.hasMetrics) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    com.example.phone_number_lookup.ui.components.LeakedCredentialsSubsection(
                                        credentials = report.leakedCredentials,
                                        passwordMetrics = report.passwordMetrics,
                                        onCopy = { label, text ->
                                            com.example.phone_number_lookup.ui.components.copyToClipboard(context, label, text)
                                        }
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                report.breachNames.forEach { name ->
                                    Text(
                                        text = "• $name",
                                        style = MaterialTheme.typography.bodySmall,
                                        softWrap = true,
                                        modifier = Modifier.padding(vertical = 1.dp)
                                    )
                                }
                                report.orelys?.takeIf { it.breaches.isNotEmpty() }?.let { orelys ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    SubHeading("Orelys breach details (${orelys.count} found)")
                                    orelys.breaches.take(12).forEach { b ->
                                        Text(
                                            text = "• ${b.name}" + (b.breachDate?.let { " ($it)" } ?: ""),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            softWrap = true
                                        )
                                        if (b.dataTypes.isNotEmpty()) {
                                            Text(
                                                text = "  Data types: ${b.dataTypes.joinToString(", ")}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                softWrap = true
                                            )
                                        }
                                    }
                                    if (orelys.hidden > 0) {
                                        Text(
                                            text = "+ ${orelys.hidden} more breach record(s) not shown",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                SubHeading("Evidence timeline")
                                Text(
                                    "${evidenceDateFormatter.format(Date(report.checkedAt))} — XposedOrNot, LeakCheck, HudsonRock, COMB & Pastebin lookup completed",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    softWrap = true
                                )
                            }
                            else -> Text(
                                "No breaches or infostealer logs found in XposedOrNot or HudsonRock.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    IdentityEnrichmentSection(
                        uiState = uiState,
                        onOpenUrl = { openUrl(context, it) }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    OsintToolSectionCard(
                        toolTitle = "Handle Footprint",
                        subtitle = "The part before the @ scanned as a username across every site database",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        val handle = EmailRegistrationScanner.localPart(target)
                        when {
                            handle == null -> Text("Could not derive a handle from this address.", style = MaterialTheme.typography.bodyMedium)
                            uiState.isLiveScanning -> LoadingRow("Scanning sites for \"$handle\"…")
                            uiState.liveHits.isEmpty() -> Notice(
                                "No public profile matched the handle \"$handle\". Scanned ${uiState.liveSitesChecked} sites.",
                                tone = Tone.NEUTRAL,
                            )
                            else -> {
                                val cleanHandleHits = uiState.liveHits.filterNot {
                                    OsintDatasets.isBlockedOrDeadSite(it.site, it.profileUrl)
                                }
                                Text(
                                    "${countLabel(cleanHandleHits.size, "profile", "profiles")} found for \"$handle\"",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                                uiState.correlationHints.forEach { hint ->
                                    Text(
                                        "• $hint",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        softWrap = true,
                                        modifier = Modifier.padding(vertical = 2.dp)
                                    )
                                }
                                cleanHandleHits.forEach { hit ->
                                    val cleanSiteLabel = hit.site
                                        .removePrefix("https://")
                                        .removePrefix("http://")
                                        .removePrefix("www.")
                                        .substringBefore('/')
                                        .ifBlank { hit.site }

                                    Surface(
                                        onClick = { openUrl(context, hit.profileUrl) },
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = cleanSiteLabel,
                                                style = MaterialTheme.typography.titleSmall,
                                                softWrap = true,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.width(Space.sm))
                                            Pill(hit.source, tone = Tone.INFO)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val emailLinks = buildList {
                        uiState.googleCommentReport?.comments?.forEach { hit ->
                            add("Comment (${hit.platform}): ${hit.title}" to hit.url)
                        }
                        uiState.enrichedProfiles.forEach { add("Dossier: ${it.platform} (@${it.handle})" to it.profileUrl) }
                        uiState.registeredSites.forEach { add("Registered: ${it.site}" to it.profileUrl) }
                        uiState.liveHits.forEach { add("Handle Match: ${it.site}" to it.profileUrl) }
                        uiState.openWebReport?.results?.forEach { add("Web Mention (${it.source}): ${it.title}" to it.url) }
                        OsintTools.getBlackbirdEmailScan(target).forEach { add(it.title to it.url) }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    NumberedLinksHubCard(
                        title = "Email & Handle Links Queue ($target)",
                        links = emailLinks,
                        onExportPdf = {
                            OsintPdfExporter.exportReport(
                                context = context,
                                title = "Email OSINT Report",
                                target = target,
                                sections = buildList {
                                    val allPdfPhones = (
                                        uiState.attributionReport?.phonesFound.orEmpty() +
                                            uiState.breachReport?.extractedPhones.orEmpty()
                                        ).distinctBy { it.value.lowercase() }
                                    val allPdfAddresses = (
                                        uiState.breachReport?.extractedAddresses.orEmpty() +
                                            uiState.attributionReport?.locationsFound.orEmpty()
                                        ).distinctBy { it.value.lowercase() }
                                    uiState.attributionReport?.let { attr ->
                                        add(
                                            PdfSection(
                                                heading = "Attributed Names, Usernames, Phones & Addresses",
                                                lines = attr.namesFound.map { "Name (${it.source}): ${it.value}" } +
                                                    attr.usernamesFound.map { "Username (${it.source}): ${it.value}" } +
                                                    allPdfPhones.map { "Phone (${it.source}): ${it.value}" } +
                                                    allPdfAddresses.map { "Address / Location (${it.source}): ${it.value}" }
                                            )
                                        )
                                    }
                                    if (uiState.enrichedProfiles.isNotEmpty()) {
                                        add(
                                            PdfSection(
                                                heading = "Deep Profile Dossiers (${uiState.enrichedProfiles.size})",
                                                lines = uiState.enrichedProfiles.map { c ->
                                                    "${c.platform} (@${c.handle}): ${listOfNotNull(c.displayName, c.location, c.statsSummary, c.bio).joinToString(" • ")} (${c.profileUrl})"
                                                }
                                            )
                                        )
                                    }
                                    uiState.googleCommentReport?.let { commentRep ->
                                        if (commentRep.comments.isNotEmpty()) {
                                            add(
                                                PdfSection(
                                                    heading = "Scraped Google & Public Web Comments (${commentRep.comments.size})",
                                                    lines = commentRep.comments.flatMap { c ->
                                                        listOf(
                                                            "[${c.platform}] ${c.title} (Matched: ${c.authorMatch}${c.date?.let { " • $it" }.orEmpty()})",
                                                            "  Comment: ${c.commentSnippet}",
                                                            "  URL: ${c.url}"
                                                        )
                                                    }
                                                )
                                            )
                                        }
                                    }
                                    add(
                                        PdfSection(
                                            "Registered Accounts (${uiState.registeredSites.size})",
                                            uiState.registeredSites.mapIndexed { i, hit ->
                                                "${i + 1}. ${hit.site} (${hit.source}) - ${hit.profileUrl}"
                                            }
                                        )
                                    )
                                    add(
                                        PdfSection(
                                            "Breach & Infostealer Exposure",
                                            buildList {
                                                val br = uiState.breachReport
                                                if (br == null) {
                                                    add("Not checked")
                                                } else {
                                                    if (br.passwordMetrics.summaryLabels().isNotEmpty()) {
                                                        add("Password Storage Metrics: ${br.passwordMetrics.summaryLabels().joinToString(", ")}")
                                                    }
                                                    br.leakedCredentials.forEach { cred ->
                                                        add("Leaked Credential (${cred.source} • ${cred.format}): ${cred.email}:${cred.password}")
                                                    }
                                                    if (br.breachNames.isEmpty() && br.leakedCredentials.isEmpty()) {
                                                        add("No breaches reported")
                                                    } else {
                                                        addAll(br.breachNames)
                                                    }
                                                }
                                            }
                                        )
                                    )
                                    add(
                                        PdfSection(
                                            "Domain & Mail Gateway Intelligence",
                                            uiState.domainReport?.reasons.orEmpty()
                                        )
                                    )
                                    add(
                                        PdfSection(
                                            "Handle Profile Matches (${uiState.liveHits.size})",
                                            uiState.liveHits.map { "${it.site}: ${it.profileUrl}" }
                                        )
                                    )
                                }
                            )
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    DorkLauncherCard(
                        title = "Blackbird, Epieos & IntelBase Email Tools",
                        subtitle = "External breach dorks, Epieos reverse lookup & IntelBase portal",
                        dorks = OsintTools.getBlackbirdEmailScan(target)
                    )
                }

                else -> {
                    val net = uiState.networkOsintReport
                    UnifiedEvidenceCard(
                        report = UnifiedEvidenceBuilder.domain(
                            target = target,
                            startedAt = uiState.scanStartedAt,
                            report = net,
                            isScanning = uiState.isNetworkScanning,
                        ),
                        onOpenUrl = { openUrl(context, it) },
                    )
                    Spacer(Modifier.height(16.dp))
                    OsintToolSectionCard(
                        toolTitle = "Domain & Network Recon ($target)",
                        subtitle = "DNS, ownership records, subdomains and exposed services",
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        when {
                            uiState.isNetworkScanning && uiState.networkScanTotal > 0 -> ScanProgressBar(
                                done = uiState.networkScanDone,
                                total = uiState.networkScanTotal,
                                label = if (uiState.networkScanDone >= uiState.networkScanTotal) {
                                    "Checks done · finishing report"
                                } else {
                                    "Querying DNS, RDAP, certificate logs, registries & website checks"
                                },
                                detail = "${uiState.networkScanDone} of ${uiState.networkScanTotal} checks answered.",
                                startedAt = uiState.scanStartedAt,
                            )
                            uiState.isNetworkScanning -> Row(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("Querying DNS, RDAP, certificate logs, registries & website checks...", style = MaterialTheme.typography.bodyMedium)
                            }
                            net?.error != null -> Text(
                                net.error,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                softWrap = true
                            )
                            net != null -> {
                                ResultRow("Domain", net.domain)
                                if (net.aRecords.isNotEmpty()) ResultRow("IPv4 (A)", net.aRecords.joinToString(", "))
                                if (net.aaaaRecords.isNotEmpty()) ResultRow("IPv6 (AAAA)", net.aaaaRecords.joinToString(", "))
                                if (net.mxRecords.isNotEmpty()) ResultRow("MX Records", net.mxRecords.joinToString(", "))
                                if (net.nsRecords.isNotEmpty()) ResultRow("Nameservers", net.nsRecords.joinToString(", "))

                                net.emailSecurity?.let { sec ->
                                    SubHeading("Email DNS security")
                                    ResultRow(
                                        "DKIM",
                                        when {
                                            sec.dkimSelectors.isNotEmpty() -> sec.dkimSelectors.joinToString(", ")
                                            sec.dkimChecked -> "None found in common selectors"
                                            else -> "Unknown"
                                        }
                                    )
                                    ResultRow(
                                        "MTA-STS",
                                        when (sec.mtaSts) {
                                            true -> "Yes" + (sec.mtaStsMode?.let { " (mode: $it)" } ?: "")
                                            false -> "No"
                                            null -> "Unknown"
                                        }
                                    )
                                    ResultRow(
                                        "CAA",
                                        when {
                                            sec.caaRecords.isNotEmpty() -> sec.caaRecords.joinToString("; ").take(160)
                                            sec.caaChecked -> "None"
                                            else -> "Unknown"
                                        }
                                    )
                                    ResultRow(
                                        "DNSSEC",
                                        when (sec.dnssec) {
                                            true -> "Yes (DS/DNSKEY found)"
                                            false -> "No DS/DNSKEY found"
                                            null -> "Unknown"
                                        }
                                    )
                                }

                                net.ipInfo?.let { info ->
                                    SubHeading("IP intelligence · ${info.ip}")
                                    if (info.reverseDns.isNotEmpty()) {
                                        ResultRow("Reverse DNS", info.reverseDns.joinToString(", "))
                                    }
                                    val place = info.placeLabel()
                                    if (place.isNotBlank()) ResultRow("Hosting Location", place)
                                    info.org?.let { ResultRow("Organisation", it) }
                                    info.isp?.takeIf { it != info.org }?.let { ResultRow("ISP", it) }
                                    info.asn?.let { ResultRow("ASN", it) }
                                }

                                net.ipRdap?.let { owner ->
                                    SubHeading("IP RDAP · network owner · ${owner.ip}")
                                    owner.name?.let { ResultRow("Network name", it) }
                                    owner.handle?.let { ResultRow("Handle", it) }
                                    if (owner.orgNames.isNotEmpty()) ResultRow("Organisation", owner.orgNames.joinToString(", "))
                                    owner.country?.let { ResultRow("Country", it) }
                                    if (owner.startAddress != null || owner.endAddress != null) {
                                        ResultRow("Address range", "${owner.startAddress ?: "?"} – ${owner.endAddress ?: "?"}")
                                    }
                                    owner.registered?.let { ResultRow("Registered", it) }
                                    owner.lastChanged?.let { ResultRow("Last changed", it) }
                                    if (owner.contactEmails.isNotEmpty()) ResultRow("Contact", owner.contactEmails.joinToString(", "))
                                    TextButton(onClick = { openUrl(context, owner.link ?: "https://rdap.org/ip/${owner.ip}") }) {
                                        Text("Open RDAP record ↗")
                                    }
                                }

                                net.greyNoise?.let { gn ->
                                    SubHeading("GreyNoise Community · ${gn.ip}")
                                    if (gn.hasData) {
                                        ResultRow("Noise", if (gn.noise) "Observed scanning the internet" else "Not observed")
                                        ResultRow("RIOT", if (gn.riot) "Common business service" else "No")
                                        gn.classification?.let { ResultRow("Classification", it) }
                                        gn.name?.let { ResultRow("Actor / service", it) }
                                        gn.lastSeen?.let { ResultRow("Last seen", it) }
                                        gn.link?.let { link ->
                                            TextButton(onClick = { openUrl(context, link) }) { Text("Open GreyNoise ↗") }
                                        }
                                    } else {
                                        ResultRow("Result", gn.message ?: "No GreyNoise record")
                                    }
                                }

                                net.hackerTarget?.let { ht ->
                                    if (ht.wasAttempted) {
                                        SubHeading("HackerTarget · keyless (about 20 calls a day)")
                                        if (ht.reverseIpHosts.isNotEmpty()) {
                                            ResultRow("Reverse IP hosts", ht.reverseIpHosts.take(10).joinToString(", "))
                                        }
                                        ht.reverseIpError?.let { ResultRow("Reverse IP", it) }
                                        if (ht.hostSearch.isNotEmpty()) {
                                            ResultRow("Host search", ht.hostSearch.take(10).joinToString(", ") { "${it.host} → ${it.ip}" })
                                        }
                                        ht.hostSearchError?.let { ResultRow("Host search", it) }
                                        if (!ht.hasData && ht.reverseIpError == null && ht.hostSearchError == null) {
                                            ResultRow("Result", "No hosts returned")
                                        }
                                    }
                                }

                                net.networkRegistry?.takeIf { it.hasData }?.let { reg ->
                                    SubHeading("Network registry · RIPEstat & PeeringDB")
                                    reg.asnNumber?.let { asn ->
                                        ResultRow("ASN", "AS$asn" + (reg.holder?.let { h -> " · $h" } ?: ""))
                                    }
                                    reg.prefix?.let { ResultRow("Announced prefix", it) }
                                    reg.peeringName?.let { name ->
                                        val extras = listOfNotNull(
                                            reg.peeringOrgId?.let { "org $it" },
                                            reg.peeringType,
                                            reg.peeringTraffic
                                        ).joinToString(" · ")
                                        ResultRow("PeeringDB network", name + (if (extras.isNotBlank()) " · $extras" else ""))
                                    }
                                    if (reg.peeringIxCount != null || reg.peeringFacCount != null) {
                                        ResultRow(
                                            "Peering footprint",
                                            listOfNotNull(
                                                reg.peeringIxCount?.let { "$it IX" },
                                                reg.peeringFacCount?.let { "$it facilities" }
                                            ).joinToString(" · ")
                                        )
                                    }
                                    reg.peeringPolicy?.let { ResultRow("Peering policy", it) }
                                    reg.peeringWebsite?.let { site ->
                                        TextButton(onClick = { openUrl(context, site) }) {
                                            Text("Open PeeringDB website ↗")
                                        }
                                    }
                                }

                                net.rdap?.let { rdap ->
                                    SubHeading("RDAP registration & ownership")
                                    rdap.registrar?.let { ResultRow("Registrar", it) }
                                    rdap.registeredDate?.let { ResultRow("Registered", it) }
                                    rdap.expirationDate?.let { ResultRow("Expires", it) }
                                    if (rdap.status.isNotEmpty()) ResultRow("Status", rdap.status.joinToString(", "))
                                }

                                net.shodanHost?.let { shodan ->
                                    SubHeading("Shodan InternetDB · ${shodan.ip}")
                                    ResultRow("Open Ports", if (shodan.ports.isNotEmpty()) shodan.ports.joinToString(", ") else "None reported")
                                    if (shodan.hostnames.isNotEmpty()) ResultRow("Hostnames", shodan.hostnames.joinToString(", "))
                                    if (shodan.tags.isNotEmpty()) ResultRow("Tags", shodan.tags.joinToString(", "))
                                    if (shodan.cpes.isNotEmpty()) ResultRow("Services (CPE)", shodan.cpes.take(6).joinToString(", "))
                                    if (shodan.vulns.isNotEmpty()) {
                                        ResultRow("Known CVEs", shodan.vulns.take(10).joinToString(", "))
                                    }
                                }

                                if (net.subdomains.isNotEmpty()) {
                                    SubHeading("Certificate transparency · ${net.subdomains.size} subdomains")
                                    net.subdomains.take(25).forEach { sub ->
                                        Text(
                                            sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            softWrap = true,
                                            modifier = Modifier.padding(vertical = 1.dp),
                                        )
                                    }
                                }

                                net.certSpotter?.takeIf { it.hasData }?.let { cs ->
                                    SubHeading("Cert Spotter certificates · ${cs.certs.size} certs, ${cs.subdomains.size} subdomains")
                                    val issuers = cs.certs.mapNotNull { it.issuer }.distinct()
                                    if (issuers.isNotEmpty()) ResultRow("Issuers", issuers.take(6).joinToString(", "))
                                    if (cs.subdomains.isNotEmpty()) ResultRow("Subdomains found", cs.subdomains.take(12).joinToString(", "))
                                    cs.certs.take(5).forEach { cert ->
                                        Text(
                                            "• " + cert.dnsNames.take(3).joinToString(", ") + " — " +
                                                (cert.issuer ?: "issuer unknown") +
                                                " (" + (cert.notBefore ?: "?") + " → " + (cert.notAfter ?: "?") + ")" +
                                                if (cert.revoked) " [revoked]" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            softWrap = true,
                                            modifier = Modifier.padding(vertical = 1.dp),
                                        )
                                    }
                                }

                                net.wayback?.let { wb ->
                                    SubHeading("Wayback machine")
                                    ResultRow("Snapshots", "${wb.snapshotCount}+ captures (${wb.firstSeen ?: "?"} to ${wb.lastSeen ?: "?"})")
                                    wb.latestArchiveUrl?.let { url ->
                                        TextButton(onClick = { openUrl(context, url) }) {
                                            Text("Open Latest Archive Snapshot ↗")
                                        }
                                    }
                                }

                                net.commonCrawl?.takeIf { it.hasData }?.let { cc ->
                                    SubHeading("Common Crawl · ${cc.indexId}")
                                    ResultRow("Indexed URLs", "${cc.captures.size} capture(s) in latest index")
                                    cc.captures.take(6).forEach { cap ->
                                        val stamp = if (cap.timestamp.length >= 12) {
                                            "${cap.timestamp.substring(0, 4)}-${cap.timestamp.substring(4, 6)}-${cap.timestamp.substring(6, 8)} " +
                                                "${cap.timestamp.substring(8, 10)}:${cap.timestamp.substring(10, 12)}"
                                        } else cap.timestamp
                                        Text(
                                            "• ${cap.url} ($stamp${cap.status?.let { ", HTTP $it" } ?: ""})",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            softWrap = true,
                                            modifier = Modifier.padding(vertical = 1.dp),
                                        )
                                    }
                                    TextButton(onClick = { openUrl(context, cc.indexUrl) }) {
                                        Text("Open Common Crawl index ↗")
                                    }
                                }

                                if (net.passiveDns.isNotEmpty()) {
                                    SubHeading("Passive DNS history · ${net.passiveDns.size} records")
                                    net.passiveDns.take(15).forEach { rec ->
                                        Text(
                                            "${rec.rrType} ${rec.query} → ${rec.answer}" +
                                                " (${rec.times}×" + (rec.lastSeen?.let { ", last $it" } ?: "") + ")",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            softWrap = true,
                                            modifier = Modifier.padding(vertical = 1.dp),
                                        )
                                    }
                                }
                                if (net.passiveDnsReverse.isNotEmpty()) {
                                    SubHeading("Reverse IP · domains sharing the address")
                                    net.passiveDnsReverse.take(10).forEach { rec ->
                                        Text(
                                            "${rec.query} → ${rec.answer} (${rec.times}×)",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            softWrap = true,
                                            modifier = Modifier.padding(vertical = 1.dp),
                                        )
                                    }
                                }

                                net.websiteChecks?.takeIf { it.hasData }?.let { web ->
                                    SubHeading("Website checks")
                                    if (web.httpStatus != null) ResultRow("HTTP status", web.httpStatus.toString())
                                    web.observatory?.let { obs ->
                                        ResultRow("MDN HTTP Observatory", "Grade ${obs.grade} (${obs.score}/100) · ${obs.testsPassed} passed, ${obs.testsFailed} failed")
                                        obs.detailsUrl?.let { url ->
                                            TextButton(onClick = { openUrl(context, url) }) { Text("Observatory report ↗") }
                                        }
                                    }
                                    web.sslLabs?.let { ssl ->
                                        ResultRow("SSL Labs TLS", ssl.status + (ssl.grade?.let { " · grade $it" } ?: "") + (ssl.issuer?.let { " · $it" } ?: ""))
                                    }
                                    if (web.headers.isNotEmpty()) {
                                        ResultRow("Headers", web.headers.entries.take(8).joinToString("\n") { "${it.key}: ${it.value}" })
                                    }
                                    web.robots?.takeIf { it.present }?.let { robots ->
                                        ResultRow("robots.txt", "${robots.disallowCount} disallow · ${robots.allowCount} allow" + if (robots.sitemaps.isNotEmpty()) " · sitemaps: ${robots.sitemaps.joinToString(", ")}" else "")
                                    }
                                    if (web.sitemapUrlCount > 0) {
                                        ResultRow("Sitemap", "${web.sitemapUrlCount} URL(s), e.g. ${web.sitemapSample.firstOrNull() ?: "—"}")
                                    }
                                    web.securityTxt?.takeIf { it.present }?.let { sec ->
                                        ResultRow("security.txt", sec.contacts.joinToString(", ").ifBlank { "Present" } + (sec.expires?.let { " (expires $it)" } ?: ""))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        Spacer(Modifier.height(320.dp))
    }
}

@Composable
private fun IdentityEnrichmentSection(
    uiState: UsernameAndEmailOsintUiState,
    onOpenUrl: (String) -> Unit
) {
    val context = LocalContext.current
    var licenseText by remember { mutableStateOf<String?>(null) }

    val enrichment = uiState.enrichment
    val (enrichmentBadge, enrichmentTone, enrichmentDetail) = when {
        uiState.isEnriching -> Triple(
            "Checking",
            Tone.INFO,
            "Querying Keybase cryptographic proofs, OpenPGP keyservers, and Wayback archives..."
        )
        enrichment != null && enrichment.hasAnyData -> {
            val count = enrichment.keybaseProofs.size + enrichment.pgpKeys.size + enrichment.waybackSnapshots.size +
                enrichment.avatarUrls.size + enrichment.hudsonRockHits.size +
                (if (enrichment.keybaseUsername != null) 1 else 0)
            Triple(
                "Results",
                Tone.ACCENT,
                "$count enrichment record(s) resolved across Keybase, OpenPGP, Internet Archive, unavatar and Hudson Rock."
            )
        }
        enrichment != null && enrichment.completedCleanly -> Triple(
            "No results",
            Tone.NEUTRAL,
            "Checked Keybase, OpenPGP keyservers, and Internet Archive; no matching records exist for this handle."
        )
        else -> Triple(
            "Unknown",
            Tone.WARNING,
            "Enrichment providers could not be reached due to a network timeout."
        )
    }

    OsintToolSectionCard(
        toolTitle = "Cryptographic Proofs, PGP, Photos & Archive History",
        subtitle = "Keybase proofs, public PGP keys, profile photos, stealer logs and archived captures",
        containerColor = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = enrichmentDetail,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
                softWrap = true
            )
            Spacer(modifier = Modifier.width(8.dp))
            Pill(text = enrichmentBadge, tone = enrichmentTone)
        }

        if (enrichment != null && enrichment.hasAnyData) {
            Spacer(modifier = Modifier.height(8.dp))
            enrichment.keybaseDisplayName?.let { ResultRow("Keybase Name", it) }
            enrichment.keybaseBio?.let { ResultRow("Keybase Bio", it) }
            if (enrichment.keybaseProofs.isNotEmpty()) {
                SubHeading("Verified Keybase accounts")
                enrichment.keybaseProofs.forEach { proof ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "• ${proof.service}: ${proof.handle}",
                            style = MaterialTheme.typography.bodySmall,
                            softWrap = true,
                            modifier = Modifier.weight(1f)
                        )
                        if (proof.proofUrl.startsWith("http")) {
                            TextButton(onClick = { onOpenUrl(proof.proofUrl) }) { Text("Open") }
                        }
                    }
                }
            }
            if (enrichment.avatarUrls.isNotEmpty()) {
                SubHeading("Profile photos (unavatar)")
                enrichment.avatarUrls.forEach { avatar ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = avatar.value,
                            contentDescription = "Profile photo",
                            modifier = Modifier.size(40.dp).clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = avatar.source,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            softWrap = true
                        )
                        TextButton(onClick = { onOpenUrl(avatar.value) }) { Text("Open") }
                    }
                }
            }
            if (enrichment.hudsonRockHits.isNotEmpty()) {
                SubHeading("Hudson Rock infostealer records")
                enrichment.hudsonRockHits.forEach { hit ->
                    val line = listOfNotNull(
                        hit.stealerFamily,
                        hit.dateCompromised,
                        hit.ip,
                        hit.computerName,
                        hit.operatingSystem,
                        if (hit.corporateServices > 0) "${hit.corporateServices} corporate credential(s)" else null
                    ).joinToString(" • ")
                    Text(
                        "• " + line.ifBlank { "Infostealer record" },
                        style = MaterialTheme.typography.bodySmall,
                        softWrap = true,
                        modifier = Modifier.padding(vertical = 1.dp)
                    )
                    if (hit.topPasswords.isNotEmpty()) {
                        Text(
                            "  Top passwords: ${hit.topPasswords.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            softWrap = true
                        )
                    }
                }
            }
            if (enrichment.pgpKeys.isNotEmpty()) {
                SubHeading("OpenPGP public key UIDs")
                enrichment.pgpKeys.forEach { pgp ->
                    Text(
                        "Key ${pgp.keyId}" + (pgp.createdDate?.let { " (created $it)" } ?: "") + " · ${pgp.source}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        softWrap = true
                    )
                    pgp.uids.forEach { uid ->
                        Text("• $uid", style = MaterialTheme.typography.bodySmall, softWrap = true)
                    }
                }
            }
            if (enrichment.waybackSnapshots.isNotEmpty()) {
                SubHeading("Wayback archived profiles")
                enrichment.waybackSnapshots.forEach { wb ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "• ${wb.targetUrl} (${wb.snapshotCount} captures, ${wb.firstSeen}..${wb.lastSeen})",
                            style = MaterialTheme.typography.bodySmall,
                            softWrap = true,
                            modifier = Modifier.weight(1f)
                        )
                        wb.latestArchiveUrl?.let { url ->
                            TextButton(onClick = { onOpenUrl(url) }) { Text("Archive") }
                        }
                    }
                }
            }
        }
        TextButton(onClick = {
            licenseText = context.assets.open("licenses/GPL-3.0.txt").bufferedReader().use { it.readText() }
        }) {
            Text("Open-source licenses")
        }
        licenseText?.let { text ->
            AlertDialog(
                onDismissRequest = { licenseText = null },
                title = { Text("Open-source licenses") },
                text = {
                    Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                        Text("This app includes upstream Sherlock (MIT), Blackbird (GPLv3), Tookie-OSINT (MIT), Holehe (GPLv3), and WhatsMyName data (CC BY-SA 4.0). It loads the Consensus-OSINT merged site catalogue (GPL-3.0) at runtime. Full third-party notices are included with the source repository.")
                        Spacer(Modifier.height(8.dp))
                        Text("Blackbird is provided without warranty. You may obtain, modify, and redistribute the corresponding source under GPLv3.")
                        Spacer(Modifier.height(8.dp))
                        Text(text)
                    }
                },
                confirmButton = { TextButton(onClick = { licenseText = null }) { Text("Close") } }
            )
        }
    }
}

private fun countLabel(count: Int, singular: String, plural: String): String =
    if (count == 1) "1 $singular" else "$count $plural"

@Composable
private fun PasswordBreachSection(
    isLoading: Boolean,
    result: com.example.phone_number_lookup.PwnedPasswordResult?,
    onCheck: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    OsintToolSectionCard(
        toolTitle = "Password breach check",
        subtitle = "Have I Been Pwned Pwned Passwords · k-anonymity, no key",
        containerColor = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            "Your password stays on this device. The app sends only the first 5 characters of its SHA-1 hash to api.pwnedpasswords.com.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            softWrap = true
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Password to check (not stored)") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showPassword = !showPassword }) {
                    Text(if (showPassword) "Hide" else "Show")
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        AppButton(
            text = if (isLoading) "Checking password…" else "Check password exposure",
            onClick = {
                if (!isLoading) {
                    val toCheck = password
                    password = ""
                    showPassword = false
                    onCheck(toCheck)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (isLoading) {
            Spacer(Modifier.height(10.dp))
            LoadingRow("Checking Pwned Passwords range…")
        }
        result?.let { res ->
            Spacer(Modifier.height(10.dp))
            when {
                res.message != null -> Notice(res.message, tone = if (res.checked) Tone.WARNING else Tone.DANGER)
                res.pwned -> {
                    Notice(
                        "Exposed: this password appears ${res.count} time(s) in known breaches. Do not use it.",
                        tone = Tone.DANGER
                    )
                    ResultRow("Breach count", res.count.toString())
                }
                res.checked -> {
                    Notice(
                        "Not found in the Pwned Passwords list. This does not prove the password is strong or safe.",
                        tone = Tone.ACCENT
                    )
                    ResultRow("Breach count", "0")
                }
            }
            ResultRow("Source", "Have I Been Pwned Pwned Passwords (range API)")
        }
    }
    Spacer(Modifier.height(Space.md))
    Notice(
        "Pwned Passwords only tells you if a password appears in known breaches. Use a unique password for each account and turn on two-step login.",
        tone = Tone.NEUTRAL
    )
}

/**
 * Hits that share a display name, so the analyst can see which sites probably belong to one person
 * instead of reading a flat list. It is a hint from scraped profile text, not an identification.
 */
@Composable
private fun IdentityClusterSection(clusters: List<IdentityCluster>) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "LIKELY SAME PERSON",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            clusters.forEach { cluster ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        cluster.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        softWrap = true
                    )
                    Text(
                        cluster.sites.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        softWrap = true
                    )
                    if (cluster.locations.isNotEmpty()) {
                        Text(
                            "Location: ${cluster.locations.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            softWrap = true
                        )
                    }
                }
            }
            Text(
                "Grouped by the display name each profile publishes — a strong hint, not proof.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                softWrap = true
            )
        }
    }
}
