package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.engine.CreateEngineSessionRequest
import com.garfiec.librechat.core.model.engine.EnginePromptRequest
import com.garfiec.librechat.core.model.scheduler.ChatBudget
import com.garfiec.librechat.core.model.scheduler.ConnectorCatalogue
import com.garfiec.librechat.core.model.scheduler.Consumption
import com.garfiec.librechat.core.model.scheduler.ConversationHit
import com.garfiec.librechat.core.model.scheduler.MissionEdits
import com.garfiec.librechat.core.model.scheduler.ModelPrices
import com.garfiec.librechat.core.model.scheduler.PausedSession
import com.garfiec.librechat.core.model.scheduler.PlatformRoles
import com.garfiec.librechat.core.model.scheduler.PortalIdentity
import com.garfiec.librechat.core.model.scheduler.ProviderHealth
import com.garfiec.librechat.core.model.scheduler.PushChannel
import com.garfiec.librechat.core.model.scheduler.ScheduledMission
import com.garfiec.librechat.core.model.scheduler.SchedulerRun
import com.garfiec.librechat.core.model.scheduler.SchedulerState
import com.garfiec.librechat.core.model.scheduler.SessionScope
import com.garfiec.librechat.core.model.scheduler.VoiceRoom
import com.garfiec.librechat.core.network.engine.EngineHttpException
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.request
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.path
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The scheduler, spoken to in **MCP** — because that is the only language it speaks.
 *
 * The scheduler is a connector, not a REST service: the same tools serve claude.ai, LibreChat and
 * this app, and giving it a second HTTP surface for one client would mean two ways to change a
 * schedule and two chances to make them disagree. MCP over plain HTTP is a JSON-RPC POST; there is
 * no library needed for that, and none is worth carrying into a phone for four calls.
 *
 * Two details of that protocol, both measured server-side rather than guessed:
 *
 * - the server runs `stateless_http`, so there is **no `Mcp-Session-Id` to obtain or carry** — a
 *   bridge in front of it would drop the header anyway, which is exactly what broke the brain's
 *   connector on 20 August;
 * - a response may come back as JSON *or* as a `text/event-stream` frame depending on what the
 *   edge negotiates, hence [singleFrame]. Accepting only JSON works until the day it doesn't.
 *
 * Whatever shape the answer takes, a caller sees one exception type: [EngineHttpException]
 * (review C10, 26/09/2026). A scheduler that is broken — or not the scheduler at all — may answer
 * prose where JSON was expected, an object where a string was, or an envelope without `result`;
 * each of those used to surface as an `IllegalArgumentException` or `NoSuchElementException` from
 * a `.jsonObject`/`getValue` accessor, outside the failure path the screens translate.
 */
