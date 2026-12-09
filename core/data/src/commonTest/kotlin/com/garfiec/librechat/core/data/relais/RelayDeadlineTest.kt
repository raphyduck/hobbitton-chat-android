package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RelayDeadlineTest {

    private val hello = 1_000_000L
    private val min = 60_000L

    @Test
    fun `the demand's own duration is the échéance when it is the shorter`() {
        // Created 10 min before the hello, asked for 30: the demand ends 20 min after the hello.
        assertEquals(hello + 20 * min, RelayDeadline.requested(hello, hello - 10 * min, 30))
    }

    @Test
    fun `without a demand the échéance is capped at 120 minutes after the hello`() {
        assertEquals(hello + 120 * min, RelayDeadline.requested(hello, null, null))
    }

    @Test
    fun `a demand ending past 120 minutes after the hello is capped at 120`() {
        // Created 90 min before the hello, 120 min long: it ends 30 min after the hello, under the cap.
        assertEquals(hello + 30 * min, RelayDeadline.requested(hello, hello - 90 * min, 120))
        // Created 5 min after the hello (clock skew), 120 min long: it would end past the cap.
        assertEquals(hello + 120 * min, RelayDeadline.requested(hello, hello + 5 * min, 120))
    }

    @Test
    fun `the relay is open strictly before its échéance`() {
        assertTrue(RelayDeadline.isOpen(hello + min, hello))
        assertFalse(RelayDeadline.isOpen(hello + min, hello + min))
    }

    @Test
    fun `reconnection waits 1, 2, 5, then 10 seconds, and stops at the échéance`() {
        val deadline = hello + 5 * min
        assertEquals(1_000L, RelayDeadline.reconnectWaitMs(0, deadline, hello))
        assertEquals(2_000L, RelayDeadline.reconnectWaitMs(1, deadline, hello))
        assertEquals(5_000L, RelayDeadline.reconnectWaitMs(2, deadline, hello))
        assertEquals(10_000L, RelayDeadline.reconnectWaitMs(3, deadline, hello))
        assertEquals(10_000L, RelayDeadline.reconnectWaitMs(9, deadline, hello))
        assertNull(RelayDeadline.reconnectWaitMs(0, deadline, deadline))
    }
}
