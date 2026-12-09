package de.gebites.server

import de.gebites.core.api.RegisterRequest
import de.gebites.core.loop.LoopClosing
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Any player's run track: `GET /runs/{id}/track`. */
class RunTrackTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L

    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }) }

    @After
    fun close() = service.close()

    private fun player(
        name: String,
        color: Int,
    ): PlayerRow = assertNotNull(service.authenticate(service.register(RegisterRequest(name, color, "code")).token))

    private fun assertNoRun(id: String) {
        val e = assertFailsWith<ApiException> { service.runTrack(id) }
        assertEquals(404 to "no_run", e.status to e.code)
    }

    @Test
    fun anyPlayerGetsARunsTrackAsUploaded() {
        val ann = player("Ann", 0)
        val points = square()
        val run = upload(points).copy(segmentStarts = listOf(40))
        service.upload(ann, run)
        val track = service.runTrack(run.id)
        assertEquals(ann.id, track.playerId)
        assertEquals(run.id to points, track.runId to track.points)
        assertEquals(listOf(40), track.segmentStarts)
        assertEquals(run.startedAtMs to run.endedAtMs, track.startedAtMs to track.endedAtMs)
        assertTrue(track.closingLine.isEmpty())
    }

    @Test
    fun aRunWithoutALoopHasItsTrackToo() {
        val ann = player("Ann", 0)
        val run = upload(outAndBack())
        service.upload(ann, run)
        assertEquals(run.points, service.runTrack(run.id).points)
    }

    @Test
    fun aRunClosedByHandHasItsLineBack() {
        val ann = player("Ann", 0)
        val points = lateStart()
        val run = upload(points)
        service.upload(ann, run)
        // Not closed yet: no line
        assertTrue(service.runTrack(run.id).closingLine.isEmpty())
        service.closeRun(ann, run.id)
        val line = assertNotNull(LoopClosing.of(points).line)
        assertEquals(listOf(line.from, line.to), service.runTrack(run.id).closingLine)
        assertEquals(points.last(), line.from)
        assertEquals(points.first(), line.to)
    }

    @Test
    fun unknownAndDeletedRunsHaveNone() {
        val ann = player("Ann", 0)
        assertNoRun("nope")
        val run = upload(lateStart())
        service.upload(ann, run)
        service.closeRun(ann, run.id)
        service.deleteRun(ann, run.id)
        assertNoRun(run.id)
    }
}
