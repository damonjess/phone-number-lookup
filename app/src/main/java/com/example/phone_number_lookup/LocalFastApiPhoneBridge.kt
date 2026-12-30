package com.example.phone_number_lookup

import org.json.JSONObject

typealias FastApiBridgeResult = FastApiPhoneResult

data class FastApiPhoneResult(
    val serverReachable: Boolean = false,
    val tgRegistered: Boolean = false,
    val tgUserId: Long? = null,
    val tgUsername: String? = null,
    val tgFullName: String? = null,
    val tgBio: String? = null,
    val tgLastSeen: String? = null,
    val tgIsPremium: Boolean = false,
    val tgIsVerified: Boolean = false,
    val tgIsScam: Boolean = false,
    val tgIsFake: Boolean = false,
    val tgHasPhoto: Boolean = false,
    val tgPhotoCount: Int = 0,
    val tgLatestPhotoDate: String? = null,
    val tgPhotoBase64: String? = null,
    val tgDcId: Int? = null,
    val tgDcRegion: String? = null,
    val tgEstimatedCreated: String? = null,
    val tgBirthday: String? = null,
    val tgCommonChatsCount: Int = 0,
    val tgPersonalChannelId: Long? = null,
    val tgBusinessLocation: String? = null,
    val tgHasPinnedStories: Boolean = false,
    val tcFound: Boolean = false,
    val tcName: String? = null,
    val tcCarrier: String? = null,
    val tcSpamScore: Int? = null,
    val tcSpamType: String? = null,
    val tcEmail: String? = null,
    val tcCity: String? = null,
    val breachChecked: Boolean = false,
    val breachCount: Int = 0,
    val breaches: List<String> = emptyList(),
    val hlrChecked: Boolean = false,
    val hlrLiveStatus: String? = null,
    val hlrCurrentNetwork: String? = null,
    val hlrIsPorted: Boolean = false,
    val hlrIsRoaming: Boolean = false,
    val signalDeepLink: String? = null,
    val viberDeepLink: String? = null,
    val aiEnabled: Boolean = false,
    val aiSummary: String? = null,
    val aiRiskLevel: String? = null,
    val notes: List<String> = emptyList()
)

object LocalFastApiPhoneBridge {

    /**
     * Workstation running phone_osint_server.py (the optional PC bridge).
     *
     * The address and the optional shared secret are stored in [BridgeSettings] and can be
     * changed from the PC bridge card in the Pilot tab. Plain http:// is accepted only for a PC
     * on the local network or Tailscale; https:// is recommended for anything else.
     */
    var baseUrl: String
        get() = BridgeSettings.baseUrl
        set(value) {
            BridgeSettings.baseUrl = value
        }

    fun queryWorkstation(e164Phone: String, countryCode: String = "GB"): FastApiPhoneResult {
        val cleanBase = BridgeSettings.baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) return FastApiPhoneResult(serverReachable = false)

        val url = "$cleanBase/api/v1/phone-osint?phone=${ScanHttp.encode(e164Phone)}&country=${ScanHttp.encode(countryCode)}"
        val resp = ScanHttp.get(
            url = url,
            timeoutMs = 15_000, // Increased from 5_500ms so Telethon + Gemini synthesis never times out at 5.5s
            headers = BridgeSettings.headers() + ("Accept" to "application/json")
        )
        if (!resp.isOk || resp.body.isBlank()) {
            return FastApiPhoneResult(
                serverReachable = false,
                notes = listOf("Workstation FastAPI unreachable ($cleanBase)")
            )
        }

