package com.example.phone_number_lookup.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.phone_number_lookup.ScanEtaTracker
import com.example.phone_number_lookup.estimateFinishingRemainingMillis
import com.example.phone_number_lookup.formatScanTimeLeft
import com.example.phone_number_lookup.formatScanTimeLeftUpTo
import kotlinx.coroutines.delay

/** One spacing scale, so paddings stop being invented per screen. */
object Space {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** What a section is for, not what colour it happens to be. */
enum class Tone { ACCENT, INFO, WARNING, DANGER, NEUTRAL }

@Composable
fun Tone.color(): Color = when (this) {
    Tone.ACCENT -> MaterialTheme.colorScheme.primary
    Tone.INFO -> MaterialTheme.colorScheme.secondary
    Tone.WARNING -> MaterialTheme.colorScheme.tertiary
    Tone.DANGER -> MaterialTheme.colorScheme.error
    Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Maps the old per-section container colour onto the new tone vocabulary. */
@Composable
fun toneFor(containerColor: Color): Tone {
    val colors = MaterialTheme.colorScheme
    return when (containerColor) {
        colors.errorContainer -> Tone.DANGER
        colors.tertiaryContainer -> Tone.WARNING
        colors.secondaryContainer -> Tone.INFO
        colors.primaryContainer -> Tone.ACCENT
        else -> Tone.NEUTRAL
    }
}

/**
 * Faint engineering grid with a phosphor wash at the top. Static drawing, so it costs nothing
 * while scrolling, but it gives every screen the same console backdrop.
 */
@Composable
fun CyberBackdrop(modifier: Modifier = Modifier) {
    val gridColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.045f)
    val wash = MaterialTheme.colorScheme.primary.copy(alpha = 0.07f)
    Canvas(modifier = modifier.fillMaxSize()) {
        val step = 44.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            x += step
        }
        var y = 0f
        while (y < size.height) {
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            y += step
        }
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(wash, Color.Transparent),
                startY = 0f,
                endY = size.height * 0.4f,
            )
        )
    }
}

/**
 * The one page header: a terminal prompt, the page name in monospace, and a single line of
 * orientation. The short neon rule underneath replaces a decorative divider.
 */
@Composable
fun ScreenHeader(
    title: String,
    subtitle: String,
    eyebrow: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = Space.sm, bottom = Space.xl)
    ) {
        if (eyebrow != null) {
            Text(
                text = "> ${eyebrow.uppercase()}",
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 2.sp,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(Space.xs + 2.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(Space.sm))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Space.md))
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(2.dp)
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}

/**
 * Every section is a console panel: dark surface, a dim neon border in its semantic tone, and a
 * `//` marker instead of a tinted background.
 */
@Composable
fun SectionCard(
    title: String,
    subtitle: String? = null,
    tone: Tone = Tone.ACCENT,
    content: @Composable ColumnScope.() -> Unit,
) {
    val accent = tone.color()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.22f)),
    ) {
        Column(modifier = Modifier.padding(Space.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "//",
                    style = MaterialTheme.typography.titleMedium,
                    color = accent,
                )
                Spacer(Modifier.width(Space.sm))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(accent.copy(alpha = 0.7f))
                )
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Spacer(Modifier.height(Space.md + 2.dp))
            content()
        }
    }
}

/** A bracketed metadata tag: `[ MATCHED ]`. */
@Composable
fun Pill(
    text: String,
    tone: Tone = Tone.NEUTRAL,
    mono: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val color = tone.color()
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraSmall,
        color = color.copy(alpha = 0.08f),
        contentColor = color,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Text(
            text = "[ $text ]",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = if (mono) FontFamily.Monospace else null,
            softWrap = true,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

/** Inline feedback (errors, empty states, caveats) with a signal left edge. */
@Composable
fun Notice(
    text: String,
    tone: Tone = Tone.INFO,
    modifier: Modifier = Modifier,
) {
    val color = tone.color()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraSmall,
        color = color.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.2f)),
    ) {
        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(16.dp)
                    .background(color)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                softWrap = true,
            )
        }
    }
}

/** A quiet in-card heading that separates groups of rows without shouting. */
@Composable
fun SubHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = "> ${text.uppercase()}",
        style = MaterialTheme.typography.labelSmall,
        letterSpacing = 1.4.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = Space.md, bottom = 6.dp),
    )
}

@Composable
fun LoadingRow(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            softWrap = true,
        )
    }
}

/**
 * Time left for a running scan. It ticks twice a second and follows the real progress.
 * Pass [nominalTotalMs] only for a scan that has no step count, as a rough guide.
 * When the counted checks are done but the scan is still finishing a step with a known
 * time cap (for example the Python tools), pass [finishingCapMs] and [finishingExtraMs].
 */
