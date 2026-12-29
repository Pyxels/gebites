package de.gebites.app.ui

import de.gebites.app.sync.ReactOutcome
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.landmark.Reaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReactionControllerTest {
    private val me = PlayerDto("p1", "Ann", 0)
    private val bob = PlayerDto("p2", "Bob", 1)
    private val cleo = PlayerDto("p3", "Cleo", 2)
    private val owners = MutableStateFlow(Owners(listOf(me, bob, cleo), me))
    private val known = MutableStateFlow<List<PhotoReactionsDto>?>(listOf(dto("p2" to "heart")))
    private val sent = ArrayList<Pair<String, Reaction?>>()

    /** The server's answers, one per tap sent. */
    private val answers = Channel<ReactOutcome>(Channel.UNLIMITED)

    private fun dto(vararg reactions: Pair<String, String?>) =
        PhotoReactionsDto("pic", reactions.mapIndexed { i, (id, emoji) -> PhotoReactionDto(i + 1L, id, emoji) })

    private fun withReactions(block: suspend (ReactionController, MessageController) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val messages = MessageController(scope)
            val c =
                ReactionController(scope, known, owners, messages) { account, _, reaction ->
                    sent += account to reaction
                    answers.receive().also { if (it == ReactOutcome.Ok) take(account, reaction) }
                }
            withTimeout(5_000) { block(c, messages) }
            scope.cancel()
        }

    /** What the server and the sync engine do with a tap taken. */
    private fun take(
        account: String,
        reaction: Reaction?,
    ) {
        known.value =
            known.value?.map { of ->
                val others = of.reactions.filter { it.playerId != account }
                of.copy(reactions = others + listOfNotNull(reaction?.let { PhotoReactionDto(9, account, it.key) }))
            }
    }

    private suspend fun settle() = repeat(10) { yield() }

    /** "heart: Bob, clap: me" as the chips show it. */
    private suspend fun ReactionController.shown(): String? {
        settle()
        return reactions.value?.of("pic")?.joinToString {
            "${it.reaction.key}: ${it.players.joinToString("+") { p -> p.name ?: "me" }}"
        }
    }

    @Test
    fun aTapShowsAtOnceAnotherChangesItAndTheSameTakesItBack() =
        withReactions { c, messages ->
            c.tap("pic", Reaction.HEART)
            assertEquals("heart: me+Bob", c.shown())
            answers.send(ReactOutcome.Ok)
            assertEquals("heart: me+Bob", c.shown())
            c.tap("pic", Reaction.CLAP)
            assertEquals("heart: Bob, clap: me", c.shown())
            answers.send(ReactOutcome.Ok)
            settle()
            c.tap("pic", Reaction.CLAP)
            assertEquals("heart: Bob", c.shown())
            answers.send(ReactOutcome.Ok)
            assertEquals("heart: Bob", c.shown())
            assertEquals(listOf("p1" to Reaction.HEART, "p1" to Reaction.CLAP, "p1" to null), sent)
            assertNull(messages.message.value)
        }

    @Test
    fun ofQuickTapsTheLastIsWhatTheServerEndsUpWith() =
        withReactions { c, _ ->
            c.tap("pic", Reaction.FIRE)
            settle()
            c.tap("pic", Reaction.WOW)
            c.tap("pic", Reaction.CLAP)
            answers.send(ReactOutcome.Ok)
            // The answer to the first tap must not show
            assertEquals("heart: Bob, clap: me", c.shown())
            answers.send(ReactOutcome.Ok)
            assertEquals("heart: Bob, clap: me", c.shown())
            assertEquals(listOf<Reaction?>(Reaction.FIRE, Reaction.CLAP), sent.map { it.second })
        }

    @Test
    fun aRefusedTapTurnsBackWithANoticeAndTheNextGoesOutAgain() =
        withReactions { c, messages ->
            c.tap("pic", Reaction.FIRE)
            answers.send(ReactOutcome.Offline)
            assertEquals("heart: Bob", c.shown())
            assertEquals(UiMessage.Offline, messages.message.value)
            c.tap("pic", Reaction.FIRE)
            answers.send(ReactOutcome.Refused("no_photo"))
            settle()
            assertEquals(UiMessage.ReactionPhotoGone, messages.message.value)
            c.tap("pic", Reaction.FIRE)
            answers.send(ReactOutcome.Ok)
            assertEquals("heart: Bob, fire: me", c.shown())
        }

    @Test
    fun aTapTakenBackBeforeItFailedSaysNothing() =
        withReactions { c, messages ->
            c.tap("pic", Reaction.FIRE)
            settle()
            c.tap("pic", Reaction.FIRE)
            answers.send(ReactOutcome.Offline)
            assertEquals("heart: Bob", c.shown())
            assertNull(messages.message.value)
        }

    @Test
    fun aTapOfTheAccountBeforeTouchesNothingOfTheNext() =
        withReactions { c, messages ->
            c.tap("pic", Reaction.FIRE)
            settle()
            owners.value = Owners(listOf(me, bob, cleo), cleo)
            assertEquals("heart: Bob", c.shown())
            c.tap("pic", Reaction.WOW)
            answers.send(ReactOutcome.Ok)
            assertEquals("heart: Bob, wow: me", c.shown())
            assertEquals(listOf<Pair<String, Reaction?>>("p1" to Reaction.FIRE, "p3" to Reaction.WOW), sent)
            assertNull(messages.message.value)
        }

    @Test
    fun takenBackAndUnknownOnesDoNotShowAndAnOlderServerShowsNone() =
        withReactions { c, _ ->
            known.value = listOf(dto("p3" to "clap", "p2" to null, "p1" to "clap", "p4" to "rocket"))
            assertEquals("clap: me+Cleo", c.shown())
            assertEquals(emptyList(), c.reactions.value?.of("other"))
            known.value = null
            assertNull(c.shown())
            c.tap("pic", Reaction.FIRE)
            settle()
            assertEquals(emptyList(), sent)
        }
}
