package com.garfiec.librechat.core.data.engine

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.di.ioDispatcher
import com.garfiec.librechat.core.data.datastore.GlobalProfileSource
import com.garfiec.librechat.core.model.engine.CreateEngineSessionRequest
import com.garfiec.librechat.core.model.engine.EngineMessage
import com.garfiec.librechat.core.model.engine.EngineModelRef
import com.garfiec.librechat.core.model.engine.EnginePromptPart
import com.garfiec.librechat.core.model.engine.EnginePromptRequest
import com.garfiec.librechat.core.model.engine.EngineProviderCatalogue
import com.garfiec.librechat.core.model.engine.EngineProviderModel
import com.garfiec.librechat.core.model.engine.EngineQuestionRequest
import com.garfiec.librechat.core.model.engine.EngineSelectableModel
import com.garfiec.librechat.core.model.engine.EngineSession
import com.garfiec.librechat.core.model.engine.EngineSessionStatus
import com.garfiec.librechat.core.model.engine.EngineStreamEvent
import com.garfiec.librechat.core.model.engine.engineHistoryEvents
import com.garfiec.librechat.core.model.engine.isAuto
import com.garfiec.librechat.core.model.scheduler.ConnectorCatalogue
import com.garfiec.librechat.core.model.scheduler.ConversationHit
import com.garfiec.librechat.core.model.scheduler.SchedulerRun
import com.garfiec.librechat.core.network.api.AgentEngineApi
import com.garfiec.librechat.core.network.api.SchedulerApi
import com.garfiec.librechat.core.network.engine.ConnectionReset
import com.garfiec.librechat.core.network.engine.EngineEventParser
import com.garfiec.librechat.core.network.engine.EngineEventTransport
import com.garfiec.librechat.core.network.engine.EngineHttpException
import com.garfiec.librechat.core.network.engine.EngineStreamClient
import com.garfiec.librechat.core.network.engine.NoConnectionReset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/**
 * One conversation as the lists show it. Since D-082 (12/10/2026) every session opens the same
 * way, whoever started it: a chat, a task of an earlier version, or a run of a scheduled mission.
 *
 * [scheduled] marks a run the scheduler started: it gets a small clock, and its [title] is the
 * mission's name rather than the scheduler's `<mission> — <due minute>` (the age at the end of the
 * row already says when). [running] claims only what the status map proves: a session that is
 * answering right now. [unread]: it moved since this device last showed it, and, for a scheduled
 * run, it has something to say (16/10/2026, [ChatScope]).
 */
/**
 * What a live session carries: its connectors, the scheduler's level, the mode its rules were
 * written for, and whether they are [stale]: written by this app itself, before the scheduler took
 * the rules over (10/11/2026), so that the first send has the scheduler rewrite them.
 */
data class SessionScopeRead(
    val connectors: Set<String>,
    val level: String?,
    val stale: Boolean = false,
    /**
     * The mode the scheduler wrote the rules for (10/11/2026): `pilote` or `provider/model`; null
     * for rules this app wrote itself before, which the first send has the scheduler rewrite.
     */
    val mode: String? = null,
    /**
     * The agent and the model the scheduler set the session on, when it is not a conversation
     * (10/11/2026: a development session runs on `code-general`, led by the coder); null for a
     * conversation, whose turns go on `chat` and the person's pick.
     */
    val agent: String? = null,
    val model: EngineModelRef? = null,
)

data class EngineChatSummary(
    val sessionId: String,
    val title: String,
    val lastActivityMillis: Long?,
    val running: Boolean,
    val kind: EngineSessionKind = EngineSessionKind.CHAT,
    val scheduled: Boolean = false,
    val unread: Boolean = false,
    /**
     * The scheduler holds the session in pause on a spending ceiling (07/11/2026): the gateway
     * refused its last step, and it resumes by itself once the budget is back. Shown first in the
     * lists, with a pause mark, so one sees at a glance what waits on the budget.
     */
    val paused: Boolean = false,
    /**
     * The session's agent asked the person a question and waits for the answer (11/11/2026,
     * Raphaël: the running dot did not tell a session to open from one to leave running). The
     * engine's pending questions, read with the list; its dot takes another colour.
     */
    val awaitingAnswer: Boolean = false,
    /** Where a search found the session (14/11/2026); null outside a search. */
    val match: SearchMatch? = null,
)

/**
 * Where a search found a session (14/11/2026, Raphaël: the search covers the content too, and
 * tells what was found by the title from what was found in the messages). [inTitle] is the title
 * the lists show ([matchesSearch]); [inMessages] the scheduler's full-text index, with the latest
 * message that matched: its [excerpt] (the words found between `⟦` and `⟧`), whether the person
 * wrote it ([byPerson]) and when ([atMillis]).
 */
data class SearchMatch(
    val inTitle: Boolean,
    val inMessages: Boolean = false,
    val excerpt: String? = null,
    val byPerson: Boolean = false,
    val atMillis: Long? = null,
)

/**
 * Which sessions a list holds (16/10/2026, Raphaël's rule). Since 19/10/2026 the drawer shows the
 * Conversations page's [ALL] too: the two lists show the same sessions; [MANUAL] is unused.
 *
 *  * [MANUAL], the drawer: the conversations the person started, never a run of the scheduler —
 *    a mission run every half hour would bury them within a morning.
 *  * [ALL], the Conversations page: every session, unread first, then by latest activity
 *    ([inboxOrder]).
 */
enum class ChatScope { MANUAL, ALL }

/**
 * Where a conversation stands in the lists (13/11/2026, Raphaël: « non lu, puis attente humain,
 * puis en cours, puis reste », the paused after those at work): the unread, then the ones whose
 * agent waits on a question to the person (the amber dot), then the ones at work (the brick dot),
 * then the paused on a spending ceiling, then the rest. A conversation takes the first that holds.
 */
fun attentionRank(chat: EngineChatSummary): Int = when {
    chat.unread -> 0
    chat.awaitingAnswer -> 1
    chat.running -> 2
    chat.paused -> 3
    else -> 4
}

/** The ranks the lists gather under one header « À suivre » (13/11/2026): unread, waiting, at work. */
const val ATTENTION_RANKS = 2

/** Whether the conversation goes under « À suivre ». */
fun needsAttention(chat: EngineChatSummary): Boolean = attentionRank(chat) <= ATTENTION_RANKS

