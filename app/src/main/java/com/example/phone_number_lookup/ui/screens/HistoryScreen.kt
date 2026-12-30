package com.example.phone_number_lookup.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.phone_number_lookup.SearchHistoryEntry
import com.example.phone_number_lookup.SearchKind
import com.example.phone_number_lookup.ui.components.Notice
import com.example.phone_number_lookup.ui.components.Pill
import com.example.phone_number_lookup.ui.components.ScreenHeader
import com.example.phone_number_lookup.ui.components.SectionCard
import com.example.phone_number_lookup.ui.components.SegmentedTabs
import com.example.phone_number_lookup.ui.components.Space
import com.example.phone_number_lookup.ui.components.Tone
import com.example.phone_number_lookup.ui.viewmodels.SearchHistoryViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val HISTORY_FILTERS = listOf("All", "Usernames", "Emails", "Phones")

private fun kindForFilter(filter: Int): SearchKind? = when (filter) {
    1 -> SearchKind.USERNAME
    2 -> SearchKind.EMAIL
    3 -> SearchKind.PHONE
    else -> null
}

@Composable
fun HistoryScreen(
    onSearchAgain: (SearchKind, String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SearchHistoryViewModel = viewModel(),
) {
    val entries by viewModel.entries.collectAsState()
    // Searches run on the other tabs, so re-read the store each time this tab opens.
    LaunchedEffect(Unit) { viewModel.refresh() }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    val formatter = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }
    val kindFilter = kindForFilter(filter)
    val shown = entries.filter { kindFilter == null || it.kind == kindFilter }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        ScreenHeader(
            eyebrow = "History",
            title = "Your saved searches",
            subtitle = "Usernames, emails and phone numbers you searched. Saved on this phone only.",
        )

        if (entries.isEmpty()) {
            Notice(
                "No saved searches yet. A username, email or phone number is saved here when you start a search.",
                tone = Tone.NEUTRAL,
            )
        } else {
            SegmentedTabs(
                options = HISTORY_FILTERS,
                selectedIndex = filter,
                onSelect = { filter = it },
                modifier = Modifier.padding(bottom = Space.xs),
            )

            // The clear button stays near the top, so it is always in reach, even with 200 entries.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (kindFilter == null) {
                        "${entries.size} saved · newest first"
                    } else {
                        "${shown.size} of ${entries.size} shown"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { showClearDialog = true },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("Clear history", style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(Space.xs))

            SectionCard(
                title = "Search history",
                subtitle = "Saved on this phone only · tap Search again to run it again",
                tone = Tone.NEUTRAL,
            ) {
                if (shown.isEmpty()) {
                    Text(
                        text = "No ${kindFilter?.label?.lowercase() ?: "saved"} searches saved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = Space.sm),
                    )
                }
                shown.forEach { entry ->
                    HistoryRow(
                        entry = entry,
                        dateLabel = formatter.format(Date(entry.searchedAt)),
                        onSearchAgain = { onSearchAgain(entry.kind, entry.value) },
                        onDelete = { viewModel.delete(entry.id) },
                    )
                }
            }
            Spacer(Modifier.height(Space.xl))
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear search history?") },
            text = {
                Text(
                    "This removes every username, email and phone number in this history list from this phone. " +
                        "Notes you saved in the Phone tab are not removed. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clear()
                    showClearDialog = false
                }) { Text("Clear history") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            },
        )
    }
}

private fun historyKindTone(kind: SearchKind): Tone = when (kind) {
    SearchKind.USERNAME -> Tone.ACCENT
    SearchKind.EMAIL -> Tone.INFO
    SearchKind.PHONE -> Tone.WARNING
}

@Composable
private fun HistoryRow(
    entry: SearchHistoryEntry,
    dateLabel: String,
    onSearchAgain: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(entry.kind.label.uppercase(), tone = historyKindTone(entry.kind))
                Spacer(Modifier.width(Space.sm))
                Text(
                    text = entry.value,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                    softWrap = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = dateLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(
                    onClick = onSearchAgain,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) { Text("Search again", style = MaterialTheme.typography.labelMedium) }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) { Text("Delete", style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}
