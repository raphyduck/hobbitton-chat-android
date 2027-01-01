package com.garfiec.librechat.core.common.flow

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BatchedTest {

    @Test
    fun `the first delta goes out at once, the window's come out as one list, in order`() = runTest {
        val source = Channel<String>(Channel.UNLIMITED)
        val out = mutableListOf<List<String>>()
        val reader = launch { source.consumeAsFlow().batched(80) { it.startsWith("d") }.toList(out) }
        source.send("d1")
        runCurrent()
        assertEquals(listOf(listOf("d1")), out)
        source.send("d2")
        source.send("d3")
        advanceTimeBy(100)
        assertEquals(listOf(listOf("d1"), listOf("d2", "d3")), out)
        // A window that gathered something is followed by another: d4 waits for its end.
        source.send("d4")
        runCurrent()
        assertEquals(2, out.size)
        advanceTimeBy(200)
        // The stream went quiet: the next delta leads again.
        source.send("d5")
        source.close()
        reader.join()
        assertEquals(listOf(listOf("d1"), listOf("d2", "d3"), listOf("d4"), listOf("d5")), out)
    }

    @Test
    fun `another item flushes the pending deltas first and goes out alone`() = runTest {
        val source = Channel<String>(Channel.UNLIMITED)
        val out = mutableListOf<List<String>>()
        val reader = launch { source.consumeAsFlow().batched(80) { it.startsWith("d") }.toList(out) }
        source.send("d1")
        source.send("d1b")
        source.send("part")
        source.send("d2")
        source.send("idle")
        source.close()
        reader.join()
        assertEquals(
            listOf(listOf("d1"), listOf("d1b"), listOf("part"), listOf("d2"), listOf("idle")),
            out,
        )
    }
}
