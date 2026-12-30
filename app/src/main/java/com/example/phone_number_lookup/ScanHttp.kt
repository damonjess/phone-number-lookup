package com.example.phone_number_lookup

import android.content.Context
import okhttp3.CipherSuite
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.TlsVersion
import okhttp3.brotli.BrotliInterceptor
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.Reader
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.net.ssl.SSLException

data class HttpResponse(
    val code: Int,
    val body: String,
    val finalUrl: String = "",
    val isNetworkError: Boolean = (code == -1),
    val responseHeaders: Map<String, String> = emptyMap(),
    val cookies: Map<String, String> = emptyMap(),
    val errorKind: String = ""
) {
    val isOk: Boolean get() = code in 200..299
}

typealias ScanResponse = HttpResponse

data class BrowserProfile(
    val userAgent: String,
    val secChUa: String?,
    val secChUaMobile: String?,
    val secChUaPlatform: String?
)

object ScanHttp {

    val BROWSER_PROFILES = listOf(
        BrowserProfile(
            userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            secChUa = "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"",
            secChUaMobile = "?1",
            secChUaPlatform = "\"Android\""
        ),
        BrowserProfile(
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            secChUa = "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"",
            secChUaMobile = "?0",
            secChUaPlatform = "\"Windows\""
        ),
        BrowserProfile(
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            secChUa = "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"",
            secChUaMobile = "?0",
            secChUaPlatform = "\"macOS\""
        ),
        BrowserProfile(
            userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1",
            secChUa = null,
            secChUaMobile = null,
            secChUaPlatform = null
        ),
        BrowserProfile(
            userAgent = "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            secChUa = "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"",
            secChUaMobile = "?1",
            secChUaPlatform = "\"Android\""
        )
    )

    private val LINUX_DESKTOP_PROFILE = BrowserProfile(
        userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
        secChUa = "\"Not/A)Brand\";v=\"8\", \"Chromium\";v=\"126\", \"Google Chrome\";v=\"126\"",
        secChUaMobile = "?0",
        secChUaPlatform = "\"Linux\""
    )

    val USER_AGENTS: List<String> = BROWSER_PROFILES.map { it.userAgent }

    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    const val DEFAULT_UA = USER_AGENT

    private const val MAX_REDIRECTS = 5
    private const val DEAD_HOST_TTL_MS = 120_000L

    /** Short-lived cache of remote hosts that failed DNS resolution or TLS handshakes. */
    private val deadHostCache = ConcurrentHashMap<String, Pair<Long, String>>()

    private val hostLastHit = ConcurrentHashMap<String, Long>()
    private const val MIN_HOST_GAP_MS = 1_200L
    private val PACED_HOSTS = setOf("reddit.com", "www.reddit.com", "old.reddit.com")

    private fun paceHostIfNeeded(host: String) {
        if (host !in PACED_HOSTS) return
        val now = System.currentTimeMillis()
        val last = hostLastHit.put(host, now) ?: return
        val waitMs = (last + MIN_HOST_GAP_MS) - now
        if (waitMs > 0) {
            runCatchingCancellable { Thread.sleep(waitMs) }
            hostLastHit[host] = System.currentTimeMillis()
        }
    }

    /**
     * How long a rate-limit response asks us to wait, read from `Retry-After` (seconds or an
     * HTTP date) or `x-ratelimit-reset` (epoch seconds). Returns 0 when no header gives a wait.
     */
    internal fun rateLimitWaitMs(
        code: Int,
        headers: Map<String, String>,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val retryAfter = headers["retry-after"]
        val reset = headers["x-ratelimit-reset"]
        val remaining = headers["x-ratelimit-remaining"]?.trim()
        val rateLimited = code == 429 ||
            (code == 503 && !retryAfter.isNullOrBlank()) ||
            (code == 403 && remaining == "0" && !reset.isNullOrBlank())
        if (!rateLimited) return 0L

        parseRetryAfterMs(retryAfter, nowMs)?.let { if (it > 0L) return it }

        val resetMs = reset?.trim()?.toDoubleOrNull()?.let { seconds ->
            if (seconds <= 0.0) 0L else (seconds * 1000.0).toLong() - nowMs
        } ?: 0L
        return resetMs.coerceAtLeast(0L)
    }

