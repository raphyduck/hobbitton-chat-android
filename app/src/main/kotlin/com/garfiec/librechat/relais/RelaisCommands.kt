package com.garfiec.librechat.relais

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.di.AppThreads
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.ScanThrottle
import com.garfiec.librechat.core.data.relais.adbPortAnnonce
import com.garfiec.librechat.core.data.relais.adbWifiAReactiver
import com.garfiec.librechat.core.data.relais.channelOf
import com.garfiec.librechat.core.data.relais.isLanAddress
import com.garfiec.librechat.core.data.relais.isReadableWifi
import com.garfiec.librechat.core.data.relais.securityOf
import com.garfiec.librechat.core.data.relais.subnet24
import com.garfiec.librechat.core.data.relais.withAdb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.resume
import kotlin.math.roundToLong

/**
 * The one-shot commands of the relay (contract `docs/relais-lan.md`, « Commandes »). Each takes its
 * arguments and returns the `resultat` of the contract, or throws with the reason. The flows live in
 * [RelayFlows]; this class keeps no state but the scan throttle.
 *
 * Every socket goes through the active Wi-Fi network: without one, a command says « pas de Wi-Fi ».
 * Nothing is invented: a figure the phone cannot read is null, a probe that failed is -1 or `perdu`.
 */
class RelaisCommands(private val context: Context) {

    private val throttle = ScanThrottle(now = { System.currentTimeMillis() })

    /**
     * The `wifi` block of `hello` and of `wifi_info`:
     * `{ssid,bssid,ip,passerelle,prefixe,dns,rssi,frequence_mhz,debit_lien_mbps}`.
     * SSID and BSSID are null when Android hides them (no location permission).
     */
    @Suppress("DEPRECATION")
    suspend fun wifiBlock(adb: Boolean = false): JsonObject = withContext(AppThreads.io) {
        // Pas de Wi-Fi : le bloc part quand même, vide (A2). Le `hello` ne doit jamais lever.
        // Sans permission de localisation, Android masque le SSID : il est alors null (pas d'exception ici).
        val network = wifiNetwork() ?: return@withContext emptyWifiBlock()
        val info = wifiManager().connectionInfo ?: return@withContext emptyWifiBlock()
        val link = connectivity().getLinkProperties(network)
        val ipv4 = link?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        val gateway = gatewayOf(network)
        val dns = link?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        val bloc = buildJsonObject {
            put("ssid", text(readableSsid(info.ssid)))
            put("bssid", text(readableBssid(info.bssid)))
            put("ip", text(ipv4?.address?.hostAddress))
            put("passerelle", text(gateway?.hostAddress))
            put("prefixe", number(ipv4?.prefixLength))
            put("dns", buildJsonArray { dns.forEach { add(JsonPrimitive(it)) } })
            put("rssi", number(measured(info.rssi, RSSI_UNKNOWN)))
            put("frequence_mhz", number(measured(info.frequency, -1)))
            put("debit_lien_mbps", number(measured(info.linkSpeed, -1)))
        }
        withAdbFields(bloc, adb, ipv4?.address?.hostAddress)
    }

    /**
     * The two ADB keys of the `wifi` block, sent only when [adb] is asked (the control is open): the port
     * the phone announces on its own address, and whether wireless debugging is on. Nothing is read otherwise.
     */
    private suspend fun withAdbFields(bloc: JsonObject, adb: Boolean, ipPropre: String?): JsonObject {
        if (!adb) return bloc
        // Le débogage sans fil coupé ne lance pas la découverte : le port reste null, sans attendre.
        val actif = adbActif()
        val port = if (actif == true) adbPort(ipPropre) else null
        return withAdb(bloc, port, actif)
    }

