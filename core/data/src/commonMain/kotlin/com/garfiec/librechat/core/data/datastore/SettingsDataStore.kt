package com.garfiec.librechat.core.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/**
 * The display preferences: the language applied at the root (set from LibreChat's settings screens
 * and read as stored), the size of the conversation's text (Settings › Apparence since lot 4),
 * whether a question or a finished reply rings ([attentionSound]), where the mic's dictation is
 * heard ([localDictation]) and the model a new conversation starts on ([defaultChatModel]).
 */
class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
    appScope: CoroutineScope,
    ioDispatcher: CoroutineDispatcher,
) {
    /**
     * Selected app language as a BCP-47/ISO code (e.g. "es", "zh"), or [DEFAULT_LANGUAGE] (the
     * "follow the device locale" sentinel) when the user hasn't chosen one. Drives the runtime
     * locale applied at the app root.
     */
    val selectedLanguage: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_SELECTED_LANGUAGE] ?: DEFAULT_LANGUAGE
    }

    /**
     * Initial language seeded for the first compose frame, warmed up asynchronously off the Main
     * thread (Koin instantiates this singleton on Main at startup, so the read must not block).
     * Stays [DEFAULT_LANGUAGE] until [isReady] flips; the root composable gates on [isReady] so the
     * persisted locale is applied before the first frame draws (no flash of the wrong language).
     */
    @Volatile
    var initialSelectedLanguage: String = DEFAULT_LANGUAGE
        private set

    private val _isReady = MutableStateFlow(false)

    /** Flips true once the async warm-up has resolved [initialSelectedLanguage]. */
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    init {
        appScope.launch(ioDispatcher) {
            try {
                val prefs = dataStore.data.first()
                initialSelectedLanguage = prefs[KEY_SELECTED_LANGUAGE] ?: DEFAULT_LANGUAGE
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the default; the live flow still drives the UI value.
            } finally {
                _isReady.value = true
            }
        }
    }

    /**
     * Settings › Apparence › Langue (19/10/2026): a phone set in English showed the app in
     * English to a person who works in French. [DEFAULT_LANGUAGE] follows the phone again.
     */
    suspend fun setSelectedLanguage(tag: String) {
        dataStore.edit { it[KEY_SELECTED_LANGUAGE] = tag }
    }

    val chatFontSize: Flow<ChatFontSize> = dataStore.data.map { prefs ->
        ChatFontSize.fromString(prefs[KEY_CHAT_FONT_SIZE])
    }

    /** Settings › Apparence › Taille du texte (lot 4, 10/10/2026): read-only since LibreChat left, written again here. */
    suspend fun setChatFontSize(size: ChatFontSize) {
        dataStore.edit { it[KEY_CHAT_FONT_SIZE] = size.toStorageString() }
    }

    /**
     * Sound and notifications when a conversation needs the person: a question waiting for an
     * answer, a reply ready while they were elsewhere (03/10/2026). On unless switched off in
     * Settings: a question nobody hears about blocks its turn until somebody happens to look.
     */
    val attentionSound: Flow<Boolean> = dataStore.data.map { prefs -> prefs[KEY_ATTENTION_SOUND] ?: true }

    suspend fun setAttentionSound(enabled: Boolean) {
        dataStore.edit { it[KEY_ATTENTION_SOUND] = enabled }
    }

    /**
     * The alarm sound of an urgent alert (01/01/2027), on unless switched off in Settings: an
     * alert the scheduler marks urgent rings even while the notification sound is off.
     */
    val urgentAlerts: Flow<Boolean> = dataStore.data.map { prefs -> prefs[KEY_URGENT_ALERTS] ?: true }

    suspend fun setUrgentAlerts(enabled: Boolean) {
        dataStore.edit { it[KEY_URGENT_ALERTS] = enabled }
    }

    /**
     * The composer's mic heard by the phone's own speech recognition (19/10/2026), ON by default
     * (Raphaël, 26/10/2026: « la transcription en local, ce qui est le défaut que je veux »). It
     * must listen without a break until the tap on stop (same day: « il faut absolument qu'il
     * écoute sans s'arrêter jusqu'à ce que j'appuie sur le bouton STOP »): the app holds the mic
     * and feeds the recognizer, which no longer cuts at a pause nor loses the words spoken while
     * it restarts (`PhoneDictation`, Android 13). Off, or on a phone without that recognition, the
     * mic records until stop and the scheduler's `POST /transcription` (Whisper large-v3, then
     * Cohere Transcribe) hears the whole take. The key dates from 26/10 morning, when the default
     * had briefly gone to the server; audio files go to the scheduler either way.
     */
    val localDictation: Flow<Boolean> = dataStore.data.map { prefs -> prefs[KEY_LOCAL_DICTATION] ?: true }

    suspend fun setLocalDictation(enabled: Boolean) {
        dataStore.edit { it[KEY_LOCAL_DICTATION] = enabled }
    }

    /**
     * The model a new conversation starts on (Settings › Assistant, 19/10/2026), by its model id on
     * the conversations' provider; null follows the engine's default. The composer can still pick
     * another for one conversation.
     */
    val defaultChatModel: Flow<String?> = dataStore.data.map { prefs -> prefs[KEY_DEFAULT_CHAT_MODEL] }

    suspend fun setDefaultChatModel(modelId: String?) {
        dataStore.edit { prefs ->
            if (modelId == null) prefs.remove(KEY_DEFAULT_CHAT_MODEL) else prefs[KEY_DEFAULT_CHAT_MODEL] = modelId
        }
    }

    /**
     * The networks the person trusted for the local relay (09/12/2026): entries `bssid:<mac>` or
     * `ssid:<nom>`, see [isTrustedWifi]. Empty until the person adds one.
     */
    val relayTrustedWifi: Flow<Set<String>> = dataStore.data.map { prefs -> prefs[KEY_RELAY_TRUSTED_WIFI].orEmpty() }

    suspend fun setRelayTrustedWifi(entries: Set<String>) {
        dataStore.edit { prefs ->
            if (entries.isEmpty()) prefs.remove(KEY_RELAY_TRUSTED_WIFI) else prefs[KEY_RELAY_TRUSTED_WIFI] = entries
        }
    }

    /**
     * What the person last did with the relay, as a short line shown on its screen (09/12/2026):
     * an action and its time, e.g. `autorisé 30 min · 11:12`. Null before any action.
     */
    val relayLastAction: Flow<String?> = dataStore.data.map { prefs -> prefs[KEY_RELAY_LAST_ACTION] }

    suspend fun setRelayLastAction(line: String?) {
        dataStore.edit { prefs ->
            if (line == null) prefs.remove(KEY_RELAY_LAST_ACTION) else prefs[KEY_RELAY_LAST_ACTION] = line
        }
    }

    companion object {
        /**
         * Sentinel meaning "follow the device locale" — the default until the user picks a
         * specific language. Maps to a null locale override at the app root, so formatting and
         * resource resolution keep following the system.
         */
        const val DEFAULT_LANGUAGE = "system"

        private val KEY_SELECTED_LANGUAGE = stringPreferencesKey("selected_language")
        private val KEY_CHAT_FONT_SIZE = stringPreferencesKey("chat_font_size")
        private val KEY_ATTENTION_SOUND = booleanPreferencesKey("attention_sound")
        private val KEY_URGENT_ALERTS = booleanPreferencesKey("urgent_alerts")
        private val KEY_LOCAL_DICTATION = booleanPreferencesKey("dictation_on_phone")
        private val KEY_DEFAULT_CHAT_MODEL = stringPreferencesKey("default_chat_model")
        private val KEY_RELAY_TRUSTED_WIFI = stringSetPreferencesKey("relay_trusted_wifi")
        private val KEY_RELAY_LAST_ACTION = stringPreferencesKey("relay_last_action")
    }
}
