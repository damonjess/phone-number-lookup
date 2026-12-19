package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

object MultiEngineSearch {

    suspend fun searchAll(queries: List<String>): List<SearchResultItem> = withContext(Dispatchers.IO) {
        if (queries.isEmpty()) return@withContext emptyList()

        coroutineScope {
            queries.map { q ->
                async {
                    val ddg = runCatchingCancellable { SearchRepository.searchWeb(listOf(q)) }.getOrDefault(SearchResponse(emptyList()))
                    val brave = runCatchingCancellable { OpenWebOsintScraper.scrapeBraveHtml(q) }.getOrDefault(emptyList())
                    val bing = runCatchingCancellable { OpenWebOsintScraper.scrapeBingHtml(q) }.getOrDefault(emptyList())

                    (ddg.results + brave + bing).map { item ->
                        item.copy(
                            title = decodeHtml(item.title),
                            snippet = decodeHtml(item.snippet)
                        )
                    }
                }
            }.awaitAll()
                .flatten()
                .distinctBy { it.url.lowercase().trimEnd('/') }
        }
    }

    private fun decodeHtml(text: String): String {
        if (text.isBlank()) return text
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""&#0*(\d+);""")) { m ->
                m.groupValues[1].toIntOrNull(10)?.toChar()?.toString() ?: ""
            }
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
