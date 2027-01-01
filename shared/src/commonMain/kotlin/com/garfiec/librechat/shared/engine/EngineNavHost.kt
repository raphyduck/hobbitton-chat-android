package com.garfiec.librechat.shared.engine

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.garfiec.librechat.core.common.network.CleartextPolicy
import com.garfiec.librechat.core.data.datastore.ChatFontSize
import com.garfiec.librechat.core.data.datastore.ThemeMode
import com.garfiec.librechat.core.data.engine.EngineChatSummary
import com.garfiec.librechat.core.data.engine.OpenConversation
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.theme.AppLocale
import com.garfiec.librechat.core.ui.util.SafeUriHandler
import com.garfiec.librechat.feature.auth.screen.PortalSignInScreen
import com.garfiec.librechat.feature.tasks.navigation.EngineChat
import com.garfiec.librechat.feature.tasks.navigation.engineChatEntries
import com.garfiec.librechat.feature.tasks.navigation.tasksEntries
import com.garfiec.librechat.feature.tasks.share.PendingShare
import com.garfiec.librechat.feature.tasks.share.ShareTarget
import com.garfiec.librechat.shared.engine.lock.AppLockGate
import com.garfiec.librechat.shared.engine.relais.EngineLocalNetworkScreen
import com.garfiec.librechat.shared.engine.voice.EngineVoiceScreen
import com.garfiec.librechat.shared.resources.Res
import com.garfiec.librechat.shared.resources.engine_chat_delete_failed
import com.garfiec.librechat.shared.resources.engine_chat_delete_failed_ok
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * The app's root since D-077: one engine, two profiles.
 *
 * Signed out, the portal's sign-in ([PortalSignInScreen]); signed in, the chat — an engine session
 * on the `chat` profile — with a drawer of recent conversations (chats and tasks), the Tasks tab
 * and the settings.
 */
