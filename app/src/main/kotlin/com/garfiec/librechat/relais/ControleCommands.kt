package com.garfiec.librechat.relais

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.garfiec.librechat.core.data.relais.ControlRules
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The commands of the screen control. Only `arbre` is answered: it reads the tree of the active
 * window, which is what the ADB pairing needs (the pairing dialog's code and ip:port). Every other
 * command is refused with `commande_retiree:<nom>`, whatever the permissions granted. Errors are
 * normalised (`service_desactive`, `ecran_verrouille`, `commande_retiree:<nom>`,
 * `permission_manquante:<nom>`). The node table is rebuilt at each `arbre`.
 * Commands run one at a time under [verrou]: the node table is shared state.
 */
object ControleCommands {

    /** One command at a time: the node table is shared state. */
    private val verrou = Mutex()

    /**
     * The screen commands retired on 22/12/2026 (PR hobbitton-kit #662): the server may still send
     * them, the app answers `commande_retiree:<nom>` instead of `commande inconnue`.
     */
    val COMMANDES_RETIREES = setOf(
        "ecran_capture", "toucher", "glisser", "saisir", "touche",
        "ouvrir_app", "applis", "ouvrir_reglages", "reglage_lire", "reglage_ecrire",
        "ouvrir_intention", "etat_appareil",
    )

    /** The nodes of the last tree, by their ids (`"n0"`, `"n1"`…). */
    private val noeuds = LinkedHashMap<String, AccessibilityNodeInfo>()

    /** Runs one command. Throws [ControleError] for a normalised refusal. */
    suspend fun run(context: Context, cmd: String, args: JsonObject): JsonElement = verrou.withLock {
        // Sous Android 11 (API 30), l'arbre n'est pas servi : service_desactive, comme sans service.
        if (cmd != "arbre") refuser("commande_retiree:$cmd")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) refuser("service_desactive")
        val service = ControleService.instance ?: refuser("service_desactive")
        if (ecranVerrouille(context)) refuser("ecran_verrouille")
        arbre(service, args)
    }

    /** The screen is locked: the keyguard is up (the active window's tree would be the lock screen's). */
    internal fun ecranVerrouille(context: Context): Boolean =
        context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true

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
}

/** The root of the active or focused window among the interactive ones, when the active root is hidden. */
private fun racineDeRepli(service: ControleService): AccessibilityNodeInfo? {
    val fenetres = service.windows.orEmpty()
    val choisie = fenetres.firstOrNull { it.isActive } ?: fenetres.firstOrNull { it.isFocused }
    return choisie?.root
}

/** A normalised refusal of the control, sent back as the `erreur` of the answer. */
class ControleError(val code: String, cause: Throwable? = null) : RuntimeException(code, cause)

/** Refuse la commande avec son code normalisé (contrat, « Erreurs normalisées »). */
private fun refuser(code: String): Nothing = throw ControleError(code)
