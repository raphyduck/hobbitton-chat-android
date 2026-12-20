package com.garfiec.librechat.shared.engine

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.garfiec.librechat.core.data.engine.EngineChatSummary
import com.garfiec.librechat.core.data.engine.EngineSessionKind
import com.garfiec.librechat.core.data.engine.inboxOrder
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The search field keeps the focus only while the drawer is open. Closing the drawer gives it up
 * (so the keyboard goes), and a conversation tapped from the list must not lose its focus to it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-rFR-w411dp-h891dp-port-420dpi")
class DrawerSearchFocusTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun searchLosesFocusWhenConversationOpened() {
        rule.setContent {
            LibreChatTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { Drawer(initiallyOpen = true) }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_search").performClick()
        rule.onNodeWithTag("drawer_search").performTextInput("Devis")
        rule.onNodeWithTag("drawer_search").assertIsFocused()

        rule.onNodeWithText("Devis assurance Matmut").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_search").assertIsNotFocused()
    }

    /**
     * The race: the drawer gives up its search focus as it shuts, and the composer asks for the
     * keyboard in the same moment, once the pick is made. The composer's request must win.
     */
    @Test
    fun composerTakesFocusAfterSearchAndPick() {
        rule.setContent {
            LibreChatTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { DrawerAndStandInComposer() }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_search").performClick()
        rule.onNodeWithTag("drawer_search").performTextInput("Devis")
        rule.onNodeWithTag("drawer_search").assertIsFocused()

        rule.onNodeWithText("Devis assurance Matmut").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("stand_in_composer").assertIsFocused()
        rule.onNodeWithTag("drawer_search").assertIsNotFocused()
    }

    /**
     * A new chat from the drawer asks for the keyboard too (21/12/2026): the search field gives it
     * up as the drawer shuts, and the composer takes it once the new chat is up.
     */
    @Test
    fun composerTakesFocusAfterSearchAndNewChat() {
        rule.setContent {
            LibreChatTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { DrawerAndStandInComposer(onNewChatPicked = true) }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_search").performClick()
        rule.onNodeWithTag("drawer_search").performTextInput("Devis")
        rule.onNodeWithTag("drawer_search").assertIsFocused()

        rule.onNodeWithTag("drawer_new_chat").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("stand_in_composer").assertIsFocused()
        rule.onNodeWithTag("drawer_search").assertIsNotFocused()
    }

    @Test
    fun searchLosesFocusWhenDrawerShutByGesture() {
        var openState: MutableState<Boolean>? = null
        rule.setContent {
            LibreChatTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Drawer(initiallyOpen = true, capture = { openState = it })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_search").performClick()
        rule.onNodeWithTag("drawer_search").assertIsFocused()

        rule.runOnIdle { openState!!.value = false }
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_search").assertIsNotFocused()
    }
}

/** The drawer beside a stand-in for the composer: it asks for focus once, after a pick (or a new chat). */
@Composable
private fun DrawerAndStandInComposer(onNewChatPicked: Boolean = false) {
    val open = remember { mutableStateOf(true) }
    val picked = remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(picked.value) {
        if (picked.value) focus.requestFocus()
    }
    val drawerState = rememberDrawerState(DrawerValue.Open)
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                EngineDrawerContent(
                    state = EngineChatsState(chats = inboxOrder(CHATS)),
                    activeSessionId = null,
                    onNewChat = {
                        if (onNewChatPicked) {
                            open.value = false
                            picked.value = true
                        }
                    },
                    onOpenChat = {
                        open.value = false
                        picked.value = true
                    },
                    onOpenConversations = {},
                    onOpenTasks = {},
                    onOpenSettings = {},
                    onRetry = {},
                    open = open.value,
                )
            }
        },
    ) {
        Surface(Modifier.fillMaxSize()) {
            BasicTextField(
                value = "",
                onValueChange = {},
                modifier = Modifier.focusRequester(focus).testTag("stand_in_composer"),
            )
        }
    }
}

@Composable
private fun Drawer(initiallyOpen: Boolean, capture: ((MutableState<Boolean>) -> Unit)? = null) {
    val open = remember { mutableStateOf(initiallyOpen) }
    capture?.invoke(open)
    val drawerState = rememberDrawerState(if (initiallyOpen) DrawerValue.Open else DrawerValue.Closed)
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                EngineDrawerContent(
                    state = EngineChatsState(chats = inboxOrder(CHATS)),
                    activeSessionId = null,
                    onNewChat = {},
                    onOpenChat = { open.value = false },
                    onOpenConversations = {},
                    onOpenTasks = {},
                    onOpenSettings = {},
                    onRetry = {},
                    open = open.value,
                )
            }
        },
    ) {
        Surface(Modifier.fillMaxSize()) {}
    }
}

private const val NOW = 1_791_700_000_000L
private const val HOUR = 3_600_000L

private val CHATS = listOf(
    EngineChatSummary("c1", "Résumé des e-mails du matin", NOW - 5 * 60_000, running = true),
    EngineChatSummary("c2", "Agenda de la semaine", NOW - 3 * HOUR, running = false, unread = true),
    EngineChatSummary("c3", "Devis assurance Matmut", NOW - 3 * 24 * HOUR, running = false),
    EngineChatSummary("r1", "Point mails matin", NOW - 4 * HOUR, running = false, kind = EngineSessionKind.TASK, scheduled = true),
)
