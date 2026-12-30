package com.example.phone_number_lookup

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.phone_number_lookup.ui.components.CyberBackdrop
import com.example.phone_number_lookup.ui.components.Pill
import com.example.phone_number_lookup.ui.components.SegmentedTabs
import com.example.phone_number_lookup.ui.components.Space
import com.example.phone_number_lookup.ui.components.Tone
import com.example.phone_number_lookup.ui.screens.GitHubOsintScreen
import com.example.phone_number_lookup.ui.screens.HistoryScreen
import com.example.phone_number_lookup.ui.screens.OsintPilotScreen
import com.example.phone_number_lookup.ui.screens.PhoneLookupScreen
import com.example.phone_number_lookup.ui.screens.UsernameAndEmailOsintScreen
import com.example.phone_number_lookup.ui.theme.PhonenumberlookupTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cronet's first native init can take a while; keep it off the UI thread so the window
        // draws immediately. Some OEMs freeze apps that have no visible window during startup.
        Thread({ CronetTransport.init(applicationContext) }, "CronetWarmup").start()
        ScanHttp.init(applicationContext)
        NativeWebScraper.init(applicationContext)
        OsintDatasets.init(applicationContext)
        BridgeSettings.init(applicationContext)
        WebProxySettings.init(applicationContext)
        enableEdgeToEdge()
        setContent {
            PhonenumberlookupTheme {
                NumberFinderApp()
            }
        }
    }
}

private data class AppTab(val label: String, val icon: ImageVector)

