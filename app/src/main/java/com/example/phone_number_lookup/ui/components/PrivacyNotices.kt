package com.example.phone_number_lookup.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * One privacy notice per scanning tab. Each names the data that leaves the phone and where it goes.
 * Kept in one small file so the wording stays easy to audit and test.
 */
@Composable
fun EmailScanPrivacyNotice(modifier: Modifier = Modifier) {
    Notice(
        text = "Email scans send the email address over HTTPS to public search, breach and profile services " +
            "(Google, DuckDuckGo, Brave, Bing, Yahoo, Reddit, GitHub, XposedOrNot, HudsonRock, LeakCheck, Cloudflare DoH, Gravatar, Keybase) " +
            "and to account-registration checks on Canva, Chess.com, Hugging Face, MyFitnessPal, " +
            "OpenPGP keyservers (keys.openpgp.org, keyserver.ubuntu.com, ProtonMail), Spotify, Twitter/X, WordPress.com and Wix. " +
            "If the optional PC bridge is configured, the email address and findings can also be sent to that PC.",
        tone = Tone.NEUTRAL,
        modifier = modifier,
    )
}

@Composable
fun PilotScanPrivacyNotice(modifier: Modifier = Modifier) {
    Notice(
        text = "Pilot sends the target you enter (phone, email, username or name) and the findings it collects over HTTPS " +
            "to public sources and community data sets: search engines, breach lookups, public registries, social and profile sites. " +
            "If the PC bridge is set up, the target and findings go to that PC. " +
            "When an AI summary is available, the target and the top findings may be sent to Google Gemini or your PC bridge. " +
            "Use it only for lawful research.",
        tone = Tone.NEUTRAL,
        modifier = modifier,
    )
}
