package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.core.api.PlayerDto
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A frame for [key] with no newer key meanwhile. */
private suspend fun HistoryFrames.make(key: FrameKey) = make(key) { key }

class HistoryFramesTest {
    private val owners = Owners(listOf(PlayerDto("p1", "Ann", 0), PlayerDto("p2", "Bob", 1)), null)

    // The same square, taken in turns: Ann after odd counts, Bob after even ones
    private val history =
        World
            .replay(
                (1L..10L).map { claimOf(it, playerId = if (it % 2 == 1L) "p1" else "p2") },
                checkpoints = CheckpointPolicy(every = 4),
            ).history()

    private fun holder(frame: HistoryFrame?) =
        frame!!
            .render.territory.byOwner.keys
            .single()

    @Test
    fun aFrameIsTheLandAfterItsClaims() =
        runBlocking {
            var version = 0L
            val frames = HistoryFrames { ++version }
            val three = frames.make(FrameKey(history, 3, owners))
            assertEquals(3, three!!.index)
            assertEquals(OwnerSet.solo("p1"), holder(three))
            assertEquals(1, three.render.version)
            // Back and forth with one cursor
            assertEquals(OwnerSet.solo("p2"), holder(frames.make(FrameKey(history, 8, owners))))
            assertEquals(OwnerSet.solo("p1"), holder(frames.make(FrameKey(history, 1, owners))))
            assertEquals(
                0,
                frames
                    .make(FrameKey(history, 0, owners))!!
                    .render.territory.byOwner.size,
            )
        }

    @Test
    fun aFrameGoesStraightToTheNewestTimeAndIsNotMadeTwice() =
        runBlocking {
            val frames = HistoryFrames { 0 }
            val newest = FrameKey(history, 7, owners)
            val frame = frames.make(FrameKey(history, 2, owners)) { newest }!!
            assertEquals(7, frame.index)
            assertEquals(OwnerSet.solo("p1"), holder(frame))
            // The newest was drawn already: the conflated key that follows is skipped
            assertNull(frames.make(FrameKey(history, 7, owners)) { newest })
            // After leaving history it is made again
            frames.reset()
            assertEquals(7, frames.make(FrameKey(history, 7, owners))!!.index)
        }

    @Test
    fun aFrameIsGivenUpWhenHistoryClosesOrTheLogChanges() =
        runBlocking {
            val frames = HistoryFrames { 0 }
            val other =
                World
                    .replay(listOf(claimOf(1)), checkpoints = CheckpointPolicy())
                    .history()
            // The newest key is of another history: not followed
            assertNull(frames.make(FrameKey(history, 2, owners)) { FrameKey(other, 1, owners) })
            // Closed while it is made, after its first step from the checkpoint at 8 (no newest key any more)
            var calls = 0
            val key = FrameKey(history, 9, owners)
            assertNull(frames.make(key) { if (++calls < 2) key else null })
            // Not counted as made: asked again, it is made
            assertEquals(9, frames.make(key) { key }!!.index)
        }

    @Test
    fun framesAreNullOnceHistoryCloses() =
        runBlocking {
            val shown = MutableStateFlow(true)
            val keys = MutableStateFlow(FrameKey(history, 5, owners))
            val seen = MutableStateFlow<List<HistoryFrame?>>(emptyList())
            val job = launch { historyFrames(shown, keys, { 0 }, 0).collect { f -> seen.update { it + f } } }
            withTimeout(5_000) { seen.first { list -> list.lastOrNull() != null } }
            assertEquals(5, seen.value.last()!!.index)
            shown.value = false
            withTimeout(5_000) { seen.first { list -> list.size > 2 && list.last() == null } }
            // Reopened: null first (no old frame), then a new one
            val before = seen.value.size
            shown.value = true
            withTimeout(5_000) { seen.first { list -> list.size > before + 1 } }
            assertNull(seen.value[before])
            assertEquals(5, seen.value.last()!!.index)
            job.cancel()
        }
}
