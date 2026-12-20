package com.garfiec.librechat.relais

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.garfiec.librechat.core.data.relais.ControlRules
import com.garfiec.librechat.core.data.relais.int
import com.garfiec.librechat.core.data.relais.string
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The commands of the screen control (protocol 2, contrat « Commandes »). Each one is checked here
 * before it touches the screen; errors are normalised (`service_desactive`, `ecran_verrouille`,
 * `ecran_change`, `noeud_inconnu`, `capture_trop_rapide`, `permission_manquante:<nom>`).
 * The node table is rebuilt at each `arbre`; an id from an earlier tree is `noeud_inconnu`.
 */
object ControleCommands {

    /** The ids of the last tree, to act on a node without sending its text. */
    private val noeuds = LinkedHashMap<Int, AccessibilityNodeInfo>()
    private var nextId = 0

    /** Captures at least one second apart (contrat, « Erreurs normalisées »). */
    private val captureThrottle = CaptureThrottle(now = { System.currentTimeMillis() })

    /** One capture per second at most: a second capture sooner is refused (`capture_trop_rapide`). */
    private class CaptureThrottle(private val now: () -> Long) {
        private var last = Long.MIN_VALUE
        fun allow(): Boolean {
            val t = now()
            if (t - last < 1000L) return false
            last = t
            return true
        }
    }

    /** Runs one command. Throws [ControleError] for a normalised refusal. */
    suspend fun run(cmd: String, args: JsonObject): JsonElement {
        // Les réglages et les applis ne passent pas par le service d'accessibilité : ils restent
        // disponibles même coupé (contrat, « Erreurs normalisées »).
        val sansService = cmd in COMMANDES_SANS_SERVICE
        // Sous Android 11 (API 30), le service ne sert ni à la capture ni à l'action IME : refusé.
        if (!sansService && cmd in ControlRules.COMMANDES_CAPTURE && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            refuser("permission_manquante:capture_ecran_api30")
        }
        val service = ControleService.instance
        if (service == null && cmd in ControlRules.COMMANDES_AVEC_ACCESSIBILITE + ControlRules.COMMANDES_CAPTURE) {
            refuser("service_desactive")
        }
        if (cmd !in COMMANDES_SANS_SERVICE && cmd !in COMMANDES_SANS_VERROU && ecranVerrouille(service)) {
            refuser("ecran_verrouille")
        }
        return when (cmd) {
            "ecran_capture" -> capture(service!!, args)
            "arbre" -> arbre(service!!, args)
            "touche" -> touche(service!!, args)
            "ouvrir_reglages" -> ouvrirReglages(service ?: refuser("service_desactive"), args)
            "ouvrir_app" -> ouvrirApp(service ?: refuser("service_desactive"), args)
            "applis" -> applis(service ?: refuser("service_desactive"))
            "toucher" -> { verifierEcran(args); toucher(service!!, args) }
            "glisser" -> glisser(service!!, args)
            "saisir" -> saisir(service!!, args)
            "reglage_lire" -> ControleReglages.lire(service ?: refuser("service_desactive"), args)
            "reglage_ecrire" -> ControleReglages.ecrire(service ?: refuser("service_desactive"), args)
            else -> refuser("commande_inconnue:$cmd")
        }
    }

    /** Commands answered even with the accessibility service off (contrat). */
    private val COMMANDES_SANS_SERVICE = setOf("applis", "reglage_lire", "reglage_ecrire")

    /** Commands answered even with the screen locked (contrat, « ecran_verrouille »). */
    private val COMMANDES_SANS_VERROU = setOf("applis", "reglage_lire", "reglage_ecrire")

    /** The screen is locked: the keyguard is up (the active window's tree would be the lock screen's). */
    private fun ecranVerrouille(service: ControleService?): Boolean {
        val contexte = service ?: return false
        return contexte.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
    }

