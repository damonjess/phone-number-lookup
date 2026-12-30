package com.example.phone_number_lookup.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.phone_number_lookup.BridgeSettings
import com.example.phone_number_lookup.LocalNetworkAccess
import com.example.phone_number_lookup.ScanHttp
import com.example.phone_number_lookup.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings for the optional PC bridge: the address of the user's own server, an optional shared
 * secret, a connection test, and the Android 17 local-network permission state.
 */
@Composable
fun BridgeSettingsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlInput by rememberSaveable { mutableStateOf(BridgeSettings.baseUrl) }
    var tokenInput by rememberSaveable { mutableStateOf(BridgeSettings.token) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var savedMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var testSucceeded by rememberSaveable { mutableStateOf<Boolean?>(null) }

    var localNetworkGranted by remember { mutableStateOf(LocalNetworkAccess.isGranted(context)) }
    var localNetworkDenied by remember { mutableStateOf(false) }
    val localNetworkLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        localNetworkGranted = granted
        localNetworkDenied = !granted
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                localNetworkGranted = LocalNetworkAccess.isGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val inputUsesCleartext = BridgeSettings.isCleartext(urlInput)

    Column(modifier = modifier.fillMaxWidth()) {
        SectionCard(
            title = "PC BRIDGE (OPTIONAL)",
            subtitle = "Runs on your own PC for extra email and username checks, Telegram, Truecaller, HLR and the AI summary",
            tone = Tone.NEUTRAL,
        ) {
            Text(
                text = "The app sends the target and the collected findings to this address when the bridge is used. " +
                    "Enter your PC's address, for example http://192.168.1.20:8099, or an https:// or Tailscale address.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(Space.sm))
            OutlinedTextField(
                value = urlInput,
                onValueChange = {
                    urlInput = it
                    error = null
                    savedMessage = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Bridge address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done
                ),
            )

            Spacer(Modifier.height(Space.sm))
            OutlinedTextField(
                value = tokenInput,
                onValueChange = {
                    tokenInput = it
                    error = null
                    savedMessage = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Shared secret token (optional)") },
                supportingText = { Text("Sent as the X-Bridge-Token header. Your PC server must check it.") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done
                ),
            )

            if (inputUsesCleartext) {
                Spacer(Modifier.height(Space.sm))
                Notice(
                    "Plain HTTP is not encrypted. Prefer https:// or a Tailscale address when you can. " +
                        "Plain http:// is only accepted for a PC on your local network or Tailscale.",
                    tone = Tone.WARNING,
                )
            }

            error?.let {
                Spacer(Modifier.height(Space.sm))
                Notice(it, tone = Tone.DANGER)
            }
            savedMessage?.let {
                Spacer(Modifier.height(Space.sm))
                Notice(it, tone = Tone.ACCENT)
            }

            Spacer(Modifier.height(Space.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.sm)
            ) {
                OutlinedButton(
                    onClick = {
                        val normalized = BridgeSettings.normalizeBaseUrl(urlInput)
                        val problem = BridgeSettings.validateBaseUrl(normalized)
                        if (problem != null) {
                            error = problem
                            savedMessage = null
                        } else {
                            BridgeSettings.baseUrl = normalized
                            BridgeSettings.token = tokenInput
                            urlInput = BridgeSettings.baseUrl
                            tokenInput = BridgeSettings.token
                            error = null
                            savedMessage = "Saved. Bridge calls now use ${BridgeSettings.baseUrl}."
                        }
                    },
                    enabled = !testing,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("Save", style = MaterialTheme.typography.labelMedium)
                }

                Button(
                    onClick = {
                        val normalized = BridgeSettings.normalizeBaseUrl(urlInput)
                        val problem = BridgeSettings.validateBaseUrl(normalized)
                        if (problem != null) {
                            error = problem
                            testMessage = null
                            testSucceeded = null
                            return@Button
                        }
                        error = null
                        savedMessage = null
                        testMessage = null
                        testSucceeded = null
                        testing = true
                        val headers = BridgeSettings.bridgeHeaders(tokenInput) + ("Accept" to "application/json")
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatchingCancellable {
                                    ScanHttp.get(
                                        url = "$normalized/openapi.json",
                                        timeoutMs = 5_000,
                                        headers = headers
                                    )
                                }.getOrNull()
                            }
                            testing = false
                            if (result == null || result.isNetworkError) {
                                testSucceeded = false
                                val reason = result?.errorKind?.takeIf { it.isNotBlank() } ?: "no answer"
                                testMessage = "Could not reach $normalized ($reason). Check the address, Wi-Fi and local network access."
                            } else {
                                val looksLikeBridge = result.code in 200..299 &&
                                    (result.body.contains("\"openapi\"") || result.body.contains("\"paths\""))
                                testSucceeded = looksLikeBridge || result.code == 401 || result.code == 403
                                testMessage = when {
                                    looksLikeBridge ->
                                        "The phone OSINT bridge answered at $normalized (HTTP ${result.code})."
                                    result.code == 401 || result.code == 403 ->
                                        "The server answered at $normalized (HTTP ${result.code}), but it needs the shared secret token."
                                    else ->
                                        "A server answered HTTP ${result.code} at $normalized, but it does not look like the phone OSINT bridge. Check the address and port."
                                }
                            }
                        }
                    },
                    enabled = !testing,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.small,
                ) {
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(Space.xs))
                        Text("Testing...", style = MaterialTheme.typography.labelMedium)
                    } else {
                        Text("Test connection", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            testMessage?.let {
                Spacer(Modifier.height(Space.sm))
                Notice(it, tone = if (testSucceeded == true) Tone.ACCENT else Tone.DANGER)
            }

            if (LocalNetworkAccess.isRuntimePermissionNeeded() && !localNetworkGranted) {
                Spacer(Modifier.height(Space.md))
                Notice(
                    if (localNetworkDenied) {
                        "Local network access was denied. The bridge cannot connect. Open the app settings and allow Local network."
                    } else {
                        "Local network access is off. The bridge cannot connect until you allow it."
                    },
                    tone = Tone.WARNING,
                )
                Spacer(Modifier.height(Space.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (!localNetworkDenied) {
                        OutlinedButton(
                            onClick = { localNetworkLauncher.launch(LocalNetworkAccess.permission()) },
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text("Allow local network access", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    OutlinedButton(
                        onClick = { LocalNetworkAccess.openAppSettings(context) },
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            if (localNetworkDenied) "Open app settings" else "App settings",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
    }
}
