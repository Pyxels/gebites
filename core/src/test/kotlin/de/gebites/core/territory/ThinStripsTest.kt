package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.geo.OWN_STRIP_HALF_WIDTH_M
import de.gebites.core.geo.STRIP_NEAR_M
import de.gebites.core.geo.STRIP_REACH_M
import de.gebites.core.geo.ThinStrips
import de.gebites.core.geo.ringM
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LandmarkPoint
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val LAT = 50.1
private const val LON = 8.6

/** When the claims of a test are accepted, one minute apart from then on. */
private const val START_MS = 1_800_000_000_000L

/** The rectangle from ([x0], [y0]) to ([x1], [y1]) metres, on the grid. */
private fun rect(
    x0: Double,
    y0: Double,
    x1: Double,
    y1: Double,
): MultiPolygon = Geo.clean(Geo.FACTORY.createPolygon(ringM(LAT, LON, listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1))))

/** The union of [parts], on the grid. */
private fun shape(vararg parts: MultiPolygon): MultiPolygon = Geo.unionAll(parts.toList())

/** Thin strips a claim leaves next to older land go to it (rule 33). */
class ThinStripsTest {
    private val at = LocalProjection(LAT, LON)

    private fun claim(
        seq: Long,
        player: String,
        land: MultiPolygon,
        jointWith: Long? = null,
    ) = ClaimDto(seq, player, "run-$seq", START_MS + 60_000L * seq, GeoCodec.toCoords(land), jointWith)

    private fun near(
        expected: Double,
        actual: Double?,
        what: String = "",
    ) = assertEquals(expected, actual ?: 0.0, 5.0, what)

    /** A polygon of [n] corners on a circle of [radiusM] around ([xM], [yM]). */
    private fun circle(
        radiusM: Double,
        xM: Double = 0.0,
        yM: Double = 0.0,
        n: Int = 72,
    ): MultiPolygon =
        Geo.clean(
            Geo.FACTORY.createPolygon(
                ringM(
                    LAT,
                    LON,
                    (0 until n).map {
                        val a = 2 * Math.PI * it / n
                        xM + radiusM * Math.cos(a) to yM + radiusM * Math.sin(a)
                    },
                ),
            ),
        )

    private fun World.area(vararg ids: String): Double = territory.byOwner[OwnerSet.of(*ids)]?.let(Areas::m2) ?: 0.0

    private fun World.piece(
        seq: Long,
        vararg ids: String,
    ): Double = territory.pieces.firstOrNull { it.seq == seq && it.owners == OwnerSet.of(*ids) }?.areaM2 ?: 0.0

    @Test
    fun aStripUnder30mBetweenOwnClaimsMovesToTheNewOne() {
        // The same loop run again 25 m off: the old claim keeps a strip 25 m wide
        val w =
            World.replay(
                listOf(claim(1, "a", rect(0.0, 0.0, 200.0, 100.0)), claim(2, "a", rect(0.0, 0.0, 200.0, 75.0))),
            )
        near(20_000.0, w.area("a"))
        near(20_000.0, w.piece(2, "a"), "the strip is part of the new claim, fresh for aging")
        near(0.0, w.piece(1, "a"))
        val e = w.effects.getValue(2)
        assertTrue(e.takenFrom.isEmpty())
        assertEquals(0.0, e.stolenM2)
        assertEquals(
            listOf(OwnerSet.solo("a")),
            w.territory.byOwner.keys
                .toList(),
        )
    }

    @Test
    fun aDetourWiderThan30mStays() {
        val w =
            World.replay(
                listOf(claim(1, "a", rect(0.0, 0.0, 200.0, 100.0)), claim(2, "a", rect(0.0, 0.0, 200.0, 60.0))),
            )
        near(12_000.0, w.piece(2, "a"))
        near(8_000.0, w.piece(1, "a"))
    }

