package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.api.UploadResult
import de.gebites.core.territory.World
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val DAY = 86_400_000L

class MyRunsTest {
    /** 2026-12-06 12:00 UTC */
    private val now = 1_796_558_400_000L

    private fun run(
        id: String,
        startedAtMs: Long,
        source: String? = null,
    ) = RecordedRun(id, startedAtMs, startedAtMs + 1_000, 1_500.0, squareLoop(), source = source)

    @Test
    fun newestFirstWithStatusLandAndDelete() {
        val claim = claimOf(7, runId = "up", acceptedAtMs = now - DAY)
        val world = World.replay(listOf(claim))
        val claims = ClaimState(listOf(claim), world.territory.snapshot(), world.effects, world.timeline, 1)
        val data =
            SyncData(
                results =
                    mapOf(
                        "up" to UploadResult("up", 1, claim, claimM2 = 1.0),
                        "old" to UploadResult("old", 0, acceptedAtMs = now - 8 * DAY),
                        "gone" to UploadResult("gone", 0, deleted = true),
                        "legacy" to UploadResult("legacy", 0),
                    ),
                rejected = mapOf("bad" to "stale_import"),
            )
        val runs =
            listOf(
                run("old", now - 9 * DAY),
                run("up", now - 2 * DAY, "gpx"),
                run("pending", now - DAY, "health_connect"),
                run("gone", now - 3 * DAY),
                run("bad", now - 4 * DAY),
                run("legacy", now - 5 * DAY),
            )
        val rows = buildMyRuns(runs, data, claims, now, deleting = setOf("pending")).associateBy { it.runId }
        assertEquals(
            listOf("pending", "up", "gone", "bad", "legacy", "old"),
            buildMyRuns(runs, data, claims, now).map { it.runId },
        )
        rows.getValue("up").let {
            assertEquals(RunStatus.Uploaded, it.status)
            assertEquals(RunSource.Gpx, it.source)
            // The replayed effect, not the upload's answer
            assertEquals(world.effects.getValue(7).claimM2, it.claimM2)
            assertEquals(true, it.deletable)
        }
        rows.getValue("pending").let {
            assertEquals(RunStatus.Pending, it.status)
            assertEquals(RunSource.HealthConnect, it.source)
            assertNull(it.claimM2)
            assertEquals(true, it.deletable)
            assertEquals(true, it.deleting)
        }
        // No loop: nothing claimed; 8 days after the upload: too late
        assertEquals(0.0, rows.getValue("old").claimM2)
        assertEquals(false, rows.getValue("old").deletable)
        assertEquals(RunStatus.Deleted, rows.getValue("gone").status)
        assertEquals(false, rows.getValue("gone").deletable)
        assertEquals(RunStatus.Rejected, rows.getValue("bad").status)
        assertEquals(true, rows.getValue("bad").deletable)
        assertEquals(RunSource.Recorded, rows.getValue("legacy").source)
        // An older server did not say when: the server decides
        assertEquals(true, rows.getValue("legacy").deletable)
    }

    @Test
    fun aFinishedSeasonClosesTheWindow() {
        // 2026-12-01 12:00 UTC
        val dec1 = 1_796_126_400_000L
        val empty = ClaimState(emptyList(), World().territory.snapshot(), emptyMap(), emptyList(), 0)
        val deletable = { acceptedAtMs: Long ->
            val data = SyncData(results = mapOf("r" to UploadResult("r", 0, acceptedAtMs = acceptedAtMs)))
            buildMyRuns(listOf(run("r", acceptedAtMs)), data, empty, dec1).single().deletable
        }
        // Uploaded on November 30: a day ago, but November is final
        assertEquals(false, deletable(dec1 - DAY))
        assertEquals(true, deletable(dec1 - 6 * 60 * 60 * 1000L))
    }
}
