package de.gebites.core.landmark

import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.LandmarkState
import de.gebites.core.geo.LocalProjection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val LAT = 50.1
private const val LON = 8.6
private const val DAY = 24 * 60 * 60 * 1000L

class LandmarksTest {
    private val proj = LocalProjection(LAT, LON)
    private val t0 = 1_796_558_400_000L

    private fun landmark(
        id: String,
        by: String = "a",
        xM: Double = 0.0,
        yM: Double = 0.0,
        at: Long = t0,
        approvedAt: Long? = null,
    ) = LandmarkDto(id, "Tower $id", "tower", proj.lon(xM), proj.lat(yM), by, at, approvedAtMs = approvedAt)

    private fun refusal(
        xM: Double,
        existing: List<LandmarkDto>,
        by: String = "b",
        name: String = "Fountain",
        icon: String = "fountain",
        now: Long = t0 + 1,
    ) = Landmarks.proposalRefusal(name, icon, proj.lon(xM), proj.lat(0.0), by, existing, now)

    @Test
    fun theBonusIsTwentyHectares() {
        assertEquals(20.0, LANDMARK_HA)
        assertEquals(200_000.0, LANDMARK_M2)
    }

    @Test
    fun namesAreTrimmedAndUpToFortyCharacters() {
        assertEquals("Old Mill", Landmarks.normalizeName("  Old   Mill "))
        assertEquals("a".repeat(40), Landmarks.normalizeName(" " + "a".repeat(40) + " "))
        assertNull(Landmarks.normalizeName("a".repeat(41)))
        assertNull(Landmarks.normalizeName("   "))
        assertNull(Landmarks.normalizeName("Mi\u200Bll"))
        assertEquals(LandmarkRefusals.BAD_NAME, refusal(1_000.0, emptyList(), name = " "))
        assertNull(refusal(1_000.0, emptyList(), name = " Old Mill "))
    }

    @Test
    fun onlyKnownIconsOnAProposal() {
        assertTrue(LandmarkIcons.ALL.size in 20..30)
        assertEquals(LandmarkIcons.ALL.size, LandmarkIcons.ALL.toSet().size)
        assertTrue(LandmarkIcons.isKnown("windmill"))
        assertFalse(LandmarkIcons.isKnown("spaceport"))
        assertEquals(LandmarkRefusals.BAD_ICON, refusal(1_000.0, emptyList(), icon = "spaceport"))
        // An unknown icon from a newer server is kept as it is
        val newer = landmark("x").copy(icon = "spaceport")
        assertEquals("spaceport", newer.icon)
    }

    @Test
    fun badPositionsAreRefused() {
        assertEquals(
            LandmarkRefusals.BAD_POSITION,
            Landmarks.proposalRefusal("Pole", "flag", 0.0, 89.0, "b", emptyList(), t0),
        )
        assertEquals(
            LandmarkRefusals.BAD_POSITION,
            Landmarks.proposalRefusal("Nowhere", "flag", Double.NaN, 50.0, "b", emptyList(), t0),
        )
    }

    @Test
    fun threeHundredMetresFromApprovedAndPending() {
        val approved = landmark("a1", approvedAt = t0)
        assertEquals(LandmarkRefusals.TOO_CLOSE, refusal(299.0, listOf(approved)))
        assertNull(refusal(301.0, listOf(approved)))
        val pending = landmark("p1")
        assertEquals(LandmarkRefusals.TOO_CLOSE, refusal(299.0, listOf(pending)))
        assertNull(refusal(301.0, listOf(pending)))
        // An expired proposal no longer blocks the place
        assertNull(refusal(10.0, listOf(pending), now = t0 + Landmarks.EXPIRES_AFTER_MS))
        assertEquals(300.0, Landmarks.distanceM(proj.lon(0.0), LAT, proj.lon(300.0), LAT), 0.01)
    }

