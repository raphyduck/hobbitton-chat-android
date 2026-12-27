package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Pure rules of the screen control (contract `docs/controle-telephone.md`): when the control is
 * active and the bounds of arguments. The only screen command left is `arbre` (the appairage ADB
 * reads the pairing dialog); every other command is refused by the app. No Android type here: the
 * app's side reads its own state and calls these.
 */
object ControlRules {

    /** The commands the server may send (closed list): only `arbre`, to read the ADB pairing dialog. */
    val COMMANDES = setOf("arbre")

    /**
     * The control is active only while a demand is granted, the relay is in the control scope
     * (`portee == controle`, not the network one) and the échéance is not passed.
     */
    fun controlActive(granted: Boolean, portee: String, deadlineMs: Long, nowMs: Long): Boolean =
        granted && portee == RelayProtocol.PORTEE_CONTROLE && deadlineMs > nowMs

    /**
     * An argument read from the command, with its default and bounds. Absent: the default. Present
     * but not an integer, or out of [min]..[max]: [IllegalArgumentException] (the command is refused).
     */
    fun entier(args: JsonObject, cle: String, defaut: Int, min: Int, max: Int): Int {
        val element = args[cle] ?: return defaut
        val valeur = (element as? JsonPrimitive)?.intOrNull
            ?: throw IllegalArgumentException("argument_mal_forme:$cle")
        if (valeur !in min..max) throw IllegalArgumentException("argument_hors_bornes:$cle")
        return valeur
    }
}

/** A control demand the push carries (the `telephone_controle_demande` tag). */
data class ControlDemand(
    val id: String,
    val motif: String,
    val minutes: Int,
    val demandeur: String,
)

/**
 * The control demand a push carries, or null. The text prefix and the deep link
 * (`at.hobbitton.chat://telephone-controle/<id>?duree_min=…&demandeur=…`) are both required; only
 * the `conversation` demandeur is admitted. An absent duration takes the default (10), an out of
 * range one refuses the demand (null), like the network demand does.
 */
fun parseControlDemand(text: String, click: String?): ControlDemand? {
    val prefix = "${RelayProtocol.DEEP_LINK_SCHEME}://${RelayProtocol.CONTROL_DEEP_LINK_HOST}/"
    val link = click?.takeIf { it.startsWith(prefix) } ?: return null
    val motif = text.removePrefix(RelayProtocol.CONTROL_PUSH_TEXT_PREFIX).takeIf { it != text } ?: return null
    val rest = link.removePrefix(prefix)
    val id = rest.substringBefore('?')
    if (id.isBlank() || id.any { it == '/' || it.isWhitespace() }) return null
    val query = rest.substringAfter('?', missingDelimiterValue = "")
        .split('&')
        .filter { it.contains('=') }
        .associate { it.substringBefore('=') to it.substringAfter('=') }
    val minutes = query[RelayProtocol.PARAM_DUREE]?.let { it.toIntOrNull() ?: return null }
        ?: RelayProtocol.CONTROL_DEFAULT_MINUTES
    if (minutes !in RelayProtocol.CONTROL_MIN_MINUTES..RelayProtocol.CONTROL_MAX_MINUTES) return null
    val demandeur = query[RelayProtocol.PARAM_DEMANDEUR] ?: return null
    if (demandeur != "conversation") return null
    return ControlDemand(
        id = id,
        motif = motif.replace('\n', ' ').replace('\r', ' ').take(MOTIF_MAX_CHARS),
        minutes = minutes,
        demandeur = demandeur,
    )
}
