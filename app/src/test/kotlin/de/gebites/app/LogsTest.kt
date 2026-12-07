package de.gebites.app

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class LogsTest {
    @Test
    fun opsRunInOrderAndAFailureDoesNotStopTheRest() =
        runBlocking {
            val ops = Channel<suspend () -> Unit>(Channel.UNLIMITED)
            val done = ArrayList<String>()
            val consumer = launch { ops.runInOrder() }
            // A slow pause, a failing op, then a quick resume: still pause before resume
            ops.send {
                delay(50)
                done += "pause"
            }
            ops.send { throw IllegalStateException("test") }
            ops.send { done += "resume" }
            ops.close()
            consumer.join()
            assertEquals(listOf("pause", "resume"), done)
        }

    @Test
    fun lastGoodKeepsTheLastValueWhenMakingFails() {
        val last = LastGood<String>()
        assertEquals("empty", last.of("t", { "empty" }) { throw IllegalStateException("test") })
        assertEquals("one", last.of("t", { "empty" }) { "one" })
        assertEquals("one", last.of("t", { "empty" }) { throw IllegalStateException("test") })
        assertEquals("two", last.of("t", { "empty" }) { "two" })
    }
}