    @Test
    fun atMostThreePendingProposals() {
        val three = (1..3).map { landmark("p$it", by = "b", xM = it * 1_000.0) }
        assertEquals(LandmarkRefusals.TOO_MANY_PENDING, refusal(10_000.0, three))
        // Another player may still propose
        assertNull(refusal(10_000.0, three, by = "c"))
        // Approved or expired ones do not count
        val oneApproved = three.mapIndexed { i, l -> if (i == 0) l.copy(approvedAtMs = t0) else l }
        assertNull(refusal(10_000.0, oneApproved))
        assertNull(refusal(10_000.0, three, now = t0 + Landmarks.EXPIRES_AFTER_MS))
    }

    @Test
    fun theProposerCannotVote() {
        val l = landmark("l", by = "a")
        assertEquals(LandmarkRefusals.OWN_PROPOSAL, Landmarks.voteRefusal(l, "a", t0 + 1))
        assertFailsWith<IllegalArgumentException> { Landmarks.withVote(l, "a", true, t0 + 1) }
        assertNull(Landmarks.voteRefusal(l, "b", t0 + 1))
    }

    @Test
    fun twoYesVotesOfOthersApproveAtTheSecond() {
        var l = landmark("l", by = "a")
        l = Landmarks.withVote(l, "b", true, t0 + 1_000)
        assertEquals(LandmarkState.PENDING, l.state)
        assertNull(l.approvedAtMs)
        l = Landmarks.withVote(l, "c", true, t0 + 2_000)
        assertEquals(LandmarkState.APPROVED, l.state)
        assertEquals(t0 + 2_000, l.approvedAtMs)
        assertEquals(LandmarkState.APPROVED, Landmarks.stateAt(l, t0 + 30 * DAY))
        assertEquals(LandmarkRefusals.NOT_PENDING, Landmarks.voteRefusal(l, "d", t0 + 3_000))
        assertEquals(listOf(LandmarkPoint("l", l.lon, l.lat, t0 + 2_000)), Landmarks.scored(listOf(l)))
    }

    @Test
    fun votesCanChangeWhilePending() {
        var l = landmark("l", by = "a")
        l = Landmarks.withVote(l, "b", false, t0 + 1_000)
        assertEquals(LandmarkState.PENDING, Landmarks.stateAt(l, t0 + 2_000))
        // One vote per player: b changes theirs, so one no is not two and one yes is not two
        l = Landmarks.withVote(l, "b", true, t0 + 5_000)
        l = Landmarks.withVote(l, "b", true, t0 + 6_000)
        l = Landmarks.withVote(l, "c", false, t0 + 6_500)
        assertEquals(2, l.votes.size)
        assertEquals(LandmarkState.PENDING, l.state)
        l = Landmarks.withVote(l, "d", true, t0 + 7_000)
        assertEquals(t0 + 7_000, l.approvedAtMs)
        assertNull(l.rejectedAtMs)
        assertEquals(listOf("b", "c", "d"), l.votes.map { it.playerId })
        assertTrue(Landmarks.scored(listOf(landmark("p"))).isEmpty())
    }

    @Test
    fun twoNoVotesOfOthersRejectAtTheSecond() {
        var l = landmark("l", by = "a")
        l = Landmarks.withVote(l, "b", false, t0 + 1_000)
        l = Landmarks.withVote(l, "c", true, t0 + 1_500)
        assertEquals(LandmarkState.PENDING, l.state)
        l = Landmarks.withVote(l, "d", false, t0 + 2_000)
        assertEquals(LandmarkState.REJECTED, l.state)
        assertEquals(t0 + 2_000, l.rejectedAtMs)
        assertNull(l.approvedAtMs)
        // Decided: it stays rejected, no vote changes it, and it never counts
        assertEquals(LandmarkState.REJECTED, Landmarks.stateAt(l, t0 + 30 * DAY))
        assertEquals(LandmarkRefusals.NOT_PENDING, Landmarks.voteRefusal(l, "b", t0 + 3_000))
        assertEquals(LandmarkRefusals.NOT_PENDING, Landmarks.voteRefusal(l, "e", t0 + 3_000))
        assertFailsWith<IllegalArgumentException> { Landmarks.withVote(l, "c", true, t0 + 3_000) }
        assertTrue(Landmarks.scored(listOf(l)).isEmpty())
        // An approved one takes no second no either
        var approved = Landmarks.withVote(landmark("m", by = "a"), "b", true, t0 + 1_000)
        approved = Landmarks.withVote(approved, "c", true, t0 + 2_000)
        assertEquals(LandmarkRefusals.NOT_PENDING, Landmarks.voteRefusal(approved, "d", t0 + 3_000))
    }