    private suspend fun capture(service: ControleService, args: JsonObject): JsonElement {
        if (!captureThrottle.allow()) throw ControleError("capture_trop_rapide")
        val cote = (args.int("cote_max") ?: 1280).coerceIn(320, 1920)
        val qualite = (args.int("qualite") ?: 70).coerceIn(30, 95)
        val bitmap = takeScreenshotBitmap(service)
        val (w, h) = scaled(bitmap.width, bitmap.height, cote)
        val petit = android.graphics.Bitmap.createScaledBitmap(bitmap, w, h, true)
        val sortie = java.io.ByteArrayOutputStream()
        petit.compress(android.graphics.Bitmap.CompressFormat.JPEG, qualite, sortie)
        // Plafond de la trame (contrat, « Trames ») : une capture trop lourde est refusée, pas tronquée.
        val b64 = android.util.Base64.encodeToString(sortie.toByteArray(), android.util.Base64.NO_WRAP)
        if (!ControlRules.trameAcceptee(b64.length)) throw ControleError("capture_trop_lourde")
        captureRef = Dimensions(w, h, bitmap.width, bitmap.height, ControleService.currentWindowClass)
        return buildJsonObject {
            put("mime", "image/jpeg")
            put("largeur", w)
            put("hauteur", h)
            put("largeur_ecran", bitmap.width)
            put("hauteur_ecran", bitmap.height)
            put("donnees_b64", b64)
        }
    }

    /** Dimensions of the last capture and of the real screen (for « écran changé » and the scale). */
    private data class Dimensions(val w: Int, val h: Int, val ecranW: Int, val ecranH: Int, val classe: String?)
    private var captureRef: Dimensions? = null