@Composable
fun ScanTimeLeft(
    startedAt: Long,
    done: Int = 0,
    total: Int = 0,
    modifier: Modifier = Modifier,
    nominalTotalMs: Long? = null,
    finishingCapMs: Long? = null,
    finishingExtraMs: Long = 0L,
) {
    if (startedAt <= 0L) return
    val tracker = remember(startedAt) { ScanEtaTracker() }
    var now by remember(startedAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500L)
        }
    }
    val countedDone = total > 0 && done >= total
    val remaining = tracker.estimate(startedAt, done, total, now, nominalTotalMs)
    val text = if (countedDone && finishingCapMs != null && finishingCapMs > 0L) {
        val left = estimateFinishingRemainingMillis(
            startedAt = startedAt,
            countedFinishedAt = tracker.countedFinishedAt,
            finishingCapMs = finishingCapMs,
            finishingExtraMs = finishingExtraMs,
            now = now,
        )
        formatScanTimeLeftUpTo(left.takeIf { it > 0L })
    } else {
        formatScanTimeLeft(remaining, finished = countedDone)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    )
}

/**
 * The shared scan progress bar. The percentage comes from the checks that finished, and
 * the time left comes from [ScanTimeLeft]. While a scan finishes its Python or API step
 * after the counted checks, pass [finishingCapMs] and [finishingExtraMs] so the time
 * left stays honest.
 */
@Composable
fun ScanProgressBar(
    done: Int,
    total: Int,
    label: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    startedAt: Long? = null,
    finishingCapMs: Long? = null,
    finishingExtraMs: Long = 0L,
) {
    val safeTotal = total.coerceAtLeast(0)
    val safeDone = if (safeTotal > 0) done.coerceIn(0, safeTotal) else 0
    val fraction = if (safeTotal > 0) safeDone.toFloat() / safeTotal.toFloat() else 0f
    // Truncate, so 100% is only shown when every counted check finished.
    val percent = if (safeTotal > 0 && safeDone >= safeTotal) 100 else (fraction * 100f).toInt()
    Column(modifier = modifier.fillMaxWidth().padding(vertical = Space.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                softWrap = true,
            )
            Spacer(Modifier.width(Space.sm))
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (startedAt != null && startedAt > 0L) {
            Spacer(Modifier.height(2.dp))
            ScanTimeLeft(
                startedAt = startedAt,
                done = safeDone,
                total = safeTotal,
                finishingCapMs = finishingCapMs,
                finishingExtraMs = finishingExtraMs,
            )
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        if (detail != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                softWrap = true,
            )
        }
    }
}

/** The one search field used by all three screens. */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: @Composable (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontFamily = FontFamily.Monospace) },
        placeholder = { Text(placeholder) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        textStyle = MaterialTheme.typography.bodyLarge,
        trailingIcon = trailing,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            cursorColor = MaterialTheme.colorScheme.primary,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
        ),
    )
}

/** Primary action: sharp neon block for the main move, outlined signal for the rest. */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    subdued: Boolean = false,
) {
    val shape = MaterialTheme.shapes.small
    val padding = PaddingValues(horizontal = 16.dp, vertical = 13.dp)
    val label = text.uppercase()
    if (subdued) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            shape = shape,
            contentPadding = padding,
            border = BorderStroke(
                1.dp,
                if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant
            ),
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    } else {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            shape = shape,
            contentPadding = padding,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Segmented control for mode switches (Username / Email / Domain, scan depth).
 * [fitOneLine] keeps every label on one line: tighter spacing, and the text shrinks a
 * little when the row is full (for example the five main tabs on a narrow phone).
 */
@Composable
fun SegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fitOneLine: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surface)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Surface(
                onClick = { onSelect(index) },
                shape = MaterialTheme.shapes.extraSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier.padding(vertical = 9.dp, horizontal = if (fitOneLine) 2.dp else 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label.uppercase(),
                        style = if (fitOneLine) {
                            MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.2.sp)
                        } else {
                            MaterialTheme.typography.labelMedium
                        },
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        softWrap = !fitOneLine,
                        maxLines = if (fitOneLine) 1 else Int.MAX_VALUE,
                        autoSize = if (fitOneLine) {
                            TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 11.sp, stepSize = 0.5.sp)
                        } else {
                            null
                        },
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Small value + caption block, used for at-a-glance numbers. */
@Composable
fun StatTile(
    value: String,
    label: String,
    tone: Tone = Tone.ACCENT,
    modifier: Modifier = Modifier,
) {
    val color = tone.color()
    val valueStyle = when {
        value.length > 10 -> MaterialTheme.typography.titleSmall
        value.length > 6 -> MaterialTheme.typography.titleMedium
        else -> MaterialTheme.typography.titleLarge
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.05f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.22f)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(
                text = value,
                style = valueStyle,
                color = color,
                softWrap = true,
            )
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                softWrap = true,
            )
        }
    }
}
