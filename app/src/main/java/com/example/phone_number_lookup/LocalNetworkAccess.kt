package com.example.phone_number_lookup

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.core.content.edit

/**
 * Android 17 (API 37) blocks traffic to LAN addresses until the user grants
 * [Manifest.permission.ACCESS_LOCAL_NETWORK]. The app needs it only for the optional PC bridge.
 */
object LocalNetworkAccess {

    private const val PREFS_NAME = "local_network_permission_prefs"
    private const val KEY_EXPLAINED = "explanation_shown"
    private const val MIN_SDK = 37

    fun isRuntimePermissionNeeded(): Boolean = Build.VERSION.SDK_INT >= MIN_SDK

    @SuppressLint("InlinedApi") // Only used after isRuntimePermissionNeeded() checks API 37+.
    fun permission(): String = Manifest.permission.ACCESS_LOCAL_NETWORK

    fun isGranted(context: Context): Boolean =
        !isRuntimePermissionNeeded() ||
            androidx.core.content.ContextCompat.checkSelfPermission(context, permission()) ==
            PackageManager.PERMISSION_GRANTED

    /** True once before the first explanation dialog, only while access is not granted. */
    fun shouldExplain(context: Context): Boolean {
        if (!isRuntimePermissionNeeded() || isGranted(context)) return false
        return !context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_EXPLAINED, false)
    }

    fun markExplanationShown(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_EXPLAINED, true) }
    }

    fun openAppSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatchingCancellable { context.startActivity(intent) }
    }
}

/** Explains why the app wants local network access before the system prompt appears. */
@Composable
internal fun LocalNetworkPermissionDialog(
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Local network access") },
        text = {
            Text(
                "The app uses your local network for one optional feature: the PC bridge on your own " +
                    "computer. The bridge can look up Telegram profiles and write an AI summary.\n\n" +
                    "Android needs your permission for this. You can allow it now, or tap Not now and " +
                    "allow it later in the PC bridge settings."
            )
        },
        confirmButton = {
            Button(onClick = onAllow) { Text("Allow") }
        },
        dismissButton = {
            TextButton(onClick = onNotNow) { Text("Not now") }
        },
    )
}
