package com.garfiec.librechat.relais

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.engine.EngineSettingsStore
import com.garfiec.librechat.core.data.portal.PortalSession
import com.garfiec.librechat.core.data.relais.RelayCommand
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.parseCommand
import com.garfiec.librechat.core.data.relais.replyErr
import com.garfiec.librechat.core.data.relais.replyOk
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.koin.android.ext.android.inject

/**
 * The relay's foreground service (09/12/2026): it holds the WebSocket to the scheduler's `/relais`
 * while the relay is open, and answers its one-shot commands. It runs only while open, so the
 * notification says what is shared. Closing ([AndroidLocalRelay.close]) stops it.
 *
 * Scope of this build: the one-shot commands (hello, wifi_info, wifi_scan, ping, decouvrir, debit,
 * fermer). The flows (`tcp_open` and its binary frames) reply `tcp_err` for now, a documented gap.
 */
class RelaisService : Service() {

    private val portal: PortalSession by inject()
    private val settings: EngineSettingsStore by inject()
    private val relay: AndroidLocalRelay by inject()
    private val commands by lazy { RelaisCommands(applicationContext) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .pingInterval(RelayProtocol.HEARTBEAT_S, TimeUnit.SECONDS)
        .build()
    private var socket: WebSocket? = null
    private var connecting: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // At once: the service must be in front before it is asked to stop.
        goForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (connecting == null) connecting = scope.launch { connect(intent?.getStringExtra(EXTRA_DEMAND)) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        socket?.close(NORMAL_CLOSURE, "relais fermé")
        socket = null
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun connect(demandId: String?) {
        val base = settings.schedulerUrl.first().trimEnd('/')
        if (base.isEmpty()) {
            Logger.w { "Relay: no scheduler, not opening" }
            stopSelf()
            return
        }
        val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val token = portal.bearer()
        val url = "$wsBase${RelayProtocol.SOCKET_PATH}" + (demandId?.let { "?demande=$it" } ?: "")
        val request = Request.Builder().url(url).apply {
            if (token != null) header("Authorization", "Bearer $token")
        }.build()
        socket = client.newWebSocket(request, Listener())
    }

    /** One WebSocket session: text frames are commands, binary frames are flow data (not yet used). */
    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            Logger.i { "Relay: socket open" }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val command = parseCommand(text)
            if (command == null) {
                Logger.w { "Relay: unreadable command dropped" }
                return
            }
            scope.launch { answer(webSocket, command) }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // Flow data: the flows are not in this build; the bytes are dropped, not guessed at.
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
            relay.close("socket fermée par le planificateur")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Logger.w(t) { "Relay: socket failed" }
            relay.close("connexion au planificateur perdue")
        }
    }

    private suspend fun answer(webSocket: WebSocket, command: RelayCommand) {
        val reply = when (command) {
            is RelayCommand.Hello -> replyOk(command.id, JsonPrimitive("ok"))
            is RelayCommand.WifiInfo -> runOrErr(command.id) { commands.wifiInfo() }
            is RelayCommand.WifiScan -> runOrErr(command.id) { commands.wifiScan() }
            is RelayCommand.Ping -> runOrErr(command.id) { commands.ping(command.host, command.count) }
            is RelayCommand.Decouvrir -> runOrErr(command.id) { commands.decouvrir(localAddress()) }
            is RelayCommand.Debit -> runOrErr(command.id) { commands.debit() }
            is RelayCommand.Fermer -> {
                webSocket.send(replyOk(command.id, JsonPrimitive("fermé")))
                relay.close("fermé par le planificateur")
                return
            }
            is RelayCommand.TcpOpen, is RelayCommand.TcpClose,
            is RelayCommand.TcpPause, is RelayCommand.TcpReprise,
            -> replyErr(command.id, "flux non disponibles sur cette version")
            is RelayCommand.Unknown -> replyErr(command.id, "commande inconnue : ${command.cmd}")
        }
        webSocket.send(reply)
    }

    private suspend fun runOrErr(id: String, block: suspend () -> JsonElement): String =
        try {
            replyOk(id, block())
        } catch (e: Exception) {
            Logger.w(e) { "Relay: command failed" }
            replyErr(id, e.message ?: "échec")
        }

    /** The phone's IPv4 on the LAN, for the discovery: the first non-loopback address, or none. */
    private fun localAddress(): ByteArray {
        val address = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
        return address?.address ?: throw IllegalStateException("pas d'adresse locale")
    }

    private fun goForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Relais réseau local", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Réseau local ouvert")
            .setContentText("Un agent peut atteindre le réseau du téléphone")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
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

    companion object {
        const val EXTRA_DEMAND = "demande"
        private const val CHANNEL = "relais_lan"
        private const val NOTIFICATION_ID = 4121
        private const val NORMAL_CLOSURE = 1000
    }
}
