package com.garfiec.librechat.core.common.flow

import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The items [batchable] says so of, gathered and emitted as lists; any other item flushes what is
 * gathered, then goes out alone, in order (26/10/2026 evening). A streaming answer comes a few
 * characters at a time, each delta a state update and a recomposition of the conversation:
 * batched, the screen redraws a dozen times a second instead of a hundred, and nothing is
 * reordered.
 *
 * The first of a burst goes out at once (12/12/2026, Raphaël: the time between a question and
 * its answer on screen): it opens a window of [windowMillis], what comes during it is gathered
 * and emitted at its end, and a window that gathered something is followed by another. Until
 * then the first word of every answer waited a whole window.
 */
fun <T> Flow<T>.batched(windowMillis: Long, batchable: (T) -> Boolean): Flow<List<T>> = channelFlow {
    val pending = mutableListOf<T>()
    val lock = Mutex()
    var open = false
    var window: Job? = null
    suspend fun flushPending(): Boolean = lock.withLock {
        if (pending.isEmpty()) {
            open = false
            false
        } else {
            send(pending.toList())
            pending.clear()
            true
        }
    }
    collect { item ->
        if (batchable(item)) {
            val leads = lock.withLock {
                if (open) {
                    pending += item
                    false
                } else {
                    open = true
                    true
                }
            }
            if (leads) {
                send(listOf(item))
                window = launch {
                    // A batch taken is a batch sent: cancelled mid-send, it would be lost.
                    do { delay(windowMillis) } while (withContext(NonCancellable) { flushPending() })
                }
            }
        } else {
            window?.cancelAndJoin()
            flushPending()
            lock.withLock { open = false }
            send(listOf(item))
        }
    }
    window?.cancelAndJoin()
    flushPending()
}

/** Keeps the receiver's items flowing through a channel, for tests that drive time by hand. */
fun <T> Channel<T>.asBatchedSource(): Flow<T> = consumeAsFlow()