    @Test
    fun aRivalsStripMovesOnlyUnder20m() {
        val a = claim(1, "a", rect(0.0, 0.0, 200.0, 100.0))
        // 25 m of a's land left: a keeps it
        val wide = World.replay(listOf(a, claim(2, "b", rect(0.0, 0.0, 200.0, 75.0))))
        near(5_000.0, wide.area("a"))
        near(15_000.0, wide.area("b"))
        near(15_000.0, wide.effects.getValue(2).stolenM2)
        // 18 m left: it goes to b, taken from a (rule 32), and b's claim holds it
        val thin = World.replay(listOf(a, claim(2, "b", rect(0.0, 0.0, 200.0, 82.0))))
        near(0.0, thin.area("a"))
        near(20_000.0, thin.area("b"))
        near(20_000.0, thin.piece(2, "b"))
        val e = thin.effects.getValue(2)
        near(20_000.0, e.takenFrom["a"], "a is told of the strip too")
        near(20_000.0, e.stolenM2, "the strip pays the steal bonus")
        near(20_000.0, e.gainedM2)
        near(20_000.0, e.claimM2, "the claim's land takes in the strip")
        assertNull(thin.territory.byOwner[OwnerSet.solo("a")])
    }

    @Test
    fun landThatWasNarrowBeforeStays() {
        // a's block has a 10 m wide arm; b takes the block but for a 15 m strip
        val block = rect(0.0, 0.0, 200.0, 100.0)
        val arm = rect(200.0, 0.0, 400.0, 10.0)
        val w = World.replay(listOf(claim(1, "a", shape(block, arm)), claim(2, "b", rect(-10.0, -10.0, 200.0, 85.0))))
        // The strip the claim made goes to b; the arm, as narrow before, stays a's
        near(2_000.0, w.area("a"))
        near(210.0 * 95.0 + 200.0 * 15.0, w.area("b"))
        val c = w.territory.pieceAt(at.lon(300.0), at.lat(5.0))
        assertEquals(OwnerSet.solo("a"), c?.owners)
    }

    @Test
    fun ownLandTheClaimLeavesAsANarrowPieceGoesToItEvenIfNarrowBefore() {
        // a's old loop was 15 m wide; a's new one covers 5 m of it and leaves a 10 m piece on its own
        val old = rect(0.0, 0.0, 200.0, 15.0)
        val new = rect(0.0, 10.0, 200.0, 120.0)
        val w = World.replay(listOf(claim(1, "a", old), claim(2, "a", new)))
        near(0.0, w.piece(1, "a"))
        near(200.0 * 120.0, w.piece(2, "a"))
        // Another player's land as narrow before stays theirs
        val rival = World.replay(listOf(claim(1, "b", old), claim(2, "a", new)))
        near(200.0 * 10.0, rival.area("b"))
    }

    @Test
    fun aNarrowLeftoverGoesWholeThoughOnlyPartOfItIsANewStrip() {
        // a's 40 m block with a 20 m x 60 m stem; a's new loop covers the block's right half. The 20 m x 100 m left
        // goes whole, the stem as narrow before included
        val old = shape(rect(0.0, 0.0, 40.0, 40.0), rect(0.0, -60.0, 20.0, 0.0))
        val w = World.replay(listOf(claim(1, "a", old), claim(2, "a", rect(20.0, 0.0, 120.0, 100.0))))
        near(0.0, w.piece(1, "a"))
        near(10_000.0 + 2_000.0, w.piece(2, "a"))
    }

