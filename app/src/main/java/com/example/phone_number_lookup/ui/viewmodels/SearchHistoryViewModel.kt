package com.example.phone_number_lookup.ui.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.phone_number_lookup.SearchHistoryEntry
import com.example.phone_number_lookup.SearchHistoryStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SearchHistoryViewModel(application: Application) : AndroidViewModel(application) {

    private val store = SearchHistoryStore(application)
    private val _entries = MutableStateFlow<List<SearchHistoryEntry>>(emptyList())
    val entries: StateFlow<List<SearchHistoryEntry>> = _entries.asStateFlow()

    init {
        refresh()
    }

    /** Re-reads the store so searches made on the other tabs show when this tab opens. */
    fun refresh() {
        _entries.value = store.load()
    }

    fun delete(id: Long) {
        _entries.value = store.delete(id)
    }

    fun clear() {
        store.clear()
        _entries.value = emptyList()
    }
}
