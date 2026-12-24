package com.example.phone_number_lookup

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

data class InAppBrowserRequest(
    val url: String,
    val title: String = "In-App OSINT Viewer",
    /** True for adult result links: open through the selected proxy website. */
    val viaProxy: Boolean = false
)

object NativeWebScraper {

    private const val PREFS_NAME = "osint_harvest_cache_v4"
    private const val GAIA_INDEX_PREFS = "osint_gaia_index_v1"
    private const val DEMO_GAIA_ID = "117691481957234822416"

    @Volatile
    private var appContext: Context? = null

    private val scrapeMutex = Mutex()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val _browserRequest = MutableStateFlow<InAppBrowserRequest?>(null)
    val browserRequest: StateFlow<InAppBrowserRequest?> = _browserRequest.asStateFlow()

    private val _lastCapturedHtml = MutableStateFlow<Pair<String, String>?>(null)
    val lastCapturedHtml: StateFlow<Pair<String, String>?> = _lastCapturedHtml.asStateFlow()

    private val harvestCache = ConcurrentHashMap<String, GoogleAccountMetadata>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    internal fun getRuntimeAuthPrefs(): android.content.SharedPreferences? =
        getSafeContext()?.getSharedPreferences("osint_runtime_auth", Context.MODE_PRIVATE)

    fun saveGooglePeopleToken(token: String) {
        getRuntimeAuthPrefs()?.edit()?.putString("google_people_token", token.trim())?.apply()
        harvestCache.clear()
    }

    suspend fun linkAndScrapeGaiaIdForEmail(email: String, rawGaiaOrUrl: String): GoogleAccountMetadata? =
        withContext(Dispatchers.IO) {
            val gaia = Regex("""(\d{21})""").find(rawGaiaOrUrl)?.groupValues?.get(1) ?: return@withContext null
            val cleanEmail = email.trim().lowercase()
            val contrib = GoogleMetadataExtractor.fetchContributorByGaiaId(gaia)
            enrichWithPublicContribAndCache(cleanEmail, contrib)
        }

    @SuppressLint("PrivateApi")
    internal fun getSafeContext(): Context? {
        appContext?.let { return it }
        return runCatchingCancellable {
            val activityThread = Class.forName("android.app.ActivityThread")
            val app = activityThread.getMethod("currentApplication").invoke(null) as? Application
            app?.applicationContext?.also { appContext = it }
        }.getOrNull()
    }

    internal fun saveResolvedGaiaIndex(email: String, gaiaId: String, fullName: String?, avatarUrl: String?, lastSeen: String?) {
        val ctx = getSafeContext() ?: return
        if (gaiaId.length != 21 || gaiaId == DEMO_GAIA_ID) return
        runCatchingCancellable {
            val existingRaw = ctx.getSharedPreferences(GAIA_INDEX_PREFS, Context.MODE_PRIVATE)
                .getString(email.trim().lowercase(), null)
            val existing = if (existingRaw != null) runCatchingCancellable { JSONObject(existingRaw) }.getOrNull() else null
            val obj = JSONObject().apply {
                put("gaiaId", gaiaId)
                put("fullName", fullName?.takeUnless { isBogusGoogleName(it) } ?: existing?.optString("fullName").orEmpty())
                put("avatarUrl", avatarUrl?.takeUnless { isDefaultMonogramUrl(it) } ?: existing?.optString("avatarUrl").orEmpty())
                put("lastSeen", lastSeen ?: existing?.optString("lastSeen").orEmpty())
            }
            ctx.getSharedPreferences(GAIA_INDEX_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(email.trim().lowercase(), obj.toString())
                .apply()
        }
    }

    internal fun loadResolvedGaiaIndex(email: String): GoogleMetadataExtractor.ParsedContribData? {
        val ctx = getSafeContext() ?: return null
        val raw = ctx.getSharedPreferences(GAIA_INDEX_PREFS, Context.MODE_PRIVATE)
            .getString(email.trim().lowercase(), null) ?: return null
        return runCatchingCancellable {
            val obj = JSONObject(raw)
            val gaia = obj.optString("gaiaId").takeIf { it.length == 21 && it != DEMO_GAIA_ID } ?: return null
            GoogleMetadataExtractor.ParsedContribData(
                gaiaId = gaia,
                fullName = obj.optString("fullName").takeUnless { isBogusGoogleName(it) },
                avatarUrl = obj.optString("avatarUrl").takeIf { it.startsWith("http") && !isDefaultMonogramUrl(it) },
                profileUrl = "https://www.google.com/maps/contrib/$gaia",
                lastSeenDate = obj.optString("lastSeen").takeIf { it.isNotBlank() }
            )
        }.getOrNull()
    }

    /**
     * Rejects Google Contacts letter monograms (/cm/), generic Maps sharing badges (maps.gstatic.com),
     * Google Maps static-map preview images (Google contributor pages use one as og:image), and site
     * favicons, while keeping real Google profile avatars (googleusercontent.com/a/).
     */
    internal fun isDefaultMonogramUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val lower = url.lowercase()
        return lower.contains("/cm/") ||
            lower.contains("default-user") ||
            lower.contains("maps.gstatic.com") ||
            lower.contains("gstatic.com/tactile") ||
            lower.contains("google.com/images/branding") ||
            lower.contains("/maps/api/staticmap") ||
            lower.contains("intelbase.is") ||
            lower.endsWith(".ico")
    }

