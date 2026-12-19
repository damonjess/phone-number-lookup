package com.example.phone_number_lookup

import java.io.File
import java.security.MessageDigest

/**
 * On-disk copy of the downloaded site databases.
 *
 * The merged lists are several megabytes of JSON and change slowly, so downloading them on every
 * launch made the first scan of a session wait on GitHub. A copy is reused for [TTL_MS]; when a
 * download fails, an expired copy is still returned so the tab keeps working offline instead of
 * reporting an empty database.
 */
class DatasetCache(private val dir: File?) {

    /** The stored body, but only when it was saved no longer than [maxAgeMs] ago. */
    fun read(key: String, nowMs: Long, maxAgeMs: Long = TTL_MS): String? {
        val file = fileFor(key) ?: return null
        if (!file.isFile) return null
        return runCatchingCancellable {
            val reader = file.bufferedReader()
            val savedAt = reader.readLine()?.trim()?.toLongOrNull() ?: return@runCatchingCancellable null
            val body = reader.use { it.readText() }
            if (body.isBlank()) return@runCatchingCancellable null
            if (nowMs - savedAt > maxAgeMs) return@runCatchingCancellable null
            body
        }.getOrNull()
    }

    fun write(key: String, body: String, nowMs: Long) {
        val file = fileFor(key) ?: return
        runCatchingCancellable {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText("$nowMs\n$body")
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    fun clear() {
        dir?.listFiles()?.forEach { runCatchingCancellable { it.delete() } }
    }

    private fun fileFor(key: String): File? {
        val root = dir ?: return null
        if (key.isBlank()) return null
        return File(root, "$key.txt")
    }

    companion object {
        const val TTL_MS = 7L * 24 * 60 * 60 * 1000

        /** Stable file name for a URL, so each dataset URL keeps its own cached copy. */
        fun keyFor(url: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(url.toByteArray(Charsets.UTF_8))
            return digest.take(10).joinToString("") { "%02x".format(it) }
        }
    }
}
