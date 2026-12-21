package com.garfiec.librechat.shared.engine.relais

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.data.relais.RelayProtocol
import com.garfiec.librechat.shared.resources.Res
import com.garfiec.librechat.shared.resources.engine_relay_allow
import com.garfiec.librechat.shared.resources.engine_relay_close
import com.garfiec.librechat.shared.resources.engine_relay_closed
import com.garfiec.librechat.shared.resources.engine_relay_duration
import com.garfiec.librechat.shared.resources.engine_relay_last_action
import com.garfiec.librechat.shared.resources.engine_relay_open
import com.garfiec.librechat.shared.resources.engine_relay_origin_conversation
import com.garfiec.librechat.shared.resources.engine_relay_origin_mission
import com.garfiec.librechat.shared.resources.engine_relay_pending
import com.garfiec.librechat.shared.resources.engine_relay_refuse
import com.garfiec.librechat.shared.resources.engine_relay_title
import com.garfiec.librechat.shared.resources.engine_relay_trusted
import com.garfiec.librechat.shared.resources.engine_relay_trusted_add
import com.garfiec.librechat.shared.resources.engine_relay_trusted_none
import com.garfiec.librechat.shared.resources.engine_settings_back
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * The phone's local relay (09/12/2026): its state, what it lets through, the networks the person
 * trusts, and the last thing done with it. Opened from Settings, « Réseau local ». The ViewModel
 * is read here; the drawing is in [EngineLocalNetworkContent], which the captures render directly.
 */
@Composable
fun EngineLocalNetworkScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EngineLocalNetworkViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val pending by viewModel.pending.collectAsState()
    val trusted by viewModel.trusted.collectAsState()
    val lastAction by viewModel.lastAction.collectAsState()
    // Les permissions Wi-Fi (localisation, appareils à proximité) passent avant ce qui lit le réseau :
    // un refus n'empêche pas d'ouvrir, le SSID manque seulement dans les réseaux de confiance (A7).
    val wifi = rememberWifiPermissionGate()
    // Le relais ouvert par l'« Accepter » de la notification ne passe pas par les boutons de cet écran :
    // la notification ouvre cet écran, qui demande ici les permissions Wi-Fi. Sans effet si tout est accordé.
    val isOpen = state is LocalRelayState.Open
    LaunchedEffect(isOpen) {
        if (isOpen) wifi.request {}
    }
    EngineLocalNetworkContent(
        state = state,
        pending = pending,
        trusted = trusted,
        lastAction = lastAction,
        canTrustCurrentNetwork = viewModel.canTrustCurrentNetwork,
        onClose = onClose,
        actions = LocalNetworkActions(
            allow = { minutes -> wifi.request { viewModel.allow(minutes) } },
            close = viewModel::close,
            refuse = viewModel::refuse,
            answerPending = { accept ->
                if (accept) wifi.request { viewModel.answerPending(true) } else viewModel.answerPending(false)
            },
            trustCurrentNetwork = { wifi.request { viewModel.addCurrentNetwork() } },
        ),
        modifier = modifier,
    )
}

/** What the person can do on the screen, as plain callbacks: the screen itself holds no state. */
@Stable
data class LocalNetworkActions(
    val allow: (Int) -> Unit,
    val close: () -> Unit,
    val refuse: () -> Unit,
    val answerPending: (Boolean) -> Unit,
    val trustCurrentNetwork: () -> Unit,
)

/** The relay screen drawn from its values alone (no ViewModel): the screen above and the captures use it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineLocalNetworkContent(
    state: LocalRelayState,
    pending: PendingDemand?,
    trusted: Set<String>,
    lastAction: String?,
    canTrustCurrentNetwork: Boolean,
    onClose: () -> Unit,
    actions: LocalNetworkActions,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("relay-screen"),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.engine_relay_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.engine_settings_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            pending?.let { demand ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("relay-pending")) {
                    Text(stringResource(Res.string.engine_relay_pending, demand.motif))
                    Text(
                        stringResource(
                            if (demand.demandeur == "mission") {
                                Res.string.engine_relay_origin_mission
                            } else {
                                Res.string.engine_relay_origin_conversation
                            },
                        ),
                    )
                    Text(stringResource(Res.string.engine_relay_duration, demand.minutes))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { actions.answerPending(true) }) {
                            Text(stringResource(Res.string.engine_relay_allow))
                        }
                        OutlinedButton(onClick = { actions.refuse() }) {
                            Text(stringResource(Res.string.engine_relay_refuse))
                        }
                    }
                }
            }

            when (val s = state) {
                LocalRelayState.Closed -> {
                    Text(stringResource(Res.string.engine_relay_closed), modifier = Modifier.testTag("relay-state"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RelayProtocol.DURATIONS.forEach { minutes ->
                            OutlinedButton(onClick = { actions.allow(minutes) }) { Text("$minutes min") }
                        }
                    }
                }
                is LocalRelayState.Open -> {
                    Text(
                        stringResource(Res.string.engine_relay_open, s.minutesLeft),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("relay-state"),
                    )
                    OutlinedButton(onClick = { actions.close() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(Res.string.engine_relay_close))
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(stringResource(Res.string.engine_relay_trusted), style = MaterialTheme.typography.titleSmall)
            if (trusted.isEmpty()) {
                Text(stringResource(Res.string.engine_relay_trusted_none))
            } else {
                trusted.forEach { entry -> Text(entry.substringAfter(':')) }
            }
            if (canTrustCurrentNetwork) {
                OutlinedButton(onClick = { actions.trustCurrentNetwork() }) {
                    Text(stringResource(Res.string.engine_relay_trusted_add))
                }
            }

            lastAction?.let { line ->
                Spacer(Modifier.height(8.dp))
                Text(stringResource(Res.string.engine_relay_last_action, line), modifier = Modifier.testTag("relay-last"))
            }
        }
    }
}
