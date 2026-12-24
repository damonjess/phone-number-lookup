package com.example.phone_number_lookup.ui.components

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.phone_number_lookup.OsintDatasets
import com.example.phone_number_lookup.OsintDork
import com.example.phone_number_lookup.openNonWebLink

/** A label/value pair. Values stay right-aligned so long lists of metadata can be scanned. */
@Composable
fun ResultRow(label: String, value: String, mono: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 0.6.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            softWrap = true,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(Space.md))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = if (mono) FontFamily.Monospace else null,
            textAlign = TextAlign.End,
            softWrap = true,
            modifier = Modifier.weight(1.35f),
        )
    }
}

@Composable
fun OsintToolSectionCard(
    toolTitle: String,
    subtitle: String,
    containerColor: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    SectionCard(
        title = toolTitle,
        subtitle = subtitle,
        tone = toneFor(containerColor),
        content = content,
    )
}

/** Green only for a checked match; walls and missing profiles must not look like one. */
private fun statusTone(status: String): Tone = when {
    status.startsWith("Blocked", ignoreCase = true) -> Tone.DANGER
    status.startsWith("Not found", ignoreCase = true) ||
        status.startsWith("Unavailable", ignoreCase = true) -> Tone.WARNING
    status.contains("unverified", ignoreCase = true) -> Tone.INFO
    status.startsWith("Matched", ignoreCase = true) ||
        status.contains("Registered response", ignoreCase = true) -> Tone.ACCENT
    else -> Tone.NEUTRAL
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OsintResultCard(
    site: String,
    source: String,
    verificationStatus: String,
    confidence: String,
    evidence: String,
    isRechecking: Boolean,
    onClick: () -> Unit,
    onRecheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = site,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    softWrap = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.sm))
                Pill(
                    source.removePrefix("Python: ").removeSuffix(" upstream"),
                    tone = Tone.INFO,
                )
            }

            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (verificationStatus.isNotBlank()) {
                    Pill(verificationStatus, tone = statusTone(verificationStatus))
                }
                if (confidence.isNotBlank()) {
                    Text(
                        text = confidence,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = true,
                    )
                }
            }

            if (evidence.isNotBlank()) {
                Text(
                    text = evidence,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    softWrap = true,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(top = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onRecheck,
                    enabled = !isRechecking,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (isRechecking) "Rechecking…" else "Recheck",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
fun NumberedLinksHubCard(
    title: String,
    links: List<Pair<String, String>>, // Pair(Label, URL)
    onExportPdf: (() -> Unit)? = null
) {
    val distinctLinks = remember(links) {
        links.filter { it.second.startsWith("http") || it.second.startsWith("viber://") }
            .distinctBy { it.second }
    }
    if (distinctLinks.isEmpty() && onExportPdf == null) return

    val context = LocalContext.current
    val visitedUrls = remember(distinctLinks) { mutableStateListOf<String>() }

    SectionCard(
        title = title,
        subtitle = "Numbered queue · ${visitedUrls.size}/${distinctLinks.size} opened",
        tone = Tone.NEUTRAL,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Space.sm)
        ) {
            if (distinctLinks.isNotEmpty()) {
                val nextPair = distinctLinks.firstOrNull { it.second !in visitedUrls }
                AppButton(
                    text = nextPair?.let { "Open next #${distinctLinks.indexOf(it) + 1}" } ?: "All opened",
                    onClick = {
                        nextPair?.let { (_, url) ->
                            if (url !in visitedUrls) visitedUrls.add(url)
                            openUrl(context, url)
                        }
                    },
                    enabled = nextPair != null,
                    modifier = Modifier.weight(1f),
                )
                AppButton(
                    text = "Copy list",
                    onClick = {
                        val formatted = distinctLinks.mapIndexed { i, (label, url) ->
                            "${i + 1}\t$label\t$url"
                        }.joinToString("\n")
                        copyToClipboard(context, "OSINT Links", formatted)
                    },
                    subdued = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (onExportPdf != null) {
            Spacer(Modifier.height(Space.sm))
            AppButton(
                text = "Export PDF report",
                onClick = onExportPdf,
                subdued = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (distinctLinks.isNotEmpty()) {
            Spacer(Modifier.height(Space.md))
            distinctLinks.take(40).forEachIndexed { index, (label, url) ->
                val isVisited = url in visitedUrls
                Surface(
                    onClick = {
                        if (!isVisited) visitedUrls.add(url)
                        openUrl(context, url)
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isVisited) 0.4f else 0.7f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Pill("#${index + 1}", tone = if (isVisited) Tone.NEUTRAL else Tone.ACCENT)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                softWrap = true
                            )
                            Text(
                                text = url,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                softWrap = true,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        Spacer(Modifier.width(Space.sm))
                        Text(
                            text = if (isVisited) "✓" else "↗",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isVisited) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            if (distinctLinks.size > 40) {
                Text(
                    "+${distinctLinks.size - 40} more links in the PDF report",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    softWrap = true,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

@Composable
fun DorkLauncherCard(
    title: String,
    subtitle: String,
    dorks: List<OsintDork>,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer
) {
    if (dorks.isEmpty()) return
    val context = LocalContext.current
    SectionCard(
        title = title,
        subtitle = subtitle,
        tone = toneFor(containerColor),
    ) {
        dorks.forEach { dork ->
            Surface(
                onClick = { openUrl(context, dork.url) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Pill(dork.toolSource, tone = Tone.ACCENT)
                        Text(
                            text = "Open in-app ↗",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = dork.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        softWrap = true
                    )
                    Text(
                        text = dork.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = true
                    )
                }
            }
        }
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
}

fun sanitizeUrlForOpening(url: String): String {
    val trimmed = url.trim()
    if (trimmed.startsWith("viber://") || trimmed.startsWith("tel:")) return trimmed
    // Evidence URLs can target a specific issue, comment, or review. Keep the full path.
    OsintDatasets.preserveSourceUrl(trimmed)?.let { return it }
    return OsintDatasets.cleanProfileUrl("", trimmed)
}

fun openUrl(context: Context, url: String) {
    try {
        val targetUrl = OsintDatasets.cleanProfileUrl("", url)
        val sanitized = sanitizeUrlForOpening(targetUrl)
        if (sanitized.startsWith("http://") || sanitized.startsWith("https://")) {
            // Keep all HTTP/HTTPS searches, dorks, and profiles native inside the app!
            com.example.phone_number_lookup.NativeWebScraper.openInApp(sanitized)
        } else if (!openNonWebLink(context, sanitized)) {
            Toast.makeText(context, "No app available to handle this link", Toast.LENGTH_SHORT).show()
        }
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app available to handle this link", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, "Could not open link: ${e.localizedMessage ?: "Unknown error"}", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Opens a site that blocked an automated probe in the device browser's Custom Tab, so it uses
 * the real signed-in browser session. Falls back to the in-app browser when Custom Tabs is
 * unavailable.
 */
fun openBlockedSiteInCustomTab(context: Context, url: String) {
    val sanitized = sanitizeUrlForOpening(OsintDatasets.cleanProfileUrl("", url))
    if (!sanitized.startsWith("http://") && !sanitized.startsWith("https://")) {
        openUrl(context, url)
        return
    }
    // Adult sites use the in-app browser so the proxy website can load them past age walls.
    if (com.example.phone_number_lookup.AdultLinkPolicy.isAdultUrl(sanitized)) {
        openUrl(context, sanitized)
        return
    }
    try {
        CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
            .launchUrl(context, Uri.parse(sanitized))
    } catch (_: Exception) {
        openUrl(context, sanitized)
    }
}
