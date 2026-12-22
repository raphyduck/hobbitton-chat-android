package com.garfiec.librechat.relais

import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.core.data.relais.ServerFrame
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * [RelayFlows] on real sockets and real threads, without Android. The fake network resolves `nas` to
 * 192.168.1.10 and connects every flow to a loopback [ServerSocket]: the « peer » of the tests is the
 * accepted side. The WebSocket is a recorder that keeps every text and binary frame the phone sends.
 */
class RelayFlowsTest {

    private lateinit var server: ServerSocket
    private lateinit var scope: CoroutineScope
    private lateinit var ws: RecordingWebSocket
    private lateinit var network: LoopbackFlowNetwork
    private lateinit var flows: RelayFlows

    @Before
    fun setUp() {
        // Small kernel buffers: a peer that never reads fills them fast, so the write queue grows (case g).
        server = ServerSocket().apply {
            receiveBufferSize = SMALL_BUFFER_BYTES
            bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 8)
            soTimeout = ACCEPT_TIMEOUT_MS
        }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        ws = RecordingWebSocket()
        network = LoopbackFlowNetwork(server.localPort)
        flows = RelayFlows(scope, network)
    }

    @After
    fun tearDown() {
        flows.closeAll()
        scope.cancel()
        server.close()
    }

    @Test
    fun `tcp_open replies with the resolved LAN address`() {
        val reply = open(flux = 1, host = "nas", port = 445)
        accept()

        assertThat(reply["ok"]!!.jsonPrimitive.content).isEqualTo("true")
        assertThat(reply["resultat"]!!.jsonObject["ip"]!!.jsonPrimitive.content).isEqualTo("192.168.1.10")
    }

    @Test
    fun `tcp_open whose connect fails replies with its message`() {
        network.failure = java.io.IOException("connect failed: EPERM")

        val reply = open(flux = 9, host = "nas", port = 445)

        assertThat(reply["ok"]!!.jsonPrimitive.content).isEqualTo("false")
        assertThat(reply["erreur"]!!.jsonPrimitive.content).contains("EPERM")
    }

    @Test
    fun `bytes pass both ways, framed by the flow id`() {
        open(flux = 7, host = "nas", port = 445)
        val peer = accept()

        flows.write(ws, 7, "du serveur".toByteArray())
        assertThat(peer.readExactly("du serveur".length).toString(Charsets.UTF_8)).isEqualTo("du serveur")

        peer.getOutputStream().write("vers le serveur".toByteArray())
        peer.getOutputStream().flush()
        ws.awaitBinaryBytes("vers le serveur".length + FLUX_HEADER_BYTES)

        val received = ws.binaryBytes()
        assertThat(received.subList(0, FLUX_HEADER_BYTES)).containsExactly(0.toByte(), 0.toByte(), 0.toByte(), 7.toByte()).inOrder()
        assertThat(String(received.drop(FLUX_HEADER_BYTES).toByteArray(), Charsets.UTF_8)).isEqualTo("vers le serveur")
    }

    @Test
    fun `two simultaneous flows do not mix their data`() {
        open(flux = 1, host = "nas", port = 445)
        val peer1 = accept()
        open(flux = 2, host = "nas", port = 445)
        val peer2 = accept()

        peer1.getOutputStream().write("alpha".toByteArray())
        peer1.getOutputStream().flush()
        peer2.getOutputStream().write("bravo".toByteArray())
        peer2.getOutputStream().flush()
        ws.awaitBinaryBytes(2 * FLUX_HEADER_BYTES + "alpha".length + "bravo".length)

        val byFlux = ws.binaries.groupBy { fluxOf(it) }.mapValues { (_, frames) ->
            frames.joinToString("") { String(it.toByteArray().copyOfRange(FLUX_HEADER_BYTES, it.size), Charsets.UTF_8) }
        }
        assertThat(byFlux).containsExactly(1, "alpha", 2, "bravo")

        flows.write(ws, 2, "pour deux".toByteArray())
        flows.write(ws, 1, "pour un".toByteArray())
        assertThat(peer2.readExactly("pour deux".length).toString(Charsets.UTF_8)).isEqualTo("pour deux")
        assertThat(peer1.readExactly("pour un".length).toString(Charsets.UTF_8)).isEqualTo("pour un")
    }

    @Test
    fun `a remote close sends exactly one tcp_close`() {
        open(flux = 3, host = "nas", port = 445)
        accept().close()

        ws.awaitTexts { it.contains("\"t\":\"tcp_close\"") }
        ws.assertNoNewTextAfter(QUIET_MS)
        assertThat(ws.texts.filter { it.contains("tcp_close") }).hasSize(1)
        assertThat(ws.texts.single { it.contains("tcp_close") }).contains("\"flux\":3")
    }

    @Test
    fun `a tcp_close from the server sends no frame back`() {
        open(flux = 4, host = "nas", port = 445)
        accept()

        flows.close(4)

        ws.assertNoNewTextAfter(QUIET_MS)
        assertThat(ws.texts).isEmpty()
        assertThat(ws.binaries).isEmpty()
    }

    @Test
    fun `an address off the LAN is refused without connecting`() {
        network.resolution["evil"] = listOf(InetAddress.getByName("8.8.8.8"))

        val reply = open(flux = 5, host = "evil", port = 80)

        assertThat(reply["ok"]!!.jsonPrimitive.content).isEqualTo("false")
        assertThat(network.connects).isEqualTo(0)
    }

    @Test
    fun `writes with no reader send a single pause`() {
        open(flux = 6, host = "nas", port = 445)
        accept() // the peer accepts and never reads

        // The phone counts the bytes still queued, and the kernel absorbs a little of what is written:
        // 513 KiB alone may not cross the mark. Two MiB always do, and the pause must come exactly once.
        val chunk = ByteArray(CHUNK_BYTES)
        repeat(TOTAL_WRITE_BYTES / CHUNK_BYTES) { flows.write(ws, 6, chunk) }

        ws.awaitTexts { it.contains("\"t\":\"pause\"") }
        ws.assertNoNewTextAfter(QUIET_MS)
        assertThat(ws.texts.count { it.contains("\"t\":\"pause\"") }).isEqualTo(1)
    }

    @Test
    fun `a full send queue holds the reader until it drains`() {
        open(flux = 8, host = "nas", port = 445)
        val peer = accept()

        // Au-dessus du seuil : la file d'envoi est pleine, le lecteur ne lit pas le TCP.
        ws.queued = RelayProtocol.SEND_QUEUE_HIGH_BYTES + 1L
        peer.getOutputStream().write("retenu".toByteArray())
        peer.getOutputStream().flush()
        Thread.sleep(QUIET_MS)
        assertThat(ws.binaries).isEmpty()

        // Sous le seuil : les octets retenus partent.
        ws.queued = 0L
        ws.awaitBinaryBytes("retenu".length + FLUX_HEADER_BYTES)
        assertThat(String(ws.binaryBytes().drop(FLUX_HEADER_BYTES).toByteArray(), Charsets.UTF_8)).isEqualTo("retenu")
    }

    // --- helpers ---

    /** Sends `tcp_open` and returns the reply the phone wrote, parsed. */
    private fun open(flux: Int, host: String, port: Int): JsonObject {
        val cmd = ServerFrame.Cmd(
            id = "c$flux",
            cmd = "tcp_open",
            args = buildJsonObject {
                put("flux", flux)
                put("hote", host)
                put("port", port)
                put("delai_ms", CONNECT_TIMEOUT_MS)
            },
        )
        return Json.parseToJsonElement(flows.open(ws, cmd)).jsonObject
    }

    /** The loopback connection a flow made, within the accept timeout. */
    private fun accept(): Socket = server.accept()

    private fun fluxOf(frame: ByteString): Int {
        val b = frame.toByteArray()
        return ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
    }

    /** Reads exactly [n] bytes from the peer's side, within the connect timeout. */
    private fun Socket.readExactly(n: Int): ByteArray {
        soTimeout = CONNECT_TIMEOUT_MS
        val out = ByteArray(n)
        var read = 0
        val input = getInputStream()
        while (read < n) {
            val r = input.read(out, read, n - read)
            check(r >= 0) { "le flux s'est fermé après $read octets" }
            read += r
        }
        return out
    }

    private companion object {
        const val SMALL_BUFFER_BYTES = 16 * 1024
        const val CHUNK_BYTES = 16 * 1024
        const val TOTAL_WRITE_BYTES = 2 * 1024 * 1024
        const val FLUX_HEADER_BYTES = 4
        const val ACCEPT_TIMEOUT_MS = 2_000
        const val CONNECT_TIMEOUT_MS = 2_000
        const val QUIET_MS = 300L
    }

    /**
     * The network of the tests: `nas` resolves to a LAN address, `evil` to whatever a test sets; every
     * connect goes to the loopback server, so the flow runs on a real socket.
     */
    private class LoopbackFlowNetwork(private val loopbackPort: Int) : FlowNetwork {
        val resolution = mutableMapOf<String, List<InetAddress>>(
            "nas" to listOf(InetAddress.getByName("192.168.1.10")),
        )

        @Volatile
        var connects = 0

        /** When set, [connect] throws it instead of connecting. */
        @Volatile
        var failure: java.io.IOException? = null

        override fun resolve(host: String): List<InetAddress> =
            resolution[host] ?: throw UnknownHostException(host)

        override fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket {
            connects++
            failure?.let { throw it }
            val target = InetSocketAddress(InetAddress.getLoopbackAddress(), loopbackPort)
            return Socket().apply {
                sendBufferSize = SMALL_BUFFER_BYTES
                connect(target, timeoutMs)
            }
        }

        private companion object {
            const val SMALL_BUFFER_BYTES = 16 * 1024
        }
    }
}

