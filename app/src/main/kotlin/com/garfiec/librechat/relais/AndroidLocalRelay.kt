package com.garfiec.librechat.relais

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.isTrustedWifi
import com.garfiec.librechat.core.data.relais.remainingMinutes
import com.garfiec.librechat.shared.engine.relais.LocalRelay
import com.garfiec.librechat.shared.engine.relais.LocalRelayState
import com.garfiec.librechat.shared.engine.relais.PendingDemand
import com.garfiec.librechat.shared.engine.relais.PendingDemands
import kotlinx.coroutines.CoroutineDispatcher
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
    dispatcher: CoroutineDispatcher,
) : LocalRelay {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow<LocalRelayState>(LocalRelayState.Closed)
    override val state: StateFlow<LocalRelayState> = _state.asStateFlow()
    private val demands = PendingDemands(scope)
    override val pending: StateFlow<PendingDemand?> = demands.pending

    private val _screenRequest = MutableStateFlow(false)
    override val screenRequest: StateFlow<Boolean> = _screenRequest.asStateFlow()

    private var deadlineMs: Long = 0L
    private var timer: Job? = null

    /**
     * Whether the screen control is granted (protocol 2): a control demand the person accepted, and
     * its échéance. It is never set by a network demand alone (contrat, « hello »). Reset by [close].
     */
    @Volatile
    var controlGranted: Boolean = false
        private set

    /**
     * The one door for a demand's answer (notification or screen): [allow] opens the relay for
     * [minutes] (clamped to the spec's 2 h) and carries [demandId] in the service's hello; refusing
     * sends the refusal and never opens. A demand already answered (no longer pending) is ignored.
     */
    fun answer(demandId: String?, minutes: Int, allow: Boolean) {
        // Seule la demande répondue quitte l'attente : une autre demande reste affichée.
        demands.take(demandId)
        NotificationManagerCompat.from(context).cancel(RelaisDemandes.NOTIFICATION_ID)
        if (!allow) {
            if (demandId != null) RelaisDemandes.sendRefusal(refusal, demandId)
            return
        }
        // Une demande qui n'est plus en attente (expirée, déjà traitée) ouvre sans demande (contrat).
        open(minutes, demandId)
    }

    /**
     * The person's answer to a screen-control demand (protocol 2): [allow] opens the control for
     * [minutes] (clamped to 1..30) through the relay, [demandId] carried in the service's hello.
     * Refusing sends nothing to the scheduler's relay and never opens.
     */
    fun answerControl(demandId: String?, minutes: Int, allow: Boolean) {
        NotificationManagerCompat.from(context).cancel(RelaisDemandes.CONTROL_NOTIFICATION_ID)
        if (!allow) {
            if (demandId != null) RelaisDemandes.sendRefusal(refusal, demandId)
            return
        }
        val granted = minutes.coerceIn(RelayProtocol.CONTROL_MIN_MINUTES, RelayProtocol.CONTROL_MAX_MINUTES)
        if (_state.value is LocalRelayState.Open) {
            // Relais déjà ouvert en réseau : le contrôle s'y ajoute, l'échéance est celle du contrôle.
            controlGranted = true
            deadlineMs = System.currentTimeMillis() + granted * MINUTE_MS
            timer?.cancel()
            startTimer()
            startService(demandId, controle = true, action = RelaisDemandes.ACTION_CONTROL)
        } else {
            open(granted, demandId, controle = true)
        }
    }

    /** Opens the relay for [minutes]. A second call while open is a no-op. */
    private fun open(minutes: Int, demandId: String?, controle: Boolean = false) {
        if (_state.value is LocalRelayState.Open) return
        val cap = if (controle) RelayProtocol.CONTROL_MAX_MINUTES else RelayProtocol.MAX_MINUTES
        val granted = minutes.coerceIn(1, cap)
        controlGranted = controle
        deadlineMs = System.currentTimeMillis() + granted * MINUTE_MS
        // Posé à l'instant, pas dans le launch : un second appel tout de suite passe la garde.
        _state.value = LocalRelayState.Open(granted, trusted = false)
        scope.launch {
            _state.value = LocalRelayState.Open(granted, trusted = isTrustedNow())
            // Un service qui ne démarre pas ferme le relais : rien ne reste « ouvert » sans socket (point 6).
            runCatching { startService(demandId, controle) }.onFailure {
                close("service non démarré")
                Logger.w { "Relay: the service could not start (${it::class.simpleName})" }
                return@launch
            }
            startTimer()
        }
    }

    /** Opens from the screen, with no demand. */
    override fun allow(minutes: Int) = open(minutes, null)

    /** The person's and the scheduler's close, the sign-out, the app's stop: one path. */
    override fun close(reason: String) {
        timer?.cancel()
        timer = null
        controlGranted = false
        if (_state.value == LocalRelayState.Closed) return
        _state.value = LocalRelayState.Closed
        // La raison de la fermeture reste affichée (« Dernière action ») : le prochain essai dit ce qui a coupé.
        scope.launch { settings.setRelayLastAction("fermé : $reason") }
        runCatching { context.stopService(Intent(context, RelaisService::class.java)) }
            .onFailure { Logger.w { "Relay: the service could not be stopped (${it::class.simpleName})" } }
        Logger.i { "Relay: closed ($reason)" }
    }

    /** Refuses the pending demand: the refusal is sent to the scheduler, the demand dropped. */
    override fun refuse() {
        val demand = pending.value ?: return
        answer(demand.id, 0, allow = false)
    }

    /** Answers the pending demand: opens for its duration, or refuses it. */
    override fun answerPending(allow: Boolean) {
        val demand = pending.value ?: return
        answer(demand.id, demand.minutes, allow)
    }

    /**
     * A demand arrived from the push: held until the person answers, or until [expiresAtMs] (its
     * publication plus the TTL, epoch ms), whichever comes first.
     */
    fun offer(demand: PendingDemand, expiresAtMs: Long) {
        demands.offer(demand, expiresAtMs, System.currentTimeMillis())
    }

    override fun requestScreen() {
        _screenRequest.value = true
    }

    override fun consumeScreenRequest() {
        _screenRequest.value = false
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
    private fun startService(demandId: String?, controle: Boolean, action: String? = null) {
        val intent = Intent(context, RelaisService::class.java)
            .setAction(action)
            .putExtra(RelaisService.EXTRA_DEMAND, demandId)
            .putExtra(RelaisService.EXTRA_DEADLINE_MS, deadlineMs)
            .putExtra(RelaisService.EXTRA_CONTROLE, controle)
        ContextCompat.startForegroundService(context, intent)
    }

    /**
     * Whether the Wi-Fi the phone is on now is one the person trusted (09/12/2026, spec §1: a demand
     * opens by itself on such a network). SSID or BSSID masked by Android counts as not trusted.
     */
    suspend fun isOnTrustedWifi(): Boolean = isTrustedNow()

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