        return runCatchingCancellable {
            val root = JSONObject(resp.body)
            val tg = root.optJSONObject("telegram")
            val tc = root.optJSONObject("truecaller")
            val breachObj = root.optJSONObject("breach_intel")
            val breachList = mutableListOf<String>()
            breachObj?.optJSONArray("breaches")?.let { arr ->
                for (i in 0 until arr.length()) {
                    breachList.add(arr.optString(i))
                }
            }

            val hlrObj = root.optJSONObject("hlr_intel")
            val msgObj = root.optJSONObject("messaging_intel")
            val aiObj = root.optJSONObject("ai_synthesis")

            val notesArr = root.optJSONArray("notes")
            val notes = buildList {
                if (notesArr != null) {
                    for (i in 0 until notesArr.length()) {
                        notesArr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }

            val tgUserId = tg?.optLong("user_id", -1L)?.takeIf { it > 0L }
            val tgUsername = tg?.optString("username")?.takeIf { it.isNotBlank() && it != "null" }
            val tgFullName = tg?.optString("full_name")?.takeIf { it.isNotBlank() && it != "null" }
            // Some bridge payloads omit the explicit `registered` flag but still return profile
            // fields; treat any real Telegram identity field as proof of registration. An explicit
            // boolean always wins so a "false" answer is never overridden by stale profile text.
            val explicitRegistered = when {
                tg?.has("registered") == true -> tg.optBoolean("registered")
                tg?.has("is_registered") == true -> tg.optBoolean("is_registered")
                tg?.has("exists") == true -> tg.optBoolean("exists")
                tg?.has("found") == true -> tg.optBoolean("found")
                else -> null
            }
            val tgRegistered = tg != null && (
                explicitRegistered
                    ?: (tgUserId != null || tgUsername != null || tgFullName != null)
                )
            val tgPhotoBase64 = listOf("photo_base64", "avatar_base64", "profile_photo_base64")
                .mapNotNull { key -> tg?.optString(key)?.takeIf { it.isNotBlank() && it != "null" } }
                .firstOrNull()

            FastApiPhoneResult(
                serverReachable = true,
                tgRegistered = tgRegistered,
                tgUserId = tgUserId,
                tgUsername = tgUsername,
                tgFullName = tgFullName,
                tgBio = tg?.optString("bio")?.takeIf { it.isNotBlank() && it != "null" },
                tgLastSeen = tg?.optString("last_seen")?.takeIf { it.isNotBlank() && it != "null" },
                tgIsPremium = tg?.optBoolean("is_premium", false) == true,
                tgIsVerified = tg?.optBoolean("is_verified", false) == true,
                tgIsScam = tg?.optBoolean("is_scam", false) == true,
                tgIsFake = tg?.optBoolean("is_fake", false) == true,
                tgHasPhoto = tg?.optBoolean("has_photo", false) == true || tgPhotoBase64 != null,
                tgPhotoCount = tg?.optInt("photo_count", 0) ?: 0,
                tgLatestPhotoDate = tg?.optString("latest_photo_date", "")?.takeIf { it.isNotBlank() && it != "null" },
                tgPhotoBase64 = tgPhotoBase64,
                tgDcId = if (tg == null || tg.isNull("dc_id")) null else tg.optInt("dc_id"),
                tgDcRegion = tg?.optString("dc_region", "")?.takeIf { it.isNotBlank() && it != "null" },
                tgEstimatedCreated = tg?.optString("estimated_created", "")?.takeIf { it.isNotBlank() && it != "null" },
                tgBirthday = tg?.optString("birthday", "")?.takeIf { it.isNotBlank() && it != "null" },
                tgCommonChatsCount = tg?.optInt("common_chats_count", 0) ?: 0,
                tgPersonalChannelId = if (tg == null || tg.isNull("personal_channel_id")) null else tg.optLong("personal_channel_id"),
                tgBusinessLocation = tg?.optString("business_location", "")?.takeIf { it.isNotBlank() && it != "null" },
                tgHasPinnedStories = tg?.optBoolean("has_pinned_stories", false) == true,
                tcFound = tc?.optBoolean("found", false) == true,
                tcName = tc?.optString("name")?.takeIf { it.isNotBlank() && it != "null" },
                tcCarrier = tc?.optString("carrier")?.takeIf { it.isNotBlank() && it != "null" },
                tcSpamScore = tc?.optInt("spam_score", -1)?.takeIf { it >= 0 },
                tcSpamType = tc?.optString("spam_type")?.takeIf { it.isNotBlank() && it != "null" },
                tcEmail = tc?.optString("email")?.takeIf { it.isNotBlank() && it != "null" },
                tcCity = tc?.optString("city")?.takeIf { it.isNotBlank() && it != "null" },
                breachChecked = breachObj?.optBoolean("checked", false) ?: false,
                breachCount = breachObj?.optInt("breach_count", 0) ?: 0,
                breaches = breachList,
                hlrChecked = hlrObj?.optBoolean("checked", false) ?: false,
                hlrLiveStatus = hlrObj?.optString("live_status", "")?.takeIf { it.isNotBlank() && it != "null" },
                hlrCurrentNetwork = hlrObj?.optString("current_network", "")?.takeIf { it.isNotBlank() && it != "null" },
                hlrIsPorted = hlrObj?.optBoolean("is_ported", false) ?: false,
                hlrIsRoaming = hlrObj?.optBoolean("is_roaming", false) ?: false,
                signalDeepLink = msgObj?.optString("signal_deep_link", "")?.takeIf { it.isNotBlank() && it != "null" },
                viberDeepLink = msgObj?.optString("viber_deep_link", "")?.takeIf { it.isNotBlank() && it != "null" },
                aiEnabled = aiObj?.optBoolean("enabled", false) ?: false,
                aiSummary = aiObj?.optString("summary", "")
                    ?.takeIf { it.isNotBlank() && it != "null" }
                    ?.replace("**", "")
                    ?.trim(),
                aiRiskLevel = aiObj?.optString("risk_level", "UNRATED"),
                notes = notes
            )
        }.getOrDefault(FastApiPhoneResult(serverReachable = false))
    }

    /** POSTs a scan request to the bridge. Null when the PC is offline or has an older server. */
    private fun postScan(path: String, body: JSONObject, timeoutMs: Int): String? {
        val cleanBase = BridgeSettings.baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) return null
        val resp = ScanHttp.post(
            url = "$cleanBase$path",
            body = body.toString(),
            timeoutMs = timeoutMs,
            headers = BridgeSettings.headers() + ("Accept" to "application/json")
        )
        if (!resp.isOk || resp.body.isBlank()) return null
        return resp.body
    }

