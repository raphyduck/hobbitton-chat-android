package com.garfiec.librechat.shared.engine

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garfiec.librechat.core.data.engine.EngineChatSummary
import com.garfiec.librechat.core.data.engine.SearchMatch
import com.garfiec.librechat.core.ui.input.ChatInputDefaults
import com.garfiec.librechat.shared.resources.Res
import com.garfiec.librechat.shared.resources.engine_age_days
import com.garfiec.librechat.shared.resources.engine_age_hours
import com.garfiec.librechat.shared.resources.engine_age_minutes
import com.garfiec.librechat.shared.resources.engine_chat_awaiting_answer
import com.garfiec.librechat.shared.resources.engine_chat_delete
import com.garfiec.librechat.shared.resources.engine_chat_delete_cancel
import com.garfiec.librechat.shared.resources.engine_chat_delete_text
import com.garfiec.librechat.shared.resources.engine_chat_delete_title
import com.garfiec.librechat.shared.resources.engine_chat_paused
import com.garfiec.librechat.shared.resources.engine_chat_running
import com.garfiec.librechat.shared.resources.engine_chat_unread
import com.garfiec.librechat.shared.resources.engine_conversations_attention
import com.garfiec.librechat.shared.resources.engine_conversations_paused
import com.garfiec.librechat.shared.resources.engine_drawer_account
import com.garfiec.librechat.shared.resources.engine_drawer_conversations
import com.garfiec.librechat.shared.resources.engine_drawer_empty
import com.garfiec.librechat.shared.resources.engine_drawer_failed
import com.garfiec.librechat.shared.resources.engine_drawer_load_older
import com.garfiec.librechat.shared.resources.engine_drawer_new_chat
import com.garfiec.librechat.shared.resources.engine_drawer_no_match
import com.garfiec.librechat.shared.resources.engine_drawer_older
import com.garfiec.librechat.shared.resources.engine_drawer_previous_week
import com.garfiec.librechat.shared.resources.engine_drawer_recent
import com.garfiec.librechat.shared.resources.engine_drawer_retry
import com.garfiec.librechat.shared.resources.engine_drawer_scheduled_run
import com.garfiec.librechat.shared.resources.engine_drawer_search
import com.garfiec.librechat.shared.resources.engine_drawer_searching
import com.garfiec.librechat.shared.resources.engine_drawer_settings
import com.garfiec.librechat.shared.resources.engine_drawer_tasks
import com.garfiec.librechat.shared.resources.engine_drawer_today
import com.garfiec.librechat.shared.resources.engine_drawer_voice
import com.garfiec.librechat.shared.resources.engine_drawer_yesterday
import com.garfiec.librechat.shared.resources.engine_search_by_agent
import com.garfiec.librechat.shared.resources.engine_search_by_person
import com.garfiec.librechat.shared.resources.engine_search_in_messages
import com.garfiec.librechat.shared.resources.engine_search_in_title
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/**
 * Who the drawer's foot names: the person the portal knows, and the platform they are on. Either
 * may be missing; the row then says what it can.
 */
data class DrawerAccount(
    val name: String? = null,
    val host: String? = null,
) {
    /** The letter in the round mark: the name's first, else the host's. */
    val initial: String
        get() = (name ?: host).orEmpty().trim().take(1).uppercase()
}

