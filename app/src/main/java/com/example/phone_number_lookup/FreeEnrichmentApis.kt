package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One breach returned by the free, keyless Orelys breach check. */
data class OrelysBreach(
    val id: String,
    val name: String,
    val breachDate: String? = null,
    val addedDate: String? = null,
    val records: Long = 0L,
    val dataTypes: List<String> = emptyList(),
    val foundTypes: List<String> = emptyList(),
    val summary: String = "",
    val sensitive: Boolean = false,
    val unverified: Boolean = false
)

data class OrelysBreachReport(
    val found: Boolean = false,
    val count: Int = 0,
    val hidden: Int = 0,
    val breaches: List<OrelysBreach> = emptyList()
) {
    val hasData: Boolean get() = found && breaches.isNotEmpty()
}

/**
 * Free, keyless breach lookup. `POST /v1/breaches/check` returns the breach names an email
 * appears in and the kinds of data exposed (never the values). Limit: 10 searches/minute.
 */
object OrelysBreachChecker {
    private const val ENDPOINT = "https://api.orelys.io/v1/breaches/check"

    suspend fun check(email: String): OrelysBreachReport? = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (clean.isBlank()) return@withContext null
        val body = JSONObject().put("email", clean).toString()
        val response = ScanHttp.post(
            url = ENDPOINT,
            body = body,
            contentType = "application/json",
            timeoutMs = 20_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 600_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(response.body)
    }

    internal fun parse(body: String): OrelysBreachReport? = runCatchingCancellable {
        val root = JSONObject(body)
        if (!root.has("found") && !root.has("breaches")) return null
        val arr = root.optJSONArray("breaches") ?: JSONArray()
        val breaches = (0 until arr.length()).mapNotNull { i ->
            val item = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            OrelysBreach(
                id = item.optString("id"),
                name = name,
                breachDate = item.optString("breach_date").takeIf { it.isNotBlank() },
                addedDate = item.optString("added_date").takeIf { it.isNotBlank() },
                records = item.optLong("records", 0L),
                dataTypes = item.optJSONArray("data_types").stringList(),
                foundTypes = item.optJSONArray("found_types").stringList()
                    .ifEmpty { item.optJSONArray("reported_types").stringList() },
                summary = item.optString("summary").trim(),
                sensitive = item.optBoolean("sensitive", false),
                unverified = item.optBoolean("unverified", false)
            )
        }
        OrelysBreachReport(
            found = root.optBoolean("found", false),
            count = root.optInt("count", breaches.size),
            hidden = root.optInt("hidden", 0),
            breaches = breaches
        )
    }.getOrNull()
}

/** Free, keyless email validation result from Disify. */
data class DisifyReport(
    val formatValid: Boolean = true,
    val disposable: Boolean = false,
    val dns: Boolean = true,
    val role: Boolean = false,
    val freeProvider: Boolean = false,
    val confidence: Int = 0,
    val signals: List<String> = emptyList(),
    val mxHosts: List<String> = emptyList()
)

/** Disify core checks need no account (30 requests/minute, 1,000/day per IP). */
object DisifyChecker {
    suspend fun check(email: String): DisifyReport? = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (clean.isBlank()) return@withContext null
        val response = ScanHttp.get(
            url = "https://disify.com/api/email/${ScanHttp.encode(clean)}",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 60_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(response.body)
    }

    internal fun parse(body: String): DisifyReport? = runCatchingCancellable {
        val root = JSONObject(body)
        if (!root.has("format")) return null
        DisifyReport(
            formatValid = root.optBoolean("format", true),
            disposable = root.optBoolean("disposable", false),
            dns = root.optBoolean("dns", false),
            role = root.optBoolean("role", false),
            freeProvider = root.optBoolean("free", false),
            confidence = root.optInt("confidence", 0),
            signals = root.optJSONArray("signals").stringList(),
            mxHosts = root.optJSONArray("mx_info").stringList()
        )
    }.getOrNull()
}

/** One infostealer record from Hudson Rock's free, keyless username lookup. */
data class HudsonRockUsernameHit(
    val dateCompromised: String? = null,
    val stealerFamily: String? = null,
    val operatingSystem: String? = null,
    val ip: String? = null,
    val computerName: String? = null,
    val topPasswords: List<String> = emptyList(),
    val corporateServices: Int = 0,
    val userServices: Int = 0,
    val antiviruses: List<String> = emptyList()
)