    internal fun parseRetryAfterMs(value: String?, nowMs: Long): Long? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null
        raw.toLongOrNull()?.let { seconds -> return seconds.coerceAtLeast(0L) * 1000L }
        return runCatchingCancellable {
            ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowMs
        }.getOrNull()?.coerceAtLeast(0L)
    }

    /** On 429/503 (and GitHub's exhausted 403), put the host on cool-down for later requests. */
    private fun noteHostCooldown(host: String, code: Int, headers: Map<String, String>) {
        if (host.isEmpty()) return
        val waitMs = rateLimitWaitMs(code, headers)
        if (waitMs > 0L) HostGate.coolDown(host, waitMs)
    }

    /**
     * Chrome's modern TLS 1.3 + TLS 1.2 cipher suite order so WAFs (Cloudflare, Akamai, DataDome)
     * see a browser-grade BoringSSL TLS handshake and HTTP/2 ALPN negotiation.
     */
    private val CHROME_TLS_SPEC: ConnectionSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
        .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
        .cipherSuites(
            CipherSuite.TLS_AES_128_GCM_SHA256,
            CipherSuite.TLS_AES_256_GCM_SHA384,
            CipherSuite.TLS_CHACHA20_POLY1305_SHA256,
            CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
            CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
            CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,
            CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
            CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256,
            CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256,
            CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA,
            CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA,
            CipherSuite.TLS_RSA_WITH_AES_128_GCM_SHA256,
            CipherSuite.TLS_RSA_WITH_AES_256_GCM_SHA384,
            CipherSuite.TLS_RSA_WITH_AES_128_CBC_SHA,
            CipherSuite.TLS_RSA_WITH_AES_256_CBC_SHA
        )
        .build()

    @Volatile
    private var okHttpClient: OkHttpClient? = null

    @Volatile
    private var okHttpClientUsesCronet: Boolean = false

    private fun buildHttpClient(cronet: Interceptor?): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectionSpecs(listOf(CHROME_TLS_SPEC, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectionPool(ConnectionPool(32, 2, TimeUnit.MINUTES))
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 6
                }
            )
        if (cronet != null) {
            // Cronet decodes Brotli itself and must be the last application interceptor.
            builder.addInterceptor(cronet)
        } else {
            builder.addInterceptor(BrotliInterceptor)
        }
        return builder.build()
    }

    /**
     * Returns a client that matches the currently available transport. Cronet is created in
     * MainActivity.onCreate, which can happen after this object was first touched, so the client
     * is rebuilt once when Cronet becomes available instead of being a one-shot val.
     */
    private fun httpClient(): OkHttpClient {
        val cronet = CronetTransport.buildInterceptor()
        val wantsCronet = cronet != null
        val current = okHttpClient
        if (current != null && okHttpClientUsesCronet == wantsCronet) return current
        return synchronized(this) {
            val again = okHttpClient
            if (again != null && okHttpClientUsesCronet == wantsCronet) {
                again
            } else {
                buildHttpClient(cronet).also {
                    okHttpClient = it
                    okHttpClientUsesCronet = wantsCronet
                }
            }
        }
    }

    /** Keyed by request timeout; the stored base client detects a transport change. */
    private val timeoutClients = ConcurrentHashMap<Int, Pair<OkHttpClient, OkHttpClient>>()

    /**
     * A client with the timeouts for [timeoutMs]. A full sweep makes tens of thousands of
     * requests with only a few distinct timeout values, so each variant is built once
     * instead of rebuilding an OkHttpClient on every request.
     */
    private fun clientFor(timeoutMs: Int): OkHttpClient {
        val base = httpClient()
        val cached = timeoutClients[timeoutMs]
        if (cached != null && cached.first === base) return cached.second
        // Cap TCP/TLS handshake timeout so dead IPs fail fast instead of stalling for full read timeout
        val connectTimeoutMs = minOf(timeoutMs, 4_000).coerceAtLeast(1_000)
        val readTimeoutMs = timeoutMs.coerceAtLeast(1_000)
        val client = base.newBuilder()
            .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .build()
        timeoutClients[timeoutMs] = base to client
        return client
    }

    fun init(context: Context) {
        CronetTransport.init(context.applicationContext)
        clearDeadHostCache()
    }

    internal fun clearDeadHostCache() {
        deadHostCache.clear()
    }

    private fun resolveProfile(explicitUa: String?): BrowserProfile {
        if (explicitUa.isNullOrBlank()) return BROWSER_PROFILES.random()
        BROWSER_PROFILES.firstOrNull { it.userAgent == explicitUa }?.let { return it }
        if ("Chrome/" !in explicitUa) {
            return BrowserProfile(
                userAgent = explicitUa,
                secChUa = null,
                secChUaMobile = null,
                secChUaPlatform = null
            )
        }
        if ("X11; Linux" in explicitUa) {
            return LINUX_DESKTOP_PROFILE.copy(userAgent = explicitUa)
        }
        if ("Windows" in explicitUa) {
            return BROWSER_PROFILES[1].copy(userAgent = explicitUa)
        }
        if ("Macintosh" in explicitUa) {
            return BROWSER_PROFILES[2].copy(userAgent = explicitUa)
        }
        if ("iPhone" in explicitUa || "iPad" in explicitUa) {
            return BROWSER_PROFILES[3].copy(userAgent = explicitUa)
        }
        return BROWSER_PROFILES[0].copy(userAgent = explicitUa)
    }

    fun get(
        url: String,
        timeoutMs: Int = 12_000,
        headers: Map<String, String> = emptyMap(),
        maxBodyChars: Int = DEFAULT_MAX_BODY_CHARS
    ): HttpResponse = request("GET", url, null, timeoutMs, headers, maxBodyChars)

    fun post(
        url: String,
        body: String? = null,
        contentType: String? = "application/json",
        timeoutMs: Int = 12_000,
        headers: Map<String, String> = emptyMap(),
        maxBodyChars: Int = DEFAULT_MAX_BODY_CHARS
    ): HttpResponse {
        val merged = if (contentType != null && !headers.keys.any { it.equals("Content-Type", true) }) {
            headers + ("Content-Type" to contentType)
        } else {
            headers
        }
        return request("POST", url, body, timeoutMs, merged, maxBodyChars)
    }

    fun execute(
        method: String,
        targetUrl: String,
        body: String? = null,
        timeoutMs: Int = 12_000,
        headers: Map<String, String> = emptyMap(),
        maxBodyChars: Int = DEFAULT_MAX_BODY_CHARS
    ): HttpResponse = request(method, targetUrl, body, timeoutMs, headers, maxBodyChars)

    fun request(
        method: String,
        url: String,
        body: String?,
        timeoutMs: Int = 12_000,
        headers: Map<String, String> = emptyMap(),
        maxBodyChars: Int = DEFAULT_MAX_BODY_CHARS
    ): HttpResponse {
        var currentUrl = url
        var currentMethod = method.uppercase()
        var currentBody = body
        val cookieJar = LinkedHashMap<String, String>()
        headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value
            ?.split(';')
            ?.forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    cookieJar[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
                }
            }

        val explicitUa = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val profile = resolveProfile(explicitUa)

        val client = clientFor(timeoutMs)

        for (hop in 0..MAX_REDIRECTS) {
            val targetUrl = try {
                URL(currentUrl)
            } catch (_: Exception) {
                return HttpResponse(-1, "", currentUrl, errorKind = "INVALID_URL")
            }

            val host = targetUrl.host?.lowercase().orEmpty()
            // The platform config permits cleartext so the user can point the PC bridge at any
            // local IP, but all other HTTP traffic stays HTTPS-only.
            if (targetUrl.protocol.equals("http", ignoreCase = true) && host.isNotBlank() &&
                !BridgeSettings.isLocalOrPrivateHost(host)
            ) {
                return HttpResponse(-1, "", currentUrl, errorKind = "CLEARTEXT_BLOCKED")
            }
            val isLocalHost = host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2"
            if (!isLocalHost && host.isNotEmpty()) {
                val cachedDead = deadHostCache[host]
                if (cachedDead != null) {
                    if (System.currentTimeMillis() - cachedDead.first < DEAD_HOST_TTL_MS) {
                        return HttpResponse(-1, "", currentUrl, errorKind = cachedDead.second)
                    } else {
                        deadHostCache.remove(host)
                    }
                }
            }

            paceHostIfNeeded(host)

            var executeOnce: (() -> HttpResponse?)? = null
            try {
                val callerAccept = headers.entries.firstOrNull { it.key.equals("Accept", ignoreCase = true) }?.value
                val acceptHeader = callerAccept
                    ?: "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,application/json;q=0.8,*/*;q=0.7"
                val isApiRequest = acceptHeader.startsWith("application/json", ignoreCase = true) ||
                    acceptHeader.contains("vnd.github", ignoreCase = true) ||
                    currentMethod == "POST"

                val headerMap = LinkedHashMap<String, String>()
                headerMap["User-Agent"] = profile.userAgent
                headerMap["Accept"] = acceptHeader
                headerMap["Accept-Language"] = "en-GB,en-US;q=0.9,en;q=0.8"

                // Pair User-Agent with matching Sec-CH-UA client hints and Sec-Fetch-* metadata
                if (profile.secChUa != null) {
                    headerMap["Sec-CH-UA"] = profile.secChUa
                }
                if (profile.secChUaMobile != null) {
                    headerMap["Sec-CH-UA-Mobile"] = profile.secChUaMobile
                }
                if (profile.secChUaPlatform != null) {
                    headerMap["Sec-CH-UA-Platform"] = profile.secChUaPlatform
                }

                if (isApiRequest) {
                    headerMap["Sec-Fetch-Dest"] = "empty"
                    headerMap["Sec-Fetch-Mode"] = "cors"
                    headerMap["Sec-Fetch-Site"] = "same-origin"
                } else {
                    headerMap["Upgrade-Insecure-Requests"] = "1"
                    headerMap["Sec-Fetch-Dest"] = "document"
                    headerMap["Sec-Fetch-Mode"] = "navigate"
                    headerMap["Sec-Fetch-Site"] = "none"
                    headerMap["Sec-Fetch-User"] = "?1"
                }

                headers.forEach { (key, value) ->
                    if (!key.equals("Cookie", ignoreCase = true)) {
                        // Replace case-insensitively so caller headers win cleanly
                        val existingKey = headerMap.keys.firstOrNull { it.equals(key, ignoreCase = true) }
                        if (existingKey != null && existingKey != key) {
                            headerMap.remove(existingKey)
                        }
                        headerMap[key] = value
                    }
                }

                if (cookieJar.isNotEmpty()) {
                    headerMap["Cookie"] = cookieJar.entries.joinToString("; ") { "${it.key}=${it.value}" }
                }

                val contentTypeHeader = headerMap.entries
                    .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value ?: "application/json; charset=utf-8"

                val reqBody = when {
                    currentMethod == "POST" -> (currentBody ?: "").toRequestBody(contentTypeHeader.toMediaTypeOrNull())
                    else -> null
                }

                val okHeaders = Headers.Builder().apply {
                    headerMap.forEach { (k, v) ->
                        runCatchingCancellable { set(k, v) }
                    }
                }.build()

                val request = Request.Builder()
                    .url(targetUrl)
                    .headers(okHeaders)
                    .method(currentMethod, reqBody)
                    .build()

                var redirected = false
                val exec: () -> HttpResponse? = {
                    client.newCall(request).execute().use { response ->
                        val code = response.code
                        val flatHeaders = LinkedHashMap<String, String>()
                        val rawHeaders = response.headers
                        for (i in 0 until rawHeaders.size) {
                            val name = rawHeaders.name(i)
                            val value = rawHeaders.value(i)
                            flatHeaders[name.lowercase()] = value
                            if (name.equals("Set-Cookie", ignoreCase = true)) {
                                val firstPart = value.substringBefore(';')
                                val eq = firstPart.indexOf('=')
                                if (eq > 0) {
                                    val cName = firstPart.substring(0, eq).trim()
                                    val cVal = firstPart.substring(eq + 1).trim()
                                    if (cName.isNotBlank()) cookieJar[cName] = cVal
                                }
                            }
                        }
                        noteHostCooldown(host, code, flatHeaders)
                        if (code == 429 && host in PACED_HOSTS && HostGate.cooldownLeftMs(host) <= 1_000L) {
                            return@use null // trigger single retry below
                        }

                        if (code in setOf(301, 302, 303, 307, 308) && hop < MAX_REDIRECTS) {
                            val location = response.header("Location")
                            if (!location.isNullOrBlank()) {
                                currentUrl = URL(targetUrl, location).toString()
                                if (code == 303 || ((code == 301 || code == 302) && currentMethod == "POST")) {
                                    currentMethod = "GET"
                                    currentBody = null
                                }
                                redirected = true
                                return@use null
                            }
                        }

                        val bodyStream = response.body?.byteStream()
                        val contentEncoding = response.header("Content-Encoding")?.lowercase().orEmpty()
                        val decodedStream = when {
                            bodyStream == null -> null
                            okHttpClientUsesCronet -> bodyStream // Cronet decodes gzip, deflate, and brotli natively
                            contentEncoding == "gzip" -> runCatchingCancellable { GZIPInputStream(bodyStream) }.getOrDefault(bodyStream)
                            contentEncoding == "deflate" -> runCatchingCancellable { InflaterInputStream(bodyStream) }.getOrDefault(bodyStream)
                            else -> bodyStream
                        }

                        val text = decodedStream?.let {
                            BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader ->
                                readCapped(reader, maxBodyChars)
                            }
                        } ?: ""

                        val resolvedUrl = response.request.url.toString().takeIf { it.isNotBlank() } ?: currentUrl
                        HttpResponse(
                            code = code,
                            body = text,
                            finalUrl = resolvedUrl,
                            responseHeaders = flatHeaders,
                            cookies = cookieJar.toMap()
                        )
                    }
                }
                executeOnce = exec

                val firstAttempt = exec()
                if (firstAttempt != null) return firstAttempt
                if (redirected) continue

                // Single backoff retry for HTTP 429 on paced hosts
                runCatchingCancellable { Thread.sleep(1_500L) }
                exec()?.let { return it }
                if (redirected) continue
                return HttpResponse(429, "", currentUrl, errorKind = "RATE_LIMITED")
            } catch (e: UnknownHostException) {
                if (!isLocalHost && host.isNotEmpty()) {
                    deadHostCache[host] = System.currentTimeMillis() to "DNS"
                }
                return HttpResponse(-1, "", currentUrl, errorKind = "DNS")
            } catch (e: SSLException) {
                if (!isLocalHost && host.isNotEmpty()) {
                    deadHostCache[host] = System.currentTimeMillis() to "TLS"
                }
                return HttpResponse(-1, "", currentUrl, errorKind = "TLS")
            } catch (e: ConnectException) {
                if (host in PACED_HOSTS) {
                    runCatchingCancellable { Thread.sleep(1_500L) }
                    executeOnce?.invoke()?.let { return it }
                }
                return HttpResponse(-1, "", currentUrl, errorKind = "REFUSED")
            } catch (e: SocketTimeoutException) {
                return HttpResponse(-1, "", currentUrl, errorKind = "TIMEOUT")
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                val kind = when {
                    "ERR_NAME_NOT_RESOLVED" in msg -> {
                        if (!isLocalHost && host.isNotEmpty()) {
                            deadHostCache[host] = System.currentTimeMillis() to "DNS"
                        }
                        "DNS"
                    }
                    "ERR_SSL" in msg || "ERR_CERT" in msg -> {
                        if (!isLocalHost && host.isNotEmpty()) {
                            deadHostCache[host] = System.currentTimeMillis() to "TLS"
                        }
                        "TLS"
                    }
                    "ERR_CONNECTION_REFUSED" in msg -> "REFUSED"
                    "ERR_TIMED_OUT" in msg || "ERR_CONNECTION_TIMED_OUT" in msg -> "TIMEOUT"
                    else -> "NETWORK"
                }
                if (kind == "REFUSED" && host in PACED_HOSTS) {
                    runCatchingCancellable { Thread.sleep(1_500L) }
                    executeOnce?.invoke()?.let { return it }
                }
                return HttpResponse(-1, "", currentUrl, errorKind = kind)
            }
        }
        return HttpResponse(-1, "", currentUrl, errorKind = "TOO_MANY_REDIRECTS")
    }

    const val DEFAULT_MAX_BODY_CHARS = 512_000

    private fun readCapped(reader: Reader, maxChars: Int): String {
        val sb = StringBuilder()
        val buffer = CharArray(8192)
        while (sb.length < maxChars) {
            val n = reader.read(buffer, 0, minOf(buffer.size, maxChars - sb.length))
            if (n < 0) break
            sb.append(buffer, 0, n)
        }
        return sb.toString()
    }

    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
