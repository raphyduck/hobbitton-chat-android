package com.garfiec.librechat.feature.tasks

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The composer takes the keyboard for an arrival that asks for it (drawer, Conversations page, new
 * chat, share, mission's link: 21/12/2026), once per entry, or on a request raised while open; never
 * with hands-free on. Launch and a notification leave it down. [composerAutoFocus] holds that rule.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-rFR-w411dp-h891dp-port-420dpi")
class ComposerFocusTest {

    @Test
    fun autoFocusForAnArrivalThatAsksNotTakenYet() {
        assertEquals(true, composerAutoFocus(fromList = true, alreadyFocused = false, requested = false, handsFree = false))
    }

    @Test
    fun noAutoFocusForLaunchOrNotification() {
        assertEquals(false, composerAutoFocus(fromList = false, alreadyFocused = false, requested = false, handsFree = false))
    }

    @Test
    fun noAutoFocusOnceTakenForTheEntry() {
        assertEquals(false, composerAutoFocus(fromList = true, alreadyFocused = true, requested = false, handsFree = false))
    }

    @Test
    fun noAutoFocusWithHandsFree() {
        assertEquals(false, composerAutoFocus(fromList = true, alreadyFocused = false, requested = false, handsFree = true))
    }

    @Test
    fun requestedFocusWorksEvenWhenAlreadyFocusedForTheEntry() {
        assertEquals(true, composerAutoFocus(fromList = false, alreadyFocused = true, requested = true, handsFree = false))
    }

    @Test
    fun requestedFocusIsRefusedWithHandsFree() {
        assertEquals(false, composerAutoFocus(fromList = false, alreadyFocused = false, requested = true, handsFree = true))
    }

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun composerTakesFocusWhenAsked() {
        var requested = 0
        rule.setContent {
            LibreChatTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Composer(autoFocus = true, onFocus = { requested++ })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("chat_composer").assertIsFocused()
        check(requested == 1) { "onFocus called $requested times, expected once" }
    }

    @Test
    fun composerStaysUnfocusedWhenNotAsked() {
        rule.setContent {
            LibreChatTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Composer(autoFocus = false, onFocus = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("chat_composer").assertIsNotFocused()
    }
}

@androidx.compose.runtime.Composable
private fun Composer(autoFocus: Boolean, onFocus: () -> Unit) {
    MissionChatInput(
        state = MissionChatUiState(loadingHistory = false),
        onInput = {},
        onSend = {},
        onStop = {},
        onDismissError = {},
        onToggleConnector = {},
        onSelectModel = {},
        onRetryCatalogue = {},
        onAddAttachments = {},
        onRemoveAttachment = {},
        onTranscribeAudio = { _, _, _ -> },
        onDictate = {},
        onDictationError = {},
        onAttachAudio = { _, _, _ -> },
        onRemoveAudioNote = {},
        onDismissTranscriptionError = {},
        onSendSentence = {},
        onSpeechEnd = {},
        onHandsFreeOff = {},
        autoFocus = autoFocus,
        onFocus = onFocus,
    )
}
