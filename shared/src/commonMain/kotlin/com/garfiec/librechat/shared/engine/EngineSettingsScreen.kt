package com.garfiec.librechat.shared.engine

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.data.datastore.ChatFontSize
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.datastore.ThemeMode
import com.garfiec.librechat.core.data.lock.AppLock
import com.garfiec.librechat.core.data.speech.SpeechModel
import com.garfiec.librechat.core.data.speech.SpeechModelFailure
import com.garfiec.librechat.core.data.speech.SpeechModelLibrary
import com.garfiec.librechat.core.data.speech.SpeechModelState
import com.garfiec.librechat.core.data.speech.activeSpeechModel
import com.garfiec.librechat.core.model.engine.EngineSelectableModel
import com.garfiec.librechat.core.network.engine.EngineAccess
import com.garfiec.librechat.core.ui.components.SectionDivider
import com.garfiec.librechat.core.ui.components.SectionGroup
import com.garfiec.librechat.core.ui.components.SectionLabel
import com.garfiec.librechat.shared.engine.lock.AppLockUiState
import com.garfiec.librechat.shared.engine.lock.AppLockViewModel
import com.garfiec.librechat.shared.engine.lock.BiometricOutcome
import com.garfiec.librechat.shared.engine.lock.ChangeCodeDialog
import com.garfiec.librechat.shared.engine.lock.rememberBiometrics
import com.garfiec.librechat.shared.resources.Res
import com.garfiec.librechat.shared.resources.engine_language_english
import com.garfiec.librechat.shared.resources.engine_language_french
import com.garfiec.librechat.shared.resources.engine_language_system
import com.garfiec.librechat.shared.resources.engine_lock_cancel
import com.garfiec.librechat.shared.resources.engine_lock_fingerprint_title
import com.garfiec.librechat.shared.resources.engine_settings_appearance
import com.garfiec.librechat.shared.resources.engine_settings_assistant
import com.garfiec.librechat.shared.resources.engine_settings_attention
import com.garfiec.librechat.shared.resources.engine_settings_attention_hint
import com.garfiec.librechat.shared.resources.engine_settings_back
import com.garfiec.librechat.shared.resources.engine_settings_budget
import com.garfiec.librechat.shared.resources.engine_settings_budget_hint
import com.garfiec.librechat.shared.resources.engine_settings_cancel
import com.garfiec.librechat.shared.resources.engine_settings_default_model
import com.garfiec.librechat.shared.resources.engine_settings_default_model_auto
import com.garfiec.librechat.shared.resources.engine_settings_default_model_hint
import com.garfiec.librechat.shared.resources.engine_settings_default_model_unavailable
import com.garfiec.librechat.shared.resources.engine_settings_diagnostics
import com.garfiec.librechat.shared.resources.engine_settings_diagnostics_hint
import com.garfiec.librechat.shared.resources.engine_settings_dictation
import com.garfiec.librechat.shared.resources.engine_settings_engine
import com.garfiec.librechat.shared.resources.engine_settings_instructions
import com.garfiec.librechat.shared.resources.engine_settings_instructions_hint
import com.garfiec.librechat.shared.resources.engine_settings_language
import com.garfiec.librechat.shared.resources.engine_settings_local_dictation
import com.garfiec.librechat.shared.resources.engine_settings_local_dictation_hint
import com.garfiec.librechat.shared.resources.engine_settings_local_network
import com.garfiec.librechat.shared.resources.engine_settings_local_network_hint
import com.garfiec.librechat.shared.resources.engine_settings_lock
import com.garfiec.librechat.shared.resources.engine_settings_lock_change
import com.garfiec.librechat.shared.resources.engine_settings_lock_change_hint
import com.garfiec.librechat.shared.resources.engine_settings_lock_delay
import com.garfiec.librechat.shared.resources.engine_settings_lock_delay_minutes
import com.garfiec.librechat.shared.resources.engine_settings_lock_delay_now
import com.garfiec.librechat.shared.resources.engine_settings_lock_fingerprint
import com.garfiec.librechat.shared.resources.engine_settings_lock_fingerprint_hint
import com.garfiec.librechat.shared.resources.engine_settings_notifications
import com.garfiec.librechat.shared.resources.engine_settings_platform
import com.garfiec.librechat.shared.resources.engine_settings_platform_hint
import com.garfiec.librechat.shared.resources.engine_settings_portal
import com.garfiec.librechat.shared.resources.engine_settings_scheduler
import com.garfiec.librechat.shared.resources.engine_settings_sign_out
import com.garfiec.librechat.shared.resources.engine_settings_sign_out_confirm
import com.garfiec.librechat.shared.resources.engine_settings_sign_out_hint
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_absent
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_cancel
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_delete
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_download
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_downloading
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_failed_corrupt
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_failed_network
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_failed_storage
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_ready
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_ready_idle
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_retry
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_verifying
import com.garfiec.librechat.shared.resources.engine_settings_speech_model_waiting
import com.garfiec.librechat.shared.resources.engine_settings_text_size
import com.garfiec.librechat.shared.resources.engine_settings_theme
import com.garfiec.librechat.shared.resources.engine_settings_title
import com.garfiec.librechat.shared.resources.engine_settings_urgent
import com.garfiec.librechat.shared.resources.engine_settings_urgent_battery
import com.garfiec.librechat.shared.resources.engine_settings_urgent_channel
import com.garfiec.librechat.shared.resources.engine_settings_urgent_dnd
import com.garfiec.librechat.shared.resources.engine_settings_urgent_hint
import com.garfiec.librechat.shared.resources.engine_settings_urgent_notifications
import com.garfiec.librechat.shared.resources.engine_settings_urgent_ready
import com.garfiec.librechat.shared.resources.engine_settings_urgent_test
import com.garfiec.librechat.shared.resources.engine_settings_urgent_volume_zero
import com.garfiec.librechat.shared.resources.engine_settings_usage
import com.garfiec.librechat.shared.resources.engine_text_size_large
import com.garfiec.librechat.shared.resources.engine_text_size_medium
import com.garfiec.librechat.shared.resources.engine_text_size_small
import com.garfiec.librechat.shared.resources.engine_theme_dark
import com.garfiec.librechat.shared.resources.engine_theme_light
import com.garfiec.librechat.shared.resources.engine_theme_system
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.mp.KoinPlatform

