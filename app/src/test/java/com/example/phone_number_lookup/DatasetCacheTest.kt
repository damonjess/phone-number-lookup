package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DatasetCacheTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val body = "{\"sites\":[{\"name\":\"Example\"}]}"

    @Test
    fun reusesTheBodyUntilTheTtlExpiresThenKeepsItAsAStaleFallback() {
        val dir = temp.newFolder()
        val cache = DatasetCache(dir)
        val key = DatasetCache.keyFor(OsintDatasets.WMN_URL)
        val savedAt = 1_000L

        cache.write(key, body, savedAt)

        assertEquals(body, cache.read(key, savedAt))
        assertEquals(body, cache.read(key, savedAt + DatasetCache.TTL_MS))
        assertNull(cache.read(key, savedAt + DatasetCache.TTL_MS + 1))
        assertEquals(
            body,
            cache.read(key, savedAt + DatasetCache.TTL_MS + 1, maxAgeMs = Long.MAX_VALUE)
        )
    }

    @Test
    fun theTwoWmnCopiesGetSeparateFilesEvenThoughTheyShareAFileName() {
        val cache = DatasetCache(temp.newFolder())
        val whatsMyName = DatasetCache.keyFor(OsintDatasets.WMN_URL)
        val blackbird = DatasetCache.keyFor(OsintDatasets.BLACKBIRD_WMN_URL)

        assertNotEquals(whatsMyName, blackbird)
        cache.write(whatsMyName, "{\"sites\":[]}", 10L)
        assertNull(cache.read(blackbird, 10L))
    }

    @Test
    fun missingAndCorruptFilesReadAsNull() {
        val dir = temp.newFolder()
        val cache = DatasetCache(dir)
        val key = DatasetCache.keyFor(OsintDatasets.MAIGRET_URL)

        assertNull(cache.read(key, 1L))

        File(dir, "$key.txt").writeText("not-a-timestamp\n{}")
        assertNull(cache.read(key, 1L))
    }

    @Test
    fun clearRemovesStoredCopies() {
        val dir = temp.newFolder()
        val cache = DatasetCache(dir)
        val key = DatasetCache.keyFor(OsintDatasets.SHERLOCK_URL)
        cache.write(key, body, 5L)

        cache.clear()

        assertNull(cache.read(key, 5L, maxAgeMs = Long.MAX_VALUE))
    }

    @Test
    fun aCacheWithoutADirectoryIsANoOp() {
        val cache = DatasetCache(null)
        val key = DatasetCache.keyFor(OsintDatasets.TOOKIE_URL)
        cache.write(key, body, 1L)
        assertNull(cache.read(key, 1L))
    }
}
