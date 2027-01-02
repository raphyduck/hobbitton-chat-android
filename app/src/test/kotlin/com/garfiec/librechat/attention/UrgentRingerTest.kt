package com.garfiec.librechat.attention

import com.garfiec.librechat.core.data.engine.PushKind
import com.garfiec.librechat.core.data.engine.PushMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ringer's rhythm (01/01/2027): a ring of 60 s, a silent repost, a second ring at 2 min when the
 * person has not acknowledged it, the lock per ring, expiry, two alerts at once, and the 10 s test.
 * Virtual time throughout: a test never waits for the wall clock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UrgentRingerTest {

    private fun alert(id: String, expiresAtMs: Long? = null) = PushMessage(
        id = id, title = "t", text = "x", sessionId = null, kind = PushKind.QUESTION, urgent = true,
        expiresAtMs = expiresAtMs,
    )

    /** Records each post (ringing flag) and each withdrawal, and keeps the notice shown until dismissed. */
    private class FakeNotice : UrgentNotice {
        val posts = mutableListOf<Pair<String, Boolean>>()
        val cancels = mutableListOf<String>()
        private val shown = mutableSetOf<String>()

        override fun showUrgent(message: PushMessage, ringing: Boolean): Int? {
            posts += message.id to ringing
            shown += message.id
            return 1
        }

        override fun cancelUrgent(messageId: String) {
            cancels += messageId
            shown -= messageId
        }

        /** Runs after each check of [urgentShown], once its answer is known: a race can be staged here. */
        var onCheck: (() -> Unit)? = null

        override fun urgentShown(messageId: String): Boolean {
            val shownNow = messageId in shown
            onCheck?.invoke()
            return shownNow
        }

        /** The person dismisses or taps: the system no longer shows it. */
        fun dismiss(id: String) {
            shown -= id
        }

        /** The ring the notice made for [id]: its flag per post, without the silent reposts. */
        fun ringsOf(id: String): List<Boolean> = posts.filter { it.first == id }.map { it.second }
    }

    private fun run(body: TestScope.(FakeNotice, Unit) -> Unit) {
        val notice = FakeNotice()
        val scope = TestScope(StandardTestDispatcher())
        scope.body(notice, Unit)
    }

    /** Advance the test clock and the virtual time together, then let the jobs run. */
    private fun TestScope.step(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `rings 60 s, goes silent, rings again at 2 min, then silent`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        assertTrue(r.ring(alert("m1")))
        assertEquals(listOf(true), notice.ringsOf("m1"))
        step(60_000)
        assertEquals(listOf(true, false), notice.ringsOf("m1"))
        step(60_000) // 2 min from the first ring
        assertEquals(listOf(true, false, true), notice.ringsOf("m1"))
        step(60_000)
        assertEquals(listOf(true, false, true, false), notice.ringsOf("m1"))
    }

    @Test
    fun `a silent repost is preceded by a withdrawal, so the sound restarts only on a fresh post`() =
        run { notice, _ ->
            val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
            r.ring(alert("m1"))
            step(60_000)
            assertEquals(listOf("m1"), notice.cancels)
        }

    @Test
    fun `a notice dismissed before the silent repost is not reposted`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        r.ring(alert("m1"))
        notice.dismiss("m1")
        step(60_000)
        assertEquals(listOf(true), notice.ringsOf("m1"))
    }

    @Test
    fun `a notice dismissed before the second ring does not ring again`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        r.ring(alert("m1"))
        step(60_000)
        notice.dismiss("m1")
        step(60_000)
        assertEquals(listOf(true, false), notice.ringsOf("m1"))
    }

    @Test
    fun `an alert expiring during its ring stops at expiry, and is not rung a second time`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        r.ring(alert("m1", expiresAtMs = 30_000))
        step(30_000)
        assertEquals(listOf(true, false), notice.ringsOf("m1"))
        step(90_000)
        assertEquals(listOf(true, false), notice.ringsOf("m1"))
    }

    @Test
    fun `two alerts at once each keep their own ring, and dismissing one leaves the other`() =
        run { notice, _ ->
            val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
            r.ring(alert("a"))
            r.ring(alert("b"))
            notice.dismiss("a")
            step(60_000)
            assertEquals(listOf(true), notice.ringsOf("a"))
            assertEquals(listOf(true, false), notice.ringsOf("b"))
        }

    @Test
    fun `refuses when the notice cannot be posted, and holds no lock`() = run { _, _ ->
        var held = 0
        val refusing = object : UrgentNotice {
            override fun showUrgent(message: PushMessage, ringing: Boolean): Int? = null
            override fun cancelUrgent(messageId: String) = Unit
            override fun urgentShown(messageId: String): Boolean = false
        }
        val r = UrgentRinger(refusing, this, keepAwake = {
            held++
            { held-- }
        })
        assertFalse(r.ring(alert("m1")))
        // A refused ring releases the lock it took: none is left held.
        assertEquals(0, held)
    }

    @Test
    fun `releases the wake lock of each ring when its job ends`() = run { notice, _ ->
        var held = 0
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime }, keepAwake = {
            held++
            { held-- }
        })
        r.ring(alert("m1"))
        assertEquals(1, held)
        step(200_000)
        assertEquals(0, held)
    }

    @Test
    fun `two alerts keep two locks, and releasing one leaves the other`() = run { notice, _ ->
        var held = 0
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime }, keepAwake = {
            held++
            { held-- }
        })
        r.ring(alert("a"))
        r.ring(alert("b"))
        assertEquals(2, held)
        notice.dismiss("a")
        step(60_000)
        assertEquals(1, held)
    }

    @Test
    fun `the test ring sounds 10 s and is withdrawn, never reposted`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        assertTrue(r.test())
        assertEquals(listOf(true), notice.ringsOf(UrgentRinger.TEST_ID))
        step(10_000)
        assertEquals(listOf(UrgentRinger.TEST_ID), notice.cancels)
        step(200_000)
        assertEquals(listOf(true), notice.ringsOf(UrgentRinger.TEST_ID))
    }

    @Test
    fun `a withdrawal during the first ring stops it, and nothing rings again`() = run { notice, _ ->
        var held = 0
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime }, keepAwake = {
            held++
            { held-- }
        })
        r.ring(alert("m1"))
        assertEquals(listOf(true), notice.ringsOf("m1"))
        r.withdraw("m1")
        assertEquals(listOf("m1"), notice.cancels)
        step(200_000)
        assertEquals(listOf(true), notice.ringsOf("m1"))
        assertEquals(0, held)
    }

    @Test
    fun `a withdrawal during the pause, after the first ring, starts no second ring`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        r.ring(alert("m1"))
        step(60_000)
        assertEquals(listOf(true, false), notice.ringsOf("m1"))
        r.withdraw("m1")
        step(200_000)
        assertEquals(listOf(true, false), notice.ringsOf("m1"))
    }

    @Test
    fun `withdrawing twice, or an unknown id, is harmless and posts nothing`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        r.ring(alert("m1"))
        r.withdraw("m1")
        r.withdraw("m1")
        r.withdraw("inconnu")
        step(200_000)
        assertEquals(listOf(true), notice.ringsOf("m1"))
        assertEquals(emptyList<Boolean>(), notice.ringsOf("inconnu"))
    }

    @Test
    fun `withdrawing one of two alerts leaves the other its full rhythm`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        r.ring(alert("a"))
        r.ring(alert("b"))
        r.withdraw("a")
        step(60_000)
        assertEquals(listOf(true), notice.ringsOf("a"))
        assertEquals(listOf(true, false), notice.ringsOf("b"))
        step(60_000)
        assertEquals(listOf(true, false, true), notice.ringsOf("b"))
    }

    @Test
    fun `a withdrawal that lands after the notice was checked is not undone by a repost`() = run { notice, _ ->
        val r = UrgentRinger(notice, this, now = { testScheduler.currentTime })
        r.ring(alert("m1"))
        step(59_000)
        val withdrawOnce: () -> Unit = {
            notice.onCheck = null
            r.withdraw("m1")
        }
        notice.onCheck = withdrawOnce
        step(1_000)
        assertEquals(listOf(true), notice.ringsOf("m1"))
        assertEquals(listOf("m1"), notice.cancels)
    }
}
