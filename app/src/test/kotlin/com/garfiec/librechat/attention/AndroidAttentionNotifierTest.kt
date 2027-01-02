package com.garfiec.librechat.attention

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import androidx.core.content.getSystemService
import com.garfiec.librechat.core.data.engine.OpenConversation
import com.garfiec.librechat.core.data.engine.PushKind
import com.garfiec.librechat.core.data.engine.PushMessage
import com.google.common.truth.Truth.assertThat
import android.Manifest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What the urgent alert posts on the phone (01/01/2027): its channel, its ring, and what it takes
 * away from the ordinary notices of its conversation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AndroidAttentionNotifierTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService<NotificationManager>()!!
    private val notifier = AndroidAttentionNotifier(context)

    /** A phone that lets the app post: the permission granted, notifications on. Without it nothing is posted. */
    @Before
    fun allowNotifications() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
    }

    private fun urgent(id: String, session: String? = "ses_1") = PushMessage(
        id = id, title = "Alerte", text = "Texte", sessionId = session,
        kind = PushKind.QUESTION, urgent = true,
    )

    @Test
    fun theUrgentChannelIsHighAndUsesTheAlarmStream() {
        notifier.chime()
        val channel: NotificationChannel = manager.getNotificationChannel(AndroidAttentionNotifier.CHANNEL_URGENT)!!

        assertThat(channel.importance).isEqualTo(NotificationManager.IMPORTANCE_HIGH)
        assertThat(channel.sound).isNotNull()
        val attributes: AudioAttributes = channel.audioAttributes
        assertThat(attributes.usage).isEqualTo(AudioAttributes.USAGE_ALARM)
    }

    @Test
    fun aRingingAlertIsInsistentAndTimesOutAtSeventySeconds() {
        val id = notifier.showUrgent(urgent("m1"), ringing = true)!!

        val notice: Notification = shadowOf(manager).getNotification(id)
        assertThat(notice.flags and Notification.FLAG_INSISTENT).isNotEqualTo(0)
        assertThat(notice.timeoutAfter).isEqualTo(AndroidAttentionNotifier.URGENT_RING_LIMIT_MS)
    }

    @Test
    fun aSilentRepostIsNotInsistentAndLivesADayOutsideSsh() {
        val id = notifier.showUrgent(urgent("m2"), ringing = false)!!

        val notice = shadowOf(manager).getNotification(id)
        assertThat(notice.flags and Notification.FLAG_INSISTENT).isEqualTo(0)
        assertThat(notice.timeoutAfter).isEqualTo(24 * 60 * 60_000L)
    }

    @Test
    fun aSilentSshRepostLivesAnHour() {
        val ssh = urgent("m3").copy(kind = PushKind.SSH, link = "https://example.invalid/approve")
        val id = notifier.showUrgent(ssh, ringing = false)!!

        assertThat(shadowOf(manager).getNotification(id).timeoutAfter).isEqualTo(60 * 60_000L)
    }

    /** The ring takes over the ordinary notice of its conversation: the same matter, said once. */
    @Test
    fun aRingWithdrawsTheOrdinaryNoticeOfItsConversation() {
        val conversation = OpenConversation("ses_1", "Relevés")
        notifier.showQuestion(conversation, requestId = "que_1", question = "Quel compte ?")
        assertThat(shadowOf(manager).allNotifications).hasSize(1)

        notifier.showUrgent(urgent("ring"), ringing = true)

        // Only the alert remains: the question of the same conversation was withdrawn.
        val remaining = shadowOf(manager).allNotifications
        assertThat(remaining).hasSize(1)
        assertThat(remaining.single().flags and Notification.FLAG_INSISTENT).isNotEqualTo(0)
    }

    /** While an alert is on the screen, a question in its conversation must not post over it. */
    @Test
    fun aQuestionPostsNothingWhileAnAlertOfTheConversationIsShown() {
        val conversation = OpenConversation("ses_1", "Relevés")
        notifier.showUrgent(urgent("shown"), ringing = true)
        val before = shadowOf(manager).allNotifications.size

        notifier.showQuestion(conversation, requestId = "que_2", question = "Quel compte ?")

        assertThat(shadowOf(manager).allNotifications.size).isEqualTo(before)
    }

    @Test
    fun cancellingAnAlertTwiceOrAnUnknownIdLeavesTheOtherShown() {
        notifier.showUrgent(urgent("a"), ringing = false)
        notifier.showUrgent(urgent("b"), ringing = false)
        notifier.cancelUrgent("a")
        notifier.cancelUrgent("a")
        notifier.cancelUrgent("inconnu")

        assertThat(notifier.urgentShown("a")).isFalse()
        assertThat(notifier.urgentShown("b")).isTrue()
    }
}