    fun openInApp(url: String, title: String = "In-App OSINT Viewer") {
        // One rule for every screen: adult links use the proxy website, other links go direct.
        _browserRequest.value = InAppBrowserRequest(
            url = url,
            title = title,
            viaProxy = AdultLinkPolicy.isAdultUrl(url)
        )
    }

    fun closeInApp() {
        _browserRequest.value = null
    }

    fun onInAppPageHtmlCaptured(url: String, html: String) {
        if (html.length > 500) {
            _lastCapturedHtml.value = url to html
        }
    }

    fun cacheIntelBasePage(url: String, html: String) {
        onInAppPageHtmlCaptured(url, html)
    }

    fun hasFreshIntelBasePage(email: String): Boolean {
        val pair = _lastCapturedHtml.value ?: return false
        return pair.second.contains(email.trim(), ignoreCase = true) &&
            !GoogleMetadataExtractor.isIntelBaseDemoOnly(pair.second, email)
    }

    internal fun isBogusGoogleName(name: String?): Boolean {
        if (name.isNullOrBlank()) return true
        val clean = name.trim()
        if (clean.length < 3 || clean.length > 45) return true
        val lower = clean.lowercase()
        val exactBogus = setOf(
            "null", "undefined", "unknown", "google", "google maps", "contributions",
            "customer demo", "profile url", "full name", "intelbase", "first seen",
            "last seen", "last seen date", "names found", "usernames", "phone numbers",
            "google play", "google play games", "play games", "maps activity",
            "active google apps", "enterprise user", "locations", "registrations",
            "activity timeline", "data breaches", "view all", "show less", "alex magri",
            "before you continue to google", "before you continue", "sign in"
        )
        if (lower in exactBogus) return true
        return lower.startsWith("contributions by") ||
            lower.contains("before you continue") ||
            lower.contains("continue to google") ||
            lower.contains("consent.google") ||
            lower.contains("showing 1 of") ||
            lower.startsWith("·") ||
            lower.contains("google maps") ||
            lower.contains("intelbase") ||
            lower.contains("customer3146") ||
            lower.contains("first seen") ||
            lower.contains("last seen") ||
            lower.startsWith("http://") ||
            lower.startsWith("https://")
    }

    internal fun mergeReviewLists(
        primary: List<GoogleMapsReview>,
        secondary: List<GoogleMapsReview>
    ): List<GoogleMapsReview> {
        val map = LinkedHashMap<String, GoogleMapsReview>()
        for (rawRev in primary + secondary) {
            val r = GoogleMetadataExtractor.normalizeShiftedReview(rawRev)
            val key = r.title.lowercase().trim()
            if (key.isBlank() || isBogusGoogleName(key)) continue
            val existing = map[key]
            if (existing == null) {
                map[key] = r
            } else {
                map[key] = existing.copy(
                    address = if (existing.address.isBlank() || existing.address == "Google Maps") r.address else existing.address,
                    commentText = if (existing.commentText.length >= r.commentText.length) existing.commentText else r.commentText,
                    ownerReply = existing.ownerReply.ifBlank { r.ownerReply },
                    dateLabel = existing.dateLabel.ifBlank { r.dateLabel },
                    timestampIso = existing.timestampIso.ifBlank { r.timestampIso },
                    latitude = existing.latitude ?: r.latitude,
                    longitude = existing.longitude ?: r.longitude
                )
            }
        }
        return map.values.toList()
    }