/**
 * The lists' order ([attentionRank]), then the latest activity first in each rank: the engine's
 * `time.updated`, which moves with every message, never the session's creation.
 */
fun inboxOrder(chats: List<EngineChatSummary>): List<EngineChatSummary> =
    chats.sortedWith(
        compareBy<EngineChatSummary> { attentionRank(it) }
            .thenByDescending { it.lastActivityMillis ?: Long.MIN_VALUE },
    )

/**
 * Whether a scheduler run has something to say, and so may count as unread (16/10/2026): it said
 * so ([SchedulerRun.hasNews]), it failed, or it stopped short. A run that found nothing, one still
 * running, and one the scheduler kept no verdict for (recorded before it did, or not its own) are
 * read: a list that lit up for every half-hourly pass would point at nothing.
 */
fun runHasNews(run: SchedulerRun?): Boolean =
    run != null && (run.hasNews == true || run.succeeded == false || run.incomplete)

/**
 * Whether a session stays out of the conversation lists (19/10/2026): it is the run of a discreet
 * mission (a background mission, which speaks through a report or a decision conversation),
 * failed or not (Raphaël's rule, 20/10/2026: traiter-les-non-lus, failing on a spent budget,
 * filled the drawer; its failure stays in the mission's history under Programmées, whose row
 * turns red). [discreetSessions] names those sessions: since 04/12/2026 (Raphaël: « le drapeau
 * devrait être hérité pour chaque session ») the flag is each run's own, set by the scheduler when
 * the run starts and changed with its mission's, so a deleted mission's runs stay out
 * (`sessions_discretes`). Until then the app read the flag off the missions and a deleted
 * mission's runs all came back into the lists.
 */
fun runHidden(sessionId: String, discreetSessions: Set<String>): Boolean = sessionId in discreetSessions

/**
 * Whether a session that moved since this device showed it counts as unread: a conversation always,
 * a run when it has something to say ([runHasNews]). A discreet mission's run is not listed at all
 * ([runHidden]).
 */
fun runUnread(mission: String?, run: SchedulerRun?): Boolean = mission == null || runHasNews(run)

/**
 * The mission a listed session is a run of, or null for a conversation: the scheduler's title
 * shape, else the mission of the run the scheduler lists under the session. Null, whatever the
 * title, when the scheduler played its run INSIDE the conversation ([SchedulerRun.inConversation])
 * or when this device already recorded the session as a chat ([recorded]; a chat never has the
 * scheduler's title shape unless it was learnt so, below).
 *
 * 06/11/2026, Raphaël: « Relance winovatio negociation » stayed read whatever he and Eva wrote in
 * it. The scheduler had opened that conversation under a run's title
 * (`relance-winovatio-negociation — manuel (lancement)`) and plays the relance in it; the title
 * named the mission, the run was dropped as in-conversation, and a run without a verdict is read.
 * The conversation was also left out of the drawer with the other runs. A session seen
 * in-conversation once is recorded as a chat ([EngineSessionKind.CHAT]) so that the reading holds
 * when its run leaves the scheduler's last 200.
 */
fun missionOf(title: String?, run: SchedulerRun?, recorded: EngineSessionKind? = null): String? {
    if (run?.inConversation == true || recorded == EngineSessionKind.CHAT) return null
    return title?.let(::scheduledMissionName) ?: run?.mission
}

/**
 * The title a listed session shows: a run its mission's name as a person reads it, a conversation
 * its own title, or the mission's name when the scheduler opened it under a run's title
 * ([missionOf]), or its id when it has none.
 */
fun listedTitle(sessionId: String, title: String?, mission: String?): String {
    mission?.let { return missionDisplayName(it) }
    val shown = title.orEmpty().ifBlank { return sessionId }
    return scheduledMissionName(shown)?.let(::missionDisplayName) ?: shown
}

/**
 * What the model picker needs: the list, and the model a conversation runs on when none is picked
 * ([preselected]: the person's default from Settings when the list still offers it, the engine's
 * own otherwise, which [engineDefault] keeps for Settings to name).
 */
data class EngineModelChoice(
    val models: List<EngineSelectableModel> = emptyList(),
    val preselected: EngineSelectableModel? = null,
    val engineDefault: EngineSelectableModel? = null,
)

/**
 * The model a new conversation starts on, as the person set it in Settings (19/10/2026), by its
 * model id on the conversations' provider; null to leave the engine's default.
 */
fun interface ModelPreference {
    suspend fun modelId(): String?
}

/**
 * The app's conversations on the engine: the drawer's list, starting one, its turns and its feed.
 *
 * **Nothing is cached locally.** The engine is the source of truth: a mission that exists only on a
 * phone is a mission nobody can supervise — not from the web, not from the scheduler, not from
 * another device. That is also why the list is rebuilt on each refresh rather than merged into a
 * local store.
 */
