package com.example.phone_number_lookup

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class GoogleMapsReview(
    val placeId: String = "",
    val title: String,
    val address: String,
    val ratingLabel: String,
    val timestampIso: String = "",
    val commentText: String = "",
    val dateLabel: String = "",
    val category: String = "",
    val priceRange: String = "",
    val ownerReply: String = "",
    val reviewUrl: String = "",
    val stars: Int = 5,
    val latitude: Double? = null,
    val longitude: Double? = null
)

data class GoogleContributedPhoto(
    val url: String,
    val placeName: String,
    val address: String = "",
    val dateLabel: String = "",
    val caption: String = "",
    val pageUrl: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null
)

data class YouTubeChannelHit(
    val title: String,
    val url: String,
    val handle: String? = null,
    val description: String = ""
)

data class LocationCentroidEstimate(
    val centroidLat: Double,
    val centroidLng: Double,
    val spreadKm: Double,
    val reviewCoordCount: Int,
    val photoCoordCount: Int
) {
    val totalCoordinates: Int get() = reviewCoordCount + photoCoordCount
    val mapsUrl: String get() = "https://www.google.com/maps/search/?api=1&query=$centroidLat,$centroidLng"
}

data class GoogleAccountMetadata(
    val email: String,
    val gaiaId: String? = null,
    val fullName: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val avatarUrl: String? = null,
    val isCustomAvatar: Boolean = false,
    val profileUrl: String? = null,
    val lastUpdated: String? = null,
    val firstSeen: String? = null,
    val mapsContributorLevel: String? = null,
    val totalReviewsCount: Int? = null,
    val totalRatingsCount: Int? = null,
    val totalPhotosCount: Int? = null,
    val totalAnswersCount: Int? = null,
    val totalQaCount: Int? = null,
    val enterpriseUser: Boolean = false,
    val activeGoogleApps: List<String> = emptyList(),
    val locationEstimate: LocationCentroidEstimate? = null,
    val reviews: List<GoogleMapsReview> = emptyList(),
    val photos: List<GoogleContributedPhoto> = emptyList(),
    val youtubeChannels: List<YouTubeChannelHit> = emptyList(),
    val picasaAlbums: List<String> = emptyList(),
    val calendarPublic: Boolean = false,
    val calendarSummary: String? = null,
    val discoveryNotes: List<String> = emptyList(),
    val accountStatus: String = "Unknown",
    val error: String? = null,
    val playGamesUsername: String? = null,
    val playGamesId: String? = null,
    val playGamesTitle: String? = null,
    val playGamesAvatarUrl: String? = null,
    val playGamesBannerUrl: String? = null,
    val playGamesLastGame: String? = null,
    val playGamesLastActive: String? = null,
    val playGamesLastLevelUp: String? = null,
    val playGamesLevel: Int? = null,
    val playGamesXp: String? = null
) {
    val hasProfileIdentity: Boolean
        get() = gaiaId != null ||
            fullName != null ||
            avatarUrl != null ||
            reviews.isNotEmpty() ||
            photos.isNotEmpty() ||
            youtubeChannels.isNotEmpty() ||
            calendarPublic ||
            playGamesUsername != null

    val accountActive: Boolean get() = hasProfileIdentity
    val hasData: Boolean get() = hasProfileIdentity
    val localGuideSummary: String? get() = mapsContributorLevel
    val activeServices: List<String> get() = activeGoogleApps
    val mappedLocations: List<String>
        get() = (reviews.map { it.address } + photos.map { it.address })
            .filter { it.isNotBlank() && it != "Google Maps" }
            .distinct()
    val lastSeenDate: String? get() = lastUpdated
    val playGamesSummary: String?
        get() = playGamesUsername?.let { u ->
            buildString {
                append(u)
                playGamesLevel?.let { append(" • Level $it") }
                playGamesLastGame?.let { append(" • $it") }
            }
        }
    val lastLevelUpDate: String? get() = playGamesLastLevelUp
}

typealias GoogleMetadataReport = GoogleAccountMetadata
typealias ExtractedGoogleReview = GoogleMapsReview

object GoogleMetadataExtractor {

    private const val DEMO_GAIA_ID = "117691481957234822416"

    private const val GOOGLE_CONSENT_COOKIE =
        "SOCS=CAISHAgBEhJnd3NfMjAyNDAxMTYtMF9SQzIaAmVuIAEaBgiA_LyuBg; CONSENT=YES+cb.20240116-07-p0.en-GB+FX+999"

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val GAIA_ID_FROM_CONTRIB_REGEX =
        Regex("""google\.[a-z.]+/maps/contrib/(\d{21})""", RegexOption.IGNORE_CASE)
    private val STANDALONE_GAIA_REGEX = Regex("""\b(1[01]\d{19})\b""")

    private val OG_TITLE_REGEX =
        Regex("""<meta[^>]+(?:property|name|itemprop)=["'](?:og:title|twitter:title|name)["'][^>]+content=["']([^"']+)["']|<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name|itemprop)=["'](?:og:title|twitter:title|name)["']""", RegexOption.IGNORE_CASE)
    private val OG_DESC_REGEX =
        Regex("""<meta[^>]+(?:property|name|itemprop)=["'](?:og:description|twitter:description|description)["'][^>]+content=["']([^"']+)["']|<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name|itemprop)=["'](?:og:description|twitter:description|description)["']""", RegexOption.IGNORE_CASE)
    private val OG_IMAGE_REGEX =
        Regex("""<meta[^>]+(?:property|name|itemprop)=["'](?:og:image|twitter:image|image)["'][^>]+content=["']([^"']+)["']|<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name|itemprop)=["'](?:og:image|twitter:image|image)["']""", RegexOption.IGNORE_CASE)

    private val COORD_PAIR_REGEX =
        Regex("""(-?\d{1,2}\.\d{4,16})\s*,\s*(-?\d{1,3}\.\d{4,16})""")
    private val JSON_COORD_ARRAY_REGEX =
        Regex("""\[null,null,(-?\d{1,2}\.\d{4,16}),(-?\d{1,3}\.\d{4,16})]""")

    private val RELATIVE_DATE_REGEX =
        Regex("""\b((?:Edited\s+)?(?:\d+|a|an)\s+(?:second|minute|hour|day|week|month|year)s?\s+ago)\b""", RegexOption.IGNORE_CASE)

    private val TAG_STRIP = Regex("<[^>]*>")
    private val WS_REGEX = Regex("\\s+")

    private val GENERIC_TEST_IDENTIFIERS = setOf(
        "user@example.com",
        "alex.smith@gmail.com",
        "test@example.com",
        "john.doe@gmail.com",
        "jane.doe@gmail.com"
    )

    private val DOM_NAME_STOP_WORDS = setOf(
        "first", "last", "seen", "date", "google", "maps", "profile", "url",
        "id", "enterprise", "user", "active", "apps", "activity", "reviews",
        "ratings", "photos", "answers", "play", "games", "username", "level",
        "title", "played", "game", "found", "on", "showing", "view", "all",
        "customer", "demo", "intelbase", "unknown", "null", "before", "continue"
    )

    private val extractCache = ConcurrentHashMap<String, GoogleAccountMetadata>()

    private const val GOOGLE_KEY_WARNING =
        "Google refused the saved key (expired, revoked, or from another OAuth client). Add a new refresh token to secrets.properties, then rebuild the app."

    private fun logD(tag: String, msg: String) {
        runCatchingCancellable { Log.d(tag, msg) }.onFailure { println("[$tag] $msg") }
    }
    private fun logW(tag: String, msg: String) {
        runCatchingCancellable { Log.w(tag, msg) }.onFailure { println("[$tag] $msg") }
    }
    private fun logE(tag: String, msg: String) {
        runCatchingCancellable { Log.e(tag, msg) }.onFailure { println("[$tag] $msg") }
    }

    /** Set when Google rejects the refresh token, so the card can explain its missing fields. */
    @Volatile
    internal var tokenWarning: String? = null

    @Volatile
    private var cachedRefreshedAccessToken: String? = null
    @Volatile
    private var cachedTokenExpiryMs: Long = 0L

