package com.garfiec.librechat.attention

import com.garfiec.librechat.core.data.engine.AttentionNotifier
import com.garfiec.librechat.shared.engine.UrgentAlertState
import kotlinx.coroutines.CoroutineScope
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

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
    single { UrgentRinger(androidContext(), get(), CoroutineScope(kotlinx.coroutines.SupervisorJob() + com.garfiec.librechat.core.common.di.AppThreads.io)) }
    single<UrgentAlertState> { AndroidUrgentAlertState(androidContext(), get(), get()) }
}
