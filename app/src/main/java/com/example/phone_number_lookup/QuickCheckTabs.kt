package com.example.phone_number_lookup

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import java.net.URL
import java.net.URLEncoder

object QuickCheckTabs {

    fun openUrl(context: Context, url: String) {
        // Adult sites need the proxy website in the in-app browser, not a direct Custom Tab.
        if (AdultLinkPolicy.isAdultUrl(url)) {
            com.example.phone_number_lookup.ui.components.openUrl(context, url)
            return
        }
        runCatchingCancellable {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(context, Uri.parse(url))
        }
    }

    fun openSiteSearch(context: Context, profileUrl: String, username: String) {
        val domain = runCatchingCancellable { URL(profileUrl).host.removePrefix("www.") }
            .getOrDefault("")
        val query = if (domain.isNotBlank()) {
            "site:$domain \"$username\""
        } else {
            "\"$username\""
        }
        val encoded = URLEncoder.encode(query, "UTF-8")
        openUrl(context, "https://www.google.com/search?q=$encoded")
    }
}
