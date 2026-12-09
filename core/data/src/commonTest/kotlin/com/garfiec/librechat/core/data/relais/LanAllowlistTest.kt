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
    fun `IPv6 link-local and unique-local are reachable, global and loopback are not`() {
        assertTrue(isLanAddress(ip(0xFE, 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertTrue(isLanAddress(ip(0xFE, 0xBF, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(isLanAddress(ip(0xFE, 0xC0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertTrue(isLanAddress(ip(0xFD, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertTrue(isLanAddress(ip(0xFC, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(isLanAddress(ip(0xFE, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(isLanAddress(ip(0x20, 0x01, 0x0D, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
    }

    @Test
    fun `an IPv4-mapped address is judged as its IPv4, a public one is refused`() {
        assertTrue(isLanAddress(ip(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 192, 168, 0, 9)))
        assertFalse(isLanAddress(ip(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 8, 8, 4, 4)))
        // Not mapped (the ffff is missing): an IPv6 address judged as IPv6, here global, so refused.
        assertFalse(isLanAddress(ip(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFE, 0xFF, 192, 168, 0, 9)))
    }

    @Test
    fun `an address of a length other than 4 or 16 is refused`() {
        assertFalse(isLanAddress(ip(10, 0, 0, 1, 0)))
        assertFalse(isLanAddress(ByteArray(0)))
    }
}
