package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private val relayJson = Json { ignoreUnknownKeys = true }

/**
 * A binary data frame: 4 bytes of flow id (unsigned, big-endian), then the payload.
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
    val stream = ((frame[0].toInt() and 0xFF) shl 24) or
        ((frame[1].toInt() and 0xFF) shl 16) or
        ((frame[2].toInt() and 0xFF) shl 8) or
        (frame[3].toInt() and 0xFF)
    return stream to frame.copyOfRange(RelayProtocol.FLOW_HEADER_BYTES, frame.size)
}

/** A text frame the server sent, read by its `t` field. */
sealed interface ServerFrame {
    /**
     * `{"t":"bienvenue","expire_a":"…","portee":"…"}`: the échéance the server keeps, and the scope
     * it grants (`reseau` by default; `controle` only when the demand asked for it at `hello`).
     */
    data class Bienvenue(val expireA: String, val portee: String = RelayProtocol.PORTEE_RESEAU) : ServerFrame

    /** `{"t":"cmd","id","cmd","args"}`: a command to run; [args] is the object as sent. */
    data class Cmd(val id: String, val cmd: String, val args: JsonObject) : ServerFrame

    /** `{"t":"tcp_close","flux","raison"}`: the server closes a flow. */
    data class TcpClose(val flux: Int, val raison: String) : ServerFrame

    /** `{"t":"pause","flux"}` and `{"t":"reprise","flux"}`: flow control from the server. */
    data class Pause(val flux: Int) : ServerFrame
    data class Reprise(val flux: Int) : ServerFrame

    /** `{"t":"fermer","raison"}`: the server closes the relay; the close follows with 1000. */
    data class Fermer(val raison: String) : ServerFrame

    /** A frame with a `t` we do not know: dropped by the caller, never guessed at. */
    data class Inconnue(val t: String) : ServerFrame
}

/** The server frame of a text message, or null when it is not a JSON object with a `t`. */
fun parseServerFrame(text: String): ServerFrame? {
    val obj = runCatching { relayJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
    val t = obj.string("t") ?: return null
    return when (t) {
        "bienvenue" -> ServerFrame.Bienvenue(
            expireA = obj.string("expire_a") ?: return null,
            portee = obj.string("portee") ?: RelayProtocol.PORTEE_RESEAU,
        )
        "cmd" -> ServerFrame.Cmd(
            id = obj.string("id") ?: return null,
            cmd = obj.string("cmd") ?: return null,
            args = (obj["args"] as? JsonObject) ?: JsonObject(emptyMap()),
        )
        "tcp_close" -> ServerFrame.TcpClose(obj.int("flux") ?: return null, obj.string("raison").orEmpty())
        "pause" -> ServerFrame.Pause(obj.int("flux") ?: return null)
        "reprise" -> ServerFrame.Reprise(obj.int("flux") ?: return null)
        "fermer" -> ServerFrame.Fermer(obj.string("raison").orEmpty())
        else -> ServerFrame.Inconnue(t)
    }
}

/**
 * `{"t":"hello",…}`, the first frame the phone sends. [demande] is the demand id, or null.
 * [capacites] (protocol 2) lists what this phone can do: `reseau`, and `controle` once it can.
 */
fun helloFrame(
    appareil: String,
    versionApp: String,
    demande: String?,
    expireA: String,
    wifi: JsonObject,
    capacites: List<String> = listOf(RelayProtocol.CAP_RESEAU),
): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("t", "hello")
        put("protocole", RelayProtocol.PROTOCOL_VERSION)
        put("appareil", appareil)
        put("version_app", versionApp)
        put("demande", demande?.let { JsonPrimitive(it) } ?: JsonNull)
        put("expire_a", expireA)
        put("wifi", wifi)
        put("capacites", kotlinx.serialization.json.JsonArray(capacites.map { JsonPrimitive(it) }))
    },
)

/** `{"t":"rep","id","ok":true,"resultat"}`: the success reply to a `cmd`. */
fun repOk(id: String, resultat: JsonElement): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("t", "rep")
        put("id", id)
        put("ok", true)
        put("resultat", resultat)
    },
)

/** `{"t":"rep","id","ok":false,"erreur"}`: the failure reply to a `cmd`, with its cause. */
fun repErr(id: String, erreur: String): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("t", "rep")
        put("id", id)
        put("ok", false)
        put("erreur", erreur)
    },
)

/** `{"t":"tcp_close","flux","raison"}`, sent by the phone when a flow ends on its side. */
fun tcpCloseFrame(flux: Int, raison: String): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("t", "tcp_close")
        put("flux", flux)
        put("raison", raison)
    },
)

/** `{"t":"pause"|"reprise","flux"}`: the phone's flow control on a flow. */
fun flowControlFrame(pause: Boolean, flux: Int): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("t", if (pause) "pause" else "reprise")
        put("flux", flux)
    },
)

/** The string value of [key], or null when absent or not a JSON string. Shared by the relay's readers. */
fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The integer value of [key], or null when absent, a string, or not a number. */
fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toIntOrNull()

/**
 * `{"t":"wifi","wifi":<bloc>}`, sent when the Wi-Fi changes under an open WebSocket. An empty block
 * (`{}`) says the phone has no Wi-Fi any more, so the kit does not keep `adb.joignable` from the last hello.
 */
fun wifiFrame(wifi: JsonObject): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("t", "wifi")
        put("wifi", wifi)
    },
)

/** `{"t":"fermer","raison"}`, sent by the phone when the person stops the relay (protocol 2: `arret_titulaire`). */
fun fermerFrame(raison: String): String = relayJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("t", "fermer")
        put("raison", raison)
    },
)