@Composable
fun EngineNavHost(
    modifier: Modifier = Modifier,
    appLocaleTag: String? = null,
    /**
     * Asks the platform for the right to post notifications (Android 13+), when the Settings switch
     * is turned on. The activity owns the request; without one the switch still saves.
     */
    onRequestNotificationPermission: () -> Unit = {},
    viewModel: EngineShellViewModel = koinViewModel(),
) {
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    val localRelayAvailable = viewModel.localRelayAvailable
    val chats by viewModel.chats.collectAsStateWithLifecycle()
    val allChats by viewModel.allChats.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val addresses by viewModel.addresses.collectAsStateWithLifecycle()
    val attentionSound by viewModel.attentionSound.collectAsStateWithLifecycle()
    val urgentAlerts by viewModel.urgentAlerts.collectAsStateWithLifecycle()
    val localDictation by viewModel.localDictation.collectAsStateWithLifecycle()
    val chatFontSize by viewModel.chatFontSize.collectAsStateWithLifecycle()
    val defaultChatModel by viewModel.defaultChatModel.collectAsStateWithLifecycle()
    val selectedLanguage by viewModel.selectedLanguage.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val openRequest by viewModel.openRequest.collectAsStateWithLifecycle()
    val relayScreenRequest by viewModel.relayScreenRequest.collectAsStateWithLifecycle()
    val pendingShare by viewModel.pendingShare.collectAsStateWithLifecycle()
    val chatDeletion by viewModel.chatDeletion.collectAsStateWithLifecycle()
    val identity by viewModel.identity.collectAsStateWithLifecycle()

    // Back in the foreground: a renewal refused while away has emptied the token store, and the
    // shell must go back to the sign-in rather than fail every request of the chat.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.recheck() }
    // Out of sight, the engine's feed closes (26/10/2026): the push notifications take over.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.pauseAttention() }

    // The one link gate (review C5): message links and mission notes open http(s) and mailto only.
    val platformUriHandler = LocalUriHandler.current
    val safeUriHandler = remember(platformUriHandler) { SafeUriHandler(platformUriHandler) }

    CompositionLocalProvider(LocalUriHandler provides safeUriHandler) {
        AppLocale(tag = appLocaleTag) {
            Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                when (signedIn) {
                    // Still reading the store: the background only, never a flash of the wrong screen.
                    null -> Unit
                    false -> PortalSignInScreen(onSignedIn = viewModel::onSignedIn)
                    // The app's lock (28/10/2026) over everything signed in.
                    true -> AppLockGate(onSignOut = viewModel::signOut) { unlocked ->
                        val account = DrawerAccount(
                            name = identity?.nom?.takeIf { it.isNotBlank() } ?: identity?.prenom?.takeIf { it.isNotBlank() },
                            host = addresses?.baseUrl?.let(CleartextPolicy::hostOf),
                        )
                        EngineMainLayout(
                            localRelayAvailable = localRelayAvailable,
                            unlocked = unlocked,
                            chats = chats,
                            allChats = allChats,
                            search = search,
                            account = account,
                            settings = EngineSettingsUiState(
                                themeMode = themeMode,
                                addresses = addresses,
                                attentionSound = attentionSound,
                                urgentAlerts = urgentAlerts,
                                localDictation = localDictation,
                                chatFontSize = chatFontSize,
                                account = account,
                                defaultModelId = defaultChatModel,
                                language = AppLanguage.fromTag(selectedLanguage),
                                models = models.models,
                                engineDefault = models.engineDefault,
                            ),
                            openRequest = openRequest,
                            relayScreenRequest = relayScreenRequest,
                            onConsumeRelayScreenRequest = viewModel::consumeRelayScreenRequest,
                            onConsumeOpenRequest = viewModel::consumeOpenRequest,
                            pendingShare = pendingShare,
                            onAimShare = viewModel::aimShare,
                            onDismissShare = viewModel::dismissShare,
                            chatDeletion = chatDeletion,
                            onDeleteChat = viewModel::deleteChat,
                            onDismissDeletionFailure = viewModel::dismissDeletionFailure,
                            onRefreshChats = viewModel::refreshChats,
                            onRefreshAllChats = viewModel::refreshAllChats,
                            onSearch = viewModel::search,
                            onLoadOlder = viewModel::loadOlder,
                            onMarkRead = viewModel::markRead,
                            onThemeMode = viewModel::setThemeMode,
                            onChatFontSize = viewModel::setChatFontSize,
                            onUrgentAlerts = { enabled ->
                                viewModel.setUrgentAlerts(enabled)
                                // The alert needs the same notification permission as the sound (01/01/2027).
                                if (enabled) onRequestNotificationPermission()
                            },
                            onAttentionSound = { enabled ->
                                viewModel.setAttentionSound(enabled)
                                if (enabled) onRequestNotificationPermission()
                            },
                            onLocalDictation = viewModel::setLocalDictation,
                            onDefaultModel = viewModel::setDefaultChatModel,
                            onLanguage = { viewModel.setSelectedLanguage(it.tag) },
                            onLoadModels = viewModel::loadModels,
                            onShareDiagnostics = viewModel::shareDiagnostics,
                            onSignOut = viewModel::signOut,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The signed-in layout: a modal drawer over one back stack, rooted on the chat. The back stack is
 * created here, inside the signed-in branch, so a sign-out drops it and the next sign-in starts on
 * a blank chat rather than on the previous person's conversation.
 */
@Composable
private fun EngineMainLayout(
    localRelayAvailable: Boolean,
    unlocked: Boolean,
    chats: EngineChatsState,
    allChats: EngineChatsState,
    search: EngineChatsState?,
    account: DrawerAccount,
    settings: EngineSettingsUiState,
    openRequest: OpenConversation?,
    relayScreenRequest: Boolean,
    onConsumeRelayScreenRequest: () -> Unit,
    onConsumeOpenRequest: (OpenConversation) -> Unit,
    pendingShare: PendingShare?,
    onAimShare: (ShareTarget) -> Unit,
    onDismissShare: () -> Unit,
    chatDeletion: ChatDeletion?,
    onDeleteChat: (String) -> Unit,
    onDismissDeletionFailure: () -> Unit,
    onRefreshChats: () -> Unit,
    onRefreshAllChats: () -> Unit,
    onSearch: (String) -> Unit,
    onLoadOlder: () -> Unit,
    onMarkRead: (String) -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onChatFontSize: (ChatFontSize) -> Unit,
    onAttentionSound: (Boolean) -> Unit,
    onUrgentAlerts: (Boolean) -> Unit,
    onLocalDictation: (Boolean) -> Unit,
    onDefaultModel: (String?) -> Unit,
    onLanguage: (AppLanguage) -> Unit,
    onLoadModels: () -> Unit,
    onShareDiagnostics: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backStack = rememberNavBackStack(engineShellSavedStateConfig, EngineChat())
    val navigator = remember(backStack) { EngineNavigator(backStack) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val refreshChats by rememberUpdatedState(onRefreshChats)
    val refreshAllChats by rememberUpdatedState(onRefreshAllChats)
    val loadModels by rememberUpdatedState(onLoadModels)

    // The drawer re-reads the chats each time it opens: a chat started on another device, or
    // answered while the drawer was shut, moves to the top.
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) refreshChats()
    }

    // A tapped notification: its conversation as the root, as the drawer would open it.
    val consumeOpenRequest by rememberUpdatedState(onConsumeOpenRequest)
    LaunchedEffect(openRequest) {
        val request = openRequest ?: return@LaunchedEffect
        navigator.openChat(request.sessionId, request.title.orEmpty())
        drawerState.close()
        consumeOpenRequest(request)
    }

    // A tapped relay demand (14/12/2026): the Réseau local screen, which reads the pending demand itself.
    val consumeRelayScreen by rememberUpdatedState(onConsumeRelayScreenRequest)
    LaunchedEffect(relayScreenRequest, localRelayAvailable) {
        if (!relayScreenRequest) return@LaunchedEffect
        consumeRelayScreen()
        if (!localRelayAvailable) return@LaunchedEffect
        navigator.openLocalNetwork()
        drawerState.close()
    }

    val openDrawer: () -> Unit = { scope.launch { drawerState.open() } }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }
    val activeChat = (navigator.currentRoute as? EngineChat)?.sessionId

    // A long press on a title deletes the conversation (09/11/2026). The one on screen leaves the
    // stack first, a blank conversation in its place, so no view model keeps reading a session gone.
    val deleteChat: (EngineChatSummary) -> Unit = { chat ->
        if (activeChat == chat.sessionId) navigator.newChat()
        onDeleteChat(chat.sessionId)
    }
    if (chatDeletion?.failed == true) {
        AlertDialog(
            onDismissRequest = onDismissDeletionFailure,
            text = { Text(stringResource(Res.string.engine_chat_delete_failed)) },
            confirmButton = {
                TextButton(onClick = onDismissDeletionFailure) { Text(stringResource(Res.string.engine_chat_delete_failed_ok)) }
            },
        )
    }

    // What is truly on screen is read (29/11/2026, Raphaël's rule): the conversation at the top,
    // the app in the foreground, unlocked, the drawer shut and no sheet over it. It is marked as it
    // comes into view (after READ_DWELL_MS) and as it goes out of view, never later: a reply that
    // lands while the app is away or the drawer covers it stays unread. Until then it was marked
    // as it was left, which covered everything that had landed out of sight.
    val markRead by rememberUpdatedState(onMarkRead)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val shown = conversationOnScreen(
        activeChat = activeChat,
        resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED),
        unlocked = unlocked,
        drawerShut = drawerState.currentValue == DrawerValue.Closed && drawerState.targetValue == DrawerValue.Closed,
        sheetShown = pendingShare != null && pendingShare.target == null,
    )
    LaunchedEffect(shown) {
        val read = shown ?: return@LaunchedEffect
        delay(READ_DWELL_MS)
        markRead(read)
        try {
            awaitCancellation()
        } finally {
            markRead(read)
        }
    }

    // A session alone on the stack: Nav 3 hands back to the system there, which closed the app.
    // Composed before the drawer, so an open drawer still takes the back first.
    PlatformBackHandler(enabled = navigator.backLeadsToConversations) { navigator.backToConversations() }

    // A share from another app (09/11/2026): where does it go? A new conversation, or one of the
    // recent ones; the pick aims the share, and the conversation's view model takes it as it opens.
    if (pendingShare != null && pendingShare.target == null) {
        LaunchedEffect(Unit) { refreshChats() }
        ShareTargetSheet(
            share = pendingShare,
            chats = chats,
            search = search,
            onSearch = onSearch,
            onNewChat = {
                onAimShare(ShareTarget.NewConversation)
                closeDrawer()
                navigator.newChat(focusComposer = true)
            },
            onChat = { chat ->
                onAimShare(ShareTarget.Conversation(chat.sessionId))
                closeDrawer()
                navigator.openChat(chat.sessionId, chat.title, focusComposer = true)
            },
            onDismiss = onDismissShare,
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            ModalDrawerSheet(drawerState = drawerState) {
                EngineDrawerContent(
                    state = chats,
                    activeSessionId = activeChat,
                    onNewChat = {
                        closeDrawer()
                        navigator.newChat(focusComposer = true)
                    },
                    onOpenChat = { chat ->
                        closeDrawer()
                        navigator.openChat(chat.sessionId, chat.title, focusComposer = true)
                    },
                    onOpenConversations = {
                        closeDrawer()
                        navigator.openConversations()
                    },
                    onOpenTasks = {
                        closeDrawer()
                        navigator.openTasks()
                    },
                    onOpenVoice = {
                        closeDrawer()
                        navigator.openVoice()
                    },
                    onOpenSettings = {
                        closeDrawer()
                        navigator.openSettings()
                    },
                    onRetry = onRefreshChats,
                    account = account,
                    search = search,
                    onSearch = onSearch,
                    onLoadOlder = onLoadOlder,
                    onDeleteChat = deleteChat,
                    open = drawerState.targetValue == DrawerValue.Open,
                )
            }
        },
    ) {
        NavDisplay(
        backStack = backStack,
        onBack = { navigator.goBack() },
        modifier = Modifier.fillMaxSize(),
        // Pushed screens (Programmées, the settings) slide in from the edge over a short fade
        // and slide back out; a predictive back shrinks the leaving screen under the finger.
        // Between two chats the entry's own metadata asks for a cross-fade instead.
        transitionSpec = {
            (slideInHorizontally(tween(PUSH_MS)) { it / PUSH_FRACTION } + fadeIn(tween(PUSH_MS)))
                .togetherWith(fadeOut(tween(PUSH_MS)))
        },
        popTransitionSpec = {
            fadeIn(tween(PUSH_MS))
                .togetherWith(slideOutHorizontally(tween(PUSH_MS)) { it / PUSH_FRACTION } + fadeOut(tween(PUSH_MS)))
        },
        predictivePopTransitionSpec = { _ ->
            fadeIn(tween(PUSH_MS))
                .togetherWith(scaleOut(tween(PUSH_MS), targetScale = PREDICTIVE_SCALE) + fadeOut(tween(PUSH_MS)))
        },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            // The shell's own stores, not Navigation 3's (28/10/2026): see EntryViewModelStores.
            rememberEntryViewModelStoreDecorator(backStack, ::shellContentKey),
        ),
        entryProvider = entryProvider {
            engineChatEntries(
                onOpenDrawer = openDrawer,
                onChatStart = { sessionId, title ->
                    navigator.chatStarted(sessionId, title)
                    refreshChats()
                },
                onNewChat = { navigator.newChat(focusComposer = true) },
                onBack = { navigator.goBack() },
                composerFocusRequested = { navigator.composerFocusRequested },
                onComposerFocusTaken = navigator::composerFocusTaken,
            )
            tasksEntries(
                onBack = { navigator.goBack() },
                onOpenDrawer = openDrawer,
                onOpenMission = { navigator.openMission(it) },
                onOpenConversation = { sessionId, title -> navigator.openChat(sessionId, title, focusComposer = true) },
            )
            entry<EngineAppSettings> {
                // Read on every arrival: the deployment's models may have moved since.
                LaunchedEffect(Unit) { loadModels() }
                EngineSettingsScreen(
                    state = settings,
                    onBack = { navigator.goBack() },
                    onOpenInstructions = { navigator.openInstructions() },
                    onOpenUsage = { navigator.openUsage() },
                    onOpenBudget = { navigator.openBudget() },
                    onOpenLocalNetwork = if (localRelayAvailable) ({ navigator.openLocalNetwork() }) else null,
                    onThemeMode = onThemeMode,
                    onChatFontSize = onChatFontSize,
                    onAttentionSound = onAttentionSound,
                    onUrgentAlerts = onUrgentAlerts,
                    onLocalDictation = onLocalDictation,
                    onDefaultModel = onDefaultModel,
                    onLanguage = onLanguage,
                    onShareDiagnostics = onShareDiagnostics,
                    onSignOut = {
                        // The stack first: its conversations close with their entries — their
                        // view models, their live feeds — before the portal's tokens go.
                        navigator.newChat()
                        onSignOut()
                    },
                )
            }
            entry<EngineConversations> {
                // Read on every arrival: a run that finished while the page was shut moves up.
                LaunchedEffect(Unit) { refreshAllChats() }
                EngineConversationsScreen(
                    state = allChats,
                    onBack = if (navigator.conversationsAtFloor) null else ({ navigator.goBack() }),
                    onOpenDrawer = openDrawer,
                    onOpenChat = { chat -> navigator.openChat(chat.sessionId, chat.title, focusComposer = true) },
                    onRefresh = onRefreshAllChats,
                    onLoadOlder = onLoadOlder,
                    onDeleteChat = deleteChat,
                )
            }
            entry<EngineInstructions> {
                EngineInstructionsScreen(onClose = { navigator.goBack() })
            }
            entry<EngineBudget> {
                EngineBudgetScreen(onClose = { navigator.goBack() })
            }
            entry<EngineVoice> {
                EngineVoiceScreen(onClose = { navigator.goBack() })
            }
            entry<EngineLocalNetwork> {
                EngineLocalNetworkScreen(onClose = { navigator.goBack() })
            }
        },
        )
    }
}

private const val PUSH_MS = 220
private const val PUSH_FRACTION = 8
private const val PREDICTIVE_SCALE = 0.95f
