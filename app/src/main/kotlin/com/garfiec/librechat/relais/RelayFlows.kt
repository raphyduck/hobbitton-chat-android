package com.garfiec.librechat.relais

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.relais.FlowPressure
import com.garfiec.librechat.core.data.relais.FlowTable
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.ServerFrame
import com.garfiec.librechat.core.data.relais.encodeData
import com.garfiec.librechat.core.data.relais.flowControlFrame
import com.garfiec.librechat.core.data.relais.isLanAddress
import com.garfiec.librechat.core.data.relais.repErr
import com.garfiec.librechat.core.data.relais.repOk
import com.garfiec.librechat.core.data.relais.tcpCloseFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.WebSocket
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The TCP flows of the relay (contract `docs/relais-lan.md`, « Flux TCP »). Each flow is one socket
 * opened on the Wi-Fi network, to a LAN address only. The server's binary frames are written to it;
 * what it reads goes back as binary frames, in chunks of [RelayProtocol.READ_CHUNK_BYTES].
 *
 * Flow control, both ways: the phone is the receiver of the server's data, so it says `pause` to the
 * server above [RelayProtocol.PAUSE_HIGH_BYTES] waiting to be written, and `reprise` under
 * [RelayProtocol.RESUME_LOW_BYTES]. The server's own `pause` stops the phone's reading on the flow.
 *
 * Nothing here blocks the caller: writes are queued, reads and writes run on [scope].
 */