    @Test
    fun aRejectedProposalFreesItsSlotAndKeepsNobodyAway() {
        val three = (1..3).map { landmark("p$it", by = "b", xM = it * 1_000.0) }
        assertEquals(LandmarkRefusals.TOO_MANY_PENDING, refusal(10_000.0, three))
        val oneRejected = three.mapIndexed { i, l -> if (i == 0) l.copy(rejectedAtMs = t0 + 1) else l }
        assertEquals(2, Landmarks.pendingOf("b", oneRejected, t0 + 2))
        assertNull(refusal(10_000.0, oneRejected, now = t0 + 2))
        // Right at its spot: not for its proposer, not for others, not even within the 30 days of an expired one
        assertNull(refusal(1_000.0, oneRejected, by = "b", now = t0 + 2))
        assertNull(refusal(1_000.0, oneRejected, by = "c", now = t0 + 2))
        assertNull(Landmarks.blocker(proj.lon(1_000.0), proj.lat(0.0), "b", oneRejected.take(1), t0 + 2))
        assertNull(
            Landmarks.blocker(
                proj.lon(1_000.0),
                proj.lat(0.0),
                "b",
                oneRejected.take(1),
                Landmarks.expiresAtMs(three[0]) + 1,
            ),
        )
    }

    @Test
    fun theProposerSeesEndedProposalsForThirtyDays() {
        val pending = landmark("l", by = "b")
        val rejected = pending.copy(rejectedAtMs = t0 + DAY)
        assertNull(Landmarks.endedAtMs(pending, t0 + 1))
        assertEquals(t0 + DAY, Landmarks.endedAtMs(rejected, t0 + 2 * DAY))
        assertTrue(Landmarks.endedLatelyOf(rejected, "b", t0 + DAY + Landmarks.ENDED_SHOWN_MS - 1))
        assertFalse(Landmarks.endedLatelyOf(rejected, "b", t0 + DAY + Landmarks.ENDED_SHOWN_MS))
        assertFalse(Landmarks.endedLatelyOf(rejected, "c", t0 + 2 * DAY))
        val expired = Landmarks.expiresAtMs(pending)
        assertEquals(expired, Landmarks.endedAtMs(pending, expired))
        assertTrue(Landmarks.endedLatelyOf(pending, "b", expired))
        assertFalse(Landmarks.endedLatelyOf(pending, "b", expired + Landmarks.ENDED_SHOWN_MS))
        assertFalse(Landmarks.endedLatelyOf(pending.copy(approvedAtMs = t0 + 1), "b", expired))
    }

    @Test
    fun expiresSevenDaysAfterTheProposal() {
        val l = Landmarks.withVote(landmark("l", by = "a"), "b", true, t0 + 1_000)
        val end = t0 + 7 * DAY
        assertEquals(end, Landmarks.expiresAtMs(l))
        assertEquals(LandmarkState.PENDING, Landmarks.stateAt(l, end - 1))
        assertNull(Landmarks.voteRefusal(l, "c", end - 1))
        assertEquals(LandmarkState.EXPIRED, Landmarks.stateAt(l, end))
        assertEquals(LandmarkRefusals.NOT_PENDING, Landmarks.voteRefusal(l, "c", end))
        // Approved before then, it stays
        val approved = Landmarks.withVote(l, "c", true, end - 1)
        assertEquals(LandmarkState.APPROVED, Landmarks.stateAt(approved, end + DAY))
    }

