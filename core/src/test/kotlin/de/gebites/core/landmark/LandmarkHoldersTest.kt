package de.gebites.core.landmark

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.joint.LinkEvents
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Who holds a landmark and since when, as the world tells it now and the history at any time. */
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

    /**
     * After every prefix of [claims], the world's holders are those the history of the whole log gives: from the
     * holdings up to then ([LandmarkHolder.of], without retracted claims, as the history leaves them out) and from the
     * whole holdings at the prefix's last seq ([LandmarkHolder.at]).
     */
    private fun assertSameAsHistory(
        claims: List<ClaimDto>,
        points: List<LandmarkPoint>,
        links: List<LinkEventDto> = emptyList(),
    ) {
        val history = World.replay(claims, links, CheckpointPolicy(), points).history()
        val retracted = LinkEvents.retracted(links) + claims.filter { it.retracted }.map { it.seq }
        for (upTo in 0..claims.size) {
            val prefix = claims.take(upTo)
            val world = World.replay(prefix, links, landmarks = points).landmarkHolders()
            val applied = prefix.count { it.seq !in retracted }
            for (p in points) {
                val holdings = history.pointHistory(p.lon, p.lat)
                val upToNow = history.pointHistory(p.lon, p.lat, applied)
                assertEquals(world[p.id], LandmarkHolder.of(upToNow, p.approvedAtMs), "${p.id} after $upTo claims")
                assertEquals(
                    world[p.id],
                    LandmarkHolder.at(holdings, prefix.lastOrNull()?.seq, p.approvedAtMs),
                    "${p.id} after $upTo claims, by seq",
                )
            }
        }
    }
}
