package com.garfiec.librechat.shared.engine.relais

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The relay's demand waits for an answer until its own deadline (14/12/2026). */
class PendingDemandsTest {

    private val now = 1_000_000L
    private fun demand(id: String) = PendingDemand(id, "Wi-Fi lent", 30, "conversation")

    @Test
    fun `a demand leaves the wait at its deadline`() = runTest {
        val demands = PendingDemands(this)
        demands.offer(demand("d1"), expiresAtMs = now + 120_000, nowMs = now)
        advanceTimeBy(119_999)
        assertEquals("d1", demands.pending.value?.id)
        // advanceTimeBy ne joue pas les tâches tombant exactement à la borne : runCurrent les joue.
        advanceTimeBy(1)
        runCurrent()
        assertNull(demands.pending.value)
    }

    @Test
    fun `a newer demand is not cleared by the older one's timer`() = runTest {
        val demands = PendingDemands(this)
        demands.offer(demand("d1"), expiresAtMs = now + 120_000, nowMs = now)
        advanceTimeBy(60_000)
        demands.offer(demand("d2"), expiresAtMs = now + 180_000, nowMs = now + 60_000)
        // L'ancien minuteur tombe à 120 s : il ne doit pas retirer d2.
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("d2", demands.pending.value?.id)
        advanceTimeBy(60_000)
        runCurrent()
        assertNull(demands.pending.value)
    }

    @Test
    fun `take with the same id returns and empties the demand`() = runTest {
        val demands = PendingDemands(this)
        demands.offer(demand("d1"), expiresAtMs = now + 120_000, nowMs = now)
        assertEquals("d1", demands.take("d1")?.id)
        assertNull(demands.pending.value)
    }

    @Test
    fun `take with another id gives null and keeps the demand`() = runTest {
        val demands = PendingDemands(this)
        demands.offer(demand("d1"), expiresAtMs = now + 120_000, nowMs = now)
        assertNull(demands.take("autre"))
        assertNull(demands.take(null))
        assertEquals("d1", demands.pending.value?.id)
    }

    @Test
    fun `an expiry already past clears at once`() = runTest {
        val demands = PendingDemands(this)
        demands.offer(demand("d1"), expiresAtMs = now - 1, nowMs = now)
        assertNull(demands.pending.value)
    }
}