    /** Android 11 (API 30) screenshot: needs the service's canTakeScreenshot. Other versions: refused. */
    @android.annotation.SuppressLint("NewApi")
    private suspend fun takeScreenshotBitmap(service: ControleService): android.graphics.Bitmap {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) throw ControleError("permission_manquante:capture_ecran_api30")
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            service.takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                java.util.concurrent.Executors.newSingleThreadExecutor(),
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val hw = android.graphics.Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        result.hardwareBuffer.close()
                        if (hw == null) {
                            cont.resumeWith(Result.failure(ControleError("capture_echec")))
                        } else {
                            cont.resumeWith(Result.success(hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false)))
                        }
                    }
                    override fun onFailure(errorCode: Int) {
                        cont.resumeWith(Result.failure(ControleError("capture_echec:$errorCode")))
                    }
                },
            )
        }
    }

    private fun scaled(w: Int, h: Int, cote: Int): Pair<Int, Int> {
        val plus = maxOf(w, h)
        if (plus <= cote) return w to h
        val f = cote.toDouble() / plus
        return (w * f).toInt().coerceAtLeast(1) to (h * f).toInt().coerceAtLeast(1)
    }

    private fun arbre(service: ControleService, args: JsonObject): JsonElement {
        val root = service.rootInActiveWindow ?: throw ControleError("ecran_verrouille")
        noeuds.clear()
        nextId = 0
        val max = (args.int("max_noeuds") ?: 400).coerceIn(1, 2000)
        val liste = buildJsonArray {
            parcourir(root, max) { id, n ->
                add(buildJsonObject {
                    put("id", id)
                    put("classe", n.className?.toString().orEmpty())
                    put("texte", n.text?.toString().orEmpty())
                    put("desc", n.contentDescription?.toString().orEmpty())
                    put("ressource", n.viewIdResourceName.orEmpty())
                    put("cliquable", n.isClickable)
                    put("editable", n.isEditable)
                    put("defilable", n.isScrollable)
                })
            }
        }
        return buildJsonObject {
            put("noeuds", liste)
        }
    }

    private fun touche(service: ControleService, args: JsonObject): JsonElement {
        val action = when (args.string("nom")) {
            "retour" -> AccessibilityService.GLOBAL_ACTION_BACK
            "accueil" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "reglages_rapides" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "verrouiller" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN else null
            "entree" -> {
                // Entrée du clavier : l'action « IME entrée » du champ qui a le focus (API 30).
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) refuser("permission_manquante:api30")
                val champ = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: refuser("pas_de_champ")
                if (!champ.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                    refuser("action_refusee")
                }
                return buildJsonObject { put("ok", true) }
            }
            else -> null
        } ?: refuser("touche_inconnue")
        if (!service.performGlobalAction(action)) refuser("action_refusee")
        return buildJsonObject { put("ok", true) }
    }

    private fun ouvrirReglages(service: ControleService, args: JsonObject): JsonElement {
        val action = when (args.string("page")) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "affichage" -> Settings.ACTION_DISPLAY_SETTINGS
            "son" -> Settings.ACTION_SOUND_SETTINGS
            "notifications" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
            "applis" -> Settings.ACTION_APPLICATION_SETTINGS
            "batterie" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "localisation" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "securite" -> Settings.ACTION_SECURITY_SETTINGS
            "general" -> Settings.ACTION_SETTINGS
            "panneau_internet" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            "panneau_volume" -> Settings.Panel.ACTION_VOLUME
            else -> throw ControleError("page_inconnue")
        }
        service.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return buildJsonObject { put("ok", true) }
    }

    private fun ouvrirApp(service: ControleService, args: JsonObject): JsonElement {
        val paquet = args.string("paquet") ?: throw ControleError("paquet_absent")
        val intent = service.packageManager.getLaunchIntentForPackage(paquet)
            ?: throw ControleError("appli_introuvable")
        service.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return buildJsonObject { put("ok", true) }
    }

    private fun applis(service: ControleService): JsonElement {
        val lancables = service.packageManager.queryIntentActivities(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER),
            0,
        )
        return buildJsonObject {
            putJsonArray("applis") {
                lancables.forEach { info ->
                    add(buildJsonObject {
                        put("paquet", info.activityInfo.packageName)
                        put("nom", info.loadLabel(service.packageManager).toString())
                    })
                }
            }
        }
    }

    /** A tap at (x, y) of the real screen, or on a node of the last tree. The screen must not have changed. */
    private suspend fun toucher(service: ControleService, args: JsonObject): JsonElement {
        val (x, y) = pointOf(args)
        geste(service, Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 50L)
        return buildJsonObject { put("ok", true) }
    }

    private suspend fun glisser(service: ControleService, args: JsonObject): JsonElement {
        val x1 = args.int("x1") ?: throw ControleError("argument_absent:x1")
        val y1 = args.int("y1") ?: throw ControleError("argument_absent:y1")
        val x2 = args.int("x2") ?: throw ControleError("argument_absent:x2")
        val y2 = args.int("y2") ?: throw ControleError("argument_absent:y2")
        val duree = (args.int("duree_ms") ?: 300).coerceIn(50, 2000).toLong()
        verifierEcran(args)
        val chemin = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
        geste(service, chemin, duree)
        return buildJsonObject { put("ok", true) }
    }

    /** Puts text in the focused field (or the node's), at most 500 characters. Only the length is logged. */
    private fun saisir(service: ControleService, args: JsonObject): JsonElement {
        val texte = args.string("texte") ?: refuser("argument_absent:texte")
        if (!ControlRules.trameAcceptee(texte.length) || texte.length > 500) refuser("texte_trop_long")
        val noeud = args.int("noeud")?.let { noeuds[it] } ?: service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (noeud == null) refuser("pas_de_champ")
        // Un champ de mot de passe ne reçoit jamais de texte par ce chemin (contrat : pas de saisie en mot de passe).
        if (noeud.isPassword) refuser("champ_protege")
        val remplacer = args["remplacer"]?.let { (it as? JsonPrimitive)?.content == "true" } ?: false
        val valeur = if (remplacer) texte else (noeud.text?.toString().orEmpty() + texte)
        val ok = noeud.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, valeur)
        })
        if (!ok) refuser("action_refusee")
        return buildJsonObject { put("ok", true); put("longueur", texte.length) }
    }

    /** Refuses the gesture if the screen changed since the last capture (contrat, « ecran_change »). */
    private fun verifierEcran(args: JsonObject) {
        val ref = captureRef ?: return
        val taille = args["taille_ecran"] as? kotlinx.serialization.json.JsonArray ?: return
        val l = (taille.getOrNull(0) as? JsonPrimitive)?.content?.toIntOrNull() ?: return
        val h = (taille.getOrNull(1) as? JsonPrimitive)?.content?.toIntOrNull() ?: return
        val classe = ControleService.currentWindowClass
        if (ControlRules.screenChanged(
                lastClass = ref.classe,
                currentClass = classe,
                lastSize = ref.ecranW to ref.ecranH,
                currentSize = l to h,
            )
        ) {
            throw ControleError("ecran_change")
        }
    }

    private fun pointOf(args: JsonObject): Pair<Int, Int> {
        args.int("noeud")?.let { id ->
            val n = noeuds[id] ?: throw ControleError("noeud_inconnu")
            val r = android.graphics.Rect()
            n.getBoundsInScreen(r)
            return r.centerX() to r.centerY()
        }
        val x = args.int("x") ?: throw ControleError("argument_absent:x")
        val y = args.int("y") ?: throw ControleError("argument_absent:y")
        return x to y
    }

    /** Dispatches one stroke; a refused dispatch becomes `action_refusee`. */
    private suspend fun geste(service: ControleService, chemin: Path, duree: Long) {
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(chemin, 0, duree)).build()
        val reussi = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val ok = service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { cont.resumeWith(Result.success(true)) }
                override fun onCancelled(gestureDescription: GestureDescription?) { cont.resumeWith(Result.success(false)) }
            }, null)
            if (!ok) cont.resumeWith(Result.success(false))
        }
        if (!reussi) throw ControleError("action_refusee")
    }

    /** Walks the tree breadth-first, numbering the nodes it keeps (at most [max]). */
    private fun parcourir(root: AccessibilityNodeInfo, max: Int, visit: (Int, AccessibilityNodeInfo) -> Unit) {
        val file = ArrayDeque<AccessibilityNodeInfo>()
        file.add(root)
        while (file.isNotEmpty() && noeuds.size < max) {
            val n = file.removeFirst()
            val id = nextId++
            noeuds[id] = n
            visit(id, n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { file.add(it) }
        }
    }
}

