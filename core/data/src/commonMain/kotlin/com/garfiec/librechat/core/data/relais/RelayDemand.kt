package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * A demand for the local relay (A1): an agent asks to reach the phone's LAN for a while. The
 * push's message is the JSON `{id, motif, duree_min, demandeur}`; the duration is clamped to
 * [RelayProtocol.MAX_MINUTES] and a missing one takes [RelayProtocol.DEFAULT_GRANT].
 */
data class RelayDemand(
    val id: String,
    val motif: String,
    val minutes: Int,
    val demandeur: String,
)

private val demandJson = Json { ignoreUnknownKeys = true }

/** The demand a relay push carries, or null when its message is not a demand. */
fun parseRelayDemand(message: String): RelayDemand? {
    val obj = runCatching { demandJson.parseToJsonElement(message).jsonObject }.getOrNull() ?: return null
    val id = obj.str(RelayProtocol.DEMAND_ID)?.takeIf { it.isNotBlank() } ?: return null
    val minutes = obj.int(RelayProtocol.DEMAND_DUREE)?.takeIf { it > 0 } ?: RelayProtocol.DEFAULT_GRANT
    return RelayDemand(
        id = id,
        motif = obj.str(RelayProtocol.DEMAND_MOTIF).orEmpty(),
        minutes = minutes.coerceAtMost(RelayProtocol.MAX_MINUTES),
        demandeur = obj.str(RelayProtocol.DEMAND_DEMANDEUR).orEmpty(),
    )
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toIntOrNull()