/** Hudson Rock Cavalier community API (no key, 50 requests per 10 seconds). */
object HudsonRockUsername {
    suspend fun lookup(username: String): List<HudsonRockUsernameHit> = withContext(Dispatchers.IO) {
        val clean = username.trim().removePrefix("@")
        if (clean.length < 3) return@withContext emptyList()
        val response = ScanHttp.get(
            url = "https://cavalier.hudsonrock.com/api/json/v2/osint-tools/search-by-username?username=${ScanHttp.encode(clean)}",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 300_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext emptyList()
        parse(response.body)
    }

    internal fun parse(body: String): List<HudsonRockUsernameHit> = runCatchingCancellable {
        val stealers = JSONObject(body).optJSONArray("stealers") ?: return emptyList()
        (0 until stealers.length()).mapNotNull { i ->
            val item = stealers.optJSONObject(i) ?: return@mapNotNull null
            HudsonRockUsernameHit(
                dateCompromised = item.optString("date_compromised").substringBefore('T').takeIf { it.isNotBlank() },
                stealerFamily = item.optString("stealer_family").takeIf { it.isNotBlank() && it != "Not Found" },
                operatingSystem = item.optString("operating_system").takeIf { it.isNotBlank() && it != "Not Found" },
                ip = item.optString("ip").takeIf { it.isNotBlank() && it != "Not Found" },
                computerName = item.optString("computer_name").takeIf { it.isNotBlank() && it != "Not Found" },
                topPasswords = item.optJSONArray("top_passwords").stringList().take(5),
                corporateServices = item.optInt("total_corporate_services", 0),
                userServices = item.optInt("total_user_services", 0),
                antiviruses = item.optJSONArray("antiviruses").stringList().take(4)
            )
        }.take(5)
    }.getOrDefault(emptyList())
}

/**
 * unavatar returns the public profile image for a confirmed account (or an email address).
 * Anonymous use is limited to 25 requests/day per IP, so callers pass at most a few sites.
 */
object UnavatarLookup {
    private val SITE_PROVIDERS = listOf(
        "github" to "github",
        "gitlab" to "gitlab",
        "x" to "x",
        "twitter" to "x",
        "instagram" to "instagram",
        "telegram" to "telegram",
        "youtube" to "youtube",
        "tiktok" to "tiktok",
        "twitch" to "twitch",
        "steam" to "steam",
        "reddit" to "reddit",
        "soundcloud" to "soundcloud",
        "spotify" to "spotify",
        "pinterest" to "pinterest",
        "facebook" to "facebook",
        "threads" to "threads",
        "bluesky" to "bluesky",
        "vimeo" to "vimeo",
        "medium" to "medium"
    )

    suspend fun lookupByEmail(email: String): AttributedValue? = withContext(Dispatchers.IO) {
        fetch("email/${ScanHttp.encode(email.trim())}")?.let { url ->
            AttributedValue(url, "unavatar (email)")
        }
    }

    suspend fun lookupBySites(handle: String, sites: List<String>): List<AttributedValue> =
        withContext(Dispatchers.IO) {
            val clean = handle.trim().removePrefix("@")
            if (clean.length < 2) return@withContext emptyList()
            val providers = sites.mapNotNull { site ->
                val key = site.lowercase().substringBefore(' ').substringBefore('(').trim()
                SITE_PROVIDERS.firstOrNull { key == it.first || key.startsWith(it.first) }?.second
            }.distinct().take(3)
            if (providers.isEmpty()) return@withContext emptyList()
            providers.mapNotNull { provider ->
                fetch("$provider/${ScanHttp.encode(clean)}")?.let { url ->
                    AttributedValue(url, "unavatar ($provider)")
                }
            }
        }

    private fun fetch(path: String): String? {
        val response = ScanHttp.get(
            url = "https://unavatar.io/$path?json",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 20_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatchingCancellable {
            val url = JSONObject(response.body).optString("url").trim()
            if (!url.startsWith("http")) return null
            if (url.contains("default_profile_images", ignoreCase = true)) return null
            // unavatar answers with a generic favicon for unknown accounts and emails; that is not a photo.
            if (url.contains("favicon", ignoreCase = true)) return null
            if (url.contains("api.unavatar.io", ignoreCase = true)) return null
            url
        }.getOrNull()
    }
}

/** Kickbox Open: free, keyless disposable-domain check. GET /v1/disposable/{email} returns {"disposable":true}. */
object KickboxOpen {
    suspend fun check(email: String): Boolean? = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (clean.isBlank()) return@withContext null
        val response = ScanHttp.get(
            url = "https://open.kickbox.com/v1/disposable/${ScanHttp.encode(clean)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 20_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(response.body)
    }

    internal fun parse(body: String): Boolean? = runCatchingCancellable {
        parseDisposableFlag(JSONObject(body))
    }.getOrNull()
}

/** DeBounce disposable check: free and keyless. GET /?email=... returns {"disposable":"true"}. */
object DebounceDisposable {
    suspend fun check(email: String): Boolean? = withContext(Dispatchers.IO) {
        val clean = email.trim()
        if (clean.isBlank()) return@withContext null
        val response = ScanHttp.get(
            url = "https://disposable.debounce.io/?email=${ScanHttp.encode(clean)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 20_000
        )
        if (!response.isOk || response.body.isBlank()) return@withContext null
        parse(response.body)
    }

    internal fun parse(body: String): Boolean? = runCatchingCancellable {
        parseDisposableFlag(JSONObject(body))
    }.getOrNull()
}

private fun parseDisposableFlag(root: JSONObject): Boolean? = when (val value = root.opt("disposable")) {
    is Boolean -> value
    is String -> when (value.trim().lowercase()) {
        "true", "yes", "1" -> true
        "false", "no", "0" -> false
        else -> null
    }
    else -> null
}

private fun JSONArray?.stringList(): List<String> {
    val arr = this ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        arr.optString(i).trim().takeIf { it.isNotBlank() }
    }
}
