package com.garfiec.librechat.relais

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.garfiec.librechat.core.data.relais.CaptureThrottle
import com.garfiec.librechat.core.data.relais.ControlRules
import com.garfiec.librechat.core.data.relais.intentionCibleLeLanceur
import com.garfiec.librechat.core.data.relais.intentionParLancementDuPaquet
import com.garfiec.librechat.core.data.relais.string
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The commands of the screen control (protocol 2, contrat « Commandes »). Each one is checked here
 * before it touches the screen. Errors are normalised (`service_desactive`, `ecran_verrouille`,
 * `ecran_change`, `noeud_inconnu`, `capture_trop_rapide`, `permission_manquante:<nom>`).
 * The node table is rebuilt at each `arbre`: an id from an earlier tree is `noeud_inconnu`.
 * Commands run one at a time under [verrou]: the node table and the last capture are shared.
 */
object ControleCommands {

    /** One command at a time: the node table and the capture reference are shared state. */
    private val verrou = Mutex()

    /** The nodes of the last tree, by their ids (`"n0"`, `"n1"`…), to act on without sending the text. */
    private val noeuds = LinkedHashMap<String, AccessibilityNodeInfo>()

    /** The last capture: its size and the window class, for « l'écran a changé ». */
    private class Reference(val w: Int, val h: Int, val classe: String?)
    private var captureRef: Reference? = null

    /** One capture every [ControlRules.CAPTURE_INTERVALLE_MS] at most. */
    private val limiteur = CaptureThrottle { System.currentTimeMillis() }

    /** Commands answered even with the accessibility service off (contrat). */
    private val COMMANDES_SANS_SERVICE = setOf("applis", "reglage_lire", "reglage_ecrire", "etat_appareil")

    /** Commands answered even with the screen locked (contrat, « ecran_verrouille »). */
    private val COMMANDES_SANS_VERROU = setOf("applis", "reglage_lire", "reglage_ecrire", "etat_appareil")

    /** Runs one command. Throws [ControleError] for a normalised refusal. */
    suspend fun run(context: Context, cmd: String, args: JsonObject): JsonElement = verrou.withLock {
        // Sous Android 11 (API 30), toute commande d'écran répond service_desactive, comme sans
        // service : le service ne sert pas (captures, arbre, gestes) avant l'API 30.
        val sansService = cmd in COMMANDES_SANS_SERVICE
        if (!sansService && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) refuser("service_desactive")
        val service = ControleService.instance
        if (service == null && !sansService) refuser("service_desactive")
        if (cmd !in COMMANDES_SANS_VERROU && ecranVerrouille(context)) refuser("ecran_verrouille")
        when (cmd) {
            "ecran_capture" -> capture(service!!, args)
            "arbre" -> arbre(service!!, args)
            "touche" -> touche(service!!, args)
            "ouvrir_reglages" -> ouvrirReglages(service!!, args)
            "ouvrir_app" -> ouvrirApp(service!!, args)
            "applis" -> ControleEtat.applis(context)
            "ouvrir_intention" -> ouvrirIntention(service!!, args)
            "etat_appareil" -> ControleEtat.etat(context)
            "toucher" -> toucher(service!!, args)
            "glisser" -> glisser(service!!, args)
            "saisir" -> saisir(service!!, args)
            "reglage_lire" -> ControleReglages.lire(context, args)
            "reglage_ecrire" -> ControleReglages.ecrire(context, args)
            else -> refuser("commande_inconnue:$cmd")
        }
    }

    /** The screen is locked: the keyguard is up (the active window's tree would be the lock screen's). */
    internal fun ecranVerrouille(context: Context): Boolean =
        context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private suspend fun capture(service: ControleService, args: JsonObject): JsonElement {
        if (!limiteur.tryCapture()) refuser("capture_trop_rapide")
        val coteMax = ControlRules.entier(args, "cote_max", 1280, 320, 1920)
        val qualiteDepart = ControlRules.entier(args, "qualite", 70, 30, 95)
        val bitmap = takeScreenshotBitmap(service)
        val largeurEcran = bitmap.width
        val hauteurEcran = bitmap.height
        val image = encoder(bitmap, coteMax, qualiteDepart) ?: throw ControleError("capture impossible")
        bitmap.recycle()
        captureRef = Reference(largeurEcran, hauteurEcran, ControleService.currentWindowClass)
        return buildJsonObject {
            put("mime", "image/jpeg")
            put("largeur", image.w)
            put("hauteur", image.h)
            put("largeur_ecran", largeurEcran)
            put("hauteur_ecran", hauteurEcran)
            put("rotation", rotationEcran(service))
            put("donnees_b64", image.b64)
        }
    }

