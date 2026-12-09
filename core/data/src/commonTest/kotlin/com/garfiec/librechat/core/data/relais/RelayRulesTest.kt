package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelayRulesTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `private IPv4 ranges are reachable, public ones are not`() {
        assertTrue(isLanAddress(bytes(10, 0, 0, 5)))
        assertTrue(isLanAddress(bytes(172, 16, 0, 1)))
        assertTrue(isLanAddress(bytes(172, 31, 255, 254)))
        assertFalse(isLanAddress(bytes(172, 32, 0, 1)))
        assertTrue(isLanAddress(bytes(192, 168, 1, 20)))
        assertTrue(isLanAddress(bytes(169, 254, 3, 4)))
        assertFalse(isLanAddress(bytes(8, 8, 8, 8)))
        assertFalse(isLanAddress(bytes(127, 0, 0, 1)))
        assertFalse(isLanAddress(bytes(0, 0, 0, 0)))
    }

    @Test
    fun `IPv6 link-local and unique-local are reachable, global and loopback are not`() {
        val linkLocal = bytes(0xFE, 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        val uniqueLocal = bytes(0xFD, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        val global = bytes(0x20, 0x01, 0x0D, 0xB8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        val loopback = bytes(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        assertTrue(isLanAddress(linkLocal))
        assertTrue(isLanAddress(uniqueLocal))
        assertFalse(isLanAddress(global))
        assertFalse(isLanAddress(loopback))
    }

    @Test
    fun `an IPv4-mapped address is judged as its IPv4`() {
        val mappedPrivate = bytes(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 192, 168, 0, 9)
        val mappedPublic = bytes(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 8, 8, 4, 4)
        assertTrue(isLanAddress(mappedPrivate))
        assertFalse(isLanAddress(mappedPublic))
    }

    @Test
    fun `an address of another length is refused`() {
        assertFalse(isLanAddress(bytes(10, 0, 0)))
    }

    @Test
    fun `the scan throttle lets four scans through per two minutes`() {
        var t = 0L
        val throttle = ScanThrottle { t }
        repeat(ScanThrottle.MAX_SCANS) { assertTrue(throttle.tryAcquire()) }
        assertFalse(throttle.tryAcquire())
        t = ScanThrottle.WINDOW_MS - 1
        assertFalse(throttle.tryAcquire())
        t = ScanThrottle.WINDOW_MS
        assertTrue(throttle.tryAcquire())
    }

    @Test
    fun `remaining minutes round up and never go negative`() {
        assertEquals(30, remainingMinutes(deadlineMs = 30 * 60_000L, nowMs = 0))
        assertEquals(1, remainingMinutes(deadlineMs = 1, nowMs = 0))
        assertEquals(0, remainingMinutes(deadlineMs = 10, nowMs = 60_000))
    }

    @Test
    fun `a trusted BSSID or SSID is recognised, an unknown SSID never is`() {
        val trusted = setOf(bssidEntry("AA:BB:CC:DD:EE:FF"), ssidEntry("\"Maison\""))
        assertTrue(isTrustedWifi(ssid = "Autre", bssid = "aa:bb:cc:dd:ee:ff", trusted = trusted))
        assertTrue(isTrustedWifi(ssid = "\"Maison\"", bssid = "11:22:33:44:55:66", trusted = trusted))
        assertTrue(isTrustedWifi(ssid = "Maison", bssid = null, trusted = trusted))
        assertFalse(isTrustedWifi(ssid = "<unknown ssid>", bssid = "11:22:33:44:55:66", trusted = trusted))
        assertFalse(isTrustedWifi(ssid = null, bssid = null, trusted = trusted))
        assertFalse(isTrustedWifi(ssid = "Maison", bssid = null, trusted = emptySet()))
    }

    @Test
    fun `the placeholder BSSID never matches a trusted access point`() {
        val trusted = setOf(bssidEntry("02:00:00:00:00:00"))
        assertFalse(isTrustedWifi(ssid = null, bssid = "02:00:00:00:00:00", trusted = trusted))
    }

    @Test
    fun `the subnet scan covers the 254 other hosts of the 24-bit subnet and never the phone itself`() {
        val phone = bytes(192, 168, 1, 42)
        val hosts = subnet24(phone)
        assertEquals(253, hosts.size)
        assertFalse(hosts.any { it.contentEquals(phone) })
        assertTrue(hosts.any { it.contentEquals(bytes(192, 168, 1, 1)) })
        assertTrue(hosts.any { it.contentEquals(bytes(192, 168, 1, 254)) })
        assertFalse(hosts.any { it.contentEquals(bytes(192, 168, 1, 0)) })
    }
}
