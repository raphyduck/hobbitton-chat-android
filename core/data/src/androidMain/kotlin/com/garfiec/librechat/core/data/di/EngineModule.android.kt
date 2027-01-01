package com.garfiec.librechat.core.data.di

import android.os.SystemClock
import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.engine.AndroidAttachmentUploader
import com.garfiec.librechat.core.data.engine.AttachmentUploader
import com.garfiec.librechat.core.data.engine.AttentionPreference
import com.garfiec.librechat.core.data.engine.AttentionSignals
import com.garfiec.librechat.core.data.engine.AudioTranscriber
import com.garfiec.librechat.core.data.engine.ConversationRequests
import com.garfiec.librechat.core.data.engine.EngineCallbackDelivery
import com.garfiec.librechat.core.data.engine.EngineCallbackInbox
import com.garfiec.librechat.core.data.engine.EngineCallbackMailbox
import com.garfiec.librechat.core.data.engine.EngineSecureStore
import com.garfiec.librechat.core.data.engine.EngineSettingsStore
import com.garfiec.librechat.core.data.engine.EngineSignIn
import com.garfiec.librechat.core.data.engine.EngineSignInCoordinator
import com.garfiec.librechat.core.data.engine.EngineSignInLauncher
import com.garfiec.librechat.core.data.engine.FileTranscriptCache
import com.garfiec.librechat.core.data.engine.SchedulerTranscriber
import com.garfiec.librechat.core.data.engine.TranscriptCache
import com.garfiec.librechat.core.data.engine.isoLanguageOrNull
import com.garfiec.librechat.core.data.lock.AndroidAppLockStore
import com.garfiec.librechat.core.data.lock.AppLock
import com.garfiec.librechat.core.data.lock.AppLockStore
import com.garfiec.librechat.core.data.portal.AndroidWebCookieJar
import com.garfiec.librechat.core.data.portal.PortalSession
import com.garfiec.librechat.core.data.portal.PortalSignOut
import com.garfiec.librechat.core.data.portal.PortalTasksSignIn
import com.garfiec.librechat.core.data.pricing.ModelPriceSource
import com.garfiec.librechat.core.data.scheduler.ChatBudgetSource
import com.garfiec.librechat.core.data.scheduler.SchedulerRepository
import com.garfiec.librechat.core.data.speech.SpeechModelLibrary
import com.garfiec.librechat.core.data.speech.androidSpeechModelLibrary
import com.garfiec.librechat.core.network.api.AgentEngineApi
import com.garfiec.librechat.core.network.api.SchedulerApi
import com.garfiec.librechat.core.network.client.CleartextGuardPlugin
import com.garfiec.librechat.core.network.engine.EngineEventParser
import com.garfiec.librechat.core.network.engine.EngineEventTransport
import com.garfiec.librechat.core.network.engine.EngineStreamClient
import com.garfiec.librechat.core.network.engine.EngineTokenStore
import com.garfiec.librechat.core.network.engine.KtorEngineEventTransport
import com.garfiec.librechat.core.network.engine.PortalService
import com.garfiec.librechat.core.network.engine.auth.EngineOAuthEndpoints
import com.garfiec.librechat.core.network.engine.auth.EngineTokenClient
import com.garfiec.librechat.core.network.engine.portalService
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.binds
import org.koin.dsl.module
import java.io.File
import java.util.Locale

/**
 * The Agent engine's own graph: its HTTP clients, its OAuth client, its stores. In androidMain
 * because the engine's secrets live in an Android secure store (`EngineSecureStore`).
 */