    /** A JPEG of the capture under the frame limit: the quality goes down first, then the size; null if nothing passes. */
    private class Image(val b64: String, val w: Int, val h: Int)

    private fun encoder(bitmap: android.graphics.Bitmap, coteMax: Int, qualiteDepart: Int): Image? {
        var cote = coteMax
        var qualite = qualiteDepart
        while (cote >= 1) {
            val (w, h) = ControlRules.scaledSize(bitmap.width, bitmap.height, cote)
            val petit = android.graphics.Bitmap.createScaledBitmap(bitmap, w, h, true)
            val sortie = java.io.ByteArrayOutputStream()
            petit.compress(android.graphics.Bitmap.CompressFormat.JPEG, qualite, sortie)
            if (petit !== bitmap) petit.recycle()
            val b64 = android.util.Base64.encodeToString(sortie.toByteArray(), android.util.Base64.NO_WRAP)
            if (b64.length <= TRAME_CAPTURE_MAX_CHARS) return Image(b64, w, h)
            if (qualite - 10 >= QUALITE_MIN) {
                qualite -= 10
            } else {
                cote = (cote * 0.75).toInt()
                qualite = QUALITE_MIN
            }
        }
        return null
    }

    /**
     * Screenshot (API 30+, `takeScreenshot` with the service's canTakeScreenshot). The callback runs
     * on [mainExecutor]: a single thread, shared by the captures. The interval error of Android is
     * `capture_trop_rapide`; the other failures are normalised as `capture_echec (code n)`.
     */
    @android.annotation.SuppressLint("NewApi")
    private suspend fun takeScreenshotBitmap(service: ControleService): android.graphics.Bitmap =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            service.takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val hw = android.graphics.Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        result.hardwareBuffer.close()
                        if (hw == null) {
                            cont.resumeWith(Result.failure(ControleError("capture_echec (code 0)")))
                        } else {
                            val copie = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            hw.recycle()
                            cont.resumeWith(Result.success(copie))
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        val erreur = if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                            ControleError("capture_trop_rapide")
                        } else {
                            ControleError("capture_echec (code $errorCode)")
                        }
                        cont.resumeWith(Result.failure(erreur))
                    }
                },
            )
        }

    private fun arbre(service: ControleService, args: JsonObject): JsonElement {
        // rootInActiveWindow est nul sur certaines fenêtres (dialogues d'appairage, Réglages) : on prend alors
        // la fenêtre active ou focalisée de la liste des fenêtres interactives.
        val root = service.rootInActiveWindow ?: racineDeRepli(service) ?: refuser("aucune fenetre active")
        noeuds.clear()
        val max = ControlRules.entier(args, "max_noeuds", 400, 1, 2000)
        val liste = buildJsonArray {
            parcourir(root, max) { id, n ->
                add(buildJsonObject {
                    put("id", id)
                    put("classe", n.className?.toString().orEmpty())
                    put("texte", n.text?.toString().orEmpty())
                    put("desc", n.contentDescription?.toString().orEmpty())
                    put("ressource", n.viewIdResourceName.orEmpty())
                    put("bornes", bornes(n))
                    put("cliquable", n.isClickable)
                    put("editable", n.isEditable)
                    put("defilable", n.isScrollable)
                    if (n.isCheckable) put("coche", n.isChecked)
                    put("focus", n.isFocused)
                })
            }
        }
        return buildJsonObject {
            put("paquet", root.packageName?.toString().orEmpty())
            ControleService.currentWindowClass?.let { put("activite", it) }
            put("noeuds", liste)
        }
    }

    /** The bounds of a node on the real screen, as `[gauche, haut, droite, bas]`. */
    private fun bornes(n: AccessibilityNodeInfo): JsonArray {
        val r = android.graphics.Rect()
        n.getBoundsInScreen(r)
        return JsonArray(listOf(r.left, r.top, r.right, r.bottom).map { JsonPrimitive(it) })
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun touche(service: ControleService, args: JsonObject): JsonElement {
        // Entrée du clavier : l'action « IME entrée » du champ qui a le focus (API 30).
        if (args.string("nom") == "entree") {
            val champ = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: refuser("pas_de_champ")
            if (!entreeClavier(champ)) refuser("action_refusee")
            return buildJsonObject { put("ok", true) }
        }
        val action = when (args.string("nom")) {
            "retour" -> AccessibilityService.GLOBAL_ACTION_BACK
            "accueil" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "reglages_rapides" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "verrouiller" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            else -> null
        } ?: refuser("touche_inconnue")
        if (!service.performGlobalAction(action)) refuser("action_refusee")
        return buildJsonObject { put("ok", true) }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun entreeClavier(champ: AccessibilityNodeInfo): Boolean =
        champ.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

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
            else -> refuser("page_inconnue")
        }
        service.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return buildJsonObject { put("ok", true) }
    }

    private fun ouvrirApp(service: ControleService, args: JsonObject): JsonElement {
        val paquet = args.string("paquet") ?: refuser("paquet_absent")
        val intent = service.packageManager.getLaunchIntentForPackage(paquet)
            ?: refuser("appli_introuvable")
        service.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return buildJsonObject { put("ok", true) }
    }

    /**
     * Lance une intention bornée (contrat, `ouvrir_intention`) : action fermée, paquet et activité
     * validés par [ControlRules.intention]. Pas de `resolveActivity` préalable (visibilité des paquets
     * d'Android 11) : l'échec de lancement se lit à `startActivity`.
     */
    private fun ouvrirIntention(service: ControleService, args: JsonObject): JsonElement {
        val demande = try {
            ControlRules.intention(args)
        } catch (e: IllegalArgumentException) {
            throw ControleError(e.message ?: "argument_mal_forme", e)
        }
        val paquet = demande.paquet
        val activite = demande.activite
        // `principal` sans activité : l'intent de lancement du paquet (comme ouvrir_app) ; l'ACTION_MAIN
        // + CATEGORY_LAUNCHER restreint au seul paquet ne se résout pas depuis le service (activite_introuvable).
        val lancement = if (paquet != null && intentionParLancementDuPaquet(demande.action, paquet, activite)) {
            service.packageManager.getLaunchIntentForPackage(paquet)
        } else {
            null
        }
        val intent = lancement ?: when (demande.action) {
            "voir" -> android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(demande.uri))
            "principal" -> android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            "reglages_appli" -> android.content.Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:${demande.paquet}"),
            )
            else -> android.content.Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, demande.paquet)
        }
        // Réglages et notifications : le paquet est la cible du réglage (Uri, extra), pas le lanceur ;
        // le restreindre au paquet fait échouer la résolution (activite_introuvable).
        if (lancement == null && paquet != null && activite != null && intentionCibleLeLanceur(demande.action)) {
            intent.setClassName(paquet, activite)
        } else if (lancement == null && paquet != null && intentionCibleLeLanceur(demande.action)) {
            intent.setPackage(paquet)
        }
        try {
            service.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: android.content.ActivityNotFoundException) {
            throw ControleError("activite_introuvable", e)
        } catch (e: SecurityException) {
            throw ControleError("activite_non_exportee", e)
        }
        return buildJsonObject { put("ok", true) }
    }

    /**
     * Toucher. Avec `noeud` : l'action du nœud (`ACTION_CLICK`, ou `ACTION_LONG_CLICK` si `long`) s'il
     * est cliquable, sinon un geste au centre de ses bornes. Sans nœud : un geste en (x, y), long
     * (800 ms) ou bref. Un nœud cliquable qui refuse l'action répond `action_refusee`.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private suspend fun toucher(service: ControleService, args: JsonObject): JsonElement {
        val long = args.booleen("long") ?: false
        val id = args.string("noeud")
        if (id != null) {
            val noeud = noeuds[id] ?: refuser("noeud_inconnu")
            if (noeud.isClickable) {
                val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                if (!noeud.performAction(action)) refuser("action_refusee")
                return buildJsonObject { put("ok", true) }
            }
            val r = android.graphics.Rect()
            noeud.getBoundsInScreen(r)
            geste(service, Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, if (long) DUREE_LONG_MS else DUREE_BREF_MS)
            return buildJsonObject { put("ok", true) }
        }
        verifierEcran(args)
        val x = args.int("x") ?: refuser("argument_absent:x")
        val y = args.int("y") ?: refuser("argument_absent:y")
        geste(service, Path().apply { moveTo(x.toFloat(), y.toFloat()) }, if (long) DUREE_LONG_MS else DUREE_BREF_MS)
        return buildJsonObject { put("ok", true) }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private suspend fun glisser(service: ControleService, args: JsonObject): JsonElement {
        val x1 = args.int("x1") ?: refuser("argument_absent:x1")
        val y1 = args.int("y1") ?: refuser("argument_absent:y1")
        val x2 = args.int("x2") ?: refuser("argument_absent:x2")
        val y2 = args.int("y2") ?: refuser("argument_absent:y2")
        val duree = ControlRules.entier(args, "duree_ms", 300, 50, 2000).toLong()
        verifierEcran(args)
        val chemin = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
        geste(service, chemin, duree)
        return buildJsonObject { put("ok", true) }
    }

    /**
     * Met du texte dans le champ d'un nœud (ou du focus), 500 caractères au plus. `remplacer` vaut
     * true par défaut ; à false, le texte s'ajoute à la suite. Un champ de mot de passe ne reçoit
     * que le remplacement, jamais un ajout. Seule la longueur est journalisée.
     */
    private fun saisir(service: ControleService, args: JsonObject): JsonElement {
        val texte = args.string("texte") ?: refuser("argument_absent:texte")
        if (texte.length > SAISIE_MAX_CHARS) refuser("texte_trop_long")
        val remplacer = args.booleen("remplacer") ?: true
        val id = args.string("noeud")
        val noeud = if (id != null) {
            noeuds[id] ?: refuser("noeud_inconnu")
        } else {
            service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } ?: refuser("pas_de_champ")
        if (!noeud.isEditable) refuser("aucun champ de saisie")
        if (noeud.isPassword && !remplacer) refuser("champ_protege")
        val valeur = if (remplacer) texte else (noeud.text?.toString().orEmpty() + texte)
        val ok = noeud.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, valeur)
        })
        if (!ok) refuser("action_refusee")
        return buildJsonObject { put("ok", true); put("longueur", texte.length) }
    }

    /**
     * Refuse le geste aux coordonnées si l'écran a changé depuis la dernière capture (contrat,
     * « ecran_change ») : la taille envoyée avec le geste, la classe de la fenêtre active. Rien à
     * comparer (pas de capture, pas de taille) : le geste passe.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun verifierEcran(args: JsonObject) {
        val taille = args["taille_ecran"]
        val (w, h) = tailleEcran()
        if (ControlRules.screenChanged(taille, w, h)) refuser(ControlRules.ERREUR_ECRAN_CHANGE)
        val ref = captureRef ?: return
        val classe = ControleService.currentWindowClass
        if (ref.classe != null && classe != null && ref.classe != classe) {
            refuser(ControlRules.ERREUR_ECRAN_CHANGE)
        }
    }

    /** The size in pixels of the real screen, from the window manager's bounds (API 30+). */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun tailleEcran(): Pair<Int, Int> {
        val manager = ControleService.instance?.getSystemService(android.view.WindowManager::class.java)
            ?: refuser("service_desactive")
        val bornes = manager.currentWindowMetrics.bounds
        return bornes.width() to bornes.height()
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
        if (!reussi) refuser("action_refusee")
    }

    /** Walks the tree breadth-first, numbering the nodes it keeps (at most [max]). */
    private fun parcourir(root: AccessibilityNodeInfo, max: Int, visit: (String, AccessibilityNodeInfo) -> Unit) {
        val file = ArrayDeque<AccessibilityNodeInfo>()
        file.add(root)
        while (file.isNotEmpty() && noeuds.size < max) {
            val n = file.removeFirst()
            val id = "n${noeuds.size}"
            noeuds[id] = n
            visit(id, n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { file.add(it) }
        }
    }

    private const val TRAME_CAPTURE_MAX_CHARS = 900_000
    private const val QUALITE_MIN = 30
    private const val SAISIE_MAX_CHARS = 500
    private const val DUREE_BREF_MS = 50L
    private const val DUREE_LONG_MS = 800L
}

