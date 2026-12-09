package com.garfiec.librechat.relais

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.engine.EngineSettingsStore
import com.garfiec.librechat.core.data.portal.PortalSession
import com.garfiec.librechat.core.data.relais.RelayDemand
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.shared.engine.relais.PendingDemand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.net.HttpURLConnection
import java.net.URL

/**
 * The demands of the relay as the person sees them (09/12/2026): a notification with Autoriser and
 * Refuser, the refusal sent back to the scheduler. A demand opens the relay only when the person
 * answers Autoriser: the notification alone never opens anything.
 */
object RelaisDemandes {

    private const val CHANNEL = "relais_lan"
    private const val NOTIFICATION_ID = 4120
    const val ACTION_ALLOW = "com.garfiec.librechat.relais.ALLOW"
    const val ACTION_REFUSE = "com.garfiec.librechat.relais.REFUSE"
    const val EXTRA_ID = "demande"
    const val EXTRA_MINUTES = "minutes"

    /**
     * Holds the demand in the relay (it shows on the Réseau local screen, without opening anything),
     * then shows it with its two buttons. Silent on the notification when they are refused.
     */
    fun show(context: Context, relay: AndroidLocalRelay, demand: RelayDemand) {
        relay.offer(PendingDemand(demand.id, demand.motif, demand.minutes, demand.demandeur))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Logger.w { "Relay: demand not shown, notifications refused" }
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Relais réseau local", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("${demand.demandeur} demande le réseau local")
            .setContentText("${demand.motif} · ${demand.minutes} min")
            .setAutoCancel(true)
            .addAction(0, "Autoriser", action(context, ACTION_ALLOW, demand, 1))
            .addAction(0, "Refuser", action(context, ACTION_REFUSE, demand, 2))
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun action(context: Context, name: String, demand: RelayDemand, request: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, RelaisActionReceiver::class.java)
                .setAction(name)
                .putExtra(EXTRA_ID, demand.id)
                .putExtra(EXTRA_MINUTES, demand.minutes),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Sends the refusal to the scheduler (A2). Refusing never opens the relay. */
    fun sendRefusal(refusal: RelaisRefusal, id: String) {
        refusal.send(id)
    }
}

/**
 * The scheduler's side of a refusal (A2): `POST <scheduler>/relais/refus` `{id}`, with the portal's
 * bearer. The address and the token come from Koin; the token is never logged.
 */
class RelaisRefusal(
    private val settings: EngineSettingsStore,
    private val portal: PortalSession,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun send(id: String) {
        scope.launch {
            runCatching {
                val base = settings.schedulerUrl.first().trimEnd('/')
                if (base.isEmpty()) error("pas de planificateur configuré")
                val connection = URL("$base${RelayProtocol.REFUSAL_PATH}").openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    portal.bearer()?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
                    connection.outputStream.use { it.write("""{"id":"$id"}""".toByteArray()) }
                    Logger.i { "Relay: refusal sent (${connection.responseCode})" }
                } finally {
                    connection.disconnect()
                }
            }.onFailure { Logger.w(it) { "Relay: refusal not sent" } }
        }
    }
}

/** The Autoriser and Refuser buttons (not exported). Refuser never opens anything. */
@Suppress("KoinComponent") // le manifeste instancie le receiver sans paramètre : Koin lui donne ses dépendances
class RelaisActionReceiver : BroadcastReceiver(), KoinComponent {

    @Suppress("koin-rules") // le manifeste instancie le receiver : il lit ses dépendances à la réception
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(RelaisDemandes.EXTRA_ID) ?: return
        val minutes = intent.getIntExtra(RelaisDemandes.EXTRA_MINUTES, RelayProtocol.DEFAULT_GRANT)
        when (intent.action) {
            // Autoriser opens for the duration the demand asked, through the relay's one path.
            RelaisDemandes.ACTION_ALLOW -> get<AndroidLocalRelay>().allow(minutes)
            RelaisDemandes.ACTION_REFUSE -> get<RelaisRefusal>().send(id)
        }
    }
}