val engineModule: Module = module {

    single { EngineSecureStore(androidContext(), get(KoinQualifiers.IO)) }
    // The app's own lock (28/10/2026): its code's hash in its own encrypted file, the device's
    // uptime as its clock.
    single<AppLockStore> { AndroidAppLockStore(androidContext()) }
    single { AppLock(store = get(), clock = SystemClock::elapsedRealtime, io = get(KoinQualifiers.IO)) }
    single<EngineTokenStore> { get<EngineSecureStore>().tokens }

    // When a conversation needs the person (a question, a reply ready): the decision, common and
    // tested; the sound and the notifications are the platform's `AttentionNotifier`, bound by
    // `:app`. The conversation a notification opens waits in `ConversationRequests` for the shell.
    single {
        val settings = get<SettingsDataStore>()
        AttentionSignals(notifier = get(), preference = AttentionPreference { settings.attentionSound.first() })
    }
    single { ConversationRequests() }

    // The dictation models the phone runs itself (11/11/2026; three and a choice since
    // 20/11/2026): their downloads, their checks, their files.
    single<SpeechModelLibrary> { androidSpeechModelLibrary(androidContext()) }

    // The tails of the conversations this device opened (26/10/2026), gzip files in the app's
    // cache directory: shown at once on reopening, refreshed only when the session has moved.
    single<TranscriptCache> {
        FileTranscriptCache(
            directory = File(androidContext().cacheDir, "transcripts"),
            json = get(),
            ioDispatcher = get(KoinQualifiers.IO),
        )
    }

    single {
        EngineSettingsStore(dataStore = get()).also { store ->
            // Warm the snapshot off the startup thread: the first engine request must not find an
            // empty base URL and fail as « unknown host » on a phone whose network is fine.
            get<CoroutineScope>(KoinQualifiers.ApplicationScope).launch { store.access() }
        }
    }

    /**
     * A **second** client, not the chat's.
     *
     * The chat's client is wired to LibreChat's base URL, its bearer, its refresh loop and its
     * account-switch barrier. Pointing it at the engine would send the chat's session to a host
     * that has no idea what to do with it, and not the one credential the engine's edge wants.
     */
    // The qualifier is a constant, not a `named(...)`: the rule reads only that form.
    @Suppress("MissingScopedDependencyQualifier")
    single(KoinQualifiers.Engine) { portalServiceClient(PortalService.ENGINE) }

    single { AgentEngineApi(get(KoinQualifiers.Engine)) }

    // The interactive chat's live feed: a byte transport over the engine's own client, framed and
    // reconnected by EngineStreamClient, each frame mapped by EngineEventParser. Wired here, with the
    // rest of the Android-only engine graph.
    single<EngineEventTransport> { KtorEngineEventTransport(get(KoinQualifiers.Engine)) }
    single { EngineEventParser(get()) }
    single { EngineStreamClient(get()) }

    /**
     * A **third** client, for the scheduler.
     *
     * Same portal, another host, the same bearer (its audience names both), from the same
     * [PortalSession]. Built by the same function as the engine's client (D-076): the two were
     * copies of each other, differing in the one line — the authority the bearer is scoped to —
     * that a copy is most likely to get wrong. The engine's Basic, which this client used to carry
     * for nothing, is gone with the password.
     *
     * Built even when no scheduler URL is set: the client is harmless without one (a blank
     * authority matches nothing), and the repository asks the settings before it calls anything.
     */
    single(KoinQualifiers.Scheduler) { portalServiceClient(PortalService.SCHEDULER) }

    single { SchedulerApi(client = get(KoinQualifiers.Scheduler), json = get()) }

    single { SchedulerRepository(api = get(), settings = get()) }

    /**
     * Speech to text for the conversation's composer — dictation and audio files alike — on the
     * scheduler's `POST /transcription` (LibreChat's speech route went with LibreChat, D-077).
     * Hinted with the device's language when it is a plain ISO code, left to detect otherwise.
     */
    single<AudioTranscriber> {
        val settings = get<EngineSettingsStore>()
        SchedulerTranscriber(
            api = get(),
            configured = { settings.access()?.hasScheduler == true },
            language = { isoLanguageOrNull(Locale.getDefault().language) },
        )
    }

    /**
     * A video, or a file too large for a message, deposited on the server's binary channel through
     * the scheduler's ticket (06/11/2026); the message then names its path.
     */
    single<AttachmentUploader> {
        AndroidAttachmentUploader(api = get(), resolver = androidContext().contentResolver, ioDispatcher = get(KoinQualifiers.IO))
    }

    /**
     * The price table's one supplier, bound where the scheduler is.
     *
     * The cache itself lives in `hobbittonDataModule`; here is where it is told there is somewhere
     * to fetch from.
     */
    // Two distinct types, ModelPriceSource here and ChatBudgetSource below: the rule takes the `get` of both bodies for one same type.
    @Suppress("MissingScopedDependencyQualifier")
    single<ModelPriceSource> { get<SchedulerRepository>() }

    /** The conversations' ceilings, set from Settings (12/10/2026): the scheduler's `/plafonds`. */
    single<ChatBudgetSource> { get<SchedulerRepository>() }

    /**
     * A **fourth** client, bare, for the portal (finding M1, 26/09/2026).
     *
     * The OAuth client talks to the **portal**, not the engine, and carries none of the engine's
     * client credentials: mixing them would put the bearer on every token request. Until
     * 26/09/2026 it rode the chat's client instead — the one with LibreChat's bearer, the gateway
     * headers, the account-switch barrier and the retry ladder. On a deployment where the portal
     * and LibreChat share a host, the chat's session bearer went along to the portal's token
     * endpoint, one authority's secret handed to another; and every token round waited behind the
     * chat account being ready, a coupling of two authorities the design says are separate.
     *
     * So: content negotiation, the cleartext guard, timeouts, and nothing that knows an identity.
     * No response validator either — `EngineTokenClient` reads the status itself, so a portal
     * refusal (`invalid_grant`) still arrives as `EngineGrantRefused` and not as a transient error
     * that would keep a dead session alive. Redirects stay on for discovery only: the two form
     * POSTs carry the verifier and the refresh token in their body, and Ktor never re-sends a
     * POST across a redirect.
     */
    single(KoinQualifiers.Portal) {
        HttpClient(get<HttpClientEngineFactory<*>>()) {
            install(ContentNegotiation) { json(get<Json>()) }
            install(CleartextGuardPlugin)
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 15_000
            }
        }
    }

    // The client id is `PORTAL_CLIENT_ID`, the constructor's default: one value, not a setting (D-076).
    single { EngineTokenClient(client = get(KoinQualifiers.Portal)) }

    /**
     * The one holder of the portal's tokens (D-076): the engine's client, the scheduler's client
     * and both sign-in paths — the login screen's and the Tasks tab's — read and write here.
     */
    single {
        PortalSession(
            store = get(),
            client = get(),
            endpoints = { get<EngineSettingsStore>().access()?.let { discoveredEndpoints(it.issuerUrl, get()) } },
            now = { kotlin.time.Clock.System.now().epochSeconds },
        )
    }

    /**
     * What an explicit sign-out owes the portal (D-076): its tokens and the web view's cookies on
     * the portal, engine and scheduler hosts. Called by the engine shell's sign-out (D-077).
     */
    single {
        PortalSignOut(
            session = get(),
            access = { get<EngineSettingsStore>().access() },
            cookies = AndroidWebCookieJar(),
        )
    }

    /**
     * La boîte aux lettres du lien profond, en **singleton** — et c'est le point qui compte.
     *
     * `MainActivity` y dépose ce qu'Android lui délivre, le tour de connexion y relève. Deux
     * instances feraient deux boîtes : celle du dépôt jamais relevée, celle de l'attente jamais
     * remplie, et une connexion qui expire au bout de cinq minutes sans que rien n'explique
     * pourquoi. C'est aussi ce qui la distingue du socket qu'elle remplace, lui volontairement
     * fabriqué à chaque tour.
     */
    single { EngineCallbackMailbox() } binds arrayOf(
        EngineCallbackInbox::class,
        EngineCallbackDelivery::class,
    )

    /** Le premier jeton : le tour de portail complet. */
    single {
        EngineSignIn(
            access = { get<EngineSettingsStore>().access() },
            tokens = get(),
            sessions = get(),
            inbox = get(),
            endpoints = { issuerUrl -> discoveredEndpoints(issuerUrl, get()) },
        )
    }

    /**
     * Le tour du portail vit sur la portée APPLICATIVE, pas sur celle de l'écran.
     *
     * C'est le correctif du 24/08 : le `viewModelScope` meurt avec l'écran, et l'écran est
     * justement ce qui disparaît quand le navigateur passe devant. Le tour doit survivre au geste
     * qui l'a lancé, et son résultat attendre le retour.
     */
    single<EngineSignInLauncher> {
        EngineSignInCoordinator(
            portail = get(),
            portee = get(KoinQualifiers.ApplicationScope),
        )
    }

    /**
     * The same round trip, hosted by a web view instead of the browser (D-076): the login screen
     * runs it right after the chat's, in the web view that already holds the portal's session,
     * and the Tasks tab reuses it to sign in again.
     */
    single {
        PortalTasksSignIn(
            access = { get<EngineSettingsStore>().access() },
            launcher = get(),
            delivery = get(),
        )
    }
}

