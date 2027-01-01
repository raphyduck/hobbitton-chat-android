package com.garfiec.librechat.attention

import com.garfiec.librechat.core.data.engine.AttentionNotifier
import com.garfiec.librechat.shared.engine.UrgentAlertState
import com.garfiec.librechat.core.common.di.AppThreads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/**
 * The platform's sound and notifications, bound here because they show the app's own strings and
 * open its activity. What decides when to ring is common: `AttentionSignals`, in `engineModule`.
 */
/** Longer than the two rings and their pauses: the lock is released when the ring ends anyway. */
private const val WAKE_LIMIT_MS = 4 * 60_000L

val attentionModule = module {
    // The concrete notifier once, so the urgent alerts reach its Android-only calls without a cast;
    // the common interface is the same object.
    single { AndroidAttentionNotifier(androidContext()) }
    single<AttentionNotifier> { get<AndroidAttentionNotifier>() }
    // The ringer runs its follow-up in a scope of its own: a ring outlives the screen that asked.
    single {
        val context = androidContext()
        // The wake lock keeps the CPU awake for one ring, bounded, released when the ring ends.
        var lock: android.os.PowerManager.WakeLock? = null
        UrgentRinger(
            notifier = get<AndroidAttentionNotifier>(),
            scope = CoroutineScope(SupervisorJob() + AppThreads.io),
            keepAwake = {
                lock = context.getSystemService(android.os.PowerManager::class.java)
                    ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "butler:urgent-ring")
                    ?.apply { acquire(WAKE_LIMIT_MS) }
            },
            release = { lock?.let { if (it.isHeld) it.release() }; lock = null },
        )
    }
    single<UrgentAlertState> { AndroidUrgentAlertState(androidContext(), get(), get()) }
}
