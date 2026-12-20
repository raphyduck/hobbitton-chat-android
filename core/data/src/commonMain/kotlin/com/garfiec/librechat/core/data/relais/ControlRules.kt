package com.garfiec.librechat.core.data.relais

/**
 * Pure rules of the screen control (protocol 2, contract `docs/controle-telephone.md`): when the
 * control is active, when the screen changed, how coordinates scale, and the bounds of arguments.
 * No Android type here: the app's side reads its own state and calls these.
 */
object ControlRules {

    /** The commands the server may send (closed list, the contract). */
    val COMMANDES = setOf(
        "ecran_capture", "arbre", "toucher", "glisser", "saisir", "touche",
        "ouvrir_app", "applis", "ouvrir_reglages", "reglage_lire", "reglage_ecrire",
    )

    /** Commands that need the accessibility service's tree or gesture dispatch. */
    val COMMANDES_AVEC_ACCESSIBILITE = setOf("arbre", "toucher", "glisser", "saisir", "touche")

    /** Commands that read the screen as an image (MediaProjection-free: `takeScreenshot`, API 30+). */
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

    /** Answered with `RACINE_SEULEMENT` when a command needs root. */
    const val ERREUR_RACINE = "non_permis_sans_root"

    /** Answered when the screen changed between a capture and a gesture (coordinates are stale). */
    const val ERREUR_ECRAN_CHANGE = "ecran_change"

    /** The control is active only while a demand is granted and the échéance is not passed. */
    fun controlActive(controlGranted: Boolean, deadlineMs: Long, nowMs: Long): Boolean =
        controlGranted && deadlineMs > nowMs

    /**
     * Whether the screen changed since the last capture: a different window class, or a different
     * size in pixels. Coordinates taken from a previous capture are then refused (`ecran_change`).
     */
    fun screenChanged(
        lastClass: String?,
        currentClass: String?,
        lastSize: Pair<Int, Int>?,
        currentSize: Pair<Int, Int>?,
    ): Boolean {
        if (lastSize == null || currentSize == null) return true
        if (lastClass != null && currentClass != null && lastClass != currentClass) return true
        return lastSize != currentSize
    }

    /**
     * Scales a point from the capture's pixels to the real screen. A zero or negative size yields
     * null: the gesture is refused rather than guessed at.
     */
    fun scaledSize(x: Int, y: Int, captureW: Int, captureH: Int, screenW: Int, screenH: Int): Pair<Int, Int>? {
        if (captureW <= 0 || captureH <= 0 || screenW <= 0 || screenH <= 0) return null
        return Pair(
            Math.round(x.toDouble() * screenW / captureW).toInt(),
            Math.round(y.toDouble() * screenH / captureH).toInt(),
        )
    }

    /** The volume stream index of a `reglage_ecrire` volume, or null for an unknown flow. */
    fun volumeIndex(flux: String): Int? = when (flux) {
        "musique" -> 0
        "sonnerie" -> 1
        "notification" -> 2
        "alarme" -> 3
        "appel" -> 4
        else -> null
    }

    /** Whether a settings name is one the phone may read or write without root. */
    fun reglageAutorise(nom: String): Boolean = nom !in NON_PERMIS_SANS_ROOT

    /** Whether a text frame of [chars] characters fits the frame limit. */
    fun trameAcceptee(chars: Int): Boolean = chars in 0..RelayProtocol.TEXT_FRAME_MAX_CHARS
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