    @Test
    fun crumbsOfOtherPlayersLandBesideTheClaimGoToItAndPayNothing() {
        // a's land and a 0.5 m² speck of it 5 cm off b's loop; c's speck there too, of land b does not touch
        val loop = rect(0.0, 0.0, 100.0, 100.0)
        val aSpeck = rect(100.05, 50.0, 100.55, 51.0)
        val cSpeck = rect(100.05, 20.0, 100.55, 21.0)
        // d's speck 20 cm off stays d's
        val dSpeck = rect(100.2, 80.0, 100.7, 81.0)
        val claims = listOf(claim(1, "a", shape(loop, aSpeck)), claim(2, "c", cSpeck), claim(3, "d", dSpeck))
        val w = World.replay(claims + claim(4, "b", loop))
        assertNull(w.territory.byOwner[OwnerSet.solo("a")])
        assertNull(w.territory.byOwner[OwnerSet.solo("c")])
        assertEquals(Areas.m2(dSpeck), w.area("d"), 1e-6)
        val all = Areas.m2(loop) + Areas.m2(aSpeck) + Areas.m2(cSpeck)
        assertEquals(all, w.piece(4, "b"), 1e-6)
        val e = w.effects.getValue(4)
        assertEquals(Areas.m2(loop), e.stolenM2, 1e-6, "the specks pay nothing")
        assertEquals(all, e.claimM2, 1e-6)
    }

    @Test
    fun aCrumbWithinTheGapOfBothPartsGoesToTheSharedOne() {
        // x's speck 5 cm above the border between the shared land and b's own part
        val loop = rect(0.0, 0.0, 100.0, 100.0)
        val speck = rect(99.6, 100.05, 100.4, 100.55)
        val claims = listOf(claim(1, "a", loop), claim(2, "x", speck))
        val w = World.replay(claims + claim(3, "b", rect(0.0, 0.0, 200.0, 100.0), jointWith = 1))
        assertNull(w.territory.byOwner[OwnerSet.solo("x")])
        assertEquals(Areas.m2(loop) + Areas.m2(speck), w.area("a", "b"), 1e-6)
        assertEquals(Areas.m2(rect(100.0, 0.0, 200.0, 100.0)), w.area("b"), 1e-6)
    }

    @Test
    fun outsiderLandAcrossTheSharedAndOwnPartsIsTakenOnce() {
        // x's land runs across the border of a's loop, with a 0.5 m² speck just outside it; b's loop with a takes in
        // all of it, the speck in b's own part
        val speck = rect(200.0, 60.0, 200.5, 61.0)
        val a = claim(1, "a", rect(0.0, 0.0, 200.0, 100.0))
        val x = claim(2, "x", shape(rect(150.0, -50.0, 250.0, 50.0), speck))
        val loop = rect(0.0, 0.0, 300.0, 100.0)
        val w = World.replay(listOf(a, x, claim(3, "b", loop, jointWith = 1)))
        val e = w.effects.getValue(3)
        assertEquals(Areas.m2(rect(0.0, 0.0, 200.0, 100.0)), w.area("a", "b"), 1e-6)
        assertEquals(Areas.m2(rect(200.0, 0.0, 300.0, 100.0)), w.area("b"), 1e-6)
        assertEquals(Areas.m2(loop), e.claimM2, 1e-6)
        assertEquals(Areas.m2(rect(150.0, 0.0, 250.0, 50.0)) + Areas.m2(speck), e.takenFrom.getValue("x"), 1e-6)
        assertEquals(Areas.m2(rect(150.0, -50.0, 250.0, 0.0)), w.area("x"), 1e-6)
    }

    @Test
    fun theFirstRunnersNarrowSpurIsSharedButALongArmStays() {
        val block = rect(0.0, 0.0, 200.0, 100.0)
        // a's loop has a 20 m wide spur the loop b ran with a leaves out: GPS, shared
        val spur = shape(block, rect(200.0, 40.0, 240.0, 60.0))
        val shared = World.replay(listOf(claim(1, "a", spur), claim(2, "b", block, 1)))
        near(20_800.0, shared.area("a", "b"))
        near(0.0, shared.area("a"))
        // A 100 m long arm is a way a ran alone, narrow before too: it stays a's but for its base
        val arm = shape(block, rect(200.0, 40.0, 300.0, 60.0))
        val kept = World.replay(listOf(claim(1, "a", arm), claim(2, "b", block, 1)))
        assertTrue(kept.area("a") > 1_700.0, "${kept.area("a")}")
    }