class EngineMissionRepository(
    private val api: AgentEngineApi,
    private val scheduler: SchedulerApi,
    private val streamClient: EngineStreamClient,
    private val eventTransport: EngineEventTransport,
    private val globalProfile: GlobalProfileSource,
    /** Which session is a chat and which a task, as far as this device knows (D-077). */
    private val kinds: SessionKindStore,
    /** When this device last showed each conversation; null leaves every row read (16/10/2026). */
    private val reads: ConversationReads? = null,
    /** The person's default model (Settings, 19/10/2026); null leaves the engine's. */
    private val modelPreference: ModelPreference? = null,
    /** Drops every HTTP connection (26/10/2026): what a request that hung, or a network that changed, calls for. */
    private val connections: ConnectionReset = NoConnectionReset,
    /**
     * Where the engine's feed is shared (26/10/2026): one `GET /event` for the whole app, the
     * conversation on screen and the attention watcher reading the same frames, where each used
     * to open its own and the phone downloaded the engine's whole traffic twice. Null keeps one
     * subscription per collector (tests).
     */
    sharingScope: CoroutineScope? = null,
    /** The tails kept on the device (26/10/2026); null keeps nothing (tests). */
    private val transcripts: TranscriptCache? = null,
) {

    /** The application's scope, for the work a screen must not wait on; null in tests. */
    private val keepScope: CoroutineScope? = sharingScope

    private val feed: Flow<EngineEventParser.Parsed> = streamClient.frames(eventTransport).flowOn(ioDispatcher).let { frames ->
        sharingScope?.let { scope ->
            frames.shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = FEED_LINGER_MS), replay = 0)
        } ?: frames
    }

    /**
     * The global profile's instructions, as the engine's `system`, or null when there is nothing
     * to say.
     *
     * **Read here rather than passed in, on purpose.** Every route that puts words in front of a
     * model goes through this class, so reading the profile here is what makes « the instructions
     * apply everywhere » structural instead of a convention each caller must remember. A ViewModel
     * that forgets to thread it would silently produce a mission that never heard its owner — the
     * failure would look like the model ignoring the instructions, which is a much longer thing to
     * diagnose than a compile error.
     */
    private suspend fun instructions(): String? =
        globalProfile.current().takeIf { it.enabled }?.instructions?.takeIf { it.isNotBlank() }

    /**
     * The models a conversation may run on, and the one it runs on when none is picked: the
     * person's default ([modelPreference]) while the deployment still lists it, else the engine's.
     *
     * **Only the conversations' provider** (`hobbitton-chat`, D-082), and only as the deployment
     * declared it (`source == "config"`). The engine also carries the endpoint OpenCode ships with,
     * keyed and ready, and a turn sent there would leave the platform's gateway entirely: no cost
     * accounting, no ceiling, and none of the catalogue curated for this deployment (D-054). The
     * gateway's own provider lists the same models on the scheduled missions' budget.
     *
     * One call, both answers. Asking twice — once for the list, once for the default — would be two
     * round trips for one sheet, and two chances for them to disagree if the engine is reconfigured
     * in between.
     *
     * Sorted by label, because a map promises no order and a picker that reshuffles between two
     * openings is a picker that gets misread.
     */
    suspend fun models(): EngineModelChoice {
        val catalogue = providerCatalogue()
        val declared = catalogue.providers.filter { it.source == DECLARED_PROVIDER && it.id == CHAT_PROVIDER }

        fun selectable(providerId: String, key: String, model: EngineProviderModel?) =
            EngineSelectableModel(
                providerId = providerId,
                modelId = model?.id ?: key,
                label = model?.name?.takeIf { it.isNotBlank() } ?: (model?.id ?: key),
            )

        val models = declared
            .flatMap { p -> p.models.map { (key, m) -> selectable(p.id, key, m) } }
            .sortedBy { it.label }
        // Null when the engine names none — and then nothing is preselected, rather than a
        // first-in-the-list guess quietly becoming this deployment's default.
        val engineDefault = declared.firstNotNullOfOrNull { p ->
            catalogue.default[p.id]?.let { key -> selectable(p.id, key, p.models[key]) }
        }
        // A preference the deployment no longer lists falls back to the engine's: a turn sent to a
        // model the gateway dropped would only fail. « Piloté » (25/10/2026 « Auto », 08/11/2026
        // D-086) is not in any list: the conversation resolves it to the platform's pilot when
        // its first message is sent, and it is the default of a device that chose nothing.
        val preferredId = modelPreference?.modelId()
        val preferred = when (preferredId) {
            null, EngineSelectableModel.AUTO_MODEL_ID -> EngineSelectableModel.AUTO
            else -> models.firstOrNull { it.modelId == preferredId }
        }
        return EngineModelChoice(models = models, preselected = preferred ?: engineDefault, engineDefault = engineDefault)
    }

    /**
     * The conversations of [scope], most recently active first for the drawer ([ChatScope.MANUAL]:
     * the scheduler's runs left out), unread first for the Conversations page ([ChatScope.ALL],
     * [inboxOrder]). A run is marked ([EngineChatSummary.scheduled]) and named after its mission.
     *
     * Classified by [classifySession]: what this device recorded first, then the scheduler's title
     * shape, and only then the transcript — read for at most [MAX_CLASSIFICATION_READS] unknown
     * sessions per refresh, and the verdict recorded so it is never read again. A session that says
     * nothing yet (no message) is left out: it is either a conversation being created right now,
     * which its creator recorded, or nobody's.
     *
     * Unread ([EngineChatSummary.unread]) costs three reads per refresh, whatever the number of
     * rows: this device's read marks, the scheduler's (a conversation whose question it withdrew,
     * 22/10/2026), and, for [ChatScope.ALL], the scheduler's latest runs, which say whether each
     * had something to say ([runHasNews]). Without this device's marks, rows read as read. Those
     * reads and the sessions go together ([ListSnapshot]), off the main thread, the unknown
     * sessions' tails together too (26/10/2026 evening: five reads then up to ten in a row, each
     * parsed on the main thread, while the drawer opened).
     */
    suspend fun recentChats(
        scope: ChatScope = ChatScope.MANUAL,
        limit: Int = if (scope == ChatScope.ALL) CONVERSATIONS_SHOWN else RECENT_CHATS_SHOWN,
        // The session search (21/10/2026): over EVERY session the engine lists, not over the rows
        // already drawn, accents folded ([matchesSearch]). Blank lists as before.
        query: String = "",
        // The next page and the search (26/10/2026 evening) reuse the reads of the last [maxAgeMillis]:
        // zero, and everything is read again.
        maxAgeMillis: Long = 0,
    ): List<EngineChatSummary> = withContext(ioDispatcher) {
        // The content (14/11/2026): the scheduler's index, read beside the snapshot.
        val contentSearch = if (query.isNotBlank()) async { contentHits(query) } else null
        val snapshot = listSnapshot(scope, maxAgeMillis)
        val statuses = snapshot.statuses
        val paused = snapshot.paused
        val read = snapshot.reads
        val runs = snapshot.runs
        val sessions = snapshot.sessions
        val recorded = recordedKinds()
        val discreetSessions = snapshot.discreetSessions + runs.filterValues { it.discreet }.keys
        val searching = query.isNotBlank()
        val hits = contentSearch?.await().orEmpty()
        val readBudget = if (searching) MAX_SEARCH_CLASSIFICATION_READS else MAX_CLASSIFICATION_READS
        var classified = 0
        val learned = mutableMapOf<String, EngineSessionKind>()
        val chats = mutableListOf<EngineChatSummary>()
        var index = 0
        while (chats.size < limit && index < sessions.size) {
            // A page of rows without a transcript read, the unknown ones to be named by one, as many
            // as the budget allows; then their tails read together (26/10/2026 evening: ten reads in
            // a row while the drawer opened); then the rows that have a kind, in order, up to the
            // page. The loop walks on if the reads left the page short.
            val rows = mutableListOf<ChatRow>()
            while (rows.size < limit - chats.size && index < sessions.size) {
                val session = sessions[index++]
                // A run the scheduler played INSIDE a conversation (a reminder set from it, a relance's
                // decision; 26/10/2026) is not that conversation's kind: the session keeps its title and
                // is unread whenever it moved. Before that flag, such a conversation was listed under
                // the mission's name, read while the run lasted or when it had « rien à signaler ».
                // Whatever its title (06/11/2026: the scheduler opens a relance's conversation under a
                // run's title), and recorded as a chat so the reading outlives the scheduler's window.
                val entry = runs[session.id]
                val recordedKind = recorded[session.id]
                val mission = missionOf(session.title, entry, recordedKind)
                val run = entry?.takeUnless { it.inConversation }
                if (entry?.inConversation == true && recordedKind != EngineSessionKind.CHAT) {
                    learned[session.id] = EngineSessionKind.CHAT
                }
                val title = listedTitle(session.id, session.title, mission)
                // Before any transcript is read: a run never costs the drawer one, nor does a session
                // the search does not name, by its title or in its messages.
                val inMessages = hits[session.id]?.takeIf { it.inMessages }
                val match = if (searching) SearchMatch(inTitle = title.matchesSearch(query)).withMessages(inMessages) else null
                val left = (mission != null && scope == ChatScope.MANUAL) ||
                    runHidden(session.id, discreetSessions) ||
                    (match != null && !match.inTitle && !match.inMessages)
                if (left) continue
                // A session whose messages matched has said something: a chat unless known otherwise,
                // without a read.
                val kind = classifySession(session.title, recordedKind ?: learned[session.id], messages = null)
                    ?: EngineSessionKind.CHAT.takeIf { inMessages != null }
                if (kind == null) {
                    if (classified >= readBudget) continue
                    classified++
                }
                rows += ChatRow(session, title, mission, run, kind, match)
            }
            val unknown = rows.filter { it.kind == null }
            coroutineScope {
                unknown.map { row ->
                    async {
                        // The last two messages, not the transcript (26/10/2026: a transcript weighs up
                        // to megabytes): a user message names the agent, an assistant message the provider.
                        val messages = runCatching { api.messages(row.session.id, limit = CLASSIFICATION_TAIL) }.getOrNull()
                        row.kind = classifySession(row.session.title, null, messages)
                    }
                }.awaitAll()
            }
            unknown.forEach { row -> row.kind?.let { learned[row.session.id] = it } }
            for (row in rows) {
                if (chats.size >= limit) break
                val kind = row.kind ?: continue
                val session = row.session
                val active = statuses[session.id]
                val lastActivity = session.time?.updated ?: session.time?.created
                val moved = read?.isUnread(session.id, lastActivity) == true
                chats += EngineChatSummary(
                    sessionId = session.id,
                    title = row.title,
                    lastActivityMillis = lastActivity,
                    running = active != null && active.type != IDLE_STATUS,
                    kind = kind,
                    scheduled = row.mission != null,
                    unread = moved && runUnread(row.mission, row.run),
                    paused = session.id in paused,
                    awaitingAnswer = session.id in snapshot.asking,
                    match = row.match,
                )
            }
        }
        remember(learned)
        if (scope == ChatScope.ALL) inboxOrder(chats) else chats
    }

    /** A session the lists may show, its kind still to be named by a read when null. */
    private class ChatRow(
        val session: EngineSession,
        val title: String,
        val mission: String?,
        val run: SchedulerRun?,
        var kind: EngineSessionKind?,
        val match: SearchMatch? = null,
    )

    /**
     * What a list read costs besides the transcripts, read together: the statuses, this device's
     * and the scheduler's read marks, the scheduler's runs (for [ChatScope.ALL]), the sessions.
     * Kept for the next page and the search ([recentChats]'s `maxAgeMillis`; 26/10/2026 evening:
     * each keystroke of a search and each « Plus anciennes » read the five again).
     */
    private class ListSnapshot(
        val at: Long,
        val withRuns: Boolean,
        val statuses: Map<String, EngineSessionStatus>,
        val reads: ReadSnapshot?,
        val runs: Map<String, SchedulerRun>,
        val sessions: List<EngineSession>,
        // The sessions the scheduler keeps out of the lists (04/12/2026): every discreet run, not
        // only the last 200, so a run of any age stays out, its mission deleted or not.
        val discreetSessions: Set<String> = emptySet(),
        // The sessions the scheduler holds in pause on a spending ceiling (07/11/2026).
        val paused: Set<String> = emptySet(),
        // The sessions whose agent waits on a question to the person (11/11/2026).
        val asking: Set<String> = emptySet(),
    )

    private var listSnapshot: ListSnapshot? = null

    private suspend fun listSnapshot(scope: ChatScope, maxAgeMillis: Long): ListSnapshot {
        val now = Clock.System.now().toEpochMilliseconds()
        listSnapshot
            ?.takeIf { maxAgeMillis > 0 && now - it.at <= maxAgeMillis && (it.withRuns || scope != ChatScope.ALL) }
            ?.let { return it }
        return coroutineScope {
            val statuses = async { runCatching { api.status() }.getOrDefault(emptyMap()) }
            // The scheduler's marks are kept on the device as they come, then read back with its own:
            // a scheduler that does not answer leaves the marks of its last answer (13/12/2026).
            val local = async {
                reads?.let { store ->
                    runCatching { store.keepServerReads(serverReads()) }
                        .onFailure { Logger.w(it) { "Could not keep the scheduler's read marks" } }
                    runCatching { store.snapshot() }.getOrNull()
                }
            }
            val runs = async { if (scope == ChatScope.ALL) latestRuns() else emptyMap() }
            val discreet = async { if (scope == ChatScope.ALL) discreetSessions() else emptySet() }
            val paused = async { pausedSessionIds() }
            val asking = async {
                runCatching { api.pendingQuestions().map { it.sessionId }.toSet() }.getOrDefault(emptySet())
            }
            val sessions = async {
                api.sessions().sortedByDescending { it.time?.updated ?: it.time?.created ?: Long.MIN_VALUE }
            }
            ListSnapshot(
                at = now,
                withRuns = scope == ChatScope.ALL,
                statuses = statuses.await(),
                reads = local.await(),
                runs = runs.await(),
                sessions = sessions.await(),
                discreetSessions = discreet.await(),
                paused = paused.await(),
                asking = asking.await(),
            )
        }.also { listSnapshot = it }
    }

    /**
     * The conversation was on screen at [atMillis]: it reads as read up to then, here and at the
     * scheduler (27/10/2026): the voice reading (`lire_conversation`) starts at the first message
     * after the shared mark, so what the screen showed is never read aloud again. The server is
     * told off the caller's way when the app has a scope for it; a server that does not answer
     * costs nothing but a later voice reading starting earlier.
     */
    suspend fun markRead(sessionId: String, atMillis: Long) {
        val store = reads ?: return
        runCatching { store.markRead(sessionId, atMillis) }
            .onFailure { Logger.w(it) { "Could not record that $sessionId was read" } }
        val tell: suspend () -> Unit = {
            runCatching { scheduler.markRead(sessionId, atMillis) }
                .onFailure { Logger.w(it) { "Could not tell the scheduler that $sessionId was read" } }
        }
        keepScope?.launch { tell() } ?: tell()
    }

    /**
     * Each session's latest run, by session id. A retry continues the same session (11/10/2026), so
     * a session may carry several runs: the newest, listed first, is the one that says how it ended.
     * Empty when the scheduler cannot say: every run then reads as read, never as news.
     */
    /** The scheduler's read marks ([SchedulerApi.serverReads]); none when it does not answer. */
    private suspend fun serverReads(): Map<String, Long> =
        runCatching { scheduler.serverReads() }
            .onFailure { Logger.w(it) { "Conversations: the scheduler's read marks are unavailable" } }
            .getOrDefault(emptyMap())

    /** The sessions the scheduler keeps out of the lists; none when it does not answer. */
    private suspend fun discreetSessions(): Set<String> =
        runCatching { scheduler.discreetSessions() }
            .onFailure { Logger.w(it) { "Conversations: the scheduler's discreet sessions are unavailable" } }
            .getOrDefault(emptySet())

    /**
     * The sessions whose messages hold the words (14/11/2026), by id; none when the scheduler does
     * not answer, and the search falls back to the titles.
     */
    private suspend fun contentHits(query: String): Map<String, ConversationHit> =
        runCatching { scheduler.searchConversations(query).associateBy { it.session } }
            .onFailure { Logger.w(it) { "Search: the scheduler's index is unavailable, titles only" } }
            .getOrDefault(emptyMap())

    private suspend fun pausedSessionIds(): Set<String> =
        runCatching { scheduler.pausedSessions().map { it.session }.toSet() }
            .onFailure { Logger.w(it) { "Conversations: the scheduler's paused sessions are unavailable" } }
            .getOrDefault(emptySet())

    private suspend fun latestRuns(): Map<String, SchedulerRun> {
        val runs = runCatching { scheduler.runs() }
            .onFailure { Logger.w(it) { "Conversations: the scheduler's runs are unavailable" } }
            .getOrDefault(emptyList())
        val bySession = LinkedHashMap<String, SchedulerRun>()
        runs.forEach { run -> run.session?.let { bySession.getOrPut(it) { run } } }
        return bySession
    }

    /**
     * Starts a conversation: an engine session on the `chat` profile, then its first message.
     *
     * Since D-082 (12/10/2026) this is the only way the app starts one: chats and tasks are one
     * conversation, as on Claude.ai, and the `chat` profile carries what the tasks' did:
     *
     *  * the session stands at the titulaire's trust level (D-083, 22/10/2026): the scheduler,
     *    not the app, decides what it reaches through the annuaire. Of [connectors], only the
     *    shell still counts, the one thing that level leaves on demand. The level is recorded
     *    before the first prompt (D-071; a recording that fails is a start that fails), and with
     *    it the direct connectors the ticks name ([ConnectorCatalogue.directPerimeter]) and the
     *    conversation's [mode]: the scheduler writes the session's rules from them (10/11/2026,
     *    Raphaël: the server defines the modes, the app only says what the person chose);
     *  * the model comes from `hobbitton-chat` ([forChat]), which carries the conversations'
     *    budget (its default when none is named).
     *
     * [model] travels with the **prompt**, never with the session: since OpenCode 1.18.18
     * `POST /session` rejects a `model` key outright (HTTP 400, naming no field).
     *
     * The kind is recorded as soon as the session exists, before anything can fail: a conversation
     * whose first prompt was lost still has a place in the drawer.
     */
    suspend fun startChat(
        text: String,
        connectors: List<String>?,
        model: EngineModelRef? = null,
        files: List<EnginePromptPart> = emptyList(),
        /** The conversation's mode, `pilote` or `provider/model`: the scheduler's rules follow it. */
        mode: String = PILOTED_MODE,
    ): String {
        val catalogue = connectors()
        // D-083 (22/10/2026): the session stands at the titulaire's level and the scheduler
        // decides what that reaches through the annuaire. The ticks choose among the engine's
        // DIRECT connectors (24/10/2026, Raphaël), and the shell is the one the scheduler asks for.
        val shell = connectors?.contains(SHELL_CONNECTOR) == true
        val creation = CreateEngineSessionRequest(
            agent = CHAT_AGENT,
            title = text.trim().ifBlank { files.firstOrNull()?.filename.orEmpty() }.take(TITLE_LENGTH),
        )
        val prompt = EnginePromptRequest(
            // Files first, text last: the order the classic send uses, and OpenCode's own UI.
            parts = files + listOfNotNull(text.takeIf { it.isNotBlank() }?.let { EnginePromptPart.text(it) }),
            agent = CHAT_AGENT,
            model = chatModel(model),
            system = instructions(),
        )
        val directs = catalogue.directPerimeter(connectors)
        // One call to the scheduler, which makes the three from beside the engine (12/12/2026,
        // Raphaël: the time between a question and its answer); an older server has no such
        // route and the phone makes them itself, as before.
        scheduler.startConversation(creation, prompt, shellTick(shell), mode, directs)?.let { started ->
            recordChat(started.sessionId)
            started.failure?.let { throw it }
            return started.sessionId
        }
        val session = api.createSession(creation)
        recordChat(session.id)
        scheduler.setScope(session.id, shellTick(shell), level = TITULAR_LEVEL, mode = mode, directs = directs)
        api.prompt(sessionId = session.id, request = prompt)
        return session.id
    }

    private suspend fun recordChat(sessionId: String) {
        runCatching { kinds.record(sessionId, EngineSessionKind.CHAT) }
            .onFailure { Logger.w(it) { "Could not record a new chat's kind" } }
    }

    /**
     * The model a turn runs on: the one asked for, moved onto the conversations' provider; none for
     * « Piloté » (10/11/2026, Raphaël: the server defines the modes), and the engine runs the turn
     * on the `chat` agent's own model, which the catalogue renders as the pilot in service, on the
     * conversations' provider and budget.
     */
    private fun chatModel(requested: EngineModelRef?): EngineModelRef? =
        requested?.takeUnless { it.isAuto }?.forChat()

    /**
     * The engine's providers, kept [CATALOGUE_TTL_MS] (26/10/2026 evening): every send asked the
     * engine for them again to name the model ([chatModel]), and so did every picker. The
     * deployment's models change when the platform is reconfigured, not while a phone is open.
     */
    private suspend fun providerCatalogue(): EngineProviderCatalogue {
        val now = Clock.System.now().toEpochMilliseconds()
        providers?.takeIf { now - it.first < CATALOGUE_TTL_MS }?.let { return it.second }
        return api.providers().also { providers = now to it }
    }

    private var providers: Pair<Long, EngineProviderCatalogue>? = null

    /** Sign-out: what the process kept of this deployment is forgotten before the next sign-in. */
    fun forgetCaches() {
        providers = null
        cachedConnectors = null
        listSnapshot = null
    }

    private suspend fun recordedKinds(): Map<String, EngineSessionKind> =
        runCatching { kinds.all() }.getOrDefault(emptyMap())

    private suspend fun remember(learned: Map<String, EngineSessionKind>) {
        if (learned.isEmpty()) return
        runCatching { kinds.recordAll(learned) }
            .onFailure { Logger.w(it) { "Could not record the kinds of ${learned.size} session(s)" } }
    }

    suspend fun abort(sessionId: String) = api.abort(sessionId)

    /**
     * Deletes a conversation (09/11/2026, Raphaël: a long press on its title in the lists): the
     * engine first, which drops its messages and its sub-agents' sessions with it; a session the
     * engine no longer has counts as deleted. Then what this device kept of it: its read mark, its
     * recorded kind, its cached tail, and the lists' snapshot, so the next read shows it gone.
     */
    suspend fun deleteSession(sessionId: String) {
        unlessGone { api.deleteSession(sessionId) }
        listSnapshot = null
        reads?.let { store -> runCatching { store.forget(sessionId) }.onFailure { Logger.w(it) { "Read mark of $sessionId kept" } } }
        runCatching { kinds.forget(sessionId) }.onFailure { Logger.w(it) { "Kind of $sessionId kept" } }
        transcripts?.let { cache -> runCatching { cache.forget(sessionId) }.onFailure { Logger.w(it) { "Tail of $sessionId kept" } } }
    }

    /**
     * What the session has already said, replayed as the events a live turn would have produced.
     *
     * The transcript is the **only** place a mission's past lives: the classic routes are what
     * launched it, and the v2 durable feed knows nothing about such a session. Seeding from here and
     * tailing [events] afterwards is what makes the chat open on a conversation instead of a blank
     * page — the bug the tab shipped with on 29/08/2026.
     */
    suspend fun history(sessionId: String, limit: Int? = null): List<EngineStreamEvent> = history(sessionId, limit, clock = null)

    /** [clock]: the session's `time.updated` when the caller has just read it; null has [keepTail] read it. */
    private suspend fun history(sessionId: String, limit: Int?, clock: Long?): List<EngineStreamEvent> {
        val messages = api.messages(sessionId, limit)
        // Kept off the opening's path (26/10/2026): writing the tail reads the session's clock,
        // one more round trip, then gzips it; the screen used to wait for both before drawing.
        // Without an application scope (tests), it is written before returning.
        if (limit != null) {
            val scope = keepScope
            if (scope != null) scope.launch { keepTail(sessionId, limit, messages, clock) } else keepTail(sessionId, limit, messages, clock)
        }
        return engineHistoryEvents(messages)
    }

    /**
     * The sessions the sub-agents opened under [sessionId] (08/11/2026): what the conversation's
     * spend adds to its own messages. Never listed as conversations ([recentChats] reads roots only).
     */
    suspend fun childSessions(sessionId: String): List<EngineSession> = api.children(sessionId)

    /**
     * The tail the device kept of this conversation, to show at once; null when it kept none.
     * [CachedHistory.updated] is what [historyUnlessUpdatedAt] compares against.
     */
    suspend fun cachedHistory(sessionId: String): CachedHistory? {
        val cached = runCatching { transcripts?.read(sessionId) }.getOrNull() ?: return null
        return CachedHistory(engineHistoryEvents(cached.messages), cached.messages.size, cached.limit, cached.updated)
    }

    /**
     * The last [limit] messages, unless the session has not moved since [updatedAt] and is idle:
     * then null, and the tail the device kept is the truth. One small read of the session (and of
     * the statuses) instead of the transcript; a session that could not be read is read in full.
     */
    suspend fun historyUnlessUpdatedAt(sessionId: String, limit: Int, updatedAt: Long?): List<EngineStreamEvent>? {
        var clock: Long? = null
        if (updatedAt != null) {
            val unchanged = runCatching {
                coroutineScope {
                    val info = async { api.session(sessionId) }
                    val busy = async { api.status()[sessionId]?.let { it.type != IDLE_STATUS } ?: false }
                    clock = info.await().time?.updated
                    clock == updatedAt && !busy.await()
                }
            }.getOrDefault(false)
            if (unchanged) return null
        }
        // The clock just read goes with the tail (26/10/2026 evening): keeping it used to read the
        // session once more. Read before the messages, so a session that moves in between is read
        // again next time, never shown stale.
        return history(sessionId, limit, clock)
    }

    /** Writes the tail down with the session's clock, [clock] or read here; a clock that fails is null (refreshed next time). */
    private suspend fun keepTail(sessionId: String, limit: Int, messages: List<EngineMessage>, clock: Long?) {
        val cache = transcripts ?: return
        val updated = clock ?: runCatching { api.session(sessionId).time?.updated }.getOrNull()
        runCatching { cache.write(sessionId, CachedTranscript(updated = updated, limit = limit, messages = messages)) }
    }

    /** What the device kept of a conversation: its events, how many messages, read with which limit, the session's clock then. */
    data class CachedHistory(val events: List<EngineStreamEvent>, val messageCount: Int, val limit: Int?, val updated: Long?)

    /**
     * What is happening in the session right now. The engine's feed is global; the client keeps only
     * this session's frames.
     *
     * Read and parsed on the IO dispatcher whoever collects it (20/10/2026). The feed carries every
     * session's frames, and a frame repeats a tool's whole output each time it grows (60 000
     * characters since the scheduler's ceiling went up): parsed on the main thread, a scheduled run
     * streaming its tools froze the app until it was killed, the conversation on screen left on its
     * placeholders. The collector's own work (a state update, a chime) stays where it collects.
     */
    fun events(sessionId: String): Flow<EngineStreamEvent> = with(streamClient) { feed.forSession(sessionId) }

    /** See [ConnectionReset]: the next request opens a fresh connection, the feeds reconnect. */
    suspend fun dropConnections() = connections.dropAll()

    /**
     * Every session's events, each naming its session: what the attention watcher listens to, so a
     * question asked in a conversation nobody has open still reaches the person. Off the main
     * thread like [events]: the watcher collects it from the shell's scope, which is the main one.
     */
    fun allEvents(): Flow<EngineStreamClient.SessionEvent> = with(streamClient) { feed.perSession() }

    /**
     * The questions this session's agent is waiting on. The feed announces each one once; a screen
     * opened after it (a new chat whose first turn asked straight away, a feed that dropped) reads
     * it here, or the turn stays blocked behind a form nobody sees.
     */
    suspend fun pendingQuestions(sessionId: String): List<EngineQuestionRequest> =
        allPendingQuestions().filter { it.sessionId == sessionId }

    /** Every question waiting on the engine, all sessions: the attention watcher's catch-up. */
    suspend fun allPendingQuestions(): List<EngineQuestionRequest> = api.pendingQuestions()

    /**
     * Answers a question; the agent's turn resumes. One list of labels per question, in order.
     *
     * A question that is no longer pending (answered from another device, or its turn stopped)
     * answers 404; that is not a failure to show, the form simply has nothing left to answer.
     */
    suspend fun answerQuestion(requestId: String, answers: List<List<String>>) =
        unlessGone { api.replyQuestion(requestId, answers) }

    /** Dismisses a question: the agent carries on without the answer. A 404 is ignored as above. */
    suspend fun dismissQuestion(requestId: String) = unlessGone { api.rejectQuestion(requestId) }

    private suspend fun unlessGone(call: suspend () -> Unit) {
        try {
            call()
        } catch (e: EngineHttpException) {
            if (e.status != HTTP_NOT_FOUND) throw e
        }
    }

    /** A session's title as the engine holds it, for a notification; null when it cannot be read. */
    suspend fun sessionTitle(sessionId: String): String? =
        runCatching { api.session(sessionId).title }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * Sends a message and waits for the finished answer. The turn also streams on [events] while this
     * call is in flight, so the screen fills in token by token and this return value is the
     * reconciliation rather than the first thing the user sees.
     */
    suspend fun sendMessage(
        sessionId: String,
        text: String,
        model: EngineModelRef? = null,
        files: List<EnginePromptPart> = emptyList(),
        /**
         * `chat` for a conversation; the agent the scheduler set a development session on
         * ([SessionScopeRead.agent], 10/11/2026), which keeps its profile when the person answers.
         */
        agent: String = CHAT_AGENT,
    ): List<EngineStreamEvent> {
        // EVERY turn names its agent and its provider. A turn that names no agent does NOT stay on
        // the session's: the engine runs it on its default (a task's follow-up ran on `build`, with
        // none of the session's rules, on 29/09/2026; the server's default is a profile with no
        // tool since D-082). Since D-082 every conversation's turn is a `chat` turn (an old task,
        // a scheduled run answered from the phone), on the conversations' budget; the session's
        // own rules still decide what it may do.
        return engineHistoryEvents(
            listOf(
                api.sendMessage(
                    sessionId,
                    text,
                    model = chatModel(model),
                    files = files,
                    system = instructions(),
                    agent = agent,
                ),
            ),
        )
    }

    /**
     * The connectors a mission may be given, as the scheduler declares them.
     *
     * Kept [CATALOGUE_TTL_MS], like the engine's providers. It was kept for the whole process
     * until 28/11/2026, and the process lives for days (the push service holds it): after the
     * scheduler fused `memoire-ecriture` and `planificateur-ecriture` into `memoire` and
     * `planificateur` (25/11/2026), a phone still offered the two old connectors, the scheduler
     * read the session's ticks back under the new names, and the two boxes showed unticked
     * whenever the screen read its scope again (after a reminder, typically). Raphaël: « les
     * permissions sautent de façon aléatoire selon les sessions après un rappel ». A
     * reconfiguration now shows within ten minutes; the picker still opens without a round trip.
     */
    suspend fun connectors(): ConnectorCatalogue {
        val now = Clock.System.now().toEpochMilliseconds()
        cachedConnectors?.takeIf { now - it.first < CATALOGUE_TTL_MS }?.let { return it.second }
        return scheduler.connectors().also { cachedConnectors = now to it }
    }

    /**
     * Which connectors a **live** session currently carries, read off the engine.
     *
     * The screen had no way of knowing: it started from an empty set and only ever learned what the
     * user ticked in front of it, so a mission launched with nine connectors — by the scheduler, or
     * from the New-mission sheet — opened its conversation labelled « No connector » while its own
     * transcript showed it reading mail. Reported 30/08/2026.
     *
     * Since 10/11/2026 the scheduler records the direct connectors it wrote the rules from and
     * says them back; a session whose rules this app wrote before is read off its rules
     * ([connectorsGranted]).
     */
    suspend fun sessionConnectors(sessionId: String): Set<String> = sessionScope(sessionId).connectors

    /**
     * [sessionConnectors] together with the trust level the scheduler recorded for the session
     * (D-083): `titulaire` for a conversation this app declared, `mission` for a scheduled run,
     * null when the scheduler holds nothing for it or could not be reached. The screen lifts a
     * session that is not at the titulaire's level before the person's first message in it
     * (24/10/2026: Raphaël answered « Go ssh » in a run and the annuaire refused `ssh-distant`,
     * forbidden to autonomous missions, because the run still stood at the mission's level).
     */
    suspend fun sessionScope(sessionId: String): SessionScopeRead {
        val catalogue = connectors()
        // The annuaire's share of a session lives in the scheduler, not in the rules (D-071). A
        // session the app never recorded — the scheduler's own, or one launched before D-071 —
        // has no scope, and its chips show what its rules carry. A scheduler that cannot be
        // reached reads the same way: the chips understate rather than invent, which is the only
        // direction a capability chip may err in.
        val scope = runCatching { scheduler.scope(sessionId) }.getOrNull()
        val scoped = scope?.connectors.orEmpty()
        // Rules the scheduler wrote (10/11/2026) are read from what it recorded, the direct
        // connectors ticked: its rules are in its own order, which this app does not parse, and a
        // mode that leads without the annuaire carries no rule for it while the ticks still name it.
        // Rules this app wrote before are read back as they always were, and the first send has
        // the scheduler rewrite them ([SessionScopeRead.mode] null).
        val directs = scope?.directs
        val declared = directs?.filter { it in catalogue.connecteurs }?.toSet()
            ?: connectorsGranted(catalogue, api.session(sessionId).permission)
        return SessionScopeRead(declared + scoped.filter { it in catalogue.connecteurs }, scope?.level,
            stale = directs == null, mode = scope?.mode.takeIf { directs != null },
            agent = scope?.profile?.takeIf { it.isNotBlank() },
            model = scope?.model?.let(::modelRefOf))
    }

    /**
     * Re-grants a **live** session at the titulaire's level: the scheduler writes its rules from the
     * direct connectors [connectors] ticks and the conversation's [mode] (24/10/2026; 10/11/2026,
     * the server defines the modes; the shell among them is also what the scheduler is asked for,
     * D-083). A scheduled run opened from the app is lifted to the
     * titulaire's level by it: the person is now the one speaking to it.
     */
    suspend fun setConnectors(sessionId: String, connectors: List<String>, mode: String = PILOTED_MODE) {
        // The scheduler records the scope and writes the rules in one call (10/11/2026): the
        // shell is what the titulaire's level asks for, the direct connectors ticked and the mode
        // are what it builds the rules from. Never autonomous: someone is looking at the screen.
        val shell = SHELL_CONNECTOR in connectors
        scheduler.setScope(
            sessionId, shellTick(shell), level = TITULAR_LEVEL,
            mode = mode, directs = connectors().directPerimeter(connectors),
        )
    }

    /**
     * Records the titulaire's level for a live session WITHOUT touching its rules (26/10/2026): the
     * lift a send does when the screen could not read which connectors the session holds. The
     * whole-ruleset rewrite of [setConnectors] with an unknown list wrote an empty one, and the
     * session lost every direct tool but the questions and the to-do list (Raphaël, 26/10/2026:
     * « mes outils ne sont plus disponibles depuis ton dernier message »).
     */
    suspend fun liftToTitular(sessionId: String) {
        scheduler.setScope(sessionId, shellTick(false), level = TITULAR_LEVEL)
    }

    /** What the titulaire's level is asked for on top of what it reaches: the shell, or nothing. */
    private fun shellTick(shell: Boolean): List<String> = if (shell) listOf(SHELL_CONNECTOR) else emptyList()

    private var cachedConnectors: Pair<Long, ConnectorCatalogue>? = null

    private companion object {
        const val TITLE_LENGTH = 60

        /** The engine's answer about a question that is no longer pending. */
        const val HTTP_NOT_FOUND = 404

        /** The engine's word for a session that is doing nothing; any other status is work. */
        const val IDLE_STATUS = "idle"

        /**
         * The drawer's conversations: a few weeks of them, not an archive. The scheduler's runs
         * left it on 16/10/2026; the Conversations page lists them ([CONVERSATIONS_SHOWN]).
         */
        const val RECENT_CHATS_SHOWN = 60

        /**
         * The Conversations page: the runs too, about fifty a day once a mission passes every half
         * hour, so a few days of them. The unread are sorted first among these.
         */
        const val CONVERSATIONS_SHOWN = 200

        /**
         * Transcripts read per refresh to classify sessions this device has never seen. Each
         * verdict is recorded, so a backlog drains over a few openings instead of one slow one.
         */
        const val MAX_CLASSIFICATION_READS = 10

        /** Messages read to tell a session's kind: the last user and assistant turns suffice. */
        const val CLASSIFICATION_TAIL = 2

        /** How long the shared feed stays open after its last collector left: a conversation switch. */
        const val FEED_LINGER_MS = 5_000L

        /**
         * The same, for a search (21/10/2026): it reaches old sessions this device may never have
         * shown, and its matches are few, so it may read more of them at once.
         */
        const val MAX_SEARCH_CLASSIFICATION_READS = 40

        /**
         * `source` of a provider this deployment declared in its own `opencode.json`, as opposed
         * to `custom` for one OpenCode ships with. Measured against the live engine on 28/08/2026:
         * `hobbitton-gateway` reports `config`, OpenCode's own bundled endpoint reports `custom`.
         */
        const val DECLARED_PROVIDER = "config"

        /**
         * How long the engine's providers and the scheduler's connector catalogue are kept: a
         * reconfiguration shows within ten minutes.
         */
        const val CATALOGUE_TTL_MS = 10L * 60 * 1000
    }
}

/** How long the lists' reads serve the next page and the search before they are read again. */
const val RECENT_LIST_REUSE_MS = 30_000L

/** `provider/model` as the scheduler writes it, or null when it is not that shape. */
internal fun modelRefOf(value: String): EngineModelRef? {
    val provider = value.substringBefore('/', "")
    val model = value.substringAfter('/', "")
    return if (provider.isNotBlank() && model.isNotBlank()) EngineModelRef(provider, model) else null
}

private fun SearchMatch.withMessages(hit: ConversationHit?): SearchMatch =
    if (hit == null) {
        this
    } else {
        copy(inMessages = true, excerpt = hit.excerpt, byPerson = hit.role == "user", atMillis = hit.atMillis)
    }
