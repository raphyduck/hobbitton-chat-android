package com.garfiec.librechat.shared.engine

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.shared.engine.relais.EngineLocalNetworkContent
import com.garfiec.librechat.shared.engine.relais.LocalNetworkActions
import com.garfiec.librechat.shared.engine.relais.LocalRelayState
import com.garfiec.librechat.shared.engine.relais.PendingDemand
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The local relay's screen rendered to `build/captures/` (`-Pcaptures`), from its values alone: closed
 * (no trusted network) and open (« Maison », 27 min, last action `wifi_info`), light and dark.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-rFR-w411dp-h891dp-port-420dpi")
class LocalNetworkCaptureTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun localNetworkClosedLight() = capture("local-network-closed-light", dark = false) { Closed() }

    @Test
    fun localNetworkClosedDark() = capture("local-network-closed-dark", dark = true) { Closed() }

    @Test
    fun localNetworkOpenLight() = capture("local-network-open-light", dark = false) { Open() }

    @Test
    fun localNetworkOpenDark() = capture("local-network-open-dark", dark = true) { Open() }

    @Test
    fun localNetworkPendingLight() = capture("local-network-pending-light", dark = false) { Pending() }

    @Test
    fun localNetworkPendingDark() = capture("local-network-pending-dark", dark = true) { Pending() }

    private fun capture(name: String, dark: Boolean, content: @Composable () -> Unit) {
        rule.setContent {
            LibreChatTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) { content() }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/captures/$name.png")
    }
}

private val noActions = LocalNetworkActions(
    allow = {},
    close = {},
    refuse = {},
    answerPending = {},
    trustCurrentNetwork = {},
)

@Composable
private fun Closed() {
    EngineLocalNetworkContent(
        state = LocalRelayState.Closed,
        pending = null,
        trusted = emptySet(),
        lastAction = null,
        canTrustCurrentNetwork = false,
        onClose = {},
        actions = noActions,
    )
}

@Composable
private fun Pending() {
    EngineLocalNetworkContent(
        state = LocalRelayState.Closed,
        pending = PendingDemand(id = "d-42", motif = "vérifier la box", minutes = 30, demandeur = "conversation"),
        trusted = emptySet(),
        lastAction = null,
        canTrustCurrentNetwork = false,
        onClose = {},
        actions = noActions,
    )
}

@Composable
private fun Open() {
    EngineLocalNetworkContent(
        state = LocalRelayState.Open(minutesLeft = 27, trusted = true),
        pending = null,
        trusted = setOf("ssid:Maison"),
        lastAction = "wifi_info",
        canTrustCurrentNetwork = false,
        onClose = {},
        actions = noActions,
    )
}
