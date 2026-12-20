package com.garfiec.librechat.relais

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.MainActivity
import com.garfiec.librechat.core.common.di.AppThreads
import com.garfiec.librechat.core.data.engine.EngineSettingsStore
import com.garfiec.librechat.core.data.portal.PortalSession
import com.garfiec.librechat.core.data.relais.ControlDemand
import com.garfiec.librechat.core.data.relais.RelayDemand
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.shared.engine.relais.LocalRelayState
import com.garfiec.librechat.shared.engine.relais.PendingDemand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.max

/**
 * The demands of the relay as the person sees them (09/12/2026): a notification with Accepter and
 * Refuser, the refusal sent back to the scheduler. A demand opens the relay when the person answers
 * Accepter, or by itself on a trusted Wi-Fi (spec §1, 09/12/2026); otherwise the notification alone
 * opens nothing.
 */
object RelaisDemandes {

    private const val CHANNEL = "relais_lan_demande"
    private const val CONTROL_CHANNEL = "telephone_controle_demande"
    internal const val NOTIFICATION_ID = 4120

    /** The screen-control demand's notification (its own id, next to the network demand's 4120). */
    internal const val CONTROL_NOTIFICATION_ID = 4122
    const val ACTION_CONTROL_ALLOW = "com.garfiec.librechat.relais.CONTROL_ALLOW"
    const val ACTION_CONTROL_REFUSE = "com.garfiec.librechat.relais.CONTROL_REFUSE"
    const val ACTION_CONTROL = "com.garfiec.librechat.relais.CONTROL"

    const val ACTION_ALLOW = "com.garfiec.librechat.relais.ALLOW"
    const val ACTION_REFUSE = "com.garfiec.librechat.relais.REFUSE"

    /** The demand's id on the button's intent: the same key the service reads (RelaisService.EXTRA_DEMAND). */
    const val EXTRA_ID = RelaisService.EXTRA_DEMAND
    const val EXTRA_MINUTES = "minutes"

    /** The notification's body opens the Réseau local screen; the intent carries no id (14/12/2026). */
    const val EXTRA_OPEN_RELAY = "at.hobbitton.chat.extra.RELAIS_LAN"
    private const val REQUEST_OPEN = 3

    /** Délai laissé à l'ouverture automatique avant de vérifier son résultat (repli sur la notification). */
    private const val AUTO_OPEN_CHECK_MS = 1_500L

    /**
     * Entry point for a demand from the push (spec §1, 09/12/2026). On a trusted Wi-Fi the relay
     * opens by itself, without a tap; otherwise (or if that opening did not happen) the demand is
     * shown with its two buttons as before. [expiresAtMs] is the demand's own deadline (epoch ms).
     *
     * Opening from the background can fail: Android refuses a foreground-service start from the
     * background in some states (FGS restrictions). [AndroidLocalRelay.open] then closes the relay,
     * and the check after 1.5 s sees a state that is not Open, so the notification is shown instead.
     * A success leaves the relay Open and shows nothing.
     */
    fun onDemand(
        context: Context,
        relay: AndroidLocalRelay,
        demand: RelayDemand,
        expiresAtMs: Long,
        scope: CoroutineScope,
    ) {
        scope.launch {
            if (relay.isOnTrustedWifi()) {
                relay.answer(demand.id, demand.minutes, true)
                delay(AUTO_OPEN_CHECK_MS)
                if (relay.state.value !is LocalRelayState.Open) show(context, relay, demand, expiresAtMs)
            } else {
                show(context, relay, demand, expiresAtMs)
            }
        }
    }

