package com.garfiec.librechat.shared.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import com.garfiec.librechat.feature.tasks.navigation.EngineChat
import com.garfiec.librechat.feature.tasks.navigation.TasksList
import com.garfiec.librechat.feature.tasks.navigation.TasksMission
import com.garfiec.librechat.feature.tasks.navigation.TasksUsage
import com.garfiec.librechat.feature.tasks.navigation.tasksSerializersModule
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.plus
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

/** The engine shell's settings: appearance, the platform's addresses, usage, sign-out (D-077). */
@Serializable data object EngineAppSettings : NavKey

/** The global instructions' editor, opened from the settings (D-077). */
@Serializable data object EngineInstructions : NavKey

/** The conversations' spending ceilings, opened from the settings (12/10/2026). */
@Serializable data object EngineBudget : NavKey

/** Every conversation, the scheduler's runs included, unread first (16/10/2026). */
@Serializable data object EngineConversations : NavKey

/** The voice mode (27/10/2026): a room with the voice agent, opened from the drawer. */
@Serializable data object EngineVoice : NavKey

/** The phone's local relay (09/12/2026), opened from Settings, « Réseau local ». */
@Serializable data object EngineLocalNetwork : NavKey

/**
 * Every route the engine shell can hold (the conversation, Conversations, Programmées and the settings), and
 * nothing of LibreChat's. A route missing from here deserializes to nothing and a restored stack loses it.
 */
val engineShellSavedStateConfig = SavedStateConfiguration {
    serializersModule = tasksSerializersModule + SerializersModule {
        polymorphic(NavKey::class) {
            subclass(EngineAppSettings::class)
            subclass(EngineInstructions::class)
            subclass(EngineBudget::class)
            subclass(EngineConversations::class)
            subclass(EngineVoice::class)
            subclass(EngineLocalNetwork::class)
        }
    }
}

/**
 * The engine shell's back stack mutations (D-077), in one place so they can be tested.
 *
 * The conversation is the root: every drawer destination that is a conversation replaces it,
 * Programmées and the settings are pushed over it, and backing out of either lands on it again.
 * Backing out of a session at the root lands on the Conversations page, which takes its place
 * (Raphaël's rule, 20/10/2026: back used to close the app); backing out of that page closes it.
 */
class EngineNavigator(val backStack: NavBackStack<NavKey>) {

    val currentRoute: NavKey? get() = backStack.lastOrNull()

    /**
     * A one-shot request for the composer's keyboard (21/12/2026). Raised when an arrival with
     * [EngineChat.focusComposer] lands on the conversation already at the root: the entry is kept
     * (its typed text and staged attachments stay), and the request tells the screen to bring the
     * keyboard up. The screen takes it when the composer has the focus ([composerFocusTaken]).
     * Kept here, not in the screen, so it outlives an entry that sits under a mission.
     */
    var composerFocusRequested: Boolean by mutableStateOf(false)
        private set

    /** The screen took the request: it is spent. */
    fun composerFocusTaken() {
        composerFocusRequested = false
    }

    /** Pops one entry; at the floor, a session gives way to the Conversations page. */
    fun goBack() {
        if (backStack.size > 1) backStack.removeLastOrNull() else backToConversations()
    }

    /** A session alone on the stack: back shows the Conversations page rather than closing the app. */
    val backLeadsToConversations: Boolean
        get() = backStack.size == 1 && (backStack.lastOrNull() as? EngineChat)?.sessionId != null

    /** The Conversations page reached that way: the floor, so it offers the menu, not a back arrow. */
    val conversationsAtFloor: Boolean
        get() = backStack.size == 1 && backStack.lastOrNull() == EngineConversations

    /** The page slipped under the session, then the session popped: it arrives as a back, not a push. */
    fun backToConversations() {
        if (!backLeadsToConversations) return
        backStack.add(0, EngineConversations)
        backStack.removeLastOrNull()
    }

    /**
     * A blank chat as the root. A no-op when one is already all there is, the keyboard then asked
     * for only with [focusComposer] (drawer, bar, share: 21/12/2026).
     */
    fun newChat(focusComposer: Boolean = false) = openAsRoot(EngineChat(focusComposer = focusComposer))

    /**
     * A conversation as the root: any session (D-082). [focusComposer] is set by the drawer, the
     * Conversations page, a share and a mission's link (21/12/2026); a notification leaves it off, so
     * it opens the conversation without the keyboard.
     */
    fun openChat(sessionId: String, title: String, focusComposer: Boolean = false) =
        openAsRoot(EngineChat(sessionId = sessionId, title = title, focusComposer = focusComposer))

    /**
     * A new chat just came into existence on the engine: the blank entry that created it is
     * replaced by the real session's, in place, so backing out never returns to an empty composer
     * that no longer means anything.
     */
    fun chatStarted(sessionId: String, title: String) {
        val index = backStack.indexOfLast { it is EngineChat && it.sessionId == null }
        val started = EngineChat(sessionId = sessionId, title = title)
        if (index >= 0) backStack[index] = started else openAsRoot(started)
    }

    /** Conversations: pushed over the conversation, unwound to when already on the stack. */
    fun openConversations() = pushOrUnwind(EngineConversations)

    /** Programmées: pushed over the conversation, unwound to when already on the stack. */
    fun openTasks() = pushOrUnwind(TasksList)

    /** A mission's own screen, over Programmées (04/11/2026). */
    fun openMission(name: String) = pushOrUnwind(TasksMission(name))

    fun openSettings() {
        if (currentRoute != EngineAppSettings) backStack.add(EngineAppSettings)
    }

    /** The voice mode, pushed over whatever is shown. */
    fun openVoice() {
        if (currentRoute != EngineVoice) backStack.add(EngineVoice)
    }

    /** The instructions' editor, pushed over the settings. */
    fun openInstructions() {
        if (currentRoute != EngineInstructions) backStack.add(EngineInstructions)
    }

    /** The ceilings' editor, pushed over the settings. */
    fun openBudget() {
        if (currentRoute != EngineBudget) backStack.add(EngineBudget)
    }

    fun openLocalNetwork() {
        if (currentRoute != EngineLocalNetwork) backStack.add(EngineLocalNetwork)
    }

    fun openUsage() {
        if (currentRoute != TasksUsage) backStack.add(TasksUsage)
    }

    private fun pushOrUnwind(route: NavKey) {
        if (route !in backStack) {
            backStack.add(route)
            return
        }
        while (backStack.lastOrNull() != route) backStack.removeLastOrNull()
    }

    /**
     * The same place, for the root: two conversations are the same when they name the same session
     * and title, whatever the keyboard flag, so the entry is kept (its typed text, its attachments).
     * Other routes compare as before.
     */
    private fun samePlace(current: NavKey?, route: NavKey): Boolean =
        if (current is EngineChat && route is EngineChat) {
            current.sessionId == route.sessionId && current.title == route.title
        } else {
            current == route
        }

    /**
     * The root becomes [route]. Already there: the entry is kept, and only an arrival that asks for
     * the keyboard raises the request (21/12/2026: a pick of the open conversation in the drawer, a
     * new chat on a blank one, a share, a mission's link). Otherwise the entry is replaced, and the
     * request is off.
     */
    private fun openAsRoot(route: NavKey) {
        while (backStack.size > 1) backStack.removeLastOrNull()
        if (samePlace(backStack.lastOrNull(), route)) {
            if (route is EngineChat && route.focusComposer) composerFocusRequested = true
            return
        }
        backStack.removeLastOrNull()
        backStack.add(route)
        composerFocusRequested = false
    }
}