    internal suspend fun scrapeGoogleMapsContributorJs(gaiaId: String): GoogleMetadataExtractor.ParsedContribData? =
        withContext(Dispatchers.IO) {
            if (gaiaId == DEMO_GAIA_ID) return@withContext null
            val reviewsUrl = "https://www.google.com/maps/contrib/$gaiaId/reviews?hl=en-GB&gl=uk"

            val contributorJs = """
                (function() {
                    try {
                        var scrollers = document.querySelectorAll('.m6QErb, [role="main"], body');
                        for (var s = 0; s < scrollers.length; s++) {
                            try { scrollers[s].scrollTop = 3500; } catch(e) {}
                        }

                        var moreBtns = document.querySelectorAll('button.w8nwRe, button[jsaction*="review.expandReview"]');
                        for (var m = 0; m < moreBtns.length; m++) {
                            try { moreBtns[m].click(); } catch(e) {}
                        }

                        var fullName = null;
                        try {
                            var headlines = document.querySelectorAll('.fontHeadlineLarge, .geS5n, h1');
                            for (var h = 0; h < headlines.length; h++) {
                                var rawTxt = headlines[h].getAttribute('aria-label') || headlines[h].innerText || '';
                                var txt = rawTxt.replace(/^Contributions by\s+/i, '').replace(/\s*[-|·]\s*Google Maps.*$/i, '').trim();
                                if (txt && txt.length >= 3 && !/^google maps$|^contributions$|before you continue/i.test(txt)) {
                                    fullName = txt;
                                    break;
                                }
                            }
                        } catch(e) {}

                        if (!fullName && document.title) {
                            var cleanedTitle = document.title
                                .replace(/^Contributions by\s+/i, '')
                                .replace(/\s*[-|·]\s*Google Maps.*$/i, '')
                                .replace(/^Google Maps$/i, '')
                                .trim();
                            if (cleanedTitle.length >= 3 && cleanedTitle.toLowerCase().indexOf('before you continue') === -1) {
                                fullName = cleanedTitle;
                            }
                        }

                        var avatarUrl = null;
                        try {
                            var avatarImgs = document.querySelectorAll('img[src*="googleusercontent.com/a"]');
                            for (var a = 0; a < avatarImgs.length; a++) {
                                if (avatarImgs[a].src && avatarImgs[a].src.indexOf('http') === 0) {
                                    avatarUrl = avatarImgs[a].src;
                                    break;
                                }
                            }
                        } catch(e) {}

                        var ogDescEl = document.querySelector('meta[property="og:description"], meta[name="description"]');
                        var ogDesc = ogDescEl ? (ogDescEl.content || '') : '';

                        var reviews = [];
                        var cards = document.querySelectorAll('.jftiEf, [data-review-id]');
                        for (var i = 0; i < cards.length; i++) {
                            var c = cards[i];
                            var titleEl = c.querySelector('.d4r55, .fontTitleMedium');
                            var addrEl = c.querySelector('.rR85c, .RfnDt, .fontBodySmall');
                            var textEl = c.querySelector('.wiI7pd, .MyEned');
                            var dateEl = c.querySelector('.rsqaWe');
                            var starEl = c.querySelector('[aria-label*="star"]');
                            var stars = 5;
                            if (starEl) {
                                var sm = (starEl.getAttribute('aria-label') || '').match(/(\d)/);
                                if (sm) stars = parseInt(sm[1], 10);
                            }
                            var title = titleEl ? titleEl.innerText.trim() : '';
                            var addr = addrEl ? addrEl.innerText.trim() : '';
                            var comment = textEl ? textEl.innerText.trim() : '';
                            var dateLbl = dateEl ? dateEl.innerText.trim() : '';
                            if (title) {
                                reviews.push({
                                    title: title,
                                    address: addr,
                                    stars: stars,
                                    comment: comment,
                                    dateLabel: dateLbl
                                });
                            }
                        }

                        var rawHtml = document.documentElement ? document.documentElement.outerHTML : '';
                        var photos = [];
                        var photoMatches = rawHtml.match(/https:\/\/lh\d+\.googleusercontent\.com\/(?:p|gps-cs-s|geougc)\/[A-Za-z0-9_-]{16,}/g) || [];
                        var seenPhotos = {};
                        for (var p = 0; p < photoMatches.length && photos.length < 12; p++) {
                            var u = photoMatches[p];
                            if (!seenPhotos[u]) {
                                seenPhotos[u] = true;
                                photos.push(u + '=w600-h600-k-no');
                            }
                        }

                        return JSON.stringify({
                            fullName: fullName,
                            avatarUrl: avatarUrl,
                            ogDesc: ogDesc,
                            reviews: reviews,
                            photos: photos,
                            rawHtmlSlice: rawHtml.substring(0, 650000)
                        });
                    } catch(err) {
                        return JSON.stringify({ error: String(err) });
                    }
                })();
            """.trimIndent()

            val jsonResult = evaluateJsInOffscreenWebView(
                url = reviewsUrl,
                waitAfterLoadMs = 4_500L,
                timeoutMs = 15_000L,
                jsToEvaluate = contributorJs
            ) ?: return@withContext null

            runCatchingCancellable {
                val root = JSONObject(jsonResult)
                val fullName = root.optString("fullName").takeUnless { isBogusGoogleName(it) }
                val avatarUrl = root.optString("avatarUrl").takeIf { it.startsWith("http") && !isDefaultMonogramUrl(it) }
                val ogDesc = root.optString("ogDesc").orEmpty()
                val levelLabel = Regex("""(Level\s+\d+\s+Local\s+Guide)""", RegexOption.IGNORE_CASE)
                    .find(ogDesc)?.groupValues?.get(1)

                val domReviews = mutableListOf<GoogleMapsReview>()
                val revArr = root.optJSONArray("reviews") ?: JSONArray()
                for (i in 0 until revArr.length()) {
                    val r = revArr.optJSONObject(i) ?: continue
                    val title = r.optString("title").trim()
                    if (title.isBlank() || isBogusGoogleName(title)) continue
                    val addr = r.optString("address").trim()
                    val stars = r.optInt("stars", 5).coerceIn(1, 5)
                    val comment = r.optString("comment").trim()
                    val dateLbl = r.optString("dateLabel").trim()
                    domReviews += GoogleMetadataExtractor.normalizeShiftedReview(
                        GoogleMapsReview(
                            title = title,
                            address = addr.ifBlank { "Google Maps" },
                            ratingLabel = "$stars stars",
                            commentText = comment,
                            dateLabel = dateLbl,
                            timestampIso = EmailAttributionEngine.normalizeDateToIso(dateLbl),
                            reviewUrl = "https://www.google.com/maps/contrib/$gaiaId/reviews",
                            stars = stars
                        )
                    )
                }

                val domPhotos = mutableListOf<GoogleContributedPhoto>()
                val photoArr = root.optJSONArray("photos") ?: JSONArray()
                for (i in 0 until photoArr.length()) {
                    val pUrl = photoArr.optString(i)
                    if (pUrl.startsWith("http")) {
                        domPhotos += GoogleContributedPhoto(
                            url = pUrl,
                            placeName = domReviews.getOrNull(i)?.title ?: "Google Maps Photo",
                            pageUrl = "https://www.google.com/maps/contrib/$gaiaId/photos"
                        )
                    }
                }

                val rawSlice = root.optString("rawHtmlSlice").orEmpty()
                val fallback = GoogleMetadataExtractor.parseContributorHtml(rawSlice, gaiaIdHint = gaiaId)

                val mergedReviews = mergeReviewLists(domReviews, fallback.reviews)
                val mergedPhotos = (fallback.photos + domPhotos).distinctBy { it.url }

                GoogleMetadataExtractor.ParsedContribData(
                    gaiaId = gaiaId,
                    fullName = fullName ?: fallback.fullName?.takeUnless { isBogusGoogleName(it) },
                    avatarUrl = avatarUrl ?: fallback.avatarUrl?.takeUnless { isDefaultMonogramUrl(it) },
                    profileUrl = "https://www.google.com/maps/contrib/$gaiaId",
                    levelLabel = levelLabel ?: fallback.levelLabel,
                    reviewsCount = fallback.reviewsCount ?: mergedReviews.size.takeIf { it > 0 },
                    photosCount = fallback.photosCount ?: mergedPhotos.size.takeIf { it > 0 },
                    reviews = mergedReviews,
                    photos = mergedPhotos
                )
            }.getOrNull()
        }

