package com.garfiec.librechat.attention

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.garfiec.librechat.shared.engine.UrgentAlertProblem
import com.garfiec.librechat.shared.engine.UrgentAlertState

/**
 * Android's half of [UrgentAlertState] (01/01/2027): reads each reason an urgent alert cannot ring,
 * opens the system screen that fixes it, and rings the test through the same ringer as a real alert.
 */
class AndroidUrgentAlertState(
    private val context: Context,
    private val ringer: UrgentRinger,
    // The seam for the tests: Robolectric guards the real setter, so a test pins the filter here.
    private val interruptionFilter: () -> Int = {
        context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
            ?: NotificationManager.INTERRUPTION_FILTER_ALL
    },
) : UrgentAlertState {

    override fun problems(): List<UrgentAlertProblem> = buildList {
        if (!notificationsAllowed()) add(UrgentAlertProblem.NOTIFICATIONS)
        if (!channelRings()) add(UrgentAlertProblem.CHANNEL)
        if (alarmVolumeIsZero()) add(UrgentAlertProblem.VOLUME)
        if (doNotDisturb()) add(UrgentAlertProblem.DND)
        if (!batteryExempt()) add(UrgentAlertProblem.BATTERY)
    }

    override fun openSettings(problem: UrgentAlertProblem) {
        val intent = when (problem) {
            UrgentAlertProblem.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            UrgentAlertProblem.CHANNEL -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, AndroidAttentionNotifier.CHANNEL_URGENT)
            UrgentAlertProblem.VOLUME -> Intent(Settings.ACTION_SOUND_SETTINGS)
            UrgentAlertProblem.DND -> Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)
            // The app's own screen: the battery setting lives there. Asking for the exemption directly
            // needs a permission the manifest does not declare, so the link would do nothing.
            UrgentAlertProblem.BATTERY -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${context.packageName}"))
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun testRing(): Boolean = ringer.test()

    private fun notificationsAllowed(): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** The channel rings when it exists at high importance with a sound. Absent counts as not ringing. */
    private fun channelRings(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val channel = context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(AndroidAttentionNotifier.CHANNEL_URGENT) ?: return false
        return channel.importance >= NotificationManager.IMPORTANCE_HIGH && channel.sound != null
    }

    private fun alarmVolumeIsZero(): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        return audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0
    }

    private fun doNotDisturb(): Boolean {
        return interruptionFilter() == NotificationManager.INTERRUPTION_FILTER_NONE
    }

    private fun batteryExempt(): Boolean {
        val power = context.getSystemService(PowerManager::class.java) ?: return true
        return power.isIgnoringBatteryOptimizations(context.packageName)
    }
}
