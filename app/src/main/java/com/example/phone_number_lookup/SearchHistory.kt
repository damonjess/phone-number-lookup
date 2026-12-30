package com.example.phone_number_lookup

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** What kind of search a saved history entry came from. */
enum class SearchKind(val label: String) {
    USERNAME("Username"),
    EMAIL("Email"),
    PHONE("Phone")
}

/** One saved search: the search text and when it ran. Results are not saved. */
data class SearchHistoryEntry(
    val id: Long,
    val kind: SearchKind,
    val value: String,
    val searchedAt: Long
)

/** A "Search again" request from the History tab to the matching search screen. */
data class HistorySearchRequest(
    val kind: SearchKind,
    val value: String,
    val nonce: Long = System.nanoTime()
)

/**
 * Local-only history of the usernames, emails and phone numbers the user has searched.
 * Nothing is uploaded. Each search text is stored once: a new search moves it to the top.
 */
class SearchHistoryStore(context: Context) {
    // Local JVM tests do not provide Android's SharedPreferences implementation. Keep a
    // process-local fallback there; on a real device this always uses private app storage.
    private val preferences: SharedPreferences? = runCatchingCancellable {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }.getOrNull()
    private var inMemoryEntries: List<SearchHistoryEntry> = emptyList()

    fun load(): List<SearchHistoryEntry> = readStored().getOrElse { inMemoryEntries }

    fun record(kind: SearchKind, rawValue: String, now: Long = System.currentTimeMillis()): List<SearchHistoryEntry> {
        val value = cleanValue(kind, rawValue)
        if (value.isBlank()) return load()
        // If the stored list cannot be read, do not overwrite it: that would lose saved entries.
        val existing = readStored().getOrNull() ?: return load()
        val withoutSame = existing.filterNot { it.kind == kind && it.value.equals(value, ignoreCase = true) }
        val nextId = maxOf(now, (existing.maxOfOrNull { it.id } ?: 0L) + 1L)
        val updated = (listOf(SearchHistoryEntry(nextId, kind, value, now)) + withoutSame)
            .sortedWith(NEWEST_FIRST)
            .take(MAX_ENTRIES)
        save(updated)
        return updated
    }

    fun delete(id: Long): List<SearchHistoryEntry> {
        val existing = readStored().getOrNull() ?: return load()
        val updated = existing.filterNot { it.id == id }
        save(updated)
        return updated
    }

    fun clear() {
        inMemoryEntries = emptyList()
        runCatchingCancellable { preferences?.edit()?.remove(KEY_ENTRIES)?.apply() }
    }

    private fun readStored(): Result<List<SearchHistoryEntry>> = runCatchingCancellable {
        if (preferences == null) return@runCatchingCancellable inMemoryEntries
        parseEntries(preferences.getString(KEY_ENTRIES, null))
    }

    private fun save(entries: List<SearchHistoryEntry>) {
        inMemoryEntries = entries
        runCatchingCancellable {
            preferences?.edit()?.putString(KEY_ENTRIES, serializeEntries(entries))?.apply()
        }
    }

    companion object {
        internal const val MAX_ENTRIES = 200
        private const val PREFS_NAME = "search_history"
        private const val KEY_ENTRIES = "entries"
        private val NEWEST_FIRST = compareByDescending<SearchHistoryEntry> { it.searchedAt }
            .thenByDescending { it.id }

        /** Reads the stored JSON. A corrupt string throws, so callers never overwrite it by accident. */
        internal fun parseEntries(stored: String?): List<SearchHistoryEntry> {
            val array = JSONArray(stored ?: "[]")
            return (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val kind = runCatchingCancellable { SearchKind.valueOf(item.optString("kind")) }.getOrNull()
                    ?: return@mapNotNull null
                val value = item.optString("value").trim()
                if (value.isEmpty()) return@mapNotNull null
                SearchHistoryEntry(
                    id = item.optLong("id"),
                    kind = kind,
                    value = value,
                    searchedAt = item.optLong("searchedAt")
                )
            }.sortedWith(NEWEST_FIRST)
        }

        internal fun serializeEntries(entries: List<SearchHistoryEntry>): String {
            val array = JSONArray()
            entries.forEach { entry ->
                array.put(JSONObject().apply {
                    put("id", entry.id)
                    put("kind", entry.kind.name)
                    put("value", entry.value)
                    put("searchedAt", entry.searchedAt)
                })
            }
            return array.toString()
        }

        /** Saved form of a search text: `@` removed from handles, emails lowercased, phones normalised. */
        internal fun cleanValue(kind: SearchKind, rawValue: String): String = when (kind) {
            SearchKind.USERNAME -> rawValue.trim().trimStart('@').trim()
            SearchKind.EMAIL -> rawValue.trim().lowercase(Locale.ROOT)
            SearchKind.PHONE -> PhoneNumberUtils.normalize(rawValue).ifBlank { rawValue.trim() }
        }
    }
}