    /**
     * Holds the demand in the relay (it shows on the Réseau local screen, without opening anything),
     * then shows it with its two buttons. Silent on the notification when they are refused.
     */
    private fun show(context: Context, relay: AndroidLocalRelay, demand: RelayDemand, expiresAtMs: Long) {
        // Une demande déjà échue n'est ni tenue ni affichée.
        if (expiresAtMs <= System.currentTimeMillis()) {
            Logger.w { "Relay: demand expired before it was shown" }
            return
        }
        relay.offer(PendingDemand(demand.id, demand.motif, demand.minutes, demand.demandeur), expiresAtMs)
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
            .setContentTitle("Relais réseau local")
            .setContentText("Eva demande l'accès à ton réseau local : ${demand.motif}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Eva demande l'accès à ton réseau local : ${demand.motif}"))
            .setSubText("${demand.demandeur} · ${demand.minutes} min")
            .setAutoCancel(true)
            .setContentIntent(openIntent(context))
            .setTimeoutAfter(max(expiresAtMs - System.currentTimeMillis(), 1L))
            .addAction(0, "Accepter", action(context, ACTION_ALLOW, demand, 1))
            .addAction(0, "Refuser", action(context, ACTION_REFUSE, demand, 2))
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    /** The body's tap opens the app on the Réseau local screen. Explicit, no id: the activity is exported. */
    private fun openIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN,
        Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_OPEN_RELAY, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The button's intent goes to [RelaisService] (foreground start), which answers it. Not exported. */
    private fun action(context: Context, name: String, demand: RelayDemand, request: Int): PendingIntent =
        PendingIntent.getForegroundService(
            context,
            request,
            Intent(context, RelaisService::class.java)
                .setAction(name)
                .putExtra(EXTRA_ID, demand.id)
                .putExtra(EXTRA_MINUTES, demand.minutes),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /**
     * A screen-control demand (protocol 2, contrat « Notification »). It is never opened by itself,
     * not even on a trusted Wi-Fi: the person accepts it from the notification or the screen. It
     * is held for the Réseau local screen and shown with Accepter and Refuser, on its own channel.
     */
    fun onControlDemand(
        context: Context,
        relay: AndroidLocalRelay,
        demand: ControlDemand,
        expiresAtMs: Long,
    ) {
        if (expiresAtMs <= System.currentTimeMillis()) {
            Logger.w { "Relay: control demand expired before it was shown" }
            return
        }
        relay.offerControl(PendingDemand(demand.id, demand.motif, demand.minutes, demand.demandeur), expiresAtMs)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Logger.w { "Relay: control demand not shown, notifications refused" }
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CONTROL_CHANNEL, "Contrôle du téléphone", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val text = "Eva demande à prendre la main sur ton téléphone : ${demand.motif}"
        val notification = NotificationCompat.Builder(context, CONTROL_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Contrôle du téléphone")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText("${demand.demandeur} · ${demand.minutes} min")
            .setAutoCancel(true)
            .setContentIntent(openIntent(context))
            .setTimeoutAfter(max(expiresAtMs - System.currentTimeMillis(), 1L))
            .addAction(0, "Accepter", controlAction(context, ACTION_CONTROL_ALLOW, demand, 5))
            .addAction(0, "Refuser", controlAction(context, ACTION_CONTROL_REFUSE, demand, 6))
            .build()
        manager.notify(CONTROL_NOTIFICATION_ID, notification)
    }

    /** The control buttons' intent goes to [RelaisService] (foreground start). Not exported. */
    private fun controlAction(context: Context, name: String, demand: ControlDemand, request: Int): PendingIntent =
        PendingIntent.getForegroundService(
            context,
            request,
            Intent(context, RelaisService::class.java)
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
 * The scheduler's side of a refusal: `POST <agent>/relais/demande/{id}/refus`, with the portal's
 * bearer (contrat `docs/relais-lan.md`, 204 ou 404). The address and the token come from Koin; the
 * token is never logged. Redirections not followed (B9): the bearer must not leave the agent.
 */
class RelaisRefusal(
    private val settings: EngineSettingsStore,
    private val portal: PortalSession,
) {
    private val scope = CoroutineScope(SupervisorJob() + AppThreads.io)

    fun send(id: String) {
        scope.launch {
            runCatching {
                val base = settings.baseUrl.first().trimEnd('/')
                if (base.isEmpty()) error("pas d'adresse d'agent configurée")
                val path = RelayProtocol.REFUS_PATH_FORMAT.format(URLEncoder.encode(id, "UTF-8"))
                val connection = URL("$base$path").openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.requestMethod = "POST"
                    connection.setRequestProperty("Content-Length", "0")
                    portal.bearer()?.let { connection.setRequestProperty(RelayProtocol.AUTH_HEADER, "Bearer $it") }
                    Logger.i { "Relay: refusal sent (${connection.responseCode})" }
                } finally {
                    connection.disconnect()
                }
            }.onFailure { Logger.w { "Relay: refusal not sent (${it::class.simpleName})" } }
        }
    }
}
