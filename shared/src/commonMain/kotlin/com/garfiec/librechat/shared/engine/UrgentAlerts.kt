package com.garfiec.librechat.shared.engine

/**
 * What the urgent-alert screen may read of the phone (01/01/2027): whether the alarm volume is at
 * zero, the only thing it signals. Implemented on Android by `:app`; the default says nothing is
 * wrong, so a platform without the reading never shows a false warning.
 */
interface UrgentAlertState {
    /** True when the alarm volume is at zero, so an urgent alert would be silent. */
    fun alarmVolumeIsZero(): Boolean = false

    /**
     * Rings a test alert through the real channel and ring (01/01/2027), so the person hears what an
     * urgent alert sounds like. Returns false when the phone could not post it (no permission).
     */
    fun testRing(): Boolean = false
}
