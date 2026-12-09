package com.garfiec.librechat.core.data.relais

/** The SSID Android shows when the location permission is missing. */
const val UNKNOWN_SSID = "<unknown ssid>"

/** The BSSID Android shows when it hides the access point. */
const val PLACEHOLDER_BSSID = "02:00:00:00:00:00"

/**
 * The IPv4 of an address the Wi-Fi manager gives as an int: little-endian, the low byte first
 * (`0x0100A8C0` is 192.168.0.1).
 */
fun ipv4Text(address: Int): String = listOf(
    address and 0xFF,
    (address shr 8) and 0xFF,
    (address shr 16) and 0xFF,
    (address ushr 24) and 0xFF,
).joinToString(".")

/** The prefix length of a netmask given as the Wi-Fi manager's int: 255.255.255.0 gives 24. */
fun netmaskPrefix(netmask: Int): Int = netmask.countOneBits()

/** The channel of a frequency in MHz (2.4, 5 and 6 GHz), or null outside the known bands. */
fun channelOf(freqMhz: Int): Int? = when (freqMhz) {
    in 2412..2472 -> (freqMhz - 2407) / 5
    2484 -> 14
    in 5150..5895 -> (freqMhz - 5000) / 5
    in 5955..7115 -> (freqMhz - 5950) / 5
    else -> null
}

/** The security of a scanned network, from its capabilities string. WPA3 first: its string also holds WPA2. */
fun securityOf(capabilities: String): String = when {
    capabilities.contains("SAE") -> "WPA3"
    capabilities.contains("WPA2") -> "WPA2"
    capabilities.contains("WPA") -> "WPA"
    capabilities.contains("WEP") -> "WEP"
    else -> "ouvert"
}

/** Whether a network name or address was actually read (not hidden by Android). */
fun isReadableWifi(value: String?): Boolean =
    !value.isNullOrBlank() && value != UNKNOWN_SSID && !value.equals(PLACEHOLDER_BSSID, ignoreCase = true)

/**
 * Whether the Wi-Fi changed under an open relay (contract: the relay closes on a change of SSID or
 * BSSID). Only a change between two readable values counts: a value Android hides is no change.
 */
fun wifiChanged(startSsid: String?, startBssid: String?, ssid: String?, bssid: String?): Boolean {
    val ssidChanged = isReadableWifi(startSsid) && isReadableWifi(ssid) && ssid != startSsid
    val bssidChanged = isReadableWifi(startBssid) && isReadableWifi(bssid) &&
        !bssid.equals(startBssid, ignoreCase = true)
    return ssidChanged || bssidChanged
}
