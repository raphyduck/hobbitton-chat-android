package com.garfiec.librechat.relais

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * The accessibility service of the ADB pairing (protocol 2). It is passive: it keeps only the class
 * of the active window, no text. The only command it serves is `arbre`, read through [instance] while
 * the control is granted ([ControleCommands]). Android 11 (API 30) is needed to read the tree; below,
 * the service is useless and says so.
 */
class ControleService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Seule la classe de fenêtre compte : le contenu n'est jamais gardé (contrat, « Journal »).
        val classe = event?.className?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            currentWindowClass = classe
        }
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {
        // Rien à interrompre : les gestes sont ponctuels.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    companion object {
        /** The connected service, or null when Android has not connected it (or the user turned it off). */
        @Volatile
        var instance: ControleService? = null
            private set

        /** The window class of the last window change, for « l'écran a changé ». */
        @Volatile
        var currentWindowClass: String? = null
    }
}
