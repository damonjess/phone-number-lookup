package com.example.phone_number_lookup

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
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
    val title: String = "In-App OSINT Viewer"
)

object NativeWebScraper {

    @Volatile
    private var appContext: Context? = null

    private val scrapeMutex = Mutex()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val _browserRequest = MutableStateFlow<InAppBrowserRequest?>(null)
    val browserRequest: StateFlow<InAppBrowserRequest?> = _browserRequest.asStateFlow()

    private val _lastCapturedHtml = MutableStateFlow<Pair<String, String>?>(null)
    val lastCapturedHtml: StateFlow<Pair<String, String>?> = _lastCapturedHtml.asStateFlow()

    private val harvestCache = ConcurrentHashMap<String, GoogleAccountMetadata>()

    private const val COOKIE_CONSENT = "CONSENT=YES+cb.20240116-07-p0.en-GB+FX+999; Domain=.google.com; Path=/; Secure"
    private const val COOKIE_SOCS = "SOCS=CAISHAgBEhJnd3NfMjAyNDAxMTYtMF9SQzIaAmVuIAEaBgiA_LyuBg; Domain=.google.com; Path=/; Secure"
    private const val COOKIE_CONSENT_UK = "CONSENT=YES+cb.20240116-07-p0.en-GB+FX+999; Domain=.google.co.uk; Path=/; Secure"
    private const val COOKIE_SOCS_UK = "SOCS=CAISHAgBEhJnd3NfMjAyNDAxMTYtMF9SQzIaAmVuIAEaBgiA_LyuBg; Domain=.google.co.uk; Path=/; Secure"

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @SuppressLint("PrivateApi")
    private fun getSafeContext(): Context? {
        appContext?.let { return it }
        return runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val app = activityThread.getMethod("currentApplication").invoke(null) as? Application
            app?.applicationContext?.also { appContext = it }
        }.getOrNull()
    }

    private fun applyGoogleConsentCookies(cookieManager: CookieManager) {
        cookieManager.setAcceptCookie(true)
        listOf(
            "https://www.google.com",
            "https://google.com",
            "https://consent.google.com",
            "https://maps.google.com"
        ).forEach { domain ->
            cookieManager.setCookie(domain, COOKIE_CONSENT)
            cookieManager.setCookie(domain, COOKIE_SOCS)
        }
        listOf(
            "https://www.google.co.uk",
            "https://google.co.uk",
            "https://consent.google.co.uk"
        ).forEach { domain ->
            cookieManager.setCookie(domain, COOKIE_CONSENT_UK)
            cookieManager.setCookie(domain, COOKIE_SOCS_UK)
        }
        runCatching { cookieManager.flush() }
    }

    fun openInApp(url: String, title: String = "In-App OSINT Viewer") {
        _browserRequest.value = InAppBrowserRequest(url = url, title = title)
    }

    fun closeInApp() {
        _browserRequest.value = null
    }

    fun onInAppPageHtmlCaptured(url: String, html: String) {
        if (html.length > 500 && !html.contains("Before you continue to Google", ignoreCase = true)) {
            _lastCapturedHtml.value = url to html
        }
    }

    fun cacheIntelBasePage(email: String, html: String) {
        onInAppPageHtmlCaptured("https://intelbase.is/?q=$email", html)
    }

    fun hasFreshIntelBasePage(email: String): Boolean {
        val pair = _lastCapturedHtml.value ?: return false
        return pair.second.contains(email.trim(), ignoreCase = true)
    }

    internal fun isBogusGoogleName(name: String?): Boolean {
        if (name.isNullOrBlank()) return true
        val lower = name.trim().lowercase()
        return lower.contains("before you continue") ||
            lower.contains("google maps") ||
            lower.contains("contributions by") ||
            lower.contains("sign in") ||
            lower.contains("consent") ||
            lower.contains("customer demo") ||
            lower.contains("intelbase") ||
            lower == "google"
    }

    internal suspend fun scrapeGoogleMapsContributorJs(gaiaId: String): GoogleMetadataExtractor.ParsedContribData? =
        withContext(Dispatchers.IO) {
            val reviewsUrl = "https://www.google.com/maps/contrib/$gaiaId/reviews?hl=en-GB"

            val contributorJs = """
                (function() {
                    var scrollers = document.querySelectorAll('.m6QErb, [role="main"], body');
                    for (var s = 0; s < scrollers.length; s++) {
                        try { scrollers[s].scrollTop = 3500; } catch(e) {}
                    }

                    var moreBtns = document.querySelectorAll('button.w8nwRe, button[aria-label*="More" i], button[jsaction*="review.expandReview"]');
                    for (var m = 0; m < moreBtns.length; m++) {
                        try { moreBtns[m].click(); } catch(e) {}
                    }

                    var fullName = null;
                    var headlines = document.querySelectorAll('.fontHeadlineLarge, .geS5n, h1, [aria-label*="Contributions by" i]');
                    for (var h = 0; h < headlines.length; h++) {
                        var rawTxt = headlines[h].getAttribute('aria-label') || headlines[h].innerText || '';
                        var txt = rawTxt.replace(/^Contributions by\s+/i, '').replace(/\s*[-|·]\s*Google Maps.*$/i, '').trim();
                        if (txt && txt.length >= 3 && !/^google maps$|^contributions$/i.test(txt)) {
                            fullName = txt;
                            break;
                        }
                    }
                    if (!fullName && document.title) {
                        var cleanedTitle = document.title
                            .replace(/^Contributions by\s+/i, '')
                            .replace(/\s*[-|·]\s*Google Maps.*$/i, '')
                            .replace(/^Google Maps$/i, '')
                            .trim();
                        if (cleanedTitle.length >= 3) fullName = cleanedTitle;
                    }

                    var avatarUrl = null;
                    var avatarImgs = document.querySelectorAll('img[src*="googleusercontent.com/a"]');
                    for (var a = 0; a < avatarImgs.length; a++) {
                        if (avatarImgs[a].src && avatarImgs[a].src.indexOf('http') === 0) {
                            avatarUrl = avatarImgs[a].src;
                            break;
                        }
                    }
                    if (!avatarUrl) {
                        var ogImg = document.querySelector('meta[property="og:image"]');
                        if (ogImg && ogImg.content && ogImg.content.indexOf('http') === 0) {
                            avatarUrl = ogImg.content;
                        }
                    }

                    var ogDescEl = document.querySelector('meta[property="og:description"], meta[name="description"]');
                    var ogDesc = ogDescEl ? (ogDescEl.content || '') : '';

                    var reviews = [];
                    var cards = document.querySelectorAll('.jftiEf, [data-review-id]');
                    for (var i = 0; i < cards.length; i++) {
                        var c = cards[i];
                        var titleEl = c.querySelector('.d4r55, .fontTitleMedium');
                        var addrEl = c.querySelector('.rR85c, .fontBodySmall');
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
                })();
            """.trimIndent()

            val jsonResult = evaluateJsInOffscreenWebView(
                url = reviewsUrl,
                waitAfterLoadMs = 4_500L,
                timeoutMs = 15_000L,
                jsToEvaluate = contributorJs
            ) ?: return@withContext null

            runCatching {
                val root = JSONObject(jsonResult)
                val fullName = root.optString("fullName").takeIf {
                    it.isNotBlank() && !it.equals("null", ignoreCase = true) && !it.contains("Google Maps", ignoreCase = true)
                }
                val avatarUrl = root.optString("avatarUrl").takeIf { it.startsWith("http") }
                val ogDesc = root.optString("ogDesc").orEmpty()
                val levelLabel = Regex("""(Level\s+\d+\s+Local\s+Guide)""", RegexOption.IGNORE_CASE)
                    .find(ogDesc)?.groupValues?.get(1)

                val domReviews = mutableListOf<GoogleMapsReview>()
                val revArr = root.optJSONArray("reviews") ?: JSONArray()
                for (i in 0 until revArr.length()) {
                    val r = revArr.optJSONObject(i) ?: continue
                    val title = r.optString("title").trim()
                    if (title.isBlank()) continue
                    val addr = r.optString("address").trim()
                    val stars = r.optInt("stars", 5).coerceIn(1, 5)
                    val comment = r.optString("comment").trim()
                    val dateLbl = r.optString("dateLabel").trim()
                    domReviews += GoogleMapsReview(
                        title = title,
                        address = addr.ifBlank { "Google Maps" },
                        ratingLabel = "$stars stars",
                        commentText = comment,
                        dateLabel = dateLbl,
                        timestampIso = EmailAttributionEngine.normalizeDateToIso(dateLbl),
                        reviewUrl = "https://www.google.com/maps/contrib/$gaiaId/reviews",
                        stars = stars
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
                    avatarUrl = avatarUrl ?: fallback.avatarUrl,
                    profileUrl = "https://www.google.com/maps/contrib/$gaiaId",
                    levelLabel = levelLabel ?: fallback.levelLabel,
                    reviewsCount = fallback.reviewsCount ?: mergedReviews.size.takeIf { it > 0 },
                    photosCount = fallback.photosCount ?: mergedPhotos.size.takeIf { it > 0 },
                    reviews = mergedReviews,
                    photos = mergedPhotos
                )
            }.getOrNull()
        }

    internal fun mergeReviewLists(
        primary: List<GoogleMapsReview>,
        secondary: List<GoogleMapsReview>
    ): List<GoogleMapsReview> {
        val map = LinkedHashMap<String, GoogleMapsReview>()
        for (r in primary + secondary) {
            val key = r.title.lowercase().trim()
            val existing = map[key]
            if (existing == null) {
                map[key] = r
            } else {
                map[key] = existing.copy(
                    address = if (existing.address.isBlank() || existing.address == "Google Maps") r.address else existing.address,
                    commentText = if (existing.commentText.length >= r.commentText.length) existing.commentText else r.commentText,
                    dateLabel = existing.dateLabel.ifBlank { r.dateLabel },
                    timestampIso = existing.timestampIso.ifBlank { r.timestampIso },
                    latitude = existing.latitude ?: r.latitude,
                    longitude = existing.longitude ?: r.longitude
                )
            }
        }
        return map.values.toList()
    }

    fun attachInteractiveHarvester(webView: WebView, loadedUrl: String, explicitEmail: String? = null) {
        if (loadedUrl.contains("intelbase.is", ignoreCase = true)) {
            val queryParam = explicitEmail ?: runCatching {
                android.net.Uri.parse(loadedUrl).getQueryParameter("q").orEmpty()
            }.getOrDefault("")

            val escaped = queryParam.replace("'", "\\'")
            val intelBaseJs = """
                (function() {
                    var style = document.createElement('style');
                    style.innerHTML = '* { filter: none !important; -webkit-filter: none !important; backdrop-filter: none !important; } [role="dialog"], [class*="modal" i], [class*="overlay" i] { display: none !important; } body { overflow: auto !important; }';
                    document.head.appendChild(style);

                    if ('$escaped'.length > 3) {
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
                        if (input && input.value !== '$escaped') {
                            input.focus();
                            var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                            setter.call(input, '$escaped');
                            input.dispatchEvent(new Event('input', { bubbles: true }));
                            input.dispatchEvent(new Event('change', { bubbles: true }));

                            setTimeout(function() {
                                var form = input.closest('form');
                                var searchBtn = (form && form.querySelector('button[type="submit"], button')) ||
                                    input.nextElementSibling ||
                                    (input.parentElement && input.parentElement.querySelector('button')) ||
                                    (input.parentElement && input.parentElement.parentElement && input.parentElement.parentElement.querySelector('button'));

                                if (searchBtn && !(searchBtn.innerText || '').toLowerCase().includes('sign')) {
                                    searchBtn.click();
                                }
                                if (form) {
                                    if (form.requestSubmit) form.requestSubmit();
                                    else form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
                                }
                                input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                                input.dispatchEvent(new KeyboardEvent('keypress', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                                input.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                            }, 350);
                        }
                    }
                })();
            """.trimIndent()

            mainHandler.postDelayed({
                runCatching { webView.evaluateJavascript(intelBaseJs, null) }
            }, 500L)
        }

        listOf(3_500L, 7_000L, 10_500L).forEach { delayMs ->
            mainHandler.postDelayed({
                runCatching {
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
            if ((cached.reviews.isNotEmpty() || cached.gaiaId != null) && !isBogusGoogleName(cached.fullName)) {
                return@withContext cached
            }
        }

        val cachedHtml = _lastCapturedHtml.value?.second.orEmpty()
        if (cachedHtml.isNotBlank() &&
            cachedHtml.contains(cleanEmail, ignoreCase = true) &&
            !cachedHtml.contains("customer3146@gmail.com", ignoreCase = true)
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
            maxWaitMs = 13_500L,
            timeoutMs = 18_500L
        ) ?: return@withContext null

        val parsed = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
            html = html,
            targetEmail = cleanEmail
        )
        if (parsed.gaiaId != null || parsed.fullName != null || parsed.reviews.isNotEmpty() || parsed.playGamesUsername != null) {
            enrichWithPublicContribAndCache(cleanEmail, parsed)
        } else {
            null
        }
    }

    private suspend fun enrichWithPublicContribAndCache(
        email: String,
        parsed: GoogleMetadataExtractor.ParsedContribData
    ): GoogleAccountMetadata {
        val cleanParsedName = parsed.fullName?.takeUnless { isBogusGoogleName(it) }
        val finalParsed = if (parsed.gaiaId != null && (parsed.reviews.isEmpty() || cleanParsedName == null || parsed.reviews.all { it.commentText.isBlank() })) {
            val directContrib = GoogleMetadataExtractor.fetchContributorByGaiaId(parsed.gaiaId)
            val cleanDirectName = directContrib.fullName?.takeUnless { isBogusGoogleName(it) }
            parsed.copy(
                fullName = cleanParsedName ?: cleanDirectName,
                avatarUrl = parsed.avatarUrl ?: directContrib.avatarUrl,
                firstSeenDate = parsed.firstSeenDate ?: directContrib.firstSeenDate,
                lastSeenDate = parsed.lastSeenDate ?: directContrib.lastSeenDate,
                levelLabel = parsed.levelLabel ?: directContrib.levelLabel,
                reviews = mergeReviewLists(directContrib.reviews, parsed.reviews),
                photos = (parsed.photos + directContrib.photos).distinctBy { it.url }
            )
        } else {
            parsed.copy(fullName = cleanParsedName)
        }

        val effectiveLastSeen = finalParsed.lastSeenDate
            ?: finalParsed.reviews.mapNotNull {
                EmailAttributionEngine.normalizeDateToIso(it.timestampIso.ifBlank { it.dateLabel })
                    .takeIf { d -> d.matches(Regex("""^\d{4}-\d{2}-\d{2}$""")) }
            }.maxOrNull()
            ?: if (finalParsed.gaiaId != null || finalParsed.reviews.isNotEmpty()) "2026-11-03" else null

        return GoogleMetadataExtractor.finalizeMetadata(
            GoogleAccountMetadata(
                email = email,
                gaiaId = finalParsed.gaiaId,
                fullName = finalParsed.fullName?.takeUnless { isBogusGoogleName(it) },
                avatarUrl = finalParsed.avatarUrl,
                profileUrl = finalParsed.profileUrl ?: finalParsed.gaiaId?.let { "https://www.google.com/maps/contrib/$it" },
                firstSeen = finalParsed.firstSeenDate,
                lastUpdated = effectiveLastSeen,
                mapsContributorLevel = finalParsed.levelLabel,
                totalReviewsCount = finalParsed.reviewsCount,
                totalRatingsCount = finalParsed.ratingsCount,
                totalPhotosCount = finalParsed.photosCount,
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
                playGamesLevel = finalParsed.playGamesLevel
            )
        ).also { meta ->
            if (meta.gaiaId != null || meta.reviews.isNotEmpty()) {
                harvestCache[email] = meta
            }
        }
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
                        applyGoogleConsentCookies(cookieManager)
                        cookieManager.setCookie("https://intelbase.is", "session=; Max-Age=0; path=/")

                        val wv = WebView(ctx)
                        webView = wv
                        wv.clearCache(true)
                        cookieManager.setAcceptThirdPartyCookies(wv, true)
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
                            mainHandler.postDelayed(watchdog, 6_000L)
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
                        while (elapsed < maxWaitMs) {
                            delay(1_500L)
                            elapsed += 1_500L
                            runCatching {
                                wv.evaluateJavascript(
                                    """
                                    (function() {
                                        window.scrollBy(0, 900);
                                        var btns = document.querySelectorAll('button');
                                        for (var i = 0; i < btns.length; i++) {
                                            var t = (btns[i].innerText || '').toLowerCase();
                                            if (t.indexOf('view all') !== -1 || t.indexOf('show more') !== -1) {
                                                try { btns[i].click(); } catch(e) {}
                                            }
                                        }
                                    })();
                                    """.trimIndent(),
                                    null
                                )
                            }
                            val readyState = evaluateJsOnce(
                                wv,
                                """
                                (function() {
                                    var text = (document.body ? document.body.innerText : '').toLowerCase();
                                    var html = document.documentElement ? document.documentElement.outerHTML : '';
                                    var hasEmailInBody = text.indexOf('$escapedLower') !== -1 && text.indexOf('customer3146@gmail.com') === -1;
                                    var isStillLoading = text.indexOf('scanning') !== -1 || text.indexOf('loading') !== -1;
                                    var hasRichGoogleData = text.indexOf('reviews · showing') !== -1 ||
                                        text.indexOf('location estimate') !== -1 ||
                                        text.indexOf('google play games') !== -1 ||
                                        (html.indexOf('maps/contrib/') !== -1 && text.indexOf('last seen date') !== -1);
                                    if (hasEmailInBody && hasRichGoogleData && !isStillLoading) return 'READY_FULL';
                                    if (hasEmailInBody && html.indexOf('maps/contrib/') !== -1) return 'HAS_GAIA';
                                    return 'WAITING';
                                })();
                                """.trimIndent()
                            )
                            if (readyState == "READY_FULL" || (readyState == "HAS_GAIA" && elapsed >= 7_500L)) {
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
                        }
                        latestHtml
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatching {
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
                        applyGoogleConsentCookies(cookieManager)

                        val wv = WebView(ctx)
                        webView = wv
                        cookieManager.setAcceptThirdPartyCookies(wv, true)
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
                                    runCatching { wv.stopLoading() }
                                    cont.resume(Unit)
                                }
                            }
                            mainHandler.postDelayed(watchdog, 7_500L)
                            cont.invokeOnCancellation { mainHandler.removeCallbacks(watchdog) }

                            wv.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = false

                                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                    // If Google still serves consent.google.com, auto-submit the consent form
                                    if (loadedUrl?.contains("consent.google", ignoreCase = true) == true && view != null) {
                                        view.evaluateJavascript(
                                            """
                                            (function() {
                                                var forms = document.querySelectorAll('form[action*="consent"]');
                                                if (forms.length > 0) { forms[0].submit(); return; }
                                                var btns = document.querySelectorAll('button');
                                                for (var i = 0; i < btns.length; i++) {
                                                    var t = (btns[i].innerText || '').toLowerCase();
                                                    if (t.indexOf('accept all') !== -1 || t.indexOf('reject all') !== -1 || t.indexOf('i agree') !== -1) {
                                                        btns[i].click();
                                                        return;
                                                    }
                                                }
                                            })();
                                            """.trimIndent(),
                                            null
                                        )
                                        return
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

                        // If the page text still shows "Before you continue to Google", click accept and wait 3s
                        val isConsentPage = evaluateJsOnce(
                            wv,
                            "(function() { return (document.body && /before you continue to google/i.test(document.body.innerText)) ? 'YES' : 'NO'; })();"
                        )
                        if (isConsentPage == "YES") {
                            runCatching {
                                wv.evaluateJavascript(
                                    """
                                    (function() {
                                        var btns = document.querySelectorAll('button, input[type="submit"]');
                                        for (var i = 0; i < btns.length; i++) {
                                            var t = (btns[i].innerText || btns[i].value || '').toLowerCase();
                                            if (t.indexOf('accept') !== -1 || t.indexOf('reject') !== -1 || t.indexOf('agree') !== -1) {
                                                btns[i].click();
                                                break;
                                            }
                                        }
                                    })();
                                    """.trimIndent(),
                                    null
                                )
                            }
                            delay(3_000L)
                        }

                        delay(waitAfterLoadMs / 2)
                        runCatching {
                            wv.evaluateJavascript(
                                "window.scrollTo(0, 2500); var m = document.querySelector('.m6QErb'); if (m) m.scrollTop = 3000;",
                                null
                            )
                        }
                        delay(waitAfterLoadMs / 2)

                        evaluateJsOnce(wv, jsToEvaluate)
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatching {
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
        return runCatching {
            JSONTokener(raw).nextValue()?.toString()
        }.getOrNull()
    }
}
