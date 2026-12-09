package de.gebites.core.joint

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HOUR = 60 * 60 * 1000L

/** Shortly after the claims of the tests (whose later one counts from its acceptance). */
private const val NOW = 7 * HOUR

class JoinCandidatesTest {
    private fun claim(
        seq: Long,
        player: String,
        xM: Double = 0.0,
        atMs: Long = seq * HOUR,
        jointWith: Long? = null,
    ) = ClaimDto(seq, player, "r$seq", atMs, GeoCodec.toCoords(land(100.0, xM)), jointWith)

    private fun candidates(
        claims: List<ClaimDto>,
        mySeq: Long,
        links: List<LinkEventDto> = emptyList(),
    ): List<Long> {
        val w = World.replay(claims, links)
        return JoinCandidates.of(claims, w::rootOf, mySeq, NOW).map { it.seq }
    }

    @Test
    fun othersOverlappingWithinADay() {
        val claims =
            listOf(
                claim(1, "me"),
                // Half over mine, a quarter over mine, far away, another of mine, a day and more later
                claim(2, "ann", 50.0),
                claim(3, "bob", 75.0),
                claim(4, "cat", 5_000.0),
                claim(5, "me", 10.0),
                claim(6, "dan", atMs = 1 * HOUR + JoinCandidates.WINDOW_MS + 1),
            )
        val found = JoinCandidates.of(claims, World.replay(claims)::rootOf, 1, NOW)
        assertEquals(listOf(2L, 3L), found.map { it.seq })
        assertEquals(5_000.0, found.first().overlapM2, 100.0)
        assertTrue(JoinCandidates.isCandidate(claims, World.replay(claims)::rootOf, 2, 1, NOW))
        assertFalse(JoinCandidates.isCandidate(claims, World.replay(claims)::rootOf, 1, 5, NOW))
        assertFalse(JoinCandidates.isCandidate(claims, World.replay(claims)::rootOf, 1, 4, NOW))
        assertFalse(JoinCandidates.isCandidate(claims, World.replay(claims)::rootOf, 1, 6, NOW))
    }

    @Test
    fun closingClaimsAreNeverCandidates() {
        // ann closed her run 2 by hand: the closing claim 3 overlaps mine but cannot be joined, either way
        val claims = listOf(claim(1, "me"), claim(2, "ann", 5_000.0), claim(3, "ann", 50.0).copy(closing = true))
        val w = World.replay(claims)
        assertEquals(emptyList(), candidates(claims, 1))
        assertEquals(emptyList(), candidates(claims, 3))
        assertFalse(JoinCandidates.isCandidate(claims, w::rootOf, 1, 3, NOW))
        assertFalse(JoinCandidates.isCandidate(claims, w::rootOf, 3, 1, NOW))
        // The same claim without the marker would be one
        val plain = claims.map { it.copy(closing = false) }
        assertEquals(listOf(3L), candidates(plain, 1))
        assertTrue(JoinCandidates.isCandidate(plain, World.replay(plain)::rootOf, 1, 3, NOW))
    }

    @Test
    fun notTheSameGroupAgainButAfterADispute() {
        val claims = listOf(claim(1, "me"), claim(2, "ann", 50.0, jointWith = 1))
        assertEquals(emptyList(), candidates(claims, 1))
        val void = LinkEventDto(1, LinkEvents.VOID, 2, null, "ann", 0)
        assertEquals(listOf(2L), candidates(claims, 1, listOf(void)))
    }

    @Test
    fun notWhenTheLaterPlayerIsInTheEarlierGroup() {
        // ann's claim 2 is in my group; ann's later claim 3 cannot join it as well
        val claims = listOf(claim(1, "me"), claim(2, "ann", 50.0, jointWith = 1), claim(3, "ann", 20.0))
        val w = World.replay(claims)
        assertFalse(JoinCandidates.isCandidate(claims, w::rootOf, 1, 3, NOW))
    }

    @Test
    fun notAMemberOfAnotherGroup() {
        // cat's claim 3 was matched with bob's 2: joining it with mine would pull it out of that group
        val claims = listOf(claim(1, "me"), claim(2, "bob", 50.0), claim(3, "cat", 20.0, jointWith = 2))
        val w = World.replay(claims)
        assertFalse(JoinCandidates.isCandidate(claims, w::rootOf, 1, 3, NOW))
        assertEquals(listOf(2L), candidates(claims, 1))
    }

    @Test
    fun notWhenAPlayerOfTheLaterGroupIsInTheEarlierOne() {
        // My group holds ann (2); bob's root 3 holds ann too (4): bob's group cannot join mine
        val claims =
            listOf(
                claim(1, "me"),
                claim(2, "ann", 50.0, jointWith = 1),
                claim(3, "bob", 20.0),
                claim(4, "ann", 30.0, jointWith = 3),
            )
        val w = World.replay(claims)
        assertEquals(3L, w.rootOf(4))
        assertFalse(JoinCandidates.isCandidate(claims, w::rootOf, 1, 3, NOW))
    }

    @Test
    fun notOnceTheLaterClaimIsADayOld() {
        val claims = listOf(claim(1, "me"), claim(2, "ann", 50.0))
        val w = World.replay(claims)
        val limit = 2 * HOUR + JoinCandidates.WINDOW_MS
        assertTrue(JoinCandidates.isCandidate(claims, w::rootOf, 1, 2, limit))
        assertFalse(JoinCandidates.isCandidate(claims, w::rootOf, 1, 2, limit + 1))
        assertEquals(emptyList(), JoinCandidates.of(claims, w::rootOf, 1, limit + 1))
    }

    @Test
    fun unknownClaimsAreNoCandidates() {
        val claims = listOf(claim(1, "me"))
        assertEquals(emptyList(), candidates(claims, 9))
        assertFalse(JoinCandidates.isCandidate(claims, { it }, 1, 9, NOW))
    }
}