    @Test
    fun aJointRunsLongThinArmStaysItsRunnersOwnBeyond30m() {
        val a = claim(1, "a", rect(0.0, 0.0, 200.0, 100.0))
        val arm = shape(rect(0.0, 0.0, 200.0, 100.0), rect(200.0, 40.0, 300.0, 60.0))
        val w = World.replay(listOf(a, claim(2, "b", arm, 1)))
        // The first 30 m of b's 20 m wide arm are shared as a strip next to the shared land; the rest is b's way
        near(70.0 * 20.0, w.area("b"))
        near(20_000.0 + 30.0 * 20.0, w.area("a", "b"))
    }

    @Test
    fun aJointRunnersNarrowPieceAcrossARoadStaysTheirOwn() {
        // b's loop also takes in a 20 m x 40 m piece 10 m off the shared land, not touching it
        val a = claim(1, "a", rect(0.0, 0.0, 200.0, 100.0))
        val loop = shape(rect(0.0, 0.0, 200.0, 100.0), rect(210.0, 30.0, 230.0, 70.0))
        val w = World.replay(listOf(a, claim(2, "b", loop, 1)))
        near(800.0, w.area("b"))
        near(20_000.0, w.area("a", "b"))
    }

    @Test
    fun aCrumbOfOtherPlayersLandTheClaimLeavesGoesToIt() {
        // b's loop leaves a 0.5 m x 1 m hole of a's land
        val a = claim(1, "a", rect(0.0, 0.0, 100.0, 100.0))
        val loop = Geo.difference(rect(-10.0, -10.0, 110.0, 110.0), rect(50.0, 50.0, 50.5, 51.0))
        val w = World.replay(listOf(a, claim(2, "b", loop)))
        near(0.0, w.area("a"))
        assertNull(w.territory.byOwner[OwnerSet.solo("a")])
        near(120.0 * 120.0, w.piece(2, "b"))
        near(10_000.0, w.effects.getValue(2).takenFrom["a"])
    }

    @Test
    fun aJointRunsOwnThinExtraLandIsShared() {
        val a = claim(1, "a", rect(0.0, 0.0, 200.0, 100.0))
        // b's loop overlaps a's but for 20 m: GPS, not a detour
        val w = World.replay(listOf(a, claim(2, "b", rect(0.0, 0.0, 200.0, 120.0), jointWith = 1)))
        near(24_000.0, w.area("a", "b"))
        near(0.0, w.area("b"))
        near(24_000.0, w.effects.getValue(2).sharedM2)
        near(0.0, w.effects.getValue(2).stolenM2)
        // A real detour stays b's own
        val detour = World.replay(listOf(a, claim(2, "b", rect(0.0, 0.0, 200.0, 150.0), jointWith = 1)))
        near(20_000.0, detour.area("a", "b"))
        near(10_000.0, detour.area("b"))
    }

    @Test
    fun aJointRunTakesTheGroupsStripsIntoItsSharedLand() {
        // b's loop covers a's but for 25 m on one side: a's strip is shared, not taken
        val a = claim(1, "a", rect(0.0, 0.0, 200.0, 100.0))
        val w = World.replay(listOf(a, claim(2, "b", rect(0.0, 0.0, 200.0, 75.0), jointWith = 1)))
        near(20_000.0, w.area("a", "b"))
        near(0.0, w.area("a"))
        assertTrue(
            w.effects
                .getValue(2)
                .takenFrom
                .isEmpty(),
        )
        near(0.0, w.effects.getValue(2).stolenM2)
    }

