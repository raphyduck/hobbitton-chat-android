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
        val service = ControleService.instance ?: throw ControleError("service_desactive")
        if (cmd in ControlRules.COMMANDES_AVEC_ACCESSIBILITE && ControleService.instance == null) {
            throw ControleError("service_desactive")
        }
        return when (cmd) {
            "ecran_capture" -> capture(service, args)
            "arbre" -> arbre(service, args)
            "touche" -> touche(service, args)
            "ouvrir_reglages" -> ouvrirReglages(service, args)
            "ouvrir_app" -> ouvrirApp(service, args)
            "applis" -> applis(service)
            "toucher" -> { verifierEcran(args); toucher(service, args) }
            "glisser" -> glisser(service, args)
            "saisir" -> saisir(service, args)
            else -> throw ControleError("commande_inconnue:$cmd")
        }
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
            else -> null
        } ?: throw ControleError("touche_inconnue")
        if (!service.performGlobalAction(action)) throw ControleError("action_refusee")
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
        val texte = args.string("texte") ?: throw ControleError("argument_absent:texte")
        if (!ControlRules.trameAcceptee(texte.length) || texte.length > 500) throw ControleError("texte_trop_long")
        val noeud = args.int("noeud")?.let { noeuds[it] } ?: service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (noeud == null) throw ControleError("pas_de_champ")
        val remplacer = args["remplacer"]?.let { (it as? JsonPrimitive)?.content == "true" } ?: false
        val valeur = if (remplacer) texte else (noeud.text?.toString().orEmpty() + texte)
        val ok = noeud.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, valeur)
        })
        if (!ok) throw ControleError("action_refusee")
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

/** A normalised refusal of the control, sent back as the `erreur` of the answer. */
class ControleError(val code: String) : RuntimeException(code)
