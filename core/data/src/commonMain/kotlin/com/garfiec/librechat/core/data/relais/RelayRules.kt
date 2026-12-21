package com.garfiec.librechat.core.data.relais

/**
 * The relay's pure rules, each with its clock injected so the tests need no Android.
 */

/**
 * Android lets an app start at most 4 Wi-Fi scans every 2 minutes; the relay keeps to the same
 * window so it does not spend calls the system would refuse. [tryAcquire] takes one scan slot.
 */
class ScanThrottle(private val now: () -> Long) {
    private val stamps = ArrayDeque<Long>()

    fun tryAcquire(): Boolean {
        val t = now()
        while (stamps.isNotEmpty() && t - stamps.first() >= WINDOW_MS) stamps.removeFirst()
        if (stamps.size >= MAX_SCANS) return false
        stamps.addLast(t)
        return true
    }

    companion object {
        const val MAX_SCANS = 4
        const val WINDOW_MS = 2 * 60 * 1000L
    }
}

/** Minutes left before [deadlineMs], rounded up, never negative. */
fun remainingMinutes(deadlineMs: Long, nowMs: Long): Int {
    val left = deadlineMs - nowMs
    if (left <= 0) return 0
    return ((left + MINUTE_MS - 1) / MINUTE_MS).toInt()
}

/**
 * Whether the current Wi-Fi is one the person trusted. An entry is `bssid:aa:bb:…` or
 * `ssid:<nom>`. A missing or unreadable SSID (`<unknown ssid>`) is never trusted: Android hides
 * it without the precise location, and an unnamed network must not pass for a known one.
 */
fun isTrustedWifi(ssid: String?, bssid: String?, trusted: Set<String>): Boolean {
    if (trusted.isEmpty()) return false
    val bssidNorm = bssid?.trim()?.lowercase()
    if (!bssidNorm.isNullOrEmpty() && bssidNorm != UNKNOWN_BSSID &&
        trusted.any { it.startsWith(BSSID_PREFIX) && it.removePrefix(BSSID_PREFIX).lowercase() == bssidNorm }
    ) {
        return true
    }
    val name = ssid?.trim()?.removeSurrounding("\"")
    if (name.isNullOrEmpty() || name == UNKNOWN_SSID) return false
    return trusted.any { it.startsWith(SSID_PREFIX) && it.removePrefix(SSID_PREFIX) == name }
}

/** The entry that names a network by its BSSID (the access point). */
fun bssidEntry(bssid: String): String = BSSID_PREFIX + bssid.trim().lowercase()

/** The entry that names a network by its SSID. */
fun ssidEntry(ssid: String): String = SSID_PREFIX + ssid.trim().removeSurrounding("\"")

/**
 * The 254 hosts of the phone's /24, without the phone itself. [ipv4] is the phone's four bytes.
 * Only a /24 is scanned: the discovery never walks a wider range.
 */
fun subnet24(ipv4: ByteArray): List<ByteArray> {
    require(ipv4.size == 4) { "an IPv4 address has four bytes" }
    return (1..254).mapNotNull { last ->
        val candidate = byteArrayOf(ipv4[0], ipv4[1], ipv4[2], last.toByte())
        if (candidate.contentEquals(ipv4)) null else candidate
    }
}

private const val MINUTE_MS = 60_000L
private const val UNKNOWN_BSSID = PLACEHOLDER_BSSID
private const val BSSID_PREFIX = "bssid:"
private const val SSID_PREFIX = "ssid:"

/** What the relay does after the proxy turned its socket away (401 or 403). */
enum class RefusalAction { NONE, RENEW_AND_RETRY, CLOSE }

/**
 * The decision after a refused socket (contrat : le proxy répond 401/403 avant le connecteur, jeton
 * refusé ou absent). The first refusal since the last open renews the token and retries at once; a
 * second one closes the relay. Any other outcome (no response, 302, a network error) is no refusal:
 * the reconnection loop goes on.
 */
fun refusalAction(code: Int?, alreadyRenewed: Boolean): RefusalAction = when (code) {
    401, 403 -> if (alreadyRenewed) RefusalAction.CLOSE else RefusalAction.RENEW_AND_RETRY
    else -> RefusalAction.NONE
}