    /**
     * The port of the `_adb-tls-connect._tcp` service on the phone's own address, or null. Browsed with the
     * same helper as the other services, for at most [ADB_MDNS_BUDGET_MS]; never an exception.
     */
    private suspend fun adbPort(ipPropre: String?): Int? {
        if (ipPropre == null) return null
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val lock = wifiManager().createMulticastLock("relais-adb").apply { setReferenceCounted(false) }
        lock.acquire()
        try {
            val services = mutableListOf<Pair<String?, Int>>()
            withTimeoutOrNull(ADB_MDNS_BUDGET_MS) {
                browse(nsd, ADB_TYPE) { resolved ->
                    services += resolved.host?.hostAddress to resolved.port
                }
            }
            return adbPortAnnonce(services, ipPropre)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "Relay: port ADB non lu" }
            return null
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    /** The wireless debugging switch: true, false, or null when Android hides it. */
    private fun adbActif(): Boolean? = runCatching {
        Settings.Global.getInt(context.contentResolver, ADB_WIFI, -1).takeIf { it != -1 }?.let { it == 1 }
    }.getOrNull()

    /**
     * Switches wireless debugging back on when the phone has it off while developer options are on and the
     * permission to write the global setting is granted. Never throws, and writes nothing when the value is
     * already 1 or cannot be read. Logged, so a refusal shows in the phone's journal.
     */
    suspend fun reactiverAdbSansFil(): Boolean {
        // Lecture et écriture seules sous runCatching : le délai ci-dessous ne doit pas avaler une annulation.
        val ecrit = runCatching {
            val devActif = Settings.Global.getInt(context.contentResolver, DEV_SETTINGS, -1).takeIf { it != -1 }
            val adbWifi = Settings.Global.getInt(context.contentResolver, ADB_WIFI, -1).takeIf { it != -1 }
            val permis = context.checkSelfPermission(WRITE_SECURE) == PackageManager.PERMISSION_GRANTED
            if (devActif == 1 && adbWifi == 0 && !permis) {
                Logger.i { "Relay: débogage sans fil coupé, WRITE_SECURE_SETTINGS absente" }
            }
            if (adbWifiAReactiver(devActif, adbWifi, permis)) {
                Settings.Global.putInt(context.contentResolver, ADB_WIFI, 1)
                Logger.i { "Relay: débogage sans fil réactivé" }
                true
            } else {
                false
            }
        }.onFailure { e -> Logger.w(e) { "Relay: débogage sans fil non réactivé" } }
            .getOrDefault(false)
        // adbd ne publie son service mDNS qu'après un moment : sans ce délai, la découverte rate le port.
        if (ecrit) delay(ADB_DEMARRAGE_MS)
        return ecrit
    }

    /** The `wifi` block with its nine keys, all null: no Wi-Fi, or nothing readable. */
    private fun emptyWifiBlock(): JsonObject = buildJsonObject {
        put("ssid", JsonNull)
        put("bssid", JsonNull)
        put("ip", JsonNull)
        put("passerelle", JsonNull)
        put("prefixe", JsonNull)
        put("dns", buildJsonArray {})
        put("rssi", JsonNull)
        put("frequence_mhz", JsonNull)
        put("debit_lien_mbps", JsonNull)
    }

    /** `wifi_info`: the same block as `hello`. */
    suspend fun wifiInfo(): JsonElement = wifiBlock()

    /**
     * `wifi_scan`: `{"reseaux":[{ssid,bssid,rssi,frequence_mhz,canal,securite}]}`. At most four scans
     * per two minutes; past that, the reply says so instead of asking the system in vain.
     */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission") // requireWifiPermissions() vérifie la localisation et NEARBY_WIFI_DEVICES juste avant
    suspend fun wifiScan(): JsonObject = withContext(AppThreads.io) {
        if (!throttle.tryAcquire()) throw IllegalStateException("scan limité : réessayer dans deux minutes")
        requireWifiPermissions()
        val manager = wifiManager()
        if (!locationOn()) return@withContext buildJsonObject { put("reseaux", buildJsonArray { }) }
        if (!manager.startScan()) throw IllegalStateException("le système a refusé le scan Wi-Fi")
        val results: List<ScanResult> = manager.scanResults.orEmpty()
        buildJsonObject {
            put("reseaux", buildJsonArray {
                results.forEach { r ->
                    add(
                        buildJsonObject {
                            put("ssid", text(r.SSID?.takeIf { it.isNotEmpty() }))
                            put("bssid", text(r.BSSID))
                            put("rssi", JsonPrimitive(r.level))
                            put("frequence_mhz", JsonPrimitive(r.frequency))
                            put("canal", number(channelOf(r.frequency)))
                            put("securite", JsonPrimitive(securityOf(r.capabilities.orEmpty())))
                        },
                    )
                }
            })
        }
    }

    /**
     * `ping {hote, nombre}` → `{ip, envoyes, recus, rtt_ms}`. Every address the name resolves to must be
     * on the LAN, else the command fails. ICMP is `/system/bin/ping` on the default route; when it is
     * absent or gives no usable reply, a TCP connect to port 80 per attempt stands in (-1 for a failure).
     */
    suspend fun ping(hote: String, nombre: Int): JsonObject = withContext(AppThreads.io) {
        val network = wifiNetwork() ?: throw IllegalStateException("pas de Wi-Fi")
        val count = nombre.coerceIn(1, MAX_PINGS)
        val address = lanAddress(network, hote)
        // L'ICMP du système suit la route par défaut : sous VPN, c'est le tunnel. On ne s'en sert que si le Wi-Fi est la route par défaut.
        val viaDefault = connectivity().activeNetwork == network
        val icmp = if (viaDefault) runSystemPing(address.hostAddress.orEmpty(), count) else null
        val rtt: List<Long> = icmp ?: List(count) { tcpPingMs(network, address) }
        buildJsonObject {
            put("ip", text(address.hostAddress))
            put("envoyes", JsonPrimitive(count))
            put("recus", JsonPrimitive(rtt.count { it >= 0 }))
            put("rtt_ms", buildJsonArray { rtt.forEach { add(JsonPrimitive(it)) } })
        }
    }

    /**
     * `decouvrir {duree_s}` → `{appareils:[{ip,mac?,nom?,services}]}`, bounded to 5-20 s. Three sources at
     * once, merged by address: ARP (`/proc/net/arp`, the MACs the kernel knows), SSDP (`M-SEARCH` on the
     * Wi-Fi network, the names and the device types that answer), a TCP sweep of the phone's /24 on
     * [RelayProtocol.DISCOVERY_PORTS], and mDNS best-effort through NsdManager (the service types of
     * [MDNS_TYPES], one resolve at a time, all bounded by the same duration). Each source is optional:
     * a failure only drops its own answers.
     */
    suspend fun decouvrir(dureeSec: Int): JsonObject = withContext(AppThreads.io) {
        val network = wifiNetwork() ?: throw IllegalStateException("pas de Wi-Fi")
        // L'IPv4 du téléphone sur ce réseau, lue comme wifiBlock (B10) : pas la première interface venue.
        val monAdresse = ipv4Of(network) ?: throw IllegalStateException("pas d'adresse IPv4 sur le Wi-Fi")
        val duree = dureeSec.coerceIn(MIN_DISCOVERY_S, MAX_DISCOVERY_S)
        val found = Found()
        val deadline = System.currentTimeMillis() + duree * SECOND_MS
        withTimeoutOrNull(duree * SECOND_MS) {
            coroutineScope {
                launch(AppThreads.io) { runCatching { readArp(found) }.onFailure { Logger.w { "Relay: ARP non lu" } } }
                launch(AppThreads.io) {
                    runCatching { ssdp(network, found, deadline) }.onFailure { Logger.w { "Relay: SSDP non lu" } }
                }
                launch(AppThreads.io) {
                    runCatching { sweep(network, monAdresse, found) }.onFailure { Logger.w { "Relay: balayage interrompu" } }
                }
                launch(AppThreads.io) {
                    runCatching { mdns(found, duree * SECOND_MS) }.onFailure { Logger.w { "Relay: mDNS non lu" } }
                }
            }
        }
        buildJsonObject { put("appareils", buildJsonArray { found.toJson().forEach { add(it) } }) }
    }

    /**
     * `debit {duree_s}` → `{echantillons:[{t,rssi,debit_lien_mbps,rtt_passerelle_ms,perdu}]}`: one sample a
     * second, 5-30 s. The round trip is a TCP connect to the gateway on port 80, or 53 when 80 does not
     * answer; `perdu` is true when neither answers. `t` is epoch seconds.
     */
    suspend fun debit(dureeSec: Int): JsonObject = withContext(AppThreads.io) {
        val network = wifiNetwork() ?: throw IllegalStateException("pas de Wi-Fi")
        val duree = dureeSec.coerceIn(MIN_DEBIT_S, MAX_DEBIT_S)
        val samples = mutableListOf<JsonObject>()
        repeat(duree) {
            val started = System.currentTimeMillis()
            samples += sample(network, started)
            val left = SECOND_MS - (System.currentTimeMillis() - started)
            if (left > 0) delay(left)
        }
        buildJsonObject { put("echantillons", buildJsonArray { samples.forEach { add(it) } }) }
    }

    @Suppress("DEPRECATION")
    private fun sample(network: Network, now: Long): JsonObject {
        val info = wifiManager().connectionInfo ?: throw IllegalStateException("Wi-Fi indisponible")
        val gateway = gatewayOf(network)
        val rtt: Long? = gateway?.let { gw ->
            listOf(PING_PORT, DNS_PORT).firstNotNullOfOrNull { port ->
                probe(network, gw, port, PROBE_MS).takeIf { it.answered }?.ms
            }
        }
        return buildJsonObject {
            put("t", JsonPrimitive(now / SECOND_MS))
            put("rssi", number(measured(info.rssi, RSSI_UNKNOWN)))
            put("debit_lien_mbps", number(measured(info.linkSpeed, -1)))
            put("rtt_passerelle_ms", number(rtt))
            put("perdu", JsonPrimitive(rtt == null))
        }
    }

    /**
     * Resolves [host] on the Wi-Fi network and takes the first address that is on the LAN (B12): an
     * address off the LAN in the list is skipped, not fatal. No LAN address at all is a refusal.
     */
    private fun lanAddress(network: Network, host: String): InetAddress =
        network.getAllByName(host).firstOrNull { isLanAddress(it.address) }
            ?: throw IllegalStateException("hôte hors du réseau local")

    /** `/system/bin/ping -c N -W 2 ip`, read for its replies. Null when the binary cannot run or gives no summary. */
    private suspend fun runSystemPing(ip: String, count: Int): List<Long>? = coroutineScope {
        val process = try {
            ProcessBuilder(PING_BINARY, "-c", count.toString(), "-W", "2", ip)
                .redirectErrorStream(true)
                .start()
        } catch (ignored: IOException) {
            return@coroutineScope null
        }
        val reading = async(AppThreads.io) {
            runCatching { process.inputStream.bufferedReader().use { it.readText() } }.getOrNull()
        }
        val text = withTimeoutOrNull(PING_TIMEOUT_MS) { reading.await() }
        process.destroyForcibly()
        text?.let { parsePing(it, count) }
    }

    /** Per-echo round trips in order (`icmp_seq`), -1 for an echo with no reply. Null without a summary line. */
    private fun parsePing(text: String, count: Int): List<Long>? {
        if (!text.contains("packets transmitted")) return null
        val times = mutableMapOf<Int, Long>()
        for (line in text.lineSequence()) {
            val match = PING_REPLY.find(line) ?: continue
            val seq = match.groupValues[1].toIntOrNull() ?: continue
            val ms = match.groupValues[2].toDoubleOrNull() ?: continue
            times[seq] = ms.roundToLong()
        }
        return (1..count).map { times[it] ?: -1L }
    }

    private fun tcpPingMs(network: Network, address: InetAddress): Long =
        probe(network, address, PING_PORT, PROBE_MS).let { if (it.answered) it.ms else -1L }

    /**
     * mDNS best-effort: browse each service type on the LAN, then resolve every instance found, one at a
     * time, until [budgetMs] is spent. A resolved instance gives its host address (merged by IP), its
     * name, and its service type. The MulticastLock is held for the whole browse and released at the end.
     */
    private suspend fun mdns(found: Found, budgetMs: Long) {
        val wifi = wifiManager()
        val lock = wifi.createMulticastLock("relais-mdns").apply { setReferenceCounted(false) }
        lock.acquire()
        try {
            val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
                ?: return
            withTimeoutOrNull(budgetMs) {
                for (type in MDNS_TYPES) {
                    browseAndResolve(nsd, type, found)
                }
            }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    /**
     * Browses one service type and resolves each instance it found: the instances that resolve on the LAN
     * go into [found], by address, with their name and their service type.
     */
    private suspend fun browseAndResolve(nsd: NsdManager, type: String, found: Found) {
        browse(nsd, type) { resolved ->
            val address = resolved.host ?: return@browse
            if (!isLanAddress(address.address)) return@browse
            found.update(address.hostAddress.orEmpty()) {
                resolved.serviceName?.let { nom = it }
                services += type.removeSuffix(".").removePrefix("_").let { "mdns/$it" }
            }
        }
    }

    /**
     * Browses one service type for the time it takes, then resolves each instance it found, and hands each
     * resolved instance to [onResolved]. The discovery listener is stopped even when the browse is cancelled.
     */
    private suspend fun browse(nsd: NsdManager, type: String, onResolved: (ResolvedService) -> Unit) {
        val instances = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                instances.close()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                instances.trySend(service)
            }
            override fun onServiceLost(service: NsdServiceInfo) = Unit
        }
        runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { return }
        // Browse for a short window, then stop: the instances seen so far are resolved. The stop
        // runs even when the browse is cancelled (B11), or the listener stays registered.
        try {
            delay(MDNS_BROWSE_MS)
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            instances.close()
        }
        for (service in generateSequence { instances.tryReceive().getOrNull() }) {
            val resolved = resolve(nsd, service) ?: continue
            onResolved(resolved)
        }
    }

    /** Resolves one instance, or null when Android does not answer. */
    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, service: NsdServiceInfo): ResolvedService? =
        withTimeoutOrNull(MDNS_RESOLVE_MS) {
            suspendCancellableCoroutine { cont ->
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        if (cont.isActive) cont.resume(ResolvedService(info.serviceName, info.host, info.port))
                    }
                })
            }
        }

    private class ResolvedService(val serviceName: String?, val host: InetAddress?, val port: Int)

    /** The ARP table: each complete entry on the LAN gives its MAC. */
    private fun readArp(found: Found) {
        val lines = runCatching { File(ARP_TABLE).readLines() }.getOrDefault(emptyList())
        lines.drop(1).forEach { readArpLine(it, found) }
    }

    private fun readArpLine(line: String, found: Found) {
        val cols = line.trim().split(WHITESPACE)
        if (cols.size < 4) return
        val ip = cols[0]
        val flags = cols[2]
        val hardware = cols[3]
        if (flags == ARP_INCOMPLETE || hardware == ZERO_MAC) return
        val address = runCatching { InetAddress.getByName(ip) }.getOrNull() ?: return
        if (!isLanAddress(address.address)) return
        found.update(ip) { mac = hardware }
    }

    /** SSDP: one `M-SEARCH` on the Wi-Fi network, then the answers until the deadline. */
    private fun ssdp(network: Network, found: Found, deadlineMs: Long) {
        DatagramSocket().use { socket ->
            // Liaison refusée sous VPN : la socket reste non liée, elle suit la route du système.
            boundOrDefault({ network.bindSocket(socket) }, { })
            val request = (
                "M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: $SSDP_GROUP:$SSDP_PORT\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: ssdp:all\r\n\r\n"
                ).toByteArray(Charsets.US_ASCII)
            socket.send(DatagramPacket(request, request.size, InetAddress.getByName(SSDP_GROUP), SSDP_PORT))
            val buffer = ByteArray(SSDP_BUFFER_BYTES)
            while (System.currentTimeMillis() < deadlineMs) {
                // Jamais 0 (délai infini) ni négatif : le temps restant peut passer sous 1 ms (B11).
                socket.soTimeout = (deadlineMs - System.currentTimeMillis()).toInt().coerceAtLeast(1)
                val packet = DatagramPacket(buffer, buffer.size)
                if (!receiveSsdp(socket, packet)) return
                ssdpAnswer(packet, found)
            }
        }
    }

    /** One SSDP answer from the socket; false once the wait is over (timeout). */
    private fun receiveSsdp(socket: DatagramSocket, packet: DatagramPacket): Boolean =
        try {
            socket.receive(packet)
            true
        } catch (ignored: SocketTimeoutException) {
            false
        }

    private fun ssdpAnswer(packet: DatagramPacket, found: Found) {
        val address = packet.address ?: return
        if (!isLanAddress(address.address)) return
        val headers = parseHeaders(String(packet.data, 0, packet.length, Charsets.ISO_8859_1))
        found.update(address.hostAddress.orEmpty()) {
            headers["server"]?.let { nom = it }
            headers["st"]?.let { services += "ssdp:$it" }
        }
    }

    /** TCP sweep of the phone's /24: each host on each discovery port, 300 ms per probe, 64 at a time. */
    private suspend fun sweep(network: Network, monAdresse: ByteArray, found: Found) = coroutineScope {
        val gate = Semaphore(SWEEP_PARALLEL)
        for (candidate in subnet24(monAdresse)) {
            val address = InetAddress.getByAddress(candidate)
            for (port in RelayProtocol.DISCOVERY_PORTS) {
                launch(AppThreads.io) {
                    gate.withPermit {
                        if (probe(network, address, port, SWEEP_PROBE_MS).open) {
                            found.update(address.hostAddress.orEmpty()) { services += "tcp/$port" }
                        }
                    }
                }
            }
        }
    }

    /** One TCP connect over the Wi-Fi network. `answered`: the host replied (even by a refusal). */
    private fun probe(network: Network, address: InetAddress, port: Int, timeoutMs: Int): Probe {
        val started = System.nanoTime()
        return try {
            boundOrDefault({ network.socketFactory.createSocket() }, { Socket() }).use {
                it.connect(InetSocketAddress(address, port), timeoutMs)
            }
            Probe(answered = true, open = true, ms = elapsedMs(started))
        } catch (e: ConnectException) {
            // A refusal is an answer from the host, not a silence: the round trip still counts.
            val refused = e.message?.contains("refused", ignoreCase = true) == true
            if (refused) Probe(answered = true, open = false, ms = elapsedMs(started)) else Probe(false, false, 0L)
        } catch (ignored: IOException) {
            Probe(answered = false, open = false, ms = 0L)
        }
    }

    private class Probe(val answered: Boolean, val open: Boolean, val ms: Long)

    /** The devices found, by address. Mutations and the JSON view are taken under the same lock. */
    private class Found {
        private val devices = LinkedHashMap<String, Device>()

        @Synchronized
        fun update(ip: String, change: Device.() -> Unit) {
            devices.getOrPut(ip) { Device(ip) }.change()
        }

        @Synchronized
        fun toJson(): List<JsonObject> = devices.values.map { device ->
            buildJsonObject {
                put("ip", JsonPrimitive(device.ip))
                device.mac?.let { put("mac", JsonPrimitive(it)) }
                device.nom?.let { put("nom", JsonPrimitive(it)) }
                put("services", buildJsonArray { device.services.forEach { add(JsonPrimitive(it)) } })
            }
        }
    }

    private class Device(val ip: String) {
        var mac: String? = null
        var nom: String? = null
        val services = LinkedHashSet<String>()
    }

    /** The phone's IPv4 address on this network, from its link properties, or null. */
    private fun ipv4Of(network: Network): ByteArray? =
        connectivity().getLinkProperties(network)
            ?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }
            ?.address?.address

    /** The default route's IPv4 gateway on this network, or null. */
    private fun gatewayOf(network: Network): InetAddress? =
        connectivity().getLinkProperties(network)
            ?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway

    /** The Wi-Fi network if it is the active one, else null. */
    /** Le Wi-Fi du LAN, même sous un VPN (le tunnel n'en est pas un, voir [lanWifiNetwork]). */
    private fun wifiNetwork(): Network? = connectivity().lanWifiNetwork()

    private fun connectivity(): ConnectivityManager =
        context.applicationContext.getSystemService(ConnectivityManager::class.java)
            ?: throw IllegalStateException("pas de réseau sur ce téléphone")

    private fun wifiManager(): WifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IllegalStateException("pas de Wi-Fi sur ce téléphone")

    /**
     * The Wi-Fi reads (SSID, BSSID, scan) need the location permission, asked at first use (A4), and
     * from Android 13 the nearby-devices one. Without them the reply says so, rather than a hidden SSID.
     */
    private fun requireWifiPermissions() {
        val app = context.applicationContext
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            throw IllegalStateException("permission Position non accordée : ouvrir l'appli, Réseau local, et autoriser Position")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
        ) {
            throw IllegalStateException("permission Appareils à proximité non accordée : ouvrir l'appli, Réseau local, et l'autoriser")
        }
    }

    /** La Position du téléphone (le bouton des réglages rapides), sans quoi le scan Wi-Fi ne rend rien. */
    private fun locationOn(): Boolean =
        context.getSystemService(LocationManager::class.java)?.let {
            LocationManagerCompat.isLocationEnabled(it)
        } ?: false

    private companion object {
        const val PING_BINARY = "/system/bin/ping"
        const val PING_TIMEOUT_MS = 15_000L
        const val MAX_PINGS = 10
        const val PING_PORT = 80
        const val DNS_PORT = 53
        const val PROBE_MS = 1_000
        const val SWEEP_PROBE_MS = 300
        const val SWEEP_PARALLEL = 64
        const val SSDP_GROUP = "239.255.255.250"
        const val SSDP_PORT = 1900
        const val SSDP_BUFFER_BYTES = 2048
        const val MDNS_BROWSE_MS = 2_000L
        const val ADB_MDNS_BUDGET_MS = 3_500L
        const val ADB_DEMARRAGE_MS = 2_000L
        const val ADB_TYPE = "_adb-tls-connect._tcp."
        const val ADB_WIFI = "adb_wifi_enabled"
        const val DEV_SETTINGS = "development_settings_enabled"
        const val WRITE_SECURE = "android.permission.WRITE_SECURE_SETTINGS"
        const val MDNS_RESOLVE_MS = 3_000L
        val MDNS_TYPES = listOf(
            "_http._tcp.",
            "_https._tcp.",
            "_ssh._tcp.",
            "_smb._tcp.",
            "_googlecast._tcp.",
            "_ipp._tcp.",
            "_device-info._tcp.",
        )
        const val ARP_TABLE = "/proc/net/arp"
        const val ARP_INCOMPLETE = "0x0"
        const val ZERO_MAC = "00:00:00:00:00:00"
        const val RSSI_UNKNOWN = -127
        const val MIN_DISCOVERY_S = 5
        const val MAX_DISCOVERY_S = 20
        const val MIN_DEBIT_S = 5
        const val MAX_DEBIT_S = 30
        const val SECOND_MS = 1_000L
        val PING_REPLY = Regex("""icmp_seq=(\d+).*?time=([0-9.]+)""")
        val WHITESPACE = Regex("\\s+")
    }
}

private fun elapsedMs(startedNanos: Long): Long = (System.nanoTime() - startedNanos) / 1_000_000L

private fun parseHeaders(text: String): Map<String, String> = text.lineSequence()
    .mapNotNull { line ->
        val colon = line.indexOf(':')
        if (colon <= 0) null else line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
    }
    .toMap()

private fun text(value: String?): JsonElement = value?.let { JsonPrimitive(it) } ?: JsonNull

private fun number(value: Number?): JsonElement = value?.let { JsonPrimitive(it) } ?: JsonNull

/** A reading Android reports as [unknown] (its invalid marker) is no reading: null, not a figure. */
private fun measured(value: Int, unknown: Int): Int? = value.takeIf { it != unknown }

private fun readableSsid(raw: String?): String? = raw?.removeSurrounding("\"")?.takeIf { isReadableWifi(it) }

private fun readableBssid(raw: String?): String? = raw?.takeIf { isReadableWifi(it) }
