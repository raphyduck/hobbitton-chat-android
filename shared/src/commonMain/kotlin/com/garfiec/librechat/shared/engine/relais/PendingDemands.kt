package com.garfiec.librechat.shared.engine.relais

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The relay's demand waiting for an answer (14/12/2026). A demand leaves the wait at its own
 * deadline, the publication plus its TTL, not at a delay counted from the moment it is shown; a
 * second demand arriving meanwhile replaces the first, and the first one's timer then does nothing.
 */
class PendingDemands(private val scope: CoroutineScope) {

    private val _pending = MutableStateFlow<PendingDemand?>(null)
    val pending: StateFlow<PendingDemand?> = _pending.asStateFlow()

    private var expiry: Job? = null

    /** Holds [demand] until [expiresAtMs] (epoch ms); an expiry already past clears it at once. */
    fun offer(demand: PendingDemand, expiresAtMs: Long, nowMs: Long) {
        expiry?.cancel()
        _pending.value = demand
        val left = expiresAtMs - nowMs
        if (left <= 0L) {
            _pending.value = null
            expiry = null
            return
        }
        expiry = scope.launch {
            delay(left)
            // Seulement si c'est toujours la même demande : une autre, posée entre-temps, reste.
            if (_pending.value?.id == demand.id) _pending.value = null
        }
    }

    /** Takes the demand [id] out of the wait and returns it; another id is left alone and gives null. */
    fun take(id: String?): PendingDemand? {
        val current = _pending.value?.takeIf { it.id == id } ?: return null
        expiry?.cancel()
        expiry = null
        _pending.value = null
        return current
    }
}