/**
 * The urgent alerts' status under their switch (01/01/2027): one line per problem that stops an
 * urgent alert from ringing, each with a link to the system screen that fixes it; « Prêt » when none.
 * Read again when the screen comes back to the front (the person may have raised the alarm volume in
 * the meantime) and after « Tester ». Without the platform's [UrgentAlertState] (no Android), nothing
 * is shown: no false warning.
 */
@Composable
private fun UrgentAlertStatus(enabled: Boolean) {
    val state = remember { runCatching { KoinPlatform.getKoinOrNull()?.getOrNull<UrgentAlertState>() }.getOrNull() }
        ?: return
    var problems by remember { mutableStateOf(emptyList<UrgentAlertProblem>()) }
    fun reread() { problems = state.problems() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reread() }
    LaunchedEffect(enabled) { reread() }
    if (!enabled) return
    Column {
        if (problems.isEmpty()) {
            Text(
                text = stringResource(Res.string.engine_settings_urgent_ready),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp).testTag("settings_urgent_ready"),
            )
        }
        problems.forEach { problem ->
            TextButton(
                onClick = { state.openSettings(problem) },
                modifier = Modifier.padding(horizontal = 8.dp).testTag("settings_urgent_problem_${problem.name}"),
            ) {
                Text(
                    text = stringResource(problemText(problem)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        TextButton(
            onClick = { state.testRing(); reread() },
            modifier = Modifier.padding(horizontal = 8.dp).testTag("settings_urgent_test"),
        ) { Text(stringResource(Res.string.engine_settings_urgent_test)) }
    }
}

/** The line that says what stops an urgent alert from ringing (01/01/2027). */
private fun problemText(problem: UrgentAlertProblem): StringResource = when (problem) {
    UrgentAlertProblem.NOTIFICATIONS -> Res.string.engine_settings_urgent_notifications
    UrgentAlertProblem.CHANNEL -> Res.string.engine_settings_urgent_channel
    UrgentAlertProblem.VOLUME -> Res.string.engine_settings_urgent_volume_zero
    UrgentAlertProblem.DND -> Res.string.engine_settings_urgent_dnd
    UrgentAlertProblem.BATTERY -> Res.string.engine_settings_urgent_battery
}

/** What the settings screen shows. */
data class EngineSettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val addresses: EngineAccess? = null,
    /** A question or a finished reply rings and notifies (03/10/2026). */
    val attentionSound: Boolean = true,
    /** Urgent alerts ring as an alarm, separate from the ordinary sound (01/01/2027). */
    val urgentAlerts: Boolean = true,
    /** The mic heard by the phone itself rather than the scheduler (19/10/2026). */
    val localDictation: Boolean = false,
    /** The conversation's text size (lot 4, 10/10/2026). */
    val chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    /** Who is signed in, and where: the drawer's foot, at the head of the settings. */
    val account: DrawerAccount = DrawerAccount(),
    /** The model a new conversation starts on, by id; null follows the engine's (19/10/2026). */
    val defaultModelId: String? = null,
    /** What the default can be set to: the conversations' models, empty until read. */
    val models: List<EngineSelectableModel> = emptyList(),
    /** The engine's own default, named on the « the server's » choice. */
    val engineDefault: EngineSelectableModel? = null,
    /** The app's language (19/10/2026). */
    val language: AppLanguage = AppLanguage.SYSTEM,
) {
    /** What the row says is set: the model's name, its raw id when the list does not name it. */
    val defaultModelLabel: String?
        get() = defaultModelId?.let { id -> models.firstOrNull { it.modelId == id }?.label ?: id }
}

/**
 * The engine shell's settings (D-077), laid out as Claude's since lot 4 (10/10/2026): the account
 * at the head, then groups of rows on raised cards — appearance (theme and text size, each a
 * segmented control), notifications, the assistant's instructions, its default model
 * (19/10/2026), usage and spending ceilings (12/10/2026), the platform's
 * addresses (read only: changing one is signing out and in again) — and signing out alone at the
 * foot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EngineSettingsScreen(
    state: EngineSettingsUiState,
    onBack: () -> Unit,
    onOpenInstructions: () -> Unit,
    onOpenUsage: () -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    onAttentionSound: (Boolean) -> Unit = {},
    onUrgentAlerts: (Boolean) -> Unit = {},
    onLocalDictation: (Boolean) -> Unit = {},
    onChatFontSize: (ChatFontSize) -> Unit = {},
    onOpenBudget: () -> Unit = {},
    /** The relay's row (09/12/2026): null on a build without the relay, the row is then hidden. */
    onOpenLocalNetwork: (() -> Unit)? = null,
    onDefaultModel: (String?) -> Unit = {},
    onLanguage: (AppLanguage) -> Unit = {},
    onShareDiagnostics: () -> Unit = {},
    /** The lock's section (28/10/2026); the screen captures pass its stateless content. */
    lockSection: @Composable () -> Unit = { LockSection() },
    /** The dictation models' rows (11/11/2026); the screen captures leave them out. */
    speechModelSection: @Composable () -> Unit = { SpeechModelSection() },
) {
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    var pickModel by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.engine_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(Res.string.engine_settings_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        SettingsBody(
            state = state,
            padding = padding,
            onOpenInstructions = onOpenInstructions,
            onOpenUsage = onOpenUsage,
            onOpenBudget = onOpenBudget,
            onOpenLocalNetwork = onOpenLocalNetwork,
            onThemeMode = onThemeMode,
            onChatFontSize = onChatFontSize,
            onAttentionSound = onAttentionSound,
            onUrgentAlerts = onUrgentAlerts,
            onLocalDictation = onLocalDictation,
            onLanguage = onLanguage,
            onPickModel = { pickModel = true },
            onShareDiagnostics = onShareDiagnostics,
            onSignOut = { confirmSignOut = true },
            lockSection = lockSection,
            speechModelSection = speechModelSection,
        )
        if (pickModel) {
            DefaultModelDialog(
                state = state,
                onPick = { modelId ->
                    pickModel = false
                    onDefaultModel(modelId)
                },
                onDismiss = { pickModel = false },
            )
        }
        if (confirmSignOut) {
            SignOutDialog(
                onConfirm = {
                    confirmSignOut = false
                    onSignOut()
                },
                onDismiss = { confirmSignOut = false },
            )
        }
    }
}

/**
 * The default model, « Piloté » first (the platform's pilot in service, D-086), then the
 * conversations' models for who wants one model for every new conversation. Picking closes the
 * dialog.
 */
@Composable
private fun DefaultModelDialog(
    state: EngineSettingsUiState,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.engine_settings_default_model)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Res.string.engine_settings_default_model_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                // « Piloté » (D-086, 08/11/2026 ; « Auto » from 25/10): the platform's pilot in
                // service, the éclaireur since 10/11/2026, who consults the penseur. The default of
                // a device that chose nothing (null) reads the same; the engine's own default is
                // the pilot too.
                ModelOption(
                    label = stringResource(Res.string.engine_settings_default_model_auto),
                    selected = state.defaultModelId == null || state.defaultModelId == EngineSelectableModel.AUTO_MODEL_ID,
                    onClick = { onPick(EngineSelectableModel.AUTO_MODEL_ID) },
                )
                state.models.forEach { model ->
                    ModelOption(
                        label = model.label,
                        selected = model.modelId == state.defaultModelId,
                        onClick = { onPick(model.modelId) },
                    )
                }
                if (state.models.isEmpty()) {
                    Text(
                        stringResource(Res.string.engine_settings_default_model_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.engine_settings_cancel)) }
        },
    )
}