    /**
     * Runs Holehe and Blackbird email mode on the PC bridge. Returns null when the bridge
     * is offline or does not have the email scan task yet.
     */
    fun queryEmailScan(email: String, timeoutMs: Int = 75_000): EmailRegistrationOutcome? {
        val raw = runCatchingCancellable {
            postScan("/api/v1/email-osint", JSONObject().put("email", email), timeoutMs)
        }.getOrNull() ?: return null
        return runCatchingCancellable {
            val root = JSONObject(raw)
            val hits = mutableListOf<RegistrationHit>()
            val hitsArr = root.optJSONArray("hits")
            if (hitsArr != null) {
                for (i in 0 until hitsArr.length()) {
                    val hit = hitsArr.optJSONObject(i) ?: continue
                    val site = hit.optString("site", "Unknown").ifBlank { "Unknown" }
                    val cleanUrl = OsintDatasets.cleanProfileUrl(site, hit.optString("profileUrl", ""))
                    if (OsintDatasets.isBlockedOrDeadSite(site, cleanUrl)) continue
                    hits += RegistrationHit(
                        site = site,
                        category = hit.optString("category", "general").ifBlank { "general" },
                        source = hit.optString("source", "PC bridge").ifBlank { "PC bridge" },
                        profileUrl = cleanUrl,
                        statusCode = hit.optInt("statusCode", 200),
                        evidence = hit.optString(
                            "evidence",
                            "PC bridge reported a match; not independently verified"
                        ),
                        confidence = "Unverified upstream report",
                        verificationStatus = "Upstream match (unverified)"
                    )
                }
            }
            val issues = mutableListOf<SiteIssue>()
            val issuesArr = root.optJSONArray("issues")
            if (issuesArr != null) {
                for (i in 0 until issuesArr.length()) {
                    val issue = issuesArr.optJSONObject(i) ?: continue
                    val site = issue.optString("site", "Unknown").ifBlank { "Unknown" }
                    val url = issue.optString("profileUrl", "")
                    if (OsintDatasets.isDeadOrBlockedSite(site, url)) continue
                    issues += PythonOsintBridge.upstreamIssue(
                        site = site,
                        profileUrl = url,
                        code = issue.optInt("code", 0),
                        detail = issue.optString("detail", "")
                    )
                }
            }
            val discarded = buildList {
                val arr = root.optJSONArray("discarded")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
            val notes = buildList {
                val arr = root.optJSONArray("notes")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
            EmailRegistrationOutcome(
                email = root.optString("email", email).ifBlank { email },
                sitesChecked = root.optInt("sitesChecked", 0),
                registered = hits,
                unreachable = issues.size,
                error = root.optString("error", "").takeIf { it.isNotBlank() && it != "null" },
                discarded = discarded,
                notice = notes.joinToString(" ").takeIf { it.isNotBlank() },
                issues = issues
            )
        }.getOrNull()
    }

    /**
     * Runs Sherlock, Tookie and Blackbird on the PC bridge for [username]. The reply has the
     * same JSON shape as the embedded Python tools. Null when the bridge is offline or has an
     * older server without username scans.
     */
    fun queryUsernameScan(
        username: String,
        limit: Int,
        skipHosts: Collection<String> = emptySet(),
        timeoutMs: Int = 90_000
    ): String? =
        runCatchingCancellable {
            val body = JSONObject()
                .put("username", username)
                .put("limit", limit)
                .put("skip_hosts", skipHosts.joinToString(","))
            val raw = postScan("/api/v1/username-osint", body, timeoutMs)
                ?: return@runCatchingCancellable null
            val error = JSONObject(raw).optString("error", "")
            raw.takeIf { error.isBlank() || error == "null" }
        }.getOrNull()
}
