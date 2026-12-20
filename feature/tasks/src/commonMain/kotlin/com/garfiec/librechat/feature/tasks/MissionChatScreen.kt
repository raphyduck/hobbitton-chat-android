package com.garfiec.librechat.feature.tasks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.model.engine.EngineSelectableModel
import com.garfiec.librechat.core.model.scheduler.PlatformRoles
import com.garfiec.librechat.core.ui.components.ShimmerText
import com.garfiec.librechat.core.ui.input.ChatInputDefaults
import com.garfiec.librechat.feature.tasks.components.ContextRing
import com.garfiec.librechat.feature.tasks.components.ContextSheet
import com.garfiec.librechat.feature.tasks.components.Explanation
import com.garfiec.librechat.feature.tasks.components.SessionSpendSheet
import com.garfiec.librechat.feature.tasks.components.SpendButton
import com.garfiec.librechat.feature.tasks.components.rememberSignatureWords
import com.garfiec.librechat.feature.tasks.components.signatureText
import com.garfiec.librechat.feature.tasks.resources.Res
import com.garfiec.librechat.feature.tasks.resources.chat_empty
import com.garfiec.librechat.feature.tasks.resources.chat_greeting_evening
import com.garfiec.librechat.feature.tasks.resources.chat_greeting_evening_anonymous
import com.garfiec.librechat.feature.tasks.resources.chat_greeting_morning
import com.garfiec.librechat.feature.tasks.resources.chat_greeting_morning_anonymous
import com.garfiec.librechat.feature.tasks.resources.chat_new
import com.garfiec.librechat.feature.tasks.resources.chat_title
import com.garfiec.librechat.feature.tasks.resources.tasks_chat_back
import com.garfiec.librechat.feature.tasks.resources.tasks_chat_load_earlier
import com.garfiec.librechat.feature.tasks.resources.tasks_chat_scroll_to_end
import com.garfiec.librechat.feature.tasks.resources.tasks_chat_thinking
import com.garfiec.librechat.feature.tasks.resources.tasks_hands_free
import com.garfiec.librechat.feature.tasks.resources.tasks_hands_free_stop
import com.garfiec.librechat.feature.tasks.resources.tasks_open_drawer
import com.garfiec.librechat.feature.tasks.resources.tasks_prompt_calendar
import com.garfiec.librechat.feature.tasks.resources.tasks_prompt_document
import com.garfiec.librechat.feature.tasks.resources.tasks_prompt_emails
import com.garfiec.librechat.feature.tasks.resources.tasks_retry
import com.garfiec.librechat.feature.tasks.util.ChatPart
import com.garfiec.librechat.feature.tasks.util.ChatTurn
import com.garfiec.librechat.feature.tasks.util.MissionChatState
import com.garfiec.librechat.feature.tasks.util.ModelSignature
import com.garfiec.librechat.feature.tasks.util.contextUsage
import com.garfiec.librechat.feature.tasks.util.currentHourOfDay
import com.garfiec.librechat.feature.tasks.util.hint
import com.garfiec.librechat.feature.tasks.util.mergedAssistantRuns
import com.garfiec.librechat.feature.tasks.util.spoken
import com.garfiec.librechat.feature.tasks.util.title
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Whether the composer asks for the keyboard on this composition (20/12/2026, 21/12/2026): once per
 * entry for an arrival that asks for it ([fromList]: the drawer, the Conversations page, a new chat,
 * a share, a mission's link), or on a request raised while the entry was already open ([requested]:
 * a pick of the conversation on screen). Never while hands-free is on.
 */
internal fun composerAutoFocus(fromList: Boolean, alreadyFocused: Boolean, requested: Boolean, handsFree: Boolean): Boolean =
    !handsFree && ((fromList && !alreadyFocused) || requested)

