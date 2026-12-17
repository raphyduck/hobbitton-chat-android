# core:data

The engine's and the portal's data layer, and the app's preferences.

## What This Module Provides

- **`engine/`**: `EngineMissionRepository` (the conversations on the engine: sessions, turns, the
  live feed, the drawer's list), `CHAT_AGENT` / `CHAT_PROVIDER` / `forChat`, the addresses (`EngineSettingsStore`,
  `EngineAddressField`; `PlatformDefaults`, the three a build was made for, bound by `:app` from
  `platform.properties` and read by the sign-in), the sign-in round trip (`EngineSignIn`, the callback mailbox,
  `EngineSignInCoordinator`), `EngineSecureStore` (the portal's tokens, EncryptedSharedPreferences),
  `SessionKindStore`, speech to text (`AudioTranscriber`).
- **`portal/`** — `PortalSession`, `PortalTasksSignIn`, `PortalSignOut`, navigation classification.
- **`scheduler/SchedulerRepository`** (also the `ChatBudgetSource` of Settings' spending ceilings,
  `/plafonds`), **`pricing/ModelPriceCache`** (the gateway's price table,
  `ModelPriceSource` bound to the scheduler).
- **`datastore/`** — `ThemeDataStore`, `SettingsDataStore` (language, read-only; the text size, the attention and dictation switches and the default model, written from Settings),
  `GlobalProfileStore`. One DataStore file (`librechat_settings`, name
  kept so an upgrade keeps its preferences).
- **`lock/`** (28/10/2026): `AppLock`, the app's lock (`LockState`, `UnlockResult`: six digits,
  five tries, a delay on a monotonic clock, `isTooSimple`) over `AppLockStore`;
  `AndroidAppLockStore` (androidMain) keeps a salted PBKDF2 hash in its own encrypted file
  (`eva_lock`). Both bound in `engineModule`.
