package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

    private val bloc = JsonObject(mapOf("ssid" to JsonPrimitive("maison"), "rssi" to JsonNull))

    @Test
    fun `withAdb adds the port and the flag and keeps the block as it was`() {
        val avec = withAdb(bloc, 37123, true)
        assertEquals(setOf("ssid", "rssi", "adb_port", "adb_actif"), avec.keys)
        assertEquals(JsonPrimitive(37123), avec["adb_port"])
        assertEquals(JsonPrimitive(true), avec["adb_actif"])
        assertEquals(bloc["ssid"], avec["ssid"])
    }

    @Test
    fun `withAdb writes an unknown port or flag as null, not as a string`() {
        val vide = withAdb(bloc, null, null)
        assertEquals(JsonNull, vide["adb_port"])
        assertEquals(JsonNull, vide["adb_actif"])
    }

    @Test
    fun `the announced port is the one of the service on our own address`() {
        val services = listOf("192.168.1.7" to 40001, "192.168.1.20" to 41002)
        assertEquals(41002, adbPortAnnonce(services, "192.168.1.20"))
        assertEquals(40001, adbPortAnnonce(services, "192.168.1.7"))
    }

    @Test
    fun `no matching address, an unknown address or an out of range port gives null`() {
        assertNull(adbPortAnnonce(listOf("192.168.1.7" to 40001), "192.168.1.20"))
        assertNull(adbPortAnnonce(listOf("192.168.1.20" to 40001), null))
        assertNull(adbPortAnnonce(listOf("192.168.1.20" to 80), "192.168.1.20"))
        assertNull(adbPortAnnonce(listOf("192.168.1.20" to 70000), "192.168.1.20"))
        assertNull(adbPortAnnonce(emptyList(), "192.168.1.20"))
    }

    @Test
    fun `wireless ADB is switched back on only for developer options on, ADB off, permission granted`() {
        assertTrue(adbWifiAReactiver(1, 0, true))
        assertFalse(adbWifiAReactiver(0, 0, true))
        assertFalse(adbWifiAReactiver(1, 1, true))
        assertFalse(adbWifiAReactiver(1, 0, false))
        assertFalse(adbWifiAReactiver(null, 0, true))
        assertFalse(adbWifiAReactiver(1, null, true))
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
