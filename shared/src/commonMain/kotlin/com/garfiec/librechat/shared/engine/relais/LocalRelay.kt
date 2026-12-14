package com.garfiec.librechat.shared.engine.relais

import kotlinx.coroutines.flow.StateFlow

/**
 * The phone's local relay (relais réseau local, 09/12/2026): while the person allows it, an agent
 * can reach the LAN through the phone for a while. The platform is Android only, so the relay
 * itself lives in `:app` ([LocalRelay] keeps the shell free of it); this is its line to the shell.
 */
interface LocalRelay {
    val state: StateFlow<LocalRelayState>

    /** The relay's demand waiting for an answer, or null. */
    val pending: StateFlow<PendingDemand?>

    /** Opens the relay for [minutes]; the state follows. A second call while open is a no-op. */
    fun allow(minutes: Int)

    /** Closes the relay now, with the reason shown to the person. */
    fun close(reason: String)

    /** Refuses the pending demand, if any. */
    fun refuse()

    /** Answers the pending demand: opens for its duration. */
    fun answerPending(allow: Boolean)

    /** A tapped notification asks to show the Réseau local screen (14/12/2026). */
    val screenRequest: StateFlow<Boolean>

    fun requestScreen()

    fun consumeScreenRequest()
}

/** The relay is off, or open for [minutes] left, or closing. */
sealed interface LocalRelayState {
    data object Closed : LocalRelayState
    data class Open(val minutesLeft: Int, val trusted: Boolean) : LocalRelayState
}

/** A demand from an agent, waiting for the person's answer. */
data class PendingDemand(val id: String, val motif: String, val minutes: Int, val demandeur: String)
