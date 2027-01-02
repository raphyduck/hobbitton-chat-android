package com.garfiec.librechat.core.data.engine

import com.garfiec.librechat.core.data.relais.RelayProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * What the server pushes (19/10/2026): a decision waiting for the person in a conversation the
 * scheduler opened, or a question an agent asked. Published on the scheduler's ntfy topic, which
 * the app follows itself (the person installs and configures nothing).
 */
data class PushMessage(
    /** ntfy's id: the stream resumes after it. */
    val id: String,
    val title: String,
    val text: String,
    /** The conversation to open, from the notification's link; null when it names none. */
    val sessionId: String?,
    val kind: PushKind,
    /**
     * The page a tap opens instead of a conversation (11/11/2026: [PushKind.SSH], the approval
     * page of a session SSH waiting on the person); an `https:` link only, else null.
     */
    val link: String? = null,
    /** The raw `Click` of the message, whatever its scheme: a relay demand reads its own deep link here. */
    val click: String? = null,
    /** ntfy's publication time, in epoch seconds; null when the line carries none. */
    val time: Long? = null,
    /**
     * An urgent alert (01/01/2027): the tag `urgent` asks for the alarm sound. Read beside the kind,
     * never as one, so the versions already published keep their kinds.
     */
    val urgent: Boolean = false,
    /** The alert's expiry, in epoch ms, from the tag `exp-<epoch seconds>`; null when it has none. */
    val expiresAtMs: Long? = null,
    /**
     * For a cancellation ([PushKind.ANNULATION]) only: the ntfy id of the urgent alert it withdraws,
     * from the tag `annule-<id>`; null when the tag is absent or empty. [id] stays the cancellation's
     * own id, and is never the alert's.
     */
    val cancelsId: String? = null,
)

/**
 * [SSH] (11/11/2026, Raphaël: « il ne m'informe jamais qu'il y a une session en attente »): a
 * session asked for SSH through the annuaire and waits for the person's approval, which is given
 * on the SSH connector's own page, with the passkey.
 */
enum class PushKind { DECISION, QUESTION, SSH, RELAIS_LAN, TELEPHONE_CONTROLE, ANNULATION, OTHER }

private val ntfyJson = Json { ignoreUnknownKeys = true }

/**
 * One line of ntfy's JSON stream, or null for anything but a message (`open`, `keepalive`) or a
 * line that is not JSON. The kind travels as a tag (`decision`, `question`), the conversation as
 * the click link (`at.hobbitton.chat://conversation/<session>`).
 */
