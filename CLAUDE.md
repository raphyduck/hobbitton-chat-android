# Eva — hobbitton chat (Android)

Native Android client of the hobbitton platform, named **Eva** on the launcher since 19/10/2026
(Butler from 03/10; `app_name`; release asset `eva-v<version>.apk`; the agent bears the name too,
in the server's `chat` prompt; its mark is a brick speech bubble holding a serif « e », `EvaMark`).
Its conversations run on the **OpenCode engine**, behind the **scheduler** and the **Authelia portal**. The app started as a fork of Switchboard, a
LibreChat client; LibreChat is gone from the server (D-077) and from this tree. iOS was dropped
with it: the modules stay Kotlin Multiplatform (`commonMain` / `androidMain`) but Android is the
only target.

## Tech Stack

- **UI**: Jetpack Compose (Compose Multiplatform in the KMP modules) + Navigation 3
- **DI**: Koin
- **Network**: Ktor Client (OkHttp engine)
- **Serialization**: Kotlinx Serialization
- **Local Storage**: DataStore (preferences), EncryptedSharedPreferences (the portal's tokens)
- **Build**: Gradle 9.5.1, AGP 9.2.1, Kotlin 2.4.10, compileSdk 36, minSdk 26

## Module Layout

```
app/                  → MainActivity + LibreChatApplication (Koin start, image loader, diagnostics)
shared/               → the engine shell: EngineNavHost, drawer, settings, global instructions
build-logic/          → convention plugins
core/common/          → dispatchers and scopes, connectivity, cleartext policy, batched flows
core/logging/         → persistent redacted diagnostic log, startup header, main-thread watchdog
core/model/           → @Serializable models of the engine and the scheduler, GlobalProfile
core/network/         → engine and scheduler APIs, portal clients (OAuth/PKCE), event stream
core/data/            → engine repository (conversations), portal session, stores, LibreChat cleanup
core/ui/              → Material 3 theme, markdown, composer look, portal web view
feature/auth/         → PortalSignInScreen: the platform's addresses (prefilled), then the portal sign-in
feature/tasks/        → the conversation (MissionChatScreen), Programmées (scheduled missions), usage
```

Most modules have their own `CLAUDE.md` with specific guidance.

## One session at a time on this repository

Raphaël's rule (09/11/2026): two sessions never change this repository at once; the one
that arrives waits for the other to finish. The lock is held by the scheduler (its
`verrou` tool), the one place every Claude Code session and every engine session reaches.

1. **Before the first change** (branch, file, commit, PR, release): `verrou(depot=
   "hobbitton-chat-android", action="prendre", qui=<this session's link>, motif=<what you
   do>)`. Reading the repository does not need it.
2. **Held by another session** (`"pris": false`): touch nothing in the repository. The
   request put you in the repository's queue (`rang`), in order of arrival: ask again every
   five minutes, no tight loop; when your turn comes the lock is kept for you ten minutes.
   Tell Raphaël who holds it and why. Meanwhile do what does not touch the repository.
3. **While working**: taking it again renews it; take it again before every push and
   before the merge. Without a renewal for an hour, it expires.
4. **At the merge** (Raphaël's rule, 09/12/2026: « maintenu jusqu'à fusion, mais pas
   après »), or when the work is dropped: `verrou(depot="hobbitton-chat-android",
   action="rendre", qui=<the same link>)`. What follows the merge (the release build, its
   check on a phone) does not hold the lock.

## One engine (D-077)

- **One login**: the Authelia portal (PKCE), from `PortalSignInScreen` (`:feature:auth`). It starts
  on the engine, scheduler and portal addresses the build was made for (`PlatformDefaults`, from a
  git-ignored `platform.properties`; « Autre plateforme » unfolds the fields) and saves them in
  `EngineSettingsStore`. Signed in = addresses set **and** portal tokens held (`isPortalSignedIn`).
- **Root = `EngineNavHost`** (`shared/.../engine/`): the conversation under a drawer (new
  conversation, Conversations, Programmées, the recent sessions, Settings). `MainActivity` composes it; it acts on
  two links only: the portal's return (`at.hobbitton.chat://oauth`) and, since 19/10/2026, a
  conversation named by a server push notification (`at.hobbitton.chat://conversation/<session>`,
  ntfy: a decision to make, a question asked; `sessionOfConversationLink`).
- **One kind of conversation** (D-082, 12/10/2026, as on Claude.ai): chats and tasks are fused.
  Every conversation is a session on agent `chat` whose model always comes from provider
  `hobbitton-chat` (the gateway's one capped key since 11/11/2026, the scheduled missions' too).
  The server's `chat` profile carries what the tasks' did (shell, local files, pages). The
  scheduler decides what a session reaches through the annuaire from WHO speaks to it (D-083,
  22/10/2026, Raphaël's rule), and every session this app starts stands at the titulaire's level
  (`perimetre(niveau="titulaire")`, recorded before the first prompt by
  `EngineMissionRepository.startChat`). The composer offers the model and a connectors sheet
  (24/10/2026, Raphaël's rule) limited to the engine's **direct** connectors (memory, workspace, web,
  shell, annuaire, scheduler, alerts: `directOffered`, their ticks becoming the session's rules
  through `directPerimeter`); what the annuaire serves (mail, messaging, browser, bank, SSH…) is
  never listed nor declared to the engine (D-073). The shell stays the one connector the scheduler
  leaves on demand. A **development session** the scheduler opened (10/11/2026, kit #258,
  `planificateur_session_developpement`) is the exception: its `perimetre` read names its agent and
  model (`profil` `code-general`, `modele` the architect's since 17/11/2026, kit #340: the architect
  plans and reviews, the coder executes, two roles of the table, `PlatformRoles.ARCHITECT` before
  `CODER`; `SessionScopeRead.agent`/`model`), and every
  turn sent in it goes on them, nothing lifted nor rewritten, the chip naming the model
  (`MissionChatUiState.sessionAgent`/`sessionModel`). One
  screen (`MissionChatScreen`), one route (`EngineChat`) for every session: a chat, a task of an
  earlier version, a scheduled run, whose follow-ups run on `chat` too. A session the scheduler
  recorded at another level (a run stands at `mission`, where `ssh-distant` is forbidden) is
  lifted to the titulaire's level before the person's first message in it (24/10/2026, Raphaël's
  « Go ssh » in a run was refused by the annuaire; `sessionScope` reads the level, `send` lifts, and
  so does an answer to a question since 27/10/2026: a conversation the scheduler opens itself, a
  decision or a reply to follow, stands at the mission's level until the titulaire says a word,
  the kit's review; `liftToTitularIfNeeded`). The
  lift rewrites the rules only from connectors the screen read; unread, it records the level alone
  (`liftToTitular`) and the chip offers a retry (26/10/2026: an empty list stripped every tool).
  **The server defines the modes** (10/11/2026, Raphaël: « c'est l'application qui choisit ce que
  définit un mode… ce serait mieux que ce soit le moteur »). The app says what the person chose,
  the mode (`pilote`, or the `provider/model` of « Autre modèle », `conversationMode`) and the
  direct connectors ticked, through the scheduler's `perimetre(mode, directs)`
  (`SchedulerApi.setScope`), and the scheduler writes the session's rules, those of the role that
  leads in that mode (annuaire, sub-agents), and records both; the read gives them back
  (`SessionScope.mode`/`directs`, `SessionScopeRead.mode`, `MissionChatUiState.rulesMode`). In
  « Piloté » no model goes with the message: the engine runs it on the `chat` agent's own, which
  the catalogue renders as the pilot in service. The first send has the scheduler rewrite rules
  written for another mode (`liftToTitularIfNeeded`), and rules this app wrote itself from
  26/09 to 10/11/2026 (no mode recorded: `stale`), whose connectors are still read off them
  (`connectorsGranted`); `permissionsFor`, the roles' access table (`RoleAccess`, `DEFAULT_ACCESS`)
  and the rewrite on a change of role are gone. Rules accumulate and the last match wins: the
  scheduler writes nothing when the end of the rules in place is already its own.
- **Programmées** (ex Tasks tab): the scheduler's entries only, recurring then one-shot, each row
  opening its actions. A mission whose run is due and has not started (the scheduler's queue full, a
  restart) reads « En attente depuis … » in place of the cron's next date (14/12/2026, Raphaël:
  « Pourquoi ça n'a pas tourné aujourd'hui »; the scheduler's `due`, `ScheduledMission.dueSince`).
  Their runs are not listed there: they are conversations, named after their
  mission with a small clock (`EngineChatSummary.scheduled`). `classifySession` still leaves out a
  session that has said nothing yet.
- **Drawer and Conversations** (Raphaël's rule, 19/10/2026: the two lists show the same sessions;
  from 16/10 the drawer had left the scheduler's runs out). The Conversations page
  (`EngineConversationsScreen`, an entry of the drawer) lists every session and the drawer shows the
  same read (`ChatScope.ALL`), in one order (13/11/2026, Raphaël: « non lu, puis attente humain,
  puis en cours, puis reste », the paused after those at work): under « À suivre » the unread, then
  the ones waiting on a question to him, then the ones at work (`attentionRank`, `needsAttention`),
  then « En pause », then the rest (the drawer's day headers), the latest activity first in each
  (`inboxOrder`, the engine's `time.updated`), a run with its small clock. A session at work carries a brick dot,
  one whose agent waits on a question to the person an amber one, a little larger (11/11/2026,
  Raphaël: « distinguer ce que je dois ouvrir de ce que je dois laisser tourner »; the engine's
  `GET /question` read with the list, `EngineChatSummary.awaitingAnswer`). Both read 200 sessions at a time,
  « Plus anciennes » reads more, and the drawer's search covers every session, accents folded
  (21/10/2026), **their messages too** (14/11/2026, Raphaël: « la recherche des sessions [doit]
  pouvoir se faire sur le contenu aussi … avec une manière de distinguer les résultats qui ont été
  trouvés par le titre et par les contenus »): the scheduler keeps a full-text index of what the
  person and the agent wrote, scheduled runs included (kit #291, `chercher_conversations`,
  `SchedulerApi.searchConversations`), read beside the list at every search; each row carries
  where it matched (`EngineChatSummary.match`, `SearchMatch`), the results go under « Dans le
  titre » then « Dans les messages » (`groupSearch`, `searchOrder`, the latest activity first in
  each), and a row found in its messages shows who wrote the latest one that matched, when, and
  its words, the found ones in bold (`SearchExcerpt`, `excerptSpans`). A scheduler that does not
  answer leaves the titles alone.
  Unread = moved since this device last showed it (`ConversationReads`; « showed » means truly in
  view since 29/11/2026, Raphaël: « que le marquage en lu se fasse que quand l'application est au
  premier plan et que la session est vraiment ouverte et pas caché par exemple [par] le menu sur la
  gauche »: the app resumed, unlocked, the drawer shut, no share sheet, a second in view first,
  marked as it comes into view and as it goes out of view, `conversationOnScreen`; until then the
  mark made as a conversation was left covered what had landed while the app was away), or since the scheduler
  marked it read (22/10/2026: its unread mission withdrew a question a reply had made moot,
  `retirer_question`, read back through `conversations_lues`; since 27/10/2026 evening also a
  conversation read aloud by phone, and the device tells the scheduler its own mark at every
  `markRead`, `SchedulerApi.markRead` → `marquer_lue`, so the voice reading starts at the first
  message the screen never showed: Raphaël's rule, « uniquement les messages non lus, message
  par message »; since 13/12/2026 the device keeps the scheduler's marks beside its own,
  `ConversationReads.keepServerReads`: read at each list read only, the fifty development sessions a
  notice of the scheduler had touched and marked came back unread whenever it did not answer); for a run, also « had
  something to say »: the scheduler's `historique(json_brut=True)` carries `a_signaler`, false when
  the run answered « RIEN À SIGNALER » (`runHasNews`). A run played inside a conversation (a
  reminder, a relance's decision; the scheduler's `conversation` flag, 26/10/2026) never makes that
  conversation a run: it keeps its title and is unread whenever it moved, whatever its title
  (06/11/2026, Raphaël: « Relance winovatio negociation » stayed read under everything written in
  it, and out of the drawer; the scheduler had opened it under a run's title, which named the
  mission while the run was dropped; `missionOf`, `listedTitle`, the session then recorded as a
  chat so the reading outlives the scheduler's last 200 runs).
  **A conversation is deleted from its row** (09/11/2026, Raphaël: « supprimer une session par menu
  contextuel et appui long sur titre dans les listes »): a long press on a title, in the drawer or
  on the Conversations page, opens a menu with « Supprimer » and a confirmation naming the title
  (`RecentChatItem.onDelete`); the engine's `DELETE /session/{id}` takes the messages and the
  sub-agents' sessions with it (`EngineMissionRepository.deleteSession`, a 404 counted as done),
  the device forgets its read mark, kind, cached tail and model pick (`forget` on each store), both
  lists drop the row at once (`EngineShellViewModel.deleteChat`, `chatDeletion`), the notification
  that announced it goes, and a deleted conversation on screen gives way to a blank one first. A
  refusal keeps the row and says so. The share sheet's rows have no long press.
  A **discreet** mission (Raphaël's rule, 19/10/2026: the guet's lots crowded both lists) keeps its
  runs out of both, failed or not (`runHidden`, the scheduler's `discrete`; since 04/12/2026 each run carries it, set as it starts and changed with its mission's, and the lists read every such session through `sessions_discretes`, `SchedulerApi.discreetSessions`: Raphaël, « le drapeau devrait être hérité pour chaque session », a deleted mission's runs had all come back into the lists while the flag was read off the missions, from 03/11 to 04/12/2026; never off the last 200 runs alone, whose window left the lots of 31/10 showing as unread sessions; Raphaël: the flag decides, never the title alone; Raphaël,
  20/10/2026: the failing runs filled the drawer; a failure shows on its row under Programmées); its history stays under Programmées, whose actions sheet hides or shows it
  (`modifier(discrete=…)`).
- **A new chat greets** (lot 2, 10/10/2026): « Bonjour, <prénom>. » in the serif, the first name
  read from the scheduler's `GET /identite` (the portal's `Remote-Name`, via `SchedulerRepository.identity`),
  without a name when it gives none. The composer is Claude's: a raised box, bare field, plain
  labels for the model and the connectors, send only once there is something to send
  (`:core:ui` `input/`). Messages settle in with `animateItem`, « Réflexion… » shimmers before the
  first token, a round button brings the tail back when one has scrolled up, send and stop click
  under the thumb. A conversation opens at its very bottom, the end of its last message in view
  (Raphaël, 23/10/2026: the position saved per conversation from 31/08 kept reopening at the wrong
  place, then the start of the last message left a long one opening higher), once the history
  call has ended, not at the feed's first turn (`MissionTurns`); a history read that hangs is
  dropped after 10 s and asked again, three times, then the screen says so (23/10/2026). It reads
  the last 40 messages only (`HISTORY_TAIL`, the engine's `limit`; 26/10/2026, Raphaël: switching
  conversations took too long, the heaviest weighed 2.7 MB), « Messages précédents » at the top
  reading the whole transcript (`loadEarlierHistory`; a tail the phone cannot hold gives way to the
  last 5, `LIGHT_HISTORY_TAIL`, and the question the agent waits on is read whatever became of the
  transcript: 29/12/2026, Raphaël, « Conversation coincée », forty messages carrying 47 screenshots
  weighed 63 MB, their decoding ran out of memory and the form never showed; folded under what is on screen: since 26/10/2026 the reducer puts a message it
  has not seen at its place in the order of the ids, which grow with time, instead of appending it). A
  text delta on a part the screen was never told of (opened while the session thought, a feed that
  reconnected) draws nothing and has the transcript read again (`reconcileHistory`, 3 s apart at
  most): its kind is unknown, and drawn as prose a model's reasoning filled the screen then folded
  away at the step's end, the conversation jumping on every step (26/10/2026, Raphaël's recording).
  Reasoning deltas grow their part inside its fold. A message typed while the session
  works goes out at once (23/10/2026): the engine records it and the running turn reads it at its
  next step, never interrupted; send shows over stop as long as something is staged. An image a
  message names in markdown, `![description](https://…)`, is drawn in the message (23/10/2026,
  `MarkdownImages`, the app's Coil loader). A photo staged for a model that does not see images
  (DeepSeek, 24/10/2026) gets a line above the box: the platform's privacy gateway describes it in
  words for that model, a tap opens the model picker (`imageStagedForBlindModel`). Who is blind is
  the gateway's word, relayed by the scheduler's `tarifs` (`ModelPrice.seesImages`, `voit_images`),
  not the engine's: the engine is told such a model takes images so that it forwards them instead
  of refusing them. The top bar carries a **context ring** (24/10/2026, Raphaël: as in Claude's
  app): the share of the model's window the session fills, error colour past 80 %, a tap opening
  a sheet with the count (« 290,8 k sur 1 M jetons »). The count is the engine's, the tokens of the
  last model call (`message.updated` → `MessageStarted.tokens` → `MissionChatState.contextTokens`);
  the window is the gateway's, `max_input_tokens` relayed by the scheduler's `tarifs`
  (`ModelPrice.contextWindow`, `contexte`), for the model of the next message (`contextUsage`).
  **Compaction** (25/10/2026, Raphaël: as on Claude.ai) is the engine's: it resumes the
  conversation when its context nears the window of the model the next message goes to (kit #136
  declares each window), before that message's first call and mid-turn. The app draws it: the
  user message carrying the engine's `compaction` part becomes one line in small print
  (`CompactionNotice`: « Conversation compactée · 894 k jetons économisés », « Compactage de la
  conversation… » while the summary is written); the summary message (`summary: true`,
  `ChatTurn.Assistant.summary`) is never drawn, and the context restarts from its size. The same
  `summary` key is an object of diffs on a user message once its turn ended: only a boolean is
  the flag (`SummaryFlagSerializer`; 25/10/2026, read as a boolean it refused every finished
  conversation's history).
- **From the send to the first word** (12/12/2026, Raphaël: « la vitesse d'apparition des
  messages … hors vitesse du modèle »). The message sent is drawn at once, before the engine echoes
  it over the feed (`MissionChatUiState.pending`, `PendingMessage`, `shownPending`: the bubble gives
  way when the transcript shows a newer message of the person, `lastSpokenUserKey`), with
  « Réflexion… » on its own line until the reply's first delta (`expectingReply`, `thinking`); the
  first message of a new conversation is handed to the screen that opens it (`FirstMessages`), which
  draws it in place of the loading skeleton. A new conversation is one call to the scheduler
  (`POST /conversation`, `SchedulerApi.startConversation`: session, scope and first prompt made
  from beside the engine; an older server answers 404 and the phone makes the three calls itself).
  The first delta of a burst is drawn at once and the next ones are grouped by 80 ms (`batched`
  leads with its first item; before, every burst waited its window). A message of synthetic text
  alone (a guard's note the scheduler posts while the turn works, kit #532) is left out of the
  drawn turns, so it does not cut the answer in two.
- **Voice mode** (27/10/2026, Raphaël's voice mode, step 3; a drawer entry, `EngineVoice`,
  `EngineVoiceScreen` in `shared/.../engine/voice/`): the phone joins a LiveKit room with the
  platform's voice agent, over data, no phone call and no code to read. The scheduler's `POST /vocal`
  (`SchedulerApi.voiceRoom`, behind the portal) signs the room's token and records the room at the
  titulaire's level; the agent, dispatched to every new room, asks the scheduler and finds the
  titulaire there. The screen shows the agent's state (`lk.agent.state`), what it understood and
  its last sentence (the `lk.transcription` text streams), and a red button hangs up; it joins as
  it opens (microphone asked first, `rememberMicrophoneGate`) and leaves as it closes. The room is
  LiveKit's Android SDK in `:app` (`LiveKitVoiceLink`, behind the shell's `VoiceLink`; the room is
  a call for Android, `CallAudioType`, since 30/10/2026: in communication mode the phone's echo
  canceller removes the agent's own voice from the microphone, where the media type of the first
  version let it come back and interrupt the agent on the speaker; the speakerphone stays the
  preferred output, after a headset); a scheduler without LiveKit settings answers 503 and the screen
  says so. What the agent can do is the server's affair (step 2's tools, Raphaël's rule of sober
  code: the agent reads the conversations and does the rest itself). Since 28/10/2026 the room
  lives on when the app leaves the foreground or the phone locks (Raphaël: « implémente le mode
  arrière-plan pour le mode vocal »): `VoiceCallService` (`:app`), a foreground service of type
  `microphone` that `LiveKitVoiceLink` starts as it joins (from the screen, as Android 14 requires)
  and stops as it leaves; its notification opens the app and hangs up, and swiping the app away
  hangs up too. Leaving the voice screen inside the app still hangs up.
- **Hands-free** (28/10/2026, voice mode step 4: the phone's ears and mouth, the server's brain; a
  button in the conversation's top bar, `handsFree`, shown when the dictation is the phone's). The
  phone's dictation sends each sentence it hears as a message (`sendSpoken`), the reply that lands is
  read aloud by Android's own speech synthesis (`TextToSpeech`, the phone's engine and language,
  `MissionSpeaker.android.kt`), then the mic listens again (`HandsFreeLoop` in the composer: the mic
  is open whenever nobody is talking, closed while Eva answers or reads; a dictation the person
  started is left alone). What is read is the answer's prose without markdown (`speechText`: code
  dropped, an image its description, a link its text, a table cell by cell; `lastAnswerSpeech`,
  `MissionChatUiState.toSpeak`). It ends with the screen (ON_PAUSE) and is refused when the phone
  can only record for the scheduler (no recognition of its own). No wake word: Android gives an
  app none without a third-party model listening all day.
- **Dictation and audio files** (the composer). The mic is heard by the phone itself by default
  (Settings → Dictée, « Dictée sur le téléphone », key `dictation_on_phone`; Raphaël, 26/10/2026:
  local is the default he wants) and listens **without a break until the tap on stop** (same day:
  « il faut absolument qu'il écoute sans s'arrêter jusqu'à ce que j'appuie sur STOP »). Android's
  recognizer stops at a pause and, holding the mic itself, lost the words spoken while it
  restarted; so the app holds the mic (`DictationMic`, an `AudioRecord`, `VOICE_RECOGNITION`
  source, 16 kHz) and the on-device recognizer reads it through a pipe (`EXTRA_AUDIO_SOURCE`,
  Android 13, a segmented session: `onSegmentResults` per stretch of speech, the session ends when
  the pipe closes at stop). A recognizer that still ends at a pause is started again on a new pipe
  fed first with what the mic heard since its `onEndOfSpeech` (`DictationTake`, the last 30 s,
  replayed from 500 ms before): nothing falls in the gap, and silence never ends the dictation
  (`PhoneDictation`, `MissionDictation.android.kt`). Never the network recognizer, which would send
  the voice to Google. With the switch off, before Android 13, or while the phone downloads its
  French, the mic records until stop (MediaRecorder, OGG/Opus 16 kHz 32 kb/s) and the take goes to
  the scheduler's `POST /transcription` (`SchedulerApi.transcribe` → `SchedulerTranscriber`:
  Whisper large-v3 then Cohere Transcribe on the platform's GPU), and so do audio files. A
  dictation lands in the composer and is never sent on its own; an audio file leaves with the
  message as a quoted transcription.
  **Parakeet on the phone** (11/11/2026, Raphaël: Android's recognizer heard French far worse than
  Claude's app, « On va tout faire sur le téléphone »): Settings → Dictée downloads NVIDIA's Parakeet
  TDT 0.6B v3 (25 European languages, French included; the sherpa-onnx project's int8 export,
  Hugging Face `csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8` pinned to one revision) and
  the Silero voice detector, 671 MB, once, through Android's DownloadManager over Wi-Fi only, each
  file checked against its SHA-256 (`SpeechModels`, `SpeechModelStore`, `AndroidSpeechModelStore`,
  `:core:data` `speech/`; under the app's external files directory, kept at sign-out: nothing
  personal). Once there, the phone's dictation goes through it (`ParakeetDictation`, `:feature:tasks`
  androidMain), on any Android version: an `AudioRecord` read into a queue, Silero cutting the take
  at each pause of 0,6 s (25 s at most a stretch), each stretch decoded by sherpa-onnx's
  `OfflineRecognizer` (punctuated, capitalised) and handed to the composer, the stretch still spoken
  decoded every 1,2 s for the line under the box; the model stays loaded three idle minutes
  (`ParakeetEngine`). Without it, Android's recognizer as above. sherpa-onnx 2.0.1 is the AAR of
  its GitHub release (an `ivy` repository in `settings.gradle.kts`), its SHA-256 pinned in `gradle/verification-metadata.xml` (S3, 19/11/2026: the one artifact the build checks, every other trusted; a new version of the AAR needs its digest there or the build fails), its classes kept from R8
  (`proguard-rules.pro`), its 32-bit libraries left out of the APK: a 32-bit phone is not offered
  the model (`SpeechModelStore.supported`).
  **One model** (15/12/2026, Raphaël, after a trial: « garder Parakeet »): Settings → Dictée offers
  Parakeet TDT 0.6B v3 alone (`SpeechModels.PARAKEET`, 671 MB, its revision and each file's SHA-256
  pinned). Before it, two NVIDIA Canary models were offered to compare (20/11/2026: Canary 180M Flash,
  208 MB; and Canary 1B v2, 1,39 GB, withdrawn on 23/11/2026, « Retire ça »). Their folders are cleared
  from the phone at start, `SpeechModels.RETIRED_DIRECTORIES`; a choice kept on a withdrawn model falls
  back on the first installed one (`activeSpeechModel`, Parakeet). The store per model
  (`AndroidSpeechModelStore(context, model)`) and the library's choice (`SpeechModelLibrary`) stay, and
  the dictation goes through the chosen model, read at the tap (`library.active()`), no collector: v2026.11.35 had bound
  it to the entry's lifecycle. The journal names who heard each dictation (tag `Dictation`) and each
  model's load time and each sentence's decoding time (`ParakeetDictation`), never the words.
- **Videos and large files** (06/11/2026, Raphaël: « il faut pouvoir ajouter des vidéos également »;
  a leak video he sent never reached the agent: past 16 MB the picker silently staged nothing). A
  photo still rides in the message as a base64 part. A video, whatever its size, and any other file
  past `MAX_FILE_BYTES` are staged for the **deposit** (`StagedAttachment.uploadUri`, `deposited`;
  the picker reads only the name, the size and a video's first frame, `stageForUpload`, 100 MB at
  most) and uploaded at send time (`MissionChatViewModel.deposit`, before `sendMessage` /
  `startChat`): the scheduler's `POST /pieces-jointes/ticket` (`SchedulerApi.uploadTicket`) signs a
  one-shot PUT URL of the files connector's binary channel under `/srv/filemcp/eva/<session>/`
  (`eva/envois/` for a conversation's first message), and `AndroidAttachmentUploader` (`:core:data`,
  `AttachmentUploader`) streams the bytes to it, never whole in memory. The message then carries one
  line per file, `🎬 nom · 48 Mo · /srv/filemcp/eva/<session>/nom` (`📎` for anything but a video,
  `depositedLine`), and the video's first frame as an image part (`previewPart`): the model sees the
  scene, and the tools (`beeper_envoyer_piece_jointe`, `imap_send_email`, `rclone_upload_file`) take
  the path as it is. A deposit that fails fails the send and everything returns to the composer; the
  chip shows the size that will travel.
- **Sharing into Eva** (09/11/2026, Raphaël: « partager des fichiers ou des photos ou des vidéos à
  l'application … sous forme d'une nouvelle session ou d'une session existante à choisir lors du
  partage »). The manifest takes `ACTION_SEND` and `ACTION_SEND_MULTIPLE` of any type.
  `MainActivity.receiveShare` stages the content URIs off the main thread exactly as the composer's
  picker does (`stageSharedUris`, `:feature:tasks` androidMain: a photo shrunk, a video or a large
  file kept for the deposit with its first frame) and offers them, with `EXTRA_TEXT`, to
  `ShareIntake` (`:feature:tasks` `share/`, a Koin single). Only another app's `content://` URIs
  are staged (`isForeignContentUri`, 19/11/2026): no `file://`, none of this app's own providers. The shell shows `ShareTargetSheet`
  (`:shared`) while the share has no target: « Nouvelle conversation » first, then the drawer's
  recent conversations with its search; the pick aims the share (`ShareTarget.NewConversation` or
  `Conversation(id)`) and opens that conversation as the root. The view model whose session matches
  the target takes it once (`ShareIntake.takeFor`, collected in `MissionChatViewModel`'s init) into
  the composer, attachments and text under what was typed, never sent on its own; dismissing the
  sheet, or signing out, drops the share. The lock stands in front: the sheet shows once unlocked.
- **Questions from the agent** (OpenCode's `question` tool, 03/10/2026): the engine announces one on
  the feed (`question.asked`) and blocks the turn until `POST /question/{id}/reply` or `/reject`.
  The conversation shows it as a form in place of the composer (`MissionQuestionForm`, options,
  multiple choice, a free answer), and reads `GET /question` at opening so a question asked before
  the screen opened is not missed. The server opens the tool to the `chat` profile (and `mission`);
  the scheduler grants it on every conversation it writes the rules of from the app's mode
  (`perimetre(mode, directs)`), its autonomous missions never get it. The form folds (07/11/2026, Raphaël: a long exposé hid the
  conversation it asked about): a chevron reduces it to one bar in the composer's place, the
  transcript takes the room, a tap on the bar reopens it with its draft (`collapsed`, kept per
  question id with `rememberSaveable`; a new question opens unfolded). Nothing is said to the engine.
  The question, option labels and descriptions are rendered as message prose (`MissionMarkdown`, 08/12/2026): a URL
  in them opens on touch, through the app's `SafeUriHandler`; the reply still carries the raw labels.
- **Sound and notifications** (Settings → Notifications, on by default): a question chimes when its
  conversation is on screen and is notified otherwise (`EngineAttentionWatcher`, run by the shell
  over the global feed, every session); a reply the screen saw start is notified when it ends out
  of sight, and so is a reminder the scheduler plays back into the conversation that set it
  (`planifier(..., dans_cette_conversation=True)`, 19/10/2026; its turn opens with
  `REMINDER_PREFIX`). The decision is common (`AttentionSignals`), the sound and channels are `:app`'s
  (`AndroidAttentionNotifier`); a tap opens the conversation (`ConversationRequests`).
  A notification goes when its conversation is read (06/11/2026, Raphaël: one stayed in the shade
  after he had opened the conversation from the drawer): `markRead` withdraws what was posted for
  the session (`AttentionNotifier.dismissConversation`: the question ids the notifier posted in
  this process, the reply's and the push's ids, which follow from the session), and every list
  read withdraws those of the conversations the scheduler now reads as read (`dismissRead`).
  **Push** (19/10/2026, Raphaël's rule: no third-party app, nothing to configure): the server
  publishes decisions and questions on its ntfy topic; `PushService` (`:app`, a foreground service of
  type `remoteMessaging`, restarted at boot by `PushBootReceiver`) asks the scheduler where
  (`GET /notifications` → `PushChannel`), keeps the topic's JSON stream open and resumes after the
  last message shown. `parsePushLine` reads a message, `shouldNotifyPush` keeps it quiet when the app
  is on screen or when the in-app watcher (`attentionWatcherRunning`) already rings that question.
  An SSH request a session made through the annuaire and that waits for the person's passkey
  (11/11/2026, kit #273: the scheduler pushes it, tag `ssh`, `PushKind.SSH`) is notified even with
  the app on screen, on the decisions' channel, and its tap opens the SSH connector's approval
  page in the browser (`PushMessage.link`, an `https:` link only), gone after an hour.
  The service stops when both switches are off. Its own notice is as discreet as Android allows (Raphaël,
  19/10/2026: keep the stream, no Firebase): lowest channel, no badge or sound, hidden on the lock
  screen, dismissable, and never posted again while the service runs.
  **Urgent alerts** (01/01/2027, Raphaël): any session can ask for an alert that rings with the alarm
  sound, as an alarm does. The push carries the tag `urgent` and the expiry `exp-<epoch s>`
  (`PushMessage.urgent`, `expiresAtMs`). `shouldRingUrgent` refuses an expired alert, or one older than
  10 minutes (`URGENT_MAX_AGE_MS`): such an alert arrives silent. `pushRoute` (`:core:data`, pure) picks the
  route: `RING`; `CHIME` (the conversation of the alert is on screen: a chime, no alarm); `SILENT`
  (expired or too old: posted silently); `ORDINARY`; `NONE`. Tapping an alert opens its conversation (or
  the SSH page), with no buttons. The notice's text on a locked screen is generic.
  **Channel** `butler_urgent_v1`: HIGH, alarm usage, vibration; `setBypassDnd` is not set, so Do Not
  Disturb still applies. Its sound is the channel's, and a changed sound needs a new id (`_v2`), since a
  channel keeps the sound it was created with. Tags ntfy: `urgent` and `exp-<epoch s>`.
  **Cancellation** (kit PR #732): the tags `annulation` and `annule-<id>` (`<id>` the ntfy id of the alert)
  give `PushKind.ANNULATION`, read first and never urgent (`PushMessage.cancelsId`). `onMessage` calls
  `UrgentRinger.withdraw(cancelsId)` and returns: the ring stops, the notice goes, whatever the switches,
  and no acknowledgement or rung memory is written. An unknown id is harmless. A repost checks under the
  same lock that its alert is still ringing, so a withdrawal is never undone.
  **Ringing** (`UrgentRinger`, `:app`): the sound is the channel's, looped by `FLAG_INSISTENT`; no
  `MediaPlayer`. It rings 60 s, then is stopped by cancelling the notice and reposting it silent. At
  2 min it rings once more if unacknowledged, and the notice is checked (`urgentShown`) before any repost,
  since a notice the person already dismissed would show again. Its wake lock is one per ring, bounded at
  4 min and released when the ring's job ends. A ring is bounded by the system timeout `URGENT_RING_LIMIT_MS`
  (70 s): the system stops the sound even if the ringer dies. A silent repost lasts 1 h for an SSH request,
  24 h otherwise. Before a ring, the ordinary notices of its conversation are removed; other urgent alerts
  are not touched.
  **Anti-replay**: the ids of the last 50 urgent alerts are kept in the preferences (`KEY_RUNG_IDS`),
  written before the sound plays, in the order of the stream. The reading, the memory and the routing of
  a message happen in order in `PushService.onMessage`; only the acknowledgement goes to its own job.
  **Two switches, not one**: « Son et notifications » (`attentionSound`) governs the chimes and the
  ordinary notices; « Alertes urgentes sonores » (`urgentAlerts`, default on) governs the alarm sound
  alone. The push service lives while either switch is on. Turning the first off does not silence an
  urgent alert, and turning the second off does not stop the ordinary notices.
  **Status** (« Prêt » or one line per problem, each opening its system screen): notifications refused,
  channel silent or below high, alarm volume at zero, Do Not Disturb, and battery optimisation (shown, but
  it does not change `sonne`). Re-read when the screen comes back to the front and after « Tester », which
  rings a 10 s test through the same ringer. The battery line, and its note that on Samsung the app's
  battery settings also matter, shows on every phone not exempted from battery optimisation, not only on
  Samsung; the link opens the app's own screen.
  **Acknowledgement contract**: the app calls `accuser_alerte(id, sonne, motif)` on the scheduler, with
  the id the ntfy server returned for the message (`SchedulerRepository.acknowledgeAlert`: one retry after
  3 s; the failure is logged by class name only, never the content). `sonne=true` means the ring was handed
  to the system with its conditions readable as met (notifications, channel, volume, Do Not Disturb). It
  does not mean that the person heard it. Motifs, in the order checked: `expiree`, `desactivee`,
  `notifications`, `canal`, `volume`, `dnd`, `a_l_ecran`. The endpoint is not in this repository: it is to
  be built in hobbitton-kit, and until it exists the call fails silently, as designed. The Twilio fallback
  on `sonne=false` is to be confirmed with the kit at the time of it. An alert with `sonne=false` for
  `canal`, `volume` or `dnd` is still handed to the system: the notice shows, silent or not, and the reason
  tells the server why it did not ring.
  **Limit of the « prioritaire » mode**: in total silence (`dnd`), nothing rings. With « alarms only »,
  the alert rings. In priority mode, whether it rings depends on the alarm setting, which the app does
  not read: `sonne=true` may then be wrong. « Forcer l'arrêt » (force stop) in Android's app settings stops
  the app: the push stream and the service do not run, so an alert sent meanwhile does not ring. When the
  app is opened again, the stream resumes from the last message read; an alert older than 10 minutes then
  arrives silent. (Not verified on a device yet: to check on the phone.)
  **A session out of budget waits, it is not cut** (07/11/2026, Raphaël's rule; kit #211): the
  scheduler holds every session the gateway refused on a ceiling in pause and resumes it by itself
  once the budget is back (a conversation by a synthetic « continue », a run in its own session),
  at once when the ceilings are raised here (`POST /plafonds`). The app shows what waits: the
  scheduler's `pauses_plafond` (`SchedulerApi.pausedSessions`, `PausedSession`; `etat` carries
  `pauses` too) marks the session (`EngineChatSummary.paused`): a pause mark on its row, a
  « En pause » group after « À suivre » in the drawer (`RecentDay.PAUSED`) and on the Conversations
  page (`inboxOrder`), and a line above the composer (`MissionChatUiState.paused`, read with the
  catalogue and on a refresh; a tap asks again) that names the full ceiling (10/11/2026, Raphaël:
  the day's, the week's or the 30 days'; the scheduler's `fenetre`, `PausedSession.window`).
  **The usage page** (Settings → Usage, `UsageScreen`) reads the spend over three windows together
  (11/11/2026, Raphaël: « sur 7 jours, mais également sur 24 heures et sur 30 jours »): the
  scheduler's `consommation(jours=1, 7, 30)`, a segmented « Aujourd'hui · 7 jours · 30 jours »
  switching between them (`UsagePeriod`, the week first). The gateway counts by calendar day, so the
  shortest is today since midnight, not a sliding 24 hours. A window whose read failed says so. So does
  the page when none of the three answered, with the scheduler's own words (15/12/2026, Raphaël:
  « Page usage doesn't load properly »; the scheduler's report had grown past the app's 15 s and the
  whole section was left out; `UsageUiState.spendFailure`).
- **Global instructions** (`GlobalProfile`, sent as `system` on every chat and task turn) are edited
  from Settings → Instructions (`EngineInstructionsScreen`) and stored on the device
  (`GlobalProfileStore`, `device:` keys).
- **Default model and « Piloté »** (Settings → Assistant, 19/10/2026 ; D-086, 08/11/2026): what a
  new conversation starts on, stored on the device (`SettingsDataStore.defaultChatModel`, a model id)
  and read by the repository's `models()` (`ModelPreference`) as `preselected`. **Piloté** is the
  rule (`EngineSelectableModel.AUTO`, id `auto` kept from the « Auto » of 25/10, never sent to the
  engine; a device that chose nothing is on it): the conversation runs on the platform's **pilot**
  in service, the **éclaireur** since 10/11/2026 (Raphaël: one pilot; until then the penseur), who
  does the plumbing itself and consults the penseur for judgment (a decision, a message to a third
  party, money committed) and the savant through the engine's sub-agents, read from the scheduler's
  `GET /roles` (`PlatformRoles.pilot`, its `pilote`; `SchedulerRepository.roles()`, ten minutes),
  for the labels; the message itself goes without a model since 10/11/2026, to the chat agent's
  own, which the server renders as the pilot. The picker is a choice
  of role first (« Piloté », « Savant » for a conversation that is all heavy reasoning, then « Autre
  modèle », the exception; a price only next to a model, never next to a role: Raphaël, 08/11/2026,
  « Piloté » cannot be priced), and the composer's label reads « Piloté » when the pick is « Piloté »
  (`showsPiloted`; since 20/11/2026 a model picked by hand is named and ticked in the picker even
  when it is the pilot in service, Raphaël: « je ne peux pas choisir un autre modèle que piloté »,
  DeepSeek Flash picked and shown as « Piloté »); Settings offer « Piloté » and the models, a model the
  deployment no longer lists falling back to Piloté.
  Before D-086 « Auto » went through the scheduler's trieur and a ladder of tiers (`POST /palier`,
  `ModelTiers`, « Refaire plus fort »): gone. **A conversation's pick is what this device last
  sent it with** (26/10/2026, Raphaël: « le choix du modèle change en cours de route »), and
  **« Piloté » stays « Piloté »** (08/11/2026 evening, Raphaël: « une fois qu'une session est en mode
  pilote, elle doit le rester à chaque nouvelle réponse, jusqu'à ce que je décide de changer ») :
  `ConversationModelStore` (`EngineConversationModels`, device preferences, cleared at sign-out)
  records the pick itself, « Piloté » as `EngineSelectableModel.AUTO`'s reference or a model, at
  every send (`rememberPick`, `currentPick`), and `effectiveModel` reads the pick for the next
  message, then the recorded one, then the person's default; the model the last turn ran on never
  decides (the `chosenRunModel` of 27/10/2026 is gone), and a piloted conversation sends every
  message without a model, to the pilot in service (`resolveModel`). The store's key changed that evening so that
  every conversation recorded before falls back to « Piloté », as he asked; it changed again on 10/11/2026 (Raphaël: every conversation in progress on « Piloté », the éclaireur leading), and the scheduler resumes a conversation on its recorded mode's model too (kit #255). The engine keeps no model per session, and the last turn's model is
  whoever wrote it: a reminder played back by the scheduler, a relance posing its decision in its own
  conversation, ran on their own model, and the chip and the next message followed them. Under the
  last answer, « Demander au savant » (`askSavant`, `MissionChatUiState.canAskSavant`, shown when the
  platform has a savant) sends the last request again, prefixed (`ASK_SAGE_PREFIX`), on the
  conversation's model: the pilot consults the savant as a sub-agent on a brief and reports its
  opinion. Missions have no pilot of their own any more (10/11/2026: « Menée par » and
  `ScheduledMission.pilot` are gone, every mission is led by the éclaireur). **Who wrote what, and what it cost**
  (08/11/2026, Raphaël): every assistant step carries its model, tokens and the engine's `cost`
  (`ChatTurn.Assistant.model/tokens/cost`, `MessageStarted.cost`; the kit renders each model's
  tariff as the engine's `cost`, so the figure is exact, sub-agents included). Under each answer, at
  the end of the action row, a small caption signs it « penseur · Opus 5.5 » (`signatureOf`,
  `PlatformRoles.roleOf`: since 10/11/2026 a model can be in several roles, the bench ranking it in each it passes, and it signs under the one where it is in service, the pilot first; `SignatureCaption`), and a delegation's fold reads
  « → éclaireur · DeepSeek Flash » (`activityLabel`, the `task` call's `subagent_type`). **A file a
  sub-agent handed back shows under its fold** (09/11/2026 evening, Raphaël's capture: three
  documents the navigateur passed to the conversation « sans erreur », nothing on screen): a
  delegation runs in a session of its own and the engine's `task` returns its text alone, so the
  files sat on that session's tool parts. The `task` output opens with `<task id="ses_…">`
  (`ChatPart.Tool.delegation`, `delegationOf`); once the call has ended the screen reads that
  session once (`watchDelegations`, `delegationsToRead`, `repository.history`), takes its tools'
  attachments (`delegatedFilesOf`) and grafts them onto the `task` part
  (`MissionChatState.delegatedFiles`, `withDelegatedFiles`), drawn after the fold like any tool's. **Every
  part is signed** (08/11/2026 evening, Raphaël: « pour chaque message, chaque appel d'outil, chaque
  raisonnement, pas seulement pour la dernière réponse »): a drawn turn is several engine steps,
  each run on its own model, so `mergedAssistantRuns` keeps the model of each part's step
  (`ChatTurn.Assistant.partModels`, `modelOf`); a paragraph written between tool calls carries its
  caption under itself, a folded activity carries it on its header when its parts share one author
  and on each tool row and reasoning when they do not (`rememberSignatureWords`, `signatureFor`). Beside the
  context ring, a second small button (`SpendButton`) opens the session's spend
  (`SessionSpendSheet`, `sessionSpend`): calls, tool calls, tokens and dollars per model under its
  role, the sub-agents' sessions folded in (`GET /session/{id}/children`, read with the whole
  transcript when the sheet opens, `loadSpend`), the total at the bottom; a message the engine did
  not price falls back to the tokens at the gateway's table and the sheet says « ≈ estimé ». No
  price ever sits next to a role elsewhere.
- **What the phone keeps to itself** (26/10/2026, the review). An image a message names draws on
  its own from any `https:` host or as a `data:` URL (27/10/2026, Raphaël: « il faut pouvoir
  afficher des images dans les sessions »; the day before only the platform's hosts drew, and a
  search's product photos all showed as links); a cleartext or odd-scheme image becomes a link
  (`insecureImagesAsLinks`, `:core:ui`). Accepted with his rule of openness: a trapped content
  could make the model write an image URL that carries the context out. No SVG decoder. Notifications keep their text off the lock screen (`VISIBILITY_PRIVATE` with a
  public version that only says something waits). An intent's extras name a conversation only by
  a valid engine session id (`isEngineSessionId`). Signing out also revokes the refresh token at
  the portal (`revokeAndForget`, RFC 7009), deletes the opened attachments, the image cache and the
  diagnostic log (`DeviceSession`, `AndroidDeviceSession`). The OAuth mailbox is armed with the
  tour's `state` and ignores a link with another. A copy to the clipboard is marked sensitive. The
  push stream refuses cleartext to a public host and follows no redirection, and so does the
  deposit's upload (`AndroidAttachmentUploader`, S2, 19/11/2026). **Out of sight, the
  phone keeps one connection**, the push stream (26/10/2026 evening, lot 2 of the review): the
  engine's feed closes when the app leaves the foreground (`EngineShellViewModel.pauseAttention`
  at the shell's ON_STOP, `recheck` at ON_START resumes the watch, which re-reads the pending
  questions), and so does the main-thread watchdog (`ForegroundWatchdog`, an activity lifecycle
  counter in `:app`); before, the push service kept the process alive and the phone followed every
  frame of every scheduled run all night. `PushService` starts at sign-in and stops at sign-out
  (`DeviceSession`, `AndroidDeviceSession`), cuts its stream the moment the Settings switch turns
  off, waits for a network instead of retrying blind, posts its notice once, and gives up by
  itself on a signed-out phone. A dictation is closed as a tap on stop when the app leaves
  (ON_PAUSE), and the activity handles its own configuration changes so a rotation keeps the take.
  The persistent journal keeps Info and above. Deliberately not done:
  `FLAG_SECURE` (screen recordings are how Raphaël reports), and encrypting the transcript cache
  (plain gzip under the cache directory, cleared at sign-out).
- **The app's lock** (28/10/2026, Raphaël: « au vu de l'accès que donne l'application Eva, il
  faudrait sécuriser par un mot de passe et optionnellement de la biométrie, comme une application
  bancaire »). A six-digit code, created right after the sign-in (an installed app asks for one at
  its next start), drawn on the app's own keypad (no system keyboard learns it), asked at every
  start and on every return after the delay of Settings → Verrouillage (at once, 1, 5 or 15
  minutes; 1 by default); no switch turns it off. The code is never kept, only a PBKDF2 hash with
  its salt in its own encrypted file (`AppLock`, `AppLockStore`, `:core:data`;
  `AndroidAppLockStore`), the delay measured on the device's uptime. Too simple a code is refused
  (`isTooSimple`: one digit six times, a run up or down). Five wrong codes in a row sign out (the
  count survives a restart; the app stays locked until the sign-out ends, then the portal, its
  password and its second factor are the way back). The fingerprint is optional, offered after the
  code and in Settings: a strong biometric only, through `BiometricPrompt` over a keystore key
  that needs it at each use and that Android voids when a fingerprint is added
  (`Biometrics`, `Biometrics.android.kt`): the code is then asked and the fingerprint turned off.
  `AppLockGate` (`:shared`, `engine/lock/`) stands over the signed-in shell: the app below is
  composed once opened, then kept under the lock (and hidden from accessibility services) so a
  return finds it as it was; a notification's conversation opens once unlocked. `MainActivity` is a
  `FragmentActivity` (the prompt needs one) and keeps conversations out of the recent apps'
  pictures (`setRecentsScreenshotEnabled(false)`, Android 13+; not `FLAG_SECURE`). Signing out
  forgets the lock.
- **LibreChat's leftovers** on a device that ran an earlier build (its Room database, tokens,
  WorkManager job, caches and preferences) are removed once at start by `LegacyLibreChatCleanup`;
  a LibreChat account's global profile is moved under the device keys first.
- **The relay's demand notification** (14/12/2026, Raphaël: « taper le corps ne fait rien ») opens
  the Réseau local screen: its body has a `contentIntent` (`EXTRA_OPEN_RELAY`, no id in the intent,
  the activity is exported); the pending demand stays in `AndroidLocalRelay`, which expires it at
  its own deadline (`PendingDemands`, `demandExpiresAtMs`: published + 120 s, the spec's
  `DEMAND_TTL_S`). Accepting still goes through the WebSocket `hello` with `"demande"`, never a POST.

## Koin graph

`LibreChatApplication` starts `sharedKoinModules` (`commonModule`, `loggingModule`,
`networkModule`, `dataModule`, `authModule`, `sharedAppModule`) plus `engineModule` (`:core:data`
androidMain: the engine, scheduler and portal clients, the portal session, the stores),
`tasksModule`, `attentionModule` and `platformModule` (the build's default addresses, and the share
sheet for the diagnostic log). The shell and the sign-in resolve the engine graph with `getOrNull`.
`KoinGraphVerificationTest` (`:app`) verifies `sharedKoinModules`.

## Architecture Rules

- Feature modules depend on `:core:*` only, never on each other
- Single Activity with Nav 3 (`NavDisplay` + `NavBackStack<NavKey>` + `entryProvider`)
- Unidirectional data flow: UI → ViewModel → Repository → API
- The engine is the source of truth; the app keeps only preferences, the portal's tokens and small
  local records (session kinds, read marks)

## Adding a New Feature Module

1. Create the module directory under `feature/` and add it to `settings.gradle.kts`
2. Apply `librechat.kmp.feature` in its `build.gradle.kts` — this auto-applies Koin, Compose,
   serialization and Nav 3 dependencies, and the `:core:*` modules
3. Create `di/<Feature>Module.kt` with a Koin `module { }` containing `viewModelOf(::YourViewModel)` definitions
4. Add the module to `sharedKoinModules` (`shared/src/commonMain/.../di/SharedKoinModules.kt`), or
   next to `engineModule` in `LibreChatApplication` if it needs the engine graph
5. Use `koinViewModel()` in screen composables to inject ViewModels

## Server Quirks

- The engine exposes each session twice (classic `/session/…` and v2 `/api/…`); missions and chats
  use the classic routes only — see `core/network/CLAUDE.md`.
- The engine's and the scheduler's clients carry the portal's bearer as `Proxy-Authorization`,
  scoped to their own host; the edge presents the engine's own credential.
- Custom SSE parser (`SseLineParser`) over the raw byte stream, not Ktor's SSE plugin.
- Each client's OkHttp dispatcher allows 32 requests in flight per host (`OkHttpWithRoom`,
  `NetworkPlatformModule.android.kt`), not OkHttp's 5: the two event feeds held two places for
  good, and opening a conversation queued its transcript past the screen's 10 s (25/10/2026).
- **Opening a conversation in a second or two** (26/10/2026, Raphaël: the placeholders stayed 30 s
  to a minute and a later tap worked; the engine itself answers a 40-message transcript in 3 to
  25 ms, the time is the phone's). Everything multiplexes on one HTTP/2 connection per host, which
  a sleep or a change of network leaves dead without a word, and OkHttp never evicts a multiplexed
  connection on a timeout: the connections PING every 20 s (`PING_INTERVAL_SECONDS`), a transcript
  read that hangs drops them all before its retry (8 s per try; the 3 s first try and the 10 s
  opening watchdog of v2026.10.47 and .48 are gone, 26/10/2026 evening: the journal showed 2 to
  5 s reads cut as « hung » and the watchdog watched the wrong thing; the opening logs at Info
  what it kept and how long the read took) (`ConnectionReset`, `OkHttpConnections`:
  the calls cancelled, the pool emptied; `repository.dropConnections()`), and so does a change of
  the DEFAULT network (`ConnectivityObserver.networkChanges`: `registerDefaultNetworkCallback`, the first
  callback skipped, a loss and a gain within 1,5 s folded into one by `LibreChatApplication`; the
  v2026.10.43 regression listened to every network, and the mobile one comes and goes every few
  seconds under Wi-Fi: each time the transcript being read was killed, two minutes of placeholders). The
  transcript goes first: the catalogue (models, connectors, level, prices) is read once it has
  landed (`catalogueRequested`). **The conversation screen collects its state with
  `collectAsState`, never with the lifecycle-bound collector** (26/10/2026 evening, Raphaël's
  recording and journal: the transcript had landed 1,4 s after the tap, the placeholders stayed
  11 s, and the screen's first ON_RESUME came only when the app was left and brought back).
  Navigation 3 gives each entry a lifecycle of its own, capped below RESUMED until it counts the
  entry as shown; a `collectAsStateWithLifecycle` on it then keeps the initial state whatever the
  ViewModel loaded. The screen logs at Warn an entry still not RESUMED 2 s after composition
  (`ENTRY_RESUME_GRACE_MS`): the next journal names the state. A reconciliation
  (`reconcileHistory`) never cancels a read in progress: while a session writes, the deltas come
  faster than a slow read lands. The feed is read ONCE per app (`EngineMissionRepository.feed`,
  `shareIn` on the application scope, 5 s of linger): the conversation and the attention watcher
  used to download the engine's whole traffic twice. The drawer tells a session's kind from its
  last two messages (`CLASSIFICATION_TAIL`), not its whole transcript (ten of them, megabytes, read
  while the person tapped). The kit's nginx now gzips the JSON (`hobbitton-proxy.inc`: 361 KB
  of transcript become a few tens), the SSE untouched. **A conversation opened before shows at
  once** (same day, Raphaël: « il ne redemande pas nécessairement le reste »): the tail the
  opening read is kept on the device (`TranscriptCache`, `FileTranscriptCache`: gzip files under
  the app's cache directory, 40 sessions and 12 MB at most, the oldest out first, a tail over 2 MB
  not kept, nothing in memory between openings, cleared at sign-out), seeded before anything is
  asked (`repository.cachedHistory`), and the engine is read again only if the session's
  `time.updated` changed or the session is busy (`historyUnlessUpdatedAt`: one small read of the
  session and the statuses). A pull to refresh or a retry reads the engine whatever was kept;
  a return to the foreground makes that small check only (`resume`, 26/10/2026 evening; before,
  the whole tail again). **Fewer round trips, off the main thread** (same evening, lot 3 of the
  review): the lists' five reads go together on IO and are kept 30 s for « Plus anciennes » and
  the search (`ListSnapshot`, `RECENT_LIST_REUSE_MS`), the unknown sessions' tails are read
  together; the engine's providers are kept ten minutes (`providerCatalogue`: every send asked
  them again to name the model), the scheduler's identity an hour and its ladder ten minutes,
  all forgotten at sign-out; the kept tail takes the clock the check just read instead of reading
  the session again; the deltas of a frame or so go into the state together (`batched`,
  `:core:common`, 80 ms), where each character redrew the conversation; a conversation left and
  the app left in the same instant mark it read once; a markdown image is decoded at 1 600 px a
  side at most and the image cache holds 64 MB.
- **The shell's view models live in its own stores** (28/10/2026, Raphaël: « ça recommence », a
  conversation grey for good; the journal showed one opening written two to five times in half a
  second, then nothing, not even the guard). Navigation 3's decorator (lifecycle-viewmodel-navigation3
  2.11.0-beta01) marks a popped entry's store for disposal and drops it once nothing holds it, even
  after an equal entry was pushed again and took it: « new conversation » tapped twice, a
  conversation reopened as it faded out, and the view model on screen died before its first read,
  `koinViewModel` handing the dead store a new one at each recomposition. `EntryViewModelStores`
  (`:shared`, `rememberEntryViewModelStoreDecorator`) keeps one store per entry while the entry is
  on the back stack or still drawn, and clears it once it is neither, read off the back stack as it
  is then; each push of a conversation is its own entry (`EngineChat.instance`, out of `equals`,
  `entryKey` its content key, `shellContentKey`). `EntryViewModelStoresTest` drives thousands of
  gestures at random paces through `NavDisplay` and finds Navigation 3's decorator killing a drawn
  view model; none with the shell's. The journal writes « closed » when a conversation's view model
  goes, « before its transcript landed » when that is so.
- **The app's own threads** (27/10/2026, Raphaël: a conversation stayed grey for good, and the
  journal had not one line for it, not even the device-cache look that opens every opening). The
  app's blocking work never queues on the shared `Dispatchers.IO` any more: `ioDispatcher` and
  `KoinQualifiers.IO` are `AppThreads.io` (`:core:common`), an elastic pool (`eva-io-N`, a thread
  per task in flight); Ktor's engines run on `AppThreads.net` (`eva-net-N`), where their blocking
  body reads (the feed's, for good) cost a thread and never another request. Every OkHttp socket is
  tracked (`TrackedSockets`): `dropAll` closes them for real, which ends the reads and writes a dead
  link holds, and its caller waits 1,5 s at most. The feed's socket timeout is 150 s (the engine
  beats every ~10 s; infinite, it took the write timeout off the connection every request shared).
  The opening logs « opening » before any hop, bounds the device's copy at 2 s, and its guard
  (`watchOpening`) reads again, connections dropped, when no step has moved for 10 s (twice at
  most), writing the step and `threadReport()` to the journal. In front, `startThreadHealthWatch`
  (`:app`) probes `Dispatchers.IO` every 15 s and reports a pool past 32 threads, with the same
  report: the next journal names what held the threads.
- The feed is global and heavy (a tool's whole output again on every frame that grows it):
  `EngineMissionRepository.events` / `allEvents` read and parse it on the IO dispatcher whoever
  collects (20/10/2026: parsed on the main thread by the attention watcher, a scheduled run's
  tools froze the app). The phone's own traces come out through Settings → Plateforme → « Partager
  le journal de diagnostic » (`DiagnosticLogShare`).
