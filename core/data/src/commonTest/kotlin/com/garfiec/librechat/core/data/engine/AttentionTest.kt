package com.garfiec.librechat.core.data.engine

import com.garfiec.librechat.core.model.engine.EnginePartSnapshot
import com.garfiec.librechat.core.model.engine.EngineQuestionInfo
import com.garfiec.librechat.core.model.engine.EngineQuestionRequest
import com.garfiec.librechat.core.model.engine.EngineStreamEvent
import com.garfiec.librechat.core.network.engine.EngineStreamClient.SessionEvent
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** When a question or a finished reply rings, and what the watcher makes of the engine's feed. */
class AttentionTest {

    private class RecordingNotifier(override var inForeground: Boolean = true) : AttentionNotifier {
        val calls = mutableListOf<String>()
        val questions = mutableListOf<Pair<OpenConversation, String>>()

        override fun chime() {
            calls += "chime"
        }

        override fun showQuestion(conversation: OpenConversation, requestId: String, question: String) {
            calls += "question:$requestId"
            questions += conversation to question
        }

        override fun showReplyReady(conversation: OpenConversation) {
            calls += "reply:${conversation.sessionId}"
        }

        override fun cancelQuestion(requestId: String) {
            calls += "cancel:$requestId"
        }

        override fun cancelReplyReady(sessionId: String) {
            calls += "cancelReply:$sessionId"
        }

        override fun dismissConversation(sessionId: String) {
            calls += "dismiss:$sessionId"
        }

        override fun dismissRead(read: Collection<String>) {
            calls += "dismissRead:${read.sorted().joinToString(",")}"
        }
    }

    private fun request(id: String, session: String = "ses_1") = EngineQuestionRequest(
        id = id,
        sessionId = session,
        questions = listOf(EngineQuestionInfo(question = "Quel compte ?", header = "Compte")),
    )

    private val conversation = OpenConversation("ses_1", "Relevés")

    @Test
    fun aQuestionInTheConversationOnScreenOnlyChimes() = runTest {
        val notifier = RecordingNotifier()
        val signals = AttentionSignals(notifier) { true }
        signals.enter("ses_1")
        notifier.calls.clear()

        signals.questionAsked(request("que_1")) { conversation }

        assertEquals(listOf("chime"), notifier.calls)
    }

    @Test
    fun aQuestionElsewhereOrOutOfSightIsNotified() = runTest {
        val notifier = RecordingNotifier()
        val signals = AttentionSignals(notifier) { true }
        signals.enter("ses_autre")
        signals.questionAsked(request("que_1")) { conversation }

        signals.enter("ses_1")
        notifier.inForeground = false
        signals.questionAsked(request("que_2")) { conversation }

        assertEquals(listOf("question:que_1", "question:que_2"), notifier.calls.filter { it.startsWith("question") })
        assertEquals("Quel compte ?", notifier.questions.first().second)
    }

    @Test
    fun aQuestionRingsOnceHoweverOftenItIsAnnounced() = runTest {
        val notifier = RecordingNotifier(inForeground = false)
        val signals = AttentionSignals(notifier) { true }

        signals.questionAsked(request("que_1")) { conversation }
        signals.questionAsked(request("que_1")) { conversation }

        assertEquals(listOf("question:que_1"), notifier.calls)
    }

    @Test
    fun theSwitchOffSilencesEverything() = runTest {
        val notifier = RecordingNotifier(inForeground = false)
        val signals = AttentionSignals(notifier) { false }

        signals.questionAsked(request("que_1")) { conversation }
        signals.replyReady("ses_1") { conversation }

        assertTrue(notifier.calls.isEmpty())
    }

    @Test
    fun aReplyRingsOnlyWhenNobodyIsLookingAtIt() = runTest {
        val notifier = RecordingNotifier()
        val signals = AttentionSignals(notifier) { true }
        signals.enter("ses_1")
        signals.replyReady("ses_1") { conversation }
        signals.leave("ses_1")
        signals.replyReady("ses_1") { conversation }

        assertEquals(listOf("cancelReply:ses_1", "reply:ses_1"), notifier.calls)
    }