/**
 * The drawer of the engine shell (D-077), laid out as Claude's since lot 3 (10/10/2026): a search
 * over the titles, two short entries (a new conversation, Programmées), the recent conversations as
 * bare titles under quiet day headers, and the account at the foot, which opens the settings.
 *
 * The list holds the same sessions as the Conversations page, the scheduler's runs included with
 * their small clock (19/10/2026, Raphaël's rule; from 16/10 it had held only the conversations
 * started by hand), here by latest activity under day headers. A conversation still
 * answering carries a dot of the accent, an unread one a bold title; a first load shows
 * placeholder rows instead of a progress bar over an empty list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EngineDrawerContent(
    state: EngineChatsState,
    activeSessionId: String?,
    onNewChat: () -> Unit,
    onOpenChat: (EngineChatSummary) -> Unit,
    onOpenConversations: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenVoice: () -> Unit = {},
    account: DrawerAccount? = null,
    search: EngineChatsState? = null,
    onSearch: (String) -> Unit = {},
    onLoadOlder: () -> Unit = {},
    /** A long press on a title offers to delete the conversation (09/11/2026); null hides it. */
    onDeleteChat: ((EngineChatSummary) -> Unit)? = null,
    /** False once the drawer is shut or shutting: a search that still holds the focus gives it up. */
    open: Boolean = true,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // Only the search's own focus is released: when the drawer shuts, the composer may already hold
    // the focus (a tap on a conversation), and that one must keep it.
    LaunchedEffect(open, searchFocused) {
        if (!open && searchFocused) focusManager.clearFocus()
    }
    Column(modifier = modifier.fillMaxSize().padding(top = 12.dp)) {
        SearchField(
            query = query,
            onQueryChange = {
                query = it
                onSearch(it)
            },
            onFocusChanged = { searchFocused = it },
        )
        Spacer(Modifier.height(6.dp))
        DrawerEntry(
            icon = Icons.Outlined.Edit,
            label = stringResource(Res.string.engine_drawer_new_chat),
            onClick = onNewChat,
            modifier = Modifier.testTag("drawer_new_chat"),
        )
        DrawerEntry(
            icon = Icons.Outlined.GraphicEq,
            label = stringResource(Res.string.engine_drawer_voice),
            onClick = onOpenVoice,
            modifier = Modifier.testTag("drawer_voice"),
        )
        DrawerEntry(
            icon = Icons.AutoMirrored.Outlined.Chat,
            label = stringResource(Res.string.engine_drawer_conversations),
            onClick = onOpenConversations,
            modifier = Modifier.testTag("drawer_conversations"),
        )
        DrawerEntry(
            icon = Icons.Outlined.Schedule,
            label = stringResource(Res.string.engine_drawer_tasks),
            onClick = onOpenTasks,
            modifier = Modifier.testTag("drawer_tasks"),
        )
        // Pull the list down to re-read it (11/10/2026), as in Claude's drawer: the drawer re-reads
        // on opening, but a conversation that started while it was open waited for the next one.
        // A refresh over a list already drawn shows the pull indicator; a first load gets
        // placeholder rows instead, in the list below.
        PullToRefreshBox(
            isRefreshing = state.loading && state.chats.isNotEmpty(),
            onRefresh = onRetry,
            modifier = Modifier.weight(1f).testTag("drawer_refresh"),
        ) {
            RecentChats(
                state = state,
                query = query,
                search = search,
                activeSessionId = activeSessionId,
                onOpenChat = onOpenChat,
                onRetry = onRetry,
                onLoadOlder = onLoadOlder,
                onDeleteChat = onDeleteChat,
                modifier = Modifier.fillMaxSize(),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        AccountRow(account = account, onClick = onOpenSettings)
    }
}

/** A filter over the titles, local and instant: the list below shrinks as one types. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, onFocusChanged: (Boolean) -> Unit) {
    val style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .testTag("drawer_search")
            .onFocusChanged { onFocusChanged(it.isFocused) }
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .background(ChatInputDefaults.containerColor, SearchShape)
            .border(1.dp, ChatInputDefaults.borderColor, SearchShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    Icons.Outlined.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            stringResource(Res.string.engine_drawer_search),
                            style = style,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    inner()
                }
            }
        },
    )
}

/** A short entry above the list: an icon and a word, 44 dp, no pill. */
@Composable
private fun DrawerEntry(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RowShape)
            .clickable(onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun RecentChats(
    state: EngineChatsState,
    query: String,
    search: EngineChatsState?,
    activeSessionId: String?,
    onOpenChat: (EngineChatSummary) -> Unit,
    onRetry: () -> Unit,
    onLoadOlder: () -> Unit,
    onDeleteChat: ((EngineChatSummary) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // Read once per list: the headers and ages of one drawing agree on what « now » is.
    val now = remember(state.chats) { Clock.System.now().toEpochMilliseconds() }
    val searching = query.isNotBlank()
    // A search shows what the engine found over every session (21/10/2026); until its answer
    // lands, the rows already drawn are filtered here, accents folded the same way.
    val shown = remember(state.chats, query, search) { shownForSearch(state.chats, query, search) }
    val groups = remember(shown, now, searching) {
        if (searching) groupSearch(shown) else groupRecent(shown, now, ::localUtcOffsetMillis)
    }
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        when {
            // Loading first: a retry after a failure shows the placeholders, not the stale error.
            state.chats.isEmpty() && state.loading -> {
                item { RecentHeader(stringResource(Res.string.engine_drawer_recent)) }
                items(PLACEHOLDER_ROWS) { PlaceholderRow() }
            }
            state.failed && state.chats.isEmpty() -> {
                item { RecentHeader(stringResource(Res.string.engine_drawer_recent)) }
                item {
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Text(
                            text = stringResource(Res.string.engine_drawer_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onRetry) { Text(stringResource(Res.string.engine_drawer_retry)) }
                    }
                }
            }
            state.chats.isEmpty() -> {
                item { RecentHeader(stringResource(Res.string.engine_drawer_recent)) }
                item { QuietLine(stringResource(Res.string.engine_drawer_empty)) }
            }
            shown.isEmpty() && searching && search?.loading == true -> {
                item { QuietLine(stringResource(Res.string.engine_drawer_searching)) }
            }
            shown.isEmpty() -> {
                item { QuietLine(stringResource(Res.string.engine_drawer_no_match)) }
            }
            else -> groups.forEach { group ->
                item(key = "header-${group.day.name}") { RecentHeader(stringResource(group.day.label())) }
                items(group.chats, key = { it.sessionId }) { chat ->
                    RecentChatItem(
                        chat = chat,
                        nowMillis = now,
                        selected = chat.sessionId == activeSessionId,
                        onClick = { onOpenChat(chat) },
                        onDelete = onDeleteChat?.let { delete -> { delete(chat) } },
                    )
                }
            }
        }
        if (!searching && state.more) {
            item(key = "older") { LoadOlder(onLoadOlder) }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

/** « Plus anciennes » at the foot of a list that stopped at its page (21/10/2026). */
@Composable
internal fun LoadOlder(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 12.dp).testTag("load_older"),
    ) { Text(stringResource(Res.string.engine_drawer_load_older)) }
}

@Composable
internal fun RecentHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
    )
}

@Composable
internal fun QuietLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
    )
}

