package de.gebites.app.notify

import de.gebites.app.imports.garmin.GarminOutcome
import de.gebites.app.imports.garmin.GarminSeen
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.rectClaim
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.imports.Imports
import de.gebites.core.territory.World
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GarminNoticeTest {
    private fun stateOf(claims: List<ClaimDto>): ClaimState {
        val w = World.replay(claims)
        return ClaimState(claims, w.territory.snapshot(), w.effects, w.timeline, 1)
    }

    @Test
    fun theLandIsTheImportsOwnNotItsClosingClaims() {
        val run = runOf("g", squareLoop())
        val own = claimOf(1, runId = "g")
        val closing = rectClaim(2, 300.0, 0.0, 500.0, 200.0, runId = "g", closing = true)
        val state = stateOf(listOf(own, closing))
        assertEquals(state.effects.getValue(1).claimM2, garminImportNotice(run, state).claimM2)
        // Closed by hand without a loop of its own: the import claimed nothing
        assertNull(garminImportNotice(run, stateOf(listOf(closing))).claimM2)
    }

    @Test
    fun aSkipNoticeSaysWhyAndUntilWhenImportAnywayWorks() {
        val end = 10 * Imports.MAX_AGE_MS
        val ride = GarminSeen(7, end - 600_000, end, "running", GarminOutcome.SkippedFast, kmh = 24)
        assertEquals(
            GarminSkipNotice(7, ride = true, kmh = 24, overlapStartMs = null, untilMs = end + Imports.MAX_AGE_MS),
            garminSkipNotice(ride, end + 60_000),
        )
        val covered = ride.copy(id = 8, outcome = GarminOutcome.SkippedDuplicate, kmh = null, overlapStartMs = 5)
        assertEquals(
            GarminSkipNotice(8, ride = false, kmh = null, overlapStartMs = 5, untilMs = end + Imports.MAX_AGE_MS),
            garminSkipNotice(covered, end + 60_000),
        )
    }

    @Test
    fun noSkipNoticeOnceTooOldOrNoLongerSkipped() {
        val end = 10 * Imports.MAX_AGE_MS
        val ride = GarminSeen(7, end - 600_000, end, "running", GarminOutcome.SkippedFast, kmh = 24)
        // Up to the last millisecond of the 24 hours (rule 8), not at them: Import anyway is gone
        assertEquals(7, garminSkipNotice(ride, end + Imports.MAX_AGE_MS - 1)?.activityId)
        assertNull(garminSkipNotice(ride, end + Imports.MAX_AGE_MS))
        // Imported anyway meanwhile, or never a skip
        assertNull(garminSkipNotice(ride.copy(outcome = GarminOutcome.Imported), end + 60_000))
        assertNull(garminSkipNotice(ride.copy(outcome = GarminOutcome.NoGps), end + 60_000))
    }
}
