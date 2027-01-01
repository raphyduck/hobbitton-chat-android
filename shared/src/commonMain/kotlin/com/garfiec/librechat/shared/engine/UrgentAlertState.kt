package com.garfiec.librechat.shared.engine

/**
 * What stops an urgent alert from ringing (01/01/2027), in the order the person can act on it.
 * [NOTIFICATIONS]: the app may not post. [CHANNEL]: the alarm channel is silent or below high.
 * [VOLUME]: the alarm volume is at zero. [DND]: Do Not Disturb hides everything.
 * [BATTERY]: the app is not exempt from battery optimisation; shown, but it does not stop `sonne`.
 */
enum class UrgentAlertProblem { NOTIFICATIONS, CHANNEL, VOLUME, DND, BATTERY }

/**
 * What the urgent-alert screen and the push service may read of the phone (01/01/2027), and what
 * the screen may open. Implemented on Android by `:app`; the defaults say nothing is wrong, so a
 * platform without the reading never shows a false warning.
 */
interface UrgentAlertState {
    /** The problems that stop an urgent alert from ringing now, in the order of [UrgentAlertProblem]. */
    fun problems(): List<UrgentAlertProblem> = emptyList()

    /** Opens the system screen where [problem] is fixed. */
    fun openSettings(problem: UrgentAlertProblem) = Unit

    /**
     * Rings a test alert through the real channel and ring (01/01/2027), for 10 s, so the person
     * hears what an urgent alert sounds like. Returns false when the phone could not post it.
     */
    fun testRing(): Boolean = false
}
