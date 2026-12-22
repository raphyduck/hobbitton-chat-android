package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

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
        "ouvrir_intention", "etat_appareil",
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

    /**
     * Keys the server may never write raw (`reglage_ecrire` with `espace`): they would switch off
     * the control's own service, or install a keyboard or a listener that spies (Raphaël to confirm).
     */
    val CLES_ECRITURE_INTERDITES = setOf(
        "enabled_accessibility_services", "accessibility_enabled", "enabled_input_methods",
        "default_input_method", "enabled_notification_listeners", "install_non_market_apps",
    )

    /** Actions an `ouvrir_intention` may take (closed list). */
    val ACTIONS_INTENTION = setOf("voir", "principal", "reglages_appli", "notifications_appli")

    /** URI schemes an `ouvrir_intention` `voir` refuses (files, content, intents, scripts, calls, messages). */
    val SCHEMAS_INTERDITS = setOf(
        "file", "content", "intent", "javascript", "data", "tel", "sms", "smsto", "mms", "mmsto",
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

    /**
     * The raw write of `reglage_ecrire` (`espace`, `cle`, `valeur`): `system` or `secure` only. Returns
     * the triple (espace, cle, valeur). Errors are the normalised codes, thrown as [IllegalArgumentException].
     */
    private fun refus(code: String): Nothing = throw IllegalArgumentException(code)

    fun ecritureBrute(args: JsonObject): Triple<String, String, String> {
        val espace = (args["espace"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: refus("argument_absent:espace")
        if (espace != "system" && espace != "secure") refus("espace_inconnu")
        val cle = (args["cle"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: refus("argument_absent:cle")
        if (!CLE_REGEX.matches(cle)) refus("argument_mal_forme:cle")
        if (cle in NON_PERMIS_SANS_ROOT) refus(ERREUR_RACINE)
        if (cle in CLES_ECRITURE_INTERDITES) refus("cle_interdite")
        val element = args["valeur"] ?: refus("argument_absent:valeur")
        val primitive = element as? JsonPrimitive
        if (primitive == null || primitive is JsonNull) refus("argument_mal_forme:valeur")
        val valeur = when {
            primitive.isString -> primitive.content
            primitive.longOrNull != null || primitive.doubleOrNull != null -> primitive.content
            else -> refus("argument_mal_forme:valeur")
        }
        if (valeur.length > VALEUR_BRUTE_MAX_CHARS) refus("argument_mal_forme:valeur")
        return Triple(espace, cle, valeur)
    }

    /**
     * The `ouvrir_intention` demand: a closed action, a package and/or an activity, an URI for `voir`
     * only. Errors are normalised codes, thrown as [IllegalArgumentException].
     */
    fun intention(args: JsonObject): IntentionDemandee {
        val action = (args["action"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: refus("action_inconnue")
        if (action !in ACTIONS_INTENTION) refus("action_inconnue")
        val paquet = texteOptionnel(args, "paquet")
        if (paquet != null && !PAQUET_REGEX.matches(paquet)) refus("argument_mal_forme:paquet")
        val activite = texteOptionnel(args, "activite")
        if (activite != null) {
            if (paquet == null || action !in setOf("voir", "principal")) {
                refus("argument_mal_forme:activite")
            }
            if (!PAQUET_REGEX.matches(activite)) refus("argument_mal_forme:activite")
        }
        val uri = texteOptionnel(args, "uri")
        if (action == "voir") {
            if (uri == null) refus("argument_absent:uri")
            if (uri.length > URI_MAX_CHARS) refus("argument_mal_forme:uri")
            val schema = uri.substringBefore(':', missingDelimiterValue = "").lowercase()
            if (!SCHEMA_REGEX.matches(schema) || schema in SCHEMAS_INTERDITS) refus("uri_interdite")
        } else if (uri != null) {
            refus("argument_mal_forme:uri")
        }
        if ((action == "principal" || action == "reglages_appli" || action == "notifications_appli") && paquet == null) {
            refus("argument_absent:paquet")
        }
        return IntentionDemandee(action, uri, paquet, activite)
    }

    /** A string argument, or null when absent. A present non-string refuses (argument_mal_forme). */
    private fun texteOptionnel(args: JsonObject, cle: String): String? {
        val element = args[cle] ?: return null
        val primitive = element as? JsonPrimitive
        if (primitive == null || !primitive.isString) throw IllegalArgumentException("argument_mal_forme:$cle")
        return primitive.content
    }

    /** The level of the battery in percent, or null when the sticky intent gives no usable scale. */
    fun niveauBatterie(level: Int, scale: Int): Int? =
        if (level < 0 || scale <= 0) null else level * 100 / scale

    private val CLE_REGEX = Regex("^[A-Za-z0-9_.]{1,100}$")
    private val PAQUET_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val SCHEMA_REGEX = Regex("[a-z][a-z0-9+.-]{0,31}")
    private const val VALEUR_BRUTE_MAX_CHARS = 256
    private const val URI_MAX_CHARS = 2048

    /** The error code of a missing permission. */
    fun permissionManquante(nom: String): String = "permission_manquante:$nom"
}

/** A validated `ouvrir_intention` demand. */
data class IntentionDemandee(val action: String, val uri: String?, val paquet: String?, val activite: String?)

/**
 * Whether the package of an `ouvrir_intention` names the launched app (its activity or its launcher),
 * so the intent is restricted to it. `reglages_appli` and `notifications_appli` only name the target
 * of a system settings screen (an Uri `package:` or an extra): restricting them to that app makes
 * no activity resolve (activite_introuvable).
 */
fun intentionCibleLeLanceur(action: String): Boolean = action == "voir" || action == "principal"

/**
 * Whether `principal` without an activity takes the app's own launch intent
 * (`PackageManager.getLaunchIntentForPackage`, as `ouvrir_app` does). An ACTION_MAIN + CATEGORY_LAUNCHER
 * intent narrowed only by package does not resolve from the accessibility service (activite_introuvable).
 */
fun intentionParLancementDuPaquet(action: String, paquet: String?, activite: String?): Boolean =
    action == "principal" && paquet != null && activite == null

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
