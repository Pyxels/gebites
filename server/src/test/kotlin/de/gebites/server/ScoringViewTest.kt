package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.HistoryFrameDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.geo.LocalProjection
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/** Aging and the group and steal bonuses (rules 30 to 32) in what the server answers the web app. */
class ScoringViewTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }) }

    private val projection = LocalProjection(52.5, 13.4)

    @After
    fun close() = service.close()

    private fun player(
        name: String,
        color: Int = 0,
    ): PlayerRow = assertNotNull(service.authenticate(service.register(RegisterRequest(name, color, "code")).token))

    private fun story(
        viewer: PlayerRow,
        x: Double,
        y: Double,
    ) = service.landStoryView(viewer, projection.lon(x), projection.lat(y)).body

    private fun minuteStart(ms: Long) = Math.floorDiv(ms, MS_PER_MINUTE) * MS_PER_MINUTE

    /** Ann's square, then an hour later Bob's square 100 m east of it, taking half of it (2 ha). */
    private fun bobTakes(
        ann: PlayerRow,
        bob: PlayerRow,
    ): String {
        service.upload(ann, upload(square()))
        now += HOUR
        val b = upload(square(100.0))
        service.upload(bob, b)
        return b.id
    }

    @Test
    fun theStandingsTellWhereThePointsComeFrom() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        bobTakes(ann, bob)
        now += DAY
        val rows = service.standings().rows.associateBy { it.playerId }
        val b = assertNotNull(rows.getValue(bob.id).breakdown)
        // Half of Ann's land: 2 ha, 0.5 points each
        assertEquals(1.0, b.stealBonus, 0.01)
        assertEquals(4.0, b.land, 0.05)
        assertEquals(0.0, b.agingCost, 1e-9)
        assertEquals(0.0, b.groupBonus, 1e-9)
        assertEquals(0.0, b.landmarks, 1e-9)
        val row = rows.getValue(bob.id)
        assertEquals(row.shownTenths, b.landTenths + b.groupBonusTenths + b.stealBonusTenths + b.landmarksTenths)
        assertEquals(10L, b.stealBonusTenths)
        val a = assertNotNull(rows.getValue(ann.id).breakdown)
        assertEquals(0.0, a.stealBonus, 1e-9)
        // History frames carry it too
        val frame = GebitesJson.decodeFromString<HistoryFrameDto>(assertNotNull(service.historyFrame(bob, 2, now).body))
        val framed = frame.standings.single { it.playerId == bob.id }
        assertEquals(b.stealBonus, assertNotNull(framed.breakdown).stealBonus, 1e-9)
    }

    @Test
    fun theMapSplitsOwnLandOnlyBetweenAgingSteps() {
        val ann = player("Ann")
        service.upload(ann, upload(square()))
        now += HOUR
        service.upload(ann, upload(square(100.0)))
        val (tag, view) = service.mapView(ann)
        // Both claims fresh: one piece
        val fresh = assertNotNull(view).lands.single()
        assertEquals(2L, fresh.lastGainSeq)
        assertEquals(100, fresh.agingPercent)
        assertEquals(60_000.0, fresh.areaM2, 600.0)
        assertNull(service.mapView(ann, setOf(tag)).second)
        // 30 days after the first claim it earns 75 %: the map changes with it
        now += 30 * DAY - 30 * MINUTE
        val (aged, agedView) = service.mapView(ann, setOf(tag))
        assertTrue(aged != tag)
        // The first claim's land at 75 %, the second's fresh: a border between them
        val lands = assertNotNull(agedView).lands
        assertEquals(listOf(75, 100), lands.map { it.agingPercent })
        assertEquals(listOf(1L, 2L), lands.map { it.lastGainSeq })
        assertEquals(20_000.0, lands[0].areaM2, 200.0)
    }

    @Test
    fun aStripUnderATenthOfAHectareDrawsWithTheLandNextToIt() {
        val ann = player("Ann")
        service.upload(ann, upload(square()))
        now += HOUR
        // The same loop 3 m further east: a strip of about 600 m² is left of the first
        service.upload(ann, upload(square(3.0)))
        val lands = assertNotNull(service.mapView(ann).second).lands
        val land = lands.single()
        assertEquals(2L, land.lastGainSeq)
        assertEquals(40_600.0, land.areaM2, 400.0)
    }

    @Test
    fun theLandStoryTellsAgingAndBonuses() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        bobTakes(ann, bob)
        val taken = assertNotNull(story(ann, 250.0, 100.0))
        assertEquals(1.0, taken.stealPoints, 0.01)
        assertEquals(listOf(ann.id), taken.stealFrom)
        assertEquals(0, taken.groupBonusPercent)
        assertEquals(1, taken.runners)
        assertEquals(100, taken.agingPercent)
        val since = minuteStart(now)
        assertEquals(since, taken.agingSinceMs)
        assertEquals(75, taken.nextAgingPercent)
        assertEquals(since + Aging.STEP_MINUTES * MS_PER_MINUTE, taken.nextAgingAtMs)
        // A month on: 75 % since then
        now += 31 * DAY
        val aged = assertNotNull(story(ann, 250.0, 100.0))
        assertEquals(75, aged.agingPercent)
        assertEquals(since + Aging.STEP_MINUTES * MS_PER_MINUTE, aged.agingSinceMs)
        assertEquals(50, aged.nextAgingPercent)
    }

    @Test
    fun theLandStoryTellsTheGroupBonus() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        service.upload(ann, upload(square()))
        now += MINUTE
        assertEquals(1L, service.upload(bob, upload(square(10.0))).jointWith)
        val joint = assertNotNull(story(ann, 100.0, 100.0))
        assertEquals(5, joint.groupBonusPercent)
        assertEquals(2, joint.runners)
        assertEquals(0.0, joint.stealPoints, 1e-9)
    }

    @Test
    fun runsTellTheStealBonusTheyPaid() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val b = bobTakes(ann, bob)
        assertEquals(1.0, assertNotNull(service.myView(bob).second).runs.single().stealPoints, 0.01)
        assertEquals(0.0, assertNotNull(service.myView(ann).second).runs.single().stealPoints, 1e-9)
        assertEquals(1.0, assertNotNull(service.runView(ann, b).body).stealPoints, 0.01)
    }

    @Test
    fun aStripBetweenLandInTwoStepsDrawsWithTheLargerNeighbour() {
        val ann = player("Ann")
        service.upload(ann, upload(square()))
        now += HOUR
        // The same loop 3 m further east: a 3 m strip of the first is left
        service.upload(ann, upload(square(3.0)))
        // A month on, a narrower loop on the strip's other side: fresh
        now += 31 * DAY
        service.upload(
            ann,
            upload(trackM(listOf(-100.0 to 0.0, 0.0 to 0.0, 0.0 to 200.0, -100.0 to 200.0, -100.0 to 0.0))),
        )
        val lands = assertNotNull(service.mapView(ann).second).lands
        assertEquals(listOf(75, 100), lands.map { it.agingPercent })
        // The strip draws with the larger loop, at its step
        assertEquals(40_600.0, lands[0].areaM2, 400.0)
        assertEquals(20_000.0, lands[1].areaM2, 400.0)
    }
}
