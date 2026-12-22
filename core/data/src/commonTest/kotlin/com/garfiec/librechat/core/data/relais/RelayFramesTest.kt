package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RelayFramesTest {

    @Test
    fun `a data frame round-trips its flow id big-endian`() {
        val payload = byteArrayOf(1, 2, 3)
        val frame = encodeData(0x01020304, payload)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 1, 2, 3), frame)
        val (stream, body) = decodeData(frame)!!
        assertEquals(0x01020304, stream)
        assertContentEquals(payload, body)
    }

    @Test
    fun `a flow id above 2^31 stays unsigned`() {
        val frame = encodeData(0x80000000.toInt(), ByteArray(0))
        assertEquals(0x80000000.toInt(), decodeData(frame)!!.first)
    }

    @Test
    fun `flow ids from 127 to 65535 round-trip, the byte above 0x7F included`() {
        for (id in listOf(127, 128, 255, 256, 384, 65535)) {
            val (stream, body) = decodeData(encodeData(id, byteArrayOf(9)))!!
            assertEquals(id, stream, "flux $id")
            assertContentEquals(byteArrayOf(9), body, "flux $id")
        }
    }

    @Test
    fun `a flow id whose low byte is 0x80 reads as 128, not -128`() {
        assertEquals(128, decodeData(byteArrayOf(0, 0, 0, 0x80.toByte()))!!.first)
    }

    @Test
    fun `a frame shorter than its header is refused`() {
        assertNull(decodeData(byteArrayOf(0, 0, 1)))
    }

    @Test
    fun `server frames are read by their t field`() {
        assertEquals(
            ServerFrame.Bienvenue("2026-12-09T12:00:00Z"),
            parseServerFrame("""{"t":"bienvenue","expire_a":"2026-12-09T12:00:00Z"}"""),
        )
        assertEquals(
            ServerFrame.TcpClose(7, "fin"),
            parseServerFrame("""{"t":"tcp_close","flux":7,"raison":"fin"}"""),
        )
        assertEquals(ServerFrame.Pause(3), parseServerFrame("""{"t":"pause","flux":3}"""))
        assertEquals(ServerFrame.Reprise(3), parseServerFrame("""{"t":"reprise","flux":3}"""))
        assertEquals(ServerFrame.Fermer("remplace"), parseServerFrame("""{"t":"fermer","raison":"remplace"}"""))
    }

    @Test
    fun `a cmd keeps its id, its name and its args`() {
        val frame = parseServerFrame("""{"t":"cmd","id":"c17","cmd":"ping","args":{"hote":"192.168.1.1","nombre":2}}""")
        assertIs<ServerFrame.Cmd>(frame)
        assertEquals("c17", frame.id)
        assertEquals("ping", frame.cmd)
        assertEquals(JsonPrimitive("192.168.1.1"), frame.args["hote"])
    }

    @Test
    fun `a frame without a t, or of an unknown t, is not taken as a command`() {
        assertNull(parseServerFrame("not json"))
        assertNull(parseServerFrame("""{"id":"1","cmd":"hello"}"""))
        assertEquals(ServerFrame.Inconnue("autre"), parseServerFrame("""{"t":"autre"}"""))
    }

    @Test
    fun `the hello carries the protocol, the demand and the wifi block`() {
        val wifi = buildJsonObject { put("ssid", "Maison") }
        val hello = helloFrame("Pixel 8", "1.42", "d-1", "2026-12-09T12:00:00Z", wifi)
        assertTrue(hello.contains("\"t\":\"hello\""))
        assertTrue(hello.contains("\"protocole\":2"))
        assertTrue(hello.contains("\"demande\":\"d-1\""))
        assertTrue(hello.contains("\"wifi\":{\"ssid\":\"Maison\"}"))
    }

    @Test
    fun `the hello lists the capabilities, the network one by default`() {
        val hello = helloFrame("Pixel 8", "1.42", null, "2026-12-09T12:00:00Z", buildJsonObject {})
        assertTrue(hello.contains("\"capacites\":[\"reseau\"]"))
        val avecControle = helloFrame(
            "Pixel 8", "1.42", null, "2026-12-09T12:00:00Z", buildJsonObject {},
            capacites = listOf("reseau", "controle"),
        )
        assertTrue(avecControle.contains("\"capacites\":[\"reseau\",\"controle\"]"))
    }

    @Test
    fun `a bienvenue without portee is the network scope, a controle one is read`() {
        val reseau = parseServerFrame("""{"t":"bienvenue","expire_a":"2026-12-09T12:00:00Z"}""")
        assertEquals(ServerFrame.Bienvenue("2026-12-09T12:00:00Z", "reseau"), reseau)
        val controle = parseServerFrame("""{"t":"bienvenue","expire_a":"2026-12-09T12:00:00Z","portee":"controle"}""")
        assertEquals(ServerFrame.Bienvenue("2026-12-09T12:00:00Z", "controle"), controle)
    }

    @Test
    fun `a hello without a demand says so with null`() {
        val hello = helloFrame("Pixel 8", "1.42", null, "2026-12-09T12:00:00Z", buildJsonObject {})
        assertTrue(hello.contains("\"demande\":null"))
    }

    @Test
    fun `replies carry the t, the id and the outcome`() {
        val ok = repOk("c17", JsonPrimitive("fait"))
        assertTrue(ok.contains("\"t\":\"rep\"") && ok.contains("\"id\":\"c17\"") && ok.contains("\"ok\":true") && ok.contains("\"resultat\":\"fait\""))
        val err = repErr("c17", "refusé")
        assertTrue(err.contains("\"ok\":false") && err.contains("\"erreur\":\"refusé\""))
    }

    @Test
    fun `the phone's flow frames are typed as the contract`() {
        assertTrue(tcpCloseFrame(4, "distant").contains("\"t\":\"tcp_close\""))
        assertTrue(flowControlFrame(pause = true, flux = 4).contains("\"t\":\"pause\""))
        assertTrue(flowControlFrame(pause = false, flux = 4).contains("\"t\":\"reprise\""))
    }


    @Test
    fun `a binary frame shorter than its id is refused, one of exactly its id is an empty payload`() {
        assertNull(decodeData(byteArrayOf(0, 0, 0)))
        val (stream, body) = decodeData(byteArrayOf(0, 0, 0, 9))!!
        assertEquals(9, stream)
        assertEquals(0, body.size)
    }

    @Test
    fun `a flow id with its top bit set is read unsigned on the way back`() {
        val frame = encodeData(-1, byteArrayOf(7))
        assertEquals(-1, decodeData(frame)!!.first)
        assertContentEquals(byteArrayOf(7), decodeData(frame)!!.second)
    }

    @Test
    fun `a tcp_close without a raison keeps an empty one, a cmd without args gets an empty object`() {
        assertEquals(ServerFrame.TcpClose(5, ""), parseServerFrame("""{"t":"tcp_close","flux":5}"""))
        val cmd = parseServerFrame("""{"t":"cmd","id":"c1","cmd":"wifi_info"}""") as ServerFrame.Cmd
        assertEquals(0, cmd.args.size)
    }

    @Test
    fun `a flow frame without its flux is not taken`() {
        assertNull(parseServerFrame("""{"t":"pause"}"""))
        assertNull(parseServerFrame("""{"t":"tcp_close","raison":"x"}"""))
        assertNull(parseServerFrame("""{"t":"cmd","cmd":"ping"}"""))
    }

    @Test
    fun `a flux sent as a string is not read as a number`() {
        assertNull(parseServerFrame("""{"t":"pause","flux":"3"}"""))
    }

    @Test
    fun `the hello carries an empty wifi block as an object, not as a string`() {
        val hello = helloFrame("Pixel 8", "1.42", null, "2026-12-09T12:00:00Z", buildJsonObject {})
        assertTrue(hello.contains("\"wifi\":{}"))
    }

    @Test
    fun `a wifi frame carries its block, an empty one as an object`() {
        val lost = wifiFrame(buildJsonObject {})
        assertEquals("""{"t":"wifi","wifi":{}}""", lost)
        val back = wifiFrame(buildJsonObject { put("ssid", "Maison") })
        assertEquals("""{"t":"wifi","wifi":{"ssid":"Maison"}}""", back)
    }

    @Test
    fun `the wifi frame and the hello carry adb_port as a number and adb_actif as a boolean`() {
        val wifi = withAdb(buildJsonObject { put("ssid", "Maison") }, 37123, true)
        val frame = wifiFrame(wifi)
        assertTrue(frame.contains("\"adb_port\":37123"))
        assertTrue(frame.contains("\"adb_actif\":true"))
        val hello = helloFrame("Pixel 8", "1.42", null, "2026-12-09T12:00:00Z", wifi)
        assertTrue(hello.contains("\"adb_port\":37123"))
        assertTrue(hello.contains("\"adb_actif\":true"))
    }
}
