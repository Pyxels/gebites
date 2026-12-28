package de.gebites.app.ui.map

import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.ui.lostWithout
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.TestServer
import de.gebites.app.world.replayed
import de.gebites.core.api.FreshDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.agedLandOf
import de.gebites.core.territory.freshBefore
import de.gebites.core.territory.freshLandOf
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.locationtech.jts.geom.Envelope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What moves on the map (Look > Motion), as the server answers it. */
class ServerMotionTest {
    private val start = 1_800_000_000_000L
    private val step = Aging.STEP_MINUTES * MS_PER_MINUTE
    private val state =
        replayed(
            listOf(
                claimOf(1, acceptedAtMs = start),
                claimOf(2, squareLoop(lon0 = 8.6014), playerId = "p2", acceptedAtMs = start + 1_000),
            ),
        )
    private val server = TestServer(state)

    @Test
    fun freshLandIsWhatTheReplayGives() =
        runBlocking<Unit> {
            val before = freshBefore(state.history, state.territory, 1)
            val expected = freshLandOf(state.territory, 1, start + 1_000, before = before)
            val told = ServerMotion(server).fresh(1)
            assertEquals(expected.map { it.seq to it.owners }, told.map { it.seq to it.owners })
            assertEquals(expected.map { it.from }, told.map { it.from })
            assertEquals(setOf(null, OwnerSet.solo("p1")), told.mapTo(HashSet()) { it.from })
            expected.zip(told) { a, b -> assertEquals(a.areaM2, b.areaM2, 5.0) }
        }

    @Test
    fun agedLandIsWhatTheReplayGives() =
        runBlocking<Unit> {
            val everywhere = Envelope(8.0, 9.0, 50.0, 51.0)
            val at = start + step + MS_PER_MINUTE
            val expected = agedLandOf(state.territory, start + 2_000, at, everywhere)
            val told = ServerMotion(server).aged(start + 2_000, at, everywhere)
            assertTrue(told.isNotEmpty())
            assertEquals(
                expected.map { Triple(it.owners, it.fromPercent, it.toPercent) },
                told.map { Triple(it.owners, it.fromPercent, it.toPercent) },
            )
        }

    @Test
    fun withoutAnAnswerInTimeNothingMoves() =
        runBlocking<Unit> {
            server.offline = true
            assertTrue(ServerMotion(server).fresh(0).isEmpty())
            val silent =
                object : ServerViews by server {
                    override suspend fun fresh(since: Long): Fetched<FreshDto> = awaitCancellation()
                }
            assertTrue(ServerMotion(silent, timeoutMs = 20).fresh(0).isEmpty())
        }

    @Test
    fun aRunWaitingToUploadCoversTheLandLostAgain() {
        val lost = GeoCodec.fromCoords(claimOf(1).coordinates)
        assertSame(lost, lostWithout(lost, emptyList()))
        val far = GeoCodec.fromCoords(claimOf(1, squareLoop(50.5)).coordinates)
        assertSame(lost, lostWithout(lost, listOf(far, Geo.EMPTY)))
        val half = GeoCodec.fromCoords(claimOf(1, squareLoop(lon0 = 8.6014)).coordinates)
        assertEquals(Areas.m2(lost) / 2, Areas.m2(lostWithout(lost, listOf(half))), 1_000.0)
        assertTrue(lostWithout(lost, listOf(lost)).isEmpty)
    }
}