    @Test
    fun leavingAnotherConversationDoesNotForgetTheOneOnScreen() {
        val signals = AttentionSignals(RecordingNotifier()) { true }
        signals.enter("ses_2")
        signals.leave("ses_1")
        assertEquals("ses_2", signals.onScreen.value)
    }

    @Test
    fun theWatcherRingsWhatWasPendingThenWhatTheFeedSays() = runTest {
        val engine = MockEngine { request ->
            val title = if (request.url.encodedPath.endsWith("ses_2")) "Courrier" else "Relevés"
            respond(
                content = """{"id":"x","title":"$title"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val repository = testMissionRepository(engine)
        val notifier = RecordingNotifier(inForeground = false)
        val watcher = EngineAttentionWatcher(
            repository = repository,
            signals = AttentionSignals(notifier) { true },
            events = {
                flowOf(
                    SessionEvent("ses_2", EngineStreamEvent.QuestionAsked(request("que_2", "ses_2"))),
                    SessionEvent("ses_2", EngineStreamEvent.Idle),
                    SessionEvent("ses_2", EngineStreamEvent.QuestionClosed("que_2")),
                )
            },
            pending = { listOf(request("que_1")) },
        )

        watcher.watch()

        assertEquals(listOf("question:que_1", "question:que_2", "cancel:que_2"), notifier.calls)
        assertEquals(
            listOf(
                OpenConversation("ses_1", "Relevés"),
                OpenConversation("ses_2", "Courrier"),
            ),
            notifier.questions.map { it.first },
        )
    }

    @Test
    fun aReminderPlayedInItsConversationIsNotifiedWhenItEnds() = runTest {
        val engine = MockEngine {
            respond(
                content = """{"id":"ses_3","title":"Garagiste"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val notifier = RecordingNotifier(inForeground = false)
        val reminder = EnginePartSnapshot(type = "text", text = "$REMINDER_PREFIX « garagiste » :\n\nRelance.")
        val watcher = EngineAttentionWatcher(
            repository = testMissionRepository(engine),
            signals = AttentionSignals(notifier) { true },
            events = {
                flowOf(
                    // An ordinary turn: the person's own message, then idle. No notification here.
                    SessionEvent("ses_4", EngineStreamEvent.MessageStarted("msg_a", "user")),
                    SessionEvent("ses_4", EngineStreamEvent.PartUpdated("msg_a", "prt_a", EnginePartSnapshot("text", "Bonjour"))),
                    SessionEvent("ses_4", EngineStreamEvent.Idle),
                    // The agent quoting the marker is not a reminder either.
                    SessionEvent("ses_4", EngineStreamEvent.MessageStarted("msg_b", "assistant")),
                    SessionEvent("ses_4", EngineStreamEvent.PartUpdated("msg_b", "prt_b", reminder)),
                    SessionEvent("ses_4", EngineStreamEvent.Idle),
                    // The reminder.
                    SessionEvent("ses_3", EngineStreamEvent.MessageStarted("msg_c", "user")),
                    SessionEvent("ses_3", EngineStreamEvent.PartUpdated("msg_c", "prt_c", reminder)),
                    SessionEvent("ses_3", EngineStreamEvent.MessageStarted("msg_d", "assistant")),
                    SessionEvent("ses_3", EngineStreamEvent.Idle),
                    SessionEvent("ses_3", EngineStreamEvent.Idle),
                )
            },
            pending = { emptyList() },
        )

        watcher.watch()

        assertEquals(listOf("reply:ses_3"), notifier.calls)
    }

    /** 01/01/2027: the conversation counts as looked at only in front, and only on its own screen. */
    @Test
    fun lookingNeedsTheForegroundAndTheConversationOnScreen() {
        val notifier = RecordingNotifier(inForeground = true)
        val signals = AttentionSignals(notifier) { true }
        signals.enter("ses_1")
        assertTrue(signals.looking("ses_1"))
        assertTrue(!signals.looking("ses_2"))

        notifier.inForeground = false
        assertTrue(!signals.looking("ses_1"))
    }
}
