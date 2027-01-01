package com.garfiec.librechat.attention

import android.content.Context
import android.os.PowerManager
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.engine.PushMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    private val context: Context,
    private val notifier: AndroidAttentionNotifier,
    private val scope: CoroutineScope,
) {

    /** Starts the ring for [message]; returns false if the alert could not be posted at all. */
    fun ring(message: PushMessage): Boolean {
        val id = notifier.showUrgent(message, ringing = true) ?: return false
        scope.launch { followUp(message, id) }
        return true
    }

    private suspend fun followUp(message: PushMessage, id: Int) {
        val power = context.getSystemService(PowerManager::class.java)
        val lock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG)?.apply {
            acquire(WAKE_LIMIT_MS)
        }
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
        } catch (e: Exception) {
            Logger.w(e) { "Urgent: the ring could not finish" }
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
    }

    companion object {
        private const val WAKE_TAG = "butler:urgent-ring"

        /** The second ring starts two minutes after the first. */
        private const val SECOND_RING_AT_MS = 2 * 60_000L

        /** Longer than the two rings and their pauses: the lock is released in `finally` anyway. */
        private const val WAKE_LIMIT_MS = 4 * 60_000L
    }
}
