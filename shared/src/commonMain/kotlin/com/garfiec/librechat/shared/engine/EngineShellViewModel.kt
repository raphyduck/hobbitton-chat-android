package com.garfiec.librechat.shared.engine

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.datastore.ChatFontSize
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.datastore.ThemeDataStore
import com.garfiec.librechat.core.data.datastore.ThemeMode
import com.garfiec.librechat.core.data.engine.AttentionNotifier
import com.garfiec.librechat.core.data.engine.ChatScope
import com.garfiec.librechat.core.data.engine.ConversationModelStore
import com.garfiec.librechat.core.data.engine.ConversationReads
import com.garfiec.librechat.core.data.engine.ConversationRequests
import com.garfiec.librechat.core.data.engine.DeviceSession
import com.garfiec.librechat.core.data.engine.EngineAttentionWatcher
import com.garfiec.librechat.core.data.engine.EngineChatSummary
import com.garfiec.librechat.core.data.engine.EngineMissionRepository
import com.garfiec.librechat.core.data.engine.EngineModelChoice
import com.garfiec.librechat.core.data.engine.EngineSettingsStore
import com.garfiec.librechat.core.data.engine.OpenConversation
import com.garfiec.librechat.core.data.engine.RECENT_LIST_REUSE_MS
import com.garfiec.librechat.core.data.engine.SessionKindStore
import com.garfiec.librechat.core.data.engine.TranscriptCache
import com.garfiec.librechat.core.data.lock.AppLock
import com.garfiec.librechat.core.data.portal.PortalSignOut
import com.garfiec.librechat.core.data.portal.isPortalSignedIn
import com.garfiec.librechat.core.data.scheduler.SchedulerRepository
import com.garfiec.librechat.core.logging.DiagnosticLogShare
import com.garfiec.librechat.core.model.scheduler.PortalIdentity
import com.garfiec.librechat.core.network.engine.EngineAccess
import com.garfiec.librechat.core.network.engine.EngineTokenStore
import com.garfiec.librechat.feature.tasks.share.PendingShare
import com.garfiec.librechat.feature.tasks.share.ShareIntake
import com.garfiec.librechat.feature.tasks.share.ShareTarget
import com.garfiec.librechat.shared.engine.relais.LocalRelay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** A list of conversations (the drawer's, or the Conversations page's), and whether it could be read. */
data class EngineChatsState(
    val chats: List<EngineChatSummary> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    /** Older sessions remain past this read: the lists offer « Plus anciennes » (21/10/2026). */
    val more: Boolean = false,
)

/** A deletion under way, or one the engine refused (09/11/2026): the row stays until it is done. */
data class ChatDeletion(val sessionId: String, val failed: Boolean = false)

/**
 * The engine shell's own state (D-077): signed in or not, the drawer's chats, and what signing out
 * owes the device.
 *
 * **Signed in = the three addresses are set and the portal holds tokens** ([isPortalSignedIn]).
 * There is no other identity in the app any more — no LibreChat account, no server URL, no token
 * refresh against a chat server — so nothing here touches LibreChat's graph, and nothing started
 * from here calls a LibreChat endpoint.
 *
 * Every engine dependency is nullable, resolved with `getOrNull`: without the engine graph the
 * shell reads as signed out, and the sign-in screen says why.
 */