@Composable
private fun ModelOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Signing out forgets the portal session: asked once, never on a stray tap. */
@Composable
private fun SignOutDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.engine_settings_sign_out)) },
        text = { Text(stringResource(Res.string.engine_settings_sign_out_hint)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("settings_sign_out_confirm")) {
                Text(stringResource(Res.string.engine_settings_sign_out_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.engine_settings_cancel)) }
        },
    )
}

@Composable
private fun SettingsBody(
    state: EngineSettingsUiState,
    padding: PaddingValues,
    onOpenInstructions: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenBudget: () -> Unit,
    onOpenLocalNetwork: (() -> Unit)?,
    onThemeMode: (ThemeMode) -> Unit,
    onChatFontSize: (ChatFontSize) -> Unit,
    onAttentionSound: (Boolean) -> Unit,
    onUrgentAlerts: (Boolean) -> Unit,
    onLocalDictation: (Boolean) -> Unit,
    onLanguage: (AppLanguage) -> Unit,
    onPickModel: () -> Unit,
    onShareDiagnostics: () -> Unit,
    onSignOut: () -> Unit,
    lockSection: @Composable () -> Unit,
    speechModelSection: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        if (state.account.name != null || state.account.host != null) {
            AccountHeader(state.account)
        }
        Spacer(Modifier.height(8.dp))

        SectionLabel(stringResource(Res.string.engine_settings_appearance))
        SectionGroup {
            ChoiceRow(
                label = stringResource(Res.string.engine_settings_theme),
                options = ThemeMode.entries,
                selected = state.themeMode,
                optionLabel = { stringResource(it.label()) },
                onPick = onThemeMode,
            )
            SectionDivider()
            ChoiceRow(
                label = stringResource(Res.string.engine_settings_text_size),
                options = ChatFontSize.entries,
                selected = state.chatFontSize,
                optionLabel = { stringResource(it.label()) },
                onPick = onChatFontSize,
            )
            SectionDivider()
            ChoiceRow(
                label = stringResource(Res.string.engine_settings_language),
                options = AppLanguage.entries,
                selected = state.language,
                optionLabel = { stringResource(it.label()) },
                onPick = onLanguage,
            )
        }
        Spacer(Modifier.height(GROUP_GAP))

        SectionLabel(stringResource(Res.string.engine_settings_notifications))
        SectionGroup {
            ToggleRow(
                icon = Icons.Outlined.NotificationsActive,
                headline = stringResource(Res.string.engine_settings_attention),
                supporting = stringResource(Res.string.engine_settings_attention_hint),
                checked = state.attentionSound,
                onCheckedChange = onAttentionSound,
                modifier = Modifier.testTag("settings_attention_sound"),
            )
            ToggleRow(
                icon = Icons.Outlined.NotificationsActive,
                headline = stringResource(Res.string.engine_settings_urgent),
                supporting = stringResource(Res.string.engine_settings_urgent_hint),
                checked = state.urgentAlerts,
                onCheckedChange = onUrgentAlerts,
                modifier = Modifier.testTag("settings_urgent_alerts"),
            )
            UrgentAlertStatus(state.urgentAlerts)
        }
        Spacer(Modifier.height(GROUP_GAP))

        lockSection()
        Spacer(Modifier.height(GROUP_GAP))

        SectionLabel(stringResource(Res.string.engine_settings_dictation))
        SectionGroup {
            ToggleRow(
                icon = Icons.Outlined.Mic,
                headline = stringResource(Res.string.engine_settings_local_dictation),
                supporting = stringResource(Res.string.engine_settings_local_dictation_hint),
                checked = state.localDictation,
                onCheckedChange = onLocalDictation,
                modifier = Modifier.testTag("settings_local_dictation"),
            )
            speechModelSection()
        }
        Spacer(Modifier.height(GROUP_GAP))

        SectionLabel(stringResource(Res.string.engine_settings_assistant))
        SectionGroup {
            NavigationRow(
                icon = Icons.Outlined.Description,
                headline = stringResource(Res.string.engine_settings_instructions),
                supporting = stringResource(Res.string.engine_settings_instructions_hint),
                onClick = onOpenInstructions,
                modifier = Modifier.testTag("settings_instructions"),
            )
            SectionDivider()
            NavigationRow(
                icon = Icons.Outlined.AutoAwesome,
                headline = stringResource(Res.string.engine_settings_default_model),
                supporting = when (state.defaultModelId) {
                    null, EngineSelectableModel.AUTO_MODEL_ID -> stringResource(Res.string.engine_settings_default_model_auto)
                    else -> state.defaultModelLabel
                },
                onClick = onPickModel,
                modifier = Modifier.testTag("settings_default_model"),
            )
            SectionDivider()
            NavigationRow(
                icon = Icons.Outlined.QueryStats,
                headline = stringResource(Res.string.engine_settings_usage),
                supporting = null,
                onClick = onOpenUsage,
            )
            SectionDivider()
            NavigationRow(
                icon = Icons.Outlined.Savings,
                headline = stringResource(Res.string.engine_settings_budget),
                supporting = stringResource(Res.string.engine_settings_budget_hint),
                onClick = onOpenBudget,
                modifier = Modifier.testTag("settings_budget"),
            )
            onOpenLocalNetwork?.let { open ->
                SectionDivider()
                NavigationRow(
                    icon = Icons.Outlined.Wifi,
                    headline = stringResource(Res.string.engine_settings_local_network),
                    supporting = stringResource(Res.string.engine_settings_local_network_hint),
                    onClick = open,
                    modifier = Modifier.testTag("settings_local_network"),
                )
            }
        }
        Spacer(Modifier.height(GROUP_GAP))

        SectionLabel(stringResource(Res.string.engine_settings_platform))
        SectionGroup {
            ValueRow(stringResource(Res.string.engine_settings_engine), state.addresses?.baseUrl)
            SectionDivider()
            ValueRow(stringResource(Res.string.engine_settings_scheduler), state.addresses?.schedulerUrl)
            SectionDivider()
            ValueRow(stringResource(Res.string.engine_settings_portal), state.addresses?.issuerUrl)
            SectionDivider()
            // The app's own traces (the feed, the watchdog's stalls, the crashes), the one way to
            // read them off a phone when it freezes (20/10/2026).
            NavigationRow(
                icon = Icons.Outlined.BugReport,
                headline = stringResource(Res.string.engine_settings_diagnostics),
                supporting = stringResource(Res.string.engine_settings_diagnostics_hint),
                onClick = onShareDiagnostics,
                modifier = Modifier.testTag("settings_diagnostics"),
            )
        }
        Text(
            text = stringResource(Res.string.engine_settings_platform_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Spacer(Modifier.height(GROUP_GAP))

        SectionGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSignOut, role = Role.Button)
                    .heightIn(min = ROW_HEIGHT)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("settings_sign_out"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Logout,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
                Text(
                    stringResource(Res.string.engine_settings_sign_out),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** The person, as the drawer's foot shows them: the initial in a round mark, the name in the serif, the host under it. */
@Composable
private fun AccountHeader(account: DrawerAccount) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            // The drawer's foot draws the same mark: one person, one look.
            modifier = Modifier.size(56.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                account.initial,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Column {
            Text(
                account.name ?: account.host.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (account.name != null && account.host != null) {
                Text(
                    account.host,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The dictation models the phone runs itself (11/11/2026, Raphaël: « On va tout faire sur le
 * téléphone »): each downloaded once over Wi-Fi, then the phone's dictation goes through the one
 * chosen here (one model since 15/12/2026; a tap on an installed one makes it the choice). Absent from a phone that cannot run them, and
 * wherever the engine's graph is not started.
 *
 * The states are collected for as long as the page is composed, not through this entry's
 * lifecycle: Navigation 3 can hold an entry below the state a lifecycle-bound collector waits
 * for, and the rows would keep the « absent » a store is born with.
 */
@Composable
private fun SpeechModelSection() {
    val library = remember { runCatching { KoinPlatform.getKoinOrNull()?.getOrNull<SpeechModelLibrary>() }.getOrNull() }
    if (library == null || !library.supported) return
    val chosen by library.chosen.collectAsState()
    val states = library.stores.map { it.state.collectAsState().value }
    val active = activeSpeechModel(chosen, states)?.model?.id
    library.stores.forEachIndexed { index, store ->
        SectionDivider()
        SpeechModelRow(
            model = store.model,
            state = states[index],
            active = store.model.id == active,
            onChoose = { library.choose(store.model.id) },
            onDownload = {
                library.choose(store.model.id)
                store.download()
            },
            onCancel = store::cancel,
            onDelete = store::delete,
        )
    }
}

/**
 * A model's row: what it is, where its download stands, and the one action that fits. Installed,
 * it carries a radio button: the dictation goes through the [active] one.
 */
@Composable
internal fun SpeechModelRow(
    model: SpeechModel,
    state: SpeechModelState,
    active: Boolean,
    onChoose: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val total = megabytes(model.totalBytes)
    val supporting = when (state) {
        SpeechModelState.Absent -> stringResource(Res.string.engine_settings_speech_model_absent, total)
        is SpeechModelState.Downloading -> stringResource(
            if (state.waitingForWifi) {
                Res.string.engine_settings_speech_model_waiting
            } else {
                Res.string.engine_settings_speech_model_downloading
            },
            megabytes(state.done),
            megabytes(state.total),
        )
        SpeechModelState.Verifying -> stringResource(Res.string.engine_settings_speech_model_verifying)
        is SpeechModelState.Ready -> stringResource(
            if (active) Res.string.engine_settings_speech_model_ready else Res.string.engine_settings_speech_model_ready_idle,
            total,
        )
        is SpeechModelState.Failed -> when (state.failure) {
            SpeechModelFailure.NETWORK -> stringResource(Res.string.engine_settings_speech_model_failed_network)
            SpeechModelFailure.STORAGE -> stringResource(Res.string.engine_settings_speech_model_failed_storage, total)
            SpeechModelFailure.CORRUPT -> stringResource(Res.string.engine_settings_speech_model_failed_corrupt)
        }
    }
    val installed = state is SpeechModelState.Ready
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)
            .testTag("settings_speech_model_${model.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = if (installed) {
                Modifier.fillMaxWidth().selectable(selected = active, onClick = onChoose, role = Role.RadioButton)
            } else {
                Modifier.fillMaxWidth()
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (installed) {
                RadioButton(selected = active, onClick = null)
            } else {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RowText(model.name, supporting, Modifier.weight(1f))
        }
        if (state is SpeechModelState.Downloading) {
            LinearProgressIndicator(
                progress = { state.fraction },
                modifier = Modifier.fillMaxWidth().padding(start = 40.dp, end = 8.dp),
            )
        }
        val action = when (state) {
            SpeechModelState.Absent -> Res.string.engine_settings_speech_model_download to onDownload
            is SpeechModelState.Downloading -> Res.string.engine_settings_speech_model_cancel to onCancel
            SpeechModelState.Verifying -> null
            is SpeechModelState.Ready -> Res.string.engine_settings_speech_model_delete to onDelete
            is SpeechModelState.Failed -> Res.string.engine_settings_speech_model_retry to onDownload
        }
        if (action != null) {
            TextButton(onClick = action.second, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(action.first))
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Bytes as whole megabytes, as the download's sizes are read. */
private fun megabytes(bytes: Long): Int = (bytes / 1_000_000L).toInt()

@Composable
private fun LockSection(viewModel: AppLockViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsState()
    val biometrics = rememberBiometrics()
    var changing by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.engine_lock_fingerprint_title)
    val cancel = stringResource(Res.string.engine_lock_cancel)

    LockSectionContent(
        state = state,
        fingerprintAvailable = biometrics?.available == true,
        onChangeCode = { changing = true },
        onFingerprint = { on ->
            if (biometrics == null) return@LockSectionContent
            if (!on) {
                biometrics.forget()
                viewModel.setBiometrics(false)
            } else if (biometrics.enroll()) {
                // Turned on only once the finger was read: the key needs it to exist at all.
                biometrics.authenticate(title, cancel) { outcome ->
                    val confirmed = outcome == BiometricOutcome.SUCCESS
                    if (!confirmed) biometrics.forget()
                    viewModel.setBiometrics(confirmed)
                }
            }
        },
        onDelay = viewModel::setDelay,
    )
    if (changing) {
        ChangeCodeDialog(
            onCheck = viewModel::check,
            onChange = viewModel::changeCode,
            onDismiss = { changing = false },
        )
    }
}

/**
 * The lock (28/10/2026): change the code, the fingerprint, how long the app may stay in the
 * background before it asks again. There is no switch to turn it off: Eva reaches the mail, the
 * bank and the servers.
 */
@Composable
internal fun LockSectionContent(
    state: AppLockUiState,
    fingerprintAvailable: Boolean,
    onChangeCode: () -> Unit,
    onFingerprint: (Boolean) -> Unit,
    onDelay: (Long) -> Unit,
) {
    SectionLabel(stringResource(Res.string.engine_settings_lock))
    SectionGroup {
        NavigationRow(
            icon = Icons.Outlined.Lock,
            headline = stringResource(Res.string.engine_settings_lock_change),
            supporting = stringResource(Res.string.engine_settings_lock_change_hint),
            onClick = onChangeCode,
            modifier = Modifier.testTag("settings_lock_change"),
        )
        if (fingerprintAvailable) {
            SectionDivider()
            ToggleRow(
                icon = Icons.Outlined.Fingerprint,
                headline = stringResource(Res.string.engine_settings_lock_fingerprint),
                supporting = stringResource(Res.string.engine_settings_lock_fingerprint_hint),
                checked = state.biometrics,
                onCheckedChange = onFingerprint,
                modifier = Modifier.testTag("settings_lock_fingerprint"),
            )
        }
        SectionDivider()
        ChoiceRow(
            label = stringResource(Res.string.engine_settings_lock_delay),
            options = AppLock.DELAYS_MILLIS,
            selected = state.delayMillis,
            optionLabel = { lockDelayLabel(it) },
            onPick = onDelay,
        )
    }
}

@Composable
private fun lockDelayLabel(millis: Long): String = when (millis) {
    0L -> stringResource(Res.string.engine_settings_lock_delay_now)
    else -> stringResource(Res.string.engine_settings_lock_delay_minutes, millis / 60_000L)
}

/** A setting with a few values, picked on a segmented control under its name. */
@Composable
private fun <T> ChoiceRow(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: @Composable (T) -> String,
    onPick: (T) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(10.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { onPick(option) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    icon = {},
                    label = { Text(optionLabel(option), maxLines = 1, softWrap = false) },
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    icon: ImageVector,
    headline: String,
    supporting: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, onValueChange = onCheckedChange, role = Role.Switch)
            .heightIn(min = ROW_HEIGHT)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        RowText(headline, supporting, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun NavigationRow(
    icon: ImageVector,
    headline: String,
    supporting: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, role = Role.Button)
            .heightIn(min = ROW_HEIGHT)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        RowText(headline, supporting, Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RowText(headline: String, supporting: String?, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(headline, style = MaterialTheme.typography.bodyLarge)
        if (supporting != null) {
            Text(
                supporting,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A label on the left, what it is set to on the right, quiet. */
@Composable
private fun ValueRow(label: String, value: String?) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(
            value?.takeIf { it.isNotBlank() } ?: UNSET,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun ThemeMode.label(): StringResource = when (this) {
    ThemeMode.SYSTEM -> Res.string.engine_theme_system
    ThemeMode.LIGHT -> Res.string.engine_theme_light
    ThemeMode.DARK -> Res.string.engine_theme_dark
}

/**
 * The app's language (19/10/2026). The two the app is written in; « Système » follows the phone.
 * Each is named in its own language, as a language picker does.
 */
enum class AppLanguage(val tag: String) {
    SYSTEM(SettingsDataStore.DEFAULT_LANGUAGE),
    FRENCH("fr"),
    ENGLISH("en"),
    ;

    companion object {
        fun fromTag(tag: String): AppLanguage = entries.firstOrNull { it.tag == tag } ?: SYSTEM
    }
}

private fun AppLanguage.label(): StringResource = when (this) {
    AppLanguage.SYSTEM -> Res.string.engine_language_system
    AppLanguage.FRENCH -> Res.string.engine_language_french
    AppLanguage.ENGLISH -> Res.string.engine_language_english
}

private fun ChatFontSize.label(): StringResource = when (this) {
    ChatFontSize.SMALL -> Res.string.engine_text_size_small
    ChatFontSize.MEDIUM -> Res.string.engine_text_size_medium
    ChatFontSize.LARGE -> Res.string.engine_text_size_large
}

private const val UNSET = "—"
private val ROW_HEIGHT = 56.dp
private val GROUP_GAP = 24.dp
