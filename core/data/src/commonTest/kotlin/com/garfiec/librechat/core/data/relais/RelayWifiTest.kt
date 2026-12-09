package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RelayWifiTest {

    @Test
    fun `the Wi-Fi manager's little-endian int reads as its IPv4`() {
        assertEquals("192.168.0.1", ipv4Text(0x0100A8C0))
        assertEquals("10.0.0.254", ipv4Text(0xFE00000A.toInt()))
    }

    @Test
    fun `a netmask gives its prefix length`() {
        assertEquals(24, netmaskPrefix(0xFFFFFF00.toInt()))
        assertEquals(16, netmaskPrefix(0xFFFF0000.toInt()))
    }

    @Test
    fun `the channel of a frequency follows its band`() {
        assertEquals(1, channelOf(2412))
        assertEquals(13, channelOf(2472))
        assertEquals(14, channelOf(2484))
        assertEquals(36, channelOf(5180))
        assertEquals(165, channelOf(5825))
        assertEquals(1, channelOf(5955))
        assertNull(channelOf(900))
    }

    @Test
    fun `the security reads WPA3 before WPA2 and open networks as open`() {
        assertEquals("WPA3", securityOf("[WPA2-PSK-CCMP][WPA3-SAE-CCMP][ESS]"))
        assertEquals("WPA2", securityOf("[WPA2-PSK-CCMP][ESS]"))
        assertEquals("WPA", securityOf("[WPA-PSK-TKIP][ESS]"))
        assertEquals("WEP", securityOf("[WEP][ESS]"))
        assertEquals("ouvert", securityOf("[ESS]"))
    }

    @Test
    fun `hidden names are not readable`() {
        assertFalse(isReadableWifi(null))
        assertFalse(isReadableWifi(""))
        assertFalse(isReadableWifi(UNKNOWN_SSID))
        assertFalse(isReadableWifi(PLACEHOLDER_BSSID))
        assertTrue(isReadableWifi("\"Maison\""))
    }

    @Test
    fun `a change of readable SSID or BSSID closes, a hidden value never does`() {
        assertTrue(wifiChanged("\"Maison\"", "aa:bb:cc:dd:ee:ff", "\"Voisin\"", "aa:bb:cc:dd:ee:ff"))
        assertTrue(wifiChanged("\"Maison\"", "aa:bb:cc:dd:ee:ff", "\"Maison\"", "11:22:33:44:55:66"))
        assertFalse(wifiChanged("\"Maison\"", "aa:bb:cc:dd:ee:ff", "\"Maison\"", "AA:BB:CC:DD:EE:FF"))
        assertFalse(wifiChanged("\"Maison\"", "aa:bb:cc:dd:ee:ff", UNKNOWN_SSID, PLACEHOLDER_BSSID))
        assertFalse(wifiChanged(null, null, "\"Voisin\"", "11:22:33:44:55:66"))
    }
}
