package de.gebites.server

import de.gebites.core.TrackPoint
import de.gebites.core.api.GpxRefusals
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.RegisterRequest
import de.gebites.core.geo.LocalProjection
import de.gebites.core.imports.Imports
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 60 * 60 * 1000L

/** Points of [points]' way, [stepMs] apart from [startMs]. */
internal fun timed(
    points: List<TrackPoint>,
    startMs: Long,
    stepMs: Long = 2_000,
): List<TrackPoint> = points.mapIndexed { i, p -> p.copy(tMs = startMs + i * stepMs) }

/** A GPX 1.1 file of one track segment of [points]. */
internal fun gpx(points: List<TrackPoint>): String =
    buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"test\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><trkseg>\n")
        for (p in points) {
            append("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><time>${Instant.ofEpochMilli(p.tMs)}</time></trkpt>\n")
        }
        append("</trkseg></trk></gpx>\n")
    }

/** The web app's views and the GPX preview, on the service. */
class WebViewTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }) }

    @After
    fun close() = service.close()

    private fun player(
        name: String,
        color: Int = 0,
    ): PlayerRow = assertNotNull(service.authenticate(service.register(RegisterRequest(name, color, "code")).token))

    private fun preview(
        player: PlayerRow,
        text: String,
    ) = service.gpxPreview(player, text.toByteArray())

    @Test
    fun runsTheServerFetchedSayWhereFrom() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val fetched = upload(square())
        val uploaded = upload(square(400.0).map { it.copy(tMs = it.tMs + HOUR) })
        service.upload(ann, fetched, Imports.SOURCE_POLAR)
        service.upload(ann, uploaded)
        val mine = assertNotNull(service.myView(ann).second).runs.associateBy { it.runId }
        assertEquals(Imports.SOURCE_POLAR, mine.getValue(fetched.id).source)
        assertNull(mine.getValue(uploaded.id).source)
        // Everybody sees it on the run
        assertEquals(Imports.SOURCE_POLAR, assertNotNull(service.runView(bob, fetched.id).body).source)
        assertNull(assertNotNull(service.runView(bob, uploaded.id).body).source)
    }

    @Test
    fun theMapShowsLandBadgesHoldersAndMyTracks() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val carl = player("Carl", 2)
        val run = upload(square())
        service.upload(ann, run)
        // A landmark in the middle of Ann's square, approved by two votes
        val p = LocalProjection(52.5, 13.4)
        val id = UUID.randomUUID().toString()
        service.proposeLandmark(bob, LandmarkProposal(id, "Old Mill", "windmill", p.lon(100.0), p.lat(100.0)))
        service.voteLandmark(ann, id, true)
        service.voteLandmark(carl, id, true)

        val map = assertNotNull(service.mapView(ann).second)
        assertEquals(1L, map.lastSeq)
        val land = map.lands.single()
        assertEquals(listOf(ann.id), land.owners)
        assertEquals(1L, land.lastGainSeq)
        assertEquals(40_000.0, land.areaM2, 400.0)
        val ring = land.polygons.single().single()
        assertEquals(ring.first(), ring.last())
        assertTrue(ring.flatten().all { it == round6(it) })
        assertEquals(listOf(ann.id), map.badges.single().owners)
        assertEquals(id, map.holders.single().landmarkId)
        assertEquals(listOf(ann.id), map.holders.single().owners)
        assertEquals(listOf("Ann", "Bob", "Carl"), map.players.map { it.name })
        assertEquals(listOf(id), map.landmarks.map { it.id })
        // Ann's own run only, simplified: the square's corners
        val line = map.tracks.getValue(run.id).single()
        assertEquals(5, line.size)
        assertEquals(line.first(), line.last())
        assertEquals(emptyMap(), assertNotNull(service.mapView(bob).second).tracks)
    }

    @Test
    fun aTrackIsALinePerSegment() {
        val points = square()
        val lines = trackLines(points, listOf(80))
        assertEquals(2, lines.size)
        assertEquals(listOf(round6(points[79].lon), round6(points[79].lat)), lines[0].last())
        assertEquals(listOf(round6(points[80].lon), round6(points[80].lat)), lines[1].first())
        // A segment of one point is no line
        assertEquals(1, trackLines(points, listOf(points.size - 1)).size)
    }

    @Test
    fun theTagChangesWithWhatTheAnswerShows() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (tag, map) = service.mapView(ann)
        assertNotNull(map)
        // The same answer: the same tag, and nothing computed for a known one
        assertEquals(tag, service.mapView(ann).first)
        assertEquals(tag to null, service.mapView(ann, setOf("\"other\"", tag)))
        // Another player sees other tracks and landmarks
        assertNotEquals(tag, service.mapView(bob).first)
        // A colour, a run, a deletion
        service.changeColor(bob, 3)
        val afterColor = service.mapView(ann).first
        assertNotEquals(tag, afterColor)
        val meTag = service.myView(ann).first
        val run = upload(square())
        service.upload(ann, run)
        val afterRun = service.mapView(ann).first
        assertNotEquals(afterColor, afterRun)
        assertNotEquals(meTag, service.myView(ann).first)
        service.deleteRun(ann, run.id)
        assertNotEquals(afterRun, service.mapView(ann).first)
        // A proposal of a landmark that expires: the time alone changes the answer
        val id = UUID.randomUUID().toString()
        service.proposeLandmark(bob, LandmarkProposal(id, "Old Mill", "windmill", 13.4, 52.5))
        val pending = service.mapView(ann).first
        now += 400 * 24 * HOUR
        assertNotEquals(pending, service.mapView(ann).first)
    }

    @Test
    fun myRunsAreTheRunsThatClaimedNewestFirst() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val square = upload(square())
        service.upload(ann, square)
        // No loop: no row, until its loop is closed by hand
        val late = upload(lateStart(dx = 1_000.0))
        service.upload(ann, late)
        val before = assertNotNull(service.myView(ann).second)
        assertEquals(listOf(square.id), before.runs.map { it.runId })
        // Listed apart, for the web app's "My runs"
        assertEquals(listOf(late.id), before.unclaimed.map { it.runId })
        assertEquals(late.startedAtMs, before.unclaimed.single().startedAtMs)
        service.closeRun(ann, late.id)
        service.upload(bob, upload(square(dx = 5_000.0)))

        val runs = assertNotNull(service.myView(ann).second).runs
        assertEquals(listOf(late.id, square.id), runs.map { it.runId })
        assertEquals(emptyList(), assertNotNull(service.myView(ann).second).unclaimed)
        val closed = runs[0]
        assertEquals(0.0, closed.claimM2)
        assertTrue(closed.closedM2 > 50_000.0)
        assertEquals(2L, closed.seq)
        val own = runs[1]
        assertEquals(1L to now, own.seq to own.acceptedAtMs)
        assertEquals(square.startedAtMs to square.endedAtMs, own.startedAtMs to own.endedAtMs)
        assertEquals(40_000.0, own.claimM2, 400.0)
        assertEquals(own.claimM2, own.gainedM2)
        assertEquals(0.0, own.closedM2)
        // Deleted: gone
        service.deleteRun(ann, square.id)
        assertEquals(listOf(late.id), assertNotNull(service.myView(ann).second).runs.map { it.runId })
    }

    @Test
    fun myRunsShareAsTheReplayedGroup() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val carl = player("Carl", 2)
        val a = upload(square())
        service.upload(ann, a)
        now += 60_000
        val b = upload(square(10.0))
        assertEquals(1L, service.upload(bob, b).jointWith)

        fun row(
            p: PlayerRow,
            runId: String,
        ) = assertNotNull(service.myView(p).second).runs.single { it.runId == runId }

        // The root lists its partner, with the land of its own claim they ran around too
        val root = row(ann, a.id)
        assertEquals(listOf(bob.id), root.sharedWith)
        assertTrue(root.sharedM2 > 30_000, "${root.sharedM2}")
        assertEquals(listOf(ann.id), row(bob, b.id).sharedWith)
        // Carl joins later: Bob's row names him too, Ann's both
        now += 60_000
        val c = upload(square(20.0))
        assertEquals(1L, service.upload(carl, c).jointWith)
        assertEquals(listOf(ann.id, carl.id), row(bob, b.id).sharedWith)
        assertTrue(row(bob, b.id).sharedM2 > 30_000)
        assertEquals(listOf(bob.id, carl.id), row(ann, a.id).sharedWith)
        // Bob disputes: his run counts as solo, the others still share
        service.voidLink(bob, 2)
        assertEquals(emptyList(), row(bob, b.id).sharedWith)
        assertEquals(0.0, row(bob, b.id).sharedM2)
        assertEquals(listOf(carl.id), row(ann, a.id).sharedWith)
        // Carl too: Ann's run is alone again
        service.voidLink(carl, 3)
        assertEquals(emptyList(), row(ann, a.id).sharedWith)
        assertEquals(0.0, row(ann, a.id).sharedM2)
        assertEquals(emptyList(), row(carl, c.id).sharedWith)
    }

    @Test
    fun aGpxFileIsReadAsThePhoneReadsIt() {
        val ann = player("Ann")
        val points = timed(square(), now - 2 * HOUR)
        val text = gpx(points)
        val preview = preview(ann, text)
        val run = assertNotNull(preview.run)
        assertNull(preview.refusal)
        val hash = Imports.sha256Hex(text.toByteArray())
        assertEquals(Imports.runId(Imports.KIND_GPX, ann.id, hash), run.id)
        assertTrue(run.imported)
        assertEquals(points.first().tMs to points.last().tMs, run.startedAtMs to run.endedAtMs)
        assertEquals(800.0, preview.distanceM, 5.0)
        assertEquals(run.endedAtMs - run.startedAtMs, preview.durationMs)
        assertNull(preview.rideKmh)
        assertNull(preview.overlapsRunId)
        // Nothing saved; the same file gives the same run, another player's another
        assertEquals(emptyMap(), assertNotNull(service.mapView(ann).second).tracks)
        assertEquals(preview, preview(ann, text))
        assertNotEquals(run.id, preview(player("Bob", 1), text).run?.id)
        assertEquals(false to false, preview.alreadyImported to preview.deletedBefore)
        // Uploaded, it claims; previewed again, it is known
        assertEquals(1L, service.upload(ann, run).claim?.seq)
        val known = preview(ann, text)
        assertEquals(run, known.run)
        assertEquals(true to false, known.alreadyImported to known.deletedBefore)
    }

    @Test
    fun aDeletedFileComesBackOnlyWhenAskedAgain() {
        val ann = player("Ann")
        val text = gpx(timed(square(), now - 2 * HOUR))
        val first = assertNotNull(preview(ann, text).run)
        service.upload(ann, first)
        service.deleteRun(ann, first.id)
        // Deleted: no run, until asked again
        val deleted = preview(ann, text)
        assertNull(deleted.run)
        assertNull(deleted.refusal)
        assertTrue(deleted.deletedBefore)
        val again = service.gpxPreview(ann, text.toByteArray(), again = true)
        val second = assertNotNull(again.run)
        assertTrue(again.deletedBefore)
        assertFalse(again.alreadyImported)
        val hash = Imports.sha256Hex(text.toByteArray())
        assertEquals(Imports.runId(Imports.KIND_GPX, ann.id, "$hash#1"), second.id)
        assertEquals(2L, service.upload(ann, second).claim?.seq)
        // Imported again and live: known, not deleted
        val known = preview(ann, text)
        assertEquals(second.id, known.run?.id)
        assertEquals(true to false, known.alreadyImported to known.deletedBefore)
        // Deleted twice: the next id
        service.deleteRun(ann, second.id)
        assertTrue(preview(ann, text).deletedBefore)
        val third = service.gpxPreview(ann, text.toByteArray(), again = true).run
        assertEquals(Imports.runId(Imports.KIND_GPX, ann.id, "$hash#2"), third?.id)
    }

    @Test
    fun aRideAndAnOverlapAreFlagged() {
        val ann = player("Ann")
        val recorded = upload(timed(square(), now - 3 * HOUR))
        service.upload(ann, recorded)
        // The same time on the watch, at 10 m/s
        val ride = preview(ann, gpx(timed(square(), now - 3 * HOUR, stepMs = 500)))
        assertEquals(36, ride.rideKmh)
        assertEquals(recorded.id, ride.overlapsRunId)
        // Hours later: no overlap
        assertNull(preview(ann, gpx(timed(square(), now - HOUR))).overlapsRunId)
        // The run of the file itself is no overlap
        val again = preview(ann, gpx(timed(square(), now - HOUR)))
        service.upload(ann, assertNotNull(again.run))
        assertNull(preview(ann, gpx(timed(square(), now - HOUR))).overlapsRunId)
        // Deleted runs do not count
        service.deleteRun(ann, recorded.id)
        assertNull(preview(ann, gpx(timed(square(), now - 3 * HOUR, stepMs = 500))).overlapsRunId)
    }

    @Test
    fun aFileOfARunImportedAnotherWayNamesThatRun() {
        val ann = player("Ann")
        val points = timed(square(), now - 3 * HOUR)
        val text = gpx(points)
        // Recorded by the phone: only the question, the watch's track may be wanted
        val recorded = upload(points)
        service.upload(ann, recorded)
        val asked = preview(ann, text)
        assertEquals(recorded.id to null, asked.overlapsRunId to asked.sameRunId)
        service.deleteRun(ann, recorded.id)
        // From Garmin: the same activity
        val fetched = upload(points).copy(imported = true)
        service.upload(ann, fetched, Imports.SOURCE_GARMIN)
        val same = preview(ann, text)
        assertEquals(fetched.id, same.sameRunId)
        assertNotEquals(fetched.id, same.run?.id)
        assertFalse(same.alreadyImported)
        // Not another player's, and not one deleted
        assertNull(preview(player("Bob", 1), text).sameRunId)
        service.deleteRun(ann, fetched.id)
        assertNull(preview(ann, text).sameRunId)
    }

    @Test
    fun filesThatGiveNoRunAreRefused() {
        val ann = player("Ann")
        assertEquals(GpxRefusals.UNREADABLE, preview(ann, "not a gpx file").refusal)
        assertEquals(GpxRefusals.TOO_OLD, preview(ann, gpx(timed(square(), now - Imports.MAX_AGE_MS - HOUR))).refusal)
        assertEquals(GpxRefusals.FROM_FUTURE, preview(ann, gpx(timed(square(), now + HOUR))).refusal)
        val untimed = gpx(square()).replace(Regex("<time>[^<]*</time>"), "")
        assertEquals(GpxRefusals.NO_TIMES, preview(ann, untimed).refusal)
        val empty = gpx(emptyList())
        assertEquals(GpxRefusals.NO_TRACK, preview(ann, empty).refusal)
        // Two fixes on the spot: the filter keeps one
        val one = gpx(timed(List(2) { square().first() }, now - HOUR))
        assertEquals(GpxRefusals.TOO_FEW_POINTS, preview(ann, one).refusal)
        val refused = preview(ann, "not a gpx file")
        assertNull(refused.run)
        assertEquals(0.0 to 0L, refused.distanceM to refused.durationMs)
    }
}
