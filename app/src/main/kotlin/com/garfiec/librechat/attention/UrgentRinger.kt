package com.garfiec.librechat.attention

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.engine.PushKind
import com.garfiec.librechat.core.data.engine.PushMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * What the ringer needs of the notifier (01/01/2027): posting an urgent alert, withdrawing it, and
 * whether it is still shown. An interface so the rhythm is testable without Android;
 * [AndroidAttentionNotifier] implements it.
 */
interface UrgentNotice {
    fun showUrgent(message: PushMessage, ringing: Boolean): Int?
    fun cancelUrgent(messageId: String)
    fun urgentShown(messageId: String): Boolean
}

/**
 * Rings an urgent alert (01/01/2027). Each ring lasts [RING_MS] (60 s), or less when the alert
 * expires first; then the notification is withdrawn and reposted silent, so the alarm stops well
 * before Android's own limit ([AndroidAttentionNotifier.URGENT_RING_LIMIT_MS], 70 s, which stays as a
 * safety net should the process die). Two minutes after the first ring, if the person has not
 * acknowledged it (dismissed or tapped), it rings once more, then stops.
 *
 * Every repost checks the notification is still shown first: a notice the person already handled is
 * not shown again. Withdrawal always comes before a repost, so a ring never stacks on the previous
 * one. Each alert id has one follow-up job; a new ring for the same id cancels the previous one.
 * A wake lock ([keepAwake]) covers each ring and is released when its job ends, cancelled or not.
 */
class UrgentRinger(
    private val notifier: UrgentNotice,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val keepAwake: () -> (() -> Unit) = { {} },
) {
    private val rings = mutableMapOf<String, Job>()

    /** Starts the ring for [message]; returns false if the alert could not be posted at all. */
    fun ring(message: PushMessage): Boolean {
        val release = keepAwake()
        if (notifier.showUrgent(message, ringing = true) == null) {
            release()
            return false
        }
        launchFollowUp(message.id, release) { followUp(message) }
        return true
    }

    /**
     * The ring checked from Settings (01/01/2027): a fixed id, rung for [TEST_RING_MS] and then
     * withdrawn. It is not reposted and does not ring again, so a test never outlives its 10 s.
     */
    fun test(): Boolean {
        val release = keepAwake()
        if (notifier.showUrgent(testMessage(), ringing = true) == null) {
            release()
            return false
        }
        launchFollowUp(TEST_ID, release) {
            delay(TEST_RING_MS)
            notifier.cancelUrgent(TEST_ID)
        }
        return true
    }

    /**
     * Withdraws an urgent alert the sender has closed (kit PR #732, tag `annule-<id>`): its ring stops
     * and its notification goes, whether it is ringing, silent, or its follow-up already ended. The
     * notification is withdrawn even without a job (a silent alert, or a process restarted since).
     * An unknown id is harmless. Never acknowledged, never remembered as rung.
     */
    fun withdraw(messageId: String) {
        synchronized(rings) {
            rings.remove(messageId)?.cancel()
            notifier.cancelUrgent(messageId)
        }
    }

    private fun launchFollowUp(id: String, release: () -> Unit, body: suspend () -> Unit) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                body()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Urgent: the ring could not finish" }
            }
        }
        job.invokeOnCompletion {
            release()
            synchronized(rings) { if (rings[id] === job) rings.remove(id) }
        }
        synchronized(rings) {
            rings.put(id, job)?.cancel()
        }
        job.start()
    }

    private suspend fun followUp(message: PushMessage) {
        val self = coroutineContext.job
        val origin = now()
        for (ring in 0 until RINGS) {
            if (ring > 0) {
                // The second ring starts at SECOND_RING_AT_MS from the first; a pause in between.
                delay(origin + ring * SECOND_RING_AT_MS - now())
                if (!notifier.urgentShown(message.id) || expired(message)) return
                if (!repost(message, self, ringing = true)) return
            }
            delay(ringLength(message))
            if (!notifier.urgentShown(message.id)) return
            if (!repost(message, self, ringing = false)) return
        }
    }

    /** How long this ring may sound: [RING_MS], less when the alert expires before the end. */
    private fun ringLength(message: PushMessage): Long {
        val expires = message.expiresAtMs ?: return RING_MS
        return (expires - now()).coerceIn(0L, RING_MS)
    }

    private fun expired(message: PushMessage): Boolean = message.expiresAtMs?.let { now() >= it } ?: false

    /**
     * Withdraws the notification, then posts it again: the sound only restarts on a fresh post. Under
     * the same lock as [withdraw], and only while [self] is still this alert's follow-up: a withdrawal
     * that lands after the notice was checked is not undone by a repost. Returns false when it did not repost.
     */
    private fun repost(message: PushMessage, self: Job, ringing: Boolean): Boolean = synchronized(rings) {
        if (rings[message.id] !== self) return false
        notifier.cancelUrgent(message.id)
        notifier.showUrgent(message, ringing)
        true
    }

    private fun testMessage() = PushMessage(
        id = TEST_ID, title = "", text = "", sessionId = null, kind = PushKind.QUESTION, urgent = true,
    )

    companion object {
        /** One ring: the alarm sounds at most this long, then the notification goes silent. */
        const val RING_MS = 60_000L

        /** The second ring starts two minutes after the first. */
        const val SECOND_RING_AT_MS = 2 * 60_000L

        /** The test ring sounds 10 s, then is withdrawn. */
        const val TEST_RING_MS = 10_000L

        /** The id of the test alert: one at a time, so a second test replaces the first. */
        const val TEST_ID = "urgent-test"

        /** A ring in two parts: the first, and the second after the pause. */
        private const val RINGS = 2
    }
}
