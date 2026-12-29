package de.gebites.app.ui

import de.gebites.app.sync.SyncData
import de.gebites.core.api.PlayerDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FollowControllerTest {
    private val me = PlayerDto("p1", "Ann", 0)
    private val bob = PlayerDto("p2", "bob", 1)
    private val cleo = PlayerDto("p3", "Cleo", 2)
    private val dan = PlayerDto("p4", "Dan", 3)
    private val everyone = setOf("p2", "p3", "p4")

    private val data = MutableStateFlow(SyncData(follows = mapOf("p3" to 1L), followsNew = false))
    private val owners = MutableStateFlow(Owners(listOf(cleo, dan, me, bob), me))
    private val sent = ArrayList<Pair<String, FollowTap>>()

    /** The server's answers, one per tap sent. */
    private val answers = Channel<Boolean>(Channel.UNLIMITED)
    private var notificationsOn = true

    private fun player(
        id: String,
        on: Boolean,
    ) = FollowTap.Player(id, on)

    private fun withFollow(block: suspend (FollowController, MessageController) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val messages = MessageController(scope)
            val follow =
                FollowController(scope, data, owners, messages, { notificationsOn }) { account, tap ->
                    sent += account to tap
                    answers.receive().also { if (it) take(tap) }
                }
            withTimeout(5_000) { block(follow, messages) }
            scope.cancel()
        }

    /** What the server and the sync engine do with a [tap] taken. */
    private fun take(tap: FollowTap) {
        val known = data.value.follows.orEmpty()
        data.value =
            when (tap) {
                is FollowTap.Player -> {
                    data.value.copy(follows = if (tap.on) known + (tap.id to 2L) else known - tap.id)
                }

                is FollowTap.Everyone -> {
                    data.value.copy(
                        follows = if (tap.on) everyone.associateWith { 2L } else emptyMap(),
                    )
                }

                is FollowTap.NewPlayers -> {
                    data.value.copy(followsNew = tap.on)
                }
            }
    }

    private suspend fun FollowController.players() = follows.first()?.players

    /** Waits until [n] taps were sent and the last was answered. */
    private suspend fun settled(n: Int) {
        while (sent.size < n || !answers.isEmpty) yield()
        repeat(5) { yield() }
    }

    @Test
    fun theBellTurnsAtOnceAndStaysOnceTheServerTookIt() =
        withFollow { follow, messages ->
            follow.set(player("p2", true))
            assertEquals(setOf("p2", "p3"), follow.players())
            answers.send(true)
            assertEquals(UiMessage.Following("bob"), messages.message.first { it != null })
            assertEquals(setOf("p2", "p3"), follow.players())
            assertEquals(listOf<Pair<String, FollowTap>>("p1" to player("p2", true)), sent)
        }

    @Test
    fun theBellTurnsBackWhenTheServerDidNotTakeIt() =
        withFollow { follow, messages ->
            follow.set(player("p3", false))
            assertEquals(emptySet(), follow.players())
            answers.send(false)
            assertEquals(UiMessage.FollowFailed, messages.message.first { it != null })
            assertEquals(setOf("p3"), follow.players())
        }

    @Test
    fun aTapBackBeforeTheAnswerIsSentAfterIt() =
        withFollow { follow, messages ->
            follow.set(player("p2", true))
            yield()
            follow.set(player("p2", false))
            assertEquals(setOf("p3"), follow.players())
            answers.send(true)
            answers.send(true)
            settled(2)
            assertEquals(listOf<FollowTap>(player("p2", true), player("p2", false)), sent.map { it.second })
            assertEquals(setOf("p3"), follow.players())
            assertNull(messages.message.value)
        }

    @Test
    fun aTapBackBeforeAFailureSaysNothing() =
        withFollow { follow, messages ->
            follow.set(player("p2", true))
            follow.set(player("p2", false))
            answers.send(false)
            settled(1)
            assertEquals(setOf("p3"), follow.players())
            assertNull(messages.message.value)
        }

    @Test
    fun quickTapsOnEveryoneAndOnePlayerHoldInTheirOrder() =
        withFollow { follow, messages ->
            follow.set(FollowTap.Everyone(true))
            assertTrue(follow.follows.first()!!.everyone(listOf(bob, cleo, dan)))
            follow.set(player("p2", false))
            follow.set(FollowTap.NewPlayers(true))
            val shown = FollowsUi(setOf("p3", "p4"), true)
            assertEquals(shown, follow.follows.first())
            repeat(3) {
                answers.send(true)
                settled(it + 1)
                // The same while each answer comes in
                assertEquals(shown, follow.follows.first())
            }
            assertEquals(setOf("p3", "p4"), data.value.follows?.keys)
            // Everyone does not hold any more
            assertNull(messages.message.value)
            follow.set(player("p2", true))
            answers.send(true)
            settled(4)
            assertTrue(follow.follows.first()!!.everyone(listOf(bob, cleo, dan)))
            follow.set(FollowTap.Everyone(false))
            assertEquals(FollowsUi(emptySet(), true), follow.follows.first())
        }

    @Test
    fun aFailureDropsWhatStillWaits() =
        withFollow { follow, messages ->
            follow.set(FollowTap.Everyone(true))
            follow.set(player("p3", false))
            answers.send(false)
            assertEquals(UiMessage.FollowFailed, messages.message.first { it != null })
            assertEquals(FollowsUi(setOf("p3"), false), follow.follows.first())
            assertEquals(1, sent.size)
            // And the next tap goes through
            follow.set(FollowTap.Everyone(true))
            answers.send(true)
            assertEquals(UiMessage.FollowingEveryone, messages.message.first { it == UiMessage.FollowingEveryone })
            assertEquals(everyone, follow.players())
        }

    @Test
    fun whatTheAccountBeforeAskedForIsForgotten() =
        withFollow { follow, messages ->
            follow.set(FollowTap.Everyone(true))
            follow.set(player("p3", false))
            yield()
            owners.value = Owners(listOf(cleo, dan, me, bob), cleo)
            data.value = SyncData(follows = mapOf("p1" to 1L), followsNew = false)
            assertEquals(setOf("p1"), follow.players())
            follow.set(player("p2", true))
            assertEquals(setOf("p1", "p2"), follow.players())
            yield()
            answers.send(false)
            assertEquals(UiMessage.FollowFailed, messages.message.first { it != null })
            assertEquals(
                listOf<Pair<String, FollowTap>>("p1" to FollowTap.Everyone(true), "p3" to player("p2", true)),
                sent,
            )
            assertEquals(setOf("p1"), follow.players())
        }

    @Test
    fun nothingIsPromisedWhileNotificationsAreOff() =
        withFollow { follow, messages ->
            notificationsOn = false
            messages.show(UiMessage.NotificationsOff)
            follow.set(player("p2", true))
            answers.send(true)
            settled(1)
            assertEquals(2, data.value.follows?.size)
            assertEquals(UiMessage.NotificationsOff, messages.message.value)
        }

    @Test
    fun anOlderServerHasNoBell() =
        withFollow { follow, _ ->
            data.value = SyncData()
            follow.set(player("p2", true))
            assertNull(follow.follows.first())
            assertEquals(emptyList(), sent)
        }

    @Test
    fun theOthersAreListedByNameAndEveryoneNeedsThemAll() {
        val others = listOf(dan, cleo, me, bob).others("p1")
        assertEquals(listOf(bob, cleo, dan), others)
        assertTrue(FollowsUi(everyone).everyone(others))
        assertFalse(FollowsUi(everyone - "p4").everyone(others))
        // Alone: there is no everyone
        assertFalse(FollowsUi(emptySet()).everyone(emptyList()))
    }
}