/** Les réglages système (contrat, « Commandes » : `reglage_lire`, `reglage_ecrire`), à part pour borner l'objet des commandes. */
object ControleReglages {

    /** Lit un réglage système, sécurisé ou global (contrat : `espace` ∈ system, secure, global). */
    fun lire(context: Context, args: JsonObject): JsonElement {
        val espace = args.string("espace") ?: refuser("argument_absent:espace")
        val cle = args.string("cle") ?: refuser("argument_absent:cle")
        if (cle in ControlRules.NON_PERMIS_SANS_ROOT) refuser(ControlRules.ERREUR_RACINE)
        val resolver = context.contentResolver
        val valeur = try {
            when (espace) {
                "system" -> Settings.System.getString(resolver, cle)
                "secure" -> Settings.Secure.getString(resolver, cle)
                "global" -> Settings.Global.getString(resolver, cle)
                else -> refuser("espace_inconnu")
            }
        } catch (e: SecurityException) {
            throw ControleError(ControlRules.ERREUR_RACINE, e)
        }
        return buildJsonObject { put("espace", espace); put("cle", cle); put("valeur", valeur) }
    }

    /**
     * Écrit un réglage (contrat, « Types des valeurs ») : `nom` et `valeur`. Chaque écriture demande
     * sa permission Android ; une absente est `permission_manquante:<nom>`. Luminosité 0..255, veille
     * 15..1800 s, volume 0..100 %. La lampe est la première caméra qui a un flash.
     */
    fun ecrire(context: Context, args: JsonObject): JsonElement {
        if (args.containsKey("espace")) {
            if (args.containsKey("nom")) refuser("argument_mal_forme:nom")
            return ecrireBrut(context, args)
        }
        val nom = args.string("nom") ?: refuser("argument_absent:nom")
        if (nom in ControlRules.NON_PERMIS_SANS_ROOT) refuser(ControlRules.ERREUR_RACINE)
        val valeur = args["valeur"] ?: refuser("argument_absent:valeur")
        val resolver = context.contentResolver
        fun systeme(cle: String, v: Int) {
            if (!Settings.System.canWrite(context)) refuser(ControlRules.permissionManquante("WRITE_SETTINGS"))
            Settings.System.putInt(resolver, cle, v)
        }
        when (nom) {
            "luminosite" -> systeme(Settings.System.SCREEN_BRIGHTNESS, entier(valeur, 0, 255, nom))
            "veille_ecran_s" -> systeme(Settings.System.SCREEN_OFF_TIMEOUT, entier(valeur, 15, 1800, nom) * 1000)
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
                val manager = context.getSystemService(android.app.NotificationManager::class.java)
                    ?: refuser("service_desactive")
                if (!manager.isNotificationPolicyAccessGranted) {
                    refuser(ControlRules.permissionManquante("ACCESS_NOTIFICATION_POLICY"))
                }
                val filtre = if (booleen(valeur, nom)) {
                    android.app.NotificationManager.INTERRUPTION_FILTER_NONE
                } else {
                    android.app.NotificationManager.INTERRUPTION_FILTER_ALL
                }
                manager.setInterruptionFilter(filtre)
            }
            "lampe" -> {
                val camera = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
                    ?: refuser("service_desactive")
                val id = premiereCameraAFlash(camera) ?: refuser("lampe_absente")
                camera.setTorchMode(id, booleen(valeur, nom))
            }
            "volume" -> {
                val obj = valeur as? JsonObject ?: refuser("argument_mal_forme:volume")
                val index = ControlRules.fluxVolume(obj.string("flux") ?: "") ?: refuser("flux_inconnu")
                val niveau = entier(obj["niveau"] ?: refuser("argument_absent:niveau"), 0, 100, "niveau")
                val audio = context.getSystemService(android.media.AudioManager::class.java)
                    ?: refuser("service_desactive")
                val flux = flux(index)
                try {
                    audio.setStreamVolume(flux, ControlRules.volumeIndex(niveau, audio.getStreamMaxVolume(flux)), 0)
                } catch (e: SecurityException) {
                    throw ControleError(ControlRules.permissionManquante("ACCESS_NOTIFICATION_POLICY"), e)
                }
            }
            else -> refuser("reglage_inconnu:$nom")
        }
        return buildJsonObject { put("ok", true) }
    }

    /**
     * L'écriture brute (contrat, `reglage_ecrire` avec `espace`) : une clé de `system` ou `secure`,
     * valeur chaîne ou nombre. `secure` exige WRITE_SECURE_SETTINGS (accordée une fois par adb). La
     * valeur n'est jamais renvoyée ni journalisée.
     */
    private fun ecrireBrut(context: Context, args: JsonObject): JsonElement {
        val (espace, cle, valeur) = try {
            ControlRules.ecritureBrute(args)
        } catch (e: IllegalArgumentException) {
            throw ControleError(e.message ?: "argument_mal_forme", e)
        }
        val resolver = context.contentResolver
        try {
            val ok = if (espace == "system") {
                if (!Settings.System.canWrite(context)) refuser(ControlRules.permissionManquante("WRITE_SETTINGS"))
                Settings.System.putString(resolver, cle, valeur)
            } else {
                if (context.checkSelfPermission(WRITE_SECURE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    refuser(ControlRules.permissionManquante("WRITE_SECURE_SETTINGS"))
                }
                Settings.Secure.putString(resolver, cle, valeur)
            }
            if (!ok) refuser("ecriture_refusee")
        } catch (e: IllegalArgumentException) {
            throw ControleError("cle_non_permise", e)
        } catch (e: SecurityException) {
            throw ControleError(ControlRules.ERREUR_RACINE, e)
        }
        return buildJsonObject { put("ok", true); put("espace", espace); put("cle", cle) }
    }

    private const val WRITE_SECURE = "android.permission.WRITE_SECURE_SETTINGS"

    /** The first camera that has a flash (`FLASH_INFO_AVAILABLE`), or null when there is none. */
    private fun premiereCameraAFlash(camera: android.hardware.camera2.CameraManager): String? =
        camera.cameraIdList.firstOrNull { id ->
            camera.getCameraCharacteristics(id)
                .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }

    /** The Android stream of a volume flow index (musique, sonnerie, notification, alarme, appel). */
    private fun flux(index: Int): Int = when (index) {
        0 -> android.media.AudioManager.STREAM_MUSIC
        1 -> android.media.AudioManager.STREAM_RING
        2 -> android.media.AudioManager.STREAM_NOTIFICATION
        3 -> android.media.AudioManager.STREAM_ALARM
        else -> android.media.AudioManager.STREAM_VOICE_CALL
    }

    private fun entier(v: JsonElement, min: Int, max: Int, nom: String): Int {
        val n = (v as? JsonPrimitive)?.intOrNull ?: refuser("argument_mal_forme:$nom")
        if (n !in min..max) refuser("argument_hors_bornes:$nom")
        return n
    }

    private fun booleen(v: JsonElement, nom: String): Boolean =
        (v as? JsonPrimitive)?.booleanOrNull ?: refuser("argument_mal_forme:$nom")
}