@Composable
fun NumberFinderApp(modifier: Modifier = Modifier) {
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    // A "Search again" tap on the History tab opens the matching tab and runs the search.
    var pendingSearch by remember { mutableStateOf<HistorySearchRequest?>(null) }
    val browserReq by NativeWebScraper.browserRequest.collectAsState()
    val context = LocalContext.current
    // Android 17 blocks traffic to LAN addresses (the PC bridge) without this runtime permission.
    // Explain why before the system prompt appears; the bridge card offers a way back after a denial.
    val localNetworkPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    var showLocalNetworkDialog by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && LocalNetworkAccess.isGranted(context)) {
                showLocalNetworkDialog = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        if (LocalNetworkAccess.shouldExplain(context)) {
            showLocalNetworkDialog = true
        }
    }
    if (showLocalNetworkDialog) {
        LocalNetworkPermissionDialog(
            onAllow = {
                showLocalNetworkDialog = false
                LocalNetworkAccess.markExplanationShown(context)
                localNetworkPermission.launch(LocalNetworkAccess.permission())
            },
            onNotNow = {
                showLocalNetworkDialog = false
                LocalNetworkAccess.markExplanationShown(context)
            },
        )
    }
    val tabs = listOf(
        AppTab("Pilot", Icons.Filled.Search),
        AppTab("Phone", Icons.Filled.Phone),
        AppTab("Profiles", Icons.Filled.Person),
        AppTab("GitHub", Icons.Filled.Search),
        AppTab("History", Icons.Filled.Search),
    )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AppHeaderBar(
                tabs = tabs,
                selectedIndex = selectedTabIndex,
                onSelect = { selectedTabIndex = it },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            CyberBackdrop()
            val contentModifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
            when (selectedTabIndex) {
                0 -> OsintPilotScreen(modifier = contentModifier)
                1 -> PhoneLookupScreen(
                    modifier = contentModifier,
                    historyRequest = pendingSearch?.takeIf { it.kind == SearchKind.PHONE },
                    onHistoryRequestHandled = { pendingSearch = null },
                )
                2 -> UsernameAndEmailOsintScreen(
                    modifier = contentModifier,
                    historyRequest = pendingSearch?.takeIf { it.kind != SearchKind.PHONE },
                    onHistoryRequestHandled = { pendingSearch = null },
                )
                3 -> GitHubOsintScreen(modifier = contentModifier)
                else -> HistoryScreen(
                    modifier = contentModifier,
                    onSearchAgain = { kind, value ->
                        pendingSearch = HistorySearchRequest(kind, value)
                        selectedTabIndex = if (kind == SearchKind.PHONE) 1 else 2
                    },
                )
            }
        }
    }

    browserReq?.let { req ->
        InAppOsintBrowserDialog(
            request = req,
            onDismiss = { NativeWebScraper.closeInApp() }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InAppOsintBrowserDialog(
    request: InAppBrowserRequest,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var currentUrl by remember(request.url) { mutableStateOf(request.url) }
    var isLoading by remember(request.url) { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isDesktopMode by remember { mutableStateOf(false) }
    var httpErrorCode by remember(request.url) { mutableIntStateOf(0) }
    var hasNetworkError by remember(request.url) { mutableStateOf(false) }
    // Kept false until the WebView has a real frame, so the empty surface never shows.
    var pageVisible by remember(request.url) { mutableStateOf(false) }
    // What the loaded page really is, read from its own visible text.
    var wallKind by remember(request.url) { mutableStateOf(PageWall.NONE) }
    var proxySite by remember { mutableStateOf(WebProxySettings.site) }
    // Adult result links start in the proxy; other links go direct until the user turns it on.
    var useProxy by remember(request.url) {
        mutableStateOf(request.viaProxy && proxySite.isEnabled)
    }
    // A new WebView reloads the result when the proxy choice changes.
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var showProxyDialog by remember { mutableStateOf(false) }
    // The proxy that really handles this page; null when the page loads direct.
    val activeProxy = proxySite.takeIf { useProxy && it.isEnabled }

    val defaultUa = remember(context) { WebSettings.getDefaultUserAgent(context) }
    val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    fun resetLoadState() {
        isLoading = true
        pageVisible = false
        wallKind = PageWall.NONE
        httpErrorCode = 0
        hasNetworkError = false
    }

    // Proxy pages come from a POST form, so load the target again instead of calling reload().
    val loadInBrowser = { webView: WebView ->
        val targetUa = if (isDesktopMode) desktopUa else defaultUa
        webView.settings.userAgentString = targetUa
        webView.settings.useWideViewPort = isDesktopMode
        webView.settings.loadWithOverviewMode = isDesktopMode
        if (activeProxy != null) {
            webView.postUrl(
                activeProxy.queryUrl,
                activeProxy.postBody(request.url).toByteArray(Charsets.UTF_8)
            )
        } else {
            webView.loadUrl(request.url)
        }
    }

    val reloadPage = {
        currentUrl = request.url
        resetLoadState()
        webViewRef?.let { webView -> loadInBrowser(webView) }
    }

    val applyProxy: (WebProxySite) -> Unit = { site ->
        showProxyDialog = false
        WebProxySettings.set(site)
        proxySite = site
        useProxy = site.isEnabled
        webViewGeneration += 1
        currentUrl = request.url
        resetLoadState()
    }

    val dismissAndHarvest = {
        webViewRef?.evaluateJavascript("(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();") { raw ->
            NativeWebScraper.decodeJsString(raw)?.let { html ->
                NativeWebScraper.onInAppPageHtmlCaptured(webViewRef?.url ?: currentUrl, html)
            }
        }
        onDismiss()
    }

    Dialog(
        onDismissRequest = dismissAndHarvest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    // One row squeezed the title onto four lines and cut the address to
                    // "https:", so the controls and the address each get their own row.
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 4.dp, top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = dismissAndHarvest) {
                                Icon(Icons.Filled.Close, contentDescription = "Close in-app view")
                            }
                            Text(
                                text = "IN-APP BROWSER",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { reloadPage() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Reload page")
                            }
                            TextButton(
                                onClick = {
                                    isDesktopMode = !isDesktopMode
                                    reloadPage()
                                }
                            ) {
                                Text(if (isDesktopMode) "Mob" else "Desk")
                            }
                            TextButton(onClick = { showProxyDialog = true }) {
                                Text(if (useProxy) "Proxy on" else "Proxy")
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 8.dp, end = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    if (webViewRef?.canGoBack() == true) {
                                        webViewRef?.goBack()
                                    }
                                },
                                enabled = webViewRef?.canGoBack() == true,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text("‹ Back")
                            }
                            Text(
                                text = currentUrl,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp),
                            )
                            TextButton(
                                onClick = {
                                    runCatchingCancellable {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)))
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text("Ext ↗")
                            }
                        }
                        if (isLoading) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        if (httpErrorCode != 0 || hasNetworkError) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = when {
                                            httpErrorCode != 0 -> "HTTP Error $httpErrorCode"
                                            activeProxy != null -> "Page load failed. Check the proxy site or turn it off."
                                            else -> "Page load failed"
                                        },
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Row {
                                        TextButton(
                                            onClick = {
                                                isDesktopMode = !isDesktopMode
                                                reloadPage()
                                            }
                                        ) {
                                            Text(if (isDesktopMode) "Try Mobile" else "Try Desktop")
                                        }
                                        Spacer(modifier = Modifier.width(4.dp))
                                        TextButton(onClick = { reloadPage() }) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                    }
                }

                if (wallKind != PageWall.NONE) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (wallKind == PageWall.NOT_FOUND) {
                                    "The site says this profile does not exist."
                                } else {
                                    "The site shows an age, country or bot check instead of the profile."
                                },
                                style = MaterialTheme.typography.labelMedium,
                                softWrap = true,
                                modifier = Modifier.weight(1f),
                            )
                            if (!useProxy && AdultLinkPolicy.isAdultUrl(request.url)) {
                                TextButton(
                                    onClick = {
                                        applyProxy(
                                            if (proxySite.isEnabled) proxySite else WebProxySite.FOUR_EVERPROXY
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text("Use proxy")
                                }
                            }
                            TextButton(
                                onClick = {
                                    runCatchingCancellable {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)))
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text("Chrome")
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        // Pages are light. A white base stops the dark app window showing
                        // through as a black screen while the WebView paints its first frame.
                        .background(Color.White),
                ) {
                    key(webViewGeneration) {
                        AndroidView(
                            // Hidden until the first frame is ready, so a tap is never needed to paint.
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(if (pageVisible) 1f else 0f),
                            onRelease = { view ->
                                if (webViewRef === view) webViewRef = null
                                view.destroy()
                            },
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    webViewRef = this
                                    setBackgroundColor(android.graphics.Color.WHITE)
                                    val cm = CookieManager.getInstance()
                                    cm.setAcceptCookie(true)
                                    cm.setAcceptThirdPartyCookies(this, true)
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        databaseEnabled = true
                                        setSupportZoom(true)
                                        builtInZoomControls = true
                                        displayZoomControls = false
                                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                        userAgentString = defaultUa
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            resetLoadState()
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            req: WebResourceRequest?
                                        ): Boolean {
                                            val target = req?.url?.toString() ?: return false
                                            if (!target.startsWith("http://", ignoreCase = true) && !target.startsWith("https://", ignoreCase = true)) {
                                                openNonWebLinkOrToast(ctx, target)
                                                return true
                                            }
                                            currentUrl = target
                                            return false
                                        }

                                        override fun onPageCommitVisible(view: WebView?, url: String?) {
                                            isLoading = false
                                            pageVisible = true
                                            // Some devices hold the first frame until the view is
                                            // invalidated, which is why a tap used to reveal the page.
                                            view?.invalidate()
                                            view?.postInvalidateOnAnimation()
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            isLoading = false
                                            pageVisible = true
                                            if (!url.isNullOrBlank()) currentUrl = url
                                            CookieManager.getInstance().flush()
                                            view?.postInvalidate()
                                            if (view != null && url != null) {
                                                NativeWebScraper.attachInteractiveHarvester(view, url)
                                            }
                                            // Ask the page what it really shows, so a check or a missing
                                            // profile is named instead of looking like a broken app.
                                            view?.evaluateJavascript(
                                                "(function() { return document.body ? (document.body.innerText || '').slice(0, 4000) : ''; })();"
                                            ) { raw ->
                                                val text = NativeWebScraper.decodeJsString(raw).orEmpty()
                                                wallKind = PageWalls.detect(text)
                                            }
                                        }

                                        override fun onReceivedHttpError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            errorResponse: WebResourceResponse?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                isLoading = false
                                                pageVisible = true
                                                val code = errorResponse?.statusCode ?: 0
                                                if (code >= 400) {
                                                    httpErrorCode = code
                                                }
                                            }
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                isLoading = false
                                                pageVisible = true
                                                hasNetworkError = true
                                            }
                                        }
                                    }
                                    loadInBrowser(this)
                                    post { invalidate() }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showProxyDialog) {
        var selectedSite by remember { mutableStateOf(proxySite) }
        AlertDialog(
            onDismissRequest = { showProxyDialog = false },
            title = { Text("Proxy website") },
            text = {
                Column {
                    Text(
                        text = "Adult result links open through the selected proxy website. Apply reloads this page through it and uses the choice for future adult links. Free proxy websites can see the pages you open.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    WebProxySite.entries.forEach { site ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedSite = site }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedSite == site,
                                onClick = { selectedSite = site },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(site.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { applyProxy(selectedSite) }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showProxyDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AppHeaderBar(
    tabs: List<AppTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "OSINT",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "//PILOT",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                    Text(
                        text = "SIX SPECIALIST CHECKS",
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.4.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = true,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Pill("PILOT v1", tone = Tone.ACCENT)
            }

            SegmentedTabs(
                options = tabs.map { it.label },
                selectedIndex = selectedIndex,
                onSelect = onSelect,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = Space.md),
                fitOneLine = true,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
        }
    }
}
