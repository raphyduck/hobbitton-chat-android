package com.garfiec.librechat.shared.engine.relais

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

@Composable
actual fun rememberWifiPermissionGate(): WifiPermissionGate {
    val context = LocalContext.current
    val pending = remember { PendingAction() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Refusal or grant: the action runs either way. The result only decides the SSID read.
        pending.take()?.invoke()
    }
    return remember(context, launcher) {
        object : WifiPermissionGate {
            override fun request(then: () -> Unit) {
                val missing = wifiPermissions().filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isEmpty()) {
                    then()
                } else {
                    pending.set(then)
                    launcher.launch(missing.toTypedArray())
                }
            }
        }
    }
}

/** Location always; nearby devices from Android 13 (the Wi-Fi scan and the SSID read need them). */
private fun wifiPermissions(): List<String> {
    val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list += Manifest.permission.NEARBY_WIFI_DEVICES
    }
    return list
}

private class PendingAction {
    private var action: (() -> Unit)? = null
    fun set(next: () -> Unit) {
        action = next
    }
    fun take(): (() -> Unit)? = action.also { action = null }
}