/** La rotation de l'affichage par défaut, en degrés : 0, 90, 180 ou 270 (contrat, « rotation »). */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
private fun rotationEcran(service: ControleService): Int {
    val affichage = service.getSystemService(android.hardware.display.DisplayManager::class.java)
        ?.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return 0
    return when (affichage.rotation) {
        android.view.Surface.ROTATION_90 -> 90
        android.view.Surface.ROTATION_180 -> 180
        android.view.Surface.ROTATION_270 -> 270
        else -> 0
    }
}

/** A boolean argument, or null when absent. Anything but `true` or `false` refuses the command. */
private fun JsonObject.booleen(cle: String): Boolean? {
    val element = this[cle] ?: return null
    return (element as? JsonPrimitive)?.booleanOrNull ?: refuser("argument_mal_forme:$cle")
}

/** An integer argument, or null when absent or not an integer. */
private fun JsonObject.int(cle: String): Int? = (this[cle] as? JsonPrimitive)?.intOrNull

/** A normalised refusal of the control, sent back as the `erreur` of the answer. */
class ControleError(val code: String, cause: Throwable? = null) : RuntimeException(code, cause)

/** Refuse la commande avec son code normalisé (contrat, « Erreurs normalisées »). */
private fun refuser(code: String): Nothing = throw ControleError(code)

