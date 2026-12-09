package com.garfiec.librechat.relais

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.isTrustedWifi
import com.garfiec.librechat.core.data.relais.remainingMinutes
import com.garfiec.librechat.shared.engine.relais.LocalRelay
import com.garfiec.librechat.shared.engine.relais.LocalRelayState
import com.garfiec.librechat.shared.engine.relais.PendingDemand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The phone's side of the local relay (09/12/2026): the line the shell's screen drives. It owns the
 * state (closed, or open until a deadline), the pending demand, and the start and stop of
 * [RelaisService], which holds the socket and the flows. It never opens a socket itself.
 *
 * Closing has five causes, all funnelled through [close]: the deadline, a network change that
 * leaves the trusted Wi-Fi (see [RelaisService]), the person's « Fermer », the scheduler's `fermer`,
 * and the sign-out or the app's stop.
 */
class AndroidLocalRelay(
    private val context: Context,
    private val settings: SettingsDataStore,
    private val refusal: RelaisRefusal,
) : LocalRelay {

    private val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private val _state = MutableStateFlow<LocalRelayState>(LocalRelayState.Closed)
    override val state: StateFlow<LocalRelayState> = _state.asStateFlow()
    private val _pending = MutableStateFlow<PendingDemand?>(null)
    override val pending: StateFlow<PendingDemand?> = _pending.asStateFlow()

    private var deadlineMs: Long = 0L
    private var timer: Job? = null

    /** The demand the open relay answers, if it was opened from a push (null for a manual opening). */
    private var answeredDemand: String? = null

    /** Opens the relay for [minutes] (clamped to the spec's 2 h). A second call while open is a no-op. */
    override fun allow(minutes: Int) {
        if (_state.value is LocalRelayState.Open) return
        val granted = minutes.coerceIn(1, RelayProtocol.MAX_MINUTES)
        deadlineMs = System.currentTimeMillis() + granted * MINUTE_MS
        // The demand the person answered (held in _pending, or none for a manual opening).
        answeredDemand = _pending.value?.id
        // Posé à l'instant, pas dans le launch : un second appel tout de suite passe la garde.
        _state.value = LocalRelayState.Open(granted, trusted = false)
        scope.launch {
            _state.value = LocalRelayState.Open(granted, trusted = isTrustedNow())
            startService()
            startTimer()
        }
    }

    /** The person's and the scheduler's close, the sign-out, the app's stop: one path. */
    override fun close(reason: String) {
        timer?.cancel()
        timer = null
        if (_state.value == LocalRelayState.Closed) return
        _state.value = LocalRelayState.Closed
        runCatching { context.stopService(Intent(context, RelaisService::class.java)) }
            .onFailure { Logger.w(it) { "Relay: the service could not be stopped" } }
        Logger.i { "Relay: closed ($reason)" }
    }

    /** Refuses the pending demand: the refusal is sent to the scheduler, the demand dropped. */
    override fun refuse() {
        val demand = _pending.value ?: return
        _pending.value = null
        RelaisDemandes.sendRefusal(refusal, demand.id)
    }

    /** Answers the pending demand: opens for its duration, or refuses it. */
    override fun answerPending(allow: Boolean) {
        val demand = _pending.value ?: return
        _pending.value = null
        if (allow) {
            allow(demand.minutes)
        } else {
            RelaisDemandes.sendRefusal(refusal, demand.id)
        }
    }

    /** A demand arrived from the push: held until the person answers. */
    fun offer(demand: PendingDemand) {
        _pending.value = demand
    }

    /** Called by the service when the trusted Wi-Fi changes (the relay's network rule). */
    fun onNetworkChanged(ssid: String?, bssid: String?) {
        val open = _state.value as? LocalRelayState.Open ?: return
        scope.launch {
            val trusted = trustedFor(ssid, bssid)
            if (!trusted && open.trusted) {
                // Trusted Wi-Fi left: the relay closes, the person is told why.
                close("réseau de confiance quitté")
            } else {
                _state.value = open.copy(trusted = trusted)
            }
        }
    }

    private fun startTimer() {
        timer?.cancel()
        timer = scope.launch {
            while (true) {
                val left = remainingMinutes(deadlineMs, System.currentTimeMillis())
                if (left <= 0) break
                val open = _state.value as? LocalRelayState.Open ?: break
                _state.value = open.copy(minutesLeft = left)
                delay(TICK_MS)
            }
            // The loop ends on the deadline, or when close() cancelled it: only the former closes here.
            if (_state.value is LocalRelayState.Open) close("échéance atteinte")
        }
    }

    /** Starts the service with the demand it answers and the échéance, so its `hello` asks the right one. */
    private fun startService() {
        val intent = Intent(context, RelaisService::class.java)
            .putExtra(RelaisService.EXTRA_DEMAND, answeredDemand)
            .putExtra(RelaisService.EXTRA_DEADLINE_MS, deadlineMs)
        ContextCompat.startForegroundService(context, intent)
    }

    /** Whether the Wi-Fi the phone is on now is one the person trusted. */
    private suspend fun isTrustedNow(): Boolean {
        val (ssid, bssid) = currentWifi()
        return trustedFor(ssid, bssid)
    }

    /** Whether the given network is one the person trusted. A lost network (nulls) is never trusted. */
    private suspend fun trustedFor(ssid: String?, bssid: String?): Boolean =
        isTrustedWifi(ssid, bssid, settings.relayTrustedWifi.first())

    /**
     * The current SSID and BSSID, or nulls. Without the location permission Android hides the SSID
     * (`<unknown ssid>`), which the pure rule then never trusts.
     */
    @Suppress("DEPRECATION")
    fun currentWifi(): Pair<String?, String?> {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null to null
        val info = wifi.connectionInfo ?: return null to null
        return info.ssid to info.bssid
    }

    companion object {
        private const val MINUTE_MS = 60_000L
        private const val TICK_MS = 15_000L
    }
}