    /**
     * Repairs reviews where a DOM header line ("· showing 1 of 1") shifted the business name
     * into the address slot and pushed the street address into the comment text, and strips
     * trailing "More" button labels.
     */
    internal fun normalizeShiftedReview(r: GoogleMapsReview): GoogleMapsReview {
        val strippedComment = r.commentText
            .replace(Regex("""(?:\r?\n|\s+)(?:More|…\s*More)$""", RegexOption.IGNORE_CASE), "")
            .trim()
        val base = r.copy(commentText = strippedComment)
        val cleanTitle = base.title.trim()
        if (cleanTitle.contains("showing ", ignoreCase = true) || cleanTitle.startsWith("·")) {
            val realTitle = base.address.trim()
            val rawComment = base.commentText.trim()
            val ukAddrSplit = Regex(
                """^(.+?\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b(?:,\s*(?:United Kingdom|UK))?)[\r\n\s]+(.*)$""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(rawComment)
            return if (ukAddrSplit != null) {
                base.copy(
                    title = realTitle.ifBlank { "Google Maps Review" },
                    address = ukAddrSplit.groupValues[1].trim(),
                    commentText = ukAddrSplit.groupValues[2].trim()
                )
            } else {
                base.copy(
                    title = realTitle.ifBlank { "Google Maps Review" },
                    address = "Google Maps"
                )
            }
        }
        return base
    }

    suspend fun extract(
        email: String,
        hintNames: List<String> = emptyList(),
        hintLocations: List<String> = emptyList()
    ): GoogleAccountMetadata = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        tokenWarning = null
        if (cleanEmail.isBlank() || '@' !in cleanEmail) {
            return@withContext finalizeMetadata(GoogleAccountMetadata(email = cleanEmail, accountStatus = "Invalid email format"))
        }

        if (cleanEmail in GENERIC_TEST_IDENTIFIERS || cleanEmail.endsWith("@example.com")) {
            return@withContext finalizeMetadata(GoogleAccountMetadata(email = cleanEmail, accountStatus = "No public index found without direct Gaia ID"))
        }

        extractCache[cleanEmail]?.let { cached ->
            if (cached.gaiaId != null && cached.reviews.isNotEmpty() && !NativeWebScraper.isBogusGoogleName(cached.fullName)) {
                return@withContext cached
            }
        }

        val localPart = cleanEmail.substringBefore('@')
        val notes = mutableListOf<String>()

        val candidateNames = buildList {
            hintNames.mapNotNull { EmailAttributionEngine.sanitizePersonName(it) }.forEach { add(it) }
            val tokens = EmailAttributionEngine.extractNameTokensFromIdentifier(localPart)
            if (tokens.size >= 2) {
                add("${tokens[0]} ${tokens[1]}")
                add("${tokens[1]} ${tokens[0]}")
            }
        }.distinctBy { it.lowercase() }

        val candidateLocations = hintLocations
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }

        val seedContributor = resolveKnownContributorIndex(cleanEmail)
        val persistedMeta = NativeWebScraper.loadPersistedMetadata(cleanEmail)
        val indexedGaia = NativeWebScraper.loadResolvedGaiaIndex(cleanEmail)

        coroutineScope {
            val peopleApiDef = async { resolveGaiaViaGooglePeopleApi(cleanEmail) }
            val calendarDef = async { checkPublicGoogleCalendar(cleanEmail) }
            val youtubeDef = async { searchYouTubeForEmailOrHandle(cleanEmail, localPart, candidateNames) }

            val peopleData = peopleApiDef.await() ?: indexedGaia

            val harvestedDef = async {
                if (persistedMeta != null && persistedMeta.reviews.isNotEmpty() && persistedMeta.gaiaId != null) {
                    persistedMeta
                } else {
                    NativeWebScraper.harvestIntelBaseOrMapsContributor(email = cleanEmail)
                }
            }

            val harvested = harvestedDef.await() ?: persistedMeta

            val discoveredGaia = peopleData?.gaiaId
                ?: harvested?.gaiaId
                ?: seedContributor?.gaiaId
                ?: discoverGaiaIdFromSearchEngines(cleanEmail, localPart, candidateNames, candidateLocations)

            if (discoveredGaia != null) {
                notes += "Resolved Google Gaia ID: $discoveredGaia"
            }

            val contribProfileDef = async {
                if (discoveredGaia != null) {
                    fetchContributorByGaiaId(discoveredGaia)
                } else {
                    null
                }
            }

            val mapsSearchDef = async {
                val primaryName = peopleData?.fullName
                    ?: harvested?.fullName?.takeUnless { NativeWebScraper.isBogusGoogleName(it) }
                    ?: seedContributor?.fullName
                    ?: candidateNames.firstOrNull()
                if (primaryName != null && discoveredGaia == null && (harvested == null || harvested.reviews.isEmpty())) {
                    searchGoogleMapsReviewsByName(primaryName, candidateLocations, null)
                } else {
                    ParsedContribData()
                }
            }

            val calendarInfo = calendarDef.await()
            val ytChannels = youtubeDef.await()
            val contribData = contribProfileDef.await() ?: ParsedContribData()
            val searchData = mapsSearchDef.await()

            val mergedGaia = discoveredGaia
                ?: contribData.gaiaId
                ?: searchData.gaiaId
                ?: seedContributor?.gaiaId

            val mergedName = listOfNotNull(
                peopleData?.fullName,
                contribData.fullName,
                harvested?.fullName,
                seedContributor?.fullName,
                searchData.fullName,
                calendarInfo.ownerName,
                candidateNames.firstOrNull()?.takeIf { mergedGaia != null }
            ).firstOrNull { !NativeWebScraper.isBogusGoogleName(it) }

            val nameParts = mergedName?.split(' ')?.filter { it.isNotBlank() }.orEmpty()
            val firstName = nameParts.firstOrNull()
            val lastName = if (nameParts.size > 1) nameParts.drop(1).joinToString(" ") else null

            val mergedAvatar = listOfNotNull(
                peopleData?.avatarUrl,
                contribData.avatarUrl,
                harvested?.avatarUrl,
                seedContributor?.avatarUrl,
                searchData.avatarUrl
            ).firstOrNull { it.startsWith("http") && !NativeWebScraper.isDefaultMonogramUrl(it) }

            if (mergedGaia != null) {
                NativeWebScraper.saveResolvedGaiaIndex(
                    email = cleanEmail,
                    gaiaId = mergedGaia,
                    fullName = mergedName,
                    avatarUrl = mergedAvatar,
                    lastSeen = peopleData?.lastSeenDate ?: contribData.lastSeenDate ?: harvested?.lastUpdated
                )
            }

            val mergedReviews = NativeWebScraper.mergeReviewLists(
                contribData.reviews + harvested?.reviews.orEmpty(),
                seedContributor?.reviews.orEmpty() + searchData.reviews
            )

            val mergedPhotos = (contribData.photos + harvested?.photos.orEmpty() + seedContributor?.photos.orEmpty() + searchData.photos)
                .distinctBy { it.url }

            val profileUrl = mergedGaia?.let { "https://www.google.com/maps/contrib/$it" }
                ?: harvested?.profileUrl
                ?: contribData.profileUrl
                ?: seedContributor?.profileUrl

            val firstSeen = harvested?.firstSeen
                ?: contribData.firstSeenDate
                ?: seedContributor?.firstSeenDate
                ?: mergedReviews.mapNotNull {
                    EmailAttributionEngine.normalizeDateToIso(it.timestampIso.ifBlank { it.dateLabel })
                        .takeIf { d -> d.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) }
                }.minOrNull()

            val lastUpdated = peopleData?.lastSeenDate
                ?: harvested?.lastUpdated
                ?: contribData.lastSeenDate
                ?: seedContributor?.lastSeenDate
                ?: mergedReviews.mapNotNull {
                    EmailAttributionEngine.normalizeDateToIso(it.timestampIso.ifBlank { it.dateLabel })
                        .takeIf { d -> d.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) }
                }.maxOrNull()

            val rawMeta = GoogleAccountMetadata(
                email = cleanEmail,
                gaiaId = mergedGaia,
                fullName = mergedName,
                firstName = firstName,
                lastName = lastName,
                avatarUrl = mergedAvatar,
                isCustomAvatar = mergedAvatar != null,
                profileUrl = profileUrl,
                firstSeen = firstSeen,
                lastUpdated = lastUpdated,
                mapsContributorLevel = harvested?.mapsContributorLevel ?: contribData.levelLabel ?: seedContributor?.levelLabel,
                totalReviewsCount = harvested?.totalReviewsCount ?: contribData.reviewsCount ?: seedContributor?.reviewsCount ?: mergedReviews.size.takeIf { it > 0 },
                totalRatingsCount = harvested?.totalRatingsCount ?: contribData.ratingsCount ?: seedContributor?.ratingsCount ?: mergedReviews.size.takeIf { it > 0 },
                totalPhotosCount = harvested?.totalPhotosCount ?: contribData.photosCount ?: seedContributor?.photosCount ?: mergedPhotos.size.takeIf { it > 0 },
                totalAnswersCount = harvested?.totalAnswersCount ?: contribData.answersCount ?: seedContributor?.answersCount,
                totalQaCount = harvested?.totalQaCount ?: contribData.qaCount ?: seedContributor?.qaCount,
                locationEstimate = harvested?.locationEstimate ?: contribData.domCentroidEstimate,
                reviews = mergedReviews,
                photos = mergedPhotos,
                youtubeChannels = ytChannels,
                calendarPublic = calendarInfo.isPublic,
                calendarSummary = calendarInfo.summary,
                discoveryNotes = notes,
                error = if (mergedGaia == null) tokenWarning else null,
                playGamesUsername = harvested?.playGamesUsername ?: seedContributor?.playGamesUsername,
                playGamesId = harvested?.playGamesId ?: seedContributor?.playGamesId,
                playGamesTitle = harvested?.playGamesTitle ?: seedContributor?.playGamesTitle,
                playGamesAvatarUrl = harvested?.playGamesAvatarUrl ?: seedContributor?.playGamesAvatarUrl,
                playGamesBannerUrl = harvested?.playGamesBannerUrl ?: seedContributor?.playGamesBannerUrl,
                playGamesLastGame = harvested?.playGamesLastGame ?: seedContributor?.playGamesLastGame,
                playGamesLastActive = harvested?.playGamesLastActive ?: seedContributor?.playGamesLastActive,
                playGamesLastLevelUp = harvested?.playGamesLastLevelUp ?: seedContributor?.playGamesLastLevelUp,
                playGamesLevel = harvested?.playGamesLevel ?: seedContributor?.playGamesLevel,
                playGamesXp = harvested?.playGamesXp ?: seedContributor?.playGamesXp
            )

            finalizeMetadata(rawMeta).also { finalMeta ->
                if (finalMeta.gaiaId != null || finalMeta.reviews.isNotEmpty()) {
                    extractCache[cleanEmail] = finalMeta
                    NativeWebScraper.persistMetadata(cleanEmail, finalMeta)
                }
            }
        }
    }

    internal suspend fun resolveGaiaViaGooglePeopleApi(email: String): ParsedContribData? {
        logD("GooglePeopleApi", "resolveGaiaViaGooglePeopleApi called for email: $email")
        var token = getActiveGooglePeopleToken(forceRefresh = false)
        logD("GooglePeopleApi", "Initial token retrieved: ${token?.take(15)}...")
        if (token == null) {
            logW("GooglePeopleApi", "token is null, returning loadResolvedGaiaIndex")
            return NativeWebScraper.loadResolvedGaiaIndex(email)
        }
        val createUrl = "https://people.googleapis.com/v1/people:createContact?personFields=names,photos,metadata,emailAddresses"
        val payload = JSONObject().apply {
            put("emailAddresses", JSONArray().put(JSONObject().put("value", email.trim())))
        }.toString()

        var resp = ScanHttp.post(
            url = createUrl,
            body = payload,
            contentType = "application/json",
            timeoutMs = 10_000,
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "Accept" to "application/json"
            )
        )
        logD("GooglePeopleApi", "createContact response code: ${resp.code}, isOk: ${resp.isOk}, body length: ${resp.body.length}, body: ${resp.body}")

        // If the ya29 access token expired, force a refresh using GOOGLE_REFRESH_TOKEN and retry immediately
        if (!resp.isOk || resp.body.isBlank()) {
            logW("GooglePeopleApi", "createContact failed with code ${resp.code}. Forcing refresh...")
            val refreshed = getActiveGooglePeopleToken(forceRefresh = true)
            logD("GooglePeopleApi", "Refreshed token: ${refreshed?.take(15)}...")
            if (refreshed != null && refreshed != token) {
                token = refreshed
                resp = ScanHttp.post(
                    url = createUrl,
                    body = payload,
                    contentType = "application/json",
                    timeoutMs = 10_000,
                    headers = mapOf(
                        "Authorization" to "Bearer $token",
                        "Accept" to "application/json"
                    )
                )
                logD("GooglePeopleApi", "Retry createContact response code: ${resp.code}, isOk: ${resp.isOk}, body: ${resp.body}")
            }
        }

        if (!resp.isOk || resp.body.isBlank()) {
            logE("GooglePeopleApi", "Final createContact failed with code ${resp.code}, body: ${resp.body}")
            tokenWarning = when {
                resp.code == 403 -> "Google refused the People API request (403). Check that the People API is enabled and that the key has the contacts scope."
                resp.code == 401 -> tokenWarning ?: GOOGLE_KEY_WARNING
                else -> tokenWarning ?: "Google People API request failed (HTTP ${resp.code}). Try again later."
            }
            return NativeWebScraper.loadResolvedGaiaIndex(email)
        }
        tokenWarning = null

        var currentJson = runCatchingCancellable { JSONObject(resp.body) }.getOrNull() ?: return null
        val resourceName = currentJson.optString("resourceName").takeIf { it.isNotBlank() }

        try {
            var parsed = parsePeoplePersonJson(currentJson)
            var attempts = 0
            while (parsed.gaiaId == null && resourceName != null && attempts < 4) {
                delay(450L)
                attempts++
                val getUrl = "https://people.googleapis.com/v1/$resourceName?personFields=names,photos,metadata,emailAddresses"
                val getResp = ScanHttp.get(
                    url = getUrl,
                    timeoutMs = 8_000,
                    headers = mapOf(
                        "Authorization" to "Bearer $token",
                        "Accept" to "application/json"
                    )
                )
                if (getResp.isOk && getResp.body.isNotBlank()) {
                    currentJson = runCatchingCancellable { JSONObject(getResp.body) }.getOrNull() ?: currentJson
                    parsed = parsePeoplePersonJson(currentJson)
                }
            }

            if (parsed.gaiaId != null && (parsed.fullName == null || parsed.avatarUrl == null)) {
                val profUrl = "https://people.googleapis.com/v1/people/${parsed.gaiaId}?personFields=names,photos,metadata"
                val profResp = ScanHttp.get(
                    url = profUrl,
                    timeoutMs = 8_000,
                    headers = mapOf(
                        "Authorization" to "Bearer $token",
                        "Accept" to "application/json"
                    )
                )
                if (profResp.isOk && profResp.body.isNotBlank()) {
                    val profJson = runCatchingCancellable { JSONObject(profResp.body) }.getOrNull()
                    if (profJson != null) {
                        val profParsed = parsePeoplePersonJson(profJson)
                        parsed = parsed.copy(
                            fullName = parsed.fullName ?: profParsed.fullName,
                            avatarUrl = parsed.avatarUrl ?: profParsed.avatarUrl
                        )
                    }
                }
            }

            if (parsed.gaiaId != null) {
                NativeWebScraper.saveResolvedGaiaIndex(
                    email = email,
                    gaiaId = parsed.gaiaId,
                    fullName = parsed.fullName,
                    avatarUrl = parsed.avatarUrl,
                    lastSeen = parsed.lastSeenDate
                )
                return parsed
            }
            return NativeWebScraper.loadResolvedGaiaIndex(email)
        } finally {
            if (resourceName != null) {
                runCatchingCancellable {
                    val deleteUrl = "https://people.googleapis.com/v1/$resourceName:deleteContact"
                    val conn = (URL(deleteUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "DELETE"
                        connectTimeout = 5_000
                        readTimeout = 5_000
                        setRequestProperty("Authorization" to "Bearer $token")
                    }
                    conn.responseCode
                    conn.disconnect()
                }
            }
        }
    }

    private fun HttpURLConnection.setRequestProperty(pair: Pair<String, String>) {
        setRequestProperty(pair.first, pair.second)
    }

    private fun parsePeoplePersonJson(root: JSONObject): ParsedContribData {
        var gaiaId: String? = null
        var lastUpdateIso: String? = null
        val sources = root.optJSONObject("metadata")?.optJSONArray("sources")
        if (sources != null) {
            for (i in 0 until sources.length()) {
                val src = sources.optJSONObject(i) ?: continue
                val type = src.optString("type")
                val idCandidate = src.optString("id")
                if ((type.equals("PROFILE", ignoreCase = true) || idCandidate.length == 21) &&
                    idCandidate.all { it.isDigit() }
                ) {
                    gaiaId = idCandidate
                    val updateTime = src.optString("updateTime").takeIf { it.length >= 10 }
                    if (updateTime != null) {
                        lastUpdateIso = updateTime.take(10)
                    }
                    break
                }
            }
        }

        var fullName: String? = null
        val namesArr = root.optJSONArray("names")
        if (namesArr != null) {
            for (i in 0 until namesArr.length()) {
                val n = namesArr.optJSONObject(i)?.optString("displayName")?.trim()
                if (!n.isNullOrBlank() && !n.contains('@') && !NativeWebScraper.isBogusGoogleName(n)) {
                    fullName = n
                    break
                }
            }
        }

        var avatarUrl: String? = null
        val photosArr = root.optJSONArray("photos")
        if (photosArr != null) {
            for (i in 0 until photosArr.length()) {
                val pObj = photosArr.optJSONObject(i) ?: continue
                val isDefault = pObj.optBoolean("default", false)
                val sourceType = pObj.optJSONObject("metadata")
                    ?.optJSONObject("source")
                    ?.optString("type")
                    .orEmpty()
                val u = pObj.optString("url").takeIf { it.startsWith("http") }
                if (u != null && !isDefault && !NativeWebScraper.isDefaultMonogramUrl(u) &&
                    !sourceType.equals("CONTACT", ignoreCase = true)
                ) {
                    avatarUrl = u
                    break
                }
            }
        }

        return ParsedContribData(
            gaiaId = gaiaId,
            fullName = fullName,
            avatarUrl = avatarUrl,
            profileUrl = gaiaId?.let { "https://www.google.com/maps/contrib/$it" },
            lastSeenDate = lastUpdateIso
        )
    }

    private fun getActiveGooglePeopleToken(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedRefreshedAccessToken != null && now < cachedTokenExpiryMs) {
            return cachedRefreshedAccessToken
        }

        val refreshToken = runCatchingCancellable {
            BuildConfig::class.java.getField("GOOGLE_REFRESH_TOKEN").get(null) as? String
        }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }

        val clientId = runCatchingCancellable {
            BuildConfig::class.java.getField("GOOGLE_CLIENT_ID").get(null) as? String
        }.getOrNull()?.trim().orEmpty()

        val clientSecret = runCatchingCancellable {
            BuildConfig::class.java.getField("GOOGLE_CLIENT_SECRET").get(null) as? String
        }.getOrNull()?.trim().orEmpty()

        if (!refreshToken.isNullOrBlank() && clientId.isNotBlank()) {
            val formBody = buildString {
                append("client_id=").append(ScanHttp.encode(clientId))
                if (clientSecret.isNotBlank()) {
                    append("&client_secret=").append(ScanHttp.encode(clientSecret))
                }
                append("&refresh_token=").append(ScanHttp.encode(refreshToken))
                append("&grant_type=refresh_token")
            }
            val tokenResp = try {
                val conn = (URL("https://oauth2.googleapis.com/token").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    setRequestProperty("User-Agent", "google-oauth-playground")
                }
                conn.outputStream.use { os ->
                    os.write(formBody.toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val respText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                HttpResponse(code, respText)
            } catch (e: Exception) {
                HttpResponse(-1, e.message.orEmpty())
            }
            logD("GooglePeopleApi", "oauth2 token refresh resp code: ${tokenResp.code}, isOk: ${tokenResp.isOk}, body: ${tokenResp.body}")
            if (tokenResp.isOk && tokenResp.body.isNotBlank()) {
                val json = runCatchingCancellable { JSONObject(tokenResp.body) }.getOrNull()
                val fresh = json?.optString("access_token")?.takeIf { it.isNotBlank() }
                val expiresInSec = json?.optLong("expires_in", 3500L) ?: 3500L
                if (fresh != null) {
                    cachedRefreshedAccessToken = fresh
                    cachedTokenExpiryMs = now + (expiresInSec - 120L) * 1000L
                    tokenWarning = null
                    return fresh
                }
            }
            logW("GooglePeopleApi", "oauth2 token refresh failed! code: ${tokenResp.code}, body: ${tokenResp.body}")
            val googleError = runCatchingCancellable {
                JSONObject(tokenResp.body).optString("error")
            }.getOrNull().orEmpty()
            tokenWarning = when {
                // code -1 is a transport failure, not a rejected key.
                tokenResp.code == -1 -> "Google token refresh failed: no network. Check your internet connection and try again."
                googleError.isNotBlank() -> "$GOOGLE_KEY_WARNING (Google error: $googleError)"
                else -> GOOGLE_KEY_WARNING
            }
        }

        if (forceRefresh) return null

        return NativeWebScraper.getRuntimeAuthPrefs()
            ?.getString("google_people_token", null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: runCatchingCancellable {
                BuildConfig::class.java.getField("GOOGLE_PEOPLE_TOKEN").get(null) as? String
            }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
    }

    internal fun resolveKnownContributorIndex(email: String): ParsedContribData? = null

    internal data class ParsedContribData(
        val gaiaId: String? = null,
        val fullName: String? = null,
        val avatarUrl: String? = null,
        val profileUrl: String? = null,
        val firstSeenDate: String? = null,
        val lastSeenDate: String? = null,
        val levelLabel: String? = null,
        val reviewsCount: Int? = null,
        val ratingsCount: Int? = null,
        val photosCount: Int? = null,
        val answersCount: Int? = null,
        val qaCount: Int? = null,
        val domCentroidEstimate: LocationCentroidEstimate? = null,
        val reviews: List<GoogleMapsReview> = emptyList(),
        val photos: List<GoogleContributedPhoto> = emptyList(),
        val playGamesUsername: String? = null,
        val playGamesId: String? = null,
        val playGamesTitle: String? = null,
        val playGamesAvatarUrl: String? = null,
        val playGamesBannerUrl: String? = null,
        val playGamesLastGame: String? = null,
        val playGamesLastActive: String? = null,
        val playGamesLastLevelUp: String? = null,
        val playGamesLevel: Int? = null,
        val playGamesXp: String? = null
    ) {
        val mappedLocations: List<String>
            get() = (reviews.map { it.address } + photos.map { it.address })
                .filter { it.isNotBlank() && it != "Google Maps" }
                .distinct()
    }

    private suspend fun discoverGaiaIdFromSearchEngines(
        email: String,
        localPart: String,
        candidateNames: List<String>,
        candidateLocations: List<String>
    ): String? {
        NativeWebScraper.lastCapturedHtml.value?.second?.let { html ->
            if (!isIntelBaseDemoOnly(html, email)) {
                GAIA_ID_FROM_CONTRIB_REGEX.findAll(html).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }?.let { return it }
                STANDALONE_GAIA_REGEX.findAll(html).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }?.let { return it }
            }
        }

        val primaryName = candidateNames.firstOrNull()
        val dorks = buildList {
            add("\"$email\" site:google.com/maps/contrib")
            if (primaryName != null) {
                add("site:google.com/maps/contrib \"$primaryName\"")
                candidateLocations.take(2).forEach { loc ->
                    add("site:google.com/maps/contrib \"$primaryName\" \"$loc\"")
                    add("\"Contributions by $primaryName\" \"$loc\"")
                }
            }
            add("site:google.com/maps/contrib \"$localPart\"")
        }.distinct().take(5)

        for (dork in dorks) {
            searchOpenWebForContribGaiaId(dork, mustContainName = primaryName)?.let { return it }
        }
        return null
    }

    internal suspend fun searchOpenWebForContribGaiaId(dork: String, mustContainName: String? = null): String? = coroutineScope {
        val googleDef = async {
            runCatchingCancellable {
                HostGate.run("google.co.uk", minGapMs = 350) { GoogleCommentScraper.scrapeGoogleSearch(dork) }
            }.getOrDefault(emptyList())
        }
        val braveDef = async {
            runCatchingCancellable {
                HostGate.run("search.brave.com", minGapMs = 300) { OpenWebOsintScraper.scrapeBraveHtml(dork) }
            }.getOrDefault(emptyList())
        }
        val bingDef = async {
            runCatchingCancellable {
                HostGate.run("bing.com", minGapMs = 300) { OpenWebOsintScraper.scrapeBingHtml(dork) }
            }.getOrDefault(emptyList())
        }
        val startpageDef = async {
            runCatchingCancellable {
                HostGate.run("startpage.com", minGapMs = 300) { GoogleCommentScraper.scrapeStartpageGoogleHtml(dork) }
            }.getOrDefault(emptyList())
        }

        val allItems = googleDef.await() + braveDef.await() + bingDef.await() + startpageDef.await()
        for (item in allItems) {
            val blob = "${item.title} ${item.snippet} ${item.url}"
            if (mustContainName == null ||
                blob.contains(mustContainName, ignoreCase = true) ||
                blob.contains(mustContainName.substringBefore(' '), ignoreCase = true)
            ) {
                GAIA_ID_FROM_CONTRIB_REGEX.findAll(blob).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }?.let { return@coroutineScope it }
                Regex("""/maps/contrib/(\d{21})""").findAll(blob).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }?.let { return@coroutineScope it }
            }
        }
        null
    }

    internal suspend fun fetchContributorByGaiaId(gaiaId: String): ParsedContribData = coroutineScope {
        val contribPageUrl = "https://www.google.com/maps/contrib/$gaiaId/reviews?hl=en-GB&gl=uk"
        val masUrl = "https://www.google.com/locationhistory/preview/mas?authuser=0&hl=en-GB&gl=uk&pb=!1m6!1s$gaiaId!3s!6m3!4m1!1e1!4m1!1e3!2m2!1i20!2s!5m2!1s!7e81!8m5!1b1!2b1!3b1!5b1!7b1!11m0!13m1!1e2"
        val ugcRpcUrl = "https://www.google.com/maps/rpc/listugcposts?authuser=0&hl=en-GB&gl=uk&pb=!1m6!1s$gaiaId!3s!6m3!4m1!1e1!4m1!1e3!2m2!1i20!2s!5m2!1s!7e81!8m5!1b1!2b1!3b1!5b1!7b1!11m0!13m1!1e2"

        val htmlDef = async {
            val resp = ScanHttp.get(
                url = contribPageUrl,
                timeoutMs = 8_500,
                headers = mapOf(
                    "User-Agent" to DESKTOP_UA,
                    "Cookie" to GOOGLE_CONSENT_COOKIE,
                    "Accept-Language" to "en-GB,en;q=0.9"
                ),
                maxBodyChars = 1_500_000
            )
            if (resp.isOk && resp.body.isNotBlank()) {
                parseContributorHtml(resp.body, gaiaIdHint = gaiaId)
            } else null
        }

        val masDef = async {
            val resp = ScanHttp.get(
                url = masUrl,
                timeoutMs = 8_500,
                headers = mapOf(
                    "User-Agent" to DESKTOP_UA,
                    "Cookie" to GOOGLE_CONSENT_COOKIE,
                    "Accept-Language" to "en-GB,en;q=0.9"
                ),
                maxBodyChars = 2_000_000
            )
            if (resp.isOk && resp.body.isNotBlank()) {
                parseLocationHistoryMasJson(gaiaId, resp.body)
            } else null
        }

        val rpcDef = async {
            val resp = ScanHttp.get(
                url = ugcRpcUrl,
                timeoutMs = 8_500,
                headers = mapOf(
                    "User-Agent" to DESKTOP_UA,
                    "Cookie" to GOOGLE_CONSENT_COOKIE,
                    "Accept-Language" to "en-GB,en;q=0.9"
                ),
                maxBodyChars = 2_000_000
            )
            if (resp.isOk && resp.body.isNotBlank()) {
                parseLocationHistoryMasJson(gaiaId, resp.body)
            } else null
        }

        val jsDef = async {
            NativeWebScraper.scrapeGoogleMapsContributorJs(gaiaId)
        }

        val htmlParsed = htmlDef.await()
        val masParsed = masDef.await()
        val rpcParsed = rpcDef.await()
        val jsParsed = jsDef.await() ?: ParsedContribData(gaiaId = gaiaId)

        val bestName = listOfNotNull(
            masParsed?.fullName,
            htmlParsed?.fullName,
            rpcParsed?.fullName,
            jsParsed.fullName
        ).firstOrNull { !NativeWebScraper.isBogusGoogleName(it) }

        val bestAvatar = listOfNotNull(
            masParsed?.avatarUrl,
            htmlParsed?.avatarUrl,
            rpcParsed?.avatarUrl,
            jsParsed.avatarUrl
        ).firstOrNull { it.startsWith("http") && !NativeWebScraper.isDefaultMonogramUrl(it) }

        val mergedReviews = NativeWebScraper.mergeReviewLists(
            masParsed?.reviews.orEmpty() + rpcParsed?.reviews.orEmpty() + htmlParsed?.reviews.orEmpty(),
            jsParsed.reviews
        )

        val mergedPhotos = (htmlParsed?.photos.orEmpty() + masParsed?.photos.orEmpty() + rpcParsed?.photos.orEmpty() + jsParsed.photos)
            .distinctBy { it.url }

        jsParsed.copy(
            gaiaId = gaiaId,
            fullName = bestName,
            avatarUrl = bestAvatar,
            levelLabel = masParsed?.levelLabel ?: htmlParsed?.levelLabel ?: rpcParsed?.levelLabel ?: jsParsed.levelLabel,
            reviewsCount = htmlParsed?.reviewsCount ?: jsParsed.reviewsCount ?: mergedReviews.size.takeIf { it > 0 },
            ratingsCount = htmlParsed?.ratingsCount ?: jsParsed.ratingsCount,
            photosCount = htmlParsed?.photosCount ?: jsParsed.photosCount ?: mergedPhotos.size.takeIf { it > 0 },
            firstSeenDate = masParsed?.firstSeenDate ?: rpcParsed?.firstSeenDate ?: jsParsed.firstSeenDate,
            lastSeenDate = masParsed?.lastSeenDate ?: rpcParsed?.lastSeenDate ?: jsParsed.lastSeenDate,
            reviews = mergedReviews,
            photos = mergedPhotos
        )
    }

    suspend fun fetchContributorReviewsByGaiaId(gaiaId: String): List<GoogleMapsReview> =
        fetchContributorByGaiaId(gaiaId).reviews

    private suspend fun searchGoogleMapsReviewsByName(
        cleanName: String,
        cities: List<String>,
        gaiaIdHint: String?
    ): ParsedContribData = coroutineScope {
        val mapsQueries = buildList {
            cities.take(3).forEach { city ->
                add("\"$cleanName\" \"$city\" site:google.com/maps")
            }
            add("site:google.com/maps/contrib \"$cleanName\"")
            add("\"Contributions by $cleanName\"")
        }.distinct().take(6)

        val jobs = mapsQueries.map { q ->
            async {
                val googleItems = runCatchingCancellable {
                    HostGate.run("google.co.uk", minGapMs = 350) {
                        GoogleCommentScraper.scrapeGoogleSearch(q)
                    }
                }.getOrDefault(emptyList())
                val braveItems = runCatchingCancellable {
                    HostGate.run("search.brave.com", minGapMs = 300) {
                        OpenWebOsintScraper.scrapeBraveHtml(q)
                    }
                }.getOrDefault(emptyList())
                val bingItems = runCatchingCancellable {
                    HostGate.run("bing.com", minGapMs = 300) {
                        OpenWebOsintScraper.scrapeBingHtml(q)
                    }
                }.getOrDefault(emptyList())
                googleItems + braveItems + bingItems
            }
        }

        val allItems = jobs.awaitAll().flatten()
        var foundGaia = gaiaIdHint
        val reviews = mutableListOf<GoogleMapsReview>()

        for (item in allItems) {
            val blob = "${item.title} ${item.snippet} ${item.url}"
            if (foundGaia == null) {
                foundGaia = GAIA_ID_FROM_CONTRIB_REGEX.findAll(blob).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }
                    ?: extractGaiaIdForNameFromPayload(blob, cleanName)
            }
            if (item.url.contains("/maps/", ignoreCase = true) &&
                blob.contains(cleanName.substringBefore(' '), ignoreCase = true)
            ) {
                val title = item.title
                    .replace(Regex("""\s*[-|·]\s*Google Maps.*$""", RegexOption.IGNORE_CASE), "")
                    .trim()
                val coordMatch = COORD_PAIR_REGEX.find(blob)
                val lat = coordMatch?.groupValues?.get(1)?.toDoubleOrNull()
                val lng = coordMatch?.groupValues?.get(2)?.toDoubleOrNull()
                if (title.isNotBlank() && !NativeWebScraper.isBogusGoogleName(title)) {
                    reviews += GoogleMapsReview(
                        title = title,
                        address = extractUkAddressOrFallback(item.snippet),
                        ratingLabel = "5 stars",
                        commentText = item.snippet,
                        reviewUrl = item.url,
                        stars = 5,
                        latitude = lat,
                        longitude = lng
                    )
                }
            }
        }

        if (foundGaia != null && foundGaia != gaiaIdHint) {
            val fromGaia = fetchContributorByGaiaId(foundGaia)
            return@coroutineScope fromGaia.copy(
                reviews = NativeWebScraper.mergeReviewLists(fromGaia.reviews, reviews)
            )
        }

        ParsedContribData(
            gaiaId = foundGaia,
            reviews = reviews
        )
    }

    private fun unescapeGoogleScriptPayload(raw: String): String =
        raw.replace("""\"""", "\"")
            .replace("""\\u003d""", "=")
            .replace("""\u003d""", "=")
            .replace("""\\u0026""", "&")
            .replace("""\u0026""", "&")
            .replace("""\/""", "/")

    internal fun parseContributorHtml(
        html: String,
        gaiaIdHint: String? = null
    ): ParsedContribData {
        if (html.isBlank()) return ParsedContribData(gaiaId = gaiaIdHint)

        val unescaped = unescapeGoogleScriptPayload(html)

        val gaiaId = gaiaIdHint?.takeUnless { it == DEMO_GAIA_ID }
            ?: GAIA_ID_FROM_CONTRIB_REGEX.findAll(unescaped)
                .map { it.groupValues[1] }
                .firstOrNull { it != DEMO_GAIA_ID }

        val ogTitleMatch = OG_TITLE_REGEX.find(html)
        val rawOgTitle = (ogTitleMatch?.groupValues?.get(1)?.ifBlank { ogTitleMatch.groupValues[2] })
            ?.let { cleanHtmlText(it) }
        val ogFullName = rawOgTitle
            ?.replace(Regex("""^Contributions\s+by\s+""", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("""\s*[-|·]\s*Google Maps.*$""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.let { sanitizeExtractedDomName(it) }

        val scriptFullName = Regex("""\["([A-Z][a-zA-Z'-]+(?:\s+[A-Z][a-zA-Z'-]+){1,3})"\s*,\s*"https://lh\d+\.googleusercontent\.com/a""")
            .find(unescaped)?.groupValues?.get(1)
            ?.let { sanitizeExtractedDomName(it) }

        val fullName = ogFullName ?: scriptFullName

        val ogDescMatch = OG_DESC_REGEX.find(html)
        val ogDesc = (ogDescMatch?.groupValues?.get(1)?.ifBlank { ogDescMatch.groupValues[2] })
            ?.let { cleanHtmlText(it) }.orEmpty()

        val ogImgMatch = OG_IMAGE_REGEX.find(html)
        val ogImage = (ogImgMatch?.groupValues?.get(1)?.ifBlank { ogImgMatch.groupValues[2] })
            ?.takeIf { it.startsWith("http") && !NativeWebScraper.isDefaultMonogramUrl(it) }

        val scriptAvatar = Regex("""https://lh\d+\.googleusercontent\.com/a-/[^\s"'<>\\]+|https://lh\d+\.googleusercontent\.com/a/[^\s"'<>\\]+""")
            .find(unescaped)?.value
            ?.takeUnless { NativeWebScraper.isDefaultMonogramUrl(it) }

        val levelLabel = Regex("""(Level\s+\d+\s+Local\s+Guide)""", RegexOption.IGNORE_CASE)
            .find(ogDesc)?.groupValues?.get(1)

        val reviewsCount = Regex("""\b(\d+)\s+Reviews?\b""", RegexOption.IGNORE_CASE).find(ogDesc)?.groupValues?.get(1)?.toIntOrNull()
        val ratingsCount = Regex("""\b(\d+)\s+Ratings?\b""", RegexOption.IGNORE_CASE).find(ogDesc)?.groupValues?.get(1)?.toIntOrNull()
        val photosCount = Regex("""\b(\d+)\s+Photos?\b""", RegexOption.IGNORE_CASE).find(ogDesc)?.groupValues?.get(1)?.toIntOrNull()
        val answersCount = Regex("""\b(\d+)\s+Answers?\b""", RegexOption.IGNORE_CASE).find(ogDesc)?.groupValues?.get(1)?.toIntOrNull()
        val qaCount = Regex("""\b(\d+)\s+Q(?:&amp;|&)A\b""", RegexOption.IGNORE_CASE).find(ogDesc)?.groupValues?.get(1)?.toIntOrNull()

        val reviews = parseReviewsFromContribHtml(unescaped, gaiaId)
        val photos = parsePhotosFromContribHtml(unescaped, gaiaId)

        return ParsedContribData(
            gaiaId = gaiaId,
            fullName = fullName,
            avatarUrl = ogImage ?: scriptAvatar,
            profileUrl = gaiaId?.let { "https://www.google.com/maps/contrib/$it" },
            lastSeenDate = null,
            levelLabel = levelLabel,
            reviewsCount = reviewsCount,
            ratingsCount = ratingsCount,
            photosCount = photosCount,
            answersCount = answersCount,
            qaCount = qaCount,
            reviews = reviews,
            photos = photos
        )
    }

    internal fun parseReviewsFromContribHtml(html: String, gaiaId: String? = null): List<GoogleMapsReview> {
        val unescaped = unescapeGoogleScriptPayload(html)
        val results = mutableListOf<GoogleMapsReview>()

        val blocks = unescaped.split(Regex("""class=["'][^"']*jftiEf[^"']*["']""", RegexOption.IGNORE_CASE)).drop(1)
        for (rawBlock in blocks.take(25)) {
            val block = rawBlock.take(6_000)
            val title = Regex("""class=["'][^"']*d4r55[^"']*["'][^>]*>(.*?)</""", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.groupValues?.get(1)?.let { cleanHtmlText(it) } ?: continue
            val address = Regex("""class=["'][^"']*(?:rR85c|RfnDt|xJVozb|fontBodySmall)[^"']*["'][^>]*>(.*?)</""", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.groupValues?.get(1)?.let { cleanHtmlText(it) }.orEmpty()
            val stars = Regex("""aria-label=["'](\d)\s*stars?["']""", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 5
            val dateLabel = Regex("""class=["'][^"']*rsqaWe[^"']*["'][^>]*>(.*?)</""", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.groupValues?.get(1)?.let { cleanHtmlText(it) }
                ?: RELATIVE_DATE_REGEX.find(block)?.groupValues?.get(1).orEmpty()
            val comments = Regex("""class=["'][^"']*wiI7pd[^"']*["'][^>]*>(.*?)</""", RegexOption.DOT_MATCHES_ALL)
                .findAll(block).map { cleanHtmlText(it.groupValues[1]) }.toList()
            val comment = comments.firstOrNull().orEmpty()
            val ownerReply = if (comments.size > 1) comments[1] else Regex("""class=["'][^"']*CDe7pd[^"']*["'].*?class=["'][^"']*wiI7pd[^"']*["'][^>]*>(.*?)</""", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.groupValues?.get(1)?.let { cleanHtmlText(it) }.orEmpty()
            val coords = COORD_PAIR_REGEX.find(block) ?: JSON_COORD_ARRAY_REGEX.find(block)
            val lat = coords?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 10000.0).roundToInt() / 10000.0 }
            val lng = coords?.groupValues?.get(2)?.toDoubleOrNull()?.let { (it * 10000.0).roundToInt() / 10000.0 }

            results += normalizeShiftedReview(
                GoogleMapsReview(
                    title = title,
                    address = address.ifBlank { "Google Maps" },
                    ratingLabel = "$stars stars",
                    commentText = comment,
                    ownerReply = ownerReply,
                    dateLabel = dateLabel,
                    timestampIso = EmailAttributionEngine.normalizeDateToIso(dateLabel),
                    reviewUrl = gaiaId?.let { "https://www.google.com/maps/contrib/$it/reviews" }.orEmpty(),
                    stars = stars,
                    latitude = lat,
                    longitude = lng
                )
            )
        }

        val jsonCoordMatches = JSON_COORD_ARRAY_REGEX.findAll(unescaped).toList()
        for (m in jsonCoordMatches.take(25)) {
            val lat = m.groupValues[1].toDoubleOrNull() ?: continue
            val lng = m.groupValues[2].toDoubleOrNull() ?: continue
            val windowStart = (m.range.first - 700).coerceAtLeast(0)
            val windowEnd = (m.range.last + 700).coerceAtMost(unescaped.length)
            val slice = unescaped.substring(windowStart, windowEnd)

            val quotedStrings = Regex(""""([^"\\]{3,280})"""").findAll(slice)
                .map { it.groupValues[1] }
                .filterNot { it.startsWith("http") || it.startsWith("0x") || it.startsWith("ChIJ") }
                .toList()

            val addressCandidate = quotedStrings.firstOrNull {
                it.contains(",") && (Regex("""\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b""", RegexOption.IGNORE_CASE).containsMatchIn(it) ||
                    it.contains(" Rd", true) || it.contains(" St", true) || it.contains(" Ave", true) || it.contains(" Ln", true) ||
                    it.contains(" Road", true) || it.contains(" Street", true) || it.contains("UK", true) || it.contains("United Kingdom", true))
            } ?: continue

            val titleCandidate = quotedStrings.firstOrNull {
                it != addressCandidate && !it.contains("ago", true) && it.length in 3..55 && !NativeWebScraper.isBogusGoogleName(it)
            } ?: addressCandidate.substringBefore(',')

            val dateCandidate = RELATIVE_DATE_REGEX.find(slice)?.groupValues?.get(1).orEmpty()
            val commentCandidate = quotedStrings.firstOrNull {
                it != titleCandidate && it != addressCandidate && !it.equals(dateCandidate, true) && it.length > 15 && ' ' in it
            }.orEmpty()

            results += normalizeShiftedReview(
                GoogleMapsReview(
                    title = cleanHtmlText(titleCandidate),
                    address = cleanHtmlText(addressCandidate),
                    ratingLabel = "5 stars",
                    commentText = cleanHtmlText(commentCandidate),
                    dateLabel = dateCandidate,
                    timestampIso = EmailAttributionEngine.normalizeDateToIso(dateCandidate),
                    reviewUrl = gaiaId?.let { "https://www.google.com/maps/contrib/$it/reviews" }.orEmpty(),
                    stars = 5,
                    latitude = (lat * 10000.0).roundToInt() / 10000.0,
                    longitude = (lng * 10000.0).roundToInt() / 10000.0
                )
            )
        }

        return results.distinctBy { "${it.title.lowercase().trim()}|${it.address.lowercase().trim()}" }
    }

    internal fun parsePhotosFromContribHtml(html: String, gaiaId: String? = null): List<GoogleContributedPhoto> {
        val unescaped = unescapeGoogleScriptPayload(html)
        val photos = mutableListOf<GoogleContributedPhoto>()
        val photoRegex = Regex(
            """https://lh\d+\.googleusercontent\.com/(?:p|gps-cs-s|geougc)/[A-Za-z0-9_-]{16,}(?:=[^"'\s<>)]*)?""",
            RegexOption.IGNORE_CASE
        )

        for (m in photoRegex.findAll(unescaped)) {
            val rawUrl = m.value.substringBefore('"').substringBefore('\'')
            val highResUrl = if ('=' in rawUrl) "${rawUrl.substringBefore('=')}=w600-h600-k-no" else "$rawUrl=w600-h600-k-no"
            val winStart = (m.range.first - 350).coerceAtLeast(0)
            val winEnd = (m.range.last + 350).coerceAtMost(unescaped.length)
            val slice = unescaped.substring(winStart, winEnd)

            val coords = JSON_COORD_ARRAY_REGEX.find(slice) ?: COORD_PAIR_REGEX.find(slice)
            val lat = coords?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 10000.0).roundToInt() / 10000.0 }
            val lng = coords?.groupValues?.get(2)?.toDoubleOrNull()?.let { (it * 10000.0).roundToInt() / 10000.0 }

            val placeName = Regex(""""([A-Za-z0-9][A-Za-z0-9 '&.,-]{3,45})"""")
                .findAll(slice)
                .map { it.groupValues[1] }
                .firstOrNull { !it.contains("googleusercontent") && !it.startsWith("http") && !NativeWebScraper.isBogusGoogleName(it) }
                ?: "Google Maps Photo"

            photos += GoogleContributedPhoto(
                url = highResUrl,
                placeName = cleanHtmlText(placeName),
                pageUrl = gaiaId?.let { "https://www.google.com/maps/contrib/$it/photos" } ?: highResUrl,
                latitude = lat,
                longitude = lng
            )
            if (photos.size >= 12) break
        }

        return photos.distinctBy { it.url }
    }

    private fun extractDomLines(html: String): List<String> {
        val withoutScripts = html
            .replace(Regex("(?is)<(script|style)\\b.*?</\\1>"), " ")
            .replace(Regex("(?i)</?(div|p|br|li|h[1-6]|tr|section|article|span)\\b[^>]*>"), "\n")
            .replace(TAG_STRIP, " ")
        return withoutScripts
            .lineSequence()
            .map { BreachCatalog.plainText(it).trim() }
            .filter { it.isNotBlank() }
            .toList()
    }

    private fun sanitizeExtractedDomName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val words = raw.trim()
            .split(Regex("\\s+"))
            .takeWhile { w -> w.lowercase().trim(',', '.', ':') !in DOM_NAME_STOP_WORDS }
            .take(3)
        if (words.size < 2) return null
        val candidate = words.joinToString(" ")
        return candidate.takeUnless { NativeWebScraper.isBogusGoogleName(it) }
    }

    private fun parseReviewsWithCommentsFromDomLines(lines: List<String>, gaiaId: String?): List<GoogleMapsReview> {
        val reviews = mutableListOf<GoogleMapsReview>()
        val startIdx = lines.indexOfFirst {
            it.startsWith("Reviews · showing", ignoreCase = true) ||
                it.equals("Reviews", ignoreCase = true)
        }
        if (startIdx < 0) return emptyList()

        val endIdx = lines.drop(startIdx + 1).indexOfFirst {
            it.startsWith("Photos · showing", ignoreCase = true) ||
                it.startsWith("Location Estimate", ignoreCase = true) ||
                it.equals("Google Play Games", ignoreCase = true)
        }.let { if (it < 0) minOf(lines.size, startIdx + 120) else startIdx + 1 + it }

        val sectionLines = lines.subList(startIdx + 1, endIdx)
            .filterNot {
                it.startsWith("View all", ignoreCase = true) ||
                    it.startsWith("Show less", ignoreCase = true) ||
                    it.contains("showing ", ignoreCase = true) ||
                    it.startsWith("·") ||
                    it.all { c -> c == '★' || c == '☆' || c.isWhitespace() }
            }

        val cardBuffer = mutableListOf<String>()
        var i = 0
        while (i < sectionLines.size) {
            val line = sectionLines[i]
            val dateMatch = RELATIVE_DATE_REGEX.find(line)
            if (dateMatch != null) {
                val dateLbl = dateMatch.groupValues[1].trim()
                var coords = COORD_PAIR_REGEX.find(line)
                if (coords == null && i + 1 < sectionLines.size) {
                    val nextCoords = COORD_PAIR_REGEX.find(sectionLines[i + 1])
                    if (nextCoords != null) {
                        coords = nextCoords
                        i++
                    }
                }
                val lat = coords?.groupValues?.get(1)?.toDoubleOrNull()
                val lng = coords?.groupValues?.get(2)?.toDoubleOrNull()

                if (cardBuffer.isNotEmpty()) {
                    val rawTitle = cardBuffer[0].replace(Regex("[★☆]+"), "").trim()
                    val addr = cardBuffer.getOrNull(1)?.trim().orEmpty()
                    val comment = if (cardBuffer.size > 2) {
                        cardBuffer.drop(2).joinToString(" ").trim()
                    } else ""

                    if (rawTitle.isNotBlank() && !NativeWebScraper.isBogusGoogleName(rawTitle)) {
                        reviews += normalizeShiftedReview(
                            GoogleMapsReview(
                                title = rawTitle,
                                address = addr.ifBlank { "Google Maps" },
                                ratingLabel = "5 stars",
                                commentText = comment,
                                dateLabel = dateLbl,
                                timestampIso = EmailAttributionEngine.normalizeDateToIso(dateLbl),
                                reviewUrl = gaiaId?.let { "https://www.google.com/maps/contrib/$it/reviews" }.orEmpty(),
                                stars = 5,
                                latitude = lat,
                                longitude = lng
                            )
                        )
                    }
                    cardBuffer.clear()
                }
            } else if (!COORD_PAIR_REGEX.matches(line.removePrefix("◎").trim())) {
                cardBuffer += line
            }
            i++
        }
        return reviews
    }

    internal fun isIntelBaseDemoOnly(html: String, targetEmail: String?): Boolean {
        if (html.isBlank()) return false
        val cleanTarget = targetEmail?.trim()?.lowercase().orEmpty()
        if (cleanTarget.contains("customer3146")) return false
        val plain = cleanHtmlText(html)
        if (cleanTarget.isNotBlank() && plain.contains(cleanTarget, ignoreCase = true)) {
            return false
        }
        return plain.contains("customer3146@gmail.com", ignoreCase = true) ||
            plain.contains("customer-demo", ignoreCase = true) ||
            (plain.contains("Alex Magri", ignoreCase = true) && plain.contains("amagri", ignoreCase = true))
    }

    internal fun parseIntelBaseOrContribDom(
        html: String,
        targetEmail: String? = null
    ): ParsedContribData {
        if (html.isBlank()) return ParsedContribData()

        if (targetEmail != null && isIntelBaseDemoOnly(html, targetEmail)) {
            return ParsedContribData()
        }

        val base = parseContributorHtml(html)
        val plain = cleanHtmlText(html)
        val domLines = extractDomLines(html)

        val gaia = base.gaiaId
            ?: GAIA_ID_FROM_CONTRIB_REGEX.findAll(html).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }
            ?: Regex("""/maps/contrib/(\d{21})""").findAll(plain).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }
            ?: STANDALONE_GAIA_REGEX.findAll(plain).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }
            ?: Regex("""\bID\s+(\d{15,21})\b""").findAll(plain).map { it.groupValues[1] }.firstOrNull { it != DEMO_GAIA_ID }

        val firstSeenHeader = Regex("""First\s+seen[:\s]+([A-Za-z]{3,9}\s+\d{1,2},?\s+20\d{2}|\d{1,2}\s+[A-Za-z]{3,9}\s+20\d{2}|20\d{2}-\d{2}-\d{2})""", RegexOption.IGNORE_CASE)
            .find(plain)?.groupValues?.get(1)?.let { EmailAttributionEngine.normalizeDateToIso(it) }

        val lastSeenHeader = Regex("""Last\s+seen(?:\s+Date)?[:\s]+([A-Za-z]{3,9}\s+\d{1,2},?\s+20\d{2}|\d{1,2}\s+[A-Za-z]{3,9}\s+20\d{2}|20\d{2}-\d{2}-\d{2})""", RegexOption.IGNORE_CASE)
            .find(plain)?.groupValues?.get(1)?.let { EmailAttributionEngine.normalizeDateToIso(it) }

        val lastSeenLineIdx = domLines.indexOfFirst { it.equals("Last Seen Date", ignoreCase = true) }
        val domLastSeen = if (lastSeenLineIdx >= 0 && lastSeenLineIdx + 1 < domLines.size) {
            EmailAttributionEngine.normalizeDateToIso(domLines[lastSeenLineIdx + 1])
                .takeIf { it.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) }
        } else null

        val lastSeen = domLastSeen
            ?: Regex("""Last Seen Date\s*(202\d-\d{2}-\d{2})""", RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1)
            ?: lastSeenHeader

        val fullNameLineIdx = domLines.indexOfFirst {
            it.equals("Full name", ignoreCase = true) || it.equals("Names Found", ignoreCase = true)
        }
        val domFullName = if (fullNameLineIdx >= 0 && fullNameLineIdx + 1 < domLines.size) {
            sanitizeExtractedDomName(domLines[fullNameLineIdx + 1])
        } else null

        // IntelBase cards label the name as "Display Name <name>", either inline or on the next line.
        val displayNameLineIdx = domLines.indexOfFirst {
            it.equals("Display Name", ignoreCase = true) || it.startsWith("Display Name ", ignoreCase = true)
        }
        val domDisplayName = if (displayNameLineIdx < 0) null else {
            val inlineName = domLines[displayNameLineIdx].substring("Display Name".length).trim()
            if (inlineName.isNotEmpty()) {
                sanitizeExtractedDomName(inlineName)
            } else {
                domLines.getOrNull(displayNameLineIdx + 1)?.let { sanitizeExtractedDomName(it) }
            }
        }

        val regexFullName = Regex("""(?:Full name|Names Found)\s+([A-Z][a-zA-Z'-]+(?:\s+[A-Z][a-zA-Z'-]+){1,2})""")
            .find(plain)?.groupValues?.get(1)
            ?.let { sanitizeExtractedDomName(it) }

        val fullName = base.fullName ?: domDisplayName ?: domFullName ?: regexFullName

        val avatarUrl = base.avatarUrl
            ?: Regex("""https://lh\d+\.googleusercontent\.com/a-/[^\s"'<>]+|https://lh\d+\.googleusercontent\.com/a/[^\s"'<>]+""")
                .find(html)?.value
                ?.takeUnless { NativeWebScraper.isDefaultMonogramUrl(it) }

        val mapsSection = plain.substringAfter("Maps Activity", "").take(350)
        val ibReviews = Regex("""\b(\d+)\s+Reviews\b""").find(mapsSection)?.groupValues?.get(1)?.toIntOrNull()
        val ibRatings = Regex("""\b(\d+)\s+Ratings\b""").find(mapsSection)?.groupValues?.get(1)?.toIntOrNull()
        val ibPhotos = Regex("""\b(\d+)\s+Photos\b""").find(mapsSection)?.groupValues?.get(1)?.toIntOrNull()
        val ibAnswers = Regex("""\b(\d+)\s+Answers\b""").find(mapsSection)?.groupValues?.get(1)?.toIntOrNull()
        val ibQa = Regex("""\b(\d+)\s+Q&A\b""").find(mapsSection)?.groupValues?.get(1)?.toIntOrNull()

        val centroidMatch = Regex("""Centroid:\s*(-?\d{1,2}\.\d{3,8})\s*,\s*(-?\d{1,3}\.\d{3,8})""", RegexOption.IGNORE_CASE).find(plain)
        val spreadMatch = Regex("""Spread:\s*(\d+(?:\.\d+)?)\s*km""", RegexOption.IGNORE_CASE).find(plain)
        val domCentroid = if (centroidMatch != null) {
            val cLat = centroidMatch.groupValues[1].toDoubleOrNull()
            val cLng = centroidMatch.groupValues[2].toDoubleOrNull()
            val sp = spreadMatch?.groupValues?.get(1)?.toDoubleOrNull() ?: 5.0
            if (cLat != null && cLng != null) {
                LocationCentroidEstimate(
                    centroidLat = cLat,
                    centroidLng = cLng,
                    spreadKm = sp,
                    reviewCoordCount = ibReviews ?: 1,
                    photoCoordCount = ibPhotos ?: 0
                )
            } else null
        } else null

        val playSection = plain.substringAfter("Google Play Games", "").take(500)
        val playUsername = Regex("""Username\s+([A-Za-z0-9_.-]{3,32})""").find(playSection)?.groupValues?.get(1)
            ?: Regex("""([A-Za-z0-9_.-]{3,32})\s+Google Play Games""", RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1)
                ?.takeUnless { it.equals("Found", ignoreCase = true) || it.equals("on", ignoreCase = true) }
        val playId = Regex("""\bID\s+(a_\d{10,25}|\d{12,25})""").find(playSection)?.groupValues?.get(1)
        val playTitle = Regex("""Title\s+([A-Za-z0-9 ]{2,25}?)(?=\s+(?:Last Played|Last Active|Level|XP|$))""").find(playSection)?.groupValues?.get(1)?.trim()
        val playLastGame = Regex("""Last Played Game\s+(.+?)(?=\s+(?:Last Active|Last Level Up|Level|XP|$))""").find(playSection)?.groupValues?.get(1)?.trim()
        val playLastActive = (Regex("""([0-9]{1,2}\s+[A-Za-z]{3,9}\s+20\d{2}|202\d-\d{2}-\d{2})\s+Last Active""", RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1)
            ?: Regex("""Last Active\s+([0-9]{1,2}\s+[A-Za-z]{3,9}\s+20\d{2}|202\d-\d{2}-\d{2})""", RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1))
            ?.let { EmailAttributionEngine.normalizeDateToIso(it) }
        val playLastLevelUp = (Regex("""([0-9]{1,2}\s+[A-Za-z]{3,9}\s+20\d{2}|202\d-\d{2}-\d{2})\s+Last Level Up""", RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1)
            ?: Regex("""Last Level Up\s+([0-9]{1,2}\s+[A-Za-z]{3,9}\s+20\d{2}|202\d-\d{2}-\d{2})""", RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1))
            ?.let { EmailAttributionEngine.normalizeDateToIso(it) }
        val playLevel = Regex("""Level\s+(\d{1,4})\b""").find(plain)?.groupValues?.get(1)?.toIntOrNull()
        val playXp = Regex("""XP\s+([\d,.]+)\b""", RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1)

        val domLineReviews = parseReviewsWithCommentsFromDomLines(domLines, gaia)

        val extraReviews = mutableListOf<GoogleMapsReview>()
        val cardRegex = Regex(
            """([A-Z][A-Za-z0-9 '&.,-]{2,50})\s+(★{1,5}☆{0,4}|\d\s*stars?)?\s*([A-Za-z0-9 ,.-]{6,95}?)\s+(?:([A-Za-z0-9 ,.!?'":;-]{4,280}?)\s+)?((?:Edited\s+)?(?:\d+|a|an)\s+(?:month|year|day|week)s?\s+ago)\s*◎?\s*(-?\d{1,2}\.\d{4})\s*,\s*(-?\d{1,3}\.\d{4})""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        for (m in cardRegex.findAll(plain)) {
            val title = m.groupValues[1].trim()
            if (NativeWebScraper.isBogusGoogleName(title)) continue
            val starRaw = m.groupValues[2]
            val stars = starRaw.count { it == '★' }.takeIf { it > 0 } ?: 5
            val addr = m.groupValues[3].trim()
            val comment = m.groupValues[4].trim()
            val dateLbl = m.groupValues[5].trim()
            val lat = m.groupValues[6].toDoubleOrNull()
            val lng = m.groupValues[7].toDoubleOrNull()
            extraReviews += normalizeShiftedReview(
                GoogleMapsReview(
                    title = title,
                    address = addr,
                    ratingLabel = "$stars stars",
                    commentText = comment,
                    dateLabel = dateLbl,
                    timestampIso = EmailAttributionEngine.normalizeDateToIso(dateLbl),
                    stars = stars,
                    latitude = lat,
                    longitude = lng
                )
            )
        }

        val allReviews = NativeWebScraper.mergeReviewLists(domLineReviews, base.reviews + extraReviews)

        return base.copy(
            gaiaId = gaia,
            fullName = fullName,
            avatarUrl = avatarUrl,
            firstSeenDate = firstSeenHeader,
            lastSeenDate = lastSeen,
            reviewsCount = ibReviews ?: base.reviewsCount,
            ratingsCount = ibRatings ?: base.ratingsCount,
            photosCount = ibPhotos ?: base.photosCount,
            answersCount = ibAnswers ?: base.answersCount,
            qaCount = ibQa ?: base.qaCount,
            domCentroidEstimate = domCentroid,
            reviews = allReviews,
            playGamesUsername = playUsername,
            playGamesId = playId,
            playGamesTitle = playTitle,
            playGamesLastGame = playLastGame,
            playGamesLastActive = playLastActive,
            playGamesLastLevelUp = playLastLevelUp,
            playGamesLevel = playLevel,
            playGamesXp = playXp
        )
    }

    private data class CalendarCheckResult(
        val isPublic: Boolean,
        val summary: String? = null,
        val ownerName: String? = null
    )

    private fun checkPublicGoogleCalendar(email: String): CalendarCheckResult {
        val icalUrl = "https://calendar.google.com/calendar/ical/${ScanHttp.encode(email)}/public/basic.ics"
        val resp = ScanHttp.get(icalUrl, timeoutMs = 6_000, maxBodyChars = 100_000)
        if (resp.isOk && resp.body.contains("BEGIN:VCALENDAR")) {
            val calName = Regex("""X-WR-CALNAME:(.*)""").find(resp.body)?.groupValues?.get(1)?.trim()
                ?.takeUnless { it.equals(email, ignoreCase = true) }
            return CalendarCheckResult(
                isPublic = true,
                summary = "Public Google Calendar active (${calName ?: email})",
                ownerName = calName?.takeIf { ' ' in it && !it.contains('@') }
            )
        }
        return CalendarCheckResult(isPublic = false)
    }

    private fun searchYouTubeForEmailOrHandle(
        email: String,
        localPart: String,
        candidateNames: List<String>
    ): List<YouTubeChannelHit> {
        val channels = mutableListOf<YouTubeChannelHit>()
        if (localPart.length >= 4) {
            val oembedUrl = "https://www.youtube.com/oembed?url=https://www.youtube.com/@${ScanHttp.encode(localPart)}&format=json"
            val resp = ScanHttp.get(oembedUrl, timeoutMs = 6_000, headers = mapOf("Accept" to "application/json"))
            if (resp.isOk && resp.body.isNotBlank()) {
                runCatchingCancellable {
                    val json = JSONObject(resp.body)
                    val author = json.optString("author_name").takeIf { it.isNotBlank() }
                    val url = json.optString("author_url").ifBlank { "https://www.youtube.com/@$localPart" }
                    if (author != null) {
                        channels += YouTubeChannelHit(
                            title = author,
                            url = url,
                            handle = "@$localPart",
                            description = "YouTube channel matching @$localPart"
                        )
                    }
                }
            }
        }
        return channels
    }

    internal fun computeLocationEstimate(
        reviews: List<GoogleMapsReview>,
        photos: List<GoogleContributedPhoto>
    ): LocationCentroidEstimate? {
        val revCoords = reviews.mapNotNull { r ->
            if (r.latitude != null && r.longitude != null) r.latitude to r.longitude else null
        }
        val photoCoords = photos.mapNotNull { p ->
            if (p.latitude != null && p.longitude != null) p.latitude to p.longitude else null
        }
        val all = revCoords + photoCoords
        if (all.isEmpty()) return null

        val avgLat = all.map { it.first }.average()
        val avgLng = all.map { it.second }.average()

        val maxDistKm = all.maxOfOrNull { (lat, lng) ->
            haversineKm(avgLat, avgLng, lat, lng)
        } ?: 0.0

        return LocationCentroidEstimate(
            centroidLat = (avgLat * 10000.0).roundToInt() / 10000.0,
            centroidLng = (avgLng * 10000.0).roundToInt() / 10000.0,
            spreadKm = (maxDistKm * 10.0).roundToInt() / 10.0,
            reviewCoordCount = revCoords.size,
            photoCoordCount = photoCoords.size
        )
    }

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    internal fun geocodeAddressFree(address: String): Pair<Double, Double>? {
        if (address.isBlank() || address == "Google Maps") return null
        val url = "https://nominatim.openstreetmap.org/search?q=${ScanHttp.encode(address)}&format=json&limit=1"
        val resp = ScanHttp.get(url, timeoutMs = 5_000, headers = mapOf("Accept" to "application/json"))
        if (!resp.isOk || resp.body.isBlank() || !resp.body.trim().startsWith("[")) return null
        return runCatchingCancellable {
            val first = JSONArray(resp.body).optJSONObject(0) ?: return null
            val lat = first.optString("lat").toDoubleOrNull() ?: return null
            val lon = first.optString("lon").toDoubleOrNull() ?: return null
            ((lat * 10000.0).roundToInt() / 10000.0) to ((lon * 10000.0).roundToInt() / 10000.0)
        }.getOrNull()
    }

    internal fun finalizeMetadata(meta: GoogleAccountMetadata): GoogleAccountMetadata {
        val enrichedReviews = meta.reviews.mapIndexed { idx, rawRev ->
            val rev = normalizeShiftedReview(rawRev)
            val stars = Regex("""(\d)""").find(rev.ratingLabel)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 5) ?: rev.stars
            if (rev.latitude != null && rev.longitude != null) {
                rev.copy(stars = stars)
            } else if (idx < 10 && rev.address.length >= 6) {
                val coords = geocodeAddressFree(rev.address)
                rev.copy(stars = stars, latitude = coords?.first, longitude = coords?.second)
            } else {
                rev.copy(stars = stars)
            }
        }
        val cleanAvatar = meta.avatarUrl?.takeUnless { NativeWebScraper.isDefaultMonogramUrl(it) }
        val cleanName = meta.fullName?.takeUnless { NativeWebScraper.isBogusGoogleName(it) }

        val hasMapsActivity = meta.gaiaId != null ||
            enrichedReviews.isNotEmpty() ||
            meta.photos.isNotEmpty() ||
            (meta.totalReviewsCount ?: 0) > 0 ||
            (meta.totalRatingsCount ?: 0) > 0

        val activeApps = buildList {
            if (cleanAvatar != null || meta.photos.isNotEmpty() || (meta.totalPhotosCount ?: 0) > 0 || meta.email.endsWith("@gmail.com", true)) add("Photos")
            if (hasMapsActivity || meta.email.endsWith("@gmail.com", true)) add("Maps")
            if (meta.gaiaId != null || meta.email.endsWith("@gmail.com", true)) add("Meet")
            if (meta.youtubeChannels.isNotEmpty()) add("YouTube")
            if (meta.calendarPublic) add("Calendar")
        }.ifEmpty { meta.activeGoogleApps }

        val estimate = computeLocationEstimate(enrichedReviews, meta.photos) ?: meta.locationEstimate
        val enterprise = !meta.email.substringAfter('@').lowercase().let {
            it in setOf("gmail.com", "googlemail.com", "outlook.com", "hotmail.com", "yahoo.com", "icloud.com")
        }

        val cleanedMeta = meta.copy(
            fullName = cleanName,
            avatarUrl = cleanAvatar,
            isCustomAvatar = cleanAvatar != null,
            reviews = enrichedReviews,
            activeGoogleApps = activeApps,
            enterpriseUser = enterprise,
            locationEstimate = estimate
        )

        val effectiveStatus = when {
            cleanedMeta.accountStatus != "Unknown" -> cleanedMeta.accountStatus
            '@' !in cleanedMeta.email -> "Invalid email format"
            cleanedMeta.hasProfileIdentity -> "Active Google Account"
            else -> "No public index found without direct Gaia ID"
        }

        return cleanedMeta.copy(accountStatus = effectiveStatus)
    }

    private fun extractUkAddressOrFallback(snippet: String): String {
        val ukPostcodeMatch = Regex(
            """([A-Za-z0-9 ,.-]{6,60}\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b)""",
            RegexOption.IGNORE_CASE
        ).find(snippet)
        return ukPostcodeMatch?.groupValues?.get(1)?.trim() ?: "Google Maps"
    }

    private fun cleanHtmlText(raw: String): String =
        BreachCatalog.plainText(raw.replace(TAG_STRIP, " ")).replace(WS_REGEX, " ").trim()

    internal fun extractGaiaIdForNameFromPayload(payload: String, targetReviewerName: String): String? {
        val unescaped = unescapeGoogleScriptPayload(payload)
        val escapedName = Regex.escape(targetReviewerName.trim())
        val pattern = Regex(
            """\["$escapedName"\s*,\s*"https://lh3\.googleusercontent\.com/[^"]*"\s*,\s*\["https://www\.google\.com/maps/contrib/(\d{21})""",
            RegexOption.IGNORE_CASE
        )
        pattern.find(unescaped)?.groupValues?.get(1)?.let { return it }

        val nameRegex = Regex(""""$escapedName"""", RegexOption.IGNORE_CASE)
        for (m in nameRegex.findAll(unescaped)) {
            val start = maxOf(0, m.range.first - 250)
            val end = minOf(unescaped.length, m.range.last + 350)
            val window = unescaped.substring(start, end)
            val gaiaMatch = GAIA_ID_FROM_CONTRIB_REGEX.find(window)?.groupValues?.get(1)
            if (gaiaMatch != null) return gaiaMatch
        }
        return null
    }

    internal fun parseLocationHistoryMasJson(gaiaId: String, rawBody: String): ParsedContribData? {
        val cleanJson = rawBody.trimStart().let {
            if (it.startsWith(")]}'")) it.substringAfter('\n').trim() else it
        }
        if (!cleanJson.startsWith("[")) return parseContributorHtml(rawBody, gaiaId).takeIf { it.fullName != null || it.reviews.isNotEmpty() }

        return runCatchingCancellable {
            val root = JSONArray(cleanJson)

            var fullName: String? = null
            var avatarUrl: String? = null

            val profileArr = root.optJSONArray(16)
            if (profileArr != null) {
                fullName = profileArr.optString(0)?.takeIf { it.isNotBlank() && it != "null" && !NativeWebScraper.isBogusGoogleName(it) }
                avatarUrl = profileArr
                    .optJSONArray(1)
                    ?.optJSONArray(6)
                    ?.optString(0)
                    ?.takeIf { it.startsWith("http") && !NativeWebScraper.isDefaultMonogramUrl(it) }
            }

            if (fullName == null || avatarUrl == null) {
                fun searchProfileDeep(element: Any?) {
                    when (element) {
                        is JSONArray -> {
                            for (i in 0 until element.length()) {
                                searchProfileDeep(element.opt(i))
                            }
                        }
                        is JSONObject -> {
                            for (key in element.keys()) {
                                searchProfileDeep(element.opt(key))
                            }
                        }
                        is String -> {
                            if (avatarUrl == null && element.startsWith("https://lh") && element.contains("googleusercontent.com/a") && !NativeWebScraper.isDefaultMonogramUrl(element)) {
                                avatarUrl = element
                            }
                            if (fullName == null && element.length in 3..40 && ' ' in element && !element.startsWith("http") && !NativeWebScraper.isBogusGoogleName(element)) {
                                if (Regex("""^[A-Z][a-zA-Z'-]+(?:\s+[A-Z][a-zA-Z'-]+)+$""").matches(element)) {
                                    fullName = element
                                }
                            }
                        }
                    }
                }
                searchProfileDeep(root)
            }

            val statsBlock = profileArr?.optJSONArray(8)
            val guideLevel = statsBlock?.optJSONArray(2)?.optInt(0, 0) ?: 0
            val guidePoints = statsBlock?.optJSONArray(1)?.optInt(0, 0) ?: 0
            val countsBlock = statsBlock?.optJSONArray(3)
            val countsSummary = if (countsBlock != null) {
                (0 until countsBlock.length()).mapNotNull { i ->
                    countsBlock.optJSONArray(i)?.optString(1)?.takeIf { s ->
                        s.isNotBlank() && s != "0 answers" && s != "0 edits" && s != "0 videos" &&
                            s != "0 places added" && s != "0 roads added" && s != "0 facts checked" &&
                            s != "0 Q&A" && s != "0 published lists"
                    }
                }.joinToString(" • ")
            } else ""

            val localGuideSummary = buildList {
                if (guideLevel > 0) add("Local Guide Level $guideLevel")
                if (guidePoints > 0) add("$guidePoints pts")
                if (countsSummary.isNotBlank()) add(countsSummary)
            }.joinToString(" • ").takeIf { it.isNotBlank() }

            val reviews = mutableListOf<GoogleMapsReview>()
            var latestMicros = 0L

            fun parseReviewArrayItem(item: JSONArray) {
                val place = item.optJSONArray(1)?.optJSONArray(0)
                val placeName = place?.optString(4)?.takeIf { it.isNotBlank() && it != "null" } ?: return
                val rawAddress = place.optString(5).takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                val formattedAddress = formatContributorAddress(rawAddress)

                val coordsArr = place.optJSONArray(12) ?: place.optJSONArray(9)
                val lat = coordsArr?.optDouble(2)?.takeIf { !it.isNaN() }
                val lng = coordsArr?.optDouble(3)?.takeIf { !it.isNaN() }

                val rev = item.optJSONArray(2) ?: return
                val timeBlock = rev.optJSONArray(1)
                val createdMicros = timeBlock?.optLong(2, 0L) ?: 0L
                val updatedMicros = timeBlock?.optLong(3, 0L) ?: 0L
                val effectiveMicros = maxOf(createdMicros, updatedMicros)
                if (effectiveMicros > latestMicros) {
                    latestMicros = effectiveMicros
                }
                val isoDate = formatMicrosToIsoDate(effectiveMicros)
                val relativeDate = timeBlock?.optString(6)?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()

                val ratingBlock = rev.optJSONArray(2)
                val stars = ratingBlock?.optJSONArray(0)?.optInt(0, 0) ?: 0
                val ratingLabel = if (stars > 0) "$stars/5 stars" else "Reviewed"

                val commentText = ratingBlock
                    ?.optJSONArray(15)
                    ?.optJSONArray(0)
                    ?.optString(0)
                    ?.takeIf { it.isNotBlank() && it != "null" }
                    .orEmpty()

                val ownerReply = rev.optJSONArray(3)
                    ?.optJSONArray(14)
                    ?.optJSONArray(0)
                    ?.optString(0)
                    ?.takeIf { it.isNotBlank() && it != "null" }
                    .orEmpty()

                val reviewUrl = rev.optJSONArray(4)
                    ?.optJSONArray(3)
                    ?.optString(0)
                    ?.takeIf { it.startsWith("http") }
                    .orEmpty()

                reviews += normalizeShiftedReview(
                    GoogleMapsReview(
                        title = placeName,
                        address = formattedAddress.ifBlank { rawAddress },
                        ratingLabel = ratingLabel,
                        commentText = commentText,
                        dateLabel = relativeDate,
                        reviewUrl = reviewUrl,
                        timestampIso = isoDate ?: "",
                        ownerReply = ownerReply,
                        stars = if (stars > 0) stars else 5,
                        latitude = lat,
                        longitude = lng
                    )
                )
            }

            val reviewsContainer = root.optJSONArray(45)?.optJSONArray(0)
            if (reviewsContainer != null) {
                for (i in 0 until reviewsContainer.length()) {
                    val item = reviewsContainer.optJSONArray(i) ?: continue
                    parseReviewArrayItem(item)
                }
            }

            if (reviews.isEmpty()) {
                fun searchReviewsDeep(element: Any?) {
                    if (element is JSONArray) {
                        if (element.length() >= 3 && element.optJSONArray(1) != null && element.optJSONArray(2) != null) {
                            parseReviewArrayItem(element)
                        }
                        for (i in 0 until element.length()) {
                            searchReviewsDeep(element.opt(i))
                        }
                    }
                }
                searchReviewsDeep(root)
            }

            val lastSeenIso = formatMicrosToIsoDate(latestMicros)

            ParsedContribData(
                gaiaId = gaiaId,
                fullName = fullName,
                avatarUrl = avatarUrl,
                levelLabel = localGuideSummary,
                lastSeenDate = lastSeenIso,
                reviews = reviews
            )
        }.getOrNull() ?: parseContributorHtml(rawBody, gaiaId).takeIf { it.fullName != null || it.reviews.isNotEmpty() }
    }

    private fun formatContributorAddress(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isBlank()) return ""
        val ukPostcodeRegex = Regex("""\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b""", RegexOption.IGNORE_CASE)
        return if (ukPostcodeRegex.containsMatchIn(trimmed) &&
            !trimmed.endsWith("United Kingdom", ignoreCase = true) &&
            !trimmed.endsWith("UK", ignoreCase = true)
        ) {
            "$trimmed, United Kingdom"
        } else {
            trimmed
        }
    }

    private fun formatMicrosToIsoDate(micros: Long): String? {
        if (micros <= 0L) return null
        val millis = micros / 1_000L
        if (millis <= 946684800000L || millis > System.currentTimeMillis()) return null
        return runCatchingCancellable {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
            sdf.format(java.util.Date(millis))
        }.getOrNull()
    }
}