/** L'état de l'appareil (`etat_appareil`) : app, batterie, réseau. Lecture seule, rien de sensible. */
object ControleEtat {
    /**
     * L'état de l'appareil (contrat, `etat_appareil`) : l'app (version, service, écran, permissions
     * d'écriture), la batterie (niveau, charge, source) et le réseau (type, VPN, validé, mesuré). Ni
     * Wi-Fi détaillé (`wifi_info`), ni adresse, ni identifiant : rien de sensible.
     */
    fun etat(context: Context): JsonElement {
        val paquetInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            paquetInfo.longVersionCode
        } else {
            versionCodeAncien(paquetInfo)
        }
        val alimentation = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val niveau = alimentation?.let {
            ControlRules.niveauBatterie(
                it.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1),
                it.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1),
            )
        }
        val source = alimentation?.let {
            when (it.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)) {
                android.os.BatteryManager.BATTERY_PLUGGED_AC -> "secteur"
                android.os.BatteryManager.BATTERY_PLUGGED_USB -> "usb"
                android.os.BatteryManager.BATTERY_PLUGGED_WIRELESS -> "sans_fil"
                0 -> "aucune"
                else -> null
            }
        }
        val enCharge = alimentation?.let { it.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0 }
        val reseau = reseauEtat(context)
        val ecranAllume = context.getSystemService(android.os.PowerManager::class.java)?.isInteractive
        val notifications = context.getSystemService(android.app.NotificationManager::class.java)
        return buildJsonObject {
            putJsonObject("app") {
                put("version", paquetInfo.versionName.orEmpty())
                put("code", code)
                put("service_controle", ControleService.instance != null)
                put("ecran_allume", ecranAllume?.let { JsonPrimitive(it) } ?: JsonNull)
                put("ecran_verrouille", ControleCommands.ecranVerrouille(context))
                putJsonObject("permissions") {
                    put("write_settings", Settings.System.canWrite(context))
                    put("write_secure_settings", context.checkSelfPermission(
                        "android.permission.WRITE_SECURE_SETTINGS",
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                    put("notification_policy", notifications?.isNotificationPolicyAccessGranted ?: false)
                }
            }
            putJsonObject("batterie") {
                put("niveau", niveau?.let { JsonPrimitive(it) } ?: JsonNull)
                put("en_charge", enCharge?.let { JsonPrimitive(it) } ?: JsonNull)
                put("source", source?.let { JsonPrimitive(it) } ?: JsonNull)
            }
            put("reseau", reseau)
        }
    }

    /**
     * Le réseau actif (contrat, `etat_appareil`) : sous VPN, le type se lit sur les autres transports.
     * `type` ∈ wifi, cellulaire, ethernet, aucun, inconnu ; `valide` = NET_CAPABILITY_VALIDATED ;
     * `mesure` = absence de NOT_METERED.
     */
    private fun reseauEtat(context: Context): JsonObject {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
        val actif = manager?.activeNetwork
        val capacites = actif?.let { manager.getNetworkCapabilities(it) }
        if (capacites == null) {
            return buildJsonObject {
                put("type", "aucun")
                put("vpn", false)
                put("valide", false)
                put("mesure", JsonNull)
            }
        }
        val type = when {
            capacites.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capacites.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellulaire"
            capacites.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "inconnu"
        }
        return buildJsonObject {
            put("type", type)
            put("vpn", capacites.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN))
            put("valide", capacites.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            put("mesure", !capacites.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        }
    }

    @Suppress("DEPRECATION")
    private fun versionCodeAncien(paquetInfo: android.content.pm.PackageInfo): Long = paquetInfo.versionCode.toLong()

    fun applis(context: Context): JsonElement {
        val lancables = context.packageManager.queryIntentActivities(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER),
            0,
        )
        return buildJsonObject {
            putJsonArray("applis") {
                lancables.forEach { info ->
                    add(buildJsonObject {
                        put("paquet", info.activityInfo.packageName)
                        put("nom", info.loadLabel(context.packageManager).toString())
                    })
                }
            }
        }
    }
}

/** The root of the active or focused window among the interactive ones, when the active root is hidden. */
private fun racineDeRepli(service: ControleService): AccessibilityNodeInfo? {
    val fenetres = service.windows.orEmpty()
    val choisie = fenetres.firstOrNull { it.isActive } ?: fenetres.firstOrNull { it.isFocused }
    return choisie?.root
}
