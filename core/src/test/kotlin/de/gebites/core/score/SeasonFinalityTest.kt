package de.gebites.core.score

import de.gebites.core.RunDeletion
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.DisputeWindow
import de.gebites.core.joint.LinkEvents
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The 48 hour grace after a season (disputes, joins, deletions) and what it means for replay. */
class SeasonFinalityTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private val nov = Season(2026, 11)

    /** 23:00 Berlin on Nov 30, the season's last hour. */
    private val lateNov = ms("2026-11-30T22:00:00Z")

    @Test
    fun deletionOfLastMonthsRunUntilFinal() {
        assertTrue(RunDeletion.isOpen(lateNov, nov.endMs + 1))
        assertTrue(RunDeletion.isOpen(lateNov, nov.finalAtMs - 1))
        assertFalse(RunDeletion.isOpen(lateNov, nov.finalAtMs))
        // The 7 days still count within a season
        val early = ms("2026-11-02T10:00:00Z")
        assertTrue(RunDeletion.isOpen(early, early + ApiLimits.DELETE_WINDOW_MS))
        assertFalse(RunDeletion.isOpen(early, early + ApiLimits.DELETE_WINDOW_MS + 1))
    }

    @Test
    fun disputeWindowIsTwentyFourHoursOfTheLink() {
        // Linked an hour before the end: the 24 hours fit into the grace
        val linked = nov.endMs - 3_600_000
        assertEquals(linked + ApiLimits.DISPUTE_WINDOW_MS, DisputeWindow.closesAt(linked, lateNov))
        assertTrue(DisputeWindow.isOpen(linked, lateNov, linked + ApiLimits.DISPUTE_WINDOW_MS))
        assertFalse(DisputeWindow.isOpen(linked, lateNov, linked + ApiLimits.DISPUTE_WINDOW_MS + 1))
        // A claim of the new month keeps its full 24 hours
        val dec = nov.endMs + 60_000
        assertTrue(DisputeWindow.isOpen(dec, dec, dec + ApiLimits.DISPUTE_WINDOW_MS))
    }

    /**
     * The latest real case: a claim in the last millisecond of a month, joined at the end of its 24 hours, disputed at
     * the end of the link's 24 hours. Still within the grace, so the cut at finality never binds on real data.
     */
    @Test
    fun theLatestPossibleDisputeIsStillAllowed() {
        for (season in listOf(nov, Season(2026, 12), Season(2028, 2), Season(2026, 10), Season(2027, 3))) {
            val claimAt = season.endMs - 1
            val linkedAt = claimAt + ApiLimits.DISPUTE_WINDOW_MS
            val voidAt = linkedAt + ApiLimits.DISPUTE_WINDOW_MS
            assertTrue(voidAt < season.finalAtMs, season.key)
            assertEquals(voidAt, DisputeWindow.closesAt(linkedAt, claimAt), season.key)
            assertTrue(DisputeWindow.isOpen(linkedAt, claimAt, voidAt), season.key)
        }
    }

    /** Guard only: a link made late in the grace cannot happen with the 24 hour join window, but would end there. */
    @Test
    fun guardTheWindowNeverOutlastsTheSeason() {
        val lateLink = nov.finalAtMs - 3_600_000
        assertEquals(nov.finalAtMs - 1, DisputeWindow.closesAt(lateLink, lateNov))
        assertTrue(DisputeWindow.isOpen(lateLink, lateNov, nov.finalAtMs - 1))
        assertFalse(DisputeWindow.isOpen(lateLink, lateNov, nov.finalAtMs))
    }

    /**
     * Events change a claim from its acceptance on, so the season they can change is the claim's. An event on a claim
     * of the new month (allowed after last month is final) leaves last month's standings as they were: refusing events
     * on claims of final seasons is all replay needs.
     */
    @Test
    fun anEventOnANewClaimLeavesTheFinalSeasonAlone() {
        val a = ClaimDto(1, "a", "r1", lateNov - 86_400_000, GeoCodec.toCoords(land(300.0)))
        // b ran the same loop just after midnight, matched as joint with a
        val b = ClaimDto(2, "b", "r2", nov.endMs + 60_000, GeoCodec.toCoords(land(300.0)), jointWith = 1)
        val now = nov.finalAtMs + 86_400_000
        val void = LinkEventDto(1, LinkEvents.VOID, 2, null, "a", nov.finalAtMs + 1_000)
        val joint = World.replay(listOf(a, b))
        val voided = World.replay(listOf(a, b), listOf(void))
        val before = Scoring.standings(joint.timeline, nov, now)
        val after = Scoring.standings(voided.timeline, nov, now)
        assertTrue(before.final)
        assertEquals(before, after)
        // December changes: a keeps the land only while joint
        val dec = nov.next()
        assertNotEquals(
            Scoring.standings(joint.timeline, dec, now).rows,
            Scoring.standings(voided.timeline, dec, now).rows,
        )
    }
}
