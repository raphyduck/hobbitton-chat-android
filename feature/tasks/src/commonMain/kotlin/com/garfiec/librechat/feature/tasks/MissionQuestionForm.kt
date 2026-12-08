package com.garfiec.librechat.feature.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.engine.EngineFailureKind
import com.garfiec.librechat.core.model.engine.EngineQuestionInfo
import com.garfiec.librechat.core.model.engine.EngineQuestionRequest
import com.garfiec.librechat.core.ui.input.ChatInputDefaults
import com.garfiec.librechat.core.ui.input.ChatInputField
import com.garfiec.librechat.feature.tasks.components.MissionMarkdown
import com.garfiec.librechat.feature.tasks.resources.Res
import com.garfiec.librechat.feature.tasks.resources.tasks_question_collapse
import com.garfiec.librechat.feature.tasks.resources.tasks_question_dismiss
import com.garfiec.librechat.feature.tasks.resources.tasks_question_expand
import com.garfiec.librechat.feature.tasks.resources.tasks_question_other
import com.garfiec.librechat.feature.tasks.resources.tasks_question_pick_several
import com.garfiec.librechat.feature.tasks.resources.tasks_question_send
import com.garfiec.librechat.feature.tasks.resources.tasks_question_title
import com.garfiec.librechat.feature.tasks.resources.tasks_question_waiting
import com.garfiec.librechat.feature.tasks.util.QuestionDraft
import com.garfiec.librechat.feature.tasks.util.title
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The agent's question, as a form in place of the composer, what Claude's own app shows when it
 * asks (03/10/2026). The turn is blocked until this is answered or dismissed, so the form takes the
 * composer's place rather than sitting beside it: a message typed now would only queue behind the
 * question it did not answer.
 *
 * Each question of the request is shown in turn, on one scroll: its header, its sentence, its
 * options as rows one taps whole (the picked one fills in sand, several may be picked when the
 * question allows it), then (when the model allows it, which is the engine's default) a free field
 * for an answer of one's own. « Send » waits until every question has an answer; « Dismiss » lets
 * the agent go on without one. The sheet is the composer's own box, so the two read as one place.
 *
 * The form folds (07/11/2026, Raphaël: a long exposé hid the conversation it asked about): a chevron
 * reduces it to one bar at the bottom, the transcript takes the room, and a tap on the bar brings
 * the question back with its draft intact. The question itself is untouched: it still waits, and
 * the agent is told nothing.
 *
 * The question and its options are the model's prose and are rendered as a message is
 * (`MissionMarkdown`): a link in them opens on touch.
 */
@Composable
internal fun MissionQuestionForm(
    request: EngineQuestionRequest,
    draft: QuestionDraft,
    sending: Boolean,
    error: EngineFailureKind?,
    collapsed: Boolean,
    onCollapse: () -> Unit,
    onExpand: () -> Unit,
    onPick: (index: Int, label: String) -> Unit,
    onType: (index: Int, text: String) -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (collapsed) {
        CollapsedQuestionBar(request = request, onExpand = onExpand)
        return
    }
    Surface(
        shape = SheetShape,
        color = ChatInputDefaults.containerColor,
        border = BorderStroke(1.dp, ChatInputDefaults.borderColor),
        shadowElevation = ChatInputDefaults.shadowElevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // The composer's own rule: the keyboard or the navigation bar, whichever is taller.
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("mission_question_form"),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.tasks_question_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onCollapse,
                    modifier = Modifier.size(28.dp).testTag("mission_question_collapse"),
                ) {
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = stringResource(Res.string.tasks_question_collapse),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // Room for the transcript above: a long request scrolls inside the form.
                    .heightIn(max = FORM_MAX_HEIGHT)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                request.questions.forEachIndexed { index, question ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    QuestionBlock(
                        question = question,
                        picked = draft.picked.getOrNull(index).orEmpty(),
                        typed = draft.typed.getOrNull(index).orEmpty(),
                        enabled = !sending,
                        onPick = { label -> onPick(index, label) },
                        onType = { text -> onType(index, text) },
                    )
                }
            }
            if (error != null) {
                Text(
                    text = stringResource(error.title()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (sending) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(Res.string.tasks_question_waiting),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !sending,
                    modifier = Modifier.testTag("mission_question_dismiss"),
                ) {
                    Text(stringResource(Res.string.tasks_question_dismiss))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onSend,
                    enabled = !sending && draft.isComplete(),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.testTag("mission_question_send"),
                ) {
                    Text(stringResource(Res.string.tasks_question_send))
                }
            }
        }
    }
}

