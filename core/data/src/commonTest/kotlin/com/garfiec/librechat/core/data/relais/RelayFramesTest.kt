package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.JsonPrimitive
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
    fun `a frame shorter than its header is refused`() {
        assertNull(decodeData(byteArrayOf(0, 0, 1)))
    }

    @Test
    fun `text commands are read with their fields`() {
        assertIs<RelayCommand.Hello>(parseCommand("""{"id":"1","cmd":"hello"}"""))
        val open = parseCommand("""{"id":"2","cmd":"tcp_open","hote":"192.168.1.5","port":443}""")
        assertEquals(RelayCommand.TcpOpen("2", "192.168.1.5", 443), open)
        assertEquals(RelayCommand.TcpClose("3", 7), parseCommand("""{"id":"3","cmd":"tcp_close","flux":7}"""))
        assertEquals(RelayCommand.Fermer("4"), parseCommand("""{"id":"4","cmd":"fermer"}"""))
    }

    @Test
    fun `a ping count is kept within 1 and 10`() {
        assertEquals(RelayCommand.Ping("1", "h", 10), parseCommand("""{"id":"1","cmd":"ping","hote":"h","n":99}"""))
        assertEquals(RelayCommand.Ping("1", "h", 3), parseCommand("""{"id":"1","cmd":"ping","hote":"h"}"""))
    }

    @Test
    fun `a malformed command is refused, an unknown one is kept as unknown`() {
        assertNull(parseCommand("not json"))
        assertNull(parseCommand("""{"cmd":"hello"}"""))
        assertNull(parseCommand("""{"id":"1","cmd":"tcp_open","hote":"h","port":70000}"""))
        assertNull(parseCommand("""{"id":"1","cmd":"tcp_open","hote":"h","port":"443"}"""))
        assertEquals(RelayCommand.Unknown("9", "inconnue"), parseCommand("""{"id":"9","cmd":"inconnue"}"""))
    }

    @Test
    fun `replies carry the id and the outcome`() {
        val ok = replyOk("5", JsonPrimitive("fait"))
        assertTrue(ok.contains("\"id\":\"5\"") && ok.contains("\"ok\":true") && ok.contains("\"resultat\":\"fait\""))
        val err = replyErr("6", "refusé")
        assertTrue(err.contains("\"ok\":false") && err.contains("\"erreur\":\"refusé\""))
    }
}