    private fun buildIntelBaseSubmitJs(email: String): String {
        val escaped = email.replace("'", "\\'")
        return """
            (function() {
                try {
                    Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                    Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });

                    if (!document.getElementById('__osint_unblur')) {
                        var style = document.createElement('style');
                        style.id = '__osint_unblur';
                        style.innerHTML = '* { filter: none !important; -webkit-filter: none !important; backdrop-filter: none !important; } [role="dialog"], [class*="modal" i], [class*="overlay" i] { display: none !important; } body { overflow: auto !important; }';
                        if (document.head) document.head.appendChild(style);
                    }

                    var links = document.querySelectorAll('a[href*="maps/contrib/"]');
                    for (var l = 0; l < links.length; l++) {
                        if (links[l].href.indexOf('$DEMO_GAIA_ID') === -1) {
                            return 'ALREADY_LOADED';
                        }
                    }

                    var inputs = document.querySelectorAll('input');
                    var input = null;
                    for (var i = 0; i < inputs.length; i++) {
                        var ph = (inputs[i].placeholder || '').toLowerCase();
                        var tp = (inputs[i].type || '').toLowerCase();
                        if (ph.indexOf('email') !== -1 || ph.indexOf('search') !== -1 || ph.indexOf('enter') !== -1 || tp === 'email' || tp === 'search' || tp === 'text') {
                            input = inputs[i];
                            break;
                        }
                    }
                    if (!input) return 'NO_INPUT_YET';

                    var now = Date.now();
                    if (window.__lastSubmitTs && (now - window.__lastSubmitTs) < 5500) {
                        return 'WAITING_FOR_RESPONSE';
                    }
                    window.__lastSubmitTs = now;

                    input.focus();
                    var prevVal = input.value;
                    var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                    setter.call(input, '$escaped');
                    var tracker = input._valueTracker;
                    if (tracker) {
                        tracker.setValue(prevVal);
                    }
                    input.dispatchEvent(new Event('input', { bubbles: true }));
                    input.dispatchEvent(new Event('change', { bubbles: true }));

                    setTimeout(function() {
                        var form = input.closest('form');
                        var submitBtn = null;
                        if (form) {
                            var btns = form.querySelectorAll('button, [role="button"], input[type="submit"]');
                            for (var b = 0; b < btns.length; b++) {
                                var bt = (btns[b].innerText || btns[b].getAttribute('aria-label') || '').toLowerCase();
                                if (bt.indexOf('sign') === -1 && bt.indexOf('log') === -1 && bt.indexOf('clear') === -1) {
                                    submitBtn = btns[b];
                                    break;
                                }
                            }
                        }
                        if (submitBtn) {
                            submitBtn.click();
                        }
                        if (form && form.requestSubmit) {
                            try { form.requestSubmit(); } catch(e) {}
                        }
                        input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                        input.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                    }, 300);
                    return 'SUBMITTED';
                } catch(e) {
                    return 'ERROR:' + String(e);
                }
            })();
        """.trimIndent()
    }

    fun attachInteractiveHarvester(webView: WebView, loadedUrl: String, explicitEmail: String? = null) {
        if (loadedUrl.contains("intelbase.is", ignoreCase = true)) {
            val queryParam = explicitEmail ?: runCatchingCancellable {
                android.net.Uri.parse(loadedUrl).getQueryParameter("q").orEmpty()
            }.getOrDefault("")

            if (queryParam.isNotBlank()) {
                val js = buildIntelBaseSubmitJs(queryParam)
                listOf(400L, 1_600L, 3_200L).forEach { delayMs ->
                    mainHandler.postDelayed({
                        runCatchingCancellable { webView.evaluateJavascript(js, null) }
                    }, delayMs)
                }
            }
        }

        listOf(3_500L, 7_000L, 11_000L, 15_000L).forEach { delayMs ->
            mainHandler.postDelayed({
                runCatchingCancellable {
                    webView.evaluateJavascript(
                        "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                    ) { raw ->
                        decodeJsString(raw)?.let { html ->
                            onInAppPageHtmlCaptured(webView.url ?: loadedUrl, html)
                        }
                    }
                }
            }, delayMs)
        }
    }

    suspend fun harvestIntelBaseOrMapsContributor(
        email: String,
        expectedName: String? = null
    ): GoogleAccountMetadata? = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        harvestCache[cleanEmail]?.let { cached ->
            if (cached.reviews.isNotEmpty() && !isBogusGoogleName(cached.fullName)) {
                return@withContext cached
            }
        }

        val persisted = loadPersistedMetadata(cleanEmail)
        if (persisted != null && persisted.reviews.isNotEmpty() && !isBogusGoogleName(persisted.fullName)) {
            harvestCache[cleanEmail] = persisted
            return@withContext persisted
        }