/**
 * The folded form: one bar in the composer's place, the title and the first question's header (or
 * its first words) on a line, a chevron up. The whole bar is the tap that reopens it.
 */
@Composable
private fun CollapsedQuestionBar(request: EngineQuestionRequest, onExpand: () -> Unit) {
    val first = request.questions.firstOrNull()
    val summary = first?.header?.takeIf { it.isNotBlank() } ?: first?.question.orEmpty()
    Surface(
        shape = SheetShape,
        color = ChatInputDefaults.containerColor,
        border = BorderStroke(1.dp, ChatInputDefaults.borderColor),
        shadowElevation = ChatInputDefaults.shadowElevation,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpand)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("mission_question_collapsed"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.tasks_question_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (summary.isNotBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ExpandLess,
                contentDescription = stringResource(Res.string.tasks_question_expand),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuestionBlock(
    question: EngineQuestionInfo,
    picked: List<String>,
    typed: String,
    enabled: Boolean,
    onPick: (String) -> Unit,
    onType: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (question.header.isNotBlank()) {
            Text(
                text = question.header,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // The question is the model's prose: rendered as a message is, so a link in it opens (08/12/2026,
        // a TrueLayer payment URL shown as dead text).
        MissionMarkdown(text = question.question, modifier = Modifier.testTag("mission_question_text"))
        if (question.multiple) {
            Text(
                text = stringResource(Res.string.tasks_question_pick_several),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        question.options.forEach { option ->
            OptionRow(
                label = option.label,
                description = option.description,
                selected = option.label in picked,
                multiple = question.multiple,
                enabled = enabled,
                onPick = { onPick(option.label) },
            )
        }
        // The engine's default, and the model is told so: it never offers an « Other » of its own.
        if (question.custom || question.options.isEmpty()) {
            // The form scrolls under a ceiling: a field that grows a line would push its new line
            // below the fold, out of sight while one types (19/10/2026). Each growth brings it
            // back; not while it is empty, so opening the form still shows the question first.
            val keepInView = remember { BringIntoViewRequester() }
            val scope = rememberCoroutineScope()
            val hasText by rememberUpdatedState(typed.isNotEmpty())
            ChatInputField(
                value = typed,
                onValueChange = onType,
                enabled = enabled,
                placeholder = stringResource(Res.string.tasks_question_other),
                maxLines = 4,
                modifier = Modifier
                    .border(1.dp, ChatInputDefaults.borderColor, OptionShape)
                    .bringIntoViewRequester(keepInView)
                    .onSizeChanged { if (hasText) scope.launch { keepInView.bringIntoView() } },
            )
        }
    }
}

/**
 * One option, a row one taps anywhere: a hairline frame at rest, the sand fill and a tick once
 * picked. Radio buttons and checkboxes said the same thing with more furniture.
 */
@Composable
private fun OptionRow(
    label: String,
    description: String,
    selected: Boolean,
    multiple: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    val selection = if (multiple) {
        Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onPick() })
    } else {
        Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
    }
    val fill = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    val edge = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(OptionShape)
            .then(selection)
            .background(fill, OptionShape)
            .border(1.dp, edge, OptionShape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            // Rendered as message prose so a URL opens on touch; a touch anywhere else still picks the row
            // (a link consumes only its own span). The label sent back stays the raw `option.label`.
            MissionMarkdown(text = label, fontScale = OPTION_LABEL_SCALE)
            if (description.isNotBlank()) {
                MissionMarkdown(
                    text = description,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontScale = OPTION_DESCRIPTION_SCALE,
                )
            }
        }
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private val FORM_MAX_HEIGHT = 360.dp

/** The markdown theme's body is bodyLarge (16 sp): these bring it to bodyMedium (14) and bodySmall (12). */
private const val OPTION_LABEL_SCALE = 0.875f
private const val OPTION_DESCRIPTION_SCALE = 0.75f
private val SheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
private val OptionShape = RoundedCornerShape(12.dp)
