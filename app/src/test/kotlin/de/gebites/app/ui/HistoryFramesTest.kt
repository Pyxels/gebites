package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.LandmarkHolder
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
import kotlin.test.assertTrue

/** A frame for [key] with no newer key meanwhile. */
private suspend fun HistoryFrames.make(key: FrameKey) = make(key) { key }

class HistoryFramesTest {
    private val owners = Owners(listOf(PlayerDto("p1", "Ann", 0), PlayerDto("p2", "Bob", 1)), null)

    private val proj = LocalProjection(50.1, 8.6)

    // The same square, taken in turns: Ann after odd counts, Bob after even ones; a landmark inside it
    private val history =
        World
            .replay(
                (1L..10L).map { claimOf(it, playerId = if (it % 2 == 1L) "p1" else "p2") },
                checkpoints = CheckpointPolicy(every = 4),
                landmarks = listOf(LandmarkPoint("l1", proj.lon(100.0), proj.lat(100.0), 0)),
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

    @Test
    fun eachFrameHasTheLandmarkHoldersOfItsOwnClaims() =
        runBlocking {
            val landmark =
                LandmarkDto("l1", "L", "tower", proj.lon(100.0), proj.lat(100.0), "p3", 0, approvedAtMs = 0)
            val pending = LandmarkDto("l2", "P", "tower", proj.lon(900.0), proj.lat(900.0), "p3", 0)
            // Approved in the last sync, before the log was replayed with it: not shown rather than unheld
            val unknown = LandmarkDto("l3", "U", "tower", proj.lon(50.0), proj.lat(50.0), "p3", 0, approvedAtMs = 0)
            val landmarks = LandmarkHistory(history, listOf(landmark, pending, unknown))
            assertEquals(listOf("l1"), landmarks.shownAt(60_000))
            val frames = HistoryFrames { 0 }
            for (i in listOf(0, 3, 8, 1, 10)) {
                val frame = frames.make(FrameKey(history, i, owners, landmarks, landmarks.shownAt(60_000)))!!
                // The same holder the history up to the frame's claims gives, in the frame itself
                val expected = LandmarkHolder.of(history.landmarkHoldings(landmark.id, i), 0)
                assertEquals(expected, landmarks.holderAt(landmark, i))
                val key =
                    if (i == 0) {
                        null
                    } else if (i % 2 == 1) {
                        "p1"
                    } else {
                        "p2"
                    }
                assertEquals(key, expected?.owners?.key)
                val json = frame.landmarks.json
                if (key == null) assertTrue("\"key\"" !in json) else assertTrue("\"key\":\"$key\"" in json, json)
            }
            // The holdings were worked out once for all frames
            assertEquals(1, landmarks.builds)
            // Not approved by then: not drawn
            val before = frames.make(FrameKey(history, 4, owners, landmarks, emptyList()))!!
            assertEquals(LandmarkRender.EMPTY, before.landmarks)
        }

    @Test
    fun aFramesMarkersShowThePhotosAsOfItsTime() =
        runBlocking {
            val later = 1_000_000_000_000L
            val photo = LandmarkPhotoDto("c1", "p2", later, "pic")
            val landmark =
                LandmarkDto(
                    "l1",
                    "L",
                    "tower",
                    proj.lon(100.0),
                    proj.lat(100.0),
                    "p3",
                    0,
                    approvedAtMs = 0,
                    photos = listOf(photo),
                )
            val landmarks = LandmarkHistory(history, listOf(landmark))
            assertEquals(Long.MIN_VALUE, landmarks.photosAt(later - 1))
            assertEquals(later, landmarks.photosAt(later))
            assertEquals(later, landmarks.photosAt(Long.MAX_VALUE))
            val frames = HistoryFrames { 0 }

            fun frameAt(atMs: Long) =
                runBlocking {
                    frames.make(FrameKey(history, 10, owners, landmarks, listOf("l1"), landmarks.photosAt(atMs)))!!
                }
            // Bob holds it after all ten claims; his photo shows only from its time on
            assertEquals("p2", landmarks.holderAt(landmark, 10)?.owners?.key)
            assertTrue("-photo" !in frameAt(later - 1).landmarks.json)
            assertTrue("-photo" in frameAt(later).landmarks.json)
        }
}