        val cachedHtml = _lastCapturedHtml.value?.second.orEmpty()
        if (cachedHtml.isNotBlank() &&
            cachedHtml.contains(cleanEmail, ignoreCase = true) &&
            !GoogleMetadataExtractor.isIntelBaseDemoOnly(cachedHtml, cleanEmail)
        ) {
            val parsedCached = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
                html = cachedHtml,
                targetEmail = cleanEmail
            )
            if (parsedCached.gaiaId != null || parsedCached.reviews.isNotEmpty() || parsedCached.playGamesUsername != null) {
                return@withContext enrichWithPublicContribAndCache(cleanEmail, parsedCached)
            }
        }

        val encodedEmail = ScanHttp.encode(cleanEmail)
        val targetUrl = "https://intelbase.is/?q=$encodedEmail"
        val html = fetchRenderedHtmlWithPolling(
            url = targetUrl,
            explicitEmail = cleanEmail,
            maxWaitMs = 14_000L,
            timeoutMs = 18_000L
        ) ?: return@withContext persisted

        val parsed = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
            html = html,
            targetEmail = cleanEmail
        )
        if (parsed.gaiaId != null || parsed.fullName != null || parsed.reviews.isNotEmpty() || parsed.playGamesUsername != null) {
            enrichWithPublicContribAndCache(cleanEmail, parsed)
        } else {
            persisted
        }
    }

    internal suspend fun enrichWithPublicContribAndCache(
        email: String,
        parsed: GoogleMetadataExtractor.ParsedContribData
    ): GoogleAccountMetadata {
        val finalParsed = if (parsed.gaiaId != null &&
            parsed.gaiaId != DEMO_GAIA_ID &&
            (parsed.reviews.isEmpty() || isBogusGoogleName(parsed.fullName) || parsed.reviews.all { it.commentText.isBlank() })
        ) {
            val directContrib = GoogleMetadataExtractor.fetchContributorByGaiaId(parsed.gaiaId)
            parsed.copy(
                fullName = parsed.fullName?.takeUnless { isBogusGoogleName(it) }
                    ?: directContrib.fullName?.takeUnless { isBogusGoogleName(it) },
                avatarUrl = parsed.avatarUrl?.takeUnless { isDefaultMonogramUrl(it) }
                    ?: directContrib.avatarUrl?.takeUnless { isDefaultMonogramUrl(it) },
                reviews = mergeReviewLists(directContrib.reviews, parsed.reviews),
                photos = (parsed.photos + directContrib.photos).distinctBy { it.url }
            )
        } else parsed

        return GoogleMetadataExtractor.finalizeMetadata(
            GoogleAccountMetadata(
                email = email,
                gaiaId = finalParsed.gaiaId?.takeUnless { it == DEMO_GAIA_ID },
                fullName = finalParsed.fullName?.takeUnless { isBogusGoogleName(it) },
                avatarUrl = finalParsed.avatarUrl?.takeUnless { isDefaultMonogramUrl(it) },
                profileUrl = finalParsed.profileUrl ?: finalParsed.gaiaId?.let { "https://www.google.com/maps/contrib/$it" },
                firstSeen = finalParsed.firstSeenDate,
                lastUpdated = finalParsed.lastSeenDate,
                mapsContributorLevel = finalParsed.levelLabel,
                totalReviewsCount = finalParsed.reviewsCount,
                totalRatingsCount = finalParsed.ratingsCount,
                totalPhotosCount = finalParsed.photosCount,
                totalAnswersCount = finalParsed.answersCount,
                totalQaCount = finalParsed.qaCount,
                locationEstimate = finalParsed.domCentroidEstimate,
                reviews = finalParsed.reviews,
                photos = finalParsed.photos,
                playGamesUsername = finalParsed.playGamesUsername,
                playGamesId = finalParsed.playGamesId,
                playGamesTitle = finalParsed.playGamesTitle,
                playGamesAvatarUrl = finalParsed.playGamesAvatarUrl,
                playGamesBannerUrl = finalParsed.playGamesBannerUrl,
                playGamesLastGame = finalParsed.playGamesLastGame,
                playGamesLastActive = finalParsed.playGamesLastActive,
                playGamesLastLevelUp = finalParsed.playGamesLastLevelUp,
                playGamesLevel = finalParsed.playGamesLevel,
                playGamesXp = finalParsed.playGamesXp
            )
        ).also { meta ->
            if (meta.gaiaId != null || meta.reviews.isNotEmpty() || meta.playGamesUsername != null) {
                harvestCache[email] = meta
                persistMetadata(email, meta)
            }
        }
    }

    internal fun persistMetadata(email: String, meta: GoogleAccountMetadata) {
        val ctx = getSafeContext() ?: return
        val existing = loadPersistedMetadata(email)
        val mergedGaia = meta.gaiaId ?: existing?.gaiaId
        val mergedName = meta.fullName?.takeUnless { isBogusGoogleName(it) }
            ?: existing?.fullName?.takeUnless { isBogusGoogleName(it) }
        val mergedAvatar = meta.avatarUrl?.takeUnless { isDefaultMonogramUrl(it) }
            ?: existing?.avatarUrl?.takeUnless { isDefaultMonogramUrl(it) }
        val mergedReviews = mergeReviewLists(meta.reviews, existing?.reviews.orEmpty())
        val mergedPhotos = (meta.photos + existing?.photos.orEmpty()).distinctBy { it.url }

        if (mergedGaia == null && mergedReviews.isEmpty() && meta.playGamesUsername == null) return

        runCatchingCancellable {
            val root = JSONObject().apply {
                put("email", meta.email)
                put("gaiaId", mergedGaia ?: "")
                put("fullName", mergedName ?: "")
                put("avatarUrl", mergedAvatar ?: "")
                put("profileUrl", meta.profileUrl ?: existing?.profileUrl ?: "")
                put("firstSeen", meta.firstSeen ?: existing?.firstSeen ?: "")
                put("lastUpdated", meta.lastUpdated ?: existing?.lastUpdated ?: "")
                put("mapsContributorLevel", meta.mapsContributorLevel ?: existing?.mapsContributorLevel ?: "")
                (meta.totalReviewsCount ?: existing?.totalReviewsCount)?.let { put("totalReviewsCount", it) }
                (meta.totalRatingsCount ?: existing?.totalRatingsCount)?.let { put("totalRatingsCount", it) }
                (meta.totalPhotosCount ?: existing?.totalPhotosCount)?.let { put("totalPhotosCount", it) }
                put("playGamesUsername", meta.playGamesUsername ?: existing?.playGamesUsername ?: "")
                put("playGamesId", meta.playGamesId ?: existing?.playGamesId ?: "")
                put("playGamesTitle", meta.playGamesTitle ?: existing?.playGamesTitle ?: "")
                put("playGamesAvatarUrl", meta.playGamesAvatarUrl ?: existing?.playGamesAvatarUrl ?: "")
                put("playGamesBannerUrl", meta.playGamesBannerUrl ?: existing?.playGamesBannerUrl ?: "")
                put("playGamesLastGame", meta.playGamesLastGame ?: existing?.playGamesLastGame ?: "")
                put("playGamesLastActive", meta.playGamesLastActive ?: existing?.playGamesLastActive ?: "")
                put("playGamesLastLevelUp", meta.playGamesLastLevelUp ?: existing?.playGamesLastLevelUp ?: "")
                (meta.playGamesLevel ?: existing?.playGamesLevel)?.let { put("playGamesLevel", it) }
                put("playGamesXp", meta.playGamesXp ?: existing?.playGamesXp ?: "")

                val revArr = JSONArray()
                mergedReviews.forEach { r ->
                    revArr.put(
                        JSONObject().apply {
                            put("title", r.title)
                            put("address", r.address)
                            put("ratingLabel", r.ratingLabel)
                            put("timestampIso", r.timestampIso)
                            put("commentText", r.commentText)
                            put("dateLabel", r.dateLabel)
                            put("ownerReply", r.ownerReply)
                            put("reviewUrl", r.reviewUrl)
                            put("stars", r.stars)
                            r.latitude?.let { put("lat", it) }
                            r.longitude?.let { put("lng", it) }
                        }
                    )
                }
                put("reviews", revArr)

                val phoArr = JSONArray()
                mergedPhotos.forEach { p ->
                    phoArr.put(
                        JSONObject().apply {
                            put("url", p.url)
                            put("placeName", p.placeName)
                            put("address", p.address)
                            put("pageUrl", p.pageUrl)
                            p.latitude?.let { put("lat", it) }
                            p.longitude?.let { put("lng", it) }
                        }
                    )
                }
                put("photos", phoArr)
            }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(email.trim().lowercase(), root.toString())
                .apply()
        }
    }

    internal fun loadPersistedMetadata(email: String): GoogleAccountMetadata? {
        val ctx = getSafeContext() ?: return null
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(email.trim().lowercase(), null) ?: return null
        return runCatchingCancellable {
            val root = JSONObject(raw)
            val gaia = root.optString("gaiaId").takeIf { it.isNotBlank() && it != DEMO_GAIA_ID }
            val fullName = root.optString("fullName").takeUnless { isBogusGoogleName(it) }
            val revArr = root.optJSONArray("reviews") ?: JSONArray()
            val reviews = (0 until revArr.length()).mapNotNull { i ->
                val r = revArr.optJSONObject(i) ?: return@mapNotNull null
                val title = r.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val rawReview = GoogleMapsReview(
                    title = title,
                    address = r.optString("address", "Google Maps"),
                    ratingLabel = r.optString("ratingLabel", "5 stars"),
                    timestampIso = r.optString("timestampIso"),
                    commentText = r.optString("commentText"),
                    dateLabel = r.optString("dateLabel"),
                    ownerReply = r.optString("ownerReply"),
                    reviewUrl = r.optString("reviewUrl"),
                    stars = r.optInt("stars", 5),
                    latitude = if (r.has("lat")) r.optDouble("lat") else null,
                    longitude = if (r.has("lng")) r.optDouble("lng") else null
                )
                GoogleMetadataExtractor.normalizeShiftedReview(rawReview)
                    .takeUnless { isBogusGoogleName(it.title) }
            }
            val phoArr = root.optJSONArray("photos") ?: JSONArray()
            val photos = (0 until phoArr.length()).mapNotNull { i ->
                val p = phoArr.optJSONObject(i) ?: return@mapNotNull null
                val url = p.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                GoogleContributedPhoto(
                    url = url,
                    placeName = p.optString("placeName", "Google Maps Photo"),
                    address = p.optString("address"),
                    pageUrl = p.optString("pageUrl", url),
                    latitude = if (p.has("lat")) p.optDouble("lat") else null,
                    longitude = if (p.has("lng")) p.optDouble("lng") else null
                )
            }
            val pgUser = root.optString("playGamesUsername").takeIf { it.isNotBlank() }
            if (gaia == null && reviews.isEmpty() && pgUser == null) return null

            GoogleMetadataExtractor.finalizeMetadata(
                GoogleAccountMetadata(
                    email = email,
                    gaiaId = gaia,
                    fullName = fullName,
                    avatarUrl = root.optString("avatarUrl").takeIf { it.startsWith("http") && !isDefaultMonogramUrl(it) },
                    profileUrl = root.optString("profileUrl").takeIf { it.startsWith("http") },
                    firstSeen = root.optString("firstSeen").takeIf { it.isNotBlank() },
                    lastUpdated = root.optString("lastUpdated").takeIf { it.isNotBlank() },
                    mapsContributorLevel = root.optString("mapsContributorLevel").takeIf { it.isNotBlank() },
                    totalReviewsCount = if (root.has("totalReviewsCount")) root.optInt("totalReviewsCount") else null,
                    totalRatingsCount = if (root.has("totalRatingsCount")) root.optInt("totalRatingsCount") else null,
                    totalPhotosCount = if (root.has("totalPhotosCount")) root.optInt("totalPhotosCount") else null,
                    reviews = reviews,
                    photos = photos,
                    playGamesUsername = pgUser,
                    playGamesId = root.optString("playGamesId").takeIf { it.isNotBlank() },
                    playGamesTitle = root.optString("playGamesTitle").takeIf { it.isNotBlank() },
                    playGamesAvatarUrl = root.optString("playGamesAvatarUrl").takeIf { it.startsWith("http") },
                    playGamesBannerUrl = root.optString("playGamesBannerUrl").takeIf { it.startsWith("http") },
                    playGamesLastGame = root.optString("playGamesLastGame").takeIf { it.isNotBlank() },
                    playGamesLastActive = root.optString("playGamesLastActive").takeIf { it.isNotBlank() },
                    playGamesLastLevelUp = root.optString("playGamesLastLevelUp").takeIf { it.isNotBlank() },
                    playGamesLevel = if (root.has("playGamesLevel")) root.optInt("playGamesLevel") else null,
                    playGamesXp = root.optString("playGamesXp").takeIf { it.isNotBlank() }
                )
            )
        }.getOrNull()
    }

    suspend fun fetchRenderedHtml(
        url: String,
        waitAfterLoadMs: Long = 2_500L,
        timeoutMs: Long = 14_000L
    ): String? = evaluateJsInOffscreenWebView(
        url = url,
        waitAfterLoadMs = waitAfterLoadMs,
        timeoutMs = timeoutMs,
        jsToEvaluate = "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
    )

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetchRenderedHtmlWithPolling(
        url: String,
        explicitEmail: String,
        maxWaitMs: Long,
        timeoutMs: Long
    ): String? {
        val ctx = getSafeContext() ?: return null
        return scrapeMutex.withLock {
            withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.Main) {
                    var webView: WebView? = null
                    try {
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)

                        val wv = WebView(ctx)
                        webView = wv
                        cookieManager.setAcceptThirdPartyCookies(wv, true)
                        wv.webChromeClient = WebChromeClient()
                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            loadsImagesAutomatically = true
                            blockNetworkImage = false
                            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            userAgentString = userAgentString.replace("; wv", "")
                        }

                        wv.measure(
                            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
                        )
                        wv.layout(0, 0, 1080, 2400)
                        wv.onResume()
                        wv.resumeTimers()

                        suspendCancellableCoroutine<Unit> { cont ->
                            var completed = false
                            val watchdog = Runnable {
                                if (!completed && cont.isActive) {
                                    completed = true
                                    cont.resume(Unit)
                                }
                            }
                            mainHandler.postDelayed(watchdog, 6_500L)
                            cont.invokeOnCancellation { mainHandler.removeCallbacks(watchdog) }

                            wv.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = false

                                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                    if (view != null && loadedUrl != null) {
                                        attachInteractiveHarvester(view, loadedUrl, explicitEmail)
                                    }
                                    if (!completed && cont.isActive) {
                                        completed = true
                                        mainHandler.removeCallbacks(watchdog)
                                        cont.resume(Unit)
                                    }
                                }
                            }
                            wv.loadUrl(url)
                        }

                        var elapsed = 0L
                        var latestHtml: String? = null
                        val escapedLower = explicitEmail.lowercase().replace("'", "\\'")
                        val submitJs = buildIntelBaseSubmitJs(explicitEmail)

                        while (elapsed < maxWaitMs) {
                            delay(1_500L)
                            elapsed += 1_500L
                            runCatchingCancellable {
                                wv.evaluateJavascript(submitJs, null)
                                wv.evaluateJavascript("window.scrollTo(0, 2200);", null)
                            }
                            val readyState = evaluateJsOnce(
                                wv,
                                """
                                (function() {
                                    var text = (document.body ? document.body.innerText : '').toLowerCase();
                                    var links = document.querySelectorAll('a[href*="maps/contrib/"]');
                                    var hasLiveContribLink = false;
                                    for (var i = 0; i < links.length; i++) {
                                        if (links[i].href.indexOf('$DEMO_GAIA_ID') === -1) {
                                            hasLiveContribLink = true;
                                            break;
                                        }
                                    }
                                    if (hasLiveContribLink) return 'READY';
                                    var hasTargetEmail = text.indexOf('$escapedLower') !== -1;
                                    var stillDemo = text.indexOf('customer3146@gmail.com') !== -1;
                                    var isScanning = text.indexOf('scanning...') !== -1 || text.indexOf('loading...') !== -1;
                                    var hasRealCards = text.indexOf('reviews · showing') !== -1 ||
                                        text.indexOf('google play games') !== -1;
                                    return (hasTargetEmail && !stillDemo && !isScanning && hasRealCards) ? 'READY' : 'WAITING';
                                })();
                                """.trimIndent()
                            )
                            if (readyState == "READY") {
                                delay(1_500L)
                                latestHtml = evaluateJsOnce(
                                    wv,
                                    "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                                )
                                if (!latestHtml.isNullOrBlank()) {
                                    onInAppPageHtmlCaptured(url, latestHtml)
                                }
                                break
                            }
                        }

                        if (latestHtml.isNullOrBlank()) {
                            latestHtml = evaluateJsOnce(
                                wv,
                                "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                            )
                            if (!latestHtml.isNullOrBlank()) {
                                onInAppPageHtmlCaptured(url, latestHtml)
                            }
                        }
                        latestHtml
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatchingCancellable {
                            webView?.stopLoading()
                            webView?.destroy()
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun evaluateJsInOffscreenWebView(
        url: String,
        waitAfterLoadMs: Long,
        timeoutMs: Long,
        jsToEvaluate: String
    ): String? {
        val ctx = getSafeContext() ?: return null
        return scrapeMutex.withLock {
            withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.Main) {
                    var webView: WebView? = null
                    try {
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        val googleUrls = listOf(
                            "https://www.google.com",
                            "https://google.com",
                            "https://www.google.co.uk",
                            "https://google.co.uk",
                            "https://consent.google.com"
                        )
                        for (gUrl in googleUrls) {
                            cookieManager.setCookie(
                                gUrl,
                                "SOCS=CAISHAgBEhJnd3NfMjAyNDAxMTYtMF9SQzIaAmVuIAEaBgiA_LyuBg; Domain=.google.com; Path=/; Secure"
                            )
                            cookieManager.setCookie(
                                gUrl,
                                "CONSENT=YES+cb.20240116-07-p0.en-GB+FX+999; Domain=.google.com; Path=/; Secure"
                            )
                        }
                        cookieManager.flush()

                        val wv = WebView(ctx)
                        webView = wv
                        cookieManager.setAcceptThirdPartyCookies(wv, true)
                        wv.webChromeClient = WebChromeClient()
                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            loadsImagesAutomatically = true
                            blockNetworkImage = false
                            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                        }

                        wv.measure(
                            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
                        )
                        wv.layout(0, 0, 1080, 2400)
                        wv.onResume()
                        wv.resumeTimers()

                        suspendCancellableCoroutine<Unit> { cont ->
                            var completed = false
                            val watchdog = Runnable {
                                if (!completed && cont.isActive) {
                                    completed = true
                                    runCatchingCancellable { wv.stopLoading() }
                                    cont.resume(Unit)
                                }
                            }
                            mainHandler.postDelayed(watchdog, 7_000L)
                            cont.invokeOnCancellation { mainHandler.removeCallbacks(watchdog) }

                            wv.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = false

                                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                    if (!completed && cont.isActive) {
                                        completed = true
                                        mainHandler.removeCallbacks(watchdog)
                                        cont.resume(Unit)
                                    }
                                }
                            }
                            wv.loadUrl(url)
                        }

                        var waited = 0L
                        while (waited < waitAfterLoadMs) {
                            delay(900L)
                            waited += 900L
                            val state = evaluateJsOnce(
                                wv,
                                """
                                (function() {
                                    var title = (document.title || '') + ' ' + (document.body ? document.body.innerText : '');
                                    if (location.host.indexOf('consent.google') !== -1 || title.indexOf('Before you continue to Google') !== -1) {
                                        var forms = document.querySelectorAll('form');
                                        if (forms.length > 0) { forms[0].submit(); return 'CONSENT'; }
                                    }
                                    var m = document.querySelector('.m6QErb');
                                    if (m) m.scrollTop = 3000;
                                    window.scrollTo(0, 2500);
                                    var cards = document.querySelectorAll('.jftiEf, [data-review-id]');
                                    return cards.length > 0 ? 'HAS_CARDS' : 'LOADING';
                                })();
                                """.trimIndent()
                            )
                            if (state == "HAS_CARDS") {
                                delay(700L)
                                break
                            }
                        }

                        evaluateJsOnce(wv, jsToEvaluate)
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatchingCancellable {
                            webView?.stopLoading()
                            webView?.destroy()
                        }
                    }
                }
            }
        }
    }

    private suspend fun evaluateJsOnce(wv: WebView, js: String): String? {
        val rawJsResult = suspendCancellableCoroutine<String?> { cont ->
            var completed = false
            val jsWatchdog = Runnable {
                if (!completed && cont.isActive) {
                    completed = true
                    cont.resume(null)
                }
            }
            mainHandler.postDelayed(jsWatchdog, 2_500L)
            cont.invokeOnCancellation { mainHandler.removeCallbacks(jsWatchdog) }

            wv.evaluateJavascript(js) { value ->
                if (!completed && cont.isActive) {
                    completed = true
                    mainHandler.removeCallbacks(jsWatchdog)
                    cont.resume(value)
                }
            }
        }
        return decodeJsString(rawJsResult)
    }

    internal fun decodeJsString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatchingCancellable {
            JSONTokener(raw).nextValue()?.toString()
        }.getOrNull()
    }
}