    @Test
    fun stripsMoveInEveryWayOfReplayingAlike() {
        val claims =
            listOf(
                claim(1, "a", rect(0.0, 0.0, 200.0, 100.0)),
                claim(2, "b", rect(0.0, 0.0, 200.0, 82.0)),
                claim(3, "a", rect(-5.0, 20.0, 195.0, 140.0)),
                claim(4, "c", rect(150.0, -50.0, 300.0, 130.0), jointWith = 3),
                claim(5, "b", rect(10.0, 10.0, 290.0, 125.0)),
                claim(6, "a", rect(0.0, -12.0, 120.0, 150.0)),
            )
        val policy = CheckpointPolicy(every = 2)
        val all = ReplayInputs(claims, checkpoints = policy)
        val full = all.replay()
        // Some land moved, or this tests nothing: b's claim 2 took a's strip beside it
        assertTrue(full.effects.getValue(2).claimM2 > 200.0 * 82.0 + 1_000.0)
        val whole = WorldSnapshot.encode(full, all, "test")
        // From a snapshot after every prefix, the claims after it applied one by one give the same world, to the byte
        for (n in 0..claims.size) {
            val prefix = ReplayInputs(claims.take(n), checkpoints = policy)
            val bytes = WorldSnapshot.encode(prefix.replay(), prefix, "test")
            val hit = assertIs<WorldSnapshot.Hit>(WorldSnapshot.restore(bytes, all, "test"), "after $n")
            hit.tail.forEach(hit.world::apply)
            assertContentEquals(whole, WorldSnapshot.encode(hit.world, all, "test"), "after $n")
            assertEquals(full.effects, hit.world.effects, "after $n")
        }
        // The history rebuilds every state the same, from any checkpoint
        val h = full.history()
        for (i in 0..claims.size) {
            val replayed = World.replay(claims.take(i)).territory
            val rebuilt = h.territoryAt(i)
            assertEquals(replayed.byOwner.keys, rebuilt.byOwner.keys, "at $i")
            for ((k, g) in replayed.byOwner) assertTrue(g.equalsExact(rebuilt.byOwner.getValue(k)), "at $i: $k")
            assertEquals(
                replayed.pieces.map { it.key to it.areaM2 },
                rebuilt.pieces.map { it.key to it.areaM2 },
                "at $i",
            )
        }
        // A point of a moved strip tells the claim that moved it
        val strip = h.pointHistory(at.lon(100.0), at.lat(91.0), upTo = 2)
        assertEquals(listOf(OwnerSet.solo("a"), OwnerSet.solo("b")), strip.map { it.owners })
        assertEquals(2L, strip.last().fromSeq)
    }

    @Test
    fun stripsInTheGroupsSharedLandAreTheGroupsForTheNextRunner() {
        val claims =
            listOf(
                claim(1, "a", rect(0.0, 0.0, 200.0, 200.0)),
                claim(2, "c", rect(-30.0, 0.0, 0.0, 200.0)),
                // b's own extra 18 m is shared, and so is the 12 m of c's land it leaves beside it
                claim(3, "b", rect(-18.0, 0.0, 200.0, 200.0), jointWith = 1),
            )
        val w = World.replay(claims)
        near(230.0 * 200.0, w.area("a", "b"))
        near(0.0, w.area("c"))
        // d joins the group: c's old strip is the group's land, so d shares it rather than holding it alone
        val joined = World.replay(claims + claim(4, "d", rect(-80.0, 0.0, 100.0, 200.0), jointWith = 1))
        near(130.0 * 200.0, joined.area("a", "b", "d"))
        near(50.0 * 200.0, joined.area("d"))
        near(130.0 * 200.0, joined.effects.getValue(4).sharedM2)
        assertTrue(joined.effects.getValue(4).sharedM2 <= joined.effects.getValue(4).claimM2 + 1.0)
    }