    @Test
    fun anOwnExpiredProposalKeepsTheProposerAwayForThirtyDays() {
        val l = landmark("l", by = "b")
        val expired = Landmarks.expiresAtMs(l)
        // Expired: it no longer blocks others ...
        assertNull(refusal(10.0, listOf(l), by = "c", now = expired))
        // ... but its proposer cannot renew the block for 30 days
        assertEquals(LandmarkRefusals.TOO_CLOSE, refusal(10.0, listOf(l), by = "b", now = expired))
        assertEquals(
            LandmarkRefusals.TOO_CLOSE,
            refusal(299.0, listOf(l), by = "b", now = expired + Landmarks.REPROPOSE_AFTER_MS - 1),
        )
        assertNull(refusal(301.0, listOf(l), by = "b", now = expired))
        assertNull(refusal(10.0, listOf(l), by = "b", now = expired + Landmarks.REPROPOSE_AFTER_MS))
    }

    @Test
    fun thePlaceAloneIsCheckedWithoutNameAndIcon() {
        val near = landmark("near", xM = 0.0)
        val nearer = landmark("nearer", xM = 250.0, approvedAt = t0)
        val existing = listOf(near, nearer)

        fun place(
            xM: Double,
            by: String = "b",
            now: Long = t0 + 1,
        ) = Landmarks.placeRefusal(proj.lon(xM), proj.lat(0.0), by, existing, now)
        assertEquals(LandmarkRefusals.TOO_CLOSE, place(200.0))
        assertNull(place(600.0))
        // The same answer as a whole proposal with a good name and icon
        assertEquals(refusal(200.0, existing), place(200.0))
        assertEquals(LandmarkRefusals.BAD_POSITION, Landmarks.placeRefusal(Double.NaN, 0.0, "b", existing, t0))
        // Three pending of mine: no place at all
        val mine = (1..3).map { landmark("m$it", by = "b", xM = 5_000.0 * it) }
        assertEquals(
            LandmarkRefusals.TOO_MANY_PENDING,
            Landmarks.placeRefusal(proj.lon(600.0), proj.lat(0.0), "b", existing + mine, t0 + 1),
        )
        assertEquals(3, Landmarks.pendingOf("b", existing + mine, t0 + 1))
        assertEquals(0, Landmarks.pendingOf("b", existing + mine, t0 + Landmarks.EXPIRES_AFTER_MS))
    }

    @Test
    fun theBlockerIsTheNearestThenAnOwnExpiredOne() {
        val pending = landmark("pending", xM = 0.0)
        val approved = landmark("approved", xM = 250.0, approvedAt = t0)

        fun blocker(
            xM: Double,
            existing: List<LandmarkDto>,
            by: String = "b",
            now: Long = t0 + 1,
        ) = Landmarks.blocker(proj.lon(xM), proj.lat(0.0), by, existing, now)?.id
        assertEquals("pending", blocker(100.0, listOf(pending, approved)))
        assertEquals("approved", blocker(200.0, listOf(pending, approved)))
        assertNull(blocker(600.0, listOf(pending, approved)))
        // Expired: only its proposer is kept away, for 30 days
        val expiredAt = Landmarks.expiresAtMs(pending)
        val own = landmark("own", by = "b", xM = 0.0)
        assertEquals("own", blocker(100.0, listOf(own), now = expiredAt))
        assertNull(blocker(100.0, listOf(own), by = "c", now = expiredAt))
        assertNull(blocker(100.0, listOf(own), now = expiredAt + Landmarks.REPROPOSE_AFTER_MS))
    }

    @Test
    fun theApprovalTimeCanBeGiven() {
        val l = Landmarks.withVote(landmark("l", by = "a"), "b", true, t0 + 1_000)
        val approved = Landmarks.withVote(l, "c", true, t0 + 2_000, approveAtMs = t0 + 5_000)
        assertEquals(t0 + 5_000, approved.approvedAtMs)
        assertEquals(t0 + 2_000, approved.votes.last().atMs)
    }
}
