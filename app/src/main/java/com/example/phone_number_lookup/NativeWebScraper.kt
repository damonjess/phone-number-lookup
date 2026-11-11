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

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Automatically resolves the Android Application Context via ActivityThread if init()
     * was not called yet, ensuring offscreen WebViews never fail with a null context.
     */
    @SuppressLint("PrivateApi")
    private fun getSafeContext(): Context? {
        appContext?.let { return it }
        return runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val app = activityThread.getMethod("currentApplication").invoke(null) as? Application
            app?.applicationContext?.also { appContext = it }
        }.getOrNull()
    }

    fun openInApp(url: String, title: String = "In-App OSINT Viewer") {
        _browserRequest.value = InAppBrowserRequest(url = url, title = title)
    }

    fun closeInApp() {
        _browserRequest.value = null
    }

    fun onInAppPageHtmlCaptured(url: String, html: String) {
        if (html.length > 500) {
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

    /**
     * Public, unauthenticated JavaScript scraper for `https://www.google.com/maps/contrib/{gaiaId}/reviews`.
     * Renders inside a 1080x2400 offscreen WebView, scrolls the review list, and extracts reviews & photos.
     */
    internal suspend fun scrapeGoogleMapsContributorJs(gaiaId: String): GoogleMetadataExtractor.ParsedContribData? =
        withContext(Dispatchers.IO) {
            val reviewsUrl = "https://www.google.com/maps/contrib/$gaiaId/reviews?hl=en-GB"

            val contributorJs = """
                (function() {
                    var scrollers = document.querySelectorAll('.m6QErb, [role="main"], body');
                    for (var s = 0; s < scrollers.length; s++) {
                        try { scrollers[s].scrollTop = 3000; } catch(e) {}
                    }

                    var fullName = null;
                    var ogTitle = document.querySelector('meta[property="og:title"], meta[name="twitter:title"]');
                    if (ogTitle && ogTitle.content) {
                        fullName = ogTitle.content.replace(/^Contributions by\s+/i, '').replace(/\s*[-|·]\s*Google Maps.*$/i, '').trim();
                    }
                    if (!fullName) {
                        var h1 = document.querySelector('h1, .fontHeadlineLarge');
                        if (h1 && h1.innerText) fullName = h1.innerText.trim();
                    }

                    var avatarUrl = null;
                    var ogImg = document.querySelector('meta[property="og:image"]');
                    if (ogImg && ogImg.content && ogImg.content.indexOf('http') === 0) {
                        avatarUrl = ogImg.content;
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
                waitAfterLoadMs = 4_000L,
                timeoutMs = 14_000L,
                jsToEvaluate = contributorJs
            ) ?: return@withContext null

            runCatching {
                val root = JSONObject(jsonResult)
                val fullName = root.optString("fullName").takeIf {
                    it.isNotBlank() && it != "null" && !it.contains("Google Maps", true)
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

                val mergedReviews = (domReviews + fallback.reviews)
                    .distinctBy { "${it.title.lowercase().trim()}|${it.address.lowercase().trim()}" }
                val mergedPhotos = (fallback.photos + domPhotos)
                    .distinctBy { it.url.substringBefore('=') }

                GoogleMetadataExtractor.ParsedContribData(
                    gaiaId = gaiaId,
                    fullName = fullName ?: fallback.fullName,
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
                        var input = document.querySelector('input[type="email"], input[type="text"], input[placeholder*="email" i], input[placeholder*="search" i], input');
                        if (input && input.value !== '$escaped') {
                            input.focus();
                            var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                            setter.call(input, '$escaped');
                            input.dispatchEvent(new Event('input', { bubbles: true }));
                            input.dispatchEvent(new Event('change', { bubbles: true }));
                            setTimeout(function() {
                                var buttons = document.querySelectorAll('button, [type="submit"]');
                                var clicked = false;
                                for (var b = 0; b < buttons.length; b++) {
                                    var txt = (buttons[b].innerText || '').toLowerCase();
                                    if (!txt.includes('sign') && !txt.includes('log') && !txt.includes('pricing')) {
                                        buttons[b].click();
                                        clicked = true;
                                        break;
                                    }
                                }
                                if (!clicked) {
                                    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                                    if (input.form) input.form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
                                }
                            }, 350);
                        }
                    }
                })();
            """.trimIndent()

            mainHandler.postDelayed({
                runCatching { webView.evaluateJavascript(intelBaseJs, null) }
            }, 600L)
        }

        listOf(2_500L, 5_500L, 8_500L).forEach { delayMs ->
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

    /**
     * Unauthenticated background harvester: renders the target email lookup in an offscreen
     * 1080x2400 WebView, polls until the Google/Reviews/Play Games cards appear in the DOM,
     * and if a 21-digit Gaia ID is discovered, also scrapes the public Google Maps Contributor page directly.
     */
    suspend fun harvestIntelBaseOrMapsContributor(
        email: String,
        expectedName: String? = null
    ): GoogleAccountMetadata? = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        harvestCache[cleanEmail]?.let { return@withContext it }

        // 1. Check already-captured HTML first
        val cachedHtml = _lastCapturedHtml.value?.second.orEmpty()
        if (cachedHtml.isNotBlank() && cachedHtml.contains(cleanEmail, ignoreCase = true)) {
            val parsedCached = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
                html = cachedHtml,
                targetEmail = cleanEmail,
                expectedName = expectedName
            )
            if (parsedCached.gaiaId != null || parsedCached.reviews.isNotEmpty() || parsedCached.playGamesUsername != null) {
                return@withContext enrichWithPublicContribAndCache(cleanEmail, parsedCached)
            }
        }

        // 2. Render in offscreen 1080x2400 WebView with smart polling until cards appear
        val encodedEmail = ScanHttp.encode(cleanEmail)
        val targetUrl = "https://intelbase.is/?q=$encodedEmail"
        val html = fetchRenderedHtmlWithPolling(
            url = targetUrl,
            explicitEmail = cleanEmail,
            maxWaitMs = 11_500L,
            timeoutMs = 18_000L
        ) ?: return@withContext null

        val parsed = GoogleMetadataExtractor.parseIntelBaseOrContribDom(
            html = html,
            targetEmail = cleanEmail,
            expectedName = expectedName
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
        val finalParsed = if (parsed.gaiaId != null && (parsed.reviews.isEmpty() || parsed.photos.isEmpty())) {
            val directContrib = scrapeGoogleMapsContributorJs(parsed.gaiaId)
            if (directContrib != null) {
                parsed.copy(
                    fullName = parsed.fullName ?: directContrib.fullName,
                    avatarUrl = parsed.avatarUrl ?: directContrib.avatarUrl,
                    reviews = (parsed.reviews + directContrib.reviews)
                        .distinctBy { "${it.title.lowercase().trim()}|${it.address.lowercase().trim()}" },
                    photos = (parsed.photos + directContrib.photos)
                        .distinctBy { it.url.substringBefore('=') }
                )
            } else parsed
        } else parsed

        return GoogleMetadataExtractor.finalizeMetadata(
            GoogleAccountMetadata(
                email = email,
                gaiaId = finalParsed.gaiaId,
                fullName = finalParsed.fullName,
                avatarUrl = finalParsed.avatarUrl,
                profileUrl = finalParsed.profileUrl ?: finalParsed.gaiaId?.let { "https://www.google.com/maps/contrib/$it" },
                lastUpdated = finalParsed.lastSeenDate,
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
        ).also { harvestCache[email] = it }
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

                        // Poll every 1,200ms until the Google / Reviews / Play Games DOM cards finish rendering
                        var elapsed = 0L
                        var latestHtml: String? = null
                        while (elapsed < maxWaitMs) {
                            delay(1_200L)
                            elapsed += 1_200L
                            runCatching {
                                wv.evaluateJavascript("window.scrollTo(0, 1800);", null)
                            }
                            val snapshot = evaluateJsOnce(
                                wv,
                                "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                            )
                            if (!snapshot.isNullOrBlank()) {
                                latestHtml = snapshot
                                val hasTargetResults = snapshot.contains(explicitEmail, ignoreCase = true) &&
                                    (snapshot.contains("maps/contrib/", ignoreCase = true) ||
                                        snapshot.contains("Google Play Games", ignoreCase = true) ||
                                        snapshot.contains("Location Estimate", ignoreCase = true) ||
                                        snapshot.contains("Active Google Apps", ignoreCase = true))
                                if (hasTargetResults) {
                                    onInAppPageHtmlCaptured(url, snapshot)
                                    break
                                }
                            }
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
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setCookie(
                            "https://www.google.com",
                            "CONSENT=YES+cb.20240116-07-p0.en-GB+FX+999; SOCS=CAISHAgBEhJnd3NfMjAyNDAxMTYtMF9SQzIaAmVuIAEaBgiA_LyuBg"
                        )
                        cookieManager.setCookie(
                            "https://www.google.co.uk",
                            "CONSENT=YES+cb.20240116-07-p0.en-GB+FX+999; SOCS=CAISHAgBEhJnd3NfMjAyNDAxMTYtMF9SQzIaAmVuIAEaBgiA_LyuBg"
                        )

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
