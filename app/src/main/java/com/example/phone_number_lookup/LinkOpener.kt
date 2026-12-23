package com.example.phone_number_lookup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * Opens a link that a WebView cannot load itself: Android `intent://` app links, `market://`,
 * `mailto:`, `tel:`, `geo:` and other app schemes. Google Maps pages, for example, redirect
 * Android browsers to an `intent://` link; a WebView shows ERR_UNKNOWN_URL_SCHEME instead of
 * launching the app. For `intent://` links this tries the named app first and then the
 * `browser_fallback_url` web page in the browser. Returns false when nothing could open it.
 */
@Suppress("DEPRECATION")
fun openNonWebLink(context: Context, rawUrl: String): Boolean {
    val url = rawUrl.trim()
    if (url.isEmpty()) return false
    if (url.startsWith("intent:", ignoreCase = true)) {
        val parsed = runCatchingCancellable { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull()
        val webFallback = parsed?.getStringExtra("browser_fallback_url")?.takeIf { it.isWebUrl() }
            ?: webFallbackFromIntentUrl(url)
        if (parsed != null && parsed.component == null && parsed.selector == null) {
            if (parsed.action == null) parsed.action = Intent.ACTION_VIEW
            parsed.addCategory(Intent.CATEGORY_BROWSABLE)
            if (runCatchingCancellable { context.startActivity(parsed) }.isSuccess) return true
        }
        if (webFallback != null) {
            return runCatchingCancellable {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webFallback)))
            }.isSuccess
        }
        return false
    }
    val scheme = runCatchingCancellable { Uri.parse(url).scheme?.lowercase() }.getOrNull()
    if (scheme.isNullOrEmpty() || scheme == "http" || scheme == "https") return false
    return runCatchingCancellable {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.isSuccess
}

/** Same as [openNonWebLink], but tells the user when no app can open the link. */
fun openNonWebLinkOrToast(context: Context, rawUrl: String): Boolean {
    val opened = openNonWebLink(context, rawUrl)
    if (!opened) {
        Toast.makeText(context, "No app available to handle this link", Toast.LENGTH_SHORT).show()
    }
    return opened
}

/** Extracts the `S.browser_fallback_url` web page from an Android `intent://` link. */
internal fun webFallbackFromIntentUrl(url: String): String? {
    val marker = "S.browser_fallback_url="
    val start = url.indexOf(marker).takeIf { it >= 0 } ?: return null
    val raw = url.substring(start + marker.length).substringBefore(';').substringBefore('#')
    val decoded = runCatchingCancellable { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    return decoded.takeIf { it.isWebUrl() }
}

private fun String.isWebUrl(): Boolean =
    startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)
