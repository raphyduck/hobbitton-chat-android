package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.experimental.and

private val relayJson = Json { ignoreUnknownKeys = true }

/**
 * A binary data frame: 4 bytes of flow id (unsigned, big-endian), then the payload (A5). Ids are
 * kept below 2^32; the server chooses them and they grow.
 */
fun encodeData(stream: Int, payload: ByteArray): ByteArray {
    val out = ByteArray(RelayProtocol.FLOW_HEADER_BYTES + payload.size)
    out[0] = (stream ushr 24).toByte()
    out[1] = (stream ushr 16).toByte()
    out[2] = (stream ushr 8).toByte()
    out[3] = stream.toByte()
    payload.copyInto(out, RelayProtocol.FLOW_HEADER_BYTES)
    return out
}

/** The flow id and payload of a binary frame, or null when the frame is shorter than its header. */
fun decodeData(frame: ByteArray): Pair<Int, ByteArray>? {
    if (frame.size < RelayProtocol.FLOW_HEADER_BYTES) return null
    val stream = ((frame[0] and 0xFF.toByte()).toInt() shl 24) or
        ((frame[1] and 0xFF.toByte()).toInt() shl 16) or
        ((frame[2] and 0xFF.toByte()).toInt() shl 8) or
        (frame[3] and 0xFF.toByte()).toInt()
    return stream to frame.copyOfRange(RelayProtocol.FLOW_HEADER_BYTES, frame.size)
}

/** A command the server sent over the text channel, with its fields. */
sealed interface RelayCommand {
    val id: String

    data class Hello(override val id: String) : RelayCommand
    data class WifiInfo(override val id: String) : RelayCommand
    data class WifiScan(override val id: String) : RelayCommand
    data class Ping(override val id: String, val host: String, val count: Int) : RelayCommand
    data class TcpOpen(override val id: String, val host: String, val port: Int) : RelayCommand
    data class TcpClose(override val id: String, val flow: Int) : RelayCommand
    data class TcpPause(override val id: String, val flow: Int) : RelayCommand
    data class TcpReprise(override val id: String, val flow: Int) : RelayCommand
    data class Decouvrir(override val id: String) : RelayCommand
    data class Debit(override val id: String) : RelayCommand
    data class Fermer(override val id: String) : RelayCommand
    data class Unknown(override val id: String, val cmd: String) : RelayCommand
}

/** The command of a text frame, or null when the frame is not a JSON object with an id and a command. */
fun parseCommand(text: String): RelayCommand? {
    val obj = runCatching { relayJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
    val id = obj.string("id") ?: return null
    val cmd = obj.string(RelayProtocol.FIELD_CMD) ?: return null
    return when (cmd) {
        RelayProtocol.CMD_HELLO -> RelayCommand.Hello(id)
        RelayProtocol.CMD_WIFI_INFO -> RelayCommand.WifiInfo(id)
        RelayProtocol.CMD_WIFI_SCAN -> RelayCommand.WifiScan(id)
        RelayProtocol.CMD_PING -> RelayCommand.Ping(
            id,
            host = obj.string("hote") ?: return null,
            count = (obj.int("n") ?: 3).coerceIn(1, 10),
        )
        RelayProtocol.CMD_TCP_OPEN -> RelayCommand.TcpOpen(
            id,
            host = obj.string("hote") ?: return null,
            port = obj.int("port")?.takeIf { it in 1..65535 } ?: return null,
        )
        RelayProtocol.CMD_TCP_CLOSE -> RelayCommand.TcpClose(id, obj.int("flux") ?: return null)
        RelayProtocol.CMD_TCP_PAUSE -> RelayCommand.TcpPause(id, obj.int("flux") ?: return null)
        RelayProtocol.CMD_TCP_REPRISE -> RelayCommand.TcpReprise(id, obj.int("flux") ?: return null)
        RelayProtocol.CMD_DECOUVRIR -> RelayCommand.Decouvrir(id)
        RelayProtocol.CMD_DEBIT -> RelayCommand.Debit(id)
        RelayProtocol.CMD_FERMER -> RelayCommand.Fermer(id)
        else -> RelayCommand.Unknown(id, cmd)
    }
}

/** A success reply `{id, ok:true, resultat}` (A4). */
fun replyOk(id: String, resultat: JsonElement): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("id", id)
        put("ok", true)
        put("resultat", resultat)
    },
)

/** A failure reply `{id, ok:false, erreur}` (A4). */
fun replyErr(id: String, message: String): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("id", id)
        put("ok", false)
        put("erreur", message)
    },
)

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toIntOrNull()
