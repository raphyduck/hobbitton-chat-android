package com.garfiec.librechat.relais

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.di.AppThreads
import com.garfiec.librechat.core.data.engine.EngineSettingsStore
import com.garfiec.librechat.core.data.portal.PortalSession
import com.garfiec.librechat.core.data.relais.ControlRules
import com.garfiec.librechat.core.data.relais.RefusalAction
import com.garfiec.librechat.core.data.relais.RelayDeadline
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.ServerFrame
import com.garfiec.librechat.core.data.relais.decodeData
import com.garfiec.librechat.core.data.relais.fermerFrame
import com.garfiec.librechat.core.data.relais.helloFrame
import com.garfiec.librechat.core.data.relais.int
import com.garfiec.librechat.core.data.relais.parseServerFrame
import com.garfiec.librechat.core.data.relais.refusalAction
import com.garfiec.librechat.core.data.relais.remainingMinutes
import com.garfiec.librechat.core.data.relais.repErr
import com.garfiec.librechat.core.data.relais.repOk
import com.garfiec.librechat.core.data.relais.string
import com.garfiec.librechat.core.data.relais.wifiChanged
import com.garfiec.librechat.core.data.relais.wifiFrame
import com.garfiec.librechat.shared.engine.relais.LocalRelayState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.koin.android.ext.android.inject
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * The relay's foreground service (contract `docs/relais-lan.md`): it holds the WebSocket to
 * `wss://<agent>/relais` while the relay is open, answers the server's commands, and carries the
 * TCP flows as binary frames. It runs only while open, so the notification says what is shared.
 *
 * Reconnection: 1, 2, 5, then 10 s while the échéance is not passed; a new `hello` replaces the
 * old session on the server. The échéance the server keeps in `bienvenue` has the last word.
 */
class RelaisService : Service() {

