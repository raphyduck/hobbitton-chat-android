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

@OptIn(ExperimentalCoroutinesApi::class)
class UrgentRingerTest {

    private val message = PushMessage(
        id = "m1", title = "t", text = "x", sessionId = null, kind = PushKind.QUESTION, urgent = true,
    )

    /** A notifier that records every post and keeps the notice shown until [dismiss]. */
    private class FakeNotice : UrgentNotice {
        val posts = mutableListOf<Boolean>() // ringing flag of each post, in order
        var shown = true
        override fun showUrgent(message: PushMessage, ringing: Boolean): Int? {
            posts += ringing
            shown = true
            return 1
        }
        override fun urgentShown(messageId: String): Boolean = shown
        fun dismiss() { shown = false }
    }

    private fun TestScope.ringer(notice: FakeNotice) = UrgentRinger(
        notifier = notice,
        scope = this,
    )

    @Test
    fun `rings once, goes silent at 70 s, rings again at 2 min, then silent`() = runTestScope { notice ->
        val r = ringer(notice)
        assertTrue(r.ring(message))
        assertEquals(listOf(true), notice.posts)
        advanceTimeBy(70_000); runCurrent()
        assertEquals(listOf(true, false), notice.posts)
        advanceTimeBy(50_000); runCurrent()
        assertEquals(listOf(true, false, true), notice.posts)
        advanceTimeBy(70_000); runCurrent()
        assertEquals(listOf(true, false, true, false), notice.posts)
    }

    @Test
    fun `a dismissed notice is not reposted`() = runTestScope { notice ->
        val r = ringer(notice)
        r.ring(message)
        notice.dismiss()
        advanceTimeBy(70_000); runCurrent()
        assertEquals(listOf(true), notice.posts)
    }

    @Test
    fun `a notice dismissed before the second ring is not rung again`() = runTestScope { notice ->
        val r = ringer(notice)
        r.ring(message)
        advanceTimeBy(70_000); runCurrent()
        notice.dismiss()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(listOf(true, false), notice.posts)
    }

    @Test
    fun `refuses when the notice cannot be posted`() = runTestScope { notice ->
        val refusing = object : UrgentNotice {
            override fun showUrgent(message: PushMessage, ringing: Boolean): Int? = null
            override fun urgentShown(messageId: String): Boolean = false
        }
        assertFalse(UrgentRinger(refusing, this).ring(message))
    }

    @Test
    fun `releases the wake lock once the ring ends`() = runTestScope { notice ->
        var kept = 0
        var released = 0
        val r = UrgentRinger(notice, this, keepAwake = { kept++ }, release = { released++ })
        r.ring(message)
        advanceTimeBy(200_000); runCurrent()
        assertEquals(1, kept)
        assertEquals(1, released)
    }

    private fun runTestScope(body: TestScope.(FakeNotice) -> Unit) {
        val notice = FakeNotice()
        val scope = TestScope(StandardTestDispatcher())
        scope.body(notice)
    }
}
