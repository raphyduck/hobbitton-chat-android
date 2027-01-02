package com.garfiec.librechat.attention

import android.os.PowerManager
import com.garfiec.librechat.core.common.di.AppThreads
import com.garfiec.librechat.core.data.engine.AttentionNotifier
import com.garfiec.librechat.shared.engine.UrgentAlertState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/** Longer than the two rings and their pauses: each lock is released when its ring ends anyway. */
private const val WAKE_LIMIT_MS = 4 * 60_000L

/**
 * The platform's sound and notifications, bound here because they show the app's own strings and
 * open its activity. What decides when to ring is common: `AttentionSignals`, in `engineModule`.
 */
val attentionModule = module {
    // The concrete notifier once, so the urgent alerts reach its Android-only calls without a cast;
    // the common interface is the same object.
    single { AndroidAttentionNotifier(androidContext()) }
    single<AttentionNotifier> { get<AndroidAttentionNotifier>() }
    // The ringer runs its follow-up in a scope of its own: a ring outlives the screen that asked.
    single {
        val context = androidContext()
        UrgentRinger(
            notifier = get<AndroidAttentionNotifier>(),
            scope = CoroutineScope(SupervisorJob() + AppThreads.io),
            keepAwake = {
                // One lock per ring: two alerts at once each keep their own, and releasing one never
                // frees the other. Bounded by WAKE_LIMIT_MS, released when the ring's job ends.
                val lock = context.getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "butler:urgent-ring")
                    ?.apply { acquire(WAKE_LIMIT_MS) }
                val release: () -> Unit = { lock?.let { if (it.isHeld) it.release() } }
                release
            },
        )
    }
    single<UrgentAlertState> { AndroidUrgentAlertState(androidContext(), get()) }
}
