package com.garfiec.librechat.feature.tasks

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import com.garfiec.librechat.core.model.engine.EngineQuestionInfo
import com.garfiec.librechat.core.model.engine.EngineQuestionOption
import com.garfiec.librechat.core.model.engine.EngineQuestionRequest
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.tasks.util.QuestionDraft
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The question form's links: a URL in the question or in an option's description opens the
 * browser on touch, and a touch elsewhere on the option still picks it (08/12/2026).
 *
 * The recorder stands in for the app's `SafeUriHandler`, which the root installs; the filter itself
 * is not re-implemented here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MissionQuestionFormLinksTest {

    @get:Rule
    val rule = createComposeRule()

    private val opened = mutableListOf<String>()
    private val picks = mutableListOf<Pair<Int, String>>()

    private val recorder = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    @Test
    fun aUrlInTheQuestionOpensTheBrowser() {
        show()
        rule.onNode(hasText("https://pay.truelayer.test/abc", substring = true), useUnmergedTree = true)
            .performFirstLinkClick()
        assertEquals(listOf("https://pay.truelayer.test/abc?x=1"), opened)
        assertEquals(emptyList<Pair<Int, String>>(), picks)
    }

    @Test
    fun aUrlInAnOptionDescriptionOpensTheBrowserWithoutPicking() {
        show()
        rule.onNode(hasText("https://pay.truelayer.test/backup", substring = true), useUnmergedTree = true)
            .performFirstLinkClick()
        assertEquals(listOf("https://pay.truelayer.test/backup"), opened)
        assertEquals(emptyList<Pair<Int, String>>(), picks)
    }

    @Test
    fun aTouchOnAnOptionOutsideItsLinkStillPicksIt() {
        show()
        rule.onNodeWithText("Pas encore", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Payé", useUnmergedTree = true).performClick()
        assertEquals(listOf(0 to "Pas encore", 0 to "Payé"), picks)
        assertEquals(emptyList<String>(), opened)
    }

    private fun show() {
        rule.setContent {
            CompositionLocalProvider(LocalUriHandler provides recorder) {
                LibreChatTheme(darkTheme = false) {
                    MissionQuestionForm(
                        request = REQUEST,
                        draft = QuestionDraft.blank(REQUEST),
                        sending = false,
                        error = null,
                        collapsed = false,
                        onCollapse = {},
                        onExpand = {},
                        onPick = { index, label -> picks += index to label },
                        onType = { _, _ -> },
                        onSend = {},
                        onDismiss = {},
                    )
                }
            }
        }
    }

    private companion object {
        val REQUEST = EngineQuestionRequest(
            id = "q1",
            sessionId = "s",
            questions = listOf(
                EngineQuestionInfo(
                    question = "Payez ici : https://pay.truelayer.test/abc?x=1 puis dites-moi.",
                    header = "Paiement",
                    options = listOf(
                        EngineQuestionOption("Payé", "Lien de secours : https://pay.truelayer.test/backup"),
                        EngineQuestionOption("Pas encore"),
                    ),
                    custom = false,
                ),
            ),
        )
    }
}
