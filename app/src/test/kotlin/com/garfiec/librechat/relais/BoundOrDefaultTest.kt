package com.garfiec.librechat.relais

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.SocketException

class BoundOrDefaultTest {

    @Test
    fun `a binding that succeeds keeps the bound socket`() {
        var fellBack = false
        val result = boundOrDefault(
            { "lié" },
            {
                fellBack = true
                "non lié"
            },
        )

        assertThat(result).isEqualTo("lié")
        assertThat(fellBack).isFalse()
    }

    @Test
    fun `a binding refused with EPERM falls back to the unbound socket`() {
        val result = boundOrDefault(
            { throw SocketException("Binding socket to network 1 failed: EPERM") },
            { "non lié" },
        )

        assertThat(result).isEqualTo("non lié")
    }

    @Test
    fun `any other failure of the binding propagates without fallback`() {
        var fellBack = false
        val failure = runCatching {
            boundOrDefault<String>(
                { throw IllegalStateException("autre") },
                {
                    fellBack = true
                    "non lié"
                },
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        assertThat(fellBack).isFalse()
    }
}
