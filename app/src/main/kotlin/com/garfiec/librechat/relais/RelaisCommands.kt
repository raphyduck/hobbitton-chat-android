package com.garfiec.librechat.relais

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.ScanThrottle
import com.garfiec.librechat.core.data.relais.subnet24
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The one-shot commands of the relay (09/12/2026): each takes its arguments and returns a JSON
 * result, or throws with the reason. The flows (`tcp_open` and its binary frames) live in
 * [RelaisService], which holds their lifetime. Nothing here keeps state but the scan throttle.
 */
class RelaisCommands(private val context: Context) {

    private val throttle = ScanThrottle(now = { System.currentTimeMillis() })

    /** wifi_info: the Wi-Fi the phone is on, its band and signal. */
    @Suppress("DEPRECATION")
    fun wifiInfo(): JsonElement {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IllegalStateException("pas de Wi-Fi sur ce téléphone")
        // connectionInfo hides the SSID and BSSID without the location permission: the reply says so.
        requireWifiPermissions()
        val info = wifi.connectionInfo ?: throw IllegalStateException("Wi-Fi indisponible")
        return buildJsonObject {
            put("ssid", info.ssid)
            put("bssid", info.bssid)
            put("rssi_dbm", info.rssi)
            put("vitesse_mbps", info.linkSpeed)
            put("frequence_mhz", info.frequency)
        }
    }

    /**
     * wifi_scan: the networks around, at most four scans per two minutes (the system's own limit).
     * When the throttle refuses, the reply says so instead of asking the system in vain.
     */
    @Suppress("DEPRECATION")
    suspend fun wifiScan(): JsonElement = withContext(Dispatchers.Default) {
        if (!throttle.tryAcquire()) throw IllegalStateException("scan limité : réessayer dans deux minutes")
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IllegalStateException("pas de Wi-Fi sur ce téléphone")
        // startScan is asked for; the system may refuse (false): the cached results are then read as they are.
        // The scan needs the location permission (asked at first use): without it, the reply says so.
        requireWifiPermissions()
        if (!wifi.startScan()) throw IllegalStateException("le système a refusé le scan Wi-Fi")
        val results: List<ScanResult> = wifi.scanResults.orEmpty()
        buildJsonArray {
            results.forEach { r ->
                add(
                    buildJsonObject {
                        put("ssid", r.SSID.orEmpty())
                        put("bssid", r.BSSID.orEmpty())
                        put("rssi_dbm", r.level)
                        put("frequence_mhz", r.frequency)
                    },
                )
            }
        }
    }

    /**
     * ping: a TCP connect to the host's port 80 as a reachability test (ICMP needs root on
     * Android). Replies with the round trip of each attempt, in milliseconds, or -1 when it failed.
     */
    suspend fun ping(host: String, count: Int): JsonElement = withContext(Dispatchers.IO) {
        val times = buildJsonArray {
            repeat(count) {
                add(JsonPrimitive(connectMs(host, PING_PORT)))
            }
        }
        buildJsonObject {
            put("hote", host)
            put("temps_ms", times)
        }
    }

    /**
     * decouvrir: a TCP probe of the phone's /24 on the discovery ports, the hosts that answered.
     * Bounded: the /24 only, with a short timeout per probe.
     */
    suspend fun decouvrir(myAddress: ByteArray): JsonElement = withContext(Dispatchers.IO) {
        val hosts = mutableListOf<String>()
        subnet24(myAddress).forEach { candidate ->
            val address = InetAddress.getByAddress(candidate).hostAddress.orEmpty()
            val open = RelayProtocol.DISCOVERY_PORTS.filter { port ->
                connectMs(address, port) >= 0
            }
            if (open.isNotEmpty()) hosts += "$address ports ${open.joinToString(",")}"
        }
        buildJsonArray { hosts.forEach { add(JsonPrimitive(it)) } }
    }

    /**
     * debit: a measure of the throughput to the scheduler's host over the LAN path is not done here:
     * the relay answers honestly that it is not measured on this build (no invented figure).
     */
    fun debit(): JsonElement = buildJsonObject {
        put("mesure", "non disponible sur cette version")
    }

    /** Connects to [host]:[port] and returns the round trip in ms, or -1 when the connect failed. */
    private fun connectMs(host: String, port: Int): Long {
        val started = System.nanoTime()
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            }
            (System.nanoTime() - started) / NANOS_PER_MS
        }.getOrDefault(-1L)
    }

    private companion object {
        const val PING_PORT = 80
        const val CONNECT_TIMEOUT_MS = 800
        const val NANOS_PER_MS = 1_000_000L
    }

    /**
     * The Wi-Fi reads (SSID, BSSID, scan) need the location permission, asked at first use (A4), and
     * from Android 13 the nearby-devices one. Without them the reply says so, rather than a hidden SSID.
     */
    private fun requireWifiPermissions() {
        val app = context.applicationContext
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            throw IllegalStateException("permission Wi-Fi non accordée : localisation absente")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
        ) {
            throw IllegalStateException("permission Wi-Fi non accordée : appareils à proximité absents")
        }
    }
}