    @Test
    fun aLandmarkInAMovedStripChangesHands() {
        val landmark = LandmarkPoint("well", at.lon(100.0), at.lat(92.0), START_MS)
        val claims = listOf(claim(1, "a", rect(0.0, 0.0, 200.0, 100.0)), claim(2, "b", rect(0.0, 0.0, 200.0, 82.0)))
        assertEquals(
            OwnerSet.solo("a"),
            World.replay(claims.take(1), landmarks = listOf(landmark)).landmarkHolders()["well"]?.owners,
        )
        val w = World.replay(claims, landmarks = listOf(landmark))
        assertEquals(OwnerSet.solo("b"), w.landmarkHolders()["well"]?.owners)
    }

    @Test
    fun deletingOrDisputingARunThatMovedStripsUndoesThemFromTheStart() {
        val claims =
            listOf(
                claim(1, "a", rect(0.0, 0.0, 200.0, 100.0)),
                claim(2, "b", rect(0.0, 0.0, 200.0, 82.0)),
                claim(3, "c", rect(0.0, -5.0, 200.0, 75.0), jointWith = 2),
            )
        val all = World.replay(claims)
        near(0.0, all.area("a"))
        // b's run deleted: a keeps its strip, and the replay is that without b's claim
        val retracted = World.replay(claims, listOf(LinkEventDto(1, LinkEvents.RETRACT, 2, null, "b", 1L)))
        val without = World.replay(claims.filter { it.seq != 2L }.map { it.copy(jointWith = null) })
        assertEquals(without.effects, retracted.effects)
        assertEquals(without.territory.byOwner.keys, retracted.territory.byOwner.keys)
        near(without.area("a"), retracted.area("a"))
        assertTrue(retracted.area("a") > 1_000.0)
        // "We didn't run together": c's claim is solo from the start, its strips go to c alone
        val voided = World.replay(claims, listOf(LinkEventDto(1, LinkEvents.VOID, 3, null, "b", 1L)))
        val solo = World.replay(claims.map { it.copy(jointWith = null) })
        assertEquals(solo.effects, voided.effects)
        assertEquals(solo.timeline, voided.timeline)
        near(0.0, voided.area("b", "c"))
    }

    @Test
    fun landAMovedStripGaveCanBeLost() {
        val claims =
            listOf(
                claim(1, "b", rect(0.0, 0.0, 200.0, 100.0)),
                // a's claim takes b's 18 m strip beside it too
                claim(2, "a", rect(0.0, 0.0, 200.0, 82.0)),
                claim(3, "c", rect(-10.0, -10.0, 210.0, 110.0)),
            )
        val w = World.replay(claims, checkpoints = CheckpointPolicy())
        val lost = w.history().lostLand("a", START_MS, w.territory)
        near(20_000.0, Areas.m2(lost))
    }

    @Test
    fun aFailingOpeningMovesNothing() {
        // A corner that is no number: the buffer throws
        val broken =
            ThinStrips.FACTORY.createMultiPolygon(
                arrayOf(
                    ThinStrips.FACTORY.createPolygon(
                        listOf(0.0 to 0.0, 100.0 to Double.NaN, 100.0 to 100.0, 0.0 to 100.0, 0.0 to 0.0)
                            .map { (x, y) ->
                                org.locationtech.jts.geom
                                    .Coordinate(x, y)
                            }.toTypedArray(),
                    ),
                ),
            )
        assertNull(ThinStrips.thin(broken, OWN_STRIP_HALF_WIDTH_M))
        // A strip 10 m wide now, but the land before cannot be opened: nothing counts as made
        val after =
            ThinStrips.FACTORY.toGeometry(
                org.locationtech.jts.geom
                    .Envelope(0.0, 200.0, 0.0, 10.0),
            )
        val afterM = ThinStrips.FACTORY.createMultiPolygon(arrayOf(after as org.locationtech.jts.geom.Polygon))
        val near = ThinStrips.grow(afterM, STRIP_NEAR_M)
        val reach =
            org.locationtech.jts.geom
                .Envelope(0.0, 200.0, 0.0, 10.0)
                .apply { expandBy(STRIP_REACH_M) }
        assertTrue(ThinStrips.created({ afterM }, afterM, OWN_STRIP_HALF_WIDTH_M, near, reach).isEmpty)
        assertTrue(ThinStrips.created({ broken }, afterM, OWN_STRIP_HALF_WIDTH_M, near, reach).isEmpty)
        assertTrue(ThinStrips.created({ error("unreadable") }, afterM, OWN_STRIP_HALF_WIDTH_M, near, reach).isEmpty)
        assertTrue(
            ThinStrips
                .created(
                    { ThinStrips.FACTORY.createMultiPolygon() },
                    afterM,
                    OWN_STRIP_HALF_WIDTH_M,
                    near,
                    reach,
                ).area >
                1_000.0,
        )
    }

