package de.gebites.app.notify

import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.rectClaim
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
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
}
