package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.RunMeta
import de.gebites.app.run.openSquare
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.app.run.squareWithSmallLoop
import de.gebites.app.run.thinLoop
import de.gebites.app.sync.SyncData
import de.gebites.app.ui.map.RunsRender
import de.gebites.app.world.ServerViews
import de.gebites.app.world.ServerWorld
import de.gebites.core.RecordedRun
import de.gebites.core.api.UploadResult
import de.gebites.core.geo.Areas
import de.gebites.core.loop.LoopDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardDataTest {
    @Test
    fun anOldResultsSmallLoopsAreNotCounted() {
        val cache = RunClaimCache()
        val run = runOf("small", squareWithSmallLoop())
        // As the server counted before: with the points at hand counted again, else as stored
        assertEquals(1, cache.syncedLoops(2, run))
        assertEquals(2, cache.syncedLoops(2, null))
        assertEquals(0, cache.syncedLoops(0, run))
        // Loops the server had stay loops, whatever the phone finds
        assertEquals(1, cache.syncedLoops(3, runOf("open", openSquare())))
    }

    @Test
    fun aRunWithOnlyAThinLoopHasNone() {
        val run = runOf("thin", thinLoop())
        assertEquals(1, LoopDetector.detect(run.points).size)
        val cache = RunClaimCache()
        val (loops, land) = cache.localClaim(run)
        assertEquals(0, loops)
        assertTrue(land.isEmpty)
        // And so from the cache
        assertEquals(0, cache.localClaim(run).first)
    }

    private fun run(
        id: String,
        startedAtMs: Long,
    ) = runOf(id, squareLoop()).copy(startedAtMs = startedAtMs)

    private fun meta(
        id: String,
        startedAtMs: Long,
    ) = RunMeta.of(run(id, startedAtMs))

    private fun noClaims() = MutableStateFlow(ServerWorld.UNKNOWN)

    /** The ids of the runs [render] draws, in its order. */
    private fun idsOf(render: RunsRender): List<String> =
        Json
            .parseToJsonElement(render.json)
            .jsonObject
            .getValue("features")
            .jsonArray
            .map {
                it.jsonObject
                    .getValue("properties")
                    .jsonObject
                    .getValue("id")
                    .jsonPrimitive.content
            }

    @Test
    fun theRunLinesAreMadeAnewOnlyWhenTheRunsDrawnChange() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val claims = noClaims()
            val up = meta("up", 1_000)
            val waiting = meta("waiting", 2_000)
            val syncData = MutableStateFlow(SyncData(results = mapOf("up" to UploadResult("up", 1))))
            val runs = MutableStateFlow(listOf(up, waiting))
            // The lines come from the metas: no run is read for them (the runs waiting preview no land here)
            val read = ArrayList<String>()
            val board =
                BoardData(
                    scope,
                    claims,
                    MutableStateFlow(null),
                    ServerViews.NONE,
                    syncData,
                    runs,
                    MutableStateFlow<Identity?>(null),
                    flowOf(true),
                    { 0L },
                    RunClaimCache(),
                ) { id ->
                    synchronized(read) { read += id }
                    null
                }

            suspend fun render(match: (RunsRender) -> Boolean) = withTimeout(10_000) { board.runsRender.first(match) }

            // Only the uploaded run is drawn
            val first = render { it.count == 1 }
            assertEquals(listOf("up"), idsOf(first))
            assertTrue(first.version > 0)

            // What leaves the lines as they are makes no new render: a sync's other news, a run refused, another one
            // waiting, and the runs read from disk again (the same lines in new objects)
            syncData.update { it.copy(lastNotifiedSeq = 5, rejected = mapOf("waiting" to "bad_run")) }
            val reread = up.copy(line = up.line.map { String(it.toCharArray()) }, distanceM = 1.0)
            runs.value = listOf(reread, waiting, meta("later", 3_000))
            assertNull(withTimeoutOrNull(300) { board.runsRender.first { it !== first } })

            // A second run uploaded: a new render with a newer version
            syncData.update { it.copy(results = it.results + ("later" to UploadResult("later", 1))) }
            val second = render { it.count == 2 }
            assertEquals(listOf("up", "later"), idsOf(second))
            assertTrue(second.version > first.version)

            // A run deleted: its line goes
            syncData.update { it.copy(results = it.results + ("up" to UploadResult("up", 1, deleted = true))) }
            val third = render { it.version > second.version }
            assertEquals(listOf("later"), idsOf(third))
            assertEquals(1, third.count)

            // The same run with another line (saved again): drawn anew
            val shorter = run("later", 3_000).let { it.copy(points = it.points.take(100)) }
            runs.update { all -> all.map { if (it.id == "later") RunMeta.of(shorter) else it } }
            val fourth = render { it.version > third.version }
            assertEquals(listOf("later"), idsOf(fourth))
            assertFalse(fourth.json == third.json)
            // The run drawn all along was never read: only runs still waiting are, for the land they would claim
            assertFalse("up" in synchronized(read) { read.toSet() })
            scope.cancel()
        }

    @Test
    fun runsDrawTheSameLinesWhenTheirPointsAndPausesMatch() {
        val a = run("a", 1_000)
        val b = run("b", 2_000)

        fun same(
            x: List<RecordedRun>,
            y: List<RecordedRun>,
        ) = sameLines(x.map(RunMeta::of), y.map(RunMeta::of))
        assertTrue(same(emptyList(), emptyList()))
        assertTrue(same(listOf(a, b), listOf(a, b)))
        // What does not show in the line: the distance, the times, where the run came from
        val other = a.copy(distanceM = 9.0, endedAtMs = 7, source = "garmin", points = a.points.map { it.copy() })
        assertTrue(same(listOf(other, b), listOf(a, b)))
        // What does: another run, one more or less, another order, other points, a pause
        assertFalse(same(listOf(a), listOf(b)))
        assertFalse(same(listOf(a), listOf(a, b)))
        assertFalse(same(listOf(a, b), listOf(a)))
        assertFalse(same(listOf(a, b), listOf(b, a)))
        assertFalse(same(listOf(a), listOf(a.copy(points = a.points.dropLast(1)))))
        assertFalse(same(listOf(a), listOf(a.copy(segmentStarts = listOf(10)))))
    }

    @Test
    fun theLandOfRunsNotUploadedYetIsWorkedOutOncePerRunFromItsFile() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val files =
                mutableMapOf(
                    "up" to run("up", 1_000),
                    "loop" to run("loop", 2_000),
                    // Closes no loop: a preview of no land
                    "open" to runOf("open", openSquare()).copy(startedAtMs = 3_000),
                    "lost" to run("lost", 4_000),
                )
            val unreadable = mutableSetOf("lost")
            val read = ArrayList<String>()

            fun readNow() = synchronized(read) { read.toList() }
            val syncData = MutableStateFlow(SyncData(results = mapOf("up" to UploadResult("up", 1))))
            val runs = MutableStateFlow(files.values.map(RunMeta::of))
            val cache = RunClaimCache()
            val board =
                BoardData(
                    scope,
                    noClaims(),
                    MutableStateFlow(null),
                    ServerViews.NONE,
                    syncData,
                    runs,
                    MutableStateFlow<Identity?>(null),
                    flowOf(true),
                    { 0L },
                    cache,
                ) { id ->
                    synchronized(read) { read += id }
                    files[id].takeUnless { id in unreadable }
                }

            suspend fun claims(match: (List<String>) -> Boolean) =
                withTimeout(10_000) { board.pendingClaims.first { all -> match(all.map { it.first.id }) } }

            // The runs waiting with their land; the one that cannot be read is left out, the uploaded one never read
            val first = claims { it == listOf("loop", "open") }
            assertEquals(40_000.0, Areas.m2(first[0].second), 2_000.0)
            assertTrue(first[1].second.isEmpty)
            assertEquals(listOf("loop", "open", "lost"), readNow())
            assertEquals(listOf(first[0].second, first[1].second), withTimeout(10_000) { board.pendingLand.first() })
            // Whoever looks at it again gets the same lands, with no run read again
            assertEquals(first, board.pendingClaims.first())
            assertEquals(3, readNow().size)

            // A sync's other news and the runs read from disk again (the same runs in new objects): nothing is read
            syncData.update { it.copy(lastNotifiedSeq = 5) }
            runs.value = files.values.map(RunMeta::of)
            assertNull(withTimeoutOrNull(300) { board.pendingClaims.first { it !== first } })
            assertEquals(3, readNow().size)

            // One more run waiting: only that one is read, and the one unreadable before is tried again
            files["new"] = run("new", 5_000)
            unreadable.clear()
            runs.value = files.values.map(RunMeta::of)
            val second = claims { it == listOf("loop", "open", "lost", "new") }
            assertEquals(listOf("loop", "open", "lost", "lost", "new"), readNow())
            assertTrue(second[0].second === first[0].second)

            // Uploaded: it leaves the runs waiting, and none is read for that
            syncData.update { it.copy(results = it.results + ("loop" to UploadResult("loop", 1))) }
            claims { it == listOf("open", "lost", "new") }
            assertEquals(5, readNow().size)
            scope.cancel()
        }
}