/**
 * One conversation: its title alone (in bold while unread), a small clock when the scheduler
 * started it, a dot of the accent while it answers (« Running » is said for TalkBack), and how
 * long ago it moved. The open one sits on a sand fill. Shared by the drawer and the Conversations
 * page. A long press on the row (09/11/2026, Raphaël: « supprimer une session par menu contextuel
 * et appui long sur titre dans les listes ») opens a menu with « Supprimer », which asks once
 * before [onDelete] runs; a row without [onDelete] (the share sheet) has no long press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecentChatItem(
    chat: EngineChatSummary,
    nowMillis: Long,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var menuShown by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    if (confirming && onDelete != null) {
        DeleteChatDialog(
            title = chat.title,
            onConfirm = {
                confirming = false
                onDelete()
            },
            onDismiss = { confirming = false },
        )
    }
    // Only the open conversation is filled: on the Conversations page every row was a grey box.
    val fill = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        if (onDelete != null) {
            DropdownMenu(expanded = menuShown, onDismissRequest = { menuShown = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.engine_chat_delete)) },
                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                    onClick = {
                        menuShown = false
                        confirming = true
                    },
                    modifier = Modifier.testTag("chat_delete"),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RowShape)
                .background(fill, RowShape)
                .combinedClickable(onClick = onClick, onLongClick = onDelete?.let { { menuShown = true } })
                .padding(horizontal = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RecentChatRowContent(chat, nowMillis)
            }
            chat.match?.let { match ->
                match.excerpt?.let { excerpt -> SearchExcerpt(match, excerpt, nowMillis) }
            }
        }
    }
}

/** « Supprimer cette conversation ? », the title quoted, the destructive choice in the error colour. */
@Composable
private fun DeleteChatDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.engine_chat_delete_title)) },
        text = { Text(stringResource(Res.string.engine_chat_delete_text, title)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("chat_delete_confirm")) {
                Text(stringResource(Res.string.engine_chat_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.engine_chat_delete_cancel)) }
        },
    )
}

/**
 * Under a row the search found in its messages (14/11/2026): who wrote the latest message that
 * matched, how long ago, and its words around what was found, the found words in bold.
 */
@Composable
private fun SearchExcerpt(match: SearchMatch, excerpt: String, nowMillis: Long) {
    val author = stringResource(
        if (match.byPerson) Res.string.engine_search_by_person else Res.string.engine_search_by_agent,
    )
    val age = match.atMillis?.takeIf { it > 0 }?.let { recentAge(it, nowMillis) }
    val found = MaterialTheme.colorScheme.onSurface
    val text = remember(excerpt, author, age, found) {
        buildAnnotatedString {
            append(listOfNotNull(author, age).joinToString(" · "))
            append(" · ")
            excerptSpans(excerpt).forEach { (span, marked) ->
                if (marked) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = found)) { append(span) }
                } else {
                    append(span)
                }
            }
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(bottom = 8.dp).testTag("search_excerpt"),
    )
}

