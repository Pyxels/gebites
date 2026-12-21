package de.gebites.app.ui.map

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionGateTest {
    @Test
    fun landWaitsForEveryPartOfItsRender() =
        runBlocking {
            val gate = MotionGate("stamp", "aging")
            val waiting = async { gate.await(2, timeoutMs = 5_000) }
            yield()
            gate.ready("stamp", 2)
            // An older render's readiness does not count
            gate.ready("aging", 1)
            yield()
            assertFalse(waiting.isCompleted)
            gate.ready("aging", 2)
            assertTrue(waiting.await())
        }

    @Test
    fun aPartReadyBeforeTheLandAsksCounts() =
        runBlocking {
            val gate = MotionGate("stamp")
            gate.ready("stamp", 3)
            assertTrue(gate.await(3, timeoutMs = 5_000))
        }

    @Test
    fun landShowsAfterTheWaitWithoutMotion() =
        runBlocking {
            val gate = MotionGate("stamp", "aging")
            gate.ready("stamp", 4)
            assertFalse(gate.await(4, timeoutMs = 20))
        }
}
