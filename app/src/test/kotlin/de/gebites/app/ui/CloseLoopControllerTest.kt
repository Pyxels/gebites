package de.gebites.app.ui

import de.gebites.app.sync.CloseOutcome
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRefusals
import de.gebites.core.api.CloseRunResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloseLoopControllerTest {
    private val offer = RunCloseUi("r1", 91.0, 40_000.0, emptyList())

    /** Runs [block] with a controller whose server answers [answer]; the runs asked for go to the list. */
    private fun controller(
        answer: suspend (String) -> CloseOutcome,
        block: suspend (CloseLoopController, MessageController, List<String>) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val messages = MessageController(scope)
        val asked = ArrayList<String>()
        val c =
            CloseLoopController(scope, {
                asked += it
                answer(it)
            }, messages)
        block(c, messages, asked)
        scope.cancel()
    }

    /** The message after confirming [offer] with the server answering [outcome]. */
    private fun messageFor(outcome: CloseOutcome): UiMessage? {
        var shown: UiMessage? = null
        controller({ outcome }) { c, messages, _ ->
            c.request(offer)
            c.confirm()
            shown = withTimeout(10_000) { messages.message.first { it != null } }
        }
        return shown
    }

    @Test
    fun eachOutcomeHasItsMessage() {
        val claim = ClaimDto(3, "p1", "r1", 9, emptyList(), closing = true)
        val ok = CloseOutcome.Ok(CloseRunResult("r1", claim, 1, 91.0, 41_000.0, 30_000.0, acceptedAtMs = 9))
        assertEquals(UiMessage.LoopClosedByHand(41_000.0), messageFor(ok))
        assertEquals(UiMessage.CloseNothing, messageFor(CloseOutcome.Refused(CloseRefusals.NOTHING_TO_CLOSE)))
        assertEquals(UiMessage.CloseClosed, messageFor(CloseOutcome.Refused(CloseRefusals.CLOSE_CLOSED)))
        assertEquals(UiMessage.CloseRunDeleted, messageFor(CloseOutcome.Refused(CloseRefusals.RUN_DELETED)))
        assertEquals(UiMessage.CloseFailed, messageFor(CloseOutcome.Refused(CloseRefusals.NO_RUN)))
        assertEquals(UiMessage.CloseFailed, messageFor(CloseOutcome.Refused(CloseRefusals.BAD_RUN)))
        assertEquals(UiMessage.CloseOffline, messageFor(CloseOutcome.Offline))
        assertEquals(UiMessage.CloseFailed, messageFor(CloseOutcome.Failed))
    }

    @Test
    fun aSecondConfirmWhileClosingAsksNothing() {
        val gate = CompletableDeferred<CloseOutcome>()
        controller({ gate.await() }) { c, _, asked ->
            c.request(offer)
            c.confirm()
            withTimeout(10_000) { c.closing.first { "r1" in it } }
            // The question again (a second tap) and confirmed: still the one call
            c.request(offer)
            c.confirm()
            assertNull(c.confirm.value)
            gate.complete(CloseOutcome.Offline)
            withTimeout(10_000) { c.closing.first { it.isEmpty() } }
            assertEquals(listOf("r1"), asked)
        }
    }

    @Test
    fun confirmWithNothingAskedDoesNothing() {
        controller({ CloseOutcome.Failed }) { c, messages, asked ->
            c.confirm()
            c.request(offer)
            c.cancel()
            c.confirm()
            assertTrue(asked.isEmpty())
            assertTrue(c.closing.value.isEmpty())
            assertNull(messages.message.value)
        }
    }
}
