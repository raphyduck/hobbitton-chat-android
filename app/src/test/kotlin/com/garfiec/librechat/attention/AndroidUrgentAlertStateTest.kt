package com.garfiec.librechat.attention

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.core.content.getSystemService
import com.garfiec.librechat.shared.engine.UrgentAlertProblem
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What the urgent-alert screen reads of the phone (01/01/2027): each reason an alert cannot ring is
 * named, and the link opens the system screen that fixes it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AndroidUrgentAlertStateTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService<NotificationManager>()!!
    private val audio = context.getSystemService<AudioManager>()!!
    private var filter = NotificationManager.INTERRUPTION_FILTER_ALL
    private val state = AndroidUrgentAlertState(
        context,
        UrgentRinger(
            notifier = AndroidAttentionNotifier(context),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        ),
        interruptionFilter = { filter },
    )

    /** A phone that could ring: notifications allowed, the channel made, the alarm volume up. */
    @Before
    fun aPhoneThatCanRing() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        AndroidAttentionNotifier(context).chime()
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
    }

    @Test
    fun aPhoneThatCanRingHasNoProblem() {
        assertThat(state.problems()).doesNotContain(UrgentAlertProblem.VOLUME)
        assertThat(state.problems()).doesNotContain(UrgentAlertProblem.DND)
        assertThat(state.problems()).doesNotContain(UrgentAlertProblem.NOTIFICATIONS)
    }

    /** An alarm at zero is silent: the person must be told, since the alert would show but not ring. */
    @Test
    fun anAlarmVolumeAtZeroIsReported() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)

        assertThat(state.problems()).contains(UrgentAlertProblem.VOLUME)
    }

    /** Total silence hides the alert from the ring: it is reported as Do Not Disturb. */
    @Test
    fun totalSilenceIsReportedAsDoNotDisturb() {
        filter = NotificationManager.INTERRUPTION_FILTER_NONE

        assertThat(state.problems()).contains(UrgentAlertProblem.DND)
    }

    /** The real reading, no seam: the phone's own filter is set through the system manager. */
    @Test
    fun theSystemsTotalSilenceIsReportedAsDoNotDisturb() {
        val unseamed = AndroidUrgentAlertState(
            context,
            UrgentRinger(
                notifier = AndroidAttentionNotifier(context),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
        )
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)

        assertThat(unseamed.problems()).contains(UrgentAlertProblem.DND)
    }

    /** Alarms only still rings the urgent alert: it is not reported as Do Not Disturb. */
    @Test
    fun alarmsOnlyIsNotReportedAsDoNotDisturb() {
        filter = NotificationManager.INTERRUPTION_FILTER_ALARMS

        assertThat(state.problems()).doesNotContain(UrgentAlertProblem.DND)
    }

    /** The DND line opens the system's priority-mode screen, where the person fixes it. */
    @Test
    fun theDoNotDisturbLinkOpensThePriorityModeScreen() {
        state.openSettings(UrgentAlertProblem.DND)

        val started: Intent = shadowOf(context).nextStartedActivity
        assertThat(started.action).isEqualTo(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)
    }

    @Test
    fun theBatteryLinkOpensTheAppsOwnScreen() {
        state.openSettings(UrgentAlertProblem.BATTERY)

        val started: Intent = shadowOf(context).nextStartedActivity
        assertThat(started.action).isEqualTo(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        assertThat(started.data.toString()).isEqualTo("package:${context.packageName}")
        // The exemption request itself needs a permission the manifest does not declare.
        assertThat(started.action).isNotEqualTo(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
    }
}