/**
 * One engine session, as a conversation: any session since D-082 (12/10/2026), a chat, a task of
 * an earlier version, a scheduled mission's run. The transcript is replayed on open and the reply
 * streams in token by token; the box at the bottom talks back to the same session.
 *
 * [sessionId] is null for a conversation that does not exist yet: the first send creates it, and
 * [onChatStart] hands the new session to the navigation, which opens it in place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MissionChatScreen(
    sessionId: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "",
    /** Non-null when opened from the drawer: the bar then carries the menu, as a chat does. */
    onOpenDrawer: (() -> Unit)? = null,
    onChatStart: (sessionId: String, title: String) -> Unit = { _, _ -> },
    /** Non-null on a chat already under way: the bar offers a fresh one. */
    onNewChat: (() -> Unit)? = null,
    /** True when the arrival asks for the keyboard (drawer, Conversations, new chat, share, mission link). */
    focusComposerOnEntry: Boolean = false,
    /** The navigator's one-shot request for the keyboard, while this conversation is on screen (21/12/2026). */
    focusRequested: Boolean = false,
    /** Called once the composer has taken the focus for that request. */
    onFocusAck: () -> Unit = {},
    viewModel: MissionChatViewModel = koinViewModel { parametersOf(MissionChatArgs(sessionId)) },
) {
    // Collected whatever the entry's lifecycle says (26/10/2026, Raphaël's recording and the
    // journal: the transcript landed 1,4 s after the tap, the placeholders stayed 11 s, and the
    // screen's first ON_RESUME came only when the app was left and brought back). Navigation 3
    // gives each entry a lifecycle of its own, capped below RESUMED until it counts the entry as
    // shown; a lifecycle-bound collector then keeps the initial state, the placeholders, however
    // much the ViewModel has loaded. The state is a StateFlow: collecting it costs nothing when
    // the screen is not in front.
    val state by viewModel.uiState.collectAsState()

    // What the entry's lifecycle actually did, for the journal: the cap above is Navigation 3's,
    // and the next journal names the state it left the screen in instead of a guess.
    val entryLifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(entryLifecycle) {
        delay(ENTRY_RESUME_GRACE_MS)
        val reached = entryLifecycle.currentState
        if (!reached.isAtLeast(Lifecycle.State.RESUMED)) {
            Logger.w(SCREEN_LOG_TAG) {
                "Conversation ${sessionId ?: "new"}: the entry's lifecycle is still $reached " +
                    "${ENTRY_RESUME_GRACE_MS / 1000} s after it was composed"
            }
        }
    }

    val currentOnChatStart by rememberUpdatedState(onChatStart)
    LaunchedEffect(state.started) {
        state.started?.let { started -> currentOnChatStart(started.sessionId, started.title) }
    }

    // Le cas dominant : le téléphone dort, le flux tombe, la mission continue de parler. Comme le
    // flux classique reprend à « maintenant » et ne rejoue rien, revenir au premier plan est le
    // moment où l'écran est le plus sûrement en retard — et celui où personne ne pense à tirer.
    // La PREMIÈRE reprise est sautée : elle suit l'ouverture, que le ViewModel a déjà servie. Sans
    // ce garde-fou chaque ouverture d'écran paierait deux fois le transcript pour le même résultat.
    var dejaRepris by rememberSaveable { mutableStateOf(false) }
    // The keyboard comes up on the composer for an arrival that asks for it (composerAutoFocus), once
    // per entry: a rotation, a question and its answer, or going back to an open conversation do not
    // bring it up again. Launch and a notification leave it down. A request raised while the entry
    // is open (a pick of the conversation on screen) is spent on the composer's focus; with
    // hands-free on it is spent at once, so the keyboard does not surface when hands-free ends.
    var composerFocused by rememberSaveable { mutableStateOf(false) }
    val currentOnFocusAck by rememberUpdatedState(onFocusAck)
    LaunchedEffect(focusRequested, state.handsFree) {
        if (focusRequested && state.handsFree) currentOnFocusAck()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onVisible()
        if (dejaRepris) viewModel.resume() else dejaRepris = true
    }
    // Hors de vue : une question posée ici sonne alors par une notification, pas par un simple son.
    // Hands-free ends with the screen: no voice, no open mic, once the person is not in front of it.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        viewModel.onHidden()
        viewModel.setHandsFree(false)
    }

    // A short click under the thumb on send and on stop: the two gestures that commit something.
    val haptics = LocalHapticFeedback.current
    val send = remember(viewModel) {
        {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            viewModel.send()
        }
    }
    val stop = remember(viewModel) {
        {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            viewModel.stop()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    // A conversation that has not started yet has nothing to be titled: the
                    // greeting below does the talking, as on Claude's own new chat.
                    if (sessionId != null) {
                        Text(
                            text = title.ifBlank { stringResource(Res.string.chat_title) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    if (onOpenDrawer != null) {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = stringResource(Res.string.tasks_open_drawer),
                            )
                        }
                    } else {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(Res.string.tasks_chat_back),
                            )
                        }
                    }
                },
                actions = {
                    // How full the session's context is (24/10/2026), as in Claude's app.
                    val usage = contextUsage(state.chat.contextTokens, state.effectiveModel, state.prices)
                    if (usage != null) {
                        var showContext by rememberSaveable { mutableStateOf(false) }
                        ContextRing(usage = usage, onClick = { showContext = true })
                        if (showContext) {
                            ContextSheet(
                                usage = usage,
                                modelLabel = state.effectiveModel?.label,
                                onDismiss = { showContext = false },
                            )
                        }
                    }
                    // The session's spend by role and model (08/11/2026, Raphaël), read when the
                    // sheet opens: the whole transcript and the sub-agents' sessions, not before.
                    if (!state.isNew) {
                        var showSpend by rememberSaveable { mutableStateOf(false) }
                        SpendButton(
                            onClick = {
                                showSpend = true
                                viewModel.loadSpend()
                            },
                        )
                        if (showSpend) {
                            SessionSpendSheet(
                                spend = state.spend,
                                loading = state.spendLoading,
                                failed = state.spendFailed,
                                models = state.models,
                                onDismiss = { showSpend = false },
                            )
                        }
                    }
                    // Hands-free (28/10/2026): the phone's dictation sends each sentence and its
                    // voice reads the reply. Needs the phone's own dictation (Settings).
                    if (state.localDictation && state.pendingQuestion == null) {
                        IconButton(onClick = { viewModel.setHandsFree(!state.handsFree) }) {
                            if (state.handsFree) {
                                Icon(
                                    imageVector = Icons.Filled.RecordVoiceOver,
                                    contentDescription = stringResource(Res.string.tasks_hands_free_stop),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.RecordVoiceOver,
                                    contentDescription = stringResource(Res.string.tasks_hands_free),
                                )
                            }
                        }
                    }
                    if (onNewChat != null) {
                        IconButton(onClick = onNewChat) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = stringResource(Res.string.chat_new),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            // The agent is waiting on an answer: the form takes the composer's place until it has one.
            val question = state.pendingQuestion
            if (question != null) {
                // Folded by the person to read the transcript behind; a new question opens unfolded.
                var collapsed by rememberSaveable(question.id) { mutableStateOf(false) }
                MissionQuestionForm(
                    request = question,
                    draft = state.questionDraftFor(question),
                    sending = state.answeringQuestion,
                    error = state.questionError,
                    collapsed = collapsed,
                    onCollapse = { collapsed = true },
                    onExpand = { collapsed = false },
                    onPick = viewModel::pickQuestionOption,
                    onType = viewModel::typeQuestionAnswer,
                    onSend = viewModel::answerQuestion,
                    onDismiss = viewModel::dismissQuestion,
                )
            } else {
                MissionChatInput(
                    state = state,
                    onInput = viewModel::onInputChange,
                    onSend = send,
                    onStop = stop,
                    onDismissError = viewModel::dismissSendError,
                    onToggleConnector = viewModel::toggleConnector,
                    onSelectModel = viewModel::selectModel,
                    onRetryCatalogue = viewModel::retryCatalogue,
                    onAddAttachments = viewModel::addAttachments,
                    onRemoveAttachment = viewModel::removeAttachment,
                    onTranscribeAudio = viewModel::transcribeAudio,
                    onDictate = viewModel::dictated,
                    onDictationError = viewModel::dictationFailed,
                    onAttachAudio = viewModel::attachAudio,
                    onRemoveAudioNote = viewModel::removeAudioNote,
                    onDismissTranscriptionError = viewModel::dismissTranscriptionError,
                    onSendSentence = viewModel::sendSpoken,
                    onSpeechEnd = viewModel::spoken,
                    onHandsFreeOff = { viewModel.setHandsFree(false) },
                    onRecheckPause = viewModel::loadPause,
                    autoFocus = composerAutoFocus(focusComposerOnEntry, composerFocused, focusRequested, state.handsFree),
                    onFocus = {
                        composerFocused = true
                        currentOnFocusAck()
                    },
                )
            }
        },
    ) { padding ->
        MissionChatBody(
            state = state,
            contentPadding = padding,
            onRetryHistory = viewModel::retryHistory,
            onRefresh = viewModel::refresh,
            onPickPrompt = viewModel::onInputChange,
            onAskSavant = viewModel::askSavant,
            onLoadEarlier = viewModel::loadEarlierHistory,
        )
    }
}

