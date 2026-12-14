package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.LinkEvents
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldJointTest {
    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double = 0.0,
        yM: Double = 0.0,
        jointWith: Long? = null,
    ) = ClaimDto(seq, player, "run-$seq", 1_000L * seq, GeoCodec.toCoords(land(sideM, xM, yM)), jointWith)

    private fun near(
        expected: Double,
        actual: Double?,
    ) = assertEquals(expected, actual ?: 0.0, 50.0)

    private fun World.area(vararg ids: String): Double =
        territory.byOwner[OwnerSet.of(*ids)]?.let {
            de.gebites.core.geo.Areas
                .m2(it)
        } ?: 0.0

    /** a's square at 0, b's shifted 50 m east and linked to it: half of each overlaps. */
    private val pair = listOf(claim(1, "a", 100.0), claim(2, "b", 100.0, 50.0, jointWith = 1))

    @Test
    fun overlapIsSharedTheRestSolo() {
        val w = World.replay(pair)
        near(5_000.0, w.area("a", "b"))
        near(5_000.0, w.area("a"))
        near(5_000.0, w.area("b"))
        near(10_000.0, w.territory.areaM2("a"))
        near(10_000.0, w.territory.areaM2("b"))
        val e = w.effects.getValue(2)
        assertTrue(e.takenFrom.isEmpty(), "${e.takenFrom}")
        assertEquals(listOf("a", "b"), e.owners)
        near(5_000.0, e.sharedM2)
        assertEquals(1L, e.jointWith)
        // New to b: all of its square
        near(10_000.0, e.gainedM2)
        assertEquals(mapOf(1L to listOf(2L)), w.groups)
        assertEquals(1L, w.rootOf(2))
        assertTrue(w.isJoint(2))
        assertFalse(w.isJoint(1))
        assertEquals(listOf("a", "b"), w.groupPlayers(1))
    }

    @Test
    fun whoeverSyncsFirstTheMapIsTheSame() {
        val ab = World.replay(pair)
        val ba = World.replay(listOf(claim(1, "b", 100.0, 50.0), claim(2, "a", 100.0, jointWith = 1)))
        for (ids in listOf(arrayOf("a"), arrayOf("b"), arrayOf("a", "b"))) near(ab.area(*ids), ba.area(*ids))
        assertEquals(ab.territory.areasM2.keys, ba.territory.areasM2.keys)
        for ((id, m2) in ab.territory.areasM2) near(m2, ba.territory.areasM2[id])
    }

    @Test
    fun anOutsiderTakesFromAllOwners() {
        val w = World.replay(pair + claim(3, "c", 300.0, -100.0, -100.0))
        val taken = w.effects.getValue(3).takenFrom
        assertEquals(setOf("a", "b"), taken.keys)
        near(10_000.0, taken["a"])
        near(10_000.0, taken["b"])
        assertTrue(
            w.territory.byOwner.keys
                .all { it.key == "c" },
        )
    }

    @Test
    fun aPartnersSoloRunTakesFromTheOthers() {
        val w = World.replay(pair + claim(3, "b", 100.0))
        val e = w.effects.getValue(3)
        assertEquals(setOf("a"), e.takenFrom.keys)
        near(10_000.0, e.takenFrom["a"])
        near(15_000.0, w.territory.areaM2("b"))
        assertEquals(0.0, w.territory.areaM2("a"))
        assertNull(e.jointWith)
    }

    @Test
    fun aVoidedLinkIsSoloFromTheStart() {
        val void = LinkEventDto(1, LinkEvents.VOID, 2, null, "a", 5_000)
        val voided = World.replay(pair + claim(3, "c", 30.0, 500.0), listOf(void))
        val stripped = World.replay(pair.map { it.copy(jointWith = null) } + claim(3, "c", 30.0, 500.0))
        assertEquals(stripped.effects, voided.effects)
        assertEquals(stripped.timeline, voided.timeline)
        assertTrue(voided.groups.isEmpty())
        assertNull(voided.linkedAt(2))
    }

    @Test
    fun aThirdRunnerJoinsTheRootsGroup() {
        val w = World.replay(pair + claim(3, "c", 100.0, 25.0, jointWith = 2))
        val e = w.effects.getValue(3)
        assertEquals(1L, e.jointWith)
        assertEquals(listOf("a", "b", "c"), e.owners)
        assertEquals(mapOf(1L to listOf(2L, 3L)), w.groups)
        assertEquals(listOf(1L, 2L, 3L), w.group(1))
        // c's square lies within the union of a and b: all of it is shared by the three, and so are the 25 m strips of
        // a's and b's land it leaves on either side (rule 33)
        near(15_000.0, w.area("a", "b", "c"))
        near(15_000.0, e.sharedM2)
    }

    @Test
    fun invalidLinksFallBackToSolo() {
        val solo = { w: World, seq: Long -> assertNull(w.effects.getValue(seq).jointWith, "claim $seq") }
        // Unknown target
        solo(World.replay(listOf(claim(1, "a", 100.0), claim(2, "b", 100.0, jointWith = 99))), 2)
        // A target that is not earlier
        solo(World.replay(listOf(claim(1, "a", 100.0, jointWith = 2), claim(2, "b", 100.0))), 1)
        // The player is in the group already
        solo(World.replay(pair + claim(3, "a", 100.0, 20.0, jointWith = 1)), 3)
        solo(World.replay(pair + claim(3, "b", 100.0, 20.0, jointWith = 2)), 3)
    }

    @Test
    fun incrementalApplyEqualsReplay() {
        val claims = pair + claim(3, "c", 100.0, 25.0, jointWith = 1) + claim(4, "d", 60.0, 10.0)
        val stepwise = World()
        claims.forEach { stepwise.apply(it) }
        val replayed = World.replay(claims.reversed())
        assertEquals(stepwise.effects, replayed.effects)
        assertEquals(stepwise.timeline, replayed.timeline)
        assertEquals(stepwise.territory.byOwner.keys, replayed.territory.byOwner.keys)
        for ((k, g) in stepwise.territory.byOwner) assertTrue(g.equalsExact(replayed.territory.byOwner.getValue(k)))
    }

    @Test
    fun aJoinEventReplaysLikeAnAutomaticLink() {
        val unlinked = listOf(claim(1, "a", 100.0), claim(2, "b", 100.0, 50.0))
        val join = LinkEventDto(1, LinkEvents.JOIN, 2, 1, "b", 7_000)
        val joined = World.replay(unlinked, listOf(join))
        val automatic = World.replay(pair)
        assertEquals(automatic.effects, joined.effects)
        assertEquals(automatic.timeline, joined.timeline)
        assertEquals(2_000L, automatic.linkedAt(2))
        assertEquals(7_000L, joined.linkedAt(2))
        assertNull(joined.linkedAt(1))
        // The last event wins: void after join is solo again, join after void links again
        val void = LinkEventDto(2, LinkEvents.VOID, 2, null, "a", 8_000)
        assertTrue(World.replay(unlinked, listOf(join, void)).groups.isEmpty())
        assertEquals(mapOf(1L to listOf(2L)), World.replay(pair, listOf(void, join.copy(seq = 3))).groups)
    }

    @Test
    fun aJoinWithAMemberResolvesToTheRoot() {
        // c joins b's claim 2 by consent: 2 is a member of 1's group, so c joins that group
        val claims = pair + claim(3, "c", 100.0, 25.0)
        val join = LinkEventDto(1, LinkEvents.JOIN, 3, 2, "c", 9_000)
        val w = World.replay(claims, listOf(join))
        assertEquals(1L, w.effects.getValue(3).jointWith)
        assertEquals(listOf("a", "b", "c"), w.groupPlayers(1))
        assertEquals(9_000L, w.linkedAt(3))
    }

    @Test
    fun aJoinIntoAGroupHoldingThePlayerIsSolo() {
        val claims = pair + claim(3, "b", 100.0, 25.0)
        val join = LinkEventDto(1, LinkEvents.JOIN, 3, 1, "a", 9_000)
        val w = World.replay(claims, listOf(join))
        assertNull(w.effects.getValue(3).jointWith)
        assertNull(w.linkedAt(3))
    }
}
