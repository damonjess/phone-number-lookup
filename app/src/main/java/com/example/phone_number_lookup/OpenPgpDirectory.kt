package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Extra OpenPGP key sources: keys.openpgp.org (verified email keys) and the
 * Web Key Directory (WKD) published by the email domain. Both are free and
 * need no key. Ubuntu's keyserver is still queried by IdentityEnricher.
 */
object OpenPgpDirectory {
    private const val UA = "PhoneNumberLookup/1.0 (Android OSINT app)"
    private const val MAX_KEY_BYTES = 131_072
    private const val CACHE_TTL_MS = 30L * 60 * 1000
    private val cache = ConcurrentHashMap<String, Pair<Long, List<PgpKeyRecord>>>()

    suspend fun lookup(email: String): List<PgpKeyRecord> = withContext(Dispatchers.IO) {
        val clean = email.trim().lowercase(Locale.ROOT)
        if ('@' !in clean) return@withContext emptyList()
        cache[clean]?.let { (savedAt, value) ->
            if (System.currentTimeMillis() - savedAt < CACHE_TTL_MS) return@withContext value
        }
        val combined = coroutineScope {
            val openpgpOrgDef = async { fetchKeysOpenPgpOrg(clean) }
            val wkdDef = async { fetchWkd(clean) }
            (openpgpOrgDef.await() + wkdDef.await())
                .distinctBy { "${it.source}|${it.keyId}" }
        }
        if (combined.isNotEmpty()) cache[clean] = System.currentTimeMillis() to combined
        combined
    }

    private fun fetchKeysOpenPgpOrg(email: String): List<PgpKeyRecord> {
        val url = "https://keys.openpgp.org/pks/lookup?op=index&search=${ScanHttp.encode(email)}&options=mr"
        val response = ScanHttp.get(
            url,
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "text/plain", "User-Agent" to UA),
            maxBodyChars = 200_000
        )
        if (!response.isOk || response.body.isBlank()) return emptyList()
        if (response.body.contains("No key found", ignoreCase = true)) return emptyList()
        return IdentityEnricher.parsePgpMachineReadable(response.body, source = "keys.openpgp.org")
    }

    private suspend fun fetchWkd(email: String): List<PgpKeyRecord> = coroutineScope {
        val at = email.lastIndexOf('@')
        if (at <= 0) return@coroutineScope emptyList()
        val local = email.substring(0, at)
        val domain = email.substring(at + 1).trim().lowercase(Locale.ROOT)
        if (domain.isBlank() || '.' !in domain) return@coroutineScope emptyList()
        val hash = wkdHash(local)
        val urls = listOf(
            "https://openpgpkey.$domain/.well-known/openpgpkey/$domain/hu/$hash",
            "https://$domain/.well-known/openpgpkey/hu/$hash"
        )
        val results = urls.map { url ->
            async {
                val bytes = fetchBinary(url)
                if (bytes == null || bytes.isEmpty()) null
                else parseBinaryKey(bytes)?.copy(source = "WKD ($domain)")
            }
        }.awaitAll()
        results.filterNotNull().firstOrNull()?.let { listOf(it) } ?: emptyList()
    }

    internal fun wkdHash(localPart: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(localPart.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        return zbase32(digest)
    }

    /** Z-Base-32 encoding used by RFC 8463 Web Key Directory hashes. */
    internal fun zbase32(bytes: ByteArray): String {
        val alphabet = "ybndrfg8ejkmcpqxot1uwisza345h769"
        val out = StringBuilder()
        var bits = 0
        var value = 0
        for (byte in bytes) {
            value = (value shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                out.append(alphabet[(value shr bits) and 31])
            }
        }
        if (bits > 0) {
            out.append(alphabet[(value shl (5 - bits)) and 31])
        }
        return out.toString()
    }

    private fun fetchBinary(url: String): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3_000
                readTimeout = 4_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/octet-stream, application/pgp-keys, */*")
            }
            val conn = connection ?: return null
            val code = conn.responseCode
            if (code != 200) return null
            val input = conn.inputStream
            input.use { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (total < MAX_KEY_BYTES) {
                    val n = stream.read(buffer, 0, minOf(buffer.size, MAX_KEY_BYTES - total))
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    total += n
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatchingCancellable { connection?.disconnect() }
        }
    }

    /**
     * Reads the public-key packet and user IDs from a binary OpenPGP transferable key.
     * Supports version 4 keys, which are what WKD servers publish today.
     */
    internal fun parseBinaryKey(bytes: ByteArray): PgpKeyRecord? {
        var index = 0
        var keyId: String? = null
        var created: String? = null
        val uids = mutableListOf<String>()
        while (index < bytes.size) {
            val first = bytes[index].toInt() and 0xFF
            if ((first and 0x80) == 0) break
            index++
            val newFormat = (first and 0x40) != 0
            val tag: Int
            var length = 0
            if (newFormat) {
                tag = first and 0x3F
                if (index >= bytes.size) break
                val l1 = bytes[index++].toInt() and 0xFF
                length = when {
                    l1 < 192 -> l1
                    l1 < 224 -> {
                        if (index >= bytes.size) break
                        val l2 = bytes[index++].toInt() and 0xFF
                        ((l1 - 192) shl 8) + l2 + 192
                    }
                    l1 == 255 -> {
                        if (index + 4 > bytes.size) break
                        val value = readUInt(bytes, index, 4)
                        index += 4
                        value.toInt()
                    }
                    else -> break // Partial body lengths are not used for key or UID packets.
                }
            } else {
                tag = (first shr 2) and 0x0F
                when (first and 0x03) {
                    0 -> {
                        if (index >= bytes.size) break
                        length = bytes[index++].toInt() and 0xFF
                    }
                    1 -> {
                        if (index + 2 > bytes.size) break
                        length = readUInt(bytes, index, 2).toInt()
                        index += 2
                    }
                    2 -> {
                        if (index + 4 > bytes.size) break
                        length = readUInt(bytes, index, 4).toInt()
                        index += 4
                    }
                    else -> break
                }
            }
            if (length < 0 || index + length > bytes.size) break
            val body = bytes.copyOfRange(index, index + length)
            index += length
            if (tag == 6 && keyId == null) {
                if (body.size >= 6 && (body[0].toInt() and 0xFF) == 4) {
                    val timestamp = readUInt(body, 1, 4)
                    created = formatEpoch(timestamp)
                    val prefix = byteArrayOf(
                        0x99.toByte(),
                        ((body.size shr 8) and 0xFF).toByte(),
                        (body.size and 0xFF).toByte()
                    )
                    val fingerprint = MessageDigest.getInstance("SHA-1")
                        .digest(prefix + body)
                    keyId = fingerprint.takeLast(8).joinToString("") { "%02X".format(it) }
                }
            } else if (tag == 13 && keyId != null) {
                val uid = String(body, Charsets.UTF_8).trim()
                if (uid.isNotEmpty() && uid !in uids) uids += uid
            }
        }
        val id = keyId ?: return null
        return PgpKeyRecord(
            keyId = id,
            createdDate = created,
            uids = uids.take(6),
            source = "WKD"
        )
    }

    private fun readUInt(bytes: ByteArray, offset: Int, count: Int): Long {
        var value = 0L
        for (i in 0 until count) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }

    private fun formatEpoch(epochSeconds: Long): String? = runCatchingCancellable {
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        formatter.timeZone = TimeZone.getTimeZone("UTC")
        formatter.format(Date(epochSeconds * 1000L))
    }.getOrNull()
}
