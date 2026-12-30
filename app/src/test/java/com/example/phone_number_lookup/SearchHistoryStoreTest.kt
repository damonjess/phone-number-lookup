package com.example.phone_number_lookup

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryStoreTest {

    private fun newStore() = SearchHistoryStore(Application())

    @Test
    fun recordsUsernamesEmailsAndPhonesNewestFirst() {
        val store = newStore()
        store.record(SearchKind.USERNAME, "damonjess", now = 1_000L)
        store.record(SearchKind.EMAIL, "Someone@Example.com", now = 2_000L)
        store.record(SearchKind.PHONE, "020 7946 0958", now = 3_000L)

        val entries = store.load()
        assertEquals(3, entries.size)
        assertEquals(SearchKind.PHONE, entries[0].kind)
        assertEquals("+442079460958", entries[0].value)
        assertEquals(SearchKind.EMAIL, entries[1].kind)
        assertEquals("someone@example.com", entries[1].value)
        assertEquals(SearchKind.USERNAME, entries[2].kind)
        assertEquals("damonjess", entries[2].value)
    }

    @Test
    fun cleansInputBeforeSaving() {
        val store = newStore()
        store.record(SearchKind.USERNAME, "  @damonjess  ", now = 1_000L)
        store.record(SearchKind.EMAIL, "  Damon@Example.COM ", now = 2_000L)
        store.record(SearchKind.PHONE, "020 7946 0958", now = 3_000L)
        assertEquals(
            listOf("+442079460958", "damon@example.com", "damonjess"),
            store.load().map { it.value }
        )
    }

    @Test
    fun blankSearchIsNotSaved() {
        val store = newStore()
        store.record(SearchKind.USERNAME, "   ", now = 1_000L)
        store.record(SearchKind.USERNAME, "@", now = 2_000L)
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun searchingTheSameValueAgainMovesItToTheTopWithoutDuplicates() {
        val store = newStore()
        store.record(SearchKind.USERNAME, "alice", now = 1_000L)
        store.record(SearchKind.EMAIL, "bob@example.com", now = 2_000L)
        store.record(SearchKind.USERNAME, "ALICE", now = 3_000L)

        val entries = store.load()
        assertEquals(2, entries.size)
        assertEquals("ALICE", entries[0].value)
        assertEquals(3_000L, entries[0].searchedAt)
        assertEquals("bob@example.com", entries[1].value)
    }

    @Test
    fun samePhoneInAnotherFormatIsOneEntry() {
        val store = newStore()
        store.record(SearchKind.PHONE, "020 7946 0958", now = 1_000L)
        store.record(SearchKind.PHONE, "+44 20 7946 0958", now = 2_000L)

        val entries = store.load()
        assertEquals(1, entries.size)
        assertEquals("+442079460958", entries[0].value)
        assertEquals(2_000L, entries[0].searchedAt)
    }

    @Test
    fun sameTextForTwoKindsStaysSeparate() {
        val store = newStore()
        store.record(SearchKind.USERNAME, "alice", now = 1_000L)
        store.record(SearchKind.EMAIL, "alice@example.com", now = 2_000L)
        store.record(SearchKind.USERNAME, "alice@example.com", now = 3_000L)

        assertEquals(3, store.load().size)
    }

    @Test
    fun keepsOnlyTheNewestEntries() {
        val store = newStore()
        val total = SearchHistoryStore.MAX_ENTRIES + 5
        for (i in 1..total) {
            store.record(SearchKind.USERNAME, "user$i", now = 1_000L + i)
        }

        val entries = store.load()
        assertEquals(SearchHistoryStore.MAX_ENTRIES, entries.size)
        assertEquals("user$total", entries.first().value)
        assertEquals("user6", entries.last().value)
    }

    @Test
    fun storedJsonRoundTripsAndSkipsBrokenRows() {
        val entries = listOf(
            SearchHistoryEntry(3L, SearchKind.EMAIL, "a@b.com", 30L),
            SearchHistoryEntry(2L, SearchKind.USERNAME, "alice", 20L),
            SearchHistoryEntry(1L, SearchKind.PHONE, "+442079460958", 10L)
        )
        assertEquals(entries, SearchHistoryStore.parseEntries(SearchHistoryStore.serializeEntries(entries)))

        val mixed = """[
            {"id":1,"kind":"USERNAME","value":"alice","searchedAt":10},
            {"id":2,"kind":"NOPE","value":"x","searchedAt":20},
            {"id":3,"kind":"EMAIL","value":"  ","searchedAt":30}
        ]"""
        assertEquals(listOf("alice"), SearchHistoryStore.parseEntries(mixed).map { it.value })
    }

    @Test
    fun unreadableStoredJsonIsReportedAsFailure() {
        assertTrue(runCatchingCancellable { SearchHistoryStore.parseEntries("{not json") }.isFailure)
        assertTrue(SearchHistoryStore.parseEntries(null).isEmpty())
        assertTrue(SearchHistoryStore.parseEntries("[]").isEmpty())
    }

    @Test
    fun deleteRemovesOneEntryAndClearRemovesAll() {
        val store = newStore()
        store.record(SearchKind.USERNAME, "alice", now = 1_000L)
        store.record(SearchKind.PHONE, "020 7946 0958", now = 2_000L)

        val first = store.load().first()
        val left = store.delete(first.id)
        assertEquals(1, left.size)
        assertEquals("alice", left[0].value)

        store.clear()
        assertTrue(store.load().isEmpty())
    }
}
