package de.gebites.core.territory

import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimDto
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.seasonGraph
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertIs

/**
 * How long a full replay, a snapshot and a restore take, and how large a snapshot is, for logs of the size a group
 * plays up in a season. Not a test (times differ by machine and are asserted nowhere): run by hand with
 * `GEBITES_MEASURE_SNAPSHOT=1 gradle :core:test --tests '*WorldSnapshotMeasurement'` and read the numbers in the
 * test's output.
 */
class WorldSnapshotMeasurement {
    /** The result of [block], how long its first run took and the median of [runs] runs, in ms. */
    private fun <T> timed(
        runs: Int,
        block: () -> T,
    ): Triple<T, Double, Double> {
        val times = ArrayList<Long>()
        // Only the last result is kept: worlds of a thousand claims held all at once would not fit the test's heap
        var result: T? = null
        repeat(runs) {
            result = null
            val start = System.nanoTime()
            result = block()
            times += System.nanoTime() - start
        }
        @Suppress("UNCHECKED_CAST")
        return Triple(result as T, times.first() / 1e6, times.sorted()[times.size / 2] / 1e6)
    }

    private fun ms(v: Double) = "%.1f".format(v)

    @Test
    fun measure() {
        assumeTrue(System.getenv("GEBITES_MEASURE_SNAPSHOT") != null)
        for (count in listOf(200, 1_000)) {
            // Eight players in a town of a few kilometres, loops of one to four kilometres. The positions asked for
            // give the 90 a real claim has on average: the deleted runs and the crossing rings of the log have fewer
            val log =
                RandomLogs.log(
                    count.toLong(),
                    count,
                    positions = 103,
                    players = 8,
                    fieldM = 5_000.0,
                    radiusM = 350.0,
                    landmarks = 20,
                )
            val inputs = log.inputs(CheckpointPolicy())
            val json = GebitesJson.encodeToString(ListSerializer(ClaimDto.serializer()), log.claims).toByteArray().size
            val positions = log.claims.sumOf { c -> c.coordinates.sumOf { p -> p.sumOf { it.size } } }
            val (world, replayMs) = timed(1) { inputs.replay() }
            val (bytes, firstEncodeMs, encodeMs) = timed(9) { WorldSnapshot.encode(world, inputs, "build") }
            val (restored, firstRestoreMs, restoreMs) = timed(9) { WorldSnapshot.restore(bytes, inputs, "build") }
            val hit = assertIs<WorldSnapshot.Hit>(restored)
            assertContentEquals(bytes, WorldSnapshot.encode(hit.world, inputs, "build"))
            // A start with ten claims the snapshot does not cover yet
            val older = log.inputs(CheckpointPolicy(), count - 10)
            val behind = WorldSnapshot.encode(older.replay(), older, "build")
            val (_, _, tailMs) =
                timed(5) {
                    val start = assertIs<WorldSnapshot.Hit>(WorldSnapshot.restore(behind, inputs, "build"))
                    start.tail.forEach(start.world::apply)
                }
            val timeline = world.timeline
            val season = Season.of(timeline.last().tMs)
            val nowMs = season.endMs
            val players =
                world.territory.areasM2.keys
                    .toList()
            val (_, firstScoreMs, scoreMs) =
                timed(9) {
                    Scoring.standings(timeline, season, nowMs, players)
                    seasonGraph(timeline, season, nowMs, players, null)
                }
            val lands = world.territory.byOwner.values
            val land = lands.sumOf { it.numPoints }
            val lines =
                listOf(
                    "$count claims of ${positions / count} positions on average, ${world.history().size} applied",
                    "claims.json: $json bytes, the land now: $land positions",
                    "full replay: ${replayMs.toLong()} ms (${replayMs.toLong() / count} ms a claim)",
                    "encode: ${ms(encodeMs)} ms (the first one ${ms(firstEncodeMs)} ms), snapshot: ${bytes.size} bytes",
                    "restore: ${ms(restoreMs)} ms (the first one ${ms(firstRestoreMs)} ms)",
                    "restore and apply 10 claims: ${ms(tailMs)} ms",
                    "standings and graph of the last season: ${ms(scoreMs)} ms (the first ${ms(firstScoreMs)} ms)",
                )
            println(lines.joinToString("\n  "))
        }
    }
}
