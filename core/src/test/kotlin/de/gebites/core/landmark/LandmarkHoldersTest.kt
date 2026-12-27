package de.gebites.core.landmark

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.geo.NearPoint
import de.gebites.core.geo.ringM
import de.gebites.core.joint.LinkEvents
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import org.locationtech.jts.geom.Geometry
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Who holds a landmark and since when, as the world tells it now and the history at any time: the owners of the last
 * claim that passed close to its point, else of the land nearest to it, within reach.
 */
class LandmarkHoldersTest {
    private val proj = LocalProjection(50.1, 8.6)

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    /** A claim of a [sideM] square with its south west corner at [xM]/[yM] metres. */
    private fun claim(
        seq: Long,
        player: String,
        at: String,
        sideM: Double = 100.0,
        xM: Double = 0.0,
        yM: Double = 0.0,
        jointWith: Long? = null,
    ) = ClaimDto(seq, player, "run-$seq", ms(at), GeoCodec.toCoords(land(sideM, xM, yM)), jointWith)

    /** A landmark at [xM]/[yM] metres, approved at [approved]. */
    private fun landmark(
        approved: String,
        xM: Double = 50.0,
        yM: Double = 50.0,
        id: String = "l1",
    ) = LandmarkPoint(id, proj.lon(xM), proj.lat(yM), ms(approved))

    /** A claim of any [shape] (in degrees). */
    private fun claimOf(
        seq: Long,
        player: String,
        at: String,
        shape: Geometry,
        jointWith: Long? = null,
    ) = ClaimDto(seq, player, "run-$seq", ms(at), GeoCodec.toCoords(Geo.clean(shape)), jointWith)

    /** A polygon with [corners] in metres. */
    private fun shape(vararg corners: Pair<Double, Double>) =
        Geo.FACTORY.createPolygon(ringM(50.1, 8.6, corners.toList()))

    /** Half way between the east border of a 100 m square at 0 and the west border of one at [westM]. */
    private fun between(westM: Double = 130.0) =
        (land(100.0).envelopeInternal.maxX + land(100.0, westM).envelopeInternal.minX) / 2

    private fun holders(
        claims: List<ClaimDto>,
        landmarks: List<LandmarkPoint>,
    ) = World.replay(claims, landmarks = landmarks).landmarkHolders()

    @Test
    fun theHolderHoldsItSinceTheApprovalWhenTheyHadItBefore() {
        val claims = listOf(claim(1, "a", "2026-12-02T00:00:00Z"))
        val h = holders(claims, listOf(landmark("2026-12-03T00:00:00Z")))
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")), h["l1"])
    }

