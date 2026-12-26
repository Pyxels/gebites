package de.gebites.app.ui

import de.gebites.app.sync.SyncData
import de.gebites.core.api.PlayerDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FollowControllerTest {
    private val data = MutableStateFlow(SyncData(follows = mapOf("p3" to 1L)))
    private val sent = ArrayList<Pair<String, Boolean>>()
    private val answer = CompletableDeferred<Boolean>()
    private var notificationsOn = true

    private fun withFollow(block: suspend (FollowController, MessageController) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val messages = MessageController(scope)
            val owners = MutableStateFlow(Owners(listOf(PlayerDto("p2", "Bob", 1)), null))
            val follow =
                FollowController(scope, data, owners, messages, { notificationsOn }) { id, on ->
                    sent += id to on
                    answer.await().also { ok ->
                        val known = data.value.follows.orEmpty()
                        if (ok) data.value = SyncData(follows = if (on) known + (id to 2L) else known - id)
                    }
                }
            withTimeout(5_000) { block(follow, messages) }
            scope.cancel()
        }

    @Test
    fun theBellTurnsAtOnceAndStaysOnceTheServerTookIt() =
        withFollow { follow, messages ->
            follow.set("p2", true)
            assertEquals(setOf("p2", "p3"), follow.follows.first())
            answer.complete(true)
            assertEquals(UiMessage.Following("Bob"), messages.message.first { it != null })
            assertEquals(setOf("p2", "p3"), follow.follows.first())
            assertEquals(listOf("p2" to true), sent)
        }

    @Test
    fun theBellTurnsBackWhenTheServerDidNotTakeIt() =
        withFollow { follow, messages ->
            follow.set("p3", false)
            assertEquals(emptySet(), follow.follows.first())
            answer.complete(false)
            assertEquals(UiMessage.FollowFailed, messages.message.first { it != null })
            assertEquals(setOf("p3"), follow.follows.first())
        }

    @Test
    fun aTapBackBeforeTheAnswerIsSentAfterIt() =
        withFollow { follow, messages ->
            follow.set("p2", true)
            yield()
            follow.set("p2", false)
            assertEquals(setOf("p3"), follow.follows.first())
            answer.complete(true)
            while (sent.size < 2 || data.value.follows?.keys != setOf("p3")) yield()
            assertEquals(listOf("p2" to true, "p2" to false), sent)
            assertEquals(setOf("p3"), follow.follows.first())
            assertNull(messages.message.value)
        }

    @Test
    fun nothingIsPromisedWhileNotificationsAreOff() =
        withFollow { follow, messages ->
            notificationsOn = false
            messages.show(UiMessage.NotificationsOff)
            follow.set("p2", true)
            answer.complete(true)
            follow.follows.first { data.value.follows?.size == 2 }
            assertEquals(UiMessage.NotificationsOff, messages.message.value)
        }

    @Test
    fun anOlderServerHasNoBell() =
        withFollow { follow, _ ->
            data.value = SyncData()
            follow.set("p2", true)
            assertNull(follow.follows.first())
            assertEquals(emptyList(), sent)
        }
}
