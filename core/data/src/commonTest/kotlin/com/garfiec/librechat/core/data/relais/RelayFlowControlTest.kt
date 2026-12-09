package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlowControlTest {

    @Test
    fun `pause asked above 512 KiB waiting, reprise under 128 KiB`() {
        val p = FlowPressure()
        // Exactly 512 KiB waiting does not pause (strictly above). One more byte does.
        assertFalse(p.add(RelayProtocol.PAUSE_HIGH_BYTES))
        assertTrue(p.add(1))
        assertTrue(p.isPausedByPeer())
        // File at 512 KiB + 1. Draining down to exactly 128 KiB keeps the pause (the low mark is strict).
        assertFalse(p.drain(RelayProtocol.PAUSE_HIGH_BYTES + 1 - RelayProtocol.RESUME_LOW_BYTES))
        assertEquals(RelayProtocol.RESUME_LOW_BYTES.toLong(), p.queued())
        assertTrue(p.isPausedByPeer())
        // One more byte takes it under 128 KiB: reprise.
        assertTrue(p.drain(1))
        assertFalse(p.isPausedByPeer())
    }

    @Test
    fun `pause is asked once, not on each further write`() {
        val p = FlowPressure()
        assertTrue(p.add(RelayProtocol.PAUSE_HIGH_BYTES + 1))
        assertFalse(p.add(1024))
    }

    @Test
    fun `the queue never goes negative`() {
        val p = FlowPressure()
        p.drain(10_000)
        assertEquals(0L, p.queued())
    }

    @Test
    fun `at most 32 flows, and an id is taken once`() {
        val t = FlowTable<String>()
        repeat(RelayProtocol.MAX_FLOWS) { assertTrue(t.put(it + 1, "f$it")) }
        assertFalse(t.put(100, "trop"))
        assertFalse(t.put(1, "doublon"))
        assertEquals("f0", t[1])
        assertEquals(RelayProtocol.MAX_FLOWS, t.size())
    }

    @Test
    fun `removing a flow frees its slot`() {
        val t = FlowTable<String>()
        repeat(RelayProtocol.MAX_FLOWS) { t.put(it + 1, "x") }
        assertEquals("x", t.remove(3))
        assertNull(t[3])
        assertTrue(t.put(100, "libre"))
    }

    @Test
    fun `clear hands back every flow to close`() {
        val t = FlowTable<String>()
        t.put(1, "a")
        t.put(2, "b")
        assertEquals(listOf("a", "b"), t.clear())
        assertEquals(0, t.size())
    }


    @Test
    fun `a flow of more than 32 is refused while the 32 stay open, and reopens once one closes`() {
        val t = FlowTable<String>()
        repeat(RelayProtocol.MAX_FLOWS) { assertTrue(t.put(100 + it, "f")) }
        assertFalse(t.put(999, "trente-trois"))
        assertEquals(RelayProtocol.MAX_FLOWS, t.values().size)
        t.remove(100)
        assertTrue(t.put(999, "trente-trois"))
    }

    @Test
    fun `a paused flow whose queue grows keeps one pause, then reprise is asked once`() {
        val p = FlowPressure()
        assertTrue(p.add(RelayProtocol.PAUSE_HIGH_BYTES + 1))
        // Queue back to 128 KiB + 1: still between the marks, still paused, no reprise.
        assertFalse(p.drain(RelayProtocol.PAUSE_HIGH_BYTES - RelayProtocol.RESUME_LOW_BYTES))
        assertFalse(p.add(10))
        assertTrue(p.isPausedByPeer())
        // One more write takes it under 128 KiB: reprise, once.
        assertTrue(p.drain(20))
        assertFalse(p.drain(10))
    }
}
