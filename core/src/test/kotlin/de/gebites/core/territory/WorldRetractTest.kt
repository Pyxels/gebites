package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.JoinCandidates
import de.gebites.core.joint.LinkEvents
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldRetractTest {
    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double = 0.0,
        yM: Double = 0.0,
        jointWith: Long? = null,
    ) = ClaimDto(seq, player, "run-$seq", 1_000L * seq, GeoCodec.toCoords(land(sideM, xM, yM)), jointWith)

    private fun retract(
        seq: Long,
        claim: Long,
    ) = LinkEventDto(seq, LinkEvents.RETRACT, claim, null, "p", 50_000L + seq)

    private fun assertSameWorld(
        expected: World,
        actual: World,
    ) {
        assertEquals(expected.effects, actual.effects)
        assertEquals(expected.timeline, actual.timeline)
        assertEquals(expected.groups, actual.groups)
        assertEquals(expected.territory.byOwner.keys, actual.territory.byOwner.keys)
        for ((k, g) in expected.territory.byOwner) {
            assertTrue(g.equalsExact(actual.territory.byOwner.getValue(k)), "land of $k")
        }
    }

    /** a holds a square; b takes half of it; c takes a corner of b's land; d claims elsewhere. */
    private val claims =
        listOf(
            claim(1, "a", 100.0),
            claim(2, "b", 100.0, 50.0),
            claim(3, "c", 40.0, 70.0, 10.0),
            claim(4, "d", 50.0, 500.0),
        )

    @Test
    fun retractingAClaimEqualsReplayWithoutIt() {
        val retracted = World.replay(claims, listOf(retract(1, 2)))
        val without = World.replay(claims.filter { it.seq != 2L })
        assertSameWorld(without, retracted)
        assertNull(retracted.claim(2))
        assertTrue(retracted.isRetracted(2))
        assertFalse(retracted.isRetracted(3))
        // b's half goes back to a, except the corner c took (0.12 ha) and the 10 m strip below it that went with it
        // (0.03 ha, rule 33), now taken from a, not from b
        assertEquals(8_500.0, retracted.territory.areaM2("a"), 5.0)
        assertEquals(0.0, retracted.territory.areaM2("b"))
        assertEquals(
            setOf("a"),
            retracted.effects
                .getValue(3)
                .takenFrom.keys,
        )
        // Scores follow from the timeline: no entry for the retracted claim
        assertEquals(3, retracted.timeline.size)
    }

    @Test
    fun aRetractedRootDissolvesTheGroup() {
        val group =
            listOf(
                claim(1, "a", 100.0),
                claim(2, "b", 100.0, 50.0, jointWith = 1),
                claim(3, "c", 100.0, 25.0, jointWith = 1),
            )
        val joined = World.replay(group)
        assertEquals(mapOf(1L to listOf(2L, 3L)), joined.groups)
        // A manual join into the root falls back the same way
        val join = LinkEventDto(1, LinkEvents.JOIN, 4, 1, "d", 9_000)
        val all = group + claim(4, "d", 100.0, 10.0)
        val w = World.replay(all, listOf(join, retract(2, 1)))
        assertTrue(w.groups.isEmpty())
        for (seq in 2L..4L) {
            assertNull(w.effects.getValue(seq).jointWith, "claim $seq")
            assertFalse(w.isJoint(seq))
            assertNull(w.linkedAt(seq))
        }
        // Each member counts as solo: the later wins the overlap
        val solo = World.replay(all.drop(1).map { it.copy(jointWith = null) })
        assertSameWorld(solo, w)
    }

    @Test
    fun retractingAMemberLeavesTheRestOfTheGroup() {
        val group =
            listOf(
                claim(1, "a", 100.0),
                claim(2, "b", 100.0, 50.0, jointWith = 1),
                claim(3, "c", 100.0, 25.0, jointWith = 1),
            )
        val w = World.replay(group, listOf(retract(1, 2)))
        assertEquals(mapOf(1L to listOf(3L)), w.groups)
        assertEquals(listOf("a", "c"), w.groupPlayers(1))
    }

    @Test
    fun incrementalApplyAfterARetractEqualsAFullReplay() {
        val links = listOf(retract(1, 2))
        // The phone may hold the event before the claims arrive
        val stepwise =
            World(LinkEvents.overrides(links), LinkEvents.joinedAt(links), LinkEvents.retracted(links))
        val effects = claims.map { stepwise.apply(it) }
        assertNull(effects[1])
        assertSameWorld(World.replay(claims, links), stepwise)
        // A claim after the retracted one still applies in order
        val next = claim(5, "e", 30.0, 300.0)
        val replayed = World.replay(claims + next, links)
        stepwise.apply(next)
        assertSameWorld(replayed, stepwise)
    }

    @Test
    fun aClaimServedRetractedIsSkippedWithoutItsLand() {
        val blank = claims.map { if (it.seq == 2L) it.copy(coordinates = emptyList(), retracted = true) else it }
        val w = World.replay(blank)
        assertSameWorld(World.replay(claims, listOf(retract(1, 2))), w)
        assertTrue(w.isRetracted(2))
        // With its event as well, in either order
        assertSameWorld(w, World.replay(blank, listOf(retract(1, 2))))
        assertTrue(JoinCandidates.of(blank, w::rootOf, 3, 3_000).none { it.seq == 2L })
        assertEquals(0.0, JoinCandidates.overlapM2(blank[1], blank[0]))
    }

    @Test
    fun retractedClaimsAreNoJoinCandidates() {
        val pair = listOf(claim(1, "a", 100.0), claim(2, "b", 100.0, 50.0))
        val w = World.replay(pair, listOf(retract(1, 1)))
        val retracted = LinkEvents.retracted(listOf(retract(1, 1)))
        assertTrue(JoinCandidates.isCandidate(pair, w::rootOf, 1, 2, 3_000))
        assertFalse(JoinCandidates.isCandidate(pair, w::rootOf, 1, 2, 3_000, retracted))
        assertEquals(listOf(1L), JoinCandidates.of(pair, w::rootOf, 2, 3_000).map { it.seq })
        assertTrue(JoinCandidates.of(pair, w::rootOf, 2, 3_000, retracted).isEmpty())
        assertTrue(JoinCandidates.of(pair, w::rootOf, 1, 3_000, retracted).isEmpty())
    }
}
