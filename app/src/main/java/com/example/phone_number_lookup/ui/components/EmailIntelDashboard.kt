package com.example.phone_number_lookup.ui.components

import com.example.phone_number_lookup.BreachExposure
import com.example.phone_number_lookup.BreachExposureExtractor

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.phone_number_lookup.AttributedProfileLink
import com.example.phone_number_lookup.AttributedValue
import com.example.phone_number_lookup.BreachReport
import com.example.phone_number_lookup.EmailAttributionEngine
import com.example.phone_number_lookup.EmailAttributionReport
import com.example.phone_number_lookup.EnrichedProfileCard
import com.example.phone_number_lookup.GoogleAccountMetadata
import com.example.phone_number_lookup.NativeWebScraper
import com.example.phone_number_lookup.openInGoogleMaps
import com.example.phone_number_lookup.openNonWebLinkOrToast
import com.example.phone_number_lookup.RegistrationHit
import com.example.phone_number_lookup.TimelineEvent
import com.example.phone_number_lookup.UnifiedEmailOsintReport
import com.example.phone_number_lookup.UsernameHit
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import com.example.phone_number_lookup.runCatchingCancellable

private val IbCardBg = Color(0xFF121215)
private val IbCardBorder = Color(0xFF242429)
private val IbInnerRowBg = Color(0xFF1A1A1F)
private val IbInnerRowBorder = Color(0xFF2A2A32)
private val IbMutedText = Color(0xFF9E9EA8)
private val IbBlueAccent = Color(0xFF2997FF)
private val IbStarGold = Color(0xFFF59E0B)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmailIntelDashboard(
    target: String,
    attribution: EmailAttributionReport?,
    registrations: List<RegistrationHit>,
    handleHits: List<UsernameHit>,
    breachReport: BreachReport?,
    isLoading: Boolean,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    unifiedReport: UnifiedEmailOsintReport? = null,
    googleMetadata: GoogleAccountMetadata? = null,
    enrichedProfiles: List<EnrichedProfileCard> = emptyList(),
    firstSeen: String? = null,
    lastSeen: String? = null,
    googleCommentReport: com.example.phone_number_lookup.GoogleCommentReport? = null,
    isCommentScanning: Boolean = false,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        NativeWebScraper.init(context)
    }

    var sourceFilter by remember(target) { mutableStateOf("") }
    var showAllLocations by remember(target) { mutableStateOf(false) }
    var showAllTimeline by remember(target) { mutableStateOf(false) }
    var showAllBreaches by remember(target) { mutableStateOf(false) }
    var showAllPhotos by remember(target) { mutableStateOf(false) }
    var showAllReviews by remember(target) { mutableStateOf(false) }

    val capturedHtmlPair by NativeWebScraper.lastCapturedHtml.collectAsState()
    var liveHarvestedGoogle by remember(target) {
        mutableStateOf(NativeWebScraper.loadPersistedMetadata(target))
    }

    LaunchedEffect(capturedHtmlPair, target) {
        val html = capturedHtmlPair?.second.orEmpty()
        if (html.length > 500 && !com.example.phone_number_lookup.GoogleMetadataExtractor.isIntelBaseDemoOnly(html, target)) {
            val parsed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.example.phone_number_lookup.GoogleMetadataExtractor.parseIntelBaseOrContribDom(
                    html = html,
                    targetEmail = target
                )
            }
            if (parsed.gaiaId != null || parsed.reviews.isNotEmpty() || parsed.playGamesUsername != null) {
                val enriched = NativeWebScraper.enrichWithPublicContribAndCache(target, parsed)
                liveHarvestedGoogle = enriched
            }
        }
    }

    val effectiveGoogle = remember(googleMetadata, attribution?.googleMetadata, liveHarvestedGoogle) {
        val sources = listOfNotNull(liveHarvestedGoogle, googleMetadata, attribution?.googleMetadata)
        if (sources.isEmpty()) {
            null
        } else {
            val primary = sources.first()
            val mergedGaiaId = sources.firstNotNullOfOrNull { it.gaiaId }
            primary.copy(
                gaiaId = mergedGaiaId,
                error = if (mergedGaiaId == null) sources.firstNotNullOfOrNull { it.error } else null,
                fullName = sources.firstNotNullOfOrNull { it.fullName?.takeUnless { n -> NativeWebScraper.isBogusGoogleName(n) } },
                firstName = sources.firstNotNullOfOrNull { it.firstName },
                lastName = sources.firstNotNullOfOrNull { it.lastName },
                avatarUrl = sources.firstNotNullOfOrNull { it.avatarUrl },
                profileUrl = sources.firstNotNullOfOrNull { it.profileUrl },
                firstSeen = sources.firstNotNullOfOrNull { it.firstSeen },
                lastUpdated = sources.firstNotNullOfOrNull { it.lastUpdated },
                mapsContributorLevel = sources.firstNotNullOfOrNull { it.mapsContributorLevel },
                totalReviewsCount = sources.firstNotNullOfOrNull { it.totalReviewsCount },
                totalRatingsCount = sources.firstNotNullOfOrNull { it.totalRatingsCount },
                totalPhotosCount = sources.firstNotNullOfOrNull { it.totalPhotosCount },
                totalAnswersCount = sources.firstNotNullOfOrNull { it.totalAnswersCount },
                totalQaCount = sources.firstNotNullOfOrNull { it.totalQaCount },
                reviews = sources.flatMap { it.reviews }
                    .distinctBy { "${it.title.lowercase().trim()}|${it.address.lowercase().trim()}" },
                photos = sources.flatMap { it.photos }.distinctBy { it.url },
                locationEstimate = sources.firstNotNullOfOrNull { it.locationEstimate },
                activeGoogleApps = sources.flatMap { it.activeGoogleApps }.distinct(),
                playGamesUsername = sources.firstNotNullOfOrNull { it.playGamesUsername },
                playGamesId = sources.firstNotNullOfOrNull { it.playGamesId },
                playGamesTitle = sources.firstNotNullOfOrNull { it.playGamesTitle },
                playGamesAvatarUrl = sources.firstNotNullOfOrNull { it.playGamesAvatarUrl },
                playGamesBannerUrl = sources.firstNotNullOfOrNull { it.playGamesBannerUrl },
                playGamesLastGame = sources.firstNotNullOfOrNull { it.playGamesLastGame },
                playGamesLastActive = sources.firstNotNullOfOrNull { it.playGamesLastActive },
                playGamesLastLevelUp = sources.firstNotNullOfOrNull { it.playGamesLastLevelUp },
                playGamesLevel = sources.firstNotNullOfOrNull { it.playGamesLevel },
                playGamesXp = sources.firstNotNullOfOrNull { it.playGamesXp }
            )
        }
    }

    val activeBrowserReq by NativeWebScraper.browserRequest.collectAsState()

    // 1. Interactive In-App Browser Modal when user taps the blue "Search Live Google / Maps Profile" button
    activeBrowserReq?.let { req ->
        InAppHarvesterDialog(
            url = req.url,
            title = req.title,
            targetEmail = target,
            onDismiss = { NativeWebScraper.closeInApp() }
        )
    }

    // 2. Window-attached background WebView harvester: runs automatically during a scan if gaiaId is still missing
    val needsAutoHarvest = isLoading &&
        effectiveGoogle?.gaiaId == null &&
        target.contains('@') &&
        !target.endsWith("@example.com", ignoreCase = true)

    if (needsAutoHarvest && activeBrowserReq == null) {
        WindowAttachedHarvester(targetEmail = target)
    }

    val confirmedRegs = remember(registrations) {
        registrations.filter {
            it.verificationStatus.contains("Registered", ignoreCase = true) ||
                it.verificationStatus.contains("Upstream match", ignoreCase = true) ||
                it.source.contains("Holehe", ignoreCase = true) ||
                it.source.contains("Blackbird", ignoreCase = true)
        }
    }

    val allServiceEntries = remember(confirmedRegs, attribution, handleHits, breachReport, effectiveGoogle, enrichedProfiles) {
        buildList {
            confirmedRegs.forEach { reg ->
                add(
                    IntelBaseServiceEntry(
                        name = reg.site,
                        domain = extractDomain(reg.profileUrl, reg.site),
                        url = reg.profileUrl,
                        handle = null,
                        category = reg.category,
                        verified = true
                    )
                )
            }
            breachReport?.details?.forEach { b ->
                val lower = b.name.lowercase()
                val isDump = lower.contains("comb") || lower.contains("naz") || lower.contains("alien") ||
                    lower.contains("stealer") || lower.contains("collection") || lower.contains("pastebin")
                if (!isDump && b.name.isNotBlank()) {
                    add(
                        IntelBaseServiceEntry(
                            name = b.name,
                            domain = b.domain?.takeIf { it.isNotBlank() } ?: extractDomain("", b.name),
                            url = b.domain?.takeIf { it.isNotBlank() }?.let { "https://$it" } ?: "",
                            handle = null,
                            category = "breach",
                            verified = true
                        )
                    )
                }
            }
            attribution?.profileLinks?.forEach { link ->
                add(
                    IntelBaseServiceEntry(
                        name = link.platform,
                        domain = extractDomain(link.url, link.platform),
                        url = link.url,
                        handle = link.handle,
                        category = "profile",
                        verified = true
                    )
                )
            }
            enrichedProfiles.forEach { card ->
                add(
                    IntelBaseServiceEntry(
                        name = card.platform,
                        domain = extractDomain(card.profileUrl, card.platform),
                        url = card.profileUrl,
                        handle = card.handle,
                        category = "profile",
                        verified = true
                    )
                )
            }
            if (effectiveGoogle != null) {
                add(
                    IntelBaseServiceEntry(
                        name = "Google",
                        domain = "google.com",
                        url = effectiveGoogle.profileUrl ?: "https://www.google.com/maps/contrib/",
                        handle = effectiveGoogle.fullName,
                        category = "google",
                        verified = true
                    )
                )
                if (!effectiveGoogle.playGamesUsername.isNullOrBlank()) {
                    add(
                        IntelBaseServiceEntry(
                            name = "Google Play Games",
                            domain = "play.google.com",
                            url = "https://play.google.com",
                            handle = effectiveGoogle.playGamesUsername,
                            category = "gaming",
                            verified = true
                        )
                    )
                }
            }
            handleHits.filter { it.verificationStatus == "Matched" }.forEach { hit ->
                add(
                    IntelBaseServiceEntry(
                        name = hit.site,
                        domain = extractDomain(hit.profileUrl, hit.site),
                        url = hit.profileUrl,
                        handle = hit.queriedName,
                        category = hit.category,
                        verified = false
                    )
                )
            }
        }.distinctBy { it.name.lowercase().trim() }
    }

    val allLocations = remember(attribution, effectiveGoogle, enrichedProfiles, breachReport) {
        val list = mutableListOf<AttributedValue>()
        breachReport?.extractedAddresses?.forEach { addr ->
            list += addr
        }
        effectiveGoogle?.reviews?.forEach { rev ->
            if (rev.address.isNotBlank() && !rev.address.equals("Google Maps", ignoreCase = true)) {
                val formatted = if (rev.address.contains("United Kingdom", true) || rev.address.contains("UK", true)) {
                    rev.address
                } else {
                    "${rev.address}, United Kingdom"
                }
                list += AttributedValue(formatted, "Google Maps")
            }
        }
        effectiveGoogle?.mappedLocations?.forEach { locStr ->
            val formatted = if (locStr.contains("United Kingdom", true) || locStr.contains("UK", true)) {
                locStr
            } else {
                "$locStr, United Kingdom"
            }
            list += AttributedValue(formatted, "Google Maps")
        }
        enrichedProfiles.forEach { card ->
            card.location?.takeIf { it.isNotBlank() }?.let { loc ->
                list += AttributedValue(loc, card.platform)
            }
        }
        attribution?.locationsFound?.forEach { loc ->
            val src = when {
                loc.source.contains("Google", true) -> "Google Maps"
                loc.source.contains("LinkedIn", true) -> "LinkedIn"
                loc.source.contains("GitHub", true) -> "GitHub"
                loc.source.contains("Strava", true) -> "Strava"
                loc.source.contains("Stealer", true) -> "Stealer Log"
                else -> loc.source
            }
            list += AttributedValue(loc.value, src)
        }
        list.distinctBy {
            it.value.lowercase()
                .removeSuffix(", united kingdom")
                .removeSuffix(", uk")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }.sortedByDescending { loc ->
            val v = loc.value
            val s = loc.source
            when {
                s.contains("Pastebin", true) || s.contains("Breach", true) -> 4
                s.contains("Companies House", true) || s.contains("Gazette", true) ||
                    s.contains("GLEIF", true) || s.contains("RDAP", true) || s.contains("Postcode", true) -> 3
                Regex("""\b\d{1,5}\s+[A-Za-z]""").containsMatchIn(v) ||
                    Regex("""\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b""", RegexOption.IGNORE_CASE).containsMatchIn(v) -> 2
                s.contains("Google", true) -> 1
                else -> 0
            }
        }
    }

    val allTimeline = remember(attribution, breachReport, effectiveGoogle, enrichedProfiles, googleCommentReport) {
        val list = mutableListOf<TimelineEvent>()
        val reviewIsoDates = effectiveGoogle?.reviews.orEmpty().mapNotNull { rev ->
            val rawDate = rev.timestampIso.ifBlank { rev.dateLabel }
            if (rawDate.isNotBlank()) EmailAttributionEngine.normalizeDateToIso(rawDate) else null
        }.toSet()

        effectiveGoogle?.playGamesLastActive?.takeIf { it.isNotBlank() }?.let { d ->
            list += TimelineEvent(EmailAttributionEngine.normalizeDateToIso(d), "Last Active", "Google Play Games")
        }
        effectiveGoogle?.lastUpdated?.takeIf { it.isNotBlank() }?.let { d ->
            val iso = EmailAttributionEngine.normalizeDateToIso(d)
            if (iso !in reviewIsoDates) {
                list += TimelineEvent(iso, "Last Seen Date", "Google")
            }
        }
        effectiveGoogle?.firstSeen?.takeIf { it.isNotBlank() }?.let { d ->
            val iso = EmailAttributionEngine.normalizeDateToIso(d)
            if (iso !in reviewIsoDates && iso != effectiveGoogle.lastUpdated) {
                list += TimelineEvent(iso, "First Seen", "Google")
            }
        }
        effectiveGoogle?.playGamesLastLevelUp?.takeIf { it.isNotBlank() }?.let { d ->
            list += TimelineEvent(EmailAttributionEngine.normalizeDateToIso(d), "Last Level Up", "Google Play Games")
        }
        effectiveGoogle?.reviews?.forEach { rev ->
            val rawDate = rev.timestampIso.ifBlank { rev.dateLabel }
            if (rawDate.isNotBlank()) {
                val iso = EmailAttributionEngine.normalizeDateToIso(rawDate)
                list += TimelineEvent(iso, "Google Maps Review (${rev.title})", "Google Maps")
            }
        }
        enrichedProfiles.forEach { card ->
            card.createdDate?.takeIf { it.isNotBlank() }?.let { d ->
                list += TimelineEvent(EmailAttributionEngine.normalizeDateToIso(d), "Account Created (@${card.handle})", card.platform)
            }
        }
        attribution?.timeline?.forEach { ev ->
            list += ev.copy(date = EmailAttributionEngine.normalizeDateToIso(ev.date))
        }
        val latestGitHubCommentIso = googleCommentReport?.comments.orEmpty()
            .filter { it.source.contains("GitHub", ignoreCase = true) }
            .mapNotNull { hit ->
                val rawDate = hit.publishedDate.orEmpty().trim()
                if (rawDate.isNotBlank()) {
                    EmailAttributionEngine.normalizeDateToIso(rawDate)
                        .takeIf { it.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) }
                } else null
            }
            .maxOrNull()

        if (latestGitHubCommentIso != null) {
            list.removeAll { it.source.equals("GitHub", ignoreCase = true) && it.label.equals("Last Public Activity", ignoreCase = true) }
            list += TimelineEvent(latestGitHubCommentIso, "Last Public Activity", "GitHub")
        }
        breachReport?.details?.forEach { b ->
            b.breachDate?.takeIf { it.isNotBlank() }?.let { d ->
                list += TimelineEvent(EmailAttributionEngine.normalizeDateToIso(d), b.name, "Data Breach")
            }
        }
        breachReport?.breachNames?.forEach { rawName ->
            val dateMatch = Regex("""\b(20\d{2}-\d{2}-\d{2}|20\d{2})\b""").find(rawName)?.groupValues?.get(1)
            if (dateMatch != null) {
                val cleanTitle = rawName.substringBefore(" (").trim()
                if (list.none { it.label.equals(cleanTitle, ignoreCase = true) }) {
                    list += TimelineEvent(dateMatch, cleanTitle, "Data Breach")
                }
            }
        }
        list.distinctBy { "${it.date}|${it.label.lowercase()}|${it.source.lowercase()}" }
            .sortedByDescending { it.date }
    }

    val cleanNames = remember(attribution, effectiveGoogle) {
        val rawList = mutableListOf<AttributedValue>()
        effectiveGoogle?.fullName?.takeIf { it.isNotBlank() }?.let {
            rawList += AttributedValue(it.trim(), "Google")
        }
        attribution?.namesFound?.forEach { item ->
            EmailAttributionEngine.sanitizePersonName(item.value)?.let { clean ->
                rawList += AttributedValue(clean, item.source)
            }
        }
        rawList.distinctBy { "${it.value.lowercase()}|${it.source.lowercase()}" }
    }
    val usernames = remember(attribution, effectiveGoogle) {
        val list = mutableListOf<AttributedValue>()
        effectiveGoogle?.playGamesUsername?.let { list += AttributedValue(it, "Google Play Games") }
        attribution?.usernamesFound?.let { list += it }
        list.distinctBy { it.value.lowercase() }
    }
    val phones = remember(attribution, breachReport, enrichedProfiles) {
        val rawPhones = mutableListOf<AttributedValue>()
        attribution?.phonesFound?.let { rawPhones += it }
        breachReport?.extractedPhones?.let { rawPhones += it }
        breachReport?.let { br ->
            BreachExposureExtractor.extract(br).phoneNumbers.forEach { num ->
                rawPhones += AttributedValue(num, "Breach Record")
            }
        }
        enrichedProfiles.forEach { card ->
            card.discoveredPhones.forEach { p ->
                rawPhones += AttributedValue(p, card.platform)
            }
        }
        EmailAttributionEngine.resolveAndUnmaskPhones(rawPhones)
            .distinctBy { it.value.filter { c -> c.isDigit() || c == '*' }.ifEmpty { it.value.lowercase() } }
    }

    val (computedFirstSeen, computedLastSeen) = remember(
        allTimeline,
        attribution,
        breachReport,
        effectiveGoogle,
        allServiceEntries,
        firstSeen,
        lastSeen
    ) {
        val isoRegex = Regex("""^\d{4}-\d{2}-\d{2}$""")
        val yearRegex = Regex("""^(20\d{2}|19\d{2})$""")

        fun normalizeDashboardDate(raw: String): String {
            val cleaned = raw.trim().replace(Regex("(?i)\\bSept\\b"), "Sep")
            val norm = EmailAttributionEngine.normalizeDateToIso(cleaned)
            if (isoRegex.matches(norm)) return norm
            if (yearRegex.matches(norm)) return "$norm-01-01"
            val dmyFormats = listOf("d MMM yyyy", "dd MMM yyyy", "MMM d, yyyy", "MMMM d, yyyy")
            for (fmt in dmyFormats) {
                val parsed = runCatchingCancellable {
                    val sdf = SimpleDateFormat(fmt, Locale.ENGLISH)
                    sdf.isLenient = false
                    sdf.parse(cleaned)
                }.getOrNull()
                if (parsed != null) {
                    return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(parsed)
                }
            }
            return norm
        }

        val allIsoDates = buildList {
            allTimeline.forEach { ev ->
                val norm = normalizeDashboardDate(ev.date)
                if (isoRegex.matches(norm)) add(norm)
            }
            effectiveGoogle?.firstSeen?.let { fs ->
                val norm = normalizeDashboardDate(fs)
                if (isoRegex.matches(norm)) add(norm)
            }
            effectiveGoogle?.lastUpdated?.let { lu ->
                val norm = normalizeDashboardDate(lu)
                if (isoRegex.matches(norm)) add(norm)
            }
            effectiveGoogle?.playGamesLastActive?.let { pa ->
                val norm = normalizeDashboardDate(pa)
                if (isoRegex.matches(norm)) add(norm)
            }
            effectiveGoogle?.playGamesLastLevelUp?.let { pl ->
                val norm = normalizeDashboardDate(pl)
                if (isoRegex.matches(norm)) add(norm)
            }
            firstSeen?.takeIf { it.isNotBlank() }?.let { fs ->
                val norm = normalizeDashboardDate(fs)
                if (isoRegex.matches(norm)) add(norm)
            }
            lastSeen?.takeIf { it.isNotBlank() }?.let { ls ->
                val norm = normalizeDashboardDate(ls)
                if (isoRegex.matches(norm)) add(norm)
            }
        }.distinct().sorted()

        val earliest = allIsoDates.firstOrNull()?.let { formatIntelBaseDate(it) }
            ?: attribution?.firstSeen(breachReport)?.let { formatIntelBaseDate(EmailAttributionEngine.normalizeDateToIso(it)) }
            ?: effectiveGoogle?.firstSeen?.let { formatIntelBaseDate(EmailAttributionEngine.normalizeDateToIso(it)) }

        val latest = allIsoDates.lastOrNull()?.let { formatIntelBaseDate(it) }
            ?: effectiveGoogle?.playGamesLastActive?.let { formatIntelBaseDate(it) }
            ?: effectiveGoogle?.lastUpdated?.let { formatIntelBaseDate(it) }
            ?: attribution?.lastSeen(breachReport)?.let { formatIntelBaseDate(EmailAttributionEngine.normalizeDateToIso(it)) }
            ?: if (allServiceEntries.isNotEmpty() || effectiveGoogle != null) "Recent (Active)" else null

        earliest to latest
    }

    val totalCommentsCount = remember(googleCommentReport, effectiveGoogle) {
        val reportCount = googleCommentReport?.comments?.size ?: 0
        val reviewCount = effectiveGoogle?.reviews?.size ?: 0
        maxOf(reportCount, reviewCount)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IntelBaseBrandHeader(
            target = target,
            confirmedCount = allServiceEntries.size,
            locationCount = allLocations.size,
            timelineCount = allTimeline.size,
            isLoading = isLoading,
            firstSeen = computedFirstSeen,
            lastSeen = computedLastSeen,
            namesCount = cleanNames.size,
            usernamesCount = usernames.size,
            phonesCount = phones.size,
            commentCount = totalCommentsCount,
            breachCount = breachReport?.breachNames?.size ?: 0
        )

        if (allServiceEntries.isNotEmpty() || isLoading) {
            IntelBaseSectionCard(
                title = "Registrations",
                iconSymbol = "⊞",
                trailingBadge = if (allServiceEntries.isNotEmpty()) "${allServiceEntries.size} services" else null
            ) {
                if (allServiceEntries.isEmpty() && isLoading) {
                    LoadingCardRow("Probing service endpoints & account registrations…")
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        allServiceEntries.forEach { entry ->
                            ServiceFaviconBadge(
                                entry = entry,
                                onClick = {
                                    if (entry.url.startsWith("http")) onOpenUrl(entry.url)
                                }
                            )
                        }
                    }
                    if (allServiceEntries.isNotEmpty()) {
                        // The badges alone are unreadable: name every service found.
                        Text(
                            text = allServiceEntries
                                .map { it.name }
                                .distinct()
                                .sortedBy { it.lowercase() }
                                .joinToString(" · "),
                            color = IbMutedText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        if (allLocations.isNotEmpty() || isLoading) {
            val visibleLocations = if (showAllLocations) allLocations else allLocations.take(10)
            IntelBaseSectionCard(
                title = "Addresses & Locations",
                iconSymbol = "🏠",
                trailingBadge = if (allLocations.isNotEmpty()) "${allLocations.size} found" else null,
                actionLabel = if (allLocations.size > 10) {
                    if (showAllLocations) "Show less" else "View all (${allLocations.size})"
                } else null,
                onActionClick = { showAllLocations = !showAllLocations }
            ) {
                if (allLocations.isEmpty() && isLoading) {
                    LoadingCardRow("Extracting street addresses, public registries, paste dumps & Google Maps locations…")
                } else if (allLocations.isEmpty()) {
                    Text(
                        "No physical addresses or public locations resolved for this email.",
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        visibleLocations.forEach { loc ->
                            val cleanAddr = loc.value.replace(Regex("""\s*\n\s*"""), " ").trim()
                            val isStealerIpTag = loc.source.contains("Stealer", true) &&
                                (cleanAddr.contains('*') || cleanAddr.matches(Regex("""^[\d.*:]+$""")))
                            val addrKind = when {
                                isStealerIpTag -> "STEALER IP"
                                loc.source.contains("Pastebin", true) || loc.source.contains("Breach", true) -> "BREACH / DUMP ADDRESS"
                                loc.source.contains("Companies House", true) ||
                                    loc.source.contains("Gazette", true) ||
                                    loc.source.contains("GLEIF", true) ||
                                    loc.source.contains("RDAP", true) ||
                                    loc.source.contains("Postcode", true) -> "PUBLIC REGISTRY"
                                Regex("""\b\d{1,5}\s+[A-Za-z]""").containsMatchIn(cleanAddr) ||
                                    Regex("""\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b""", RegexOption.IGNORE_CASE).containsMatchIn(cleanAddr) -> "STREET / POSTAL"
                                loc.source.contains("Google", true) -> "REVIEW ADDRESS"
                                else -> "LOCATION"
                            }

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (!isStealerIpTag) {
                                            Modifier.clickable { openLocationSafely(context, cleanAddr, onOpenUrl) }
                                        } else Modifier
                                    ),
                                shape = RoundedCornerShape(14.dp),
                                color = IbInnerRowBg,
                                border = BorderStroke(
                                    1.dp,
                                    if (addrKind == "BREACH / DUMP ADDRESS" || addrKind == "PUBLIC REGISTRY" || addrKind == "STREET / POSTAL") {
                                        IbBlueAccent.copy(alpha = 0.4f)
                                    } else IbInnerRowBorder
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "$addrKind · ${loc.source}",
                                            color = if (addrKind == "LOCATION" || addrKind == "STEALER IP") IbMutedText else IbBlueAccent,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(
                                                text = "Copy",
                                                color = IbBlueAccent,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .clickable { copyToClipboard(context, "Address (${loc.source})", cleanAddr) }
                                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                            if (!isStealerIpTag) {
                                                Text(
                                                    text = "Map ↗",
                                                    color = IbBlueAccent,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .clickable { openLocationSafely(context, cleanAddr, onOpenUrl) }
                                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = cleanAddr,
                                        color = Color.White,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val phoneExposureBreaches = remember(breachReport) {
            breachReport?.let { BreachExposureExtractor.extract(it).phoneExposureBreaches }.orEmpty()
        }
        IntelBaseSectionCard(
            title = "Phone Numbers",
            iconSymbol = "📞",
            trailingBadge = when {
                phones.isNotEmpty() -> "${phones.size} found"
                isLoading -> "Scanning…"
                else -> "0 found"
            }
        ) {
            if (phones.isEmpty() && isLoading) {
                LoadingCardRow("Checking Microsoft/Adobe/Instagram recovery hints, breach dumps, RDAP & public profiles…")
            } else if (phones.isEmpty()) {
                Text(
                    text = if (phoneExposureBreaches.isNotEmpty()) {
                        "Phone numbers were flagged as an exposed field in ${phoneExposureBreaches.size} breach(es) (${phoneExposureBreaches.take(4).joinToString(", ")}), though no raw digits or recovery hints were returned publicly."
                    } else {
                        "No public phone numbers or account-recovery phone hints were returned by checked sources."
                    },
                    color = IbMutedText,
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    phones.forEach { p ->
                        val isMaskedHint = p.value.contains('*') || p.value.contains('•') || p.value.contains('x', ignoreCase = true)
                        val cleanDigitsAndTail = p.value.filter { it.isDigit() }
                        val endingNote = if (isMaskedHint && cleanDigitsAndTail.length >= 2) {
                            val tail2 = p.value.substringAfterLast('*').substringAfterLast('•').filter { it.isDigit() }
                            if (tail2.isNotBlank()) "Ending in ••$tail2" else null
                        } else null
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IbInnerRowBg,
                            border = BorderStroke(
                                1.dp,
                                if (!isMaskedHint) IbBlueAccent.copy(alpha = 0.45f) else IbStarGold.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${if (isMaskedHint) "RECOVERY PHONE HINT" else "RECOVERED NUMBER"} · ${p.source}",
                                        color = if (isMaskedHint) IbStarGold else IbBlueAccent,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Copy",
                                        color = IbBlueAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable { copyToClipboard(context, "Phone Number (${p.source})", p.value) }
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = p.value,
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (endingNote != null) {
                                    Text(
                                        text = "$endingNote · Automatically unmasks if full number is matched in public records or dumps",
                                        color = IbMutedText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                    if (phoneExposureBreaches.isNotEmpty()) {
                        Text(
                            text = "Also listed as an exposed field in: ${phoneExposureBreaches.joinToString(", ")}",
                            color = IbMutedText,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        if (allTimeline.isNotEmpty() || isLoading) {
            val shownTimeline = if (showAllTimeline) allTimeline else allTimeline.take(8)
            IntelBaseSectionCard(
                title = "Activity Timeline",
                iconSymbol = "📅",
                actionLabel = if (allTimeline.size > 8) {
                    if (showAllTimeline) "Show less" else "View timeline"
                } else "View timeline",
                onActionClick = { showAllTimeline = !showAllTimeline }
            ) {
                if (allTimeline.isEmpty() && isLoading) {
                    LoadingCardRow("Building chronological activity timeline…")
                } else if (allTimeline.isEmpty()) {
                    Text("No timestamped events returned yet", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        shownTimeline.forEach { ev ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = IbInnerRowBg,
                                border = BorderStroke(1.dp, IbInnerRowBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formatIntelBaseDate(ev.date),
                                        color = Color.White,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = "${ev.label} · ${ev.source}",
                                        color = IbMutedText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val googleForCard = effectiveGoogle ?: GoogleAccountMetadata(email = target)
        IntelBaseGoogleFullCard(
            targetEmail = target,
            google = googleForCard,
            showAllReviews = showAllReviews,
            onToggleReviews = { showAllReviews = !showAllReviews },
            showAllPhotos = showAllPhotos,
            onTogglePhotos = { showAllPhotos = !showAllPhotos },
            onOpenUrl = onOpenUrl,
            onOpenLocation = { addr -> openLocationSafely(context, addr, onOpenUrl) },
            onManualGoogleResolved = { liveHarvestedGoogle = it }
        )

        if (!googleForCard.playGamesUsername.isNullOrBlank() ||
            !googleForCard.playGamesId.isNullOrBlank() ||
            googleForCard.playGamesLevel != null ||
            !googleForCard.playGamesLastGame.isNullOrBlank() ||
            !googleForCard.playGamesLastActive.isNullOrBlank()
        ) {
            IntelBasePlayGamesCard(
                targetEmail = target,
                google = googleForCard
            )
        }

        GoogleCommentsSection(
            report = googleCommentReport,
            isLoading = isCommentScanning,
            onOpenUrl = onOpenUrl,
            modifier = Modifier.fillMaxWidth(),
            mapsReviews = googleForCard.reviews
        )

        val combinedPlatformLinks = remember(attribution, enrichedProfiles) {
            val map = LinkedHashMap<String, AttributedProfileLink>()
            attribution?.profileLinks?.forEach { link ->
                if (!link.platform.equals("Google", ignoreCase = true) &&
                    !link.platform.equals("Google Maps", ignoreCase = true)
                ) {
                    map[link.platform.lowercase()] = link
                }
            }
            enrichedProfiles.forEach { card ->
                val key = card.platform.lowercase()
                if (!map.containsKey(key)) {
                    map[key] = AttributedProfileLink(card.handle, card.platform, card.profileUrl)
                }
            }
            map.values.toList()
        }

        combinedPlatformLinks.forEach { profile ->
            val richCard = enrichedProfiles.firstOrNull { it.platform.equals(profile.platform, ignoreCase = true) }
            IntelBasePlatformDossierCard(
                profile = profile,
                enrichedCard = richCard,
                onOpenUrl = onOpenUrl
            )
        }

        if (cleanNames.isNotEmpty() || usernames.isNotEmpty() || phones.isNotEmpty()) {
            IntelBaseSectionCard(
                title = "Resolved Identity Markers",
                iconSymbol = "👤",
                trailingBadge = "${cleanNames.size + usernames.size + phones.size} markers"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    cleanNames.forEach { n ->
                        IntelBaseKeyValueRow(label = "Full Name", value = n.value, source = n.source)
                    }
                    usernames.forEach { u ->
                        IntelBaseKeyValueRow(label = "Username / Handle", value = u.value, source = u.source)
                    }
                    phones.forEach { p ->
                        IntelBaseKeyValueRow(label = "Phone Number", value = p.value, source = p.source)
                    }
                }
            }
        }

        if (breachReport != null && (
                breachReport.breached ||
                    breachReport.breachNames.isNotEmpty() ||
                    breachReport.leakedCredentials.isNotEmpty() ||
                    breachReport.passwordMetrics.hasMetrics
                )
        ) {
            val badgeParts = buildList {
                if (breachReport.breachNames.isNotEmpty()) add("${breachReport.breachNames.size} exposures")
                if (breachReport.leakedCredentials.isNotEmpty()) add("${breachReport.leakedCredentials.size} passwords")
            }
            IntelBaseSectionCard(
                title = "Data Breaches & Stealer Logs",
                iconSymbol = "🛡",
                trailingBadge = badgeParts.joinToString(" · ").ifBlank { "Detected" }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (breachReport.leakedCredentials.isNotEmpty() || breachReport.passwordMetrics.hasMetrics) {
                        var maskAllCreds by rememberSaveable { mutableStateOf(false) }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF221316),
                            border = BorderStroke(1.dp, Color(0xFF7F2933)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Leaked Passwords / Credentials",
                                            color = Color(0xFFFF6B6B),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = if (breachReport.leakedCredentials.isNotEmpty()) {
                                                "${breachReport.leakedCredentials.size} credential entr${if (breachReport.leakedCredentials.size == 1) "y" else "ies"} extracted (unmasked view)"
                                            } else {
                                                "Password storage metrics reported by breach analytics"
                                            },
                                            color = IbMutedText,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    if (breachReport.leakedCredentials.any { !it.isMasked }) {
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = IbInnerRowBg,
                                            border = BorderStroke(1.dp, IbBlueAccent.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { maskAllCreds = !maskAllCreds }
                                        ) {
                                            Text(
                                                text = if (maskAllCreds) "Unmask All" else "Mask All",
                                                color = IbBlueAccent,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }

                                val strengthLabels = breachReport.passwordMetrics.summaryLabels()
                                if (strengthLabels.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        strengthLabels.forEach { label ->
                                            val isHighRisk = label.contains("PlainText") || label.contains("Easy-to-Crack")
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = if (isHighRisk) Color(0xFF3A181C) else IbInnerRowBg,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isHighRisk) Color(0xFF9E333E) else IbInnerRowBorder
                                                )
                                            ) {
                                                Text(
                                                    text = label,
                                                    color = if (isHighRisk) Color(0xFFFF8A8A) else Color.White,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                if (breachReport.passwordMetrics.leakCheckExposedFields.isNotEmpty()) {
                                    Text(
                                        text = "LeakCheck exposed fields: ${breachReport.passwordMetrics.leakCheckExposedFields.joinToString(", ")}",
                                        color = IbMutedText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }

                                breachReport.leakedCredentials.forEach { cred ->
                                    var itemMasked by rememberSaveable(cred.email, cred.password, cred.source) {
                                        mutableStateOf(false)
                                    }
                                    val isVisible = (!maskAllCreds && !itemMasked) || cred.isMasked
                                    val shownPwd = if (isVisible) cred.password else maskCredentialPreview(cred.password)

                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = IbInnerRowBg,
                                        border = BorderStroke(1.dp, IbInnerRowBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "${cred.source} · ${cred.format}",
                                                    color = IbMutedText,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    if (!cred.isMasked && !maskAllCreds) {
                                                        Text(
                                                            text = if (itemMasked) "Unmask" else "Mask",
                                                            color = IbBlueAccent,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(4.dp))
                                                                .clickable { itemMasked = !itemMasked }
                                                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                    Text(
                                                        text = "Copy",
                                                        color = IbBlueAccent,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .clickable {
                                                                copyToClipboard(
                                                                    context,
                                                                    "Leaked Password (${cred.source})",
                                                                    cred.password
                                                                )
                                                            }
                                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "${cred.email}:$shownPwd",
                                                color = Color.White,
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }

                                if (breachReport.leakedCredentials.any { it.isMasked }) {
                                    Text(
                                        text = "App masking is disabled — asterisks (*) in 'Redacted by Source API' entries were stripped server-side by HudsonRock's free API before reaching the app and had no plaintext match in COMB or web snippets.",
                                        color = IbMutedText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }

                    val shownBreachNames = if (showAllBreaches) breachReport.breachNames else breachReport.breachNames.take(12)
                    shownBreachNames.forEach { breachName ->
                        val baseName = breachName.substringBefore(" (").trim()
                        val pwdRisk = breachReport.passwordMetrics.perBreachRisk.entries
                            .firstOrNull { it.key.equals(baseName, ignoreCase = true) }
                            ?.value
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IbInnerRowBg,
                            border = BorderStroke(1.dp, Color(0xFF5A2328)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = breachName,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (pwdRisk != null) {
                                        "Confirmed credential exposure · Password storage: $pwdRisk"
                                    } else {
                                        "Confirmed credential or identity exposure"
                                    },
                                    color = IbMutedText,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    if (breachReport.breachNames.size > 12) {
                        Text(
                            text = if (showAllBreaches) "Show fewer breaches" else "Show all ${breachReport.breachNames.size} breaches",
                            color = IbBlueAccent,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showAllBreaches = !showAllBreaches }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        val breachExposure = remember(breachReport) {
            breachReport?.let { BreachExposureExtractor.extract(it) } ?: BreachExposure()
        }
        if (breachReport != null && (breachReport.breached || breachReport.breachNames.isNotEmpty())) {
            IntelBaseSectionCard(
                title = "Breach Exposure Detail",
                iconSymbol = "🧩",
                trailingBadge = if (breachExposure.exposedGroups.isEmpty()) {
                    "${breachExposure.analysedBreaches} analysed"
                } else {
                    "${breachExposure.exposedGroups.size} data types"
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (breachExposure.exposedGroups.isEmpty()) {
                        Text(
                            text = "No data-class breakdown was returned for the ${breachExposure.analysedBreaches} breach record(s) found.",
                            color = IbMutedText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    breachExposure.exposedGroups.forEach { group ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${group.label} • ${group.breaches.size} breach${if (group.breaches.size == 1) "" else "es"}",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = group.breaches.joinToString(", "),
                                color = IbMutedText,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    if (breachReport.stealerCorporateServices > 0 || breachReport.stealerUserServices > 0) {
                        val counts = buildList {
                            if (breachReport.stealerCorporateServices > 0) {
                                add("${breachReport.stealerCorporateServices} corporate")
                            }
                            if (breachReport.stealerUserServices > 0) {
                                add("${breachReport.stealerUserServices} personal")
                            }
                        }
                        Text(
                            text = "Stealer logs tie this address to ${counts.joinToString(" and ")} services.",
                            color = IbMutedText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (breachExposure.phoneNumbers.isNotEmpty()) {
                        breachExposure.phoneNumbers.forEach { number ->
                            IntelBaseKeyValueRow(
                                label = "Phone number recovered",
                                value = number,
                                source = "Breach records"
                            )
                        }
                    } else if (breachExposure.phoneExposureBreaches.isNotEmpty()) {
                        val phoneBreaches = breachExposure.phoneExposureBreaches
                        Text(
                            text = buildString {
                                append("Phone numbers are listed as a leaked field in ")
                                append("${phoneBreaches.size} breach record${if (phoneBreaches.size == 1) "" else "s"}")
                                append(" (")
                                append(phoneBreaches.take(4).joinToString(", "))
                                if (phoneBreaches.size > 4) append(" and ${phoneBreaches.size - 4} more")
                                append("). Free breach feeds publish only the leaked field names, never the values, ")
                                append("so the number itself cannot be shown from breach data.")
                            },
                            color = IbMutedText,
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (phones.isNotEmpty()) {
                            Text(
                                text = "Public profile and web sources did return " +
                                    "${phones.size} number${if (phones.size == 1) "" else "s"} for this address; " +
                                    "see Resolved Identity Markers.",
                                color = IbMutedText,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else {
                        Text(
                            text = "None of the ${breachExposure.analysedBreaches} breach record(s) returned for " +
                                "this address list a phone number.",
                            color = IbMutedText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    breachExposure.stealerRecords.forEach { stealer ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IbInnerRowBg,
                            border = BorderStroke(1.dp, IbInnerRowBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Infostealer infection • ${stealer.date}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Source: HudsonRock",
                                    color = IbMutedText,
                                    style = MaterialTheme.typography.labelSmall
                                )
                                StealerField("Stealer family", stealer.family)
                                StealerField("Operating system", stealer.operatingSystem)
                                StealerField("Device name", stealer.computerName)
                                StealerField("IP address", stealer.ip)
                                StealerField("Malware path", stealer.malware)
                                StealerField("Antivirus", stealer.antivirus)
                            }
                        }
                    }
                }
            }
        }

        if (registrations.isNotEmpty()) {
            IntelBaseSectionCard(
                title = "All Probed Services",
                iconSymbol = "🔍",
                trailingBadge = "${confirmedRegs.size} matched"
            ) {
                OutlinedTextField(
                    value = sourceFilter,
                    onValueChange = { sourceFilter = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Filter services…") },
                    singleLine = true
                )
                Spacer(Modifier.height(10.dp))
                val matching = registrations.filter {
                    sourceFilter.isBlank() ||
                        it.site.contains(sourceFilter, ignoreCase = true) ||
                        it.source.contains(sourceFilter, ignoreCase = true)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    matching.forEach { hit ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = hit.profileUrl.startsWith("http")) {
                                    onOpenUrl(hit.profileUrl)
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = IbInnerRowBg,
                            border = BorderStroke(1.dp, IbInnerRowBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FaviconCircle(domain = extractDomain(hit.profileUrl, hit.site), label = hit.site, sizeDp = 28)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = hit.site,
                                        color = Color.White,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${hit.verificationStatus} · ${hit.source}",
                                        color = IbMutedText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                Text("↗", color = IbMutedText, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun IntelBaseBrandHeader(
    target: String,
    confirmedCount: Int,
    locationCount: Int,
    timelineCount: Int,
    isLoading: Boolean,
    firstSeen: String? = null,
    lastSeen: String? = null,
    namesCount: Int = 0,
    usernamesCount: Int = 0,
    phonesCount: Int = 0,
    commentCount: Int = 0,
    breachCount: Int = 0
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF0B0B0E),
        border = BorderStroke(1.dp, IbCardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Canvas(modifier = Modifier.size(44.dp)) {
                    val w = size.width
                    val h = size.height
                    val strokeWidth = w * 0.085f

                    val silverBrush = Brush.linearGradient(
                        colors = listOf(Color(0xFFE6E6EA), Color(0xFF7A7A85), Color(0xFFD4D4DC))
                    )
                    val blueBrush = Brush.linearGradient(
                        colors = listOf(Color(0xFF47B0FF), Color(0xFF0077E6), Color(0xFF38A1FF))
                    )

                    val leftPath = Path().apply {
                        moveTo(w * 0.08f, h * 0.34f)
                        lineTo(w * 0.42f, h * 0.12f)
                        lineTo(w * 0.42f, h * 0.64f)
                        lineTo(w * 0.08f, h * 0.86f)
                        close()
                    }
                    drawPath(
                        path = leftPath,
                        brush = silverBrush,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    val rightPath = Path().apply {
                        moveTo(w * 0.58f, h * 0.36f)
                        lineTo(w * 0.92f, h * 0.14f)
                        lineTo(w * 0.92f, h * 0.66f)
                        lineTo(w * 0.58f, h * 0.88f)
                        close()
                    }
                    drawPath(
                        path = rightPath,
                        brush = silverBrush,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    val centerPath = Path().apply {
                        moveTo(w * 0.33f, h * 0.35f)
                        lineTo(w * 0.67f, h * 0.13f)
                        lineTo(w * 0.67f, h * 0.65f)
                        lineTo(w * 0.33f, h * 0.87f)
                        close()
                    }
                    drawPath(
                        path = centerPath,
                        brush = blueBrush,
                        style = Stroke(width = strokeWidth * 1.05f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "IntelBase",
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = target,
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = IbBlueAccent
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(IbInnerRowBg)
                    .border(1.dp, IbInnerRowBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "First seen: ${firstSeen ?: if (isLoading) "Scanning…" else "Unknown"}",
                    color = IbMutedText,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Last seen: ${lastSeen ?: if (isLoading) "Scanning…" else "Recent"}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "$confirmedCount registrations · $locationCount locations · $timelineCount timeline events",
                    color = IbMutedText,
                    style = MaterialTheme.typography.labelMedium
                )
                if (namesCount > 0 || usernamesCount > 0 || phonesCount > 0) {
                    Text(
                        text = "$namesCount names · $usernamesCount usernames · $phonesCount phones",
                        color = IbMutedText,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                if (commentCount > 0 || breachCount > 0) {
                    Text(
                        text = "$commentCount comments · $breachCount breach exposures",
                        color = IbMutedText,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntelBaseGoogleFullCard(
    targetEmail: String,
    google: GoogleAccountMetadata,
    showAllReviews: Boolean,
    onToggleReviews: () -> Unit,
    showAllPhotos: Boolean,
    onTogglePhotos: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenLocation: (String) -> Unit,
    onManualGoogleResolved: (GoogleAccountMetadata) -> Unit = {}
) {
    val context = LocalContext.current
    val gaiaId = google.gaiaId?.takeIf { it.isNotBlank() }
    val mapsContributorUrl = gaiaId?.let { "https://www.google.com/maps/contrib/$it" }
    val profileUrl = google.profileUrl ?: mapsContributorUrl

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = IbCardBg,
        border = BorderStroke(1.dp, IbCardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FaviconCircle(domain = "google.com", label = "G", sizeDp = 36)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Google",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (profileUrl != null) {
                    Surface(
                        modifier = Modifier
                            .size(38.dp)
                            .clickable { onOpenUrl(profileUrl) },
                        shape = RoundedCornerShape(10.dp),
                        color = IbInnerRowBg,
                        border = BorderStroke(1.dp, IbInnerRowBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("↗", color = IbMutedText, fontSize = 16.sp)
                        }
                    }
                }
            }

            if (!google.error.isNullOrBlank()) {
                Notice(text = google.error!!, tone = Tone.DANGER)
            }

            if (!google.fullName.isNullOrBlank() || !profileUrl.isNullOrBlank() || !google.avatarUrl.isNullOrBlank()) {
                val cleanFullName = google.fullName?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                if (cleanFullName != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Google profile name", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = cleanFullName,
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (!profileUrl.isNullOrBlank() || !google.avatarUrl.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                    }
                }

                if (!profileUrl.isNullOrBlank() || !google.avatarUrl.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        if (!profileUrl.isNullOrBlank()) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("Profile URL", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = profileUrl,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    textDecoration = TextDecoration.Underline,
                                    modifier = Modifier.clickable { onOpenUrl(profileUrl) }
                                )
                            }
                        }

                        if (!google.avatarUrl.isNullOrBlank()) {
                            Spacer(Modifier.width(14.dp))
                            AsyncImage(
                                model = google.avatarUrl,
                                contentDescription = "Google Avatar",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(92.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onOpenUrl(google.avatarUrl) }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                if (!google.gaiaId.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ID", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.gaiaId,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Enterprise User", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = if (google.enterpriseUser) "Yes" else "No",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!google.lastUpdated.isNullOrBlank()) {
                Column {
                    Text("Last Seen Date", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = google.lastUpdated,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (google.activeGoogleApps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Active Google Apps", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        google.activeGoogleApps.forEach { app ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = IbInnerRowBg,
                                border = BorderStroke(1.dp, IbInnerRowBorder)
                            ) {
                                Text(
                                    text = app,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }

            val revCount = google.totalReviewsCount ?: google.reviews.size.takeIf { it > 0 }
            val ratCount = google.totalRatingsCount ?: google.reviews.size.takeIf { it > 0 }
            val phoCount = google.totalPhotosCount ?: google.photos.size.takeIf { it > 0 }
            val ansCount = google.totalAnswersCount
            val qaCount = google.totalQaCount
            if (revCount != null || ratCount != null || phoCount != null || ansCount != null || qaCount != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Maps Activity", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val pills = buildList {
                            if (revCount != null) add("$revCount Reviews")
                            if (ratCount != null) add("$ratCount Ratings")
                            if (phoCount != null) add("$phoCount Photos")
                            if (ansCount != null) add("$ansCount Answers")
                            if (qaCount != null) add("$qaCount Q&A")
                        }
                        pills.forEach { pill ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = IbInnerRowBg,
                                border = BorderStroke(1.dp, IbInnerRowBorder)
                            ) {
                                Text(
                                    text = pill,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (google.reviews.isNotEmpty()) {
                val visibleReviews = if (showAllReviews) google.reviews else google.reviews.take(4)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Reviews · showing ${visibleReviews.size} of ${google.reviews.size}",
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (google.reviews.size > 4) {
                        SmallActionPill(
                            text = if (showAllReviews) "Show less" else "View all (${google.reviews.size})",
                            onClick = onToggleReviews
                        )
                    }
                }

                visibleReviews.forEach { rev ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (rev.reviewUrl.isNotBlank()) onOpenUrl(rev.reviewUrl)
                                else onOpenLocation("${rev.title} ${rev.address}")
                            },
                        shape = RoundedCornerShape(16.dp),
                        color = IbInnerRowBg,
                        border = BorderStroke(1.dp, IbInnerRowBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = rev.title,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                val stars = "★".repeat(rev.stars.coerceIn(1, 5))
                                Text(
                                    text = stars,
                                    color = IbStarGold,
                                    fontSize = 16.sp
                                )
                            }

                            if (rev.address.isNotBlank()) {
                                Text(
                                    text = rev.address,
                                    color = IbMutedText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (rev.commentText.isNotBlank()) {
                                Text(
                                    text = rev.commentText,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = rev.dateLabel.ifBlank { rev.timestampIso },
                                    color = IbMutedText,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (rev.latitude != null && rev.longitude != null) {
                                    Text(
                                        text = "◎ %.4f, %.4f".format(rev.latitude, rev.longitude),
                                        color = IbMutedText,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (google.photos.isNotEmpty()) {
                val visiblePhotos = if (showAllPhotos) google.photos else google.photos.take(4)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Photos · showing ${visiblePhotos.size} of ${google.photos.size}",
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (google.photos.size > 4) {
                        SmallActionPill(
                            text = if (showAllPhotos) "Show less" else "View all (${google.photos.size})",
                            onClick = onTogglePhotos
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    visiblePhotos.forEach { photo ->
                        Box(
                            modifier = Modifier
                                .size(110.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onOpenUrl(photo.pageUrl.ifBlank { photo.url }) }
                        ) {
                            AsyncImage(
                                model = photo.url,
                                contentDescription = photo.placeName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.matchParentSize()
                            )
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, Color(0xCC000000)),
                                            startY = 80f
                                        )
                                    )
                            )
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = photo.placeName,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (photo.latitude != null && photo.longitude != null) {
                                    Text(
                                        text = "◎ %.4f,\n%.4f".format(photo.latitude, photo.longitude),
                                        color = Color(0xFFD0D0D8),
                                        fontSize = 10.sp,
                                        lineHeight = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            google.locationEstimate?.let { est ->
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Location Estimate · from ${est.totalCoordinates} coordinates",
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        modifier = Modifier.clickable {
                            onOpenLocation("${est.centroidLat},${est.centroidLng}")
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Open in Maps", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(4.dp))
                        Text("↗", color = IbMutedText, fontSize = 13.sp)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(155.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF16181D))
                        .border(1.dp, IbInnerRowBorder, RoundedCornerShape(14.dp))
                        .clickable { onOpenLocation("${est.centroidLat},${est.centroidLng}") }
                ) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val w = size.width
                        val h = size.height
                        val roadColor = Color(0xFF262932)
                        drawLine(roadColor, start = Offset(0f, h * 0.35f), end = Offset(w, h * 0.65f), strokeWidth = 3f)
                        drawLine(roadColor, start = Offset(w * 0.25f, 0f), end = Offset(w * 0.65f, h), strokeWidth = 2.5f)
                        drawLine(roadColor, start = Offset(0f, h * 0.75f), end = Offset(w, h * 0.25f), strokeWidth = 2f)
                        val pinCenter = Offset(w * 0.58f, h * 0.42f)
                        drawCircle(color = Color(0x44A855F7), radius = 28f, center = pinCenter)
                        drawCircle(color = Color(0xFFA855F7), radius = 14f, center = pinCenter)
                    }
                    Column(
                        modifier = Modifier
                            .padding(12.dp)
                            .align(Alignment.TopStart)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xCC1E1E24))
                            .border(1.dp, IbInnerRowBorder, RoundedCornerShape(8.dp))
                    ) {
                        Text("+", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        HorizontalDivider(color = IbInnerRowBorder, modifier = Modifier.width(28.dp))
                        Text("−", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "◎  Centroid: %.4f, %.4f".format(est.centroidLat, est.centroidLng),
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "✥  Spread: %.1fkm radius".format(est.spreadKm),
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "📍  ${est.reviewCoordCount} from reviews, ${est.photoCoordCount} from photos",
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            IntelBaseLookupRow(
                label = if (gaiaId != null) {
                    "Open Live Google Maps Contributor Profile ($gaiaId)"
                } else {
                    "Search Live Google / Maps Profile for $targetEmail"
                },
                url = profileUrl ?: "https://intelbase.is/?q=${Uri.encode(targetEmail)}",
                title = "Google Contributor (${google.fullName ?: targetEmail})",
                targetEmail = targetEmail,
                onResolved = onManualGoogleResolved,
                onOpen = mapsContributorUrl?.let { targetUrl ->
                    {
                        if (!openInGoogleMaps(context, targetUrl)) {
                            onOpenUrl(targetUrl)
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun IntelBasePlayGamesCard(
    targetEmail: String,
    google: GoogleAccountMetadata
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = IbCardBg,
        border = BorderStroke(1.dp, IbCardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FaviconCircle(domain = "play.google.com", label = "Google Play Games", sizeDp = 36)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Google Play Games",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (!google.playGamesBannerUrl.isNullOrBlank()) {
                AsyncImage(
                    model = google.playGamesBannerUrl,
                    contentDescription = "Play Games Banner",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Username", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = google.playGamesUsername.orEmpty(),
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (!google.playGamesAvatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = google.playGamesAvatarUrl,
                        contentDescription = "Play Games Avatar",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!google.playGamesId.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ID", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesId,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (!google.playGamesTitle.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Title", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesTitle,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (!google.playGamesLastGame.isNullOrBlank()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Last Played Game", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = google.playGamesLastGame,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Dates get half-width columns: an ISO date is 10 characters and a
            // third-width column is too narrow, splitting it at the hyphens.
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!google.playGamesLastActive.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Last Active", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesLastActive,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            softWrap = false
                        )
                    }
                }
                if (!google.playGamesLastLevelUp.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Last Level Up", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesLastLevelUp,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            softWrap = false
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (google.playGamesLevel != null) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Level", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesLevel.toString(),
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (!google.playGamesXp.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("XP", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesXp,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            IntelBaseLookupRow(
                label = "Verify Play Games Profile (${google.playGamesUsername ?: targetEmail})",
                url = "https://intelbase.is/?q=${Uri.encode(targetEmail)}",
                title = "Google Play Games (${google.playGamesUsername ?: targetEmail})"
            )
        }
    }
}

/** Full-width label/value pair for stealer fields: long paths wrap instead of
 *  colliding with a trailing source label. */
@Composable
private fun StealerField(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = IbMutedText, style = MaterialTheme.typography.labelSmall)
        Text(
            text = value,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun IntelBaseLookupRow(
    label: String,
    url: String,
    title: String,
    targetEmail: String = "",
    onResolved: (GoogleAccountMetadata) -> Unit = {},
    onOpen: (() -> Unit)? = null
) {
    var showConfigDialog by remember { mutableStateOf(false) }
    var gaiaOrUrlInput by remember { mutableStateOf("") }
    var peopleTokenInput by remember { mutableStateOf("") }
    var isResolving by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    if (showConfigDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!isResolving) showConfigDialog = false },
            containerColor = IbCardBg,
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = { Text("Resolve Live Google / Maps Dossier", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Option 1: Paste a Google People API Access Token (from developers.google.com/oauthplayground with Contacts scope) to auto-resolve ANY email's Gaia ID:",
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = peopleTokenInput,
                        onValueChange = { peopleTokenInput = it },
                        label = { Text("Google People API Bearer Token (ya29...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Option 2: Or paste a 21-digit Gaia ID / Maps Contributor URL for $targetEmail to fetch all reviews, comments & coordinates live from Google:",
                        color = IbMutedText,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = gaiaOrUrlInput,
                        onValueChange = { gaiaOrUrlInput = it },
                        label = { Text("21-digit Gaia ID or /maps/contrib/ URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isResolving) {
                        LoadingCardRow("Fetching live Google Maps reviews, comments & coordinates…")
                    }
                }
            },
            confirmButton = {
                SmallActionPill(
                    text = if (isResolving) "Resolving…" else "Fetch Live Google Data",
                    onClick = {
                        if (isResolving) return@SmallActionPill
                        scope.launch {
                            isResolving = true
                            if (peopleTokenInput.isNotBlank()) {
                                NativeWebScraper.saveGooglePeopleToken(peopleTokenInput)
                            }
                            val resolved = if (gaiaOrUrlInput.isNotBlank() && targetEmail.isNotBlank()) {
                                NativeWebScraper.linkAndScrapeGaiaIdForEmail(targetEmail, gaiaOrUrlInput)
                            } else if (targetEmail.isNotBlank()) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    val people = com.example.phone_number_lookup.GoogleMetadataExtractor.resolveGaiaViaGooglePeopleApi(targetEmail)
                                    if (people?.gaiaId != null) {
                                        val contrib = com.example.phone_number_lookup.GoogleMetadataExtractor.fetchContributorByGaiaId(people.gaiaId)
                                        NativeWebScraper.enrichWithPublicContribAndCache(
                                            targetEmail,
                                            contrib.copy(
                                                fullName = people.fullName ?: contrib.fullName,
                                                avatarUrl = people.avatarUrl ?: contrib.avatarUrl,
                                                lastSeenDate = people.lastSeenDate ?: contrib.lastSeenDate
                                            )
                                        )
                                    } else null
                                }
                            } else null
                            isResolving = false
                            if (resolved != null) {
                                onResolved(resolved)
                                showConfigDialog = false
                            }
                        }
                    }
                )
            },
            dismissButton = {
                SmallActionPill(text = "Cancel", onClick = { showConfigDialog = false })
            }
        )
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { if (onOpen != null) onOpen() else showConfigDialog = true },
        shape = RoundedCornerShape(12.dp),
        color = IbInnerRowBg,
        border = BorderStroke(1.dp, IbInnerRowBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = IbBlueAccent,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text("↗", color = IbBlueAccent, fontSize = 14.sp)
        }
    }
}

@Composable
private fun IntelBasePlatformDossierCard(
    profile: AttributedProfileLink,
    enrichedCard: EnrichedProfileCard?,
    onOpenUrl: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = IbCardBg,
        border = BorderStroke(1.dp, IbCardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FaviconCircle(domain = extractDomain(profile.url, profile.platform), label = profile.platform, sizeDp = 34)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = profile.platform,
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (profile.url.startsWith("http")) {
                    Surface(
                        modifier = Modifier
                            .size(36.dp)
                            .clickable { onOpenUrl(profile.url) },
                        shape = RoundedCornerShape(10.dp),
                        color = IbInnerRowBg,
                        border = BorderStroke(1.dp, IbInnerRowBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("↗", color = IbMutedText, fontSize = 15.sp)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        Text("Username", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = profile.handle,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    enrichedCard?.displayName?.takeIf { it.isNotBlank() }?.let { disp ->
                        Column {
                            Text("Display Name", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = disp,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    enrichedCard?.location?.takeIf { it.isNotBlank() }?.let { loc ->
                        Column {
                            Text("Location", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                            Text(text = loc, color = Color.White, fontSize = 15.sp)
                        }
                    }
                    enrichedCard?.statsSummary?.takeIf { it.isNotBlank() }?.let { stats ->
                        Column {
                            Text("Activity / Stats", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                            Text(text = stats, color = Color.White, fontSize = 14.sp)
                        }
                    }
                }

                if (!enrichedCard?.avatarUrl.isNullOrBlank()) {
                    Spacer(Modifier.width(12.dp))
                    AsyncImage(
                        model = enrichedCard?.avatarUrl,
                        contentDescription = "${profile.platform} Avatar",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                }
            }

            if (profile.url.startsWith("http")) {
                Column {
                    Text("Profile URL", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = profile.url,
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier.clickable { onOpenUrl(profile.url) }
                    )
                }
            }
        }
    }
}

@Composable
private fun IntelBaseSectionCard(
    title: String,
    iconSymbol: String,
    trailingBadge: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = IbCardBg,
        border = BorderStroke(1.dp, IbCardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(iconSymbol, color = IbMutedText, fontSize = 18.sp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (actionLabel != null && onActionClick != null) {
                    SmallActionPill(text = actionLabel, onClick = onActionClick)
                } else if (trailingBadge != null) {
                    Text(
                        text = trailingBadge,
                        color = IbMutedText,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun SmallActionPill(text: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = IbInnerRowBg,
        border = BorderStroke(1.dp, IbInnerRowBorder)
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun ServiceFaviconBadge(
    entry: IntelBaseServiceEntry,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(IbInnerRowBg)
            .border(1.dp, IbInnerRowBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        FaviconCircle(domain = entry.domain, label = entry.name, sizeDp = 32)
    }
}

@Composable
private fun FaviconCircle(domain: String, label: String, sizeDp: Int) {
    val faviconUrl = "https://www.google.com/s2/favicons?domain=$domain&sz=128"
    AsyncImage(
        model = faviconUrl,
        contentDescription = label,
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
    )
}

@Composable
private fun IntelBaseKeyValueRow(label: String, value: String, source: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = IbInnerRowBg,
        border = BorderStroke(1.dp, IbInnerRowBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, color = IbMutedText, style = MaterialTheme.typography.labelSmall)
                Text(value, color = Color.White, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
            Text(source, color = IbMutedText, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LoadingCardRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = IbBlueAccent)
        Spacer(Modifier.width(10.dp))
        Text(text, color = IbMutedText, style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedEmailDashboardCard(report: UnifiedEmailOsintReport, onOpenUrl: (String) -> Unit) {
    // Compatibility stub
}

private data class IntelBaseServiceEntry(
    val name: String,
    val domain: String,
    val url: String,
    val handle: String?,
    val category: String,
    val verified: Boolean
)

private fun extractDomain(url: String, siteFallback: String): String {
    val cleanUrl = url.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
    val host = cleanUrl.substringBefore('/').substringBefore('?').trim()
    if (host.contains('.') && !host.contains("twitter.com") && !host.contains("account.microsoft.com")) return host

    val lower = siteFallback.lowercase().trim()
    return when {
        lower.contains("microsoft") || lower.contains("xbox") || lower.contains("skype") || lower.contains("office") -> "microsoft.com"
        lower.contains("google play") || lower.contains("play games") -> "play.google.com"
        lower.contains("google") -> "google.com"
        lower.contains("twitter") || lower == "x" || lower.contains("x /") -> "x.com"
        lower.contains("github") -> "github.com"
        lower.contains("gitlab") -> "gitlab.com"
        lower.contains("wordpress") -> "wordpress.com"
        lower.contains("proton") -> "proton.me"
        lower.contains("ubuntu") || lower.contains("openpgp") -> "ubuntu.com"
        lower.contains("firefox") || lower.contains("mozilla") -> "mozilla.org"
        lower.contains("chess") -> "chess.com"
        lower.contains("gravatar") -> "gravatar.com"
        lower.contains("duolingo") -> "duolingo.com"
        lower.contains("spotify") -> "spotify.com"
        lower.contains("twitch") -> "twitch.tv"
        lower.contains("discord") -> "discord.com"
        lower.contains("keybase") -> "keybase.io"
        lower.contains("last.fm") || lower.contains("lastfm") -> "last.fm"
        lower.contains("any.do") -> "any.do"
        lower.contains("crates.io") -> "crates.io"
        lower.contains("dev community") -> "dev.to"
        lower.contains("minecraft") -> "minecraft.net"
        else -> {
            val sanitized = lower.substringBefore('(').substringBefore('/').trim().replace(" ", "")
            if ('.' in sanitized) sanitized else "$sanitized.com"
        }
    }
}

private fun formatIntelBaseDate(raw: String): String {
    val clean = raw.trim().take(10)
    return runCatchingCancellable {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.UK)
        val parsed = parser.parse(clean)
        if (parsed != null) {
            SimpleDateFormat("d MMM yyyy", Locale.UK).format(parsed)
        } else raw
    }.getOrDefault(raw)
}

private fun openLocationSafely(
    context: android.content.Context,
    query: String,
    onOpenUrl: (String) -> Unit
) {
    val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(query)}"))
    runCatchingCancellable {
        context.startActivity(geoIntent)
    }.onFailure {
        onOpenUrl("https://www.openstreetmap.org/search?query=${Uri.encode(query)}")
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InAppHarvesterDialog(
    url: String,
    title: String,
    targetEmail: String,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(18.dp),
            color = IbCardBg,
            border = BorderStroke(1.dp, IbCardBorder)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0B0B0E))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Auto-extracting Gaia ID, Reviews & Play Games into cards…",
                            color = IbBlueAccent,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    SmallActionPill(text = "Done / Close", onClick = onDismiss)
                }

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            webChromeClient = WebChromeClient()
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                loadsImagesAutomatically = true
                                userAgentString = userAgentString.replace("; wv", "")
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString() ?: return false
                                    if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
                                        return false
                                    }
                                    // Google Maps and similar pages redirect Android browsers to
                                    // intent:// app links. A WebView cannot load intent:// itself
                                    // (ERR_UNKNOWN_URL_SCHEME), so hand the link to the system.
                                    openNonWebLinkOrToast(view?.context ?: ctx, target)
                                    return true
                                }

                                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                    if (view != null && loadedUrl != null) {
                                        NativeWebScraper.attachInteractiveHarvester(
                                            webView = view,
                                            loadedUrl = loadedUrl,
                                            explicitEmail = targetEmail
                                        )
                                    }
                                }
                            }
                            loadUrl(url)
                        }
                    }
                )
            }
        }
    }
}

/**
 * Mounts a 1dp real Window-attached WebView in the composition tree during active email scans
 * so Next.js and Cloudflare execute normally without blocking unattached offscreen WebViews.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WindowAttachedHarvester(targetEmail: String) {
    val cleanEmail = targetEmail.trim().lowercase()
    val url = "https://intelbase.is/?q=${Uri.encode(cleanEmail)}"
    Box(modifier = Modifier.size(1.dp)) {
        AndroidView(
            modifier = Modifier.size(1.dp),
            factory = { ctx ->
                WebView(ctx).apply {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)
                    webChromeClient = WebChromeClient()
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        loadsImagesAutomatically = true
                        userAgentString = userAgentString.replace("; wv", "")
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                            if (view != null && loadedUrl != null) {
                                NativeWebScraper.attachInteractiveHarvester(
                                    webView = view,
                                    loadedUrl = loadedUrl,
                                    explicitEmail = cleanEmail
                                )
                            }
                        }
                    }
                    loadUrl(url)
                }
            }
        )
    }
}
