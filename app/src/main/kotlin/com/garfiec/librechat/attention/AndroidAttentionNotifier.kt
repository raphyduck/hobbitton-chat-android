package com.garfiec.librechat.attention

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.MainActivity
import com.garfiec.librechat.R
import com.garfiec.librechat.core.data.engine.AttentionNotifier
import com.garfiec.librechat.core.data.engine.OpenConversation
import com.garfiec.librechat.core.data.engine.PushKind
import com.garfiec.librechat.core.data.engine.PushMessage
import com.garfiec.librechat.core.data.engine.isEngineSessionId

/**
 * Android's half of [AttentionNotifier]: the notification sound, and two notification channels
 * (one for questions, one for finished replies), so the person can tune each in the system settings
 * (a question blocks its turn; a finished reply only waits to be read).
 *
 * Both channels are high importance, which is what makes Android sound and peek the notification;
 * their sound is the device's default notification sound. When the app is on screen and the
 * conversation is the one in front of the person, [AttentionSignals] asks for [chime] instead: the
 * same sound, no banner over the form they are about to fill.
 *
 * Without `POST_NOTIFICATIONS` (Android 13+, refused or not asked yet), posting is skipped in
 * silence: the activity asks for it, and the Settings switch asks again.
 */
class AndroidAttentionNotifier(private val context: Context) : AttentionNotifier, UrgentNotice {

    private val manager = NotificationManagerCompat.from(context)

    /**
     * The notification ids posted for each conversation while this process lives (06/11/2026):
     * the questions' ids name their request, not their session, and only this map knows which
     * question belongs to which conversation. A reply's and a push's ids follow from the session.
     */
    private val posted = mutableMapOf<String, MutableSet<Int>>()

    /** The urgent alerts rung per conversation, by message id, while this process lives (01/01/2027). */
    private val urgentPosted = mutableMapOf<String, MutableSet<String>>()

    /** Whether an urgent alert of [sessionId] is still shown (by the system's own list, not this map). */
    private fun urgentOpenFor(sessionId: String): Boolean {
        val ids = synchronized(urgentPosted) { urgentPosted[sessionId].orEmpty().toSet() }
        return ids.any { urgentShown(it) }
    }

    init {
        createChannels()
    }

    override val inForeground: Boolean
        get() {
            // Asked of the system rather than tracked: this object is built lazily, possibly after
            // the activity started, and a count of started activities would then begin wrong.
            val info = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(info)
            return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        }

