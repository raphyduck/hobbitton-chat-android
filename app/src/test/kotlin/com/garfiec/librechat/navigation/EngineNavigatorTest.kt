package com.garfiec.librechat.navigation

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.feature.tasks.navigation.EngineChat
import com.garfiec.librechat.feature.tasks.navigation.TasksList
import com.garfiec.librechat.feature.tasks.navigation.TasksMission
import com.garfiec.librechat.feature.tasks.navigation.TasksUsage
import com.garfiec.librechat.shared.engine.EngineAppSettings
import com.garfiec.librechat.shared.engine.EngineConversations
import com.garfiec.librechat.shared.engine.EngineInstructions
import com.garfiec.librechat.shared.engine.EngineNavigator
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

/** The engine shell's back stack (D-077): the chat is the root, everything else sits over it. */
class EngineNavigatorTest {

    private fun navigator(vararg keys: NavKey) = EngineNavigator(NavBackStack(*keys))

    @Test
    fun `a started chat replaces the blank one in place`() {
        val subject = navigator(EngineChat())

        subject.chatStarted("ses_1", "Bonjour")

        assertEquals(listOf<NavKey>(EngineChat("ses_1", "Bonjour")), subject.backStack.toList())
    }

    @Test
    fun `a chat opened from the drawer becomes the root`() {
        val subject = navigator(EngineChat("ses_1"), TasksList, TasksUsage)

        subject.openChat("ses_2", "Autre")

        assertEquals(listOf<NavKey>(EngineChat("ses_2", "Autre")), subject.backStack.toList())
    }

