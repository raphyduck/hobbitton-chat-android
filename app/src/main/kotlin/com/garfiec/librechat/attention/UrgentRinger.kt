package com.garfiec.librechat.attention

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.engine.PushMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the ringer needs of the notifier (01/01/2027): posting an urgent alert, and whether it is still
 * shown. An interface so the rhythm is testable without Android; [AndroidAttentionNotifier] implements it.
 */
interface UrgentNotice {
    fun showUrgent(message: PushMessage, ringing: Boolean): Int?
    fun urgentShown(messageId: String): Boolean
}

/**
 * Rings an urgent alert (01/01/2027): the alarm sound for [AndroidAttentionNotifier.URGENT_RING_LIMIT_MS],
 * then the notification is reposted silent so it stays on screen until the person taps it. If it is
 * still shown two minutes after its first ring, it rings once more, silent-first, and then stops.
 *
 * Reposting checks the system's active notifications first: a notification the person already
 * dismissed or tapped is not shown again. A wake lock keeps the CPU awake for the ring, bounded at
 * [WAKE_LIMIT_MS] and released in a `finally`, so a ring never holds the phone awake for long.
 */
class UrgentRinger(
    private val notifier: UrgentNotice,
    private val scope: CoroutineScope,
    private val keepAwake: () -> Unit = {},
    private val release: () -> Unit = {},
) {

    /** Starts the ring for [message]; returns false if the alert could not be posted at all. */
    fun ring(message: PushMessage): Boolean {
        notifier.showUrgent(message, ringing = true) ?: return false
        scope.launch { followUp(message) }
        return true
    }

    private suspend fun followUp(message: PushMessage) {
        keepAwake()
        try {
            delay(AndroidAttentionNotifier.URGENT_RING_LIMIT_MS)
            if (!notifier.urgentShown(message.id)) return
            notifier.showUrgent(message, ringing = false)
            delay(SECOND_RING_AT_MS - AndroidAttentionNotifier.URGENT_RING_LIMIT_MS)
            // Not reposted if the person acknowledged it in the meantime (dismissed or tapped).
            if (!notifier.urgentShown(message.id)) return
            notifier.showUrgent(message, ringing = true)
            delay(AndroidAttentionNotifier.URGENT_RING_LIMIT_MS)
            if (!notifier.urgentShown(message.id)) return
            notifier.showUrgent(message, ringing = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "Urgent: the ring could not finish" }
        } finally {
            release()
        }
    }

    companion object {
        /** The second ring starts two minutes after the first. */
        private const val SECOND_RING_AT_MS = 2 * 60_000L

    }
}