    override fun chime() {
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            RingtoneManager.getRingtone(context, uri)?.apply {
                // Notification usage: silenced by the ringer switch and Do Not Disturb, like any
                // notification sound, never by the media volume.
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                play()
            }
        }.onFailure { Logger.w(it) { "Attention: the notification sound could not be played" } }
    }

    override fun showQuestion(conversation: OpenConversation, requestId: String, question: String) {
        // An urgent alert of the same conversation is still on screen: it already tells the person,
        // and the ordinary question would only stack a second notice on it (01/01/2027).
        if (urgentOpenFor(conversation.sessionId)) return
        post(
            id = questionId(requestId),
            channel = CHANNEL_QUESTIONS,
            title = conversation.title?.let { context.getString(R.string.attention_question_in, it) }
                ?: context.getString(R.string.attention_question),
            text = question.ifBlank { context.getString(R.string.attention_question_hint) },
            conversation = conversation,
        )
    }

    override fun showReplyReady(conversation: OpenConversation) {
        post(
            id = replyId(conversation.sessionId),
            channel = CHANNEL_REPLIES,
            title = context.getString(R.string.attention_reply_ready),
            text = conversation.title ?: context.getString(R.string.attention_reply_ready_hint),
            conversation = conversation,
        )
    }

    /**
     * A push of the server (19/10/2026, `PushService`): a decision waiting in a conversation the
     * scheduler opened, or a question asked while the app was closed. A question rings on the
     * questions' channel, a decision on its own.
     */
    fun showPush(message: PushMessage) {
        if (message.kind == PushKind.SSH) {
            // A session SSH waiting on the passkey (11/11/2026): the tap opens the approval page in
            // the browser, where the passkey works; gone after the hour the request lives.
            val link = message.link ?: return
            post(
                id = "p:${message.id}".hashCode(),
                channel = CHANNEL_DECISIONS,
                title = message.title.ifBlank { context.getString(R.string.attention_ssh_waiting) },
                text = message.text,
                conversation = null,
                page = link,
                timeoutMillis = SSH_REQUEST_LIFETIME_MS,
            )
            return
        }
        val conversation = message.sessionId?.let { OpenConversation(it, title = null) }
        post(
            id = message.sessionId?.let(::pushId) ?: "p:${message.id}".hashCode(),
            channel = if (message.kind == PushKind.DECISION) CHANNEL_DECISIONS else CHANNEL_QUESTIONS,
            title = message.title.ifBlank { context.getString(R.string.attention_question) },
            text = message.text,
            conversation = conversation,
        )
    }

    /**
     * An urgent alert (01/01/2027): the same text and tap as [showPush], on the alarm channel.
     * [ringing] posts it with the alarm sound, bounded by a timeout so it stops even if the process
     * dies; not ringing, it is posted silent (its sound already played, or it cannot ring). Returns
     * the notification id, or null when nothing was posted. Its id is the message's: the ringer
     * withdraws and reposts it under the same id.
     */
    override fun showUrgent(message: PushMessage, ringing: Boolean): Int? {
        val sshLink = message.link.takeIf { message.kind == PushKind.SSH }
        val conversation = message.sessionId?.let { OpenConversation(it, title = null) }
        val id = urgentId(message.id)
        if (ringing) {
            // The alarm replaces the ordinary notices of its conversation: the same matter, said once.
            // Other urgent alerts of the conversation stay (01/01/2027): `posted` keeps their ids for
            // dismissConversation, so they are left out of this withdrawal.
            message.sessionId?.let { sessionId ->
                manager.cancel(pushId(sessionId))
                manager.cancel(replyId(sessionId))
                val urgentIds = synchronized(urgentPosted) { urgentPosted[sessionId].orEmpty().map(::urgentId).toSet() }
                synchronized(posted) { posted[sessionId]?.filter { it !in urgentIds }?.forEach(manager::cancel) }
            }
        }
        message.sessionId?.let { sessionId ->
            if (ringing) synchronized(urgentPosted) { urgentPosted.getOrPut(sessionId) { mutableSetOf() } += message.id }
        }
        // The lifetime is decided here, once: the ring's ceiling, or the silent repost's (SSH: the request's hour).
        val lifetime = when {
            ringing -> URGENT_RING_LIMIT_MS
            sshLink != null -> SSH_REQUEST_LIFETIME_MS
            else -> SILENT_LIFETIME_MS
        }
        val posted = post(
            id = id,
            channel = CHANNEL_URGENT,
            title = message.title.ifBlank {
                context.getString(if (sshLink != null) R.string.attention_ssh_waiting else R.string.attention_question)
            },
            text = message.text,
            conversation = conversation,
            page = sshLink,
            timeoutMillis = lifetime,
            category = NotificationCompat.CATEGORY_ALARM,
            ringing = ringing,
        )
        return id.takeIf { posted }
    }

    /** Withdraws an urgent alert's notification, from the ringer or the acknowledgement. */
    override fun cancelUrgent(messageId: String) = manager.cancel(urgentId(messageId))

    /** Whether an urgent alert's notification is still shown: gone is the person's acknowledgement. */
    override fun urgentShown(messageId: String): Boolean {
        val id = urgentId(messageId)
        return runCatching { context.getSystemService(NotificationManager::class.java) }
            .getOrNull()?.activeNotifications.orEmpty().any { it.id == id }
    }

    override fun cancelQuestion(requestId: String) = manager.cancel(questionId(requestId))

    override fun cancelReplyReady(sessionId: String) = manager.cancel(replyId(sessionId))

    override fun dismissConversation(sessionId: String) {
        val ids = synchronized(posted) { posted.remove(sessionId).orEmpty() }
        // The ids that follow from the session go whatever this process remembers: a push posted
        // before the app restarted is withdrawn too.
        (ids + replyId(sessionId) + pushId(sessionId)).forEach(manager::cancel)
    }

    override fun dismissRead(read: Collection<String>) {
        val notified = synchronized(posted) { posted.keys.toSet() }
        read.filter { it in notified }.forEach(::dismissConversation)
    }

    private fun post(
        id: Int,
        channel: String,
        title: String,
        text: String,
        conversation: OpenConversation?,
        page: String? = null,
        timeoutMillis: Long? = null,
        category: String = NotificationCompat.CATEGORY_MESSAGE,
        ringing: Boolean = true,
    ): Boolean {
        if (!canPost()) return false
        // On a locked phone, only that something waits (26/10/2026): a question quotes the mail or
        // the amount it is about, and Android's default shows a notification's whole text there.
        val public = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(context.getString(publicTitleOf(channel)))
            .setCategory(category)
            .build()
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(category)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
            .setContentIntent(page?.let { pageIntent(id, it) } ?: openIntent(id, conversation))
            .apply {
                // One timeout for every channel, set by the caller. An urgent silent repost is silent.
                timeoutMillis?.let { setTimeoutAfter(it) }
                if (channel == CHANNEL_URGENT && !ringing) setSilent(true)
            }
            .build()
            .apply {
                // The channel's alarm sound repeats until the notification is dismissed: that is the
                // ringing. A silent repost carries no sound of its own.
                if (channel == CHANNEL_URGENT && ringing) flags = flags or Notification.FLAG_INSISTENT
            }
        return try {
            manager.notify(id, notification)
            conversation?.let { synchronized(posted) { posted.getOrPut(it.sessionId) { mutableSetOf() } += id } }
            true
        } catch (e: SecurityException) {
            // Revoked between the check and the post.
            Logger.w(e) { "Attention: notification permission withdrawn" }
            false
        }
    }

    /** The alarm tone, or the default sound when the device has none. */
    private fun alarmUri(): Uri? =
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    private fun canPost(): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Back to the app, on the conversation: `MainActivity` hands the extras to the shell. */
    private fun openIntent(id: Int, conversation: OpenConversation?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (conversation != null) {
            intent.putExtra(EXTRA_SESSION_ID, conversation.sessionId)
                .putExtra(EXTRA_TITLE, conversation.title)
        }
        return PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** A web page, in the browser: the SSH approval's, whose passkey only the browser holds. */
    private fun pageIntent(id: Int, page: String): PendingIntent = PendingIntent.getActivity(
        context,
        id,
        Intent(Intent.ACTION_VIEW, Uri.parse(page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannel(
            NotificationChannel(
                CHANNEL_QUESTIONS,
                context.getString(R.string.attention_channel_questions),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.attention_channel_questions_hint) },
        )
        system.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REPLIES,
                context.getString(R.string.attention_channel_replies),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.attention_channel_replies_hint) },
        )
        system.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DECISIONS,
                context.getString(R.string.attention_channel_decisions),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.attention_channel_decisions_hint) },
        )
        system.createNotificationChannel(
            NotificationChannel(
                CHANNEL_URGENT,
                context.getString(R.string.attention_channel_urgent),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.attention_channel_urgent_hint)
                enableVibration(true)
                // The alarm usage: the ringer's volume for alarms, not the notification's, and not
                // silenced by the ringer switch. Do Not Disturb is left to the person (no bypass).
                setSound(
                    alarmUri(),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            },
        )
    }

    // One notification per question, one per conversation's reply: a second reply replaces the
    // first rather than stacking « ready » twice for the same chat.
    private fun questionId(requestId: String) = "q:$requestId".hashCode()

    private fun replyId(sessionId: String) = "r:$sessionId".hashCode()

    private fun pushId(sessionId: String) = "p:$sessionId".hashCode()

    private fun urgentId(messageId: String) = "u:$messageId".hashCode()

    /** What the lock screen may say of a notification on [channel]: that something waits, no more. */
    private fun publicTitleOf(channel: String): Int = when (channel) {
        CHANNEL_REPLIES -> R.string.attention_reply_ready
        CHANNEL_DECISIONS -> R.string.attention_decision_waiting
        else -> R.string.attention_question
    }

    companion object {
        const val EXTRA_SESSION_ID = "at.hobbitton.chat.extra.SESSION_ID"
        const val EXTRA_TITLE = "at.hobbitton.chat.extra.TITLE"

        /** A title an intent may carry: a notification's, never a page. */
        private const val MAX_TITLE_LENGTH = 120

        private const val CHANNEL_QUESTIONS = "butler_questions"
        private const val CHANNEL_REPLIES = "butler_replies"
        private const val CHANNEL_DECISIONS = "butler_decisions"

        /**
         * The alarm channel (01/01/2027). Its id is versioned: a channel's sound is fixed at its
         * creation, so a change of sound needs a new id.
         */
        const val CHANNEL_URGENT = "butler_urgent_v1"

        /** The longest the alarm sound of one ring plays, whatever the ringer does: 70 s. */
        const val URGENT_RING_LIMIT_MS = 70_000L

        /** How long the SSH connector keeps a request waiting: its notification goes with it. */
        private const val SSH_REQUEST_LIFETIME_MS = 60 * 60_000L

        /** How long a silent urgent repost stays until the person handles it (01/01/2027). */
        private const val SILENT_LIFETIME_MS = 24 * 60 * 60_000L

        /**
         * The conversation a notification's intent names, or null for any other intent. The
         * activity is exported, so any app can send these extras (26/10/2026): only an engine
         * session id is taken, the same rule as the push link's, and a title is cut short.
         */
        fun conversationOf(intent: Intent?): OpenConversation? {
            val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID)?.trim()?.takeIf(::isEngineSessionId) ?: return null
            return OpenConversation(
                sessionId = sessionId,
                title = intent.getStringExtra(EXTRA_TITLE)?.take(MAX_TITLE_LENGTH),
            )
        }
    }
}
