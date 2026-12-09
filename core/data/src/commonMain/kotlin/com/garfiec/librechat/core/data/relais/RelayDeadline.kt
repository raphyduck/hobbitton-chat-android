package com.garfiec.librechat.core.data.relais

/**
 * The relay's end (contract, « Règles »): the échéance retenue is `min(hello.expire_a,
 * demande.cree_a + duree_min)`, capped at 120 minutes after the hello; a demand that is absent
 * does not count. The server's `bienvenue.expire_a` has the last word: [serverWins] takes it.
 *
 * Times are epoch milliseconds, injected so the rule needs no clock.
 */
object RelayDeadline {

    /**
     * The échéance the phone asks for in `hello`. [demandCreatedMs] and [demandMinutes] are null
     * when the relay is opened without a demand (the person opened it on the phone itself).
     */
    fun requested(helloMs: Long, demandCreatedMs: Long?, demandMinutes: Int?): Long {
        val cap = helloMs + RelayProtocol.MAX_MINUTES * MINUTE_MS
        val fromDemand = if (demandCreatedMs != null && demandMinutes != null) {
            demandCreatedMs + demandMinutes * MINUTE_MS
        } else {
            cap
        }
        return minOf(fromDemand, cap)
    }

    /** The échéance the server kept in `bienvenue`, which governs when it is given. */
    fun serverWins(serverMs: Long): Long = serverMs

    /** Whether the relay is still open at [nowMs]: strictly before its échéance. */
    fun isOpen(deadlineMs: Long, nowMs: Long): Boolean = nowMs < deadlineMs

    /**
     * The wait before the next reconnection: 1, 2, 5, then 10 s, the last one kept. Null once the
     * échéance is passed: no reconnection after it.
     */
    fun reconnectWaitMs(attempt: Int, deadlineMs: Long, nowMs: Long): Long? {
        if (!isOpen(deadlineMs, nowMs)) return null
        val waits = RelayProtocol.RECONNECT_WAITS_S
        val seconds = waits[attempt.coerceIn(0, waits.lastIndex)]
        return seconds * SECOND_MS
    }

    private const val SECOND_MS = 1_000L
    private const val MINUTE_MS = 60_000L
}
