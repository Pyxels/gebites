package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.DisputeOutcome
import de.gebites.app.sync.JoinOutcome
import de.gebites.app.sync.SyncData
import de.gebites.core.api.ApiLimits
import de.gebites.core.territory.World
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JoinControllerTest {
    private val now = 10L * 24 * 60 * 60_000
    private val me = Identity("https://example.org", "p1", "t", "Me", 0)

    private fun claimsLinkedAt(linkedAt: Map<Long, Long>) =
        ClaimState(emptyList(), World().territory.snapshot(), emptyMap(), emptyList(), 0, linkedAt = linkedAt)

    /** The server: disputes answer [outcome] once [answer] completes, and are recorded. */
    private class Server : JoinServer {
        val disputes = mutableListOf<Pair<Long, Long?>>()
        val answer = CompletableDeferred<DisputeOutcome>()

        override suspend fun dispute(
            seq: Long,
            noticeSeq: Long?,
        ): DisputeOutcome {
            disputes += seq to noticeSeq
            return answer.await()
        }

        override suspend fun acceptJoin(id: String) = JoinOutcome.Ok

        override suspend fun declineJoin(id: String) = JoinOutcome.Ok

        override suspend fun proposeJoin(
            mySeq: Long,
            toSeq: Long,
        ) = JoinOutcome.Ok

        override fun forgetJoinRequest(id: String) = Unit
    }

    private fun withJoin(
        claims: ClaimState,
        block: suspend (JoinController, Server, MessageController) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val server = Server()
        val messages = MessageController(scope)
        val join =
            JoinController(
                scope,
                MutableStateFlow(claims),
                MutableStateFlow(SyncData()),
                MutableStateFlow(Owners(emptyList(), null)),
                MutableStateFlow(me),
                { now },
                server,
                messages,
            )
        block(join, server, messages)
        scope.cancel()
    }

    @Test
    fun aDisputeIsSentOnlyOnceConfirmed() =
        withJoin(claimsLinkedAt(mapOf(7L to now - 60_000))) { join, server, messages ->
            join.requestDispute(7, noticeSeq = 9)
            assertEquals(DisputeConfirmUi(7, null), join.ui.first().disputeConfirm)
            assertTrue(server.disputes.isEmpty())
            join.confirmDispute()
            // The question goes at once; a second confirm sends nothing
            assertNull(join.ui.first().disputeConfirm)
            join.confirmDispute()
            server.answer.complete(DisputeOutcome.Ok)
            withTimeout(10_000) { messages.message.first { it != null } }
            assertEquals(listOf<Pair<Long, Long?>>(7L to 9L), server.disputes)
            assertEquals<UiMessage?>(UiMessage.Disputed, messages.message.value)
        }

    @Test
    fun cancelSendsNothing() =
        withJoin(claimsLinkedAt(emptyMap())) { join, server, messages ->
            join.requestDispute(7)
            join.cancelDispute()
            join.confirmDispute()
            assertNull(join.ui.first().disputeConfirm)
            assertTrue(server.disputes.isEmpty())
            assertNull(messages.message.value)
        }

    @Test
    fun aClosedWindowSaysSoWithoutAsking() =
        withJoin(claimsLinkedAt(mapOf(7L to now - ApiLimits.DISPUTE_WINDOW_MS - 1))) { join, server, messages ->
            join.requestDispute(7)
            assertNull(join.ui.first().disputeConfirm)
            assertEquals<UiMessage?>(UiMessage.DisputeClosed, messages.message.value)
            assertTrue(server.disputes.isEmpty())
        }

    @Test
    fun aFailedDisputeSaysSo() =
        withJoin(claimsLinkedAt(emptyMap())) { join, server, messages ->
            join.requestDispute(7)
            join.confirmDispute()
            server.answer.complete(DisputeOutcome.NotAllowed)
            withTimeout(10_000) { messages.message.first { it != null } }
            assertEquals<UiMessage?>(UiMessage.DisputeFailed, messages.message.value)
            assertEquals(listOf<Pair<Long, Long?>>(7L to null), server.disputes)
        }
}
