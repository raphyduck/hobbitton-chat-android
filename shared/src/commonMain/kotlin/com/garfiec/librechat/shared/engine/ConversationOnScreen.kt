package com.garfiec.librechat.shared.engine

/**
 * How long a conversation must stay in view before it counts as read (29/11/2026): one tapped
 * past on the way to another stays unread.
 */
internal const val READ_DWELL_MS = 1_000L

/**
 * The conversation the person truly has before their eyes, or null (29/11/2026, Raphaël: « le
 * marquage en lu [doit se faire] que quand l'application est au premier plan et que la session est
 * vraiment ouverte et pas cachée par exemple [par] le menu sur la gauche »). Until then it was
 * marked read as it opened, as it was left and as the app left the foreground: left later (a
 * notification opening another one, a pick in the drawer), it counted as read everything that had
 * landed while the app was away or the drawer covered it.
 *
 * [activeChat] is the conversation at the top of the back stack (nothing pushed over it);
 * [resumed] the activity in the foreground; [unlocked] the app's lock lifted; [drawerShut] the
 * drawer closed and not on its way open; [sheetShown] the share sheet over the shell.
 */
internal fun conversationOnScreen(
    activeChat: String?,
    resumed: Boolean,
    unlocked: Boolean,
    drawerShut: Boolean,
    sheetShown: Boolean,
): String? = activeChat?.takeIf { resumed && unlocked && drawerShut && !sheetShown }
