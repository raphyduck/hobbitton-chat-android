package com.garfiec.librechat.core.model.engine

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The Agent engine (OpenCode) — not LibreChat. Its wire shapes come from the engine's own OpenAPI
 * document, versioned server-side as `clients/openapi.json`; these classes cover the eight routes
 * the Tasks tab actually uses, out of 162.
 *
 * Two traps are baked into the types below, both learned the hard way while the server-side
 * scheduler was written against this same API:
 *
 *  * a session's permissions are a **list** of rules, not a map — posting a map returns 400 with no
 *    hint as to which field is wrong;
 *  * there is **no per-session status route**. [EngineSessionStatus] is what `GET /session/status`
 *    returns for *every* active session at once, keyed by id, and a session that is absent from
 *    that map is idle — which is indistinguishable from "never started" unless you also read the
 *    messages. See [EngineMessageInfo.error].
 */
@Serializable
data class EngineSession(
    val id: String,
    val title: String? = null,
    val version: String? = null,
    val time: EngineTime? = null,
    /**
     * What this session is currently allowed to touch — the same ruleset `PATCH /session/{id}`
     * takes, read back.
     *
     * `GET /session` (the list) does not carry it in practice, hence the default: only
     * `GET /session/{id}` is worth asking. It is the **only** place a live session's grants are
     * written, which is what lets the conversation say how many connectors it has instead of
     * assuming none — the chip read « No connector » on every session until 30/08/2026, because the
     * screen had nothing but its own empty set to go on.
     */
    val permission: List<EnginePermissionRule> = emptyList(),
)

@Serializable
data class EngineTime(
    val created: Long? = null,
    val updated: Long? = null,
    val completed: Long? = null,
)

/**
 * One permission rule. `permission` is a tool name pattern (`bash`, `edit`, `memoire_*`, `*`),
 * `pattern` narrows it further (`*` for all), `action` is `allow`, `ask` or `deny`.
 *
 * Order does not decide the outcome — the engine takes the most specific match — so a rule list
 * always opens with a `*` → `deny` catch-all and adds the connectors the mission is allowed.
 */
@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class EnginePermissionRule(
    val permission: String,
    // ALWAYS on the wire, even though it equals its default: the engine's `POST /session` validates
    // each rule as `{permission, pattern, action}` and rejects the whole request with a bare 400
    // `{"_tag":"BadRequest"}` when `pattern` is absent (verified against the live engine 28/08/2026).
    // The app's Json is `encodeDefaults = false`, so without this annotation the default `"*"` is
    // dropped and EVERY mission launch fails — the rules this app wrote (it wrote them until 10/11/2026;
    // it only reads them now) carried at least the deny-all rule with the default pattern, so
    // createSession never once succeeded from the app.
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val pattern: String = "*",
    val action: String,
)

@Serializable
data class EngineModelRef(
    @SerialName("providerID") val providerId: String,
    @SerialName("modelID") val modelId: String,
)

/**
 * An entry of the `GET /session/status` map. `type` is the engine's own vocabulary — `idle`,
 * `running`, `retry`… — and the shape carries whatever the state needs, so everything past `type`
 * is optional by construction.
 */
@Serializable
data class EngineSessionStatus(
    val type: String,
    val message: String? = null,
    val attempt: Int? = null,
)

@Serializable
data class EngineMessage(
    val info: EngineMessageInfo,
    val parts: List<EnginePart> = emptyList(),
)