    @Test
    fun aTakerHoldsItSinceTheirClaim() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 30.0, yM = 30.0),
            )
        val h = holders(claims, listOf(landmark("2026-12-03T00:00:00Z")))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), h["l1"])
    }

    @Test
    fun claimingItAgainKeepsTheFirstTime() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-04T00:00:00Z"),
                claim(2, "a", "2026-12-05T00:00:00Z", xM = 30.0, yM = 30.0),
            )
        val h = holders(claims, listOf(landmark("2026-12-03T00:00:00Z")))
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-04T00:00:00Z")), h["l1"])
    }

    @Test
    fun takenAndTakenBackCountsFromTakingItBack() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 30.0, yM = 30.0),
                claim(3, "a", "2026-12-05T00:00:00Z", xM = 20.0, yM = 20.0),
            )
        val h = holders(claims, listOf(landmark("2026-12-03T00:00:00Z")))
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-05T00:00:00Z")), h["l1"])
    }

    @Test
    fun coOwnersHoldItTogetherAndNobodyHoldsAnUnclaimedOne() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-02T01:00:00Z", xM = 50.0, jointWith = 1),
            )
        val h =
            holders(
                claims,
                listOf(
                    landmark("2026-12-03T00:00:00Z", xM = 75.0),
                    landmark("2026-12-03T00:00:00Z", xM = 500.0, id = "far"),
                ),
            )
        assertEquals(LandmarkHolder(OwnerSet.of("a", "b"), ms("2026-12-03T00:00:00Z")), h["l1"])
        assertNull(h["far"])
    }

    @Test
    fun aDeletedRunGivesItBack() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 30.0, yM = 30.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z"))
        val retract = LinkEventDto(1, LinkEvents.RETRACT, 2, null, "b", ms("2026-12-05T00:00:00Z"))
        val back = LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z"))
        assertEquals(back, World.replay(claims, listOf(retract), landmarks = l).landmarkHolders()["l1"])
        // Marked retracted by the server: the same
        val marked = listOf(claims[0], claims[1].copy(retracted = true))
        assertEquals(back, holders(marked, l)["l1"])
        assertSameAsHistory(claims, l, listOf(retract))
    }

    @Test
    fun aManualJoinSharesItAndAnUnlinkUndoesThat() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                // b alone, 50 m east: x 50 to 100 overlaps a's
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 50.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 75.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(claims, l)["l1"])
        val join = LinkEventDto(1, LinkEvents.JOIN, 2, 1, "b", ms("2026-12-05T00:00:00Z"))
        assertEquals(
            LandmarkHolder(OwnerSet.of("a", "b"), ms("2026-12-04T00:00:00Z")),
            World.replay(claims, listOf(join), landmarks = l).landmarkHolders()["l1"],
        )
        assertSameAsHistory(claims, l, listOf(join))
        // Joint from the start, then "we didn't run together": b's alone
        val joint = listOf(claims[0], claims[1].copy(jointWith = 1))
        val void = LinkEventDto(1, LinkEvents.VOID, 2, null, "a", ms("2026-12-05T00:00:00Z"))
        assertEquals(OwnerSet.of("a", "b"), holders(joint, l)["l1"]?.owners)
        assertEquals(
            LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")),
            World.replay(joint, listOf(void), landmarks = l).landmarkHolders()["l1"],
        )
        assertSameAsHistory(joint, l, listOf(void))
    }

    @Test
    fun aJointClaimOutsideTheGroupsLandIsTheClaimersAlone() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-02T01:00:00Z", xM = 50.0, jointWith = 1),
            )
        // x 125: in b's claim, not in the shared land
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 125.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-03T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
    }

    @Test
    fun theHistoryGivesTheSameHolderAsTheWorldAtEveryClaim() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 30.0, yM = 30.0),
                claim(3, "b", "2026-12-05T00:00:00Z", xM = 40.0, yM = 40.0),
                claim(4, "c", "2026-12-06T00:00:00Z", xM = 60.0, jointWith = 3),
                claim(5, "a", "2026-12-07T00:00:00Z", xM = 20.0, yM = 20.0),
            )
        val points =
            listOf(
                landmark("2026-12-03T00:00:00Z"),
                landmark("2026-12-04T12:00:00Z", xM = 90.0, id = "l2"),
                landmark("2026-12-08T00:00:00Z", xM = 400.0, id = "l3"),
            )
        assertSameAsHistory(claims, points)
        // With a deletion and a dispute among them
        val links =
            listOf(
                LinkEventDto(1, LinkEvents.RETRACT, 2, null, "b", ms("2026-12-08T00:00:00Z")),
                LinkEventDto(2, LinkEvents.VOID, 4, null, "b", ms("2026-12-08T00:00:00Z")),
            )
        assertSameAsHistory(claims, points, links)
    }

    @Test
    fun landWithinReachTakesItWithoutCoveringIt() {
        // The loop passes 20 m west of the point
        val claims = listOf(claim(1, "a", "2026-12-04T00:00:00Z"))
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 120.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-04T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
    }

    @Test
    fun beyondReachNobodyHoldsIt() {
        val claims = listOf(claim(1, "a", "2026-12-04T00:00:00Z"))
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 126.0), landmark("2026-12-03T00:00:00Z", 50.0, 128.0, "n"))
        assertEquals(emptyMap(), holders(claims, l))
        assertSameAsHistory(claims, l)
    }

    @Test
    fun aClaimPassingWithin10MetresTakesItFromLandCoveringIt() {
        // b's newer land starts 2 m east of the point, in a's land
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 50.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 48.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
        // Either's gains elsewhere leave it with b, though a's land still covers the point
        val more =
            claims + claim(3, "a", "2026-12-05T00:00:00Z", xM = 2_000.0) +
                claim(4, "b", "2026-12-06T00:00:00Z", xM = 3_000.0) +
                claim(5, "a", "2026-12-07T00:00:00Z", xM = 2_050.0)
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(more, l)["l1"])
        assertSameAsHistory(more, l)
        // a runs past it again
        val again = more + claim(6, "a", "2026-12-08T00:00:00Z", xM = -45.0)
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-08T00:00:00Z")), holders(again, l)["l1"])
        assertSameAsHistory(again, l)
        // b deletes the run: a's all along
        val retract = LinkEventDto(1, LinkEvents.RETRACT, 2, null, "b", ms("2026-12-08T00:00:00Z"))
        assertEquals(
            LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")),
            World.replay(more, listOf(retract), landmarks = l).landmarkHolders()["l1"],
        )
        assertSameAsHistory(again, l, listOf(retract))
    }

    @Test
    fun aClaimPassingBeforeTheApprovalHoldsItFromTheApprovalOn() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 50.0),
            )
        val l = listOf(landmark("2026-12-06T00:00:00Z", xM = 48.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-06T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
    }

    @Test
    fun coveringBeatsAClaimMoreThan10MetresAway() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                // b's newer land starts 12 m east of the point
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 50.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 38.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
    }

    @Test
    fun exactly10MetresTakesItAndAMillimetreMoreDoesNot() {
        val west = land(100.0, 50.0).envelopeInternal.minX
        val kx = LocalProjection(proj.lat(50.0), 0.0).x(1.0)
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 50.0),
            )
        val at = { m: Double -> LandmarkPoint("l1", west - m / kx, proj.lat(50.0), ms("2026-12-03T00:00:00Z")) }
        assertEquals(OwnerSet.solo("b"), holders(claims, listOf(at(10.0)))["l1"]?.owners)
        assertEquals(OwnerSet.solo("b"), holders(claims, listOf(at(10.0009)))["l1"]?.owners)
        assertEquals(OwnerSet.solo("a"), holders(claims, listOf(at(10.0011)))["l1"]?.owners)
        assertSameAsHistory(claims, listOf(at(10.0)))
        assertSameAsHistory(claims, listOf(at(10.0011)))
    }

    @Test
    fun aStripMovedByRule33TakesItWithTheClaim() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                // b passes 2 m east of the point
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 50.0),
                // c takes b's land from 24 m east of the point on: the strip left is b's, 2 to 24 m away
                claim(3, "c", "2026-12-05T00:00:00Z", xM = 72.0),
                // c again, from 60 on: b's strip of 10 m is too thin and goes to c, 2 m from the point
                claim(4, "c", "2026-12-06T00:00:00Z", xM = 60.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 48.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(claims.take(3), l)["l1"])
        assertEquals(LandmarkHolder(OwnerSet.solo("c"), ms("2026-12-06T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
    }

    @Test
    fun aJointClaimPassingByTakesItForTheOwnersOfItsNearestPart() {
        val a = claim(1, "a", "2026-12-02T00:00:00Z", sideM = 300.0)
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 48.0))
        // b and c run together past it, 2 m east: both hold it
        val together =
            listOf(
                a,
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 50.0),
                claim(3, "c", "2026-12-04T01:00:00Z", xM = 50.0, jointWith = 2),
            )
        assertEquals(LandmarkHolder(OwnerSet.of("b", "c"), ms("2026-12-04T01:00:00Z")), holders(together, l)["l1"])
        assertSameAsHistory(together, l)
        // Only c's own part passes it, the shared land starts 52 m east: c's alone
        val ownPart =
            listOf(
                a,
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 100.0),
                claim(3, "c", "2026-12-04T01:00:00Z", xM = 50.0, jointWith = 2),
            )
        assertEquals(LandmarkHolder(OwnerSet.solo("c"), ms("2026-12-04T01:00:00Z")), holders(ownPart, l)["l1"])
        assertSameAsHistory(ownPart, l)
        // c's older land covering the point does not count for the claim: they share it
        val older = listOf(a.copy(playerId = "c")) + together.drop(1)
        assertEquals(OwnerSet.of("b", "c"), holders(older, l)["l1"]?.owners)
        assertSameAsHistory(older, l)
        // "We didn't run together": c's alone
        val void = LinkEventDto(1, LinkEvents.VOID, 3, null, "b", ms("2026-12-05T00:00:00Z"))
        assertEquals(
            OwnerSet.solo("c"),
            World.replay(together, listOf(void), landmarks = l).landmarkHolders()["l1"]?.owners,
        )
        assertSameAsHistory(together, l, listOf(void))
    }

    @Test
    fun theNearerOfTwoLandsHoldsIt() {
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 112.0))
        // a's land 12 m west of the point, b's 18 m east of it, in either order
        val aFirst =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 130.0),
            )
        val bFirst =
            listOf(
                claim(1, "b", "2026-12-02T00:00:00Z", xM = 130.0),
                claim(2, "a", "2026-12-04T00:00:00Z"),
            )
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")), holders(aFirst, l)["l1"])
        // b held it until a's land came nearer
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-04T00:00:00Z")), holders(bFirst, l)["l1"])
        assertSameAsHistory(aFirst, l)
        assertSameAsHistory(bFirst, l)
    }

    @Test
    fun aBorderThroughThePointGoesToTheLastClaimThere() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 100.0),
            )
        // On the border both lands share: 0 m from both
        val border = land(100.0, 100.0).envelopeInternal.minX
        assertEquals(border, land(100.0).envelopeInternal.maxX)
        val l = listOf(LandmarkPoint("l1", border, proj.lat(50.0), ms("2026-12-03T00:00:00Z")))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(claims, l)["l1"])
        // a gains land far away: b's claim took it, so it stays b's
        val more = claims + claim(3, "a", "2026-12-05T00:00:00Z", xM = 2_000.0)
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(more, l)["l1"])
        assertSameAsHistory(more, l)
    }

    @Test
    fun losingLandHandsItOnToTheNextNearestOrToNobody() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z", xM = 130.0),
                claim(2, "b", "2026-12-04T00:00:00Z"),
                // c's land covers the point, all of a's and the east half of b's
                claim(3, "c", "2026-12-05T00:00:00Z", sideM = 200.0, xM = 50.0, yM = -50.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 112.0))
        // b took it from a, c took it from b
        assertEquals(LandmarkHolder(OwnerSet.solo("c"), ms("2026-12-05T00:00:00Z")), holders(claims, l)["l1"])
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(claims.take(2), l)["l1"])
        // c deletes the run: b's again, from the start
        val retractC = LinkEventDto(1, LinkEvents.RETRACT, 3, null, "c", ms("2026-12-06T00:00:00Z"))
        assertEquals(
            LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")),
            World.replay(claims, listOf(retractC), landmarks = l).landmarkHolders()["l1"],
        )
        // b deletes theirs too: a's, the next nearest within reach, since the approval
        val retractB = LinkEventDto(2, LinkEvents.RETRACT, 2, null, "b", ms("2026-12-06T00:00:00Z"))
        val both = listOf(retractC, retractB)
        assertEquals(
            LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")),
            World.replay(claims, both, landmarks = l).landmarkHolders()["l1"],
        )
        assertSameAsHistory(claims, l, both)
        // Without a, nobody is within reach once both runs are deleted
        val withoutA = claims.drop(1)
        assertEquals(
            LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")),
            World.replay(withoutA, listOf(retractC), landmarks = l).landmarkHolders()["l1"],
        )
        assertNull(World.replay(withoutA, both, landmarks = l).landmarkHolders()["l1"])
        assertSameAsHistory(withoutA, l, both)
    }

    @Test
    fun exactly25MetresIsWithinReachAndAMillimetreMoreIsNot() {
        val east = land(100.0).envelopeInternal.maxX
        val kx = LocalProjection(proj.lat(50.0), 0.0).x(1.0)
        val claims = listOf(claim(1, "a", "2026-12-04T00:00:00Z"))
        val at = { m: Double -> LandmarkPoint("l1", east + m / kx, proj.lat(50.0), ms("2026-12-03T00:00:00Z")) }
        assertEquals(OwnerSet.solo("a"), holders(claims, listOf(at(25.0)))["l1"]?.owners)
        assertEquals(OwnerSet.solo("a"), holders(claims, listOf(at(25.0009)))["l1"]?.owners)
        assertNull(holders(claims, listOf(at(25.0011)))["l1"])
        assertSameAsHistory(claims, listOf(at(25.0)))
    }

    @Test
    fun aTieOfDistanceGoesToTheNewerLand() {
        // Exactly half way between a's and b's land, 15 m from each
        val l = listOf(LandmarkPoint("l1", between(), proj.lat(50.0), ms("2026-12-03T00:00:00Z")))
        val aFirst = listOf(claim(1, "a", "2026-12-02T00:00:00Z"), claim(2, "b", "2026-12-04T00:00:00Z", xM = 130.0))
        val bFirst = listOf(claim(1, "b", "2026-12-02T00:00:00Z", xM = 130.0), claim(2, "a", "2026-12-04T00:00:00Z"))
        assertEquals(LandmarkHolder(OwnerSet.solo("b"), ms("2026-12-04T00:00:00Z")), holders(aFirst, l)["l1"])
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-04T00:00:00Z")), holders(bFirst, l)["l1"])
        assertSameAsHistory(aFirst, l)
        assertSameAsHistory(bFirst, l)
    }

    @Test
    fun aTiedOwnerGainingThroughAJointClaimTakesIt() {
        val l = listOf(LandmarkPoint("l1", between(), proj.lat(50.0), ms("2026-12-03T00:00:00Z")))
        val tie =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-02T01:00:00Z", xM = 130.0),
                claim(3, "c", "2026-12-02T02:00:00Z", xM = 2_000.0),
            )
        assertEquals(OwnerSet.solo("b"), holders(tie, l)["l1"]?.owners)
        // a runs with c far away, partly beyond c's land: a's own land gains
        val partly = tie + claim(4, "a", "2026-12-04T00:00:00Z", xM = 2_050.0, jointWith = 3)
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-04T00:00:00Z")), holders(partly, l)["l1"])
        assertSameAsHistory(partly, l)
        // Wholly within c's land: only the land a and c share gains, b keeps it
        val within = tie + claim(4, "a", "2026-12-04T00:00:00Z", sideM = 50.0, xM = 2_020.0, jointWith = 3)
        assertEquals(OwnerSet.solo("b"), holders(within, l)["l1"]?.owners)
        assertSameAsHistory(within, l)
    }

    @Test
    fun aTiedOwnerLosingAllItsLandHandsItOn() {
        val l = listOf(LandmarkPoint("l1", between(), proj.lat(50.0), ms("2026-12-03T00:00:00Z")))
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-02T01:00:00Z", xM = 130.0),
                // c takes all of b's land: as near as a, and newer
                claim(3, "c", "2026-12-04T00:00:00Z", xM = 130.0),
            )
        assertEquals(LandmarkHolder(OwnerSet.solo("c"), ms("2026-12-04T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
        // c's run deleted too: a, the only land left
        val retract = LinkEventDto(1, LinkEvents.RETRACT, 3, null, "c", ms("2026-12-05T00:00:00Z"))
        val alone = World.replay(claims.take(1) + claims[2], listOf(retract), landmarks = l).landmarkHolders()
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")), alone["l1"])
        assertSameAsHistory(claims, l, listOf(retract))
    }

    @Test
    fun aClaimWhoseEnvelopeOnlyMeetsTheBoxChangesNothing() {
        // a holds it from 20 m
        val first = claim(1, "a", "2026-12-02T00:00:00Z", xM = 170.0, yM = 100.0)
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 150.0, yM = 150.0))
        // b's triangle: its envelope holds the landmark's box, the land itself stays 70 m away
        val triangle = claimOf(2, "b", "2026-12-04T00:00:00Z", shape(0.0 to 0.0, 200.0 to 0.0, 0.0 to 200.0))
        // c's square ends 25.02 m west of the point: in the box, out of reach
        val edge = claim(3, "c", "2026-12-05T00:00:00Z", sideM = 50.0, xM = 150.0 - 25.02 - 50.0, yM = 300.0)
        val claims = listOf(first, triangle, edge)
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
        val unheld = listOf(landmark("2026-12-03T00:00:00Z", xM = 150.0, yM = 325.0))
        assertNull(holders(claims, unheld)["l1"])
        assertSameAsHistory(claims, unheld)
    }

    @Test
    fun aFarClaimCuttingTheHoldersLandKeepsIt() {
        // a's long strip, the landmark 10 m north of its west end
        val strip =
            claimOf(
                1,
                "a",
                "2026-12-02T00:00:00Z",
                shape(
                    0.0 to 0.0,
                    1_000.0 to 0.0,
                    1_000.0 to 100.0,
                    0.0 to 100.0,
                ),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 50.0, yM = 110.0))
        // b cuts the strip 800 m away, a's land is rewritten
        val claims = listOf(strip, claim(2, "b", "2026-12-04T00:00:00Z", xM = 800.0, yM = 50.0))
        assertEquals(LandmarkHolder(OwnerSet.solo("a"), ms("2026-12-03T00:00:00Z")), holders(claims, l)["l1"])
        assertSameAsHistory(claims, l)
    }

    @Test
    fun aLargePolygonAndManyLandmarksReplayQuickly() {
        // a's disc of 3 km radius with 40 000 vertices, 200 landmarks 10 m outside its border, 60 claims cutting it
        val n = 40_000
        val r = 3_000.0
        val disc =
            (0 until n).map { i ->
                val t = 2 * Math.PI * i / n
                r * Math.cos(t) to r * Math.sin(t)
            }
        val points =
            (0 until 200).map { i ->
                val t = 2 * Math.PI * i / 200
                LandmarkPoint(
                    "l$i",
                    proj.lon((r + 10) * Math.cos(t)),
                    proj.lat((r + 10) * Math.sin(t)),
                    ms("2026-12-01T00:00:00Z"),
                )
            }
        val claims =
            listOf(claimOf(1, "a", "2026-12-02T00:00:00Z", shape(*disc.toTypedArray()))) +
                (0 until 60).map { i ->
                    val t = 2 * Math.PI * (i + 0.5) / 60
                    claim(
                        i + 2L,
                        "b",
                        "2026-12-03T00:00:00Z",
                        sideM = 40.0,
                        xM = (r - 20) * Math.cos(t),
                        yM =
                            (r - 20) * Math.sin(t),
                    )
                }
        val started = System.nanoTime()
        val held = holders(claims, points)
        val seconds = (System.nanoTime() - started) / 1e9
        assertEquals(200, held.size)
        // About 8 s on a dev machine since the thin strip rule (5 s before), CI runners take about three times as long:
        // the bound catches a blow-up, not a few seconds.
        assertTrue(seconds < 45, "took $seconds s")
    }

    @Test
    fun coOwnedLandWithinReachGivesEachCoOwnerTheBonus() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-02T01:00:00Z", xM = 50.0, jointWith = 1),
            )
        // 10 m north of the shared land (x 50 to 100), 27 m from each one's own
        val l = listOf(landmark("2026-12-03T00:00:00Z", xM = 75.0, yM = 110.0))
        assertEquals(LandmarkHolder(OwnerSet.of("a", "b"), ms("2026-12-03T00:00:00Z")), holders(claims, l)["l1"])
        val bonus =
            World
                .replay(claims, landmarks = l)
                .timeline
                .last()
                .bonusM2
        assertEquals(mapOf("a" to LANDMARK_M2, "b" to LANDMARK_M2), bonus)
        assertSameAsHistory(claims, l)
    }

    @Test
    fun theWorldFollowsTheTerritoryOnAMixedLog() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 115.0),
                claim(3, "c", "2026-12-05T00:00:00Z", sideM = 40.0, xM = 90.0, yM = 120.0),
                claim(4, "a", "2026-12-06T00:00:00Z", xM = 60.0, yM = 60.0, jointWith = 2),
                claim(5, "b", "2026-12-07T00:00:00Z", sideM = 30.0, xM = 100.0, yM = 30.0),
                claim(6, "d", "2026-12-08T00:00:00Z", sideM = 300.0, xM = -100.0, yM = 175.0),
            )
        val points =
            listOf(
                landmark("2026-12-03T00:00:00Z", xM = 108.0),
                landmark("2026-12-03T00:00:00Z", xM = 100.0, yM = 140.0, id = "l2"),
                landmark("2026-12-04T00:00:00Z", xM = 240.0, yM = 50.0, id = "l3"),
                landmark("2026-12-04T00:00:00Z", xM = 40.0, yM = 170.0, id = "l4"),
            )
        assertSameAsHistory(claims, points)
        val links =
            listOf(
                LinkEventDto(1, LinkEvents.RETRACT, 2, null, "b", ms("2026-12-09T00:00:00Z")),
                LinkEventDto(2, LinkEvents.VOID, 4, null, "b", ms("2026-12-09T00:00:00Z")),
            )
        assertSameAsHistory(claims, points, links)
        assertSameAsHistory(claims, points, links.drop(1))
    }

    /**
     * After every prefix of [claims], the world's holders are the rule worked out from the territory then (see
     * [byTheRule], every landmark looked at after every claim), and those the history of the whole log gives: from the
     * holdings up to then ([LandmarkHolder.of], without retracted claims, as the history leaves them out) and from the
     * whole holdings at the prefix's last seq ([LandmarkHolder.at]).
     */
    private fun assertSameAsHistory(
        claims: List<ClaimDto>,
        points: List<LandmarkPoint>,
        links: List<LinkEventDto> = emptyList(),
    ) {
        val whole = World.replay(claims, links, CheckpointPolicy(), points)
        val history = whole.history()
        val rules = points.associate { it.id to byTheRule(whole, it) }
        val retracted = LinkEvents.retracted(links) + claims.filter { it.retracted }.map { it.seq }
        for (upTo in 0..claims.size) {
            val prefix = claims.take(upTo)
            val world = World.replay(prefix, links, landmarks = points).landmarkHolders()
            val applied = prefix.count { it.seq !in retracted }
            for (p in points) {
                val holdings = history.landmarkHoldings(p.id)
                val upToNow = history.landmarkHoldings(p.id, applied)
                val rule = rules.getValue(p.id)[applied]
                assertEquals(rule, world[p.id]?.owners, "${p.id} after $upTo claims, by the rule")
                assertEquals(world[p.id], LandmarkHolder.of(upToNow, p.approvedAtMs), "${p.id} after $upTo claims")
                assertEquals(
                    world[p.id],
                    LandmarkHolder.at(holdings, prefix.lastOrNull()?.seq, p.approvedAtMs),
                    "${p.id} after $upTo claims, by seq",
                )
            }
        }
    }

    /** Who holds [p] after each number of claims applied to [world], worked out claim by claim without shortcuts. */
    private fun byTheRule(
        world: World,
        p: LandmarkPoint,
    ): List<OwnerSet?> {
        val history = world.history()
        val reach = NearPoint(p.lon, p.lat, LANDMARK_REACH_M)
        val take = NearPoint(p.lon, p.lat, LANDMARK_TAKE_M)
        val out = arrayListOf<OwnerSet?>(null)
        var taker: OwnerSet? = null
        for (n in 1..history.size) {
            val c = world.claim(history.seqAt(n - 1))!!
            val now = history.territoryAt(n)
            val g = Geo.union(GeoCodec.fromCoords(c.coordinates), history.movedLand(c.seq))
            if (take.distanceMm(g) != null) {
                // Only a group's claim makes land of its runner with others
                val group = OwnerSet.of(world.effects.getValue(c.seq).owners + c.playerId)
                taker =
                    listOf(group, OwnerSet.solo(c.playerId)).distinct().minByOrNull { o ->
                        now.byOwner[o]?.let { reach.distanceMm(Geo.intersection(it, g)) } ?: Long.MAX_VALUE
                    }
            } else if (taker != null && now.byOwner[taker]?.let(take::distanceMm) == null) {
                taker = null
            }
            out += taker ?: World.nearestOwners(now, reach).first
        }
        return out
    }
}