/**
 * The phone's side of the relay socket in tests. Records every text and binary frame, and offers bounded
 * waits (2 s) so an assertion never hangs.
 */
private class RecordingWebSocket : WebSocket {
    val texts = CopyOnWriteArrayList<String>()
    val binaries = CopyOnWriteArrayList<ByteString>()

    fun binaryBytes(): List<Byte> = binaries.flatMap { it.toByteArray().toList() }

    fun awaitBinaryBytes(total: Int) = awaitUntil { binaryBytes().size >= total }

    fun awaitTexts(predicate: (String) -> Boolean) = awaitUntil { texts.any(predicate) }

    /** Asserts that no text frame arrives within [quietMs]. */
    fun assertNoNewTextAfter(quietMs: Long) {
        val before = texts.size
        Thread.sleep(quietMs)
        check(texts.size == before) { "trames inattendues : ${texts.drop(before)}" }
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "trames attendues dans les 2 s : texts=$texts" }
            Thread.sleep(10)
        }
    }

    override fun request(): Request = Request.Builder().url("wss://agent.test/relais").build()

    /** The bytes the phone still has to send: set by a test to hold the reader back (case h). */
    @Volatile var queued = 0L

    override fun queueSize(): Long = queued

    override fun send(text: String): Boolean {
        texts += text
        return true
    }

    override fun send(bytes: ByteString): Boolean {
        binaries += bytes
        return true
    }

    override fun close(code: Int, reason: String?): Boolean = true

    override fun cancel() = Unit
}
