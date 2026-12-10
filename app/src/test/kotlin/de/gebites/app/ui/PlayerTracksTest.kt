package de.gebites.app.ui

import de.gebites.app.run.squareLoop
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.VersionDto
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerTracksTest {
    private val points = squareLoop()
    private val line = listOf(points.last(), points.first())
    private val fetched = ArrayList<String>()
    private var serves = true
    private var answers = true
    private var closedOnServer = false
    private val local = HashMap<String, RecordedRun>()

    private fun tracks(capacity: Int = PlayerTracks.CACHE_SIZE) =
        PlayerTracks(
            meId = { "me" },
            localRun = { local[it] },
            serverServes = { serves },
            fetch = { id ->
                fetched += id
                if (answers) {
                    RunTrackDto(id, "p2", 0, 1, points, closingLine = if (closedOnServer) line else emptyList())
                } else {
                    null
                }
            },
            closeLineOf = { run -> listOf(run.points.last(), run.points.first()) },
            capacity = capacity,
        )

    private fun run(
        id: String,
        player: String = "p2",
        closed: Boolean = false,
    ) = PlayerTrackRun(id, player, 3, closed)

    @Test
    fun onlyAServerFromVersion080ServesTracks() {
        assertFalse(serverServesTracks(SyncData()))
        assertFalse(serverServesTracks(SyncData(serverVersion = VersionDto("0.7.0", "0.1.0"))))
        assertTrue(serverServesTracks(SyncData(serverVersion = VersionDto("0.8.0", "0.1.0"))))
        assertTrue(serverServesTracks(SyncData(serverVersion = VersionDto("1.0.0", "0.1.0"))))
    }

    @Test
    fun anOlderServerIsNeverAsked() =
        runBlocking {
            serves = false
            assertNull(tracks().load(run("r1")))
            assertTrue(fetched.isEmpty())
        }

    @Test
    fun aFetchedTrackIsKeptForTheLastRuns() =
        runBlocking {
            val t = tracks(capacity = 2)
            assertEquals(PlayerTrackUi("r1", 3, points, endedAtMs = 1), t.load(run("r1")))
            assertEquals(PlayerTrackUi("r1", 3, points, endedAtMs = 1), t.load(run("r1")))
            assertEquals(listOf("r1"), fetched)
            t.load(run("r2"))
            // r1 used last: r2 goes when r3 comes
            t.load(run("r1"))
            t.load(run("r3"))
            assertNull(t.cached("r2"))
            assertEquals(listOf("r1", "r2", "r3"), fetched)
            t.load(run("r1"))
            assertEquals(listOf("r1", "r2", "r3"), fetched)
        }

    @Test
    fun noAnswerDrawsNothingAndAsksAgainNextTime() =
        runBlocking {
            val t = tracks()
            answers = false
            assertNull(t.load(run("r1")))
            assertNull(t.cached("r1"))
            answers = true
            assertEquals(points, t.load(run("r1"))?.points)
            assertEquals(listOf("r1", "r1"), fetched)
        }

    @Test
    fun myOwnRunComesFromThisPhone() =
        runBlocking {
            val mine = RecordedRun("m1", 0, 1, 800.0, points, segmentStarts = listOf(5))
            local["m1"] = mine
            val t = tracks()
            assertEquals(PlayerTrackUi("m1", 3, points, listOf(5), endedAtMs = 1), t.known(run("m1", "me")))
            // Closed by hand: its line back from the replay
            assertEquals(line, t.load(run("m1", "me", closed = true))?.closeLine)
            // Not on this phone (another phone of mine): from the server
            assertEquals(points, t.load(run("m2", "me"))?.points)
            assertEquals(listOf("m2"), fetched)
        }

    @Test
    fun aRunClosedAfterItWasKeptIsAskedForItsLine() =
        runBlocking {
            val t = tracks()
            assertEquals(emptyList<TrackPoint>(), t.load(run("r1"))?.closeLine)
            closedOnServer = true
            assertEquals(line, t.load(run("r1", closed = true))?.closeLine)
            assertEquals(listOf("r1", "r1"), fetched)
        }
}