/** What the body shows: the four states cross-fade rather than cut, so the first reply does not jump in. */
private enum class BodyKind { LOADING, FAILED, EMPTY, TURNS }

@Composable
private fun MissionChatBody(
    state: MissionChatUiState,
    contentPadding: PaddingValues,
    onRetryHistory: () -> Unit,
    onRefresh: () -> Unit,
    onPickPrompt: (String) -> Unit,
    /** « Redo stronger » (25/10/2026), shown under the last answer when a stronger tier exists. */
    onAskSavant: () -> Unit = {},
    onLoadEarlier: () -> Unit = {},
) {
    // Le geste que Raphaël a cherché le 21/09/2026 avant de contourner par la liste. Il ne masque
    // pas le défaut — le flux reprend toujours à « maintenant », voir MissionChatViewModel.refresh —
    // il rend seulement le rattrapage possible sans quitter l'écran.
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.padding(contentPadding).fillMaxSize(),
    ) {
        val historyFailure = state.historyError
        val kind = when {
            // The transcript is the conversation's past; while it loads, an empty screen would be a
            // lie about a session that has been talking for hours.
            // A message just sent is drawn at once (12/12/2026), before any transcript: the first
            // of a new conversation, on the screen that sends it and on the one that opens it.
            state.shownPending != null -> BodyKind.TURNS
            state.loadingHistory && state.chat.turns.isEmpty() -> BodyKind.LOADING
            historyFailure != null && state.chat.turns.isEmpty() -> BodyKind.FAILED
            state.chat.turns.isEmpty() -> BodyKind.EMPTY
            else -> BodyKind.TURNS
        }
        Crossfade(targetState = kind, animationSpec = tween(BODY_FADE_MS), label = "chat_body") { shown ->
            Box(Modifier.fillMaxSize()) {
                when (shown) {
                    BodyKind.LOADING -> TranscriptSkeleton()

                    BodyKind.FAILED -> Explanation(
                        title = stringResource(historyFailure?.title() ?: Res.string.tasks_retry),
                        hint = historyFailure?.hint()?.let { stringResource(it) },
                        action = stringResource(Res.string.tasks_retry) to onRetryHistory,
                    )

                    BodyKind.EMPTY -> EmptyConversation(
                        greetingName = state.greetingName,
                        // Examples only where a first message is still to be written: a session that
                        // already ran has its own subject, and a generic prompt there would be noise.
                        onPickPrompt = if (state.isNew) onPickPrompt else null,
                        modifier = Modifier.align(Alignment.Center),
                    )

                    BodyKind.TURNS -> MissionTurns(
                        chat = state.chat,
                        fontScale = state.fontScale,
                        historyLoaded = !state.loadingHistory,
                        onAskSavant = onAskSavant.takeIf { state.canAskSavant },
                        onLoadEarlier = onLoadEarlier.takeIf { state.historyTruncated },
                        loadingEarlier = state.loadingEarlier,
                        roles = state.roles,
                        models = state.models,
                        pending = state.shownPending,
                        thinking = state.thinking,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MissionTurns(
    chat: MissionChatState,
    fontScale: Float,
    /** The transcript has landed (or failed to): until then the turns on screen are the feed's only. */
    historyLoaded: Boolean,
    /** Offered under the last answer when the platform has a savant to put the request to (D-086). */
    onAskSavant: (() -> Unit)? = null,
    /** Offered at the top while only the conversation's tail was read (26/10/2026). */
    onLoadEarlier: (() -> Unit)? = null,
    loadingEarlier: Boolean = false,
    /** The platform's roles and the catalogue, for the signature under each answer (08/11/2026). */
    roles: PlatformRoles = PlatformRoles.NONE,
    models: List<EngineSelectableModel> = emptyList(),
    /** The message just sent, drawn after the turns until the engine's own copy lands (12/12/2026). */
    pending: String? = null,
    /** A reply is expected and has not begun: « Réflexion… » on its own line, after everything. */
    thinking: Boolean = false,
) {
    val listState = rememberLazyListState()
    // The sub-agent of a delegation, as its fold names it: the role's word and its model in service.
    // Resolved once, in composition: the fold's header asks for a sub-agent's signature by name
    // while it draws, where no resource can be read.
    // Who wrote each part, as words (08/11/2026): computed once, called on every row.
    val signatureWords = rememberSignatureWords(roles, models)
    val roleWords = PlatformRoles.ORDER.associateWith { role ->
        signatureText(ModelSignature(role = role, modelId = roles.inService(role) ?: role), models)
    }
    // The « earlier messages » row sits before the turns: the list's indices are shifted by it.
    val headerCount = if (onLoadEarlier != null) 1 else 0
    // One drawn turn per run of assistant steps: their tool calls fold into one growing line.
    // A compaction's summary is not drawn: its notice, on the turn before, stands for it.
    val turns = remember(chat.turns) {
        // Nor is a message of synthetic text alone (a guard's note posted while the turn works,
        // 12/12/2026): left in, it would cut the answer it sits in into two drawn turns.
        chat.turns.filterNot { (it is ChatTurn.Assistant && it.summary) || (it is ChatTurn.User && !it.spoken) }
            .mergedAssistantRuns()
    }
    // The rows after the turns: the message on its way, then « Réflexion… ».
    val trailing = (if (pending != null) 1 else 0) + (if (thinking) 1 else 0)
    // The engine is writing a summary right now: the notice says so until its size is known.
    val compacting = chat.streaming && (chat.turns.lastOrNull() as? ChatTurn.Assistant)?.summary == true
    // Open at the very bottom (Raphaël, 23/10/2026): the end of the last message in view. Once,
    // hence the flag, saved across rotation. It replaces the position saved per conversation
    // (31/08 to 22/10/2026), which kept reopening at the wrong place, then the start of the last
    // message (v2026.10.28), which left a long one opening above the bottom.
    //
    // It waits for the history call to end, not for the first turn on screen: on a conversation
    // where the agent was talking, the live feed delivered a turn before the history did.
    var opened by rememberSaveable(turns.isNotEmpty()) { mutableStateOf(false) }
    // Whether the list follows the answer as it grows (19/10/2026). Decided by the reader's own
    // scrolls, never by the content: it is re-read each time a scroll settles, from where the list
    // stands then. A token that grows the answer past the tail does not turn following off.
    val tailSlackPx = with(LocalDensity.current) { TAIL_SLACK.toPx() }
    var following by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(historyLoaded, turns.isNotEmpty()) {
        if (opened || !historyLoaded || turns.isEmpty()) return@LaunchedEffect
        // Again each frame until the layout stands still: the first pass measures the text before
        // the app's fonts have loaded, too short, and the list clamps against an end that then
        // grows away (the last message opened below the screen).
        var sizes: List<Int>? = null
        var frames = 0
        while (frames++ < OPENING_FRAMES) {
            listState.scrollToItem(turns.lastIndex + headerCount)
            val below = listState.distanceToEnd()
            if (below in 1 until Int.MAX_VALUE) listState.scrollBy(below.toFloat())
            withFrameNanos { }
            val measured = listState.layoutInfo.visibleItemsInfo.map { it.size }
            if (measured == sizes) break
            sizes = measured
        }
        following = listState.isNearTail(tailSlackPx)
        opened = true
    }
    LaunchedEffect(listState, opened) {
        if (!opened) return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) following = listState.isNearTail(tailSlackPx)
        }
    }
    // Follow the answer as it grows — but only while the reader is following. An unconditional
    // scroll stole the list from anyone reading back through a streaming mission: every token
    // snapped the screen to the bottom.
    //
    // 19/10/2026 : it follows the END of the answer. It used to scroll to the last item, which
    // puts the item's TOP at the top of the screen: once an answer outgrew the screen, every token
    // threw the reader back up to where it began (« la conversation saute à des endroits plus
    // anciens »). Not during a drag either: the reader's thumb wins.
    //
    // Gated on `opened` too, or the very first emission would scroll before the opening scroll.
    LaunchedEffect(turns.size, tailLength(chat), opened, trailing) {
        if (!opened || !following || listState.isScrollInProgress) return@LaunchedEffect
        listState.scrollToEnd(turns.lastIndex + headerCount + trailing)
    }
    // Scrolled back up to read while the answer keeps coming: one round button brings the tail back.
    // Derived, so it only recomposes the button when the answer actually crosses the threshold.
    val awayFromTail by remember(listState, tailSlackPx) {
        derivedStateOf { !listState.isNearTail(tailSlackPx) }
    }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // The chat's rhythm: 16 dp gutters, 16 dp between messages (its 2 x 8 dp bubble padding).
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (onLoadEarlier != null) {
                item(key = EARLIER_KEY, contentType = EARLIER_KEY) {
                    EarlierMessagesRow(loading = loadingEarlier, onClick = onLoadEarlier)
                }
            }
            items(
                count = turns.size,
                // Keyed by message id: a delta rewrites the last turn on every token, and without a key
                // Compose reuses by position and re-composes every bubble below it.
                key = { index -> turns[index].key },
                contentType = { index -> turns[index]::class },
            ) { index ->
                val turn = turns[index]
                val live = chat.streaming && index == turns.lastIndex
                // Per TURN, not around the LazyColumn. A SelectionContainer only tracks what is
                // composed, and a lazy list recycles: one container around the whole list loses the
                // selection the moment a scroll drops its anchor off screen. The chat scopes its own
                // the same way — one per message. A transcript that could not be selected at all is
                // what shipped until 31/08/2026.
                //
                // `animateItem`: a new message fades and settles into place instead of popping.
                Box(Modifier.animateItem()) {
                    SelectionContainer {
                        when (turn) {
                            is ChatTurn.User -> {
                                val compaction = turn.parts.filterIsInstance<ChatPart.Compaction>().lastOrNull()
                                if (compaction != null) {
                                    CompactionNotice(compaction, compacting = compacting && index == turns.lastIndex)
                                } else {
                                    UserBubble(turn, fontScale)
                                }
                            }
                            is ChatTurn.Assistant -> AssistantTurn(
                                turn,
                                streaming = live,
                                fontScale = fontScale,
                                askSavant = onAskSavant.takeIf { index == turns.lastIndex },
                                signatureFor = { part -> signatureWords(turn.modelOf(part)) },
                                taskSignature = { role -> roleWords[role] },
                            )
                        }
                    }
                }
            }
            if (pending != null) {
                item(key = PENDING_KEY, contentType = PENDING_KEY) {
                    Box(Modifier.animateItem()) {
                        UserBubble(ChatTurn.User(PENDING_KEY, listOf(ChatPart.Text(PENDING_KEY, pending))), fontScale)
                    }
                }
            }
            if (thinking) {
                item(key = THINKING_KEY, contentType = THINKING_KEY) {
                    ShimmerText(
                        text = stringResource(Res.string.tasks_chat_thinking),
                        modifier = Modifier.animateItem().padding(vertical = 4.dp),
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = awayFromTail,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
        ) {
            Surface(
                onClick = {
                    following = true
                    scope.launch { listState.scrollToEnd(turns.lastIndex + headerCount + trailing) }
                },
                shape = CircleShape,
                color = ChatInputDefaults.containerColor,
                border = BorderStroke(1.dp, ChatInputDefaults.borderColor),
                shadowElevation = ChatInputDefaults.shadowElevation,
            ) {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = stringResource(Res.string.tasks_chat_scroll_to_end),
                    modifier = Modifier.padding(8.dp).size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** At the tail, or one item short of it; an undrawn list counts as at the tail. */
/**
 * How far the end of the list is below the bottom of the viewport, in pixels: 0 when it shows,
 * [Int.MAX_VALUE] when the last item is not even on screen. An empty list, or one not drawn yet,
 * reads as 0: there is nothing below.
 */
private fun LazyListState.distanceToEnd(): Int {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return 0
    if (last.index < info.totalItemsCount - 1) return Int.MAX_VALUE
    return (last.offset + last.size - (info.viewportEndOffset - info.afterContentPadding)).coerceAtLeast(0)
}

/** At the end of the list, give or take [slackPx]: where a reader follows the answer from. */
private fun LazyListState.isNearTail(slackPx: Float): Boolean = distanceToEnd() <= slackPx

/**
 * Bring the END of the last item into view: to the last item first if it is off screen, then down
 * by whatever of it still hangs below the viewport.
 */
private suspend fun LazyListState.scrollToEnd(lastIndex: Int) {
    if (lastIndex < 0) return
    if ((layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) < lastIndex) {
        // `scrollToItem` remeasures before it returns: the layout below is the new one, and no
        // frame shows the item's top on the way (26/10/2026: it did, a flash of the start of a
        // long turn on every token).
        scrollToItem(lastIndex)
    }
    val remaining = distanceToEnd()
    if (remaining in 1 until Int.MAX_VALUE) scrollBy(remaining.toFloat())
}

/**
 * The empty conversation. A new chat greets the person by the time of day and, when the portal
 * gave one, by their first name, in the serif: it is the one screen seen on every opening, and the
 * place the app speaks first. Under it, one line and a few example prompts as quiet rows; a tap
 * puts the prompt in the composer — never sends it — so it can be read and edited first.
 */
@Composable
internal fun EmptyConversation(
    greetingName: String?,
    onPickPrompt: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.widthIn(max = EMPTY_MAX_WIDTH).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = greeting(greetingName),
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.chat_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (onPickPrompt != null) {
            Spacer(Modifier.height(28.dp))
            Column(Modifier.fillMaxWidth()) {
                EXAMPLE_PROMPTS.forEachIndexed { index, prompt ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PromptRow(label = stringResource(prompt), onPick = onPickPrompt)
                }
            }
        }
    }
}

/** One example, a row with a chevron: text, not a chip, so the list reads as suggestions and not as buttons. */
@Composable
private fun PromptRow(label: String, onPick: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, PromptRowShape)
            .clickable { onPick(label) }
            .heightIn(min = 44.dp)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** « Bonjour, Raphaël. » before six in the evening, « Bonsoir, Raphaël. » after; without the name when the portal gave none. */
@Composable
private fun greeting(name: String?): String {
    val hour = remember { currentHourOfDay() }
    val evening = hour >= EVENING_HOUR || hour < MORNING_HOUR
    return when {
        name == null && evening -> stringResource(Res.string.chat_greeting_evening_anonymous)
        name == null -> stringResource(Res.string.chat_greeting_morning_anonymous)
        evening -> stringResource(Res.string.chat_greeting_evening, name)
        else -> stringResource(Res.string.chat_greeting_morning, name)
    }
}

/**
 * Stand-in bubbles while the transcript loads: the shape of a conversation, so the screen does not
 * read as empty, and no shimmer — plain blocks on the raised surface colour.
 */
@Composable
private fun TranscriptSkeleton() {
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        repeat(SKELETON_EXCHANGES) {
            Box(
                Modifier
                    .align(Alignment.End)
                    .fillMaxWidth(SKELETON_USER_WIDTH)
                    .height(SKELETON_BUBBLE_HEIGHT)
                    .background(fill, RoundedCornerShape(16.dp)),
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SKELETON_LINE_WIDTHS.forEach { width ->
                    Box(
                        Modifier
                            .fillMaxWidth(width)
                            .height(SKELETON_LINE_HEIGHT)
                            .background(fill, RoundedCornerShape(4.dp)),
                    )
                }
            }
        }
    }
}

private fun tailLength(chat: MissionChatState): Int {
    val last = chat.turns.lastOrNull() ?: return 0
    val parts = when (last) {
        is ChatTurn.User -> last.parts
        is ChatTurn.Assistant -> last.parts
    }
    return parts.sumOf { part ->
        when (part) {
            is ChatPart.Text -> part.text.length
            // Inside its fold, but a fold the reader opened grows with it (26/10/2026).
            is ChatPart.Reasoning -> part.text.length
            else -> 1
        }
    }
}

/** At most this many frames for the opening layout to settle (half a second). */
private const val OPENING_FRAMES = 30

/** How long an entry may take to be RESUMED after composition before the journal says it was not. */
private const val ENTRY_RESUME_GRACE_MS = 2_000L
private const val SCREEN_LOG_TAG = "Conversation"

/** How close to the end still counts as « at the end »: a line or two of text. */
private val TAIL_SLACK = 48.dp

private const val BODY_FADE_MS = 220

/** « Bonsoir » from six in the evening until five in the morning. */
private const val EVENING_HOUR = 18
private const val MORNING_HOUR = 5

private val EXAMPLE_PROMPTS = listOf(
    Res.string.tasks_prompt_emails,
    Res.string.tasks_prompt_calendar,
    Res.string.tasks_prompt_document,
)

private val EMPTY_MAX_WIDTH = 400.dp
private val PromptRowShape = RoundedCornerShape(10.dp)

private const val SKELETON_EXCHANGES = 2
private const val SKELETON_USER_WIDTH = 0.55f
private val SKELETON_LINE_WIDTHS = listOf(0.9f, 0.75f, 0.5f)
private val SKELETON_BUBBLE_HEIGHT = 40.dp
private val SKELETON_LINE_HEIGHT = 14.dp

/** The row above the first turn on screen: the rest of the transcript, read on a tap. */
@Composable
private fun EarlierMessagesRow(loading: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            TextButton(onClick = onClick) { Text(stringResource(Res.string.tasks_chat_load_earlier)) }
        }
    }
}

private const val EARLIER_KEY = "earlier"
private const val PENDING_KEY = "pending"
private const val THINKING_KEY = "thinking"
