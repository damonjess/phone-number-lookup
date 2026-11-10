package com.example.phone_number_lookup.ui.components

import android.content.Intent
import android.net.Uri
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.phone_number_lookup.GoogleCommentReport
import com.example.phone_number_lookup.RegistrationHit
import com.example.phone_number_lookup.TimelineEvent
import com.example.phone_number_lookup.UnifiedEmailOsintReport
import com.example.phone_number_lookup.UsernameHit
import java.text.SimpleDateFormat
import java.util.Locale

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
    googleCommentReport: GoogleCommentReport? = null,
    isCommentScanning: Boolean = false,
) {
    val context = LocalContext.current
    var sourceFilter by remember(target) { mutableStateOf("") }
    var showAllLocations by remember(target) { mutableStateOf(false) }
    var showAllTimeline by remember(target) { mutableStateOf(false) }
    var showAllPhotos by remember(target) { mutableStateOf(false) }
    var showAllReviews by remember(target) { mutableStateOf(false) }

    // Merge both GoogleMetadata sources so whichever finishes latest populates the UI
    val effectiveGoogle = remember(googleMetadata, attribution?.googleMetadata) {
        val g1 = googleMetadata
        val g2 = attribution?.googleMetadata
        when {
            g1 != null && g2 != null -> g1.copy(
                gaiaId = g1.gaiaId ?: g2.gaiaId,
                fullName = g1.fullName ?: g2.fullName,
                avatarUrl = g1.avatarUrl ?: g2.avatarUrl,
                profileUrl = g1.profileUrl ?: g2.profileUrl,
                lastUpdated = g1.lastUpdated ?: g2.lastUpdated,
                firstSeen = g1.firstSeen ?: g2.firstSeen,
                mapsContributorLevel = g1.mapsContributorLevel ?: g2.mapsContributorLevel,
                reviews = (g1.reviews + g2.reviews).distinctBy { "${it.title.lowercase().trim()}|${it.address.lowercase().trim()}" },
                photos = (g1.photos + g2.photos).distinctBy { it.url.substringBefore('=') },
                locationEstimate = g1.locationEstimate ?: g2.locationEstimate,
                playGamesUsername = g1.playGamesUsername ?: g2.playGamesUsername,
                playGamesId = g1.playGamesId ?: g2.playGamesId,
                playGamesTitle = g1.playGamesTitle ?: g2.playGamesTitle,
                playGamesAvatarUrl = g1.playGamesAvatarUrl ?: g2.playGamesAvatarUrl,
                playGamesBannerUrl = g1.playGamesBannerUrl ?: g2.playGamesBannerUrl,
                playGamesLastGame = g1.playGamesLastGame ?: g2.playGamesLastGame,
                playGamesLastActive = g1.playGamesLastActive ?: g2.playGamesLastActive,
                playGamesLastLevelUp = g1.playGamesLastLevelUp ?: g2.playGamesLastLevelUp,
                playGamesLevel = g1.playGamesLevel ?: g2.playGamesLevel,
                playGamesXp = g1.playGamesXp ?: g2.playGamesXp
            )
            else -> g1 ?: g2
        }
    }

    // Include Confirmed + Holehe Upstream + Blackbird matches + Breach-confirmed services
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
            // Promote known platform breaches (Canva, Strava, MyFitnessPal, Adobe, etc.) into Registrations grid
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

    // Merge all locations: Google Maps review addresses + attribution locations + enriched profile locations
    val allLocations = remember(attribution, effectiveGoogle, enrichedProfiles) {
        val list = mutableListOf<AttributedValue>()
        effectiveGoogle?.reviews?.forEach { rev ->
            if (rev.address.isNotBlank() && !rev.address.equals("Google Maps", ignoreCase = true)) {
                val formatted = if (rev.address.contains("United Kingdom", true) || rev.address.contains("UK", true)) {
                    rev.address
                } else {
                    "${rev.address}, United Kingdom"
                }
                list += AttributedValue(formatted, "Google")
            }
        }
        effectiveGoogle?.mappedLocations?.forEach { locStr ->
            val formatted = if (locStr.contains("United Kingdom", true) || locStr.contains("UK", true)) {
                locStr
            } else {
                "$locStr, United Kingdom"
            }
            list += AttributedValue(formatted, "Google")
        }
        enrichedProfiles.forEach { card ->
            card.location?.takeIf { it.isNotBlank() }?.let { loc ->
                list += AttributedValue(loc, card.platform)
            }
        }
        attribution?.locationsFound?.forEach { loc ->
            val src = when {
                loc.source.contains("Google", true) -> "Google"
                loc.source.contains("LinkedIn", true) -> "LinkedIn"
                loc.source.contains("GitHub", true) -> "GitHub"
                loc.source.contains("Strava", true) -> "Strava"
                loc.source.contains("Stealer", true) -> "Stealer Log"
                else -> loc.source
            }
            list += AttributedValue(loc.value, src)
        }
        list.distinctBy { it.value.lowercase().trim() }
    }

    // Merge Activity Timeline: Google Play Games + Google Last Seen + Attribution + Breach Dates
    val allTimeline = remember(attribution, breachReport, effectiveGoogle) {
        val list = mutableListOf<TimelineEvent>()
        effectiveGoogle?.playGamesLastActive?.takeIf { it.isNotBlank() }?.let { d ->
            list += TimelineEvent(d, "Last Active", "Google Play Games")
        }
        effectiveGoogle?.lastUpdated?.takeIf { it.isNotBlank() }?.let { d ->
            list += TimelineEvent(d, "Last Seen Date", "Google")
        }
        effectiveGoogle?.playGamesLastLevelUp?.takeIf { it.isNotBlank() }?.let { d ->
            list += TimelineEvent(d, "Last Level Up", "Google Play Games")
        }
        attribution?.timeline?.forEach { list += it }
        breachReport?.details?.forEach { b ->
            b.breachDate?.takeIf { it.isNotBlank() }?.let { d ->
                list += TimelineEvent(d, b.name, "Data Breach")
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
            .sortedByDescending { EmailAttributionEngine.emailDateSortKey(it.date) ?: it.date }
    }

    val computedFirstSeen = remember(attribution, breachReport, allTimeline, effectiveGoogle) {
        effectiveGoogle?.firstSeen?.let { formatIntelBaseDate(it) }
            ?: attribution?.firstSeen(breachReport)
            ?: allTimeline.lastOrNull()?.date?.let { formatIntelBaseDate(it) }
    }
    val computedLastSeen = remember(attribution, breachReport, allTimeline, effectiveGoogle) {
        // IntelBase's own Last Seen header is authoritative for this banner. Otherwise use the
        // newest date across Play Games, attribution and the merged breach timeline, so the
        // banner stays consistent with the Activity Timeline section below it.
        effectiveGoogle?.lastUpdated?.let { formatIntelBaseDate(it) }
            ?: (listOfNotNull(
                effectiveGoogle?.playGamesLastActive,
                attribution?.lastSeen(breachReport)
            ) + allTimeline.map { it.date })
                .mapNotNull { normalizeDashboardDate(it) }
                .maxOrNull()
                ?.let { formatIntelBaseDate(it) }
    }

    val identityNames = remember(attribution, effectiveGoogle) {
        val rawList = mutableListOf<AttributedValue>()
        effectiveGoogle?.fullName?.let { rawList += AttributedValue(it, "Google") }
        attribution?.namesFound?.let { rawList += it }
        rawList.mapNotNull { item ->
            EmailAttributionEngine.sanitizePersonName(item.value)?.let { clean ->
                AttributedValue(clean, item.source)
            }
        }.distinctBy { "${it.value.lowercase()}|${it.source.lowercase()}" }
    }
    val identityUsernames = remember(attribution, effectiveGoogle) {
        val list = mutableListOf<AttributedValue>()
        effectiveGoogle?.playGamesUsername?.let { list += AttributedValue(it, "Google Play Games") }
        attribution?.usernamesFound?.let { list += it }
        list.distinctBy { it.value.lowercase() }
    }
    val identityPhones = attribution?.phonesFound.orEmpty().distinctBy { it.value.lowercase() }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. INTELBASE HEADER BANNER WITH 3D ISOMETRIC LOGO + FIRST/LAST SEEN
        IntelBaseBrandHeader(
            target = target,
            confirmedCount = allServiceEntries.size,
            locationCount = allLocations.size,
            timelineCount = allTimeline.size,
            namesCount = identityNames.size,
            usernamesCount = identityUsernames.size,
            phonesCount = identityPhones.size,
            commentsCount = googleCommentReport?.comments.orEmpty().size,
            breachesCount = breachReport?.breachNames.orEmpty().distinct().size,
            isLoading = isLoading,
            firstSeen = computedFirstSeen,
            lastSeen = computedLastSeen
        )

        // 2. FREE GOOGLE & PUBLIC WEB COMMENTS (kept right below header so it is immediately visible)
        GoogleCommentsSection(
            report = googleCommentReport,
            isLoading = isCommentScanning,
            onOpenUrl = onOpenUrl,
            modifier = Modifier.fillMaxWidth()
        )

        // 2A. RESOLVED IDENTITY MARKERS
        if (identityNames.isNotEmpty() || identityUsernames.isNotEmpty() || identityPhones.isNotEmpty()) {
            IntelBaseSectionCard(
                title = "Resolved Identity Markers",
                iconSymbol = "👤",
                trailingBadge = "${identityNames.size + identityUsernames.size + identityPhones.size} markers"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    identityNames.forEach { n ->
                        IntelBaseKeyValueRow(label = "Full Name", value = n.value, source = n.source)
                    }
                    identityUsernames.forEach { u ->
                        IntelBaseKeyValueRow(label = "Username / Handle", value = u.value, source = u.source)
                    }
                    identityPhones.forEach { p ->
                        IntelBaseKeyValueRow(label = "Phone Number", value = p.value, source = p.source)
                    }
                }
            }
        }

        // 3. REGISTRATIONS ICON GRID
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
                }
            }
        }

        // 3. LOCATIONS CARD
        if (allLocations.isNotEmpty() || isLoading) {
            val visibleLocations = if (showAllLocations) allLocations else allLocations.take(10)
            IntelBaseSectionCard(
                title = "Locations",
                iconSymbol = "◎",
                actionLabel = if (allLocations.size > 10) {
                    if (showAllLocations) "Show less" else "View all (${allLocations.size})"
                } else null,
                onActionClick = { showAllLocations = !showAllLocations }
            ) {
                if (allLocations.isEmpty() && isLoading) {
                    LoadingCardRow("Resolving Google Maps reviews, profile locations & telemetry…")
                } else if (allLocations.isEmpty()) {
                    Text("No public locations resolved for this email", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        visibleLocations.forEach { loc ->
                            val cleanAddr = loc.value.replace(Regex("""\s*\n\s*"""), " ").trim()
                            val isStealerTag = loc.source.contains("Stealer", true) && cleanAddr.length <= 12
                            if (isStealerTag) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = IbInnerRowBg,
                                    border = BorderStroke(1.dp, IbInnerRowBorder)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text("⊕", color = IbMutedText, fontSize = 15.sp)
                                        Text(
                                            text = cleanAddr,
                                            color = Color.White,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = loc.source,
                                            color = IbMutedText,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            } else {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            openLocationSafely(context, cleanAddr, onOpenUrl)
                                        },
                                    shape = RoundedCornerShape(14.dp),
                                    color = IbInnerRowBg,
                                    border = BorderStroke(1.dp, IbInnerRowBorder)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (loc.source == "Google") "🗺" else "⊕",
                                            color = IbMutedText,
                                            fontSize = 16.sp
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            text = cleanAddr,
                                            color = Color.White,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = loc.source,
                                            color = IbMutedText,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        if (loc.source == "Google") {
                                            Spacer(Modifier.width(6.dp))
                                            Text("↗", color = IbMutedText, fontSize = 14.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. ACTIVITY TIMELINE CARD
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

        // 5. GOOGLE MAPS & PLAY GAMES DOSSIER
        // Always render both cards for an email target. When public data is unavailable we
        // show an explicit empty state plus the IntelBase lookup action instead of silently
        // hiding the dossier.
        val googleDossier = effectiveGoogle ?: GoogleAccountMetadata(email = target)
        val intelbaseLookupUrl = "https://intelbase.is/?q=${Uri.encode(target)}"
        IntelBaseGoogleFullCard(
            google = googleDossier,
            showAllReviews = showAllReviews,
            onToggleReviews = { showAllReviews = !showAllReviews },
            showAllPhotos = showAllPhotos,
            onTogglePhotos = { showAllPhotos = !showAllPhotos },
            onOpenUrl = onOpenUrl,
            onOpenLocation = { addr -> openLocationSafely(context, addr, onOpenUrl) },
            intelbaseLookupUrl = intelbaseLookupUrl
        )

        // 5B. GOOGLE PLAY GAMES CARD
        IntelBasePlayGamesCard(
            google = googleDossier,
            intelbaseLookupUrl = intelbaseLookupUrl,
            onOpenUrl = onOpenUrl
        )

        // 6. PER-SERVICE PROFILE DOSSIER CARDS (GitHub, Duolingo, Strava, MyFitnessPal, etc.)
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

        // 7. Resolved identity markers are rendered next to the header above.

        // 8. BREACH & INFOSTEALER EXPOSURES CARD
        if (breachReport != null && (breachReport.breached || breachReport.breachNames.isNotEmpty())) {
            IntelBaseSectionCard(
                title = "Data Breaches & Stealer Logs",
                iconSymbol = "🛡",
                trailingBadge = "${breachReport.breachNames.size} exposures"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    breachReport.breachNames.forEach { breachName ->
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
                                    text = "Confirmed credential or identity exposure",
                                    color = IbMutedText,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }

        // 9. FILTERABLE SERVICE RESULTS LIST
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
    commentsCount: Int = 0,
    breachesCount: Int = 0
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

            // FIRST SEEN & LAST SEEN BANNER
            if (!firstSeen.isNullOrBlank() || !lastSeen.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(IbInnerRowBg)
                        .border(1.dp, IbInnerRowBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "First seen: ${firstSeen ?: "Unknown"}",
                        color = IbMutedText,
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = "Last seen: ${lastSeen ?: "Unknown"}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Text(
                text = "$confirmedCount registrations · $locationCount locations · $timelineCount timeline events",
                color = IbMutedText,
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                text = "$namesCount names · $usernamesCount usernames · $phonesCount phones",
                color = IbMutedText,
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                text = "$commentsCount comments · $breachesCount breach exposures",
                color = IbMutedText,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntelBaseGoogleFullCard(
    google: GoogleAccountMetadata,
    showAllReviews: Boolean,
    onToggleReviews: () -> Unit,
    showAllPhotos: Boolean,
    onTogglePhotos: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenLocation: (String) -> Unit,
    intelbaseLookupUrl: String
) {
    val profileUrl = google.profileUrl
        ?: google.gaiaId?.let { "https://www.google.com/maps/contrib/$it" }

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
                    text = "Google Maps",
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

            if (google.fullName.isNullOrBlank() &&
                profileUrl.isNullOrBlank() &&
                google.gaiaId.isNullOrBlank() &&
                google.avatarUrl.isNullOrBlank()
            ) {
                Text(
                    text = "No public Google Maps contributor profile was resolved for ${google.email}.",
                    color = IbMutedText,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "IntelBase may expose the contributor reviews, photos and location when its lookup page is signed in.",
                    color = IbMutedText,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            if (!google.fullName.isNullOrBlank() || !profileUrl.isNullOrBlank() || !google.avatarUrl.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!google.fullName.isNullOrBlank()) {
                            Text("Full name", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = google.fullName,
                                color = Color.White,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (!profileUrl.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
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
            } else {
                Text(
                    text = "No Google Maps reviews were returned from public sources.",
                    color = IbMutedText,
                    style = MaterialTheme.typography.bodyMedium
                )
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
                label = "Open IntelBase Google Maps lookup",
                url = intelbaseLookupUrl,
                onOpenUrl = onOpenUrl
            )
        }
    }
}

/**
 * Matches Screenshot 9: Google Play Games card with Username, ID, Title, Last Played Game, Last Active, Level.
 */
@Composable
private fun IntelBasePlayGamesCard(
    google: GoogleAccountMetadata,
    intelbaseLookupUrl: String,
    onOpenUrl: (String) -> Unit
) {
    val hasPlayGamesData = !google.playGamesUsername.isNullOrBlank() ||
        !google.playGamesId.isNullOrBlank() ||
        !google.playGamesTitle.isNullOrBlank() ||
        !google.playGamesLastGame.isNullOrBlank() ||
        !google.playGamesLastActive.isNullOrBlank() ||
        !google.playGamesLastLevelUp.isNullOrBlank() ||
        google.playGamesLevel != null ||
        !google.playGamesXp.isNullOrBlank()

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

            if (!hasPlayGamesData) {
                Text(
                    text = "No public Google Play Games profile was returned for ${google.email}.",
                    color = IbMutedText,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Open the IntelBase lookup below to load the Play Games dossier when signed in.",
                    color = IbMutedText,
                    style = MaterialTheme.typography.bodySmall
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
                        text = google.playGamesUsername?.takeIf { it.isNotBlank() } ?: "Not found",
                        color = if (google.playGamesUsername.isNullOrBlank()) IbMutedText else Color.White,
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

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!google.playGamesLastGame.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Last Played Game", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesLastGame,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (!google.playGamesLastActive.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Last Active", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesLastActive,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!google.playGamesLastLevelUp.isNullOrBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Last Level Up", color = IbMutedText, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = google.playGamesLastLevelUp,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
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
                label = "Open IntelBase Play Games lookup",
                url = intelbaseLookupUrl,
                onOpenUrl = onOpenUrl
            )
        }
    }
}

@Composable
private fun IntelBaseLookupRow(
    label: String,
    url: String,
    onOpenUrl: (String) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenUrl(url) },
        shape = RoundedCornerShape(14.dp),
        color = IbInnerRowBg,
        border = BorderStroke(1.dp, IbInnerRowBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text("↗", color = IbMutedText, fontSize = 14.sp)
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
    if (host.contains('.') && !host.contains("twitter.com")) return host

    return when (siteFallback.lowercase().trim()) {
        "google", "google maps" -> "google.com"
        "google play games", "play games" -> "play.google.com"
        "github" -> "github.com"
        "x", "twitter", "x / twitter" -> "x.com"
        "office365", "microsoft", "outlook", "skype" -> "office.com"
        "adobe" -> "adobe.com"
        "replit" -> "replit.com"
        "mozilla firefox", "firefox" -> "mozilla.org"
        "facebook" -> "facebook.com"
        "instagram" -> "instagram.com"
        "snapchat" -> "snapchat.com"
        "spotify" -> "spotify.com"
        "strava" -> "strava.com"
        "linkedin" -> "linkedin.com"
        "amazon" -> "amazon.com"
        "ebay" -> "ebay.co.uk"
        "duolingo" -> "duolingo.com"
        "myfitnesspal" -> "myfitnesspal.com"
        "canva" -> "canva.com"
        "vimeo" -> "vimeo.com"
        "wix" -> "wix.com"
        "ea", "electronic arts" -> "ea.com"
        "soundcloud" -> "soundcloud.com"
        "roblox" -> "roblox.com"
        "huggingface", "hugging face" -> "huggingface.co"
        "substack" -> "substack.com"
        "giphy" -> "giphy.com"
        "zoom" -> "zoom.us"
        "fitbit" -> "fitbit.com"
        "picarto" -> "picarto.tv"
        else -> "${siteFallback.lowercase().replace(" ", "")}.com"
    }
}

private fun normalizeDashboardDate(raw: String): String? {
    val key = EmailAttributionEngine.emailDateSortKey(raw) ?: return null
    return key.takeIf { Regex("""^\d{4}-\d{2}-\d{2}$""").matches(it) }
}

private fun formatIntelBaseDate(raw: String): String {
    val clean = normalizeDashboardDate(raw) ?: raw.trim().take(10)
    return runCatching {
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
    runCatching {
        context.startActivity(geoIntent)
    }.onFailure {
        onOpenUrl("https://www.openstreetmap.org/search?query=${Uri.encode(query)}")
    }
}