- **`speech/`** (11/11/2026; one model since 15/12/2026): the dictation model the phone runs itself,
  Parakeet TDT 0.6B v3 (`SpeechModels.PARAKEET`) with Silero's voice detector, and its files' pinned URL,
  size and SHA-256 (`SpeechModel`; `kind` is the transducer, its joiner non-null). Canary 180M Flash
  (15/12/2026) and Canary 1B v2 (23/11/2026) were withdrawn, their folders cleared at start
  (`RETIRED_DIRECTORIES`). `SpeechModelState` and one `SpeechModelStore` per model (download, cancel,
  delete; `downloadState` reads the files' downloads). `SpeechModelLibrary` holds the stores and the
  person's choice; `active()` / `activeSpeechModel` give the installed model the dictation goes through
  (the chosen one, else the first installed). `AndroidSpeechModelStore`
  (androidMain, one per model in `androidSpeechModelLibrary`, bound in `engineModule`) downloads
  through the DownloadManager over Wi-Fi only into the model's directory under the external files
  directory as `.part`, hashes each file once all are down, renames them and writes a `ready`
  mark; it follows a download again at the next start (its ids in `eva_speech_model`, a key per
  model, Parakeet's the one of before; the choice under `chosen`). The DownloadManager is polled
  every second while the state is watched, every 30 s otherwise (`awaitNextPoll`, E1,
  19/11/2026): a download's end can then be noticed up to 30 s late. Settings collect the states
  for as long as the page is composed, the composer reads the model at the tap.
- **`legacy/`** — `LegacyLibreChatCleanup`: removes, once, what LibreChat left on an upgraded
  device (below).
- **`di/`** — `dataModule` (+ `dataPlatformModule`, `hobbittonDataModule`) and `engineModule`
  (androidMain: the engine's, scheduler's and portal's clients and everything above that needs
  them).

## The portal (`portal/`, D-076)

One Authelia identity for chats and tasks. Everything here is bound by `engineModule`
(androidMain); the shell and the sign-in resolve it with `getOrNull`.

- **`PortalSession`** — the one holder of the portal's tokens (ex-`EngineSessionManager`). The
  engine's and the scheduler's clients read their bearer here (`PortalBearerSource`); both sign-in
  paths write here.
- **`PortalTasksSignIn`** — the tasks half of the single login, as a web view host sees it. It
  delegates to the existing round trip (`EngineSignInLauncher`: PAR, PKCE, `state`, code exchange)
  and only changes where the page opens; `offer(url)` catches the scheduler page's hop to
  `at.hobbitton.chat://` and drops it in the callback mailbox.
- **`classifyPortalNavigation`** — what the sign-in's web view does with a navigation: `http(s)`
  loads, the app scheme goes to the mailbox, other schemes are refused.
- **`isPortalSignedIn`** — the app's one signed-in state since D-077: addresses set and tokens held.
- **`PortalSignOut`** — the shell's sign-out forgets the portal's tokens and expires the web
  view's cookies on the portal, engine and scheduler origins.
- **No engine password.** `EngineSecureStore` holds the portal tokens only and deletes, on first
  open, the Basic password builds before D-076 stored. `EngineSettingsStore` holds three addresses.

## One kind of conversation (`engine/`, D-077, D-082)

Since 12/10/2026 chats and tasks are one conversation, as on Claude.ai.

- **Agent and provider**: every session the app starts and every turn it sends names agent
  `chat` (`CHAT_AGENT`) and a `hobbitton-chat` model (`CHAT_PROVIDER`; `forChat()` moves a model
  named on the gateway, same ids on both). A turn without an agent would run on the engine's
  default (`build` on 29/09/2026, a tool-less `repli` profile on the server since D-082). Old task
  sessions and scheduled runs answered from the phone go through `chat` too; their own rules still
  decide what they may do. `models()` offers the chat provider only.
- **`startChat(text, connectors, model, files)`**: the session stands at the titulaire's trust level
  (D-083, 22/10/2026, Raphaël: the scheduler decides what a session reaches from WHO speaks to it,
  never from the caller's ticks for what the annuaire serves). `perimetre(session, niveau="titulaire")`
  is recorded before the first prompt (D-071), the shell ticked when `connectors` holds it
  (`SHELL_CONNECTOR`, the one thing that level leaves on demand). Of `connectors`, the engine's
  **direct** ones (`directPerimeter`, 24/10/2026: the app chooses among those only, `directOffered`)
  go to the scheduler with the conversation's mode (`perimetre(mode, directs)`, 10/11/2026: the
  server defines the modes), which writes the session's rules; null ticks open every direct
  connector but the shell. The session's kind is recorded locally before anything can fail.
  `setConnectors` re-grants a live session the same way, and `sessionScope` reads back its
  connectors, level and mode (`connectorsGranted` off the rules of a session this app wrote itself
  before 10/11/2026, read as `stale`).
- **`recentChats(scope, limit, query, maxAgeMillis)`**: `ChatScope.MANUAL` (the drawer) leaves the scheduler's runs out
  before any transcript is read; `ChatScope.ALL` (the Conversations page) keeps them, named after
  their mission (`scheduledMissionName`) and marked `scheduled`, sorted by `inboxOrder` (13/11/2026):
  the unread, then those waiting on a question, then those at work, then the paused (the sessions
  the scheduler holds on a spending ceiling, `SchedulerApi.pausedSessions`, read with the
  snapshot), then the rest, the latest activity first in each (`attentionRank`).
  `unread` comes from `ConversationReads` (`EngineConversationReads`: when each session was last
  shown here, and a floor so a first launch marks nothing; cleared at sign-out), merged with the
  scheduler's own read marks (`SchedulerApi.serverReads`, its `conversations_lues` tool, 22/10/2026:
  a conversation whose question the unread mission withdrew because a reply made it moot; the
  later mark wins: the device keeps them beside its own through `ConversationReads.keepServerReads`,
  13/12/2026) and, for a run, from
  the scheduler's `runs()` (`runHasNews`: news, failed or stopped short). A run the scheduler played
  INSIDE a conversation (a reminder set from it, a relance's decision; `SchedulerRun.inConversation`,
  the scheduler's `conversation`, 26/10/2026) is not that conversation's kind: the session keeps its
  title and is unread whenever it moved (before, two decision conversations read as read while
  their relances ran, and a chat was listed under its reminder's name), whatever that title
  (`missionOf`, `listedTitle`, 06/11/2026: a relance's conversation the scheduler had opened under
  a run's title read as a run without a verdict, never unread, and left out of the drawer; a
  session seen in-conversation is recorded as a chat so the reading holds once its run leaves the
  scheduler's last 200). A discreet mission's
  runs are left out (`runHidden`, 19/10/2026; by session since 04/12/2026, the scheduler's
  `sessions_discretes`, `SchedulerApi.discreetSessions`, read with the snapshot: the flag is each
  run's own and outlives its mission), failed or not since 20/10 (its failure shows on its row
  under Programmées); a session the
  scheduler lists as a run counts as one even when its title is not recognised. `classifySession` +
  `SessionKindStore` (`EngineSessionKinds`) leave out a session that has said nothing yet; at most
  ten unknown sessions are read per refresh, their last two messages only (`CLASSIFICATION_TAIL`,
  26/10/2026: a transcript weighs up to megabytes), and each verdict recorded (forty for a search).
  `query` (21/10/2026) keeps only the sessions whose title matches, over every session the engine
  lists, accents folded (`foldForSearch` / `matchesSearch`, `SearchFold.kt`), or, since 14/11/2026,
  whose messages do (the scheduler's index, `SchedulerApi.searchConversations`, read beside the
  snapshot; each row's `match` says where, a messages' match with its excerpt; such a session is a
  chat without a classification read); `limit` is the page;
  `maxAgeMillis` reuses the last read of the statuses, read marks, runs and sessions (`ListSnapshot`,
  read together on IO; `RECENT_LIST_REUSE_MS` for the next page and the search, 26/10/2026 evening).
  Cleared at sign-out.
- **`models()`**: the conversations' provider only; `preselected` is the person's default
  (`ModelPreference`, Settings' `SettingsDataStore.defaultChatModel`) while the list still has it,
  « Piloté » (`EngineSelectableModel.AUTO`) otherwise and for a device that chose nothing (D-086,
  08/11/2026); `engineDefault` is kept for the conversation to tell a fallback nobody chose. A turn on « Piloté » is sent without a model and runs on the chat agent's own, the pilot in
  service (`chatModel`, 10/11/2026).
- **`SchedulerRepository.roles()`** (D-086): the platform's roles and their models in service
  (`GET /roles`, `PlatformRoles`), kept ten minutes, forgotten at sign-out; what « Piloté » runs on
  and whether there is a savant to ask. Replaces the tiers and the trieur (`/palier`).
- **`AudioTranscriber` (`SchedulerTranscriber`)** — the composer's speech to text on the scheduler's
  `POST /transcription`. Answers `TranscriptionOutcome` (the words, or a `TranscriptionFailure` plus
  the server's `erreur`), never throws past `:core:data`. The language hint is the device's when it
  is a bare ISO 639-1 code (`isoLanguageOrNull`), nothing otherwise. Bound in `engineModule`.
- **`ConversationModelStore`** (`EngineConversationModels`, 26/10/2026): the model this device last
  sent each conversation with, one capped JSON map in the preferences like the session kinds,
  cleared at sign-out. The conversation screen reads it ahead of the model the last turn ran on,
  which a reminder or a relance of the scheduler may have set to its own.
- **`TranscriptCache`** (26/10/2026): the tail of each conversation the device opened
  (`CachedTranscript`: the engine's messages, the read's `limit`, the session's `time.updated`),
  written by `history(sessionId, limit)` when a limit is given, read back by `cachedHistory`;
  `historyUnlessUpdatedAt` answers null when the session has not moved and is idle. The whole
  transcript is never kept. `FileTranscriptCache` (androidMain, bound in `engineModule`): gzip files
  under the app's cache directory, 40 entries and 12 MB at most, the oldest out first, an entry over
  2 MB dropped; cleared at sign-out by the shell.
- **`events(sessionId)` / `allEvents()`** are the live feed, read and parsed on `ioDispatcher`
  whatever scope collects them (20/10/2026): the watcher collects from the shell's main scope, and
  the global feed repeats each tool's whole output on every frame that grows it; parsed on the main
  thread, a scheduled run streaming its tools froze the app.
- **Attention (`Attention.kt`, 03/10/2026)**: `AttentionSignals` decides when a question or a
  finished reply rings (chime when its conversation is on screen, notification otherwise, nothing
  when `SettingsDataStore.attentionSound` is off, each question once per process);
  `EngineAttentionWatcher` folds the global feed for questions and reads the pending list at start,
  and notifies the end of a reminder's turn (a user message opening with `REMINDER_PREFIX`);
  `ConversationRequests` holds the conversation a tapped notification opens. `Push.kt`
  (19/10/2026): `parsePushLine` (one line of the server's ntfy stream: a decision or a question,
  its conversation from the click link), `shouldNotifyPush`; `attentionWatcherRunning` says whether
  the watcher is following the engine in this process. `SchedulerRepository.pushChannel()` reads
  `GET /notifications`. `AttentionNotifier` is
  the platform's, bound by `:app`. `AttentionSignals` and `ConversationRequests` are bound in
  `engineModule`, the watcher in `tasksModule`.
- **`GlobalProfileStore`** — the device's (`device:` keys). `GlobalProfileEditor` is the editor's
  view of it; `GlobalProfileSource` the send path's.

## LibreChat's leftovers (`legacy/`, D-077)

`LegacyLibreChatCleanup.launchOnce()` runs from `LibreChatApplication` after Koin starts, in the
application scope on the IO dispatcher, and at most once (flag `legacy_librechat_purged` written in
the same edit as the purge). It deletes `librechat.db`, WorkManager's database and pending job
(`JobScheduler.cancelAll()`), the `librechat_tokens` and `prefetch_schedule` preferences files and
LibreChat's cache directories; then, in the shared DataStore, it moves a LibreChat account's global
profile under the device keys when the device has none (`adoptAccountProfile`) and removes
LibreChat's entries **by name** plus every `acct:` / `srv:` key (`purgeLibreChatEntries`). The
engine's preferences, the theme, the language, the text size and the device's global profile are
never touched — add a name to `LIBRECHAT_KEYS` only if it was LibreChat's.

## Rules

- Stores take a `DataStore<Preferences>` and dispatchers by injection; tests use
  `PreferenceDataStoreFactory` on a temporary file.
- Convention plugins: `librechat.kmp.library` + `librechat.kmp.koin` + `librechat.kotlin.serialization`.