@Serializable
data class EngineMessageInfo(
    val id: String,
    @SerialName("sessionID") val sessionId: String? = null,
    val role: String,
    val time: EngineTime? = null,
    val agent: String? = null,
    /** The agent's name on an assistant message of an engine that predates `agent`. */
    val mode: String? = null,
    val tokens: EngineTokens? = null,
    val cost: Double? = null,
    /**
     * Which model actually answered this turn. Measured on the live engine 30/08/2026: every
     * assistant `info` carries both (`kimi-k3` / `hobbitton-gateway`), and they are the only place
     * the truth is written — the session's model can be changed per message, so a chip built from
     * the deployment's catalogue default names a model the session may never have run on.
     */
    @SerialName("modelID") val modelId: String? = null,
    @SerialName("providerID") val providerId: String? = null,
    /**
     * A failed model call does not crash the session: the engine files the error here and lets the
     * session fall idle within milliseconds. Reading only the status map therefore reports success
     * for a mission that never spoke to a model — the exact failure that silently swallowed a
     * nightly run on 21/08/2026 (server-side D-032).
     */
    val error: EngineError? = null,
    /**
     * True on the assistant message that holds a compaction's summary (25/10/2026): the engine
     * resumes the whole conversation in it when the context nears the model's window, and the
     * next turns read the summary instead of the history. The conversation shows a one-line
     * notice in its place, not the summary.
     *
     * On a **user** message the same key is an object, the turn's summary of its file changes
     * (`{"diffs": []}`, written when the turn ends). Read as a boolean it refused the whole
     * transcript (25/10/2026: every conversation with a finished turn opened on « Something went
     * wrong », the evening the flag shipped), so anything but a boolean reads as « not a summary ».
     */
    @Serializable(with = SummaryFlagSerializer::class)
    val summary: Boolean? = null,
)

/**
 * `summary` as the engine writes it on a message: `true` on a compaction's summary (an assistant
 * message), an object of diffs on a user message, absent elsewhere. Only the boolean is a flag;
 * everything else is null.
 */
object SummaryFlagSerializer : KSerializer<Boolean?> {
    override val descriptor: SerialDescriptor = Boolean.serializer().nullable.descriptor

    override fun deserialize(decoder: Decoder): Boolean? {
        val json = decoder as? JsonDecoder ?: return decoder.decodeNullableSerializableValue(Boolean.serializer())
        return (json.decodeJsonElement() as? JsonPrimitive)?.booleanOrNull
    }

    override fun serialize(encoder: Encoder, value: Boolean?) {
        if (value == null) encoder.encodeNull() else encoder.encodeBoolean(value)
    }
}

@Serializable
data class EngineError(
    val name: String? = null,
    val data: EngineErrorData? = null,
)

@Serializable
data class EngineErrorData(
    val message: String? = null,
)

@Serializable
data class EngineTokens(
    val input: Long = 0,
    val output: Long = 0,
    val reasoning: Long = 0,
    val cache: EngineCacheTokens? = null,
) {
    /** What the mission actually consumed, cache included — the number a budget is compared to. */
    val total: Long
        get() = input + output + reasoning + (cache?.read ?: 0) + (cache?.write ?: 0)
}

@Serializable
data class EngineCacheTokens(
    val read: Long = 0,
    val write: Long = 0,
)

@Serializable
data class EnginePart(
    val id: String? = null,
    val type: String,
    val text: String? = null,
    val tool: String? = null,
    /** Ties a tool part to the call it reports on; the same id appears on the live feed. */
    @SerialName("callID") val callId: String? = null,
    /**
     * How the call ended. Absent while it is still being assembled — which is why a transcript can
     * legitimately show a tool with no status, and why the chat must not read that as a success.
     */
    val state: EngineToolState? = null,
    /** A `type = "file"` part: what kind of file, its bytes as a data URL, and its name if any. */
    val mime: String? = null,
    val url: String? = null,
    val filename: String? = null,
    /**
     * A text the model reads and nobody wrote (19/10/2026): the scheduler's ceiling notice in a
     * conversation, the engine's own file readings. Not shown.
     */
    val synthetic: Boolean = false,
)

/**
 * A tool call's outcome, as `GET /session/{id}/message` returns it.
 *
 * Measured 30/08/2026 over 112 real calls: `status` is "completed" or "error"; `input` is the
 * argument object the model passed; `output` is the tool's answer, 27 to 51 425 characters with a
 * median of 760. `title` exists on the wire and was **empty on all 112**, so nothing is built on it.
 */
@Serializable
data class EngineToolState(
    val status: String? = null,
    /** Whatever the tool takes — every tool has its own keys, so this stays untyped. */
    val input: JsonElement? = null,
    val output: String? = null,
    /**
     * Files the tool handed back with its answer (19/10/2026): a page rendered as an image, a
     * document. They are content for the person, not process, so the conversation shows them.
     */
    val attachments: List<EngineFileAttachment> = emptyList(),
)

/** A file riding on a tool's answer: its type, its bytes as a data URL, and its name if any. */
@Serializable
data class EngineFileAttachment(
    val mime: String? = null,
    val url: String? = null,
    val filename: String? = null,
)