    private val portal: PortalSession by inject()
    private val settings: EngineSettingsStore by inject()
    private val relay: AndroidLocalRelay by inject()
    private val commands by lazy { RelaisCommands(applicationContext) }
    private val scope = CoroutineScope(SupervisorJob() + AppThreads.io)
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(RelayProtocol.HEARTBEAT_S, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val flows by lazy { RelayFlows(scope, WifiFlowNetwork(applicationContext)) }
    private var socket: WebSocket? = null
    private var session: Job? = null
    private var deadlineMs: Long = 0L

    /** La portée que le serveur a accordée à cette session (`bienvenue`), remise à `reseau` à chaque connexion. */
    private var portee: String = RelayProtocol.PORTEE_RESEAU
    private var demandId: String? = null

    /** The Wi-Fi name shown in the notification, read when the relay opens (null when Android hides it). */
    private var ssid: String? = null

    /** The Wi-Fi the relay opened on (SSID, BSSID), to tell when it changes (A6). */
    private var startWifi: Pair<String?, String?> = null to null

    /** Whether the relay opened while the phone was on a Wi-Fi network (point 5). */
    private var startedOnWifi = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Le dernier code de refus du proxy (401/403) lu par le Listener, lu par [run] (fil OkHttp -> coroutine). */
    @Volatile
    private var lastRefusal: Int? = null

    /** Vrai une fois le jeton renouvelé après un refus, remis à faux à l'ouverture réussie. */
    private var renewedSinceOpen = false

    /** The Wi-Fi network the relay watches (set by [watchNetwork]). */
    private var wifiNetwork: Network? = null

    /** The last command the server sent, shown in the notification. */
    private var lastAction: String? = null
    private var ticker: Job? = null

    /** Whether this session carries the screen control (protocol 2): asked at open, granted by the person. */
    private var controle = false

    /** Le serveur n'a pas accordé le contrôle demandé (portée reseau) : affiché dans la notification, sans bouton à part. */
    private var controleRefuse = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // At once: the service must be in front before it is asked to stop.
        goForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            // Arrêter, depuis la notification : ferme le relais (socket, flux, réseau) et s'arrête.
            ACTION_STOP -> {
                // Le titulaire arrête le contrôle : le serveur le lit comme `arret_titulaire` (protocole 2).
                if (relay.controlGranted) sendFermer("arret_titulaire")
                relay.close("arrêté par la personne")
                stopSelf()
            }
            // Contrôle accordé alors que le relais tourne déjà (réseau) : le nouveau hello porte la portée « controle ».
            RelaisDemandes.ACTION_CONTROL -> {
                demandId = intent.getStringExtra(EXTRA_DEMAND) ?: demandId
                deadlineMs = intent.getLongExtra(EXTRA_DEADLINE_MS, deadlineMs)
                controle = true
                controleRefuse = false
                updateNotification()
                if (session != null) {
                    // Relais déjà ouvert hors Wi-Fi (VPN, #201) : le suivi du Wi-Fi ne s'est jamais armé.
                    // Le callback existant lit `controle` à chaque appel : pas de seconde inscription.
                    if (networkCallback == null) watchNetwork()
                    socket?.close(RelayProtocol.CLOSE_NORMAL, "remplace")
                } else {
                    startSession()
                }
            }
            // Accepter un contrôle du téléphone (notification) : ouvre le contrôle pour la durée choisie.
            RelaisDemandes.ACTION_CONTROL_ALLOW -> {
                val id = intent.getStringExtra(RelaisDemandes.EXTRA_ID)
                val minutes = intent.getIntExtra(RelaisDemandes.EXTRA_MINUTES, RelayProtocol.CONTROL_DEFAULT_MINUTES)
                relay.answerControl(id, minutes, allow = true)
            }
            // Refuser un contrôle : le refus part au planificateur ; sans relais ouvert, le service s'arrête.
            RelaisDemandes.ACTION_CONTROL_REFUSE -> {
                relay.answerControl(intent.getStringExtra(RelaisDemandes.EXTRA_ID), 0, allow = false)
                if (relay.state.value !is LocalRelayState.Open) stopSelf()
            }
            // Autoriser, depuis la notification : ouvre pour la durée choisie, puis démarre la session.
            RelaisDemandes.ACTION_ALLOW -> {
                val id = intent.getStringExtra(RelaisDemandes.EXTRA_ID)
                val minutes = intent.getIntExtra(RelaisDemandes.EXTRA_MINUTES, RelayProtocol.DEFAULT_GRANT)
                relay.answer(id, minutes, allow = true)
            }
            // Refuser : envoie le refus au planificateur ; sans relais ouvert, le service s'arrête.
            RelaisDemandes.ACTION_REFUSE -> {
                relay.answer(intent.getStringExtra(RelaisDemandes.EXTRA_ID), 0, allow = false)
                if (relay.state.value !is LocalRelayState.Open) stopSelf()
            }
            // Ouverture depuis l'écran (ou redémarrage) : l'échéance et la demande viennent des extras.
            else -> {
                demandId = intent?.getStringExtra(EXTRA_DEMAND)
                deadlineMs = intent?.getLongExtra(EXTRA_DEADLINE_MS, 0L) ?: 0L
                controle = intent?.getBooleanExtra(EXTRA_CONTROLE, false) ?: false
                startSession()
            }
        }
        return START_NOT_STICKY
    }

    /** Sends `fermer` on the socket (protocol 2), best effort: the close follows. */
    private fun sendFermer(raison: String) {
        runCatching { socket?.send(fermerFrame(raison)) }
    }

    /** A `wifi` frame on the open WebSocket: the Wi-Fi block, or `{}` once the Wi-Fi is lost. */
    private fun sendWifi(bloc: JsonObject) {
        runCatching { socket?.send(wifiFrame(bloc)) }
    }

    private fun startSession() {
        if (session != null) return
        startWifi = relay.currentWifi()
        // Le Wi-Fi LAN réel (pas le SSID masqué "<unknown ssid>" qu'Android rend en 4G) : sinon la surveillance s'arme à tort.
        startedOnWifi = getSystemService(ConnectivityManager::class.java)?.lanWifiNetwork() != null
        ssid = startWifi.first?.removeSurrounding("\"")
        watchNetwork()
        updateNotification()
        // The notification's minutes move on once a minute; the last action is refreshed at each command.
        ticker = scope.launch {
            while (true) {
                delay(MINUTE_MS)
                updateNotification()
            }
        }
        session = scope.launch { run() }
    }

    /**
     * A6: a trusted Wi-Fi that changes or is lost closes the relay (the person is told why by the
     * closed state). It watches the Wi-Fi network the relay opened on, not the default network: under a
     * VPN the default network is the tunnel, and its changes say nothing of the Wi-Fi. The callback is
     * unregistered in [onDestroy].
     */
    private fun watchNetwork() {
        // En contrôle, le Wi-Fi se suit même ouvert en 4G : sa perte et son retour se disent par trame wifi.
        if (!startedOnWifi && !controle) return
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        // Pas d'INTERNET dans la requête : un Wi-Fi local sans Internet reste suivi.
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                wifiNetwork = network
                // Le Wi-Fi revient pendant un contrôle : son bloc repart sur la WebSocket ouverte.
                if (controle) {
                    scope.launch {
                        commands.reactiverAdbSansFil()
                        sendWifi(commands.wifiBlock(adb = true))
                    }
                }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                wifiNetwork = network
                // Le contrôle ne se coupe pas sur un changement de réseau : son échéance tient (protocole 2).
                if (controle) return
                val (now, bssid) = relay.currentWifi()
                if (wifiChanged(startWifi.first, startWifi.second, now, bssid)) {
                    relay.close("réseau Wi-Fi changé")
                }
            }

            override fun onLost(network: Network) {
                // Seul le Wi-Fi sur lequel le relais s'est ouvert ferme le relais ; un VPN qui tombe n'y touche pas.
                if (network != wifiNetwork) return
                wifiNetwork = null
                if (controle) {
                    // Le contrôle ne se coupe pas : la WebSocket reste ouverte, le kit lit « pas de Wi-Fi ».
                    sendWifi(JsonObject(emptyMap()))
                    return
                }
                relay.close("réseau Wi-Fi quitté")
            }
        }
        manager.registerNetworkCallback(request, callback)
        networkCallback = callback
    }

    override fun onDestroy() {
        networkCallback?.let { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(it) }
        networkCallback = null
        relay.close("service arrêté")
        flows.closeAll()
        socket?.close(RelayProtocol.CLOSE_NORMAL, "relais fermé")
        socket = null
        scope.cancel()
        super.onDestroy()
    }

    /** Connects, and reconnects while the échéance is not passed. */
    private suspend fun run() {
        var attempt = 0
        while (true) {
            val opened = connectOnce()
            if (opened) {
                attempt = 0
                renewedSinceOpen = false
            }
            when (refusalAction(lastRefusal, renewedSinceOpen)) {
                // Premier refus depuis la dernière ouverture : le jeton est renouvelé, nouvel essai sans attente.
                RefusalAction.RENEW_AND_RETRY -> {
                    lastRefusal = null
                    renewedSinceOpen = true
                    Logger.i { "Relay: refusé par le proxy, renouvellement du jeton" }
                    portal.renew()
                    continue
                }
                RefusalAction.CLOSE -> {
                    val code = lastRefusal
                    lastRefusal = null
                    relay.close("refusé par le serveur (HTTP $code)")
                    return
                }
                RefusalAction.NONE -> Unit
            }
            val wait = RelayDeadline.reconnectWaitMs(attempt, deadlineMs, System.currentTimeMillis())
            if (wait == null) {
                Logger.i { "Relay: échéance passée, pas de reconnexion" }
                relay.close("échéance atteinte")
                return
            }
            attempt++
            delay(wait)
        }
    }

    /** One WebSocket session. Returns once it is closed; true when it had opened. */
    private suspend fun connectOnce(): Boolean = try {
        connectSocket()
    } catch (e: Exception) {
        // A2 : une exception de préparation (adresse, jeton, Wi-Fi) ne doit pas tuer la boucle de reconnexion.
        Logger.w { "Relay: connexion impossible (${e::class.simpleName})" }
        false
    }

    private suspend fun connectSocket(): Boolean {
        portee = RelayProtocol.PORTEE_RESEAU
        controleRefuse = false
        val base = settings.baseUrl.first().trimEnd('/')
        if (base.isEmpty()) {
            Logger.w { "Relay: no agent address, not opening" }
            relay.close("pas d'adresse d'agent configurée")
            return false
        }
        val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val token = portal.bearer()
        if (token == null) {
            // Sans jeton, la requête partirait sans en-tête et le proxy la refuserait : on n'ouvre pas, la boucle réessaie.
            Logger.w { "Relay: pas de jeton du portail, pas d'ouverture" }
            return false
        }
        val request = Request.Builder().url(wsBase + RelayProtocol.SOCKET_PATH).apply {
            header(RelayProtocol.AUTH_HEADER, "Bearer $token")
        }.build()
        val closed = kotlinx.coroutines.CompletableDeferred<Boolean>()
        socket = client.newWebSocket(request, Listener(closed, hello()))
        return closed.await()
    }

    /** The first frame: the phone's identity, the demand it answers, the échéance it asks, the wifi. */
    private suspend fun hello(): String {
        // Le contrôle ouvert annonce le port ADB sans fil et remet le débogage sans fil en marche si on l'a coupé.
        if (controle) commands.reactiverAdbSansFil()
        val wifi = commands.wifiBlock(adb = controle)
        val now = System.currentTimeMillis()
        // The échéance the person chose (15, 30, 60 min); the 120-minute default only when none was.
        val expire = Instant.ofEpochMilli(if (deadlineMs > 0) deadlineMs else RelayDeadline.requested(now, null, null))
            .toString()
        return helloFrame(
            appareil = Build.MODEL,
            versionApp = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
            demande = demandId,
            expireA = expire,
            wifi = wifi,
            // Le contrôle n'est annoncé qu'à un téléphone qui peut le faire (service d'accessibilité).
            capacites = if (controle && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                listOf(RelayProtocol.CAP_RESEAU, RelayProtocol.CAP_CONTROLE)
            } else {
                listOf(RelayProtocol.CAP_RESEAU)
            },
        )
    }

    /** One WebSocket session's listener: text frames are the server's frames, binary ones flow data. */
    private inner class Listener(
        private val closed: kotlinx.coroutines.CompletableDeferred<Boolean>,
        private val hello: String,
    ) : WebSocketListener() {

        /** True once the socket opened: a close before that (refused by the server) is not a session. */
        private var opened = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            Logger.i { "Relay: socket open" }
            opened = true
            lastRefusal = null
            webSocket.send(hello)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            when (val frame = parseServerFrame(text)) {
                null -> Logger.w { "Relay: unreadable frame dropped" }
                is ServerFrame.Bienvenue -> {
                    Logger.i { "Relay: welcomed, expires ${frame.expireA}, portee ${frame.portee}" }
                    portee = frame.portee
                    // Contrôle demandé, mais le serveur ne l'accorde pas : on le dit, on ne ferme rien (protocole 2).
                    if (controle && frame.portee != RelayProtocol.PORTEE_CONTROLE) {
                        Logger.w { "Relay: control not granted by the server (portee ${frame.portee})" }
                        notifyControleRefuse()
                    }
                }
                is ServerFrame.Cmd -> scope.launch { answer(webSocket, frame) }
                is ServerFrame.TcpClose -> flows.close(frame.flux)
                is ServerFrame.Pause -> flows.pauseByServer(frame.flux, true)
                is ServerFrame.Reprise -> flows.pauseByServer(frame.flux, false)
                is ServerFrame.Fermer -> {
                    relay.close("fermé par le planificateur (${frame.raison})")
                    webSocket.close(RelayProtocol.CLOSE_NORMAL, "fermer")
                }
                is ServerFrame.Inconnue -> Logger.w { "Relay: unknown frame ${frame.t}" }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val (flux, payload) = decodeData(bytes.toByteArray()) ?: return
            flows.write(webSocket, flux, payload)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            flows.closeAll()
            // A5: 4400/4401/4408 sont des refus du serveur : le relais se ferme, sans reconnexion.
            if (code == RelayProtocol.CLOSE_PROTOCOLE || code == RelayProtocol.CLOSE_NON_AUTORISE ||
                code == RelayProtocol.CLOSE_EXPIRE
            ) {
                relay.close("refusé par le serveur ($code)")
            }
            closed.complete(opened)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code
            Logger.w { "Relay: socket failed (${t::class.simpleName}, HTTP $code, ${t.message})" }
            flows.closeAll()
            // 401/403 : le proxy refuse le jeton ou l'accès ; run() renouvelle puis décide de fermer (point 1).
            if (code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN) lastRefusal = code
            closed.complete(opened)
        }
    }

    /** A `cmd` from the server: runs it and sends its `rep`. */
    private suspend fun answer(webSocket: WebSocket, cmd: ServerFrame.Cmd) {
        lastAction = cmd.cmd
        updateNotification()
        val reply = when (cmd.cmd) {
            "wifi_info" -> runOrErr(cmd.id) { commands.wifiInfo() }
            "wifi_scan" -> runOrErr(cmd.id) { commands.wifiScan() }
            "ping" -> runOrErr(cmd.id) {
                commands.ping(
                    cmd.args.string("hote") ?: throw IllegalArgumentException("hote absent"),
                    cmd.args.int("nombre") ?: 3,
                )
            }
            "decouvrir" -> runOrErr(cmd.id) {
                commands.decouvrir(cmd.args.int("duree_s") ?: 10)
            }
            "debit" -> runOrErr(cmd.id) { commands.debit(cmd.args.int("duree_s") ?: 10) }
            "tcp_open" -> flows.open(webSocket, cmd)
            in ControlRules.COMMANDES, in ControleCommands.COMMANDES_RETIREES -> controlReply(cmd)
            else -> repErr(cmd.id, "commande inconnue : ${cmd.cmd}")
        }
        webSocket.send(reply)
    }

    /**
     * A control command (protocol 2). Refused with `controle_inactif` unless the control is granted
     * and its échéance not passed; the service's own refusals come back as normalised errors.
     */
    private suspend fun controlReply(cmd: ServerFrame.Cmd): String {
        val now = System.currentTimeMillis()
        if (!ControlRules.controlActive(relay.controlGranted, portee, deadlineMs, now)) {
            return repErr(cmd.id, "controle_inactif")
        }
        return runOrErr(cmd.id) { ControleCommands.run(applicationContext, cmd.cmd, cmd.args) }
    }

    private suspend fun runOrErr(id: String, block: suspend () -> JsonElement): String =
        try {
            repOk(id, block())
        } catch (e: Exception) {
            Logger.w { "Relay: command failed (${e::class.simpleName})" }
            repErr(id, e.message ?: "échec")
        }

    private fun goForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Relais réseau local", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification = buildNotification()
        // specialUse exists from Android 14 only (minSdk is 26): below it the type is not passed.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /** Re-posts the notification: the minutes left, the Wi-Fi, the last action. Silent (channel LOW). */
    private fun updateNotification() {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
    }

    /**
     * The permanent notification: what is open (Wi-Fi name, minutes left), the last action, and « Arrêter »
     * which closes the relay. Before the échéance is known (a first start), only the title shows.
     */
    private fun buildNotification(): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        // Service d'accessibilité coupé : un tap ouvre ses réglages pour le rallumer (contrat, « Erreurs »).
        val accessibilite = PendingIntent.getActivity(
            this,
            ACCESSIBILITE_REQUEST,
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            STOP_REQUEST,
            Intent(this, RelaisService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val minutes = if (deadlineMs > 0) remainingMinutes(deadlineMs, System.currentTimeMillis()) else 0
        val where = ssid?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" } ?: "Wi-Fi"
        val network = if (startedOnWifi) "sur $where" else "en données mobiles"
        val text = if (deadlineMs > 0) "Ouvert $network, encore $minutes min" else "Ouverture en cours"
        val title = if (controle || controleRefuse) "Appairage ADB" else "Relais réseau local"
        val accessibiliteCoupee = controle && ControleService.instance == null
        val controlText = when {
            controleRefuse -> "Contrôle non accordé par le serveur : seul le relais réseau reste ouvert"
            !controle -> text
            accessibiliteCoupee -> "Service d'accessibilité coupé : touche pour l'activer (appairage ADB)"
            else -> "Eva peut lire l'écran d'appairage ADB, encore $minutes min : Arrêter coupe l'accès"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(controlText)
            .setSubText(lastAction?.let { "Dernière action : $it" })
            .setOngoing(true)
            // Mise à jour de la notification (minutes, dernière action) : pas de son ni de vibration à chaque fois (point 3).
            .setOnlyAlertOnce(true)
            .setContentIntent(if (accessibiliteCoupee) accessibilite else open)
            .addAction(0, "Arrêter", stop)
            .build()
    }

    /** Posts the « contrôle non accordé » notice when the server granted only the network scope. */
    private fun notifyControleRefuse() {
        controleRefuse = true
        controle = false
        updateNotification()
    }

    companion object {
        const val EXTRA_DEMAND = "demande"
        const val EXTRA_DEADLINE_MS = "echeance_ms"
        const val EXTRA_CONTROLE = "controle"
        const val ACTION_STOP = "com.garfiec.librechat.relais.STOP"
        private const val MINUTE_MS = 60_000L
        private const val CHANNEL = "relais_lan_ouvert"
        private const val NOTIFICATION_ID = 4121
        private const val STOP_REQUEST = 3
        private const val ACCESSIBILITE_REQUEST = 7
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
    }
}