    @Test
    fun roundLoopsLeaveCrescents() {
        // The same round loop 12 m off: the crescent left of a's land is under 20 m everywhere and goes to b
        val close = World.replay(listOf(claim(1, "a", circle(100.0)), claim(2, "b", circle(100.0, 12.0))))
        near(0.0, close.area("a"))
        // 40 m off: only the thin horns of the crescent go, the middle stays a's
        val far = World.replay(listOf(claim(1, "a", circle(100.0)), claim(2, "b", circle(100.0, 40.0))))
        val crescent = Areas.m2(Geo.difference(circle(100.0), circle(100.0, 40.0)))
        assertTrue(far.area("a") > 1_000.0 && far.area("a") < crescent - 50.0, "${far.area("a")} of $crescent")
    }

    @Test
    fun landCoOwnedWithAnOutsiderIsOtherPlayersLandForAJointRun() {
        val claims =
            listOf(
                claim(1, "x", rect(0.0, 0.0, 200.0, 100.0)),
                claim(2, "a", rect(0.0, 0.0, 200.0, 100.0), jointWith = 1),
                claim(3, "b", rect(0.0, 200.0, 200.0, 300.0)),
            )
        near(20_000.0, World.replay(claims).area("a", "x"))
        // a runs with b, over the land a shares with x: 25 m of it left stays x's and a's, 18 m goes, taken from x
        val wide =
            World.replay(
                claims +
                    claim(
                        4,
                        "a",
                        shape(rect(0.0, 0.0, 200.0, 75.0), rect(0.0, 200.0, 200.0, 300.0)),
                        jointWith = 3,
                    ),
            )
        near(5_000.0, wide.area("a", "x"))
        val thin =
            World.replay(
                claims +
                    claim(
                        4,
                        "a",
                        shape(rect(0.0, 0.0, 200.0, 82.0), rect(0.0, 200.0, 200.0, 300.0)),
                        jointWith = 3,
                    ),
            )
        near(0.0, thin.area("a", "x"))
        near(20_000.0, thin.area("a"), "to a's own part, which it borders")
        near(20_000.0, thin.area("a", "b"))
        val e = thin.effects.getValue(4)
        near(20_000.0, e.takenFrom["x"])
        assertNull(e.takenFrom["a"])
        near(20_000.0, e.stolenM2)
    }

    @Test
    fun aLoopClosedByHandMovesTheStripsItLeaves() {
        val own = claim(2, "b", rect(0.0, 0.0, 200.0, 60.0))
        // The line back adds the land up to 18 m short of a's edge: that strip goes to b with it (rules 21 and 33)
        val closing = claim(3, "b", rect(0.0, 60.0, 200.0, 82.0)).copy(runId = own.runId, closing = true)
        val w = World.replay(listOf(claim(1, "a", rect(0.0, 0.0, 200.0, 100.0)), own, closing))
        near(0.0, w.area("a"))
        near(20_000.0, w.area("b"))
        near(200.0 * 40.0, w.piece(3, "b"), "the strip ages with the closing")
        near(200.0 * 40.0, w.effects.getValue(3).claimM2)
        near(200.0 * 40.0, w.effects.getValue(3).takenFrom["a"])
    }
}