class RelayFlows(
    private val scope: CoroutineScope,
    private val context: Context,
) {
    private val lock = Any()
    private val table = FlowTable<OpenFlow>()

    /**
     * Opens the flow the server asked for and returns the reply to its `tcp_open` (`tcp_ok` with the
     * resolved address, or `tcp_err` with the cause). Blocking: the caller runs it off the main thread.
     */
    fun open(webSocket: WebSocket, cmd: ServerFrame.Cmd): String {
        val args = cmd.args
        val flux = args.int("flux") ?: return repErr(cmd.id, "flux absent")
        val host = args.string("hote") ?: return repErr(cmd.id, "hôte absent")
        val port = args.int("port") ?: return repErr(cmd.id, "port absent")
        val delai = (args.int("delai_ms") ?: DEFAULT_DELAI_MS).takeIf { it > 0 } ?: DEFAULT_DELAI_MS
        val network = wifiNetwork() ?: return repErr(cmd.id, "pas de Wi-Fi")

        val flow = OpenFlow(webSocket)
        if (!synchronized(lock) { table.put(flux, flow) }) {
            return repErr(cmd.id, "flux déjà ouvert ou trop de flux ouverts")
        }
        val (socket, address) = try {
            connect(network, host, port, delai)
        } catch (e: Exception) {
            release(flux, flow)
            return repErr(cmd.id, e.message ?: "connexion impossible")
        }
        val attached = synchronized(lock) {
            if (table[flux] !== flow) {
                false
            } else {
                flow.socket = socket
                startReader(flux, flow, socket)
                startWriter(flux, flow, socket)
                true
            }
        }
        if (!attached) {
            runCatching { socket.close() }
            return repErr(cmd.id, "flux fermé pendant l'ouverture")
        }
        Logger.i { "Relay: flux $flux ouvert" }
        return repOk(cmd.id, buildJsonObject { put("ip", address.hostAddress) })
    }

    /** Queues the server's data for the flow's socket. Never blocks. */
    fun write(webSocket: WebSocket, flux: Int, payload: ByteArray) {
        val flow = synchronized(lock) { table[flux] } ?: return
        val pause = synchronized(flow) { flow.pressure.add(payload.size) }
        if (pause) webSocket.send(flowControlFrame(true, flux))
        flow.queue.trySend(payload)
    }

    /** Closes the flow and forgets it. No frame is sent: the caller decides what the server hears. */
    fun close(flux: Int) {
        val flow = synchronized(lock) { table.remove(flux) } ?: return
        teardown(flow)
    }

    /** Closes every flow and empties the table. No frame is sent. */
    fun closeAll() {
        val flows = synchronized(lock) { table.clear() }
        flows.forEach { teardown(it) }
    }

    /** The server asks the phone to stop (or resume) reading on this flow. */
    fun pauseByServer(flux: Int, paused: Boolean) {
        synchronized(lock) { table[flux] }?.pausedByServer = paused
    }

    /** Resolves [host] on the Wi-Fi network and connects to its first LAN address. */
    private fun connect(network: Network, host: String, port: Int, delai: Int): Pair<Socket, InetAddress> {
        val address = network.getAllByName(host).firstOrNull { isLanAddress(it.address) }
            ?: throw IOException("hôte hors du réseau local")
        val socket = network.socketFactory.createSocket()
        try {
            socket.connect(InetSocketAddress(address, port), delai)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
        return socket to address
    }

    /** Reads the socket and sends what it gives as binary frames, pausing while the server asks. */
    private fun startReader(flux: Int, flow: OpenFlow, socket: Socket) = scope.launch {
        val reason = try {
            val input = socket.getInputStream()
            val buffer = ByteArray(RelayProtocol.READ_CHUNK_BYTES)
            while (true) {
                while (flow.alive && flow.pausedByServer) delay(PAUSE_POLL_MS)
                if (!flow.alive) break
                val read = input.read(buffer)
                if (read < 0) break
                flow.webSocket.send(encodeData(flux, buffer.copyOf(read)).toByteString())
            }
            "fin du flux"
        } catch (e: Exception) {
            Logger.w { "Relay: lecture du flux $flux interrompue (${e.javaClass.simpleName})" }
            "lecture interrompue"
        }
        finish(flux, flow, reason)
    }

    /** Writes the queued data in order, and says `reprise` once the queue is under the low mark. */
    private fun startWriter(flux: Int, flow: OpenFlow, socket: Socket) = scope.launch {
        val reason = try {
            val output = socket.getOutputStream()
            for (payload in flow.queue) {
                output.write(payload)
                output.flush()
                val resume = synchronized(flow) { flow.pressure.drain(payload.size) }
                if (resume) flow.webSocket.send(flowControlFrame(false, flux))
            }
            "fin du flux"
        } catch (e: Exception) {
            Logger.w { "Relay: écriture du flux $flux interrompue (${e.javaClass.simpleName})" }
            "écriture interrompue"
        }
        finish(flux, flow, reason)
    }

    /**
     * Ends a flow from its own side (the socket ended or failed): forgets it and tells the server
     * with `tcp_close`. Does nothing when the flow was already closed from the other side.
     */
    private fun finish(flux: Int, flow: OpenFlow, reason: String) {
        val removed = synchronized(lock) {
            if (table[flux] === flow) {
                table.remove(flux)
                true
            } else {
                false
            }
        }
        if (!removed) return
        teardown(flow)
        Logger.i { "Relay: flux $flux fermé ($reason)" }
        flow.webSocket.send(tcpCloseFrame(flux, reason))
    }

    /** Stops the flow's threads and releases its socket. Idempotent. */
    private fun teardown(flow: OpenFlow) {
        flow.alive = false
        runCatching { flow.socket?.close() }
        flow.queue.close()
    }

    /** Forgets a reservation that never connected. */
    private fun release(flux: Int, flow: OpenFlow) {
        synchronized(lock) {
            if (table[flux] === flow) table.remove(flux)
        }
    }

    /** The Wi-Fi network the phone is on, or null when the active network is not Wi-Fi. */
    private fun wifiNetwork(): Network? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val active = manager.activeNetwork ?: return null
        val capabilities = manager.getNetworkCapabilities(active) ?: return null
        return active.takeIf { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }
    }

    /** One flow's state: its socket, its write queue, its flow control, and whether it is still open. */
    private class OpenFlow(val webSocket: WebSocket) {
        val pressure = FlowPressure()
        val queue = Channel<ByteArray>(Channel.UNLIMITED)

        @Volatile var socket: Socket? = null

        @Volatile var alive = true

        @Volatile var pausedByServer = false
    }

    private companion object {
        const val DEFAULT_DELAI_MS = 5_000
        const val PAUSE_POLL_MS = 20L
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toIntOrNull()
