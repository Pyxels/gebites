package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.world.Fetched
import de.gebites.app.world.TestServer
import de.gebites.app.world.replayed
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HistoryFramesTest {
    private val owners = Owners(listOf(PlayerDto("p1", "Ann", 0), PlayerDto("p2", "Bob", 1)), null)

    private val proj = LocalProjection(50.1, 8.6)
    private val t0 = 1_000_000 * MS_PER_MINUTE

    private fun at(seq: Long) = t0 + seq * MS_PER_MINUTE

    private fun landmark(
        id: String,
        approvedAtMs: Long?,
        photos: List<LandmarkPhotoDto> = emptyList(),
    ) = LandmarkDto(
        id,
        id,
        "tower",
        proj.lon(100.0),
        proj.lat(100.0),
        "p3",
        0,
        approvedAtMs = approvedAtMs,
        photos = photos,
    )

    // The same square, taken in turns, one claim a minute: Ann after odd counts, Bob after even ones
    private fun server(landmarks: List<LandmarkDto> = listOf(landmark("l1", t0))) =
        TestServer(
            replayed(
                (1L..10L).map { claimOf(it, playerId = if (it % 2 == 1L) "p1" else "p2", acceptedAtMs = at(it)) },
                landmarks = landmarks,
            ),
            landmarks = landmarks,
        )

    private fun frame(
        server: TestServer,
        atMs: Long,
        landmarks: List<LandmarkDto> = listOf(landmark("l1", t0)),
    ): HistoryFrame {
        val past = LandmarkPast(landmarks)
        val spot = FrameSpot.of(server.world.historyIndex, past, atMs)
        val key = FrameKey(spot, owners, past, past.shownAt(atMs), past.photosAt(atMs))
        return HistoryFrame.of(key, FrameLand.of(server.frameAt(spot.seq, spot.atMs)), 1)
    }

    @Test
    fun everyFrameIsTheLandAndTheHoldersTheReplayGives() {
        val server = server()
        val history = server.state.history
        for (seq in 0L..10L) {
            val frame = frame(server, if (seq == 0L) t0 else at(seq))
            assertEquals(seq, frame.seq)
            assertEquals(
                history.territoryAt(seq.toInt()).byOwner.keys,
                frame.render.lands.byOwner.keys,
            )
            val expected = LandmarkHolder.of(history.landmarkHoldings("l1", seq.toInt()), t0)
            assertEquals(expected, frame.holders["l1"])
            val json = frame.landmarks.json
            if (seq ==
                0L
            ) {
                assertTrue("\"key\"" !in json)
            } else {
                assertTrue("\"key\":\"${expected?.owners?.key}\"" in json)
            }
        }
    }

    @Test
    fun aSpotIsTheClaimAndTheLastApprovalAfterIt() {
        val index = server().world.historyIndex
        val past = LandmarkPast(listOf(landmark("a", at(3) + 30_000), landmark("b", at(40)), landmark("no", null)))
        assertEquals(FrameSpot(0), FrameSpot.of(index, past, t0))
        // Approved within the minute the claim shows from: with it
        assertEquals(FrameSpot(3), FrameSpot.of(index, past, at(3)))
        assertEquals(FrameSpot(10), FrameSpot.of(index, past, at(39)))
        // Later on: its own spot, the same for every minute from then on
        assertEquals(FrameSpot(10, at(40)), FrameSpot.of(index, past, at(40)))
        assertEquals(FrameSpot(10, at(40)), FrameSpot.of(index, past, at(99)))
        assertEquals(listOf("a"), past.shownAt(at(39)))
        assertEquals(listOf("a", "b"), past.shownAt(at(40)))
    }

    @Test
    fun aFramesMarkersShowThePhotosAsOfItsTime() {
        val later = at(30)
        val landmarks = listOf(landmark("l1", t0, listOf(LandmarkPhotoDto("c1", "p2", later, "pic"))))
        val past = LandmarkPast(landmarks)
        assertEquals(Long.MIN_VALUE, past.photosAt(later - 1))
        assertEquals(later, past.photosAt(later))
        val server = server(landmarks)
        // Bob holds it after all ten claims; his photo shows only from its time on
        assertEquals(OwnerSet.solo("p2"), frame(server, at(29), landmarks).holders["l1"]?.owners)
        assertTrue("-photo" !in frame(server, at(29), landmarks).landmarks.json)
        assertTrue("-photo" in frame(server, later, landmarks).landmarks.json)
        // Not approved by then: not drawn
        assertEquals(LandmarkRender.EMPTY, frame(server, t0, listOf(landmark("l1", at(5)))).landmarks)
    }

    @Test
    fun aMomentIsAskedForOnceAndAgainOnlyAfterNoAnswer() =
        runBlocking {
            val server = server()
            val scope = CoroutineScope(Dispatchers.Default + Job())
            val cache = FrameCache(scope, server, capacity = 2)
            assertIs<Fetched.Ok<FrameLand>>(cache.get(FrameSpot(3)))
            cache.get(FrameSpot(3))
            assertEquals(listOf("history 3"), server.asked)
            server.offline = true
            assertEquals(Fetched.Failed, cache.get(FrameSpot(4)))
            server.offline = false
            assertIs<Fetched.Ok<FrameLand>>(cache.get(FrameSpot(4)))
            assertEquals(listOf("history 3", "history 4", "history 4"), server.asked)
            // The least used one goes
            cache.get(FrameSpot(5))
            cache.get(FrameSpot(4))
            cache.get(FrameSpot(3))
            assertEquals(listOf("history 5", "history 3"), server.asked.drop(3))
            scope.cancel()
        }

    @Test
    fun offlineHistoryKeepsWhatItShowsAndSaysSoOnce() =
        runBlocking<Unit> {
            val server = server()
            val job = Job()
            val scope = CoroutineScope(coroutineContext + job)
            try {
                val world = MutableStateFlow(server.world)
                val clock = { at(60) }
                var told = 0
                val c = HistoryController(scope, clock, { world.value.historyIndex }, { true })
                val view =
                    HistoryView(
                        scope,
                        c,
                        world,
                        flowOf(listOf(landmark("l1", t0))),
                        MutableStateFlow(owners),
                        server,
                        { 1L },
                        { told++ },
                        clock,
                    )
                assertNull(view.frame.value)
                c.open()
                withTimeout(10_000) { view.frame.first { it?.seq == 10L } }
                server.offline = true
                c.scrubTo(at(4))
                withTimeout(10_000) { while (told == 0) delay(5) }
                c.scrubTo(at(3))
                delay(300)
                assertEquals(10L, assertNotNull(view.frame.value).seq)
                assertEquals(1, told)
                // Opened again it says so again
                c.close()
                withTimeout(10_000) { view.shown.first { !it } }
                delay(100)
                c.open()
                withTimeout(10_000) { while (told == 1) delay(5) }
                delay(300)
                assertEquals(2, told)
                // Back online the next move shows its land
                server.offline = false
                c.scrubTo(at(2))
                withTimeout(10_000) { view.frame.first { it?.seq == 2L } }
                // Closed: no frame left for the next time
                c.close()
                withTimeout(10_000) { view.frame.first { it == null } }
            } finally {
                job.cancel()
            }
        }
}