    @Test
    fun `a new chat from a chat under way starts blank`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))

        subject.newChat()

        assertEquals(listOf<NavKey>(EngineChat()), subject.backStack.toList())
    }

    @Test
    fun `Programmées is pushed over the chat, and unwound to rather than stacked`() {
        val subject = navigator(EngineChat("ses_1"))

        subject.openTasks()
        subject.openUsage()
        subject.openTasks()

        assertEquals(listOf<NavKey>(EngineChat("ses_1"), TasksList), subject.backStack.toList())
    }

    @Test
    fun `Conversations is pushed over the chat, and a conversation opened from it becomes the root`() {
        val subject = navigator(EngineChat("ses_1"))

        subject.openConversations()
        subject.openTasks()
        subject.openConversations()
        assertEquals(listOf<NavKey>(EngineChat("ses_1"), EngineConversations), subject.backStack.toList())

        subject.openChat("ses_2", "Une réponse")
        assertEquals(listOf<NavKey>(EngineChat("ses_2", "Une réponse")), subject.backStack.toList())
    }

    @Test
    fun `back never pops the chat itself`() {
        val subject = navigator(EngineChat())

        subject.openSettings()
        subject.goBack()
        subject.goBack()

        assertEquals(listOf<NavKey>(EngineChat()), subject.backStack.toList())
    }

    @Test
    fun `settings are not stacked twice`() {
        val subject = navigator(EngineChat())

        subject.openSettings()
        subject.openSettings()

        assertEquals(listOf<NavKey>(EngineChat(), EngineAppSettings), subject.backStack.toList())
    }

    @Test
    fun `the instructions open over the settings, once, and back returns to them`() {
        val subject = navigator(EngineChat(), EngineAppSettings)

        subject.openInstructions()
        subject.openInstructions()
        assertEquals(listOf<NavKey>(EngineChat(), EngineAppSettings, EngineInstructions), subject.backStack.toList())

        subject.goBack()
        assertEquals(listOf<NavKey>(EngineChat(), EngineAppSettings), subject.backStack.toList())
    }

    @Test
    fun `back from a session at the floor lands on Conversations, and back from there closes the app`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))

        subject.goBack()

        assertEquals(listOf<NavKey>(EngineConversations), subject.backStack.toList())
        assertEquals(true, subject.conversationsAtFloor)
        assertEquals(false, subject.backLeadsToConversations)
        subject.openChat("ses_2", "Autre")
        assertEquals(listOf<NavKey>(EngineChat("ses_2", "Autre")), subject.backStack.toList())
    }

    @Test
    fun `a blank chat at the floor still hands back to the system`() {
        val subject = navigator(EngineChat())

        subject.goBack()

        assertEquals(listOf<NavKey>(EngineChat()), subject.backStack.toList())
        assertEquals(false, subject.backLeadsToConversations)
    }

    @Test
    fun `a conversation chosen from the drawer asks for the keyboard, a notification does not`() {
        val subject = navigator(EngineChat())

        // A different conversation replaces the root: its own flag asks, not the one-shot request.
        subject.openChat("ses_2", "Autre", focusComposer = true)
        assertEquals(true, (subject.currentRoute as EngineChat).focusComposer)
        assertEquals(false, subject.composerFocusRequested)

        subject.openChat("ses_3", "Notifiée")
        assertEquals(false, (subject.currentRoute as EngineChat).focusComposer)
        assertEquals(false, subject.composerFocusRequested)
    }

    @Test
    fun `a new chat asks for the keyboard only when asked, and a blank one keeps its entry`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))

        subject.newChat()
        assertEquals(1, subject.backStack.size)
        assertEquals(null, (subject.currentRoute as EngineChat).sessionId)
        assertEquals(false, subject.composerFocusRequested)

        // The blank root is already there: it is kept, and the new chat asks for the keyboard once.
        val blank = subject.currentRoute
        subject.newChat(focusComposer = true)
        assertSame(blank, subject.currentRoute)
        assertEquals(true, subject.composerFocusRequested)
    }

    @Test
    fun `picking the conversation already open keeps the entry and asks for the keyboard`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))
        val before = subject.currentRoute

        subject.openChat("ses_1", "Bonjour", focusComposer = true)

        assertSame(before, subject.currentRoute)
        assertEquals(listOf<NavKey>(EngineChat("ses_1", "Bonjour")), subject.backStack.toList())
        assertEquals(true, subject.composerFocusRequested)
    }

    @Test
    fun `a notification on the open conversation keeps the entry and asks for nothing`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))
        val before = subject.currentRoute

        subject.openChat("ses_1", "Bonjour")

        assertSame(before, subject.currentRoute)
        assertEquals(false, subject.composerFocusRequested)
    }

    @Test
    fun `a mission's link to the conversation under it asks for the keyboard on that same root`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"), TasksList, TasksMission("x"))

        subject.openChat("ses_1", "Bonjour", focusComposer = true)

        assertEquals(listOf<NavKey>(EngineChat("ses_1", "Bonjour")), subject.backStack.toList())
        assertEquals(true, subject.composerFocusRequested)
    }

    @Test
    fun `taking the request spends it, and opening another conversation drops it`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))
        subject.openChat("ses_1", "Bonjour", focusComposer = true)

        subject.composerFocusTaken()
        assertEquals(false, subject.composerFocusRequested)

        subject.openChat("ses_1", "Bonjour", focusComposer = true)
        subject.openChat("ses_2", "Autre")
        assertEquals(false, subject.composerFocusRequested)
    }

    @Test
    fun `the keyboard request is an observed state, read by the content that shows it`() {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))
        val reads = mutableListOf<Any>()

        Snapshot.takeMutableSnapshot(readObserver = { reads += it }).run {
            enter { subject.composerFocusRequested }
            dispose()
        }
        assertTrue("reading the request must be observed", reads.isNotEmpty())
    }

    @Test
    fun `re-picking the open conversation with the keyboard flag changes the observed request`() = runBlocking {
        val subject = navigator(EngineChat("ses_1", "Bonjour"))
        val seen = snapshotFlow { subject.composerFocusRequested }
        val first = seen.first()
        assertEquals(false, first)

        // Same root, same session: the stack does not change, only the one-shot request.
        subject.openChat("ses_1", "Bonjour", focusComposer = true)
        assertEquals(true, subject.composerFocusRequested)
    }
}
