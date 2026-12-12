package com.garfiec.librechat.feature.tasks

import com.garfiec.librechat.feature.tasks.util.ChatPart
import com.garfiec.librechat.feature.tasks.util.ChatTurn
import com.garfiec.librechat.feature.tasks.util.MissionChatState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A message drawn the moment it is sent (12/12/2026), until the engine's own copy lands. */
class PendingMessageTest {

    private val earlier = ChatTurn.User("msg_1", listOf(ChatPart.Text("p1", "Bonjour")))

    @Test
    fun `the bubble shows until the transcript carries a newer message of the person`() {
        val sent = MissionChatUiState(
            chat = MissionChatState(turns = listOf(earlier)),
            pending = PendingMessage("Et demain ?", afterUserKey = "msg_1"),
        )
        assertEquals("Et demain ?", sent.shownPending)

        val echoed = sent.copy(
            chat = MissionChatState(turns = listOf(earlier, ChatTurn.User("msg_2", listOf(ChatPart.Text("p2", "Et demain ?"))))),
        )
        assertNull(echoed.shownPending)
    }

    @Test
    fun `a message of synthetic text alone does not stand for the person's`() {
        val state = MissionChatUiState(
            chat = MissionChatState(turns = listOf(earlier, ChatTurn.User("msg_note"))),
            pending = PendingMessage("Et demain ?", afterUserKey = "msg_1"),
        )
        assertEquals("Et demain ?", state.shownPending)
    }

    @Test
    fun `thinking shows while a reply is expected and nothing streams`() {
        assertTrue(MissionChatUiState(expectingReply = true).thinking)
        assertFalse(MissionChatUiState(expectingReply = true, chat = MissionChatState(streaming = true)).thinking)
        assertFalse(MissionChatUiState().thinking)
    }
}