/**
 * One client of a service behind the portal, as [portalService] configures it: the same plugins,
 * the same timeouts, the bearer of the one [PortalSession], scoped to [service]'s own address.
 */
// An extension of Scope, called only from the two single above (the Engine and Scheduler clients).
@Suppress("NoGetOutsideModuleDefinition")
private fun Scope.portalServiceClient(service: PortalService): HttpClient {
    val settings = get<EngineSettingsStore>()
    val session = get<PortalSession>()
    val json = get<Json>()
    return HttpClient(get<HttpClientEngineFactory<*>>()) {
        portalService(
            service = service,
            jsonFormat = json,
            accessOf = { settings.access() },
            // Not a coroutine, hence the snapshot — warmed at startup and refreshed on every
            // suspend read. Same constraint as ServerUrlProvider's plain getter.
            snapshot = { settings.cachedAccess() },
            bearers = session,
        )
    }
}

/**
 * Discovery, cached for the lifetime of the process.
 *
 * Read from the issuer rather than assumed: the paths are Authelia's to change, and a hardcoded one
 * fails at the worst moment with a 404 that names nothing useful.
 */
private val discovered = mutableMapOf<String, EngineOAuthEndpoints>()

private suspend fun discoveredEndpoints(
    issuerUrl: String,
    client: EngineTokenClient,
): EngineOAuthEndpoints? {
    if (issuerUrl.isBlank()) return null
    discovered[issuerUrl]?.let { return it }
    return runCatching { client.discover(issuerUrl) }.getOrNull()?.also { discovered[issuerUrl] = it }
}