/** Les réglages système (contrat, « Commandes » : `reglage_lire`, `reglage_ecrire`), à part pour borner l'objet des commandes. */
object ControleReglages {
    /** Lit un réglage système, sécurisé ou global (contrat : `espace` ∈ system, secure, global). */
    fun lire(service: ControleService, args: JsonObject): JsonElement {
        val espace = args.string("espace") ?: throw ControleError("argument_absent:espace")
        val cle = args.string("cle") ?: throw ControleError("argument_absent:cle")
        if (!ControlRules.reglageAutorise(cle)) throw ControleError(ControlRules.ERREUR_RACINE)
        val resolver = service.contentResolver
        val valeur = when (espace) {
            "system" -> Settings.System.getString(resolver, cle)
            "secure" -> Settings.Secure.getString(resolver, cle)
            "global" -> Settings.Global.getString(resolver, cle)
            else -> throw ControleError("espace_inconnu")
        }
        return buildJsonObject { put("valeur", valeur) }
    }

    /**
     * Écrit un réglage (contrat, « Types des valeurs ») : luminosité, veille, bascules, lampe, volume.
     * Chaque écriture demande sa permission Android ; une absente est `permission_manquante:<nom>`.
     */
    fun ecrire(service: ControleService, args: JsonObject): JsonElement {
        val nom = args.string("nom") ?: refuser("argument_absent:nom")
        if (!ControlRules.reglageAutorise(nom)) refuser(ControlRules.ERREUR_RACINE)
        val valeur = args["valeur"] ?: refuser("argument_absent:valeur")
        val resolver = service.contentResolver
        fun systeme(cle: String, v: Int) {
            if (!Settings.System.canWrite(service)) refuser("permission_manquante:WRITE_SETTINGS")
            Settings.System.putInt(resolver, cle, v)
        }
        when (nom) {
            "luminosite" -> {
                val v = entier(valeur, 0, 255, nom)
                systeme(Settings.System.SCREEN_BRIGHTNESS, v)
            }
            "veille_ecran_s" -> {
                val v = entier(valeur, 15, 1800, nom)
                systeme(Settings.System.SCREEN_OFF_TIMEOUT, v * 1000)
            }
            "luminosite_auto" -> systeme(
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (booleen(valeur, nom)) {
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                } else {
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                },
            )
            "rotation_auto" -> systeme(Settings.System.ACCELEROMETER_ROTATION, if (booleen(valeur, nom)) 1 else 0)
            "ne_pas_deranger" -> {
                val manager = service.getSystemService(android.app.NotificationManager::class.java)
                    ?: refuser("service_desactive")
                if (!manager.isNotificationPolicyAccessGranted) {
                    refuser("permission_manquante:ACCESS_NOTIFICATION_POLICY")
                }
                val filtre = if (booleen(valeur, nom)) {
                    android.app.NotificationManager.INTERRUPTION_FILTER_NONE
                } else {
                    android.app.NotificationManager.INTERRUPTION_FILTER_ALL
                }
                manager.setInterruptionFilter(filtre)
            }
            "lampe" -> {
                val camera = service.getSystemService(android.hardware.camera2.CameraManager::class.java)
                    ?: refuser("service_desactive")
                val id = camera.cameraIdList.firstOrNull() ?: refuser("lampe_absente")
                camera.setTorchMode(id, booleen(valeur, nom))
            }
            "volume" -> {
                val obj = valeur as? JsonObject ?: refuser("argument_mal_forme:volume")
                val index = ControlRules.volumeIndex(obj.string("flux") ?: "") ?: refuser("flux_inconnu")
                val niveau = entier(obj["niveau"] ?: refuser("argument_absent:niveau"), 0, 100, "niveau")
                val audio = service.getSystemService(android.media.AudioManager::class.java)
                    ?: refuser("service_desactive")
                try {
                    audio.setStreamVolume(index.toStreamType(), niveau * audio.getStreamMaxVolume(index.toStreamType()) / 100, 0)
                } catch (e: SecurityException) {
                    throw ControleError("permission_manquante:ACCESS_NOTIFICATION_POLICY", e)
                }
            }
            else -> refuser("reglage_inconnu:$nom")
        }
        return buildJsonObject { put("ok", true) }
    }

