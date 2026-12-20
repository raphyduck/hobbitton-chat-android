package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Pure rules of the screen control (protocol 2, contract `docs/controle-telephone.md`): when the
 * control is active, when the screen changed, how a capture scales, how often a capture may be
 * taken, and the bounds of arguments. No Android type here: the app's side reads its own state
 * and calls these.
 */
object ControlRules {

    /** The commands the server may send (closed list, the contract). */
    val COMMANDES = setOf(
        "ecran_capture", "arbre", "toucher", "glisser", "saisir", "touche",
        "ouvrir_app", "applis", "ouvrir_reglages", "reglage_lire", "reglage_ecrire",
    )

    /** Commands that need the accessibility service's tree or gesture dispatch. */
    val COMMANDES_AVEC_ACCESSIBILITE = setOf("arbre", "toucher", "glisser", "saisir", "touche")

    /** Commands that read the screen as an image (`takeScreenshot`, API 30+). */
    val COMMANDES_CAPTURE = setOf("ecran_capture")

    /** Settings the server may write (closed list, the contract). */
    val REGLAGES_ECRIRE = setOf(
        "luminosite", "luminosite_auto", "veille_ecran_s", "rotation_auto", "volume", "ne_pas_deranger", "lampe",
    )

    /** Pages of the settings screen the server may open. */
    val PAGES_REGLAGES = setOf(
        "wifi", "bluetooth", "affichage", "son", "notifications", "applis", "batterie",
        "localisation", "securite", "general", "panneau_internet", "panneau_volume",
    )

    /** Global keys the server may read (closed list in spirit; the server validates the names). */
    val ESPACES_REGLAGES = setOf("system", "secure", "global")

    /** Keys the phone refuses to touch without root (Wi-Fi, Bluetooth, airplane, data, NFC, location). */
    val NON_PERMIS_SANS_ROOT = setOf("wifi", "bluetooth", "avion", "donnees", "nfc", "localisation")

    /** Answered when the screen changed between a capture and a gesture (coordinates are stale). */
    const val ERREUR_ECRAN_CHANGE = "ecran_change"

    /** Answered when a command needs root. */
    const val ERREUR_RACINE = "non_permis_sans_root"

    /** Minimum delay between two captures, in milliseconds. */
    const val CAPTURE_INTERVALLE_MS = 1_000L

    /**
     * The control is active only while a demand is granted, the relay is in the control scope
     * (`portee == controle`, not the network one) and the échéance is not passed.
     */
    fun controlActive(granted: Boolean, portee: String, deadlineMs: Long, nowMs: Long): Boolean =
        granted && portee == RelayProtocol.PORTEE_CONTROLE && deadlineMs > nowMs

    /**
     * Whether the screen changed since the last capture, judged on the size the server sent with
     * the gesture (`taille_ecran`). Absent: nothing to compare, not changed. Present and different,
     * or present and unreadable: changed, the gesture is refused.
     */
    fun screenChanged(taille: JsonElement?, w: Int, h: Int): Boolean {
        if (taille == null) return false
        val array = taille as? JsonArray ?: return true
        val tw = (array.getOrNull(0) as? JsonPrimitive)?.intOrNull ?: return true
        val th = (array.getOrNull(1) as? JsonPrimitive)?.intOrNull ?: return true
        return tw != w || th != h
    }

    /**
     * The size of a capture scaled down so that its longest side is at most [coteMax], keeping the
     * proportions. A screen already smaller is not enlarged. Each side is at least 1 pixel.
     */
    fun scaledSize(w: Int, h: Int, coteMax: Int): Pair<Int, Int> {
        require(w > 0 && h > 0) { "dimensions non positives" }
        require(coteMax >= 1) { "cote maximal non positif" }
        val plusGrand = maxOf(w, h)
        if (plusGrand <= coteMax) return Pair(w, h)
        val facteur = coteMax.toDouble() / plusGrand
        return Pair(
            Math.round(w * facteur).toInt().coerceAtLeast(1),
            Math.round(h * facteur).toInt().coerceAtLeast(1),
        )
    }

    /** The stream index of a volume flow, or null for an unknown flow. */
    fun fluxVolume(flux: String): Int? = when (flux) {
        "musique" -> 0
        "sonnerie" -> 1
        "notification" -> 2
        "alarme" -> 3
        "appel" -> 4
        else -> null
    }

    /** A volume level from 0..100 on a stream whose maximum is [max]. */
    fun volumeIndex(niveau0a100: Int, max: Int): Int = niveau0a100 * max / 100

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

    /** The error code of a missing permission. */
    fun permissionManquante(nom: String): String = "permission_manquante:$nom"
}

/**
 * The capture throttle: at most one capture per [ControlRules.CAPTURE_INTERVALLE_MS]. [now] is
 * the clock, injected so that the rule can be tested without Android.
 */
class CaptureThrottle(private val now: () -> Long) {
    private var derniere: Long? = null

    /** True when a capture may be taken now (and records it); false when it is too soon. */
    fun tryCapture(): Boolean {
        val maintenant = now()
        val precedente = derniere
        if (precedente != null && maintenant - precedente < ControlRules.CAPTURE_INTERVALLE_MS) return false
        derniere = maintenant
        return true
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