fun parsePushLine(line: String): PushMessage? {
    val frame = runCatching { ntfyJson.parseToJsonElement(line).jsonObject }.getOrNull() ?: return null
    if (frame.text("event") != "message") return null
    val id = frame.text("id") ?: return null
    val tags = (frame["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    val kind = when {
        // A cancellation (kit PR #732) is read first: even a malformed one must never show as an alert.
        CANCEL_TAG in tags -> PushKind.ANNULATION
        // The relay's demand (09/12/2026, A1) is read before the others: its tag is its own.
        RelayProtocol.PUSH_TAG in tags -> PushKind.RELAIS_LAN
        // The control demand (protocol 2) has its own tag, read before the generic ones.
        RelayProtocol.CONTROL_PUSH_TAG in tags -> PushKind.TELEPHONE_CONTROLE
        "decision" in tags -> PushKind.DECISION
        "question" in tags -> PushKind.QUESTION
        "ssh" in tags -> PushKind.SSH
        else -> PushKind.OTHER
    }
    val click = frame.text("click")
    return PushMessage(
        id = id,
        title = frame.text("title").orEmpty(),
        text = frame.text("message").orEmpty(),
        sessionId = click?.let(::sessionOfConversationUri),
        kind = kind,
        link = click?.takeIf { it.startsWith("https://") && it.none(Char::isWhitespace) },
        click = click,
        time = (frame["time"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull(),
        // A cancellation is never an urgent alert, whatever its other tags: it cannot ring nor be acknowledged.
        urgent = kind != PushKind.ANNULATION && URGENT_TAG in tags,
        expiresAtMs = tags.firstNotNullOfOrNull(::expiryOfTag),
        cancelsId = if (kind == PushKind.ANNULATION) tags.firstNotNullOfOrNull(::cancelledIdOfTag) else null,
    )
}

/** The tag of a cancellation (kit PR #732): it withdraws the urgent alert named by [CANCELLED_PREFIX]. */
const val CANCEL_TAG = "annulation"

/** The prefix of a cancellation's tag, `annule-<id>`, where `<id>` is the ntfy id of the alert. */
private const val CANCELLED_PREFIX = "annule-"

/** The alert id a tag names, kept as sent (case and dashes); null for any other tag or an empty id. */
internal fun cancelledIdOfTag(tag: String): String? {
    if (!tag.startsWith(CANCELLED_PREFIX)) return null
    return tag.removePrefix(CANCELLED_PREFIX).takeIf { it.isNotEmpty() }
}

/** The tag of an urgent alert (01/01/2027). */
const val URGENT_TAG = "urgent"

/** The prefix of an alert's expiry tag, `exp-<epoch seconds>`. */
private const val EXPIRY_PREFIX = "exp-"

/** The expiry a tag names, in epoch ms; null for any other tag or a value that is not a number. */
internal fun expiryOfTag(tag: String): Long? {
    if (!tag.startsWith(EXPIRY_PREFIX)) return null
    return tag.removePrefix(EXPIRY_PREFIX).toLongOrNull()?.takeIf { it > 0 }?.times(MILLIS_PER_SECOND)
}

/** What the app does with one push (01/01/2027, the table of [pushRoute]). */
enum class PushRoute {
    /** A push as today: [shouldNotifyPush] decides whether it becomes a notification. */
    ORDINARY,

    /** An urgent alert: the alarm sound, repeated by the ringer. */
    RING,

    /** An urgent alert the person is looking at: a chime, no alarm. */
    CHIME,

    /** An urgent alert that can no longer ring (expired or too old): posted silently, acknowledged. */
    SILENT,

    /** Nothing: the sound is off, or the alert was already handled. */
    NONE,
}

/**
 * Where one push goes (01/01/2027). An urgent alert is read with the settings: with the urgent
 * alerts off it is an ordinary push; already handled (by its id), it does nothing. A non-urgent
 * push is ordinary while the sound is on, nothing when it is off.
 */
fun pushRoute(
    message: PushMessage,
    soundOn: Boolean,
    urgentOn: Boolean,
    looking: Boolean,
    alreadyRung: Boolean,
    nowMs: Long,
): PushRoute {
    if (message.urgent && alreadyRung) return PushRoute.NONE
    if (!message.urgent || !urgentOn) return if (soundOn) PushRoute.ORDINARY else PushRoute.NONE
    if (!shouldRingUrgent(message, nowMs)) return PushRoute.SILENT
    if (looking) return PushRoute.CHIME
    return PushRoute.RING
}

/** An urgent alert is not rung once it expires, nor once it is older than [URGENT_MAX_AGE_MS]. */
const val URGENT_MAX_AGE_MS = 10 * 60_000L

/**
 * Whether an urgent alert still rings at [nowMs] (01/01/2027): it must be urgent, not past its
 * expiry, and published less than [URGENT_MAX_AGE_MS] ago (an old one replayed by the stream after a
 * reconnection does not ring). With no date the alert is treated as too old to ring.
 */
fun shouldRingUrgent(message: PushMessage, nowMs: Long): Boolean {
    if (!message.urgent) return false
    val expiry = message.expiresAtMs
    if (expiry != null && nowMs >= expiry) return false
    val published = message.time?.times(MILLIS_PER_SECOND) ?: return false
    return nowMs - published < URGENT_MAX_AGE_MS
}

/**
 * Whether a relay demand is still worth answering (point 8): published less than
 * [RelayProtocol.DEMAND_TTL_S] seconds before [nowMs], and not with an unknown date. An old demand
 * replayed by the stream (after a reconnection) must not open a notification.
 */
fun isFreshDemand(timeS: Long?, nowMs: Long): Boolean {
    if (timeS == null) return false
    val age = nowMs / MILLIS_PER_SECOND - timeS
    return age <= RelayProtocol.DEMAND_TTL_S
}

/**
 * When a relay demand expires, in epoch ms (14/12/2026): its publication plus [RelayProtocol.DEMAND_TTL_S],
 * not the moment it is shown. Null without a date (see [isFreshDemand]).
 */
fun demandExpiresAtMs(timeS: Long?): Long? = timeS?.let { (it + RelayProtocol.DEMAND_TTL_S) * MILLIS_PER_SECOND }

private const val MILLIS_PER_SECOND = 1_000L

/** [sessionOfConversationLink] for a link written out as one string. */
fun sessionOfConversationUri(uri: String): String? {
    val scheme = uri.substringBefore("://", missingDelimiterValue = "")
    val rest = uri.substringAfter("://", missingDelimiterValue = "")
    val host = rest.substringBefore('/')
    val path = rest.removePrefix(host).substringBefore('?')
    return sessionOfConversationLink(scheme, host, path)
}

/**
 * Whether a push becomes a notification. Not while the app is on screen: the drawer shows the
 * conversation unread and the in-app watcher chimes. Not a question while the in-app watcher is
 * following the engine: it notifies that question itself, and the person would hear it twice.
 */
fun shouldNotifyPush(kind: PushKind, appInForeground: Boolean, watcherRunning: Boolean): Boolean = when {
    // A cancellation withdraws an alert; it is never a notification of its own (kit PR #732).
    kind == PushKind.ANNULATION -> false
    // Nothing in the app says an SSH approval waits: the notification goes even on screen.
    kind == PushKind.SSH -> true
    // A relay demand waits for the person's answer: it is shown even on screen (09/12/2026).
    kind == PushKind.RELAIS_LAN -> true
    // A control demand asks the person's hand on the phone: shown even on screen, like the relay's.
    kind == PushKind.TELEPHONE_CONTROLE -> true
    appInForeground -> false
    kind == PushKind.QUESTION && watcherRunning -> false
    else -> true
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
