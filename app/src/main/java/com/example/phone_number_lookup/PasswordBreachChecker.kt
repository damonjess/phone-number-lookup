package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

data class PwnedPasswordResult(
    val checked: Boolean = false,
    val pwned: Boolean = false,
    val count: Long = 0L,
    val message: String? = null
)

/**
 * Checks a password against Have I Been Pwned's Pwned Passwords range API.
 * The password never leaves the device: only the first 5 hex characters of its
 * SHA-1 hash are sent. The service is free, keyless and uses k-anonymity.
 */
object PasswordBreachChecker {
    private const val RANGE_ENDPOINT = "https://api.pwnedpasswords.com/range/"

    suspend fun check(password: String): PwnedPasswordResult = withContext(Dispatchers.IO) {
        if (password.isEmpty()) {
            return@withContext PwnedPasswordResult(message = "Enter a password to check.")
        }
        val hash = sha1Hex(password)
        val prefix = hash.take(5)
        val suffix = hash.drop(5)
        val response = ScanHttp.get(
            url = "$RANGE_ENDPOINT$prefix",
            timeoutMs = 12_000,
            headers = mapOf(
                "Add-Padding" to "true",
                "Accept" to "text/plain",
                "User-Agent" to "PhoneNumberLookup/1.0 (Android OSINT app)"
            ),
            maxBodyChars = 3_000_000
        )
        if (!response.isOk || response.body.isBlank()) {
            return@withContext PwnedPasswordResult(
                message = "Pwned Passwords did not answer. Try again later."
            )
        }
        val count = parseRange(response.body, suffix)
            ?: return@withContext PwnedPasswordResult(
                checked = true,
                pwned = false,
                count = 0L
            )
        PwnedPasswordResult(checked = true, pwned = count > 0L, count = count)
    }

    internal fun sha1Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02X".format(it) }
    }

    /** Finds the suffix in a HIBP range response and returns its breach count, if listed. */
    internal fun parseRange(body: String, suffix: String): Long? {
        val wanted = suffix.trim().uppercase()
        if (wanted.isEmpty()) return null
        return body.lineSequence().firstNotNullOfOrNull { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return@firstNotNullOfOrNull null
            val candidate = line.substring(0, colon).trim().uppercase()
            if (candidate != wanted) return@firstNotNullOfOrNull null
            line.substring(colon + 1).trim().toLongOrNull()
        }
    }
}
