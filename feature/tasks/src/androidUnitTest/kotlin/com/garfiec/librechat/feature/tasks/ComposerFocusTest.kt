package com.garfiec.librechat.feature.tasks

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The composer takes the keyboard when a conversation opens, and only when asked to. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-rFR-w411dp-h891dp-port-420dpi")
class ComposerFocusTest {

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
