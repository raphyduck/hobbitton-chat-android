package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RelayWifiTest {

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

class PickLanWifiTest {

    private val tunnel = "vpn"
    private val wifi = "wifi"
    private val cellular = "4g"
    private val isLan: (String) -> Boolean = { it == wifi }

    @Test
    fun `a LAN Wi-Fi active network is the one picked`() {
        assertEquals(wifi, pickLanWifi(wifi, listOf(tunnel, wifi), isLan))
    }

    @Test
    fun `an active tunnel is refused and the Wi-Fi under it is picked`() {
        assertEquals(wifi, pickLanWifi(tunnel, listOf(tunnel, wifi), isLan))
    }

    @Test
    fun `no LAN Wi-Fi gives null`() {
        assertNull(pickLanWifi(tunnel, listOf(tunnel, cellular), isLan))
        assertNull(pickLanWifi(null, emptyList(), isLan))
    }

    @Test
    fun `no active network picks the first LAN Wi-Fi of the list`() {
        assertEquals(wifi, pickLanWifi(null, listOf(cellular, wifi), isLan))
    }
}
