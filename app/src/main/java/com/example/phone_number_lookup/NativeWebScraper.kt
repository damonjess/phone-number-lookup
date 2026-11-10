package com.example.phone_number_lookup

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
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
import org.json.JSONTokener
import java.io.File
import kotlin.coroutines.resume

data class InAppBrowserRequest(
    val url: String,
    val title: String = "In-App OSINT Viewer"
)object NativeWebScraper {

    private const val INTELBASE_CACHE_PREFIX = "intelbase_live_"
    private const val INTELBASE_CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000

    @Volatile
    private var appContext: Context? = null

    private val scrapeMutex = Mutex()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val _browserRequest = MutableStateFlow<InAppBrowserRequest?>(null)
    val browserRequest: StateFlow<InAppBrowserRequest?> = _browserRequest.asStateFlow()

    private val _lastCapturedHtml = MutableStateFlow<Pair<String, String>?>(null)
    val lastCapturedHtml: StateFlow<Pair<String, String>?> = _lastCapturedHtml.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    // The signed-in in-app page is the only source of IntelBase's real header. Persist that
    // page briefly so later scans do not fall back to the unauthenticated demo page.
    fun cacheIntelBasePage(email: String, html: String) {
        val ctx = appContext ?: return
        if (html.length < 500) return
        runCatching {
            File(ctx.filesDir, intelBaseCacheName(email)).writeText(html)
        }
    }

    fun hasFreshIntelBasePage(email: String): Boolean {
        val ctx = appContext ?: return false
        val file = File(ctx.filesDir, intelBaseCacheName(email))
        return file.isFile &&
            System.currentTimeMillis() - file.lastModified() <= INTELBASE_CACHE_TTL_MS
    }

    internal fun loadCachedIntelBasePage(email: String): String? {
        val ctx = appContext ?: return null
        return runCatching {
            val file = File(ctx.filesDir, intelBaseCacheName(email))
            if (!file.isFile ||
                System.currentTimeMillis() - file.lastModified() > INTELBASE_CACHE_TTL_MS
            ) {
                return@runCatching null
            }
            file.readText().takeIf {
                it.length > 500 && it.contains(email, ignoreCase = true)
            }
        }.getOrNull()
    }

    private fun intelBaseCacheName(email: String): String =
        INTELBASE_CACHE_PREFIX + Integer.toHexString(email.trim().lowercase().hashCode()) + ".html"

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

    fun attachInteractiveHarvester(webView: WebView, loadedUrl: String) {
        if (loadedUrl.contains("intelbase.is", ignoreCase = true)) {
            val queryParam = runCatching {
                android.net.Uri.parse(loadedUrl).getQueryParameter("q").orEmpty()
            }.getOrDefault("")

            val escaped = queryParam.replace("'", "\\'")
            val intelBaseJs = """
                (function() {
                    var style = document.createElement('style');
                    style.innerHTML = '* { filter: none !important; -webkit-filter: none !important; backdrop-filter: none !important; } [role="dialog"], [class*="modal" i], [class*="overlay" i] { display: none !important; } body { overflow: auto !important; }';
                    document.head.appendChild(style);

                    if ('$escaped'.length > 3) {
                        var input = document.querySelector('input[placeholder*="email" i], input[placeholder*="username" i]');
                        if (input && input.value !== '$escaped') {
                            var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                            setter.call(input, '$escaped');
                            input.dispatchEvent(new Event('input', { bubbles: true }));
                            input.dispatchEvent(new Event('change', { bubbles: true }));
                            setTimeout(function() {
                                var searchBtn = input.nextElementSibling || (input.parentElement && input.parentElement.querySelector('button'));
                                if (searchBtn && !searchBtn.innerText.toLowerCase().includes('sign')) {
                                    searchBtn.click();
                                } else {
                                    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                                    if (input.form) input.form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
                                }
                            }, 500);
                        }
                    }
                })();
            """.trimIndent()

            mainHandler.postDelayed({
                runCatching { webView.evaluateJavascript(intelBaseJs, null) }
            }, 1_200L)
        }

        listOf(2_000L, 4_500L, 8_000L).forEach { delayMs ->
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
     * Proactively queries IntelBase in an offscreen WebView, auto-fills the email input,
     * waits for the Google & Play Games cards to render, and parses the full DOM.
     */
    suspend fun harvestIntelBaseOrMapsContributor(
        email: String,
        expectedName: String? = null
    ): GoogleAccountMetadata? = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val encodedEmail = ScanHttp.encode(cleanEmail)
        val targetUrl = "https://intelbase.is/?q=$encodedEmail"

        // Reuse an already-captured, target-matching IntelBase page first. The in-app lookup
        // often has a signed-in session with richer data than a fresh offscreen fetch.
        val liveCapture = lastCapturedHtml.value
            ?.takeIf { (url, html) ->
                url.contains("intelbase.is", ignoreCase = true) &&
                    html.contains(cleanEmail, ignoreCase = true)
            }
        val cachedPage = liveCapture
            ?: loadCachedIntelBasePage(cleanEmail)?.let { html ->
                "https://intelbase.is/?q=$encodedEmail" to html
            }
        val cachedParsed = cachedPage
            ?.let { (_, html) ->
                GoogleMetadataExtractor.parseIntelBaseOrContribDom(
                    html = html,
                    targetEmail = cleanEmail,
                    expectedName = expectedName
                )
            }

        val html = if (cachedParsed?.hasProfileIdentity == true ||
            cachedParsed?.playGamesUsername != null ||
            cachedParsed?.firstSeenDate != null ||
            cachedParsed?.lastSeenDate != null
        ) {
            null
        } else {
            fetchRenderedHtml(
                url = targetUrl,
                waitAfterLoadMs = 7_500L,
                timeoutMs = 16_000L,
                autoFillQuery = cleanEmail
            )
        }

        val parsed = cachedParsed
            ?.takeIf {
                it.hasProfileIdentity || it.playGamesUsername != null || it.reviews.isNotEmpty() ||
                    it.firstSeenDate != null || it.lastSeenDate != null
            }
            ?: html?.let {
                GoogleMetadataExtractor.parseIntelBaseOrContribDom(
                    html = it,
                    targetEmail = cleanEmail,
                    expectedName = expectedName
                )
            }
            ?: return@withContext null

        if (parsed.gaiaId != null || parsed.fullName != null || parsed.reviews.isNotEmpty() ||
            parsed.photos.isNotEmpty() || parsed.playGamesUsername != null ||
            parsed.firstSeenDate != null || parsed.lastSeenDate != null
        ) {
            html?.takeIf {
                parsed.gaiaId != null || parsed.playGamesUsername != null ||
                    parsed.firstSeenDate != null || parsed.lastSeenDate != null
            }?.let { cacheIntelBasePage(cleanEmail, it) }
            GoogleMetadataExtractor.finalizeMetadata(
                GoogleAccountMetadata(
                    email = cleanEmail,
                    gaiaId = parsed.gaiaId,
                    fullName = parsed.fullName,
                    avatarUrl = parsed.avatarUrl,
                    profileUrl = parsed.profileUrl ?: parsed.gaiaId?.let { "https://www.google.com/maps/contrib/$it" },
                    firstSeen = parsed.firstSeenDate,
                    lastUpdated = parsed.lastSeenDate,
                    mapsContributorLevel = parsed.levelLabel,
                    totalReviewsCount = parsed.reviewsCount,
                    totalRatingsCount = parsed.ratingsCount,
                    totalPhotosCount = parsed.photosCount,
                    reviews = parsed.reviews,
                    photos = parsed.photos,
                    playGamesUsername = parsed.playGamesUsername,
                    playGamesId = parsed.playGamesId,
                    playGamesTitle = parsed.playGamesTitle,
                    playGamesAvatarUrl = parsed.playGamesAvatarUrl,
                    playGamesBannerUrl = parsed.playGamesBannerUrl,
                    playGamesLastGame = parsed.playGamesLastGame,
                    playGamesLastActive = parsed.playGamesLastActive,
                    playGamesLastLevelUp = parsed.playGamesLastLevelUp,
                    playGamesLevel = parsed.playGamesLevel,
                    playGamesXp = parsed.playGamesXp
                )
            )
        } else {
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchRenderedHtml(
        url: String,
        waitAfterLoadMs: Long = 2_500L,
        timeoutMs: Long = 15_000L,
        autoFillQuery: String? = null
    ): String? {
        val ctx = appContext ?: return null
        return withTimeoutOrNull(timeoutMs) {
            scrapeMutex.withLock {
                withContext(Dispatchers.Main) {
                    var webView: WebView? = null
                    try {
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        listOf(
                            "https://www.google.com",
                            "https://www.google.co.uk",
                            "https://consent.google.com"
                        ).forEach { origin ->
                            cookieManager.setCookie(
                                origin,
                                "CONSENT=YES+cb.20240116-07-p0.en-GB+FX+999; SOCS=CAISHAgBEhJnd3NfMjAyNDAxMTYtMF9SQzIaAmVuIAEaBgiA_LyuBg"
                            )
                        }
                        cookieManager.flush()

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
                                    if (view != null && loadedUrl != null) {
                                        attachInteractiveHarvester(view, loadedUrl)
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

                        // If autoFillQuery is provided, also inject it directly after page load
                        if (!autoFillQuery.isNullOrBlank()) {
                            delay(900L)
                            attachInteractiveHarvester(wv, url)
                        }

                        delay(waitAfterLoadMs)

                        val rawJsResult = suspendCancellableCoroutine<String?> { cont ->
                            var completed = false
                            val jsWatchdog = Runnable {
                                if (!completed && cont.isActive) {
                                    completed = true
                                    cont.resume(null)
                                }
                            }
                            mainHandler.postDelayed(jsWatchdog, 3_000L)
                            cont.invokeOnCancellation { mainHandler.removeCallbacks(jsWatchdog) }

                            wv.evaluateJavascript(
                                "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                            ) { value ->
                                if (!completed && cont.isActive) {
                                    completed = true
                                    mainHandler.removeCallbacks(jsWatchdog)
                                    cont.resume(value)
                                }
                            }
                        }
                        decodeJsString(rawJsResult)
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

    internal fun decodeJsString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            JSONTokener(raw).nextValue()?.toString()
        }.getOrNull()
    }
}
