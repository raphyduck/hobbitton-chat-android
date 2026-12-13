package com.garfiec.librechat.core.data.engine

import com.garfiec.librechat.core.data.datastore.GlobalProfileSource
import com.garfiec.librechat.core.model.chat.GlobalProfile
import com.garfiec.librechat.core.network.api.AgentEngineApi
import com.garfiec.librechat.core.network.api.SchedulerApi
import com.garfiec.librechat.core.network.di.librechatJson
import com.garfiec.librechat.core.network.engine.EngineEventParser
import com.garfiec.librechat.core.network.engine.EngineEventTransport
import com.garfiec.librechat.core.network.engine.EngineStreamClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * A mission repository over one mock engine — the engine and the scheduler both answer from it,
 * the way the suites that exercise `launch` need (the scheduler's catalogue and scope travel on
 * the same `/mcp` route of the same mock).
 *
 * The live feed is stubbed: a real parser, and a transport that never emits. None of the suites
 * built on this reads the feed.
 */
internal fun testMissionRepository(
    engine: MockEngine,
    globalProfile: GlobalProfileSource = GlobalProfileSource { GlobalProfile.NONE },
    kinds: SessionKindStore = InMemorySessionKinds(),
    reads: ConversationReads? = null,
    modelPreference: ModelPreference? = null,
    eventTransport: EngineEventTransport = SilentEventTransport,
    sharingScope: CoroutineScope? = null,
    transcripts: TranscriptCache? = null,
): EngineMissionRepository = EngineMissionRepository(
    api = AgentEngineApi(engineTestClient(engine)),
    scheduler = SchedulerApi(engineTestClient(engine), librechatJson),
    streamClient = EngineStreamClient(EngineEventParser(librechatJson)),
    eventTransport = eventTransport,
    globalProfile = globalProfile,
    kinds = kinds,
    reads = reads,
    modelPreference = modelPreference,
    sharingScope = sharingScope,
    transcripts = transcripts,
)

/**
 * Built like the real graph, `defaultRequest` included.
 *
 * Not decoration: the engine's client sets `Content-Type: application/json` there
 * (`engineModule`, `EngineModule.android.kt`), and the API services rely on it — none of them
 * calls `contentType`. A test client without it fails at « Fail to prepare request body », which
 * says nothing about the code under test and everything about the harness.
 */
internal fun engineTestClient(engine: MockEngine): HttpClient = HttpClient(engine) {
    install(ContentNegotiation) { json(librechatJson) }
    defaultRequest { contentType(ContentType.Application.Json) }
}

private object SilentEventTransport : EngineEventTransport {
    override fun stream(): Flow<ByteArray> = emptyFlow()
}

/** A [SessionKindStore] in memory: what the suites read back to see what the repository recorded. */
internal class InMemorySessionKinds(
    initial: Map<String, EngineSessionKind> = emptyMap(),
) : SessionKindStore {
    val recorded = LinkedHashMap(initial)

    override suspend fun all(): Map<String, EngineSessionKind> = recorded.toMap()

    override suspend fun recordAll(kinds: Map<String, EngineSessionKind>) {
        recorded.putAll(kinds)
    }

    override suspend fun forget(sessionId: String) {
        recorded.remove(sessionId)
    }

    override suspend fun clear() {
        recorded.clear()
    }
}

/** A [ConversationReads] in memory, counting from [floorMillis]. */
internal class InMemoryConversationReads(
    private val floorMillis: Long,
    seen: Map<String, Long> = emptyMap(),
) : ConversationReads {
    private val seen = seen.toMutableMap()

    override suspend fun snapshot(): ReadSnapshot = ReadSnapshot(floorMillis, seen.toMap())

    override suspend fun markRead(sessionId: String, atMillis: Long) {
        seen[sessionId] = maxOf(seen[sessionId] ?: 0L, atMillis)
    }

    override suspend fun keepServerReads(server: Map<String, Long>) {
        server.forEach { (session, at) -> seen[session] = maxOf(seen[session] ?: Long.MIN_VALUE, at) }
    }

    override suspend fun clear() = seen.clear()
}
