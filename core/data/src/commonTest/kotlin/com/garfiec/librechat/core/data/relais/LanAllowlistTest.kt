package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanAllowlistTest {

    private fun ip(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `the relay refuses loopback, multicast and public addresses`() {
        assertFalse(isLanAddress(ip(127, 0, 0, 1)))
        assertFalse(isLanAddress(ip(224, 0, 0, 251)))
        assertFalse(isLanAddress(ip(1, 1, 1, 1)))
        assertFalse(isLanAddress(ip(203, 0, 113, 9)))
    }

    @Test
    fun `the boundary of 172 16 slash 12 is exact`() {
        assertFalse(isLanAddress(ip(172, 15, 255, 255)))
        assertTrue(isLanAddress(ip(172, 16, 0, 0)))
        assertTrue(isLanAddress(ip(172, 31, 255, 255)))
        assertFalse(isLanAddress(ip(172, 32, 0, 0)))
    }

    @Test
    fun `a demand reads its duration, clamps it and falls back to the default`() {
        val d = parseRelayDemand("""{"id":"d1","motif":"lecture NAS","duree_min":900,"demandeur":"eva"}""")!!
        assertEquals("d1", d.id)
        assertEquals(RelayProtocol.MAX_MINUTES, d.minutes)
        assertEquals(RelayProtocol.DEFAULT_GRANT, parseRelayDemand("""{"id":"d2"}""")!!.minutes)
        assertEquals(null, parseRelayDemand("""{"motif":"sans id"}"""))
    }
}
