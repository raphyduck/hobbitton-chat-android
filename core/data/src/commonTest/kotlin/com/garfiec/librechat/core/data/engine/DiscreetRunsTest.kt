package com.garfiec.librechat.core.data.engine

import com.garfiec.librechat.core.model.scheduler.SchedulerRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A discreet mission's runs stay out of the conversation lists, failed or not (20/10/2026), by
 * session: the flag is each run's own (04/12/2026), so a deleted mission's runs stay out.
 */
class DiscreetRunsTest {
    private val discreet = setOf("ses_guet")

    @Test
    fun `a discreet run is hidden, whatever its mission became`() {
        assertTrue(runHidden("ses_guet", discreet))
    }

    @Test
    fun `every other run and every conversation shows`() {
        assertFalse(runHidden("ses_brief", discreet))
        assertFalse(runHidden("ses_chat", emptySet()))
    }

    @Test
    fun `a run is unread when it has something to say, a conversation whenever it moved`() {
        assertTrue(runUnread("brief-crypto", SchedulerRun(mission = "brief-crypto", succeeded = false)))
        assertFalse(runUnread("brief-crypto", SchedulerRun(mission = "brief-crypto", hasNews = false)))
        assertTrue(runUnread(null, null))
    }

    /**
     * 13/11/2026, Raphaël: the unread, then those waiting on him, then those at work, then the
     * paused, then the rest; the latest activity first in each.
     */
    @Test
    fun `the unread, then the waiting, then the running, then the paused, then by activity`() {
        val chats = listOf(
            EngineChatSummary("read", "Lue", 30, running = false),
            EngineChatSummary("unread", "Non lue", 10, running = false, unread = true),
            EngineChatSummary("paused", "En pause", 50, running = false, paused = true),
            EngineChatSummary("recent", "Récente", 40, running = false),
            EngineChatSummary("running", "En cours", 60, running = true),
            EngineChatSummary("waiting", "À répondre", 5, running = true, awaitingAnswer = true),
            EngineChatSummary("unread-new", "Non lue récente", 20, running = true, unread = true),
        )
        assertEquals(
            listOf("unread-new", "unread", "waiting", "running", "paused", "recent", "read"),
            inboxOrder(chats).map { it.sessionId },
        )
        assertTrue(needsAttention(chats[5]))
        assertFalse(needsAttention(chats[2]))
    }

    /**
     * 06/11/2026: a conversation the scheduler opened under a run's title and plays a relance in
     * stayed read whatever was written in it, and out of the drawer.
     */
    @Test
    fun `a run played inside a conversation leaves it a conversation, whatever its title`() {
        val title = "relance-winovatio-negociation — manuel (lancement)"
        val inside = SchedulerRun(mission = "relance-winovatio-negociation", hasNews = false, inConversation = true)
        assertEquals("relance-winovatio-negociation", missionOf(title, null))
        assertEquals("relance-winovatio-negociation", missionOf(title, SchedulerRun(mission = "relance-winovatio-negociation")))
        assertNull(missionOf(title, inside))
        assertNull(missionOf(title, null, recorded = EngineSessionKind.CHAT))
        assertTrue(runUnread(missionOf(title, inside), null))
        assertEquals("Relance winovatio negociation", listedTitle("ses_1", title, null))
        assertEquals("Relance winovatio negociation", listedTitle("ses_1", title, "relance-winovatio-negociation"))
        assertEquals("Fuite de la Suite", listedTitle("ses_1", "Fuite de la Suite", null))
        assertEquals("ses_1", listedTitle("ses_1", " ", null))
    }
}
