package com.garfiec.librechat.shared.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A conversation is read only while it is truly in view (29/11/2026). */
class ConversationOnScreenTest {

    private fun onScreen(
        activeChat: String? = "ses_a",
        resumed: Boolean = true,
        unlocked: Boolean = true,
        drawerShut: Boolean = true,
        sheetShown: Boolean = false,
    ) = conversationOnScreen(activeChat, resumed, unlocked, drawerShut, sheetShown)

    @Test
    fun inViewInTheForeground() = assertEquals("ses_a", onScreen())

    @Test
    fun theAppInTheBackgroundReadsNothing() = assertNull(onScreen(resumed = false))

    @Test
    fun theDrawerOverItReadsNothing() = assertNull(onScreen(drawerShut = false))

    @Test
    fun theLockOverItReadsNothing() = assertNull(onScreen(unlocked = false))

    @Test
    fun theShareSheetOverItReadsNothing() = assertNull(onScreen(sheetShown = true))

    @Test
    fun anotherScreenOnTopReadsNothing() = assertNull(onScreen(activeChat = null))
}
