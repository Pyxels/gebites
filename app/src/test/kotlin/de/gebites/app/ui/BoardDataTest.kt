package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.SyncData
import de.gebites.app.ui.map.RunsRender
import de.gebites.core.api.UploadResult
import de.gebites.core.territory.World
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
    private fun run(
        id: String,
        startedAtMs: Long,
    ) = runOf(id, squareLoop()).copy(startedAtMs = startedAtMs)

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
            val claims =
                MutableStateFlow(ClaimState(emptyList(), World().territory.snapshot(), emptyMap(), emptyList(), 0))
            val up = run("up", 1_000)
            val waiting = run("waiting", 2_000)
            val syncData = MutableStateFlow(SyncData(results = mapOf("up" to UploadResult("up", 1))))
            val runs = MutableStateFlow(listOf(up, waiting))
            val board =
                BoardData(
                    scope,
                    claims,
                    syncData,
                    runs,
                    MutableStateFlow<Identity?>(null),
                    flowOf(true),
                    { 0L },
                    RunClaimCache(),
                )

            suspend fun render(match: (RunsRender) -> Boolean) = withTimeout(10_000) { board.runsRender.first(match) }

            // Only the uploaded run is drawn
            val first = render { it.count == 1 }
            assertEquals(listOf("up"), idsOf(first))
            assertTrue(first.version > 0)

            // What leaves the lines as they are makes no new render: a sync's other news, a run refused, another one
            // waiting, and the runs read from disk again (the same lines in new objects)
            syncData.update { it.copy(lastNotifiedSeq = 5, rejected = mapOf("waiting" to "bad_run")) }
            val reread = up.copy(points = up.points.map { it.copy() }, distanceM = 1.0)
            runs.value = listOf(reread, waiting, run("later", 3_000))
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
            runs.update { all -> all.map { if (it.id == "later") it.copy(points = it.points.take(100)) else it } }
            val fourth = render { it.version > third.version }
            assertEquals(listOf("later"), idsOf(fourth))
            assertFalse(fourth.json == third.json)
            scope.cancel()
        }

    @Test
    fun runsDrawTheSameLinesWhenTheirPointsAndPausesMatch() {
        val a = run("a", 1_000)
        val b = run("b", 2_000)
        assertTrue(sameLines(emptyList(), emptyList()))
        assertTrue(sameLines(listOf(a, b), listOf(a, b)))
        // What does not show in the line: the distance, the times, where the run came from
        val other = a.copy(distanceM = 9.0, endedAtMs = 7, source = "garmin", points = a.points.map { it.copy() })
        assertTrue(sameLines(listOf(other, b), listOf(a, b)))
        // What does: another run, one more or less, another order, other points, a pause
        assertFalse(sameLines(listOf(a), listOf(b)))
        assertFalse(sameLines(listOf(a), listOf(a, b)))
        assertFalse(sameLines(listOf(a, b), listOf(a)))
        assertFalse(sameLines(listOf(a, b), listOf(b, a)))
        assertFalse(sameLines(listOf(a), listOf(a.copy(points = a.points.dropLast(1)))))
        assertFalse(sameLines(listOf(a), listOf(a.copy(segmentStarts = listOf(10)))))
    }
}
