package com.garfiec.librechat.shared.engine.relais

import androidx.compose.runtime.Composable

/**
 * Asks for the Wi-Fi permissions (location, and nearby devices from Android 13) before the relay
 * reads the network's name. [then] always runs, granted or not: a refusal only leaves the SSID out
 * of the trusted networks, the relay still opens (contract, A7).
 */
interface WifiPermissionGate {
    fun request(then: () -> Unit)
}

@Composable
expect fun rememberWifiPermissionGate(): WifiPermissionGate