@Composable
private fun RowScope.RecentChatRowContent(chat: EngineChatSummary, nowMillis: Long) {
    val unread = stringResource(Res.string.engine_chat_unread)
    Text(
        chat.title,
        // Unread (16/10/2026): the title in bold, as a mail client marks it; TalkBack says it.
        style = MaterialTheme.typography.bodyMedium.let {
            if (chat.unread) it.copy(fontWeight = FontWeight.SemiBold) else it
        },
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // All the room the tag, the dot and the age leave: the title is what one reads.
        modifier = Modifier.weight(1f).semantics { if (chat.unread) stateDescription = unread },
    )
    if (chat.paused) {
        // Waiting on the budget (07/11/2026): the scheduler resumes it by itself.
        val paused = stringResource(Res.string.engine_chat_paused)
        Icon(
            Icons.Outlined.PauseCircle,
            contentDescription = paused,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.tertiary,
        )
    }
    if (chat.scheduled) {
        val scheduled = stringResource(Res.string.engine_drawer_scheduled_run)
        Icon(
            Icons.Outlined.Schedule,
            contentDescription = scheduled,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (chat.awaitingAnswer) {
        // A question waits for the person (11/11/2026, Raphaël: « distinguer ce que je dois ouvrir
        // de ce que je dois laisser tourner »): amber and a little larger, never the running brick.
        val awaiting = stringResource(Res.string.engine_chat_awaiting_answer)
        Box(
            Modifier
                .size(8.dp)
                .background(AwaitingAnswerColor, CircleShape)
                .semantics { contentDescription = awaiting },
        )
    } else if (chat.running) {
        val running = stringResource(Res.string.engine_chat_running)
        Box(
            Modifier
                .size(6.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .semantics { contentDescription = running },
        )
    }
    chat.lastActivityMillis?.let { lastActivity ->
        Text(
            text = recentAge(lastActivity, nowMillis),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The foot: the person's initial in the serif on a brick disc, their name and their platform's
 * host, and the settings behind the whole row, where Claude puts the account.
 */
@Composable
private fun AccountRow(account: DrawerAccount?, onClick: () -> Unit) {
    val primary = account?.name ?: account?.host ?: stringResource(Res.string.engine_drawer_settings)
    val secondary = account?.host?.takeIf { account.name != null }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("drawer_settings"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(32.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = account?.initial?.ifBlank { null } ?: "B",
                // The serif's voice, at a size that sits in a 32 dp disc.
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 16.sp, lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                primary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (secondary != null) {
                Text(
                    secondary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            Icons.Outlined.Settings,
            contentDescription = stringResource(Res.string.engine_drawer_account),
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A stand-in row while the first list loads: a title's place, no shimmer. */
@Composable
internal fun PlaceholderRow() {
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .fillMaxWidth(PLACEHOLDER_TITLE_WIDTH)
                .height(12.dp)
                .background(fill, RoundedCornerShape(4.dp)),
        )
    }
}

private fun RecentDay.label() = when (this) {
    RecentDay.IN_TITLE -> Res.string.engine_search_in_title
    RecentDay.IN_MESSAGES -> Res.string.engine_search_in_messages
    RecentDay.ATTENTION -> Res.string.engine_conversations_attention
    RecentDay.PAUSED -> Res.string.engine_conversations_paused
    RecentDay.TODAY -> Res.string.engine_drawer_today
    RecentDay.YESTERDAY -> Res.string.engine_drawer_yesterday
    RecentDay.PREVIOUS_WEEK -> Res.string.engine_drawer_previous_week
    RecentDay.OLDER -> Res.string.engine_drawer_older
}

/** « 5 min », « 3 h », « 2 d » — the Tasks tab's ages, compact like a messaging list. */
@Composable
private fun recentAge(lastActivityMillis: Long, nowMillis: Long): String {
    val minutes = ((nowMillis - lastActivityMillis) / MILLIS_PER_MINUTE).coerceAtLeast(0)
    return when {
        minutes < MINUTES_PER_HOUR -> stringResource(Res.string.engine_age_minutes, minutes)
        minutes < MINUTES_PER_DAY -> stringResource(Res.string.engine_age_hours, minutes / MINUTES_PER_HOUR)
        else -> stringResource(Res.string.engine_age_days, minutes / MINUTES_PER_DAY)
    }
}

private const val PLACEHOLDER_ROWS = 4
private const val PLACEHOLDER_TITLE_WIDTH = 0.7f
private val ROW_HEIGHT = 40.dp
private val RowShape = RoundedCornerShape(10.dp)
private val SearchShape = RoundedCornerShape(12.dp)
private const val MILLIS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 24 * 60L

/** The dot of a session waiting on the person's answer: an amber that reads on both themes. */
private val AwaitingAnswerColor = Color(0xFFE0A100)