class SchedulerApi(
    private val client: HttpClient,
    private val json: Json,
) {

    /** Every mission, its next due time and its last run — one call, because a screen wants it at once. */
    suspend fun state(): SchedulerState = decode(callTool("etat", null), "etat")

    /**
     * What the platform spent, by model and by day, over the last [days] days — both bounds
     * included, so `1` means today.
     *
     * `json_brut` is what makes this readable by a program: without it the tool answers the prose
     * a person wants in a chat. One tool serving both is deliberate — every tool a connector
     * declares is re-sent to the model on every turn, and a second one would be paid for on every
     * mission that never calls it.
     */
    suspend fun consumption(days: Int = 7): Consumption = decode(
        callTool("consommation", buildJsonObject {
            put("jours", days)
            put("json_brut", true)
        }),
        "consommation",
    )

    /**
     * Reads a tool's JSON answer, raising the scheduler's own words when it reports a failure.
     *
     * A gateway the scheduler could not reach answers `{"erreur": "…"}` rather than a report.
     * Decoding that into the expected type would raise a serialization error naming a missing key,
     * on an answer that says exactly what went wrong — so the cause is read out and raised the
     * same way a JSON-RPC error is. Shared by both gateway-backed tools: duplicating it would be
     * two places to forget the same thing.
     */
    private inline fun <reified T> decode(payload: String, tool: String): T {
        val answer = payload.asJsonObjectOrNull() ?: throw EngineHttpException(HTTP_OK, tool, UNEXPECTED_ANSWER)
        answer["erreur"]?.let { reason ->
            throw EngineHttpException(HTTP_OK, tool, reason.asStringOrNull() ?: reason.toString())
        }
        return decodeTool(tool, payload)
    }

    /** The tool's JSON as [T]; anything else is the scheduler's failure (SerializationException is an IllegalArgumentException). */
    private inline fun <reified T> decodeTool(tool: String, payload: String): T = try {
        json.decodeFromString(payload)
    } catch (e: IllegalArgumentException) {
        throw EngineHttpException(HTTP_OK, tool, "$UNEXPECTED_ANSWER: ${e.message}", e)
    }

    /**
     * The latest runs of every mission, newest first, with whether each had something to say
     * (16/10/2026): what tells a run that found nothing from one that brings news.
     *
     * The answer is a JSON **list**, which [decode] does not take; a failure still arrives as
     * `{"erreur": "…"}` or as prose, and is raised the same way.
     */
    suspend fun runs(limit: Int = RUNS_READ): List<SchedulerRun> {
        val payload = callTool("historique", buildJsonObject {
            put("limite", limit)
            put("json_brut", true)
        })
        payload.asJsonObjectOrNull()?.get("erreur")?.let { reason ->
            throw EngineHttpException(HTTP_OK, "historique", reason.asStringOrNull() ?: reason.toString())
        }
        return decodeTool("historique", payload)
    }

    /**
     * The conversations the scheduler holds as read (22/10/2026), session id to epoch millis: the
     * unread mission withdrew a question a reply had made moot, and nothing waits on the person
     * there any more. A JSON object; a failure is raised like [runs]'.
     */
    suspend fun serverReads(): Map<String, Long> {
        val payload = callTool("conversations_lues", buildJsonObject {})
        return decodeTool("conversations_lues", payload)
    }

    /**
     * The sessions the conversation lists leave out (04/12/2026, Raphaël's rule): the runs of a
     * discreet mission, of any age, even once the mission is deleted. The flag is each run's own,
     * set when it starts from its mission's and changed with the mission's. A JSON list of session
     * ids; a failure is raised like [runs]'.
     */
    suspend fun discreetSessions(): Set<String> {
        val payload = callTool("sessions_discretes", null)
        payload.asJsonObjectOrNull()?.get("erreur")?.let { reason ->
            throw EngineHttpException(HTTP_OK, "sessions_discretes", reason.asStringOrNull() ?: reason.toString())
        }
        return decodeTool<List<String>>("sessions_discretes", payload).toSet()
    }

    /**
     * The sessions whose title or messages hold every word of [text] (14/11/2026), the scheduler's
     * full-text index over every conversation, scheduled runs included, latest activity first.
     * A failure is raised like [pausedSessions]'.
     */
    suspend fun searchConversations(text: String, limit: Int = SEARCH_LIMIT): List<ConversationHit> {
        val payload = callTool(
            "chercher_conversations",
            buildJsonObject { put("texte", text); put("limite", limit) },
        )
        return decodeTool("chercher_conversations", payload)
    }

    /**
     * The sessions the scheduler holds in pause on a spending ceiling (07/11/2026): the gateway
     * refused their last step, and the scheduler resumes them itself once the budget is back. A
     * JSON list; a failure is raised like [runs]'. Cheaper than [state] for a list that is read
     * with every conversation list.
     */
    suspend fun pausedSessions(): List<PausedSession> {
        val payload = callTool("pauses_plafond", null)
        payload.asJsonObjectOrNull()?.get("erreur")?.let { reason ->
            throw EngineHttpException(HTTP_OK, "pauses_plafond", reason.asStringOrNull() ?: reason.toString())
        }
        return decodeTool("pauses_plafond", payload)
    }

    /**
     * Tells the scheduler that [sessionId] was shown here until [atMillis] (27/10/2026): its read
     * mark, the one [serverReads] gives back and the one the voice reading resumes after, is the
     * later of what the screen and the voice saw. A failure is raised like [runs]'.
     */
    suspend fun markRead(sessionId: String, atMillis: Long) {
        callTool("marquer_lue", buildJsonObject { put("conversation", sessionId); put("jusqu_a_ms", atMillis) })
    }

    /**
     * Tells the scheduler what the phone did with an urgent alert (01/01/2027): [id] is ntfy's id
     * of the message, [rang] whether the notification was posted with the alarm conditions
     * readable, [reason] why not (`expiree`, `desactivee`, `notifications`, `canal`, `volume`,
     * `dnd`, `a_l_ecran`). Idempotent on the server. Not raised: a tool the kit does not have yet
     * must not break the stream, so the caller logs the failure without its content.
     */
    suspend fun acknowledgeAlert(id: String, rang: Boolean, reason: String?) {
        callTool(
            "accuser_alerte",
            buildJsonObject {
                put("id", id)
                put("sonne", rang)
                reason?.let { put("motif", it) }
            },
        )
    }

    /**
     * Which providers answer right now.
     *
     * **This performs a real call to every model in the catalogue.** Measured server-side on
     * 23/08/2026: 1.4 to 2.6 seconds and about $0.0015 for the ten of them. It is a verification,
     * not a refresh — callers must bind it to an explicit action, never to a screen appearing.
     */
    suspend fun providers(): ProviderHealth = decode(
        callTool("fournisseurs", buildJsonObject { put("json_brut", true) }),
        "fournisseurs",
    )

    /**
     * What each model costs, in dollars per million tokens.
     *
     * **Free and instant, unlike [providers]** — the scheduler reads the price table the gateway
     * already holds in memory and calls no model. A picker may therefore ask for it as it opens.
     *
     * `json_brut` for the same reason as everywhere else here: without it the tool answers the
     * prose a person wants in a chat.
     */
    suspend fun prices(): ModelPrices = decode(
        callTool("tarifs", buildJsonObject { put("json_brut", true) }),
        "tarifs",
    )

    /**
     * The connectors a mission may be given, and the exact tool names each one opens.
     *
     * Fetched rather than copied — see [ConnectorCatalogue] for the bug that cost. Cheap and
     * side-effect free: the scheduler builds it from a table it already holds in memory.
     */
    suspend fun connectors(): ConnectorCatalogue = decode(
        callTool("connecteurs", buildJsonObject { put("json_brut", true) }),
        "connecteurs",
    )

    /**
     * Records what a session may reach through the annuaire (D-071): the connectors ticked for it.
     *
     * Called right after the session is created and before its first prompt. The engine's own
     * rules only carry the *direct* connectors; everything else is served by the annuaire, which
     * consults this record. Returns the list as recorded, so a caller can check it round-tripped.
     */
    suspend fun setScope(
        sessionId: String,
        connectors: List<String>,
        level: String? = null,
        /**
         * The conversation's mode (10/11/2026, Raphaël: the server defines the modes): `pilote`, or
         * `provider/model`. With [directs], the scheduler writes the session's rules itself, those
         * of the role that leads in that mode; without, the rules are left as they are.
         */
        mode: String? = null,
        /** The DIRECT connectors ticked, the rules' input; null leaves the rules alone. */
        directs: List<String>? = null,
    ): List<String> =
        decode<SessionScope>(
            callTool("perimetre", buildJsonObject {
                put("session", sessionId)
                putJsonArray("connecteurs") { connectors.forEach { add(it) } }
                // D-083 (22/10/2026): with a level, the scheduler derives what the session reaches
                // from WHO speaks to it; `connecteurs` then only ticks what that level leaves on
                // demand (the shell, for the titulaire).
                level?.let { put("niveau", it) }
                mode?.let { put("mode", it) }
                directs?.let { list -> putJsonArray("directs") { list.forEach { add(it) } } }
            }),
            "perimetre",
        ).connectors.orEmpty()

    /** The scope recorded for a session: its connectors (null when none is recorded) and its level. */
    suspend fun scope(sessionId: String): SessionScope =
        decode<SessionScope>(
            callTool("perimetre", buildJsonObject { put("session", sessionId) }),
            "perimetre",
        )

    /**
     * Starts a mission now. Returns the scheduler's own sentence, which is the useful thing to
     * show: it names the session, or says why it refused — « la mission tourne déjà », most often.
     */
    suspend fun run(name: String): String = callTool("lancer", buildJsonObject { put("nom", name) })

    suspend fun enable(name: String): String =
        callTool("activer", buildJsonObject { put("nom", name) })

    suspend fun disable(name: String): String =
        callTool("desactiver", buildJsonObject { put("nom", name) })

    /**
     * Changes one or two fields of a scheduled mission, leaving the rest untouched.
     *
     * `modifier`, deliberately **not** `planifier`: the latter replaces the whole mission, so
     * changing an hour would mean resending everything — including the prompt and the tool list,
     * which `etat` does not publish. This app would therefore wipe the prompt on the first
     * reschedule, silently. Server-side `modifier` merges instead.
     *
     * Null means « leave it alone ». Setting `cron` clears a one-shot's date and vice versa: a
     * mission is recurring or one-shot, never both.
     *
     * The tool takes more (`fuseau`, `modele`, `connecteurs`, the budgets…); only what a screen
     * actually sends is wired here. A new field comes with the caller that needs it.
     */
    suspend fun updateMission(
        name: String,
        cron: String? = null,
        runAt: String? = null,
        discreet: Boolean? = null,
    ): String = updateMission(name, MissionEdits(cron = cron, runAt = runAt, discreet = discreet))

    /** The mission's screen: every field a person may change there, only the touched ones sent. */
    suspend fun updateMission(name: String, edits: MissionEdits): String = callTool(
        "modifier",
        buildJsonObject {
            put("nom", name)
            edits.cron?.let { put("cron", it) }
            edits.runAt?.let { put("quand", it) }
            edits.prompt?.let { put("prompt", it) }
            edits.model?.let { put("modele", it) }
            edits.tokenBudget?.let { put("budget_tokens", it) }
            edits.timeoutSeconds?.let { put("timeout_s", it) }
            edits.toolCallCeiling?.let { put("plafond_appels", it) }
            edits.notifies?.let { put("notifier", it) }
            edits.discreet?.let { put("discrete", it) }
        },
    )

    /**
     * One mission in full (04/11/2026): what `etat` publishes for it, plus its prompt and its
     * explicit tool list, which `etat` leaves out for every screen that lists missions.
     */
    suspend fun mission(name: String): ScheduledMission =
        decode(callTool("mission", buildJsonObject { put("nom", name) }), "mission")

    /**
     * Removes a scheduled mission. **Its history survives** — that is the record of what ran, and
     * it must not disappear with the schedule.
     */
    suspend fun deleteMission(name: String): String =
        callTool("supprimer", buildJsonObject { put("nom", name) })

    /**
     * Turns an audio recording into text: `POST /transcription`, the scheduler's one plain HTTP
     * route — a file is not something JSON-RPC carries well, and this is not a tool a model calls.
     *
     * Same host, same client, same bearer as the MCP calls. The multipart carries the file as
     * `audio`, with its real name and its real audio MIME type (the server refuses anything else),
     * and [language] as `langue` when there is one — an ISO 639-1 code, or nothing at all rather
     * than a guess the server would then trust.
     *
     * Answers the words heard. Every refusal — 400 for a file it will not take, 403 for a caller it
     * will not serve, 502 when the transcription service is down — raises [TranscriptionRefused]
     * with the status and the server's own `erreur`, so a screen can say which of them it was.
     */
    suspend fun transcribe(
        audio: ByteArray,
        mime: String,
        filename: String,
        language: String? = null,
    ): String {
        val response = client.post {
            url { path("transcription") }
            // A long recording takes longer to transcribe than a tool call takes to answer — and the
            // server says nothing until the text is ready. The socket's own limit has to be lifted
            // too: left at OkHttp's 10 s read timeout, every dictation that stt-gpu took longer
            // than that to hear (language detection, then the transcription) ended in « scheduler
            // unreachable » (02/10/2026).
            timeout {
                requestTimeoutMillis = TRANSCRIPTION_TIMEOUT_MS
                socketTimeoutMillis = TRANSCRIPTION_TIMEOUT_MS
            }
            accept(ContentType.Application.Json)
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "audio",
                            audio,
                            Headers.build {
                                append(HttpHeaders.ContentType, mime)
                                append(HttpHeaders.ContentDisposition, "filename=\"${filename.forHeader()}\"")
                            },
                        )
                        language?.takeIf { it.isNotBlank() }?.let { append("langue", it) }
                    },
                ),
            )
        }
        val body = response.bodyAsText()
        val answer = body.asJsonObjectOrNull()
        if (!response.status.isSuccess()) {
            throw TranscriptionRefused(response.status.value, answer?.get("erreur")?.asStringOrNull())
        }
        return answer?.get("texte")?.asStringOrNull()
            ?: throw TranscriptionRefused(response.status.value, answer?.get("erreur")?.asStringOrNull())
    }

    /**
     * Who is signed in at the portal: `GET /identite`, the scheduler's other plain HTTP route
     * (10/10/2026). The name comes from the headers the edge copies after forward-auth, so it is the
     * portal's own answer. Null on a scheduler from before the route (404): the greeting then has no
     * name, which is not an error.
     */
    suspend fun identity(): PortalIdentity? {
        val response = client.get {
            url { path("identite") }
            accept(ContentType.Application.Json)
        }
        if (response.status == HttpStatusCode.NotFound) return null
        if (!response.status.isSuccess()) {
            throw EngineHttpException(response.status.value, response.request.method.value, response.request.url.encodedPath)
        }
        return json.decodeFromString(PortalIdentity.serializer(), response.bodyAsText())
    }

    /**
     * A room for the voice mode (27/10/2026): `POST /vocal`, a plain HTTP route like [identity].
     * Raised as [EngineHttpException] when the server refuses: 503 means the scheduler has no
     * LiveKit settings, 404 a scheduler from before the route.
     */
    suspend fun voiceRoom(): VoiceRoom {
        val response = client.post {
            url { path("vocal") }
            accept(ContentType.Application.Json)
        }
        if (!response.status.isSuccess()) {
            throw EngineHttpException(response.status.value, response.request.method.value, response.request.url.encodedPath)
        }
        return json.decodeFromString(VoiceRoom.serializer(), response.bodyAsText())
    }

    /**
     * Where to follow the server's push notifications: `GET /notifications` (19/10/2026), a plain
     * HTTP route like [identity]. Null on a scheduler from before the route (404).
     */
    suspend fun pushChannel(): PushChannel? {
        val response = client.get {
            url { path("notifications") }
            accept(ContentType.Application.Json)
        }
        if (response.status == HttpStatusCode.NotFound) return null
        if (!response.status.isSuccess()) {
            throw EngineHttpException(response.status.value, response.request.method.value, response.request.url.encodedPath)
        }
        return json.decodeFromString(PushChannel.serializer(), response.bodyAsText())
    }

    /**
     * The platform's roles and their models: `GET /roles` (08/11/2026, D-086), a plain HTTP route
     * like [identity]. What « Piloté » runs on (the pilot), what the savant is.
     * Null on a scheduler from before the route (404).
     */
    suspend fun roles(): PlatformRoles? {
        val response = client.get {
            url { path("roles") }
            accept(ContentType.Application.Json)
        }
        if (response.status == HttpStatusCode.NotFound) return null
        if (!response.status.isSuccess()) {
            throw EngineHttpException(response.status.value, response.request.method.value, response.request.url.encodedPath)
        }
        return json.decodeFromString(PlatformRoles.serializer(), response.bodyAsText())
    }

    /**
     * The ceilings of the gateway's `chat` key: `GET /plafonds` (12/10/2026), a plain HTTP route
     * like [identity] and for the same reason: it is the app's, never a tool a model may call. A
     * conversation that could raise its own ceiling would have none. Null on a scheduler from
     * before the route (404).
     */
    suspend fun chatBudget(): ChatBudget? {
        val response = client.get {
            url { path("plafonds") }
            accept(ContentType.Application.Json)
        }
        if (response.status == HttpStatusCode.NotFound) return null
        return response.budget()
    }

    /**
     * Sets the three ceilings, in dollars: `POST /plafonds`. Answers what the gateway reads back
     * after the write, which is what it applies. A refusal (400 for amounts out of order or out of
     * bounds, 502 for a gateway that did not take them) raises [ChatBudgetRefused] with the
     * server's own `erreur`.
     */
    suspend fun setChatBudget(day: Double, week: Double, month: Double): ChatBudget {
        val response = client.post {
            url { path("plafonds") }
            accept(ContentType.Application.Json)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("jour", day)
                    put("semaine", week)
                    put("mois", month)
                },
            )
        }
        return response.budget()
    }

    private suspend fun HttpResponse.budget(): ChatBudget {
        val body = bodyAsText()
        val answer = body.asJsonObjectOrNull()
        if (!status.isSuccess() || answer == null || answer["erreur"] != null) {
            throw ChatBudgetRefused(status.value, answer?.get("erreur")?.asStringOrNull())
        }
        return try {
            json.decodeFromString(ChatBudget.serializer(), body)
        } catch (e: SerializationException) {
            throw ChatBudgetRefused(status.value, UNEXPECTED_ANSWER, e)
        }
    }

    private suspend fun callTool(tool: String, arguments: JsonObject?): String {
        val envelope = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "tools/call")
            putJsonObject("params") {
                put("name", tool)
                put("arguments", arguments ?: JsonObject(emptyMap()))
            }
        }
        val response = client.post {
            url { path("mcp") }
            // Both, in this order: the server picks, and refusing the stream outright earns a 406.
            accept(ContentType.Application.Json)
            accept(ContentType.Text.EventStream)
            setBody(envelope)
        }
        return response.text(tool)
    }

    private suspend fun HttpResponse.text(tool: String): String {
        if (!status.isSuccess()) {
            throw EngineHttpException(status.value, request.url.toString(), bodyAsText())
        }
        val payload = singleFrame(bodyAsText()).asJsonObjectOrNull()
            ?: throw EngineHttpException(status.value, request.url.toString(), "$tool: $UNEXPECTED_ANSWER")

        // A JSON-RPC error is a 200 with an `error` member. Reading `result` first would throw a
        // « missing key » that names nothing, on a response that says precisely what went wrong.
        payload["error"]?.let { error ->
            val message = (error as? JsonObject)?.get("message")?.asStringOrNull() ?: error.toString()
            throw EngineHttpException(status.value, request.url.toString(), "$tool: $message")
        }

        val content = (payload["result"] as? JsonObject)?.get("content") as? JsonArray
            ?: throw EngineHttpException(status.value, request.url.toString(), "$tool: $UNEXPECTED_ANSWER")
        return content.joinToString("") { (it as? JsonObject)?.get("text")?.asStringOrNull().orEmpty() }
    }

    /**
     * A ticket of the files connector's binary channel, for a file the app deposits itself
     * (06/11/2026, Raphaël: « il faut pouvoir ajouter des vidéos également »): a video, or any file
     * too large for a message. `POST pieces-jointes/ticket` answers the one-shot PUT URL and the
     * server path the message will name. [session] is null before the conversation exists.
     */
    suspend fun uploadTicket(session: String?, filename: String?, mime: String, sizeBytes: Long): UploadTicket {
        val response = client.post {
            url { path("pieces-jointes", "ticket") }
            accept(ContentType.Application.Json)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    session?.let { put("session", it) }
                    filename?.takeIf { it.isNotBlank() }?.let { put("nom", it) }
                    put("mime", mime)
                    put("taille", sizeBytes)
                }.toString(),
            )
        }
        val answer = response.bodyAsText().asJsonObjectOrNull()
        val url = answer?.get("url")?.asStringOrNull()
        val path = answer?.get("chemin")?.asStringOrNull()
        if (!response.status.isSuccess() || url.isNullOrBlank() || path.isNullOrBlank()) {
            throw EngineHttpException(response.status.value, "POST", "pieces-jointes/ticket")
        }
        return UploadTicket(url = url, path = path)
    }

    /** The body as a JSON object, or null when it is not JSON or not an object — never a throw. */
    /**
     * A new conversation in one call (12/12/2026, Raphaël: the time between a question and its
     * answer on screen): the scheduler creates the session on the engine, records its scope at
     * the titulaire's level and sends the first prompt, all from beside the engine, where the
     * phone made three round trips before the model read a word. [session] and [prompt] are
     * the engine's own bodies, passed on as they are.
     *
     * Null when the scheduler does not know the route (an older server, a 404): the caller makes
     * the three calls itself. A session created whose scope or prompt then failed comes back with
     * its [StartedConversation.failure]: it exists, and the drawer must know it.
     */
    suspend fun startConversation(
        session: CreateEngineSessionRequest,
        prompt: EnginePromptRequest,
        connectors: List<String>,
        mode: String,
        directs: List<String>,
    ): StartedConversation? {
        val response = client.post {
            url { path("conversation") }
            accept(ContentType.Application.Json)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("session", json.encodeToJsonElement(CreateEngineSessionRequest.serializer(), session))
                    put("prompt", json.encodeToJsonElement(EnginePromptRequest.serializer(), prompt))
                    putJsonArray("connecteurs") { connectors.forEach { add(it) } }
                    put("mode", mode)
                    putJsonArray("directs") { directs.forEach { add(it) } }
                }.toString(),
            )
        }
        val created = response.bodyAsText().asJsonObjectOrNull()?.get("session")?.asStringOrNull()
        return when {
            !created.isNullOrBlank() -> StartedConversation(
                sessionId = created,
                failure = EngineHttpException(response.status.value, "POST", "conversation")
                    .takeUnless { response.status.isSuccess() },
            )
            response.status.isSuccess() || response.status == HttpStatusCode.NotFound ||
                response.status == HttpStatusCode.MethodNotAllowed -> null
            else -> throw EngineHttpException(response.status.value, "POST", "conversation")
        }
    }

    private fun String.asJsonObjectOrNull(): JsonObject? =
        runCatching { json.parseToJsonElement(this) }.getOrNull() as? JsonObject

    private fun JsonElement.asStringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

    /** A file name as a quoted header value can hold it: no quote, no backslash, no line break. */
    private fun String.forHeader(): String =
        filterNot { it == '"' || it == '\\' || it == '\r' || it == '\n' }.ifBlank { "audio" }

    private companion object {
        const val HTTP_OK = 200

        /** The scheduler's own ceiling on one `historique` read. */
        const val RUNS_READ = 200

        /** The search's page: the scheduler's tool gives 500 at most. */
        const val SEARCH_LIMIT = 200
        const val UNEXPECTED_ANSWER = "unexpected answer from the scheduler"

        /** Twenty-five megabytes of speech is a long file; the server takes its time on it. */
        const val TRANSCRIPTION_TIMEOUT_MS = 180_000L

        /**
         * The payload of an event-stream answer, or the body unchanged when it is plain JSON.
         *
         * One frame is all this protocol sends for a tool call, so the first `data:` line is the
         * answer; anything else in the stream is framing.
         */
        fun singleFrame(body: String): String =
            if ("data: " in body) {
                body.lineSequence().first { it.startsWith("data: ") }.removePrefix("data: ")
            } else {
                body
            }
    }
}

/** Where a deposited file goes: the one-shot PUT [url], and the server [path] the message names. */
class UploadTicket(val url: String, val path: String)

/** What [SchedulerApi.startConversation] opened: the session, and why its first prompt did not leave. */
class StartedConversation(val sessionId: String, val failure: EngineHttpException?)