    /** Index du contrat (musique, sonnerie, notification, alarme, appel) vers le flux Android. */
    private fun Int.toStreamType(): Int = when (this) {
        0 -> android.media.AudioManager.STREAM_MUSIC
        1 -> android.media.AudioManager.STREAM_RING
        2 -> android.media.AudioManager.STREAM_NOTIFICATION
        3 -> android.media.AudioManager.STREAM_ALARM
        else -> android.media.AudioManager.STREAM_VOICE_CALL
    }

    private fun entier(v: JsonElement, min: Int, max: Int, nom: String): Int {
        val n = (v as? JsonPrimitive)?.content?.toIntOrNull() ?: throw ControleError("argument_mal_forme:$nom")
        if (n !in min..max) throw ControleError("argument_hors_bornes:$nom")
        return n
    }

    private fun booleen(v: JsonElement, nom: String): Boolean {
        val p = v as? JsonPrimitive ?: throw ControleError("argument_mal_forme:$nom")
        return when (p.content) {
            "true" -> true
            "false" -> false
            else -> throw ControleError("argument_mal_forme:$nom")
        }
    }
}

/** A normalised refusal of the control, sent back as the `erreur` of the answer. */
class ControleError(val code: String, cause: Throwable? = null) : RuntimeException(code, cause)

/** Refuse la commande avec son code normalisé (contrat, « Erreurs normalisées »). */
private fun refuser(code: String): Nothing = throw ControleError(code)
