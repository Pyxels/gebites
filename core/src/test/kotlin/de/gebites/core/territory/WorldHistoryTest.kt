package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.joint.LinkEvents
import org.locationtech.jts.geom.Coordinate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val MINUTE = 60_000L

class WorldHistoryTest {
    /** Must match the origin of [land]. */
    private val projection = LocalProjection(50.1, 8.6)

    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double = 0.0,
        yM: Double = 0.0,
        jointWith: Long? = null,
        atMs: Long = seq * MINUTE,
    ) = ClaimDto(seq, player, "run-$seq", atMs, GeoCodec.toCoords(land(sideM, xM, yM)), jointWith)

    private fun event(
        seq: Long,
        kind: String,
        claimSeq: Long,
        withSeq: Long? = null,
    ) = LinkEventDto(seq, kind, claimSeq, withSeq, "x", 100 * MINUTE + seq)

    /** The point [xM] east and [yM] north of the origin as (lon, lat). */
    private fun at(
        xM: Double,
        yM: Double,
    ) = projection.lon(xM) to projection.lat(yM)

    private fun WorldHistory.holdings(
        xM: Double,
        yM: Double,
        upTo: Int = size,
    ): List<Holding> {
        val (lon, lat) = at(xM, yM)
        return pointHistory(lon, lat, upTo)
    }

    /** Three players overlapping, a joint pair, a third joiner, a void, a retract (event and flag) and a join. */
    private val mixedClaims =
        listOf(
            claim(1, "a", 100.0),
            claim(2, "b", 100.0, 50.0, jointWith = 1),
            claim(3, "c", 100.0, 25.0, 25.0, jointWith = 2),
            claim(4, "b", 80.0, 120.0, 30.0),
            claim(5, "a", 60.0, 100.0, 60.0),
            claim(6, "c", 150.0, -40.0, -40.0),
            claim(7, "a", 70.0, 150.0, 0.0),
            claim(8, "c", 70.0, 140.0, 10.0, jointWith = 7),
            claim(9, "b", 90.0, 80.0, 70.0),
            ClaimDto(10, "a", "run-10", 10 * MINUTE, emptyList(), retracted = true),
            claim(11, "c", 100.0, 60.0, 60.0),
            claim(12, "a", 40.0, 30.0, 30.0),
        )
    private val mixedLinks =
        listOf(
            event(1, LinkEvents.VOID, 8),
            event(2, LinkEvents.RETRACT, 6),
            event(3, LinkEvents.JOIN, 9, 5),
        )

    private fun assertSame(
        expected: Territory,
        actual: Territory,
        message: String,
    ) {
        assertEquals(expected.byOwner.keys, actual.byOwner.keys, message)
        for ((k, g) in expected.byOwner) {
            assertTrue(g.equalsExact(actual.byOwner.getValue(k)), "$message: land of $k")
        }
        assertEquals(expected.areasM2, actual.areasM2, message)
    }

    /** The territory after the first i applied claims by a full replay of that prefix, for each i. */
    private fun fullReplays(history: WorldHistory): List<Territory> =
        (0..history.size).map { i ->
            val prefix = if (i == 0) emptyList() else mixedClaims.filter { it.seq <= history.seqAt(i - 1) }
            World.replay(prefix, mixedLinks).territory
        }

    private val policies =
        listOf(
            CheckpointPolicy(every = 1),
            CheckpointPolicy(every = 2),
            CheckpointPolicy(every = 3),
            CheckpointPolicy(every = 8),
            CheckpointPolicy(every = 1, maxCoords = 60),
            CheckpointPolicy(every = 1, maxCount = 2),
        )

    @Test
    fun theMixedLogSettlesAsExpected() {
        val w = World.replay(mixedClaims, mixedLinks, CheckpointPolicy())
        val h = w.history()
        // The retracted claims are not applied
        assertEquals(10, h.size)
        assertEquals(listOf(1L, 2, 3, 4, 5, 7, 8, 9, 11, 12), (0 until h.size).map(h::seqAt))
        assertEquals((0 until h.size).toList(), (0 until h.size).map { h.indexOf(h.seqAt(it)) })
        // Retracted, before, between and after the applied ones
        assertEquals(listOf(-1, -1, -1, -1), listOf(6L, 10, 0, 13).map(h::indexOf))
        assertTrue(w.isJoint(3))
        assertTrue(w.isJoint(9))
        assertTrue(!w.isJoint(8))
    }

    @Test
    fun aCheckpointAndForwardReplayEqualAFullReplay() {
        var expected: List<Territory>? = null
        for (policy in policies) {
            val w = World.replay(mixedClaims, mixedLinks, policy)
            val h = w.history()
            val full = expected ?: fullReplays(h).also { expected = it }
            assertSame(w.territory, full.last(), "final world")
            for (i in 0..h.size) assertSame(full[i], h.territoryAt(i), "$policy at $i")
        }
    }

    @Test
    fun theCursorMatchesInAnySeekOrder() {
        val random = Random(7)
        var expected: List<Territory>? = null
        for (policy in policies) {
            val h = World.replay(mixedClaims, mixedLinks, policy).history()
            val full = expected ?: fullReplays(h).also { expected = it }
            val cursor = h.cursor()
            repeat(40) {
                val target = random.nextInt(h.size + 1)
                cursor.seek(target)
                while (cursor.step()) Unit
                assertEquals(target, cursor.index)
                assertSame(full[target], cursor.snapshot(), "$policy cursor at $target")
            }
        }
    }

    @Test
    fun aCheckpointIsNotChangedByLaterUse() {
        val h = World.replay(mixedClaims, mixedLinks, CheckpointPolicy(every = 1)).history()
        val before = h.territoryAt(3)
        h.territoryAt(h.size)
        h.cursor().apply {
            seek(h.size)
            while (step()) Unit
        }
        assertSame(before, h.territoryAt(3), "checkpoint 3 again")
    }

    @Test
    fun theWorldKeepsNoHistoryWithoutAPolicy() {
        assertFailsWith<IllegalStateException> { World.replay(mixedClaims, mixedLinks).history() }
        assertEquals(0, World(checkpoints = CheckpointPolicy()).history().size)
    }

    @Test
    fun aSoloTakeoverChain() {
        val claims =
            listOf(
                claim(1, "a", 100.0),
                claim(2, "b", 100.0),
                claim(3, "a", 100.0),
                claim(4, "a", 50.0),
            )
        val h = World.replay(claims, checkpoints = CheckpointPolicy()).history()
        val a = OwnerSet.solo("a")
        val b = OwnerSet.solo("b")
        assertEquals(
            listOf(
                Holding(a, 1, MINUTE, 1, 2, 2 * MINUTE),
                Holding(b, 2, 2 * MINUTE, 2, 3, 3 * MINUTE),
                Holding(a, 3, 3 * MINUTE, 4),
            ),
            h.holdings(25.0, 25.0),
        )
        // Outside claim 4: its last claim is 3
        assertEquals(3L, h.holdings(75.0, 75.0).last().lastSeq)
        // upTo cuts the history
        assertEquals(
            listOf(Holding(a, 1, MINUTE, 1, 2, 2 * MINUTE), Holding(b, 2, 2 * MINUTE, 2)),
            h.holdings(25.0, 25.0, 2),
        )
        assertEquals(emptyList(), h.holdings(25.0, 25.0, 0))
        // Nobody: no holdings
        assertEquals(emptyList(), h.holdings(500.0, 500.0))
    }

    private val pair = listOf(claim(1, "a", 100.0), claim(2, "b", 100.0, 50.0, jointWith = 1))

    @Test
    fun aJointClaimSharesOnlyWithinTheGroupsLand() {
        val h = World.replay(pair, checkpoints = CheckpointPolicy()).history()
        assertEquals(
            listOf(OwnerSet.solo("a"), OwnerSet.of("a", "b")),
            h.holdings(75.0, 50.0).map { it.owners },
        )
        assertEquals(listOf(Holding(OwnerSet.solo("b"), 2, 2 * MINUTE, 2)), h.holdings(125.0, 50.0))
    }

    @Test
    fun aVoidMakesTheClaimSoloFromTheStart() {
        val h = World.replay(pair, listOf(event(1, LinkEvents.VOID, 2)), CheckpointPolicy()).history()
        assertEquals(listOf(OwnerSet.solo("a"), OwnerSet.solo("b")), h.holdings(75.0, 50.0).map { it.owners })
    }

    @Test
    fun aRetractedClaimNeverAppears() {
        val byEvent = World.replay(pair, listOf(event(1, LinkEvents.RETRACT, 2)), CheckpointPolicy()).history()
        assertEquals(listOf(Holding(OwnerSet.solo("a"), 1, MINUTE, 1)), byEvent.holdings(75.0, 50.0))
        assertEquals(emptyList(), byEvent.holdings(125.0, 50.0))
        val flagged = pair.map { if (it.seq == 2L) it.copy(coordinates = emptyList(), retracted = true) else it }
        val byFlag = World.replay(flagged, checkpoints = CheckpointPolicy()).history()
        assertEquals(listOf(Holding(OwnerSet.solo("a"), 1, MINUTE, 1)), byFlag.holdings(75.0, 50.0))
    }

    @Test
    fun countUpToCountsTheAppliedClaimsUpToASeq() {
        val h = World.replay(mixedClaims, mixedLinks, CheckpointPolicy()).history()
        // Claim 6 is retracted by an event, claim 10 by its flag: neither was applied
        assertEquals((1..h.size).map { h.seqAt(it - 1) }, listOf(1L, 2, 3, 4, 5, 7, 8, 9, 11, 12))
        assertEquals(0, h.countUpTo(-1))
        assertEquals(0, h.countUpTo(0))
        assertEquals(1, h.countUpTo(1))
        assertEquals(5, h.countUpTo(5))
        assertEquals(5, h.countUpTo(6))
        assertEquals(6, h.countUpTo(7))
        assertEquals(8, h.countUpTo(10))
        assertEquals(h.size, h.countUpTo(12))
        assertEquals(h.size, h.countUpTo(99))
        assertEquals(0, WorldHistory.EMPTY.countUpTo(5))
    }

    @Test
    fun theCurrentOwnerOfAPointIsTheOwnerOnTheMap() {
        val w = World.replay(mixedClaims, mixedLinks, CheckpointPolicy())
        val h = w.history()
        val edges =
            Geo.FACTORY.buildGeometry(
                (
                    mixedClaims.map {
                        GeoCodec.fromCoords(
                            it.coordinates,
                        )
                    } + w.territory.byOwner.values
                ).map { it.boundary },
            )
        // About 2 m and more in both directions at this latitude
        val margin = 3e-5
        var checked = 0
        var owned = 0
        var y = -60.0
        while (y < 220.0) {
            var x = -60.0
            while (x < 260.0) {
                val (lon, lat) = at(x, y)
                val pt = Geo.FACTORY.createPoint(Coordinate(lon, lat))
                if (edges.distance(pt) > margin) {
                    val fromMap =
                        w.territory.byOwner
                            .filterValues { it.covers(pt) }
                            .keys
                    assertTrue(fromMap.size <= 1, "one owner at $x, $y: $fromMap")
                    assertEquals(fromMap.singleOrNull(), h.pointHistory(lon, lat).lastOrNull()?.owners, "at $x, $y")
                    checked++
                    if (fromMap.isNotEmpty()) owned++
                }
                x += 7.0
            }
            y += 7.0
        }
        assertTrue(checked > 500 && owned > 300, "$checked points, $owned owned")
    }

    @Test
    fun indexAtCountsWholeMinutesWithTheClockClamped() {
        val claims =
            listOf(
                claim(1, "a", 10.0, atMs = 30_000),
                claim(2, "a", 10.0, 20.0, atMs = 70_000),
                claim(3, "a", 10.0, 40.0, atMs = 110_000),
                // The clock went back: counts in the minute before
                claim(4, "a", 10.0, 60.0, atMs = 20_000),
                claim(5, "a", 10.0, 80.0, atMs = 180_000),
            )
        val h = World.replay(claims, checkpoints = CheckpointPolicy()).history()
        assertEquals(0, h.indexAt(-1))
        // Whole minutes: the claim at 0:30 shows from 0:00
        assertEquals(1, h.indexAt(0))
        assertEquals(1, h.indexAt(59_999))
        assertEquals(4, h.indexAt(60_000))
        assertEquals(4, h.indexAt(179_999))
        assertEquals(5, h.indexAt(180_000))
        assertEquals(5, h.indexAt(Long.MAX_VALUE))
        assertEquals(0, WorldHistory.EMPTY.indexAt(0))
        assertEquals(20_000, h.timeAt(3))
        // Shown from its clamped minute, so indexAt there counts it
        assertEquals(listOf(0L, 60_000, 60_000, 60_000, 180_000), (0 until h.size).map(h::shownFrom))
        for (i in 0 until h.size) assertTrue(h.indexAt(h.shownFrom(i)) > i)
    }

    private fun lost(
        claims: List<ClaimDto>,
        sinceMs: Long,
        links: List<LinkEventDto> = emptyList(),
    ): Double {
        val w = World.replay(claims, links, CheckpointPolicy())
        return Areas.m2(w.history().lostLand("a", sinceMs, w.territory))
    }

    @Test
    fun landTakenInTheWindowIsLost() {
        val claims = listOf(claim(1, "a", 100.0), claim(10, "b", 100.0, 50.0))
        assertEquals(5_000.0, lost(claims, 5 * MINUTE), 50.0)
        // Claimed within the window too
        assertEquals(5_000.0, lost(claims, 0), 50.0)
    }

    @Test
    fun landTakenBeforeTheWindowIsNot() {
        assertEquals(0.0, lost(listOf(claim(1, "a", 100.0), claim(3, "b", 100.0, 50.0)), 5 * MINUTE))
    }

    @Test
    fun landWonBackIsNot() {
        val claims = listOf(claim(1, "a", 100.0), claim(10, "b", 100.0, 50.0), claim(15, "a", 100.0))
        assertEquals(0.0, lost(claims, 5 * MINUTE))
    }

    @Test
    fun landOfADeletedRunWasNeverTaken() {
        val claims = listOf(claim(1, "a", 100.0), claim(10, "b", 100.0, 50.0))
        assertEquals(0.0, lost(claims, 5 * MINUTE, listOf(event(1, LinkEvents.RETRACT, 10))))
    }

    @Test
    fun slivers() {
        // b takes a 1 m strip: below the minimum
        val claims = listOf(claim(1, "a", 100.0), claim(10, "b", 100.0, 99.0))
        assertEquals(0.0, lost(claims, 5 * MINUTE))
    }

    @Test
    fun aJointShareIHeldIsLost() {
        // c takes all of a's land before the window; b's joint claim in it shares its right half with a again
        val claims =
            listOf(
                claim(1, "a", 100.0),
                claim(2, "c", 100.0),
                claim(10, "b", 100.0, 50.0, jointWith = 1),
                claim(20, "d", 300.0, -100.0, -100.0),
            )
        val w = World.replay(claims, checkpoints = CheckpointPolicy())
        val lost = w.history().lostLand("a", 5 * MINUTE, w.territory)
        assertEquals(5_000.0, Areas.m2(lost), 50.0)
        val (rx, ry) = at(75.0, 50.0)
        val (lx, ly) = at(25.0, 50.0)
        assertTrue(lost.covers(Geo.FACTORY.createPoint(Coordinate(rx, ry))))
        assertTrue(!lost.covers(Geo.FACTORY.createPoint(Coordinate(lx, ly))))
        // Before d, a still holds the share: nothing lost
        val before = World.replay(claims.dropLast(1), checkpoints = CheckpointPolicy())
        assertEquals(0.0, Areas.m2(before.history().lostLand("a", 5 * MINUTE, before.territory)))
    }

    @Test
    fun aStripAlongABorderIsNotLost() {
        // b takes a 1.5 m wide, 300 m long strip of a's square: 450 m², but a border, not land
        val claims = listOf(claim(1, "a", 300.0), claim(10, "b", 300.0, 0.0, 298.5))
        assertEquals(0.0, lost(claims, 5 * MINUTE))
        // 20 m wide is land
        val wide = listOf(claim(1, "a", 300.0), claim(10, "b", 300.0, 0.0, 280.0))
        assertEquals(6_000.0, lost(wide, 5 * MINUTE), 60.0)
    }

    @Test
    fun landStillMineElsewhereIsNotLost() {
        // b took half; my run not uploaded yet covers it again
        val w =
            World.replay(
                listOf(claim(1, "a", 100.0), claim(10, "b", 100.0, 50.0)),
                checkpoints = CheckpointPolicy(),
            )
        val pending = land(100.0)
        assertEquals(0.0, Areas.m2(w.history().lostLand("a", 5 * MINUTE, w.territory, listOf(pending))))
    }

    @Test
    fun aCoOwnerTakingSharedLandAloneTakesItFromMe() {
        // a and b share the overlap; then b runs it alone
        val claims =
            listOf(
                claim(1, "a", 100.0),
                claim(2, "b", 100.0, 50.0, jointWith = 1),
                claim(10, "b", 50.0, 50.0),
            )
        // b's square covers a quarter of a's: half of it was shared
        assertEquals(2_500.0, lost(claims, 5 * MINUTE), 25.0)
        assertEquals(0.0, lost(claims.dropLast(1), 5 * MINUTE))
    }

    @Test
    fun myRetractedJointRunWasNeverHeld() {
        // My joint run shared part of b's land, then c took everything; deleting my run means I never held any
        val claims =
            listOf(
                claim(1, "b", 100.0),
                claim(10, "a", 100.0, 50.0, jointWith = 1),
                claim(20, "c", 300.0, -100.0, -100.0),
            )
        assertTrue(lost(claims, 5 * MINUTE) > 9_000)
        assertEquals(0.0, lost(claims, 5 * MINUTE, listOf(event(1, LinkEvents.RETRACT, 10))))
    }

    /** Many overlapping round runs of three players: a season's worth of large land. */
    private fun bigLog(n: Int): List<ClaimDto> {
        val random = Random(11)
        return (1..n).map { k ->
            val (lon, lat) = at(random.nextDouble(0.0, 2_000.0), random.nextDouble(0.0, 2_000.0))
            val r = random.nextDouble(60.0, 200.0) / 111_320.0
            val circle = Geo.FACTORY.createPoint(Coordinate(lon, lat)).buffer(r, 24)
            ClaimDto(k.toLong(), "p${k % 3}", "run-$k", k * MINUTE, GeoCodec.toCoords(Geo.clean(circle)))
        }
    }

    @Test
    fun aLargeLogKeepsRecentStatesCheapAndExact() {
        val claims = bigLog(400)
        // The cap counts the land twice, by owners and by claim (the pieces)
        val policy = CheckpointPolicy(every = 4, maxCount = 16, maxCoords = 300_000)
        val w = World.replay(claims, checkpoints = policy)
        val h = w.history()
        val costs = (0..h.size).map(h::replayCost)
        // Gaps grow with age: the last ten spacings rebuild with at most four spacings of claims
        for (i in h.size - 40..h.size) assertTrue(costs[i] < 4 * policy.every, "cost ${costs[i]} at $i: $costs")
        for (i in listOf(h.size, h.size - 3, h.size - 37, h.size / 2, 7)) {
            assertSame(World.replay(claims.take(i)).territory, h.territoryAt(i), "at $i")
        }
        // Even when the live territory alone is over the cap, the newest checkpoints stay
        val tiny = World.replay(claims, checkpoints = CheckpointPolicy(every = 4, maxCoords = 10)).history()
        for (i in h.size - (KEEP_NEWEST_CHECKPOINTS - 1) * 4..h.size) {
            assertTrue(
                tiny.replayCost(i) < 4,
                "tiny cap at $i",
            )
        }
        assertSame(w.territory, tiny.territoryAt(tiny.size), "tiny cap")
        assertSame(World.replay(claims.take(h.size - 10)).territory, tiny.territoryAt(h.size - 10), "tiny cap")
    }
}