class EngineShellViewModel(
    private val settings: EngineSettingsStore?,
    private val tokens: EngineTokenStore?,
    private val portalSignOut: PortalSignOut?,
    private val repository: EngineMissionRepository?,
    private val kinds: SessionKindStore,
    /** What this device has shown of each conversation: forgotten at sign-out (16/10/2026). */
    private val reads: ConversationReads,
    private val themeDataStore: ThemeDataStore,
    /** The Settings switch for sound and notifications (03/10/2026). */
    private val settingsDataStore: SettingsDataStore,
    /** Questions asked anywhere on the engine, rung while signed in. Null without the engine graph. */
    private val attentionWatcher: EngineAttentionWatcher? = null,
    /** The conversation a tapped notification asks to open. Null without the engine graph. */
    private val conversationRequests: ConversationRequests? = null,
    /** The notifications on this device, withdrawn once their conversation is read (06/11/2026). */
    private val notifier: AttentionNotifier? = null,
    /** Who the portal says is signed in, for the drawer's foot (lot 3). Null without the engine graph. */
    private val scheduler: SchedulerRepository? = null,
    /** The phone's local relay (09/12/2026): null without it, and the Settings row is then hidden. */
    val localRelayAvailable: Boolean = false,
    /** The relay, for a tapped demand's request to show its screen (14/12/2026). Null without it. */
    private val localRelay: LocalRelay? = null,
    /** The phone's share sheet for the diagnostic log (Settings → Plateforme, 20/10/2026). Null in tests. */
    private val diagnostics: DiagnosticLogShare? = null,
    /** The tails of the conversations kept on this device: forgotten at sign-out (26/10/2026). */
    private val transcripts: TranscriptCache? = null,
    /** The model this device last sent each conversation with: forgotten at sign-out (26/10/2026). */
    private val conversationModels: ConversationModelStore? = null,
    /** The platform's part of signing in and out: the push service, the device's caches (26/10/2026). */
    private val deviceSession: DeviceSession? = null,
    /** The app's lock (28/10/2026): forgotten at sign-out, the next person sets their own code. */
    private val appLock: AppLock? = null,
    /** A share from another app, waiting for the conversation the person picks (09/11/2026). Null in tests. */
    private val shareIntake: ShareIntake? = null,
) : ViewModel() {

    private val _signedIn = MutableStateFlow<Boolean?>(null)

    /** Null while it is being read; the shell draws nothing but the background meanwhile. */
    val signedIn: StateFlow<Boolean?> = _signedIn.asStateFlow()

    private val _allChats = MutableStateFlow(EngineChatsState())

    /** The Conversations page: every session, the scheduler's runs included, unread first. */
    val allChats: StateFlow<EngineChatsState> = _allChats.asStateFlow()

    /**
     * The drawer: the same sessions as [allChats], from the same read (19/10/2026, Raphaël's rule:
     * the two lists show the same sessions), most recently active first under its day headers.
     */
    val chats: StateFlow<EngineChatsState> = _allChats
        .map { state -> state.copy(chats = state.chats.sortedByDescending { it.lastActivityMillis ?: Long.MIN_VALUE }) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, EngineChatsState())

    private val _addresses = MutableStateFlow<EngineAccess?>(null)

    /** What the settings screen shows of the platform: read-only, changed by signing in again. */
    val addresses: StateFlow<EngineAccess?> = _addresses.asStateFlow()

    private val _identity = MutableStateFlow<PortalIdentity?>(null)

    /** The portal's name for the person, read once per sign-in; null until then, or when it has none. */
    val identity: StateFlow<PortalIdentity?> = _identity.asStateFlow()

    val themeMode: StateFlow<ThemeMode> = themeDataStore.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), themeDataStore.initialThemeMode)

    /** Sound and notifications when a conversation needs the person, on by default. */
    val attentionSound: StateFlow<Boolean> = settingsDataStore.attentionSound
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), true)

    /** The urgent alerts sound as an alarm, on by default (01/01/2027). */
    val urgentAlerts: StateFlow<Boolean> = settingsDataStore.urgentAlerts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), true)

    /** The mic heard by the phone itself rather than the scheduler, on by default (19/10/2026). */
    val localDictation: StateFlow<Boolean> = settingsDataStore.localDictation
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), true)

    /** The conversation's text size, Settings › Apparence (lot 4). */
    val chatFontSize: StateFlow<ChatFontSize> = settingsDataStore.chatFontSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ChatFontSize.MEDIUM)

    /** The app's language: a BCP-47 tag, or `system` to follow the phone (19/10/2026). */
    val selectedLanguage: StateFlow<String> = settingsDataStore.selectedLanguage
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), settingsDataStore.initialSelectedLanguage)

    /** The model a new conversation starts on, by id; null follows the engine's (19/10/2026). */
    val defaultChatModel: StateFlow<String?> = settingsDataStore.defaultChatModel
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val _models = MutableStateFlow(EngineModelChoice())

    /** What Settings offers as the default model: read when Settings opens, empty until then. */
    val models: StateFlow<EngineModelChoice> = _models.asStateFlow()

    /** A conversation a notification asked to open, until the shell has opened it. */
    val openRequest: StateFlow<OpenConversation?> = conversationRequests?.pending
        ?: MutableStateFlow<OpenConversation?>(null).asStateFlow()

    /** A tapped relay demand asks to show the Réseau local screen (14/12/2026). */
    val relayScreenRequest: StateFlow<Boolean> = localRelay?.screenRequest
        ?: MutableStateFlow(false).asStateFlow()

    fun consumeRelayScreenRequest() {
        localRelay?.consumeScreenRequest()
    }

    /**
     * What another app shared into Eva (09/11/2026): the shell shows the chooser while its target
     * is null, then the conversation picked takes it.
     */
    val pendingShare: StateFlow<PendingShare?> = shareIntake?.pending
        ?: MutableStateFlow<PendingShare?>(null).asStateFlow()

    fun aimShare(target: ShareTarget) {
        shareIntake?.aim(target)
    }

    fun dismissShare() {
        shareIntake?.dismiss()
    }

    private var allChatsJob: Job? = null

    /** How many sessions the lists read: a page more each « Plus anciennes » (21/10/2026). */
    private var shown = PAGE

    private val _chatDeletion = MutableStateFlow<ChatDeletion?>(null)

    /** The conversation being deleted, and whether the engine refused ([ChatDeletion.failed]). */
    val chatDeletion: StateFlow<ChatDeletion?> = _chatDeletion.asStateFlow()

    private val _search = MutableStateFlow<EngineChatsState?>(null)

    /**
     * The drawer's search over every session the engine holds, accents folded (21/10/2026); null
     * while nothing is typed. Before, it filtered only the rows already drawn.
     */
    val search: StateFlow<EngineChatsState?> = _search.asStateFlow()
    private var searchJob: Job? = null
    private var attentionJob: Job? = null

    init {
        recheck()
    }

    /**
     * Reads the signed-in state again. Called at start, on every return to the foreground, and
     * after a sign-in: a renewal the portal refused clears the tokens behind the screen's back, and
     * this is where the shell notices and goes back to the sign-in.
     */
    fun recheck() {
        viewModelScope.launch {
            val access = runCatching { settings?.access() }.getOrNull()
            val held = runCatching { tokens?.read() }.getOrNull()
            _addresses.value = access
            val now = isPortalSignedIn(access, held)
            val before = _signedIn.value
            _signedIn.value = now
            if (now && before != true) {
                refreshChats()
                readIdentity()
                deviceSession?.onSignedIn()
            }
            if (now) watchAttention() else stopAttention()
        }
    }

    /** One small read per sign-in; the drawer's foot names the host alone until it lands, or for good. */
    private fun readIdentity() {
        val source = scheduler ?: return
        viewModelScope.launch { _identity.value = source.identity() }
    }

    /**
     * Listens for questions across the engine while signed in AND in front of the person: a task
     * left running asks, and the person hears it wherever they are in the app. Out of sight the
     * watch pauses ([pauseAttention], the shell's ON_STOP; [recheck] at ON_START resumes it and
     * the watcher re-reads the pending questions): the push notifications cover that time, and
     * the engine's global feed is heavy. Until 26/10/2026 the watch ran as long as this view model
     * did, and the push service keeps the process alive: the phone followed every frame of every
     * scheduled run all night, PINGs included, to keep a feed nobody was looking at.
     */
    private fun watchAttention() {
        val watcher = attentionWatcher ?: return
        if (attentionJob?.isActive == true) return
        attentionJob = viewModelScope.launch {
            try {
                watcher.watch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Attention: the question watch stopped" }
            }
        }
    }

    private fun stopAttention() {
        attentionJob?.cancel()
        attentionJob = null
    }

    /** The app left the foreground: the engine's feed closes behind the last subscriber. */
    fun pauseAttention() = stopAttention()

    /** Settings → Plateforme: the diagnostic log to whatever the person picks to send it with. */
    fun shareDiagnostics() {
        val share = diagnostics ?: return
        viewModelScope.launch {
            try {
                share.share()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Diagnostics: the log could not be shared" }
            }
        }
    }

    fun setUrgentAlerts(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setUrgentAlerts(enabled) }
    }

    fun setAttentionSound(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setAttentionSound(enabled) }
    }

    fun setLocalDictation(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setLocalDictation(enabled) }
    }

    fun setChatFontSize(size: ChatFontSize) {
        viewModelScope.launch { settingsDataStore.setChatFontSize(size) }
    }

    fun setSelectedLanguage(tag: String) {
        viewModelScope.launch { settingsDataStore.setSelectedLanguage(tag) }
    }

    fun setDefaultChatModel(modelId: String?) {
        viewModelScope.launch { settingsDataStore.setDefaultChatModel(modelId) }
    }

    /**
     * Reads the models the default can be set to, on each opening of Settings: the deployment's
     * list may have moved. A failure leaves the last list, or none, and the row names what is set.
     */
    fun loadModels() {
        val source = repository ?: return
        viewModelScope.launch {
            try {
                _models.value = source.models()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Settings: the engine's models could not be read" }
            }
        }
    }

    /** The shell opened the conversation a notification named: it is not opened twice. */
    fun consumeOpenRequest(conversation: OpenConversation) {
        conversationRequests?.consume(conversation)
    }

    fun onSignedIn() {
        recheck()
    }

    /** Re-reads the drawer's chats: the Conversations page's read, which both lists show. */
    fun refreshChats() = refreshAllChats()

    /**
     * Re-reads the sessions, for the Conversations page and the drawer alike. One read at a time:
     * the drawer asks on every opening, and a second read racing the first would only land the
     * same list twice.
     */
    fun refreshAllChats(reuseMillis: Long = 0) {
        val source = repository ?: return
        if (allChatsJob?.isActive == true) return
        allChatsJob = viewModelScope.launch {
            _allChats.update { it.copy(loading = true) }
            try {
                val limit = shown
                val chats = source.recentChats(scope = ChatScope.ALL, limit = limit, maxAgeMillis = reuseMillis)
                _allChats.value = EngineChatsState(chats = chats, more = chats.size >= limit)
                // A conversation read elsewhere (the scheduler's mark, a reading by phone) loses
                // its notification here too (06/11/2026).
                notifier?.dismissRead(chats.filterNot { it.unread }.map { it.sessionId })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Conversations: the engine's sessions could not be read" }
                _allChats.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    /** « Plus anciennes », at the foot of both lists: a page more, read at once. */
    fun loadOlder() {
        shown += PAGE
        allChatsJob?.cancel()
        refreshAllChats(reuseMillis = RECENT_LIST_REUSE_MS)
    }

    /**
     * Searches every session's title for [query], after a short pause so each keystroke does not
     * read the engine; a blank query clears it. The latest query wins.
     */
    fun search(query: String) {
        searchJob?.cancel()
        val source = repository
        if (query.isBlank() || source == null) {
            _search.value = null
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_PAUSE_MS)
            _search.update { (it ?: EngineChatsState()).copy(loading = true) }
            try {
                val found = source.recentChats(scope = ChatScope.ALL, limit = PAGE, query = query, maxAgeMillis = RECENT_LIST_REUSE_MS)
                _search.value = EngineChatsState(
                    chats = found.sortedByDescending { it.lastActivityMillis ?: Long.MIN_VALUE },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Search: the engine's sessions could not be read" }
                _search.value = EngineChatsState(failed = true)
            }
        }
    }

    /**
     * [sessionId] was on screen until now: what it said is read. Called when a conversation opens
     * and when it is left, so a reply that arrived while it was shown does not light it up.
     * The lists drop its unread mark at once, without waiting for their next read.
     */
    fun markRead(sessionId: String) {
        val source = repository ?: return
        _allChats.update { state -> state.copy(chats = state.chats.map { if (it.sessionId == sessionId) it.copy(unread = false) else it }) }
        // Shown is read: the notification that announced it has nothing left to say (06/11/2026,
        // Raphaël: it stayed in the shade after he had opened the conversation from the drawer).
        notifier?.dismissConversation(sessionId)
        // Leaving a conversation and leaving the app mark it in the same instant (26/10/2026
        // evening): one write of the preferences, not two.
        val now = Clock.System.now().toEpochMilliseconds()
        if (now - (lastMarked[sessionId] ?: 0L) < MARK_READ_ONCE_MS) return
        lastMarked[sessionId] = now
        viewModelScope.launch { source.markRead(sessionId, now) }
    }

    private val lastMarked = mutableMapOf<String, Long>()

    /**
     * Deletes [sessionId] (09/11/2026, Raphaël: a long press on a title in the lists): the engine
     * and this device's records of it (the repository), the model it was pinned to, the
     * notification that may still announce it; both lists drop its row at once. A refusal keeps
     * the row and says so ([chatDeletion]); the caller has already moved off the conversation when
     * it was the one on screen.
     */
    fun deleteChat(sessionId: String) {
        val source = repository ?: return
        _chatDeletion.value = ChatDeletion(sessionId)
        viewModelScope.launch {
            try {
                source.deleteSession(sessionId)
                conversationModels?.let { store ->
                    runCatching { store.forget(sessionId) }.onFailure { Logger.w(it) { "Model pick of $sessionId kept" } }
                }
                notifier?.dismissConversation(sessionId)
                _allChats.update { state -> state.copy(chats = state.chats.filterNot { it.sessionId == sessionId }) }
                _search.update { state -> state?.copy(chats = state.chats.filterNot { it.sessionId == sessionId }) }
                _chatDeletion.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Conversation $sessionId could not be deleted" }
                _chatDeletion.value = ChatDeletion(sessionId, failed = true)
            }
        }
    }

    /** The refusal was read. */
    fun dismissDeletionFailure() {
        _chatDeletion.value = null
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { themeDataStore.setThemeMode(mode) }
    }

    /**
     * Signs out (D-077): the portal's tokens and the web view's cookies ([PortalSignOut], as the
     * D-076 logout did), then this device's chat caches — which session was a chat, what was
     * read, and the share waiting for its conversation. The addresses stay: they are not a secret, and the next sign-in starts
     * from them.
     *
     * Non-cancellable: leaving the screen that asked must not leave half a sign-out behind.
     */
    fun signOut() {
        viewModelScope.launch {
            withContext(NonCancellable) {
                // A share another app handed in is the signed-out person's: it must not reopen for the next one (S1, 04/12/2026).
                shareIntake?.dismiss()
                runCatching { portalSignOut?.onSignedOut(serverUrl = null) }
                    .onFailure { Logger.w(it) { "Portal sign-out failed" } }
                runCatching { kinds.clear() }.onFailure { Logger.w(it) { "Could not clear the session kinds" } }
                runCatching { reads.clear() }.onFailure { Logger.w(it) { "Could not clear the read marks" } }
                runCatching { transcripts?.clear() }.onFailure { Logger.w(it) { "Could not clear the kept transcripts" } }
                runCatching { conversationModels?.clear() }.onFailure { Logger.w(it) { "Could not clear the conversations' models" } }
                runCatching { deviceSession?.onSignedOut() }.onFailure { Logger.w(it) { "Could not clear the device's caches" } }
                runCatching { appLock?.forget() }.onFailure { Logger.w(it) { "Could not forget the lock" } }
                repository?.forgetCaches()
                scheduler?.forget()
            }
            allChatsJob?.cancel()
            stopAttention()
            _allChats.value = EngineChatsState()
            shown = PAGE
            searchJob?.cancel()
            _search.value = null
            _identity.value = null
            _signedIn.value = false
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L

        /** Sessions per read of the lists, and per « Plus anciennes ». */
        const val PAGE = 200

        /** The typing pause before a search reads the engine. */
        const val SEARCH_PAUSE_MS = 300L

        /** A second mark of the same conversation within this is the same gesture. */
        const val MARK_READ_ONCE_MS = 1_000L
    }
}
