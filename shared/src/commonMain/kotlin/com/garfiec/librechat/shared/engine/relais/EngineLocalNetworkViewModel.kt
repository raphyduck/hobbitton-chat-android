package com.garfiec.librechat.shared.engine.relais

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.relais.bssidEntry
import com.garfiec.librechat.core.data.relais.isReadableWifi
import com.garfiec.librechat.core.data.relais.ssidEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The relay screen's state. [relay] is the platform's line, null on a build without it (the
 * Settings entry is then hidden). The trusted networks and the last action live in the settings.
 */
class EngineLocalNetworkViewModel(
    private val relay: LocalRelay?,
    private val settings: SettingsDataStore?,
    private val currentNetwork: (suspend () -> Pair<String?, String?>)?,
) : ViewModel() {

    /** False until the platform can read the Wi-Fi it is on; the button then stays hidden. */
    val canTrustCurrentNetwork: Boolean get() = currentNetwork != null

    val state: StateFlow<LocalRelayState> = relay?.state ?: MutableStateFlow(LocalRelayState.Closed)
    val pending: StateFlow<PendingDemand?> = relay?.pending ?: MutableStateFlow(null)

    val trusted: StateFlow<Set<String>> =
        (settings?.relayTrustedWifi ?: flowOf(emptySet())).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val lastAction: StateFlow<String?> =
        (settings?.relayLastAction ?: flowOf(null)).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun allow(minutes: Int) {
        relay?.allow(minutes)
        remember("autorisé $minutes min")
    }

    fun close() {
        relay?.close(reason = "fermé par la personne")
        remember("fermé")
    }

    fun refuse() {
        relay?.refuse()
        remember("refusé")
    }

    fun answerPending(allow: Boolean) {
        relay?.answerPending(allow)
        remember(if (allow) "autorisé (demande)" else "refusé (demande)")
    }

    /** Adds the network the phone is on to the trusted ones: its access point, else its name. */
    fun addCurrentNetwork() {
        val s = settings ?: return
        val read = currentNetwork ?: return
        viewModelScope.launch {
            val (ssid, bssid) = read()
            // B14: un SSID ou un BSSID masqué par Android (02:00:00:00:00:00, <unknown ssid>) ne fait pas une entrée.
            val entry = bssid?.takeIf { isReadableWifi(it) }?.let(::bssidEntry)
                ?: ssid?.takeIf { isReadableWifi(it) }?.let(::ssidEntry)
                ?: return@launch
            s.setRelayTrustedWifi(trusted.value + entry)
        }
    }

    private fun remember(line: String) {
        val s = settings ?: return
        viewModelScope.launch { s.setRelayLastAction(line) }
    }
}
