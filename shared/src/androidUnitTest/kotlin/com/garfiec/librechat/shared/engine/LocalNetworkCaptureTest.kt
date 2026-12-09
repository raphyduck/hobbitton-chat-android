package com.garfiec.librechat.shared.engine

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.shared.engine.relais.EngineLocalNetworkScreen
import com.garfiec.librechat.shared.engine.relais.EngineLocalNetworkViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The local relay's screen, closed and with no Wi-Fi reader (09/12/2026), rendered to
 * `build/captures/` (`-Pcaptures`). The open and the demand states follow the relay's flows and are
 * not captured here: they need the service, which the unit tests do not run.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-rFR-w411dp-h891dp-port-420dpi")
class LocalNetworkCaptureTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun localNetworkClosedLight() = capture("local-network-closed-light", dark = false)

    @Test
    fun localNetworkClosedDark() = capture("local-network-closed-dark", dark = true)

    private fun capture(name: String, dark: Boolean) {
        rule.setContent {
            LibreChatTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    EngineLocalNetworkScreen(
                        onClose = {},
                        viewModel = EngineLocalNetworkViewModel(relay = null, settings = null, currentNetwork = null),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/captures/$name.png")
    }
}
