package de.gebites.core.notify

import de.gebites.core.territory.ClaimEffect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TakenNoticesTest {
    private fun effect(
        seq: Long,
        by: String,
        takenFrom: Map<String, Double>,
    ) = ClaimEffect(seq, by, claimM2 = 50_000.0, gainedM2 = 50_000.0, takenFrom = takenFrom)

    @Test
    fun ownClaimsAreIgnored() {
        val effects = listOf(effect(2, "me", mapOf("me" to 5_000.0, "bob" to 3_000.0)))
        assertTrue(TakenNotices.collect(effects, "me", 1).isEmpty())
    }

    @Test
    fun claimsAtOrBelowTheSeqAreIgnored() {
        val effects =
            listOf(
                effect(1, "bob", mapOf("me" to 5_000.0)),
                effect(2, "bob", mapOf("me" to 7_000.0)),
                effect(3, "bob", mapOf("me" to 1_000.0)),
            )
        assertEquals(mapOf("bob" to 1_000.0), TakenNotices.collect(effects, "me", 2))
    }

    @Test
    fun sumsPerTaker() {
        val effects =
            listOf(
                effect(2, "bob", mapOf("me" to 5_000.0, "cy" to 1_000.0)),
                effect(3, "cy", mapOf("me" to 2_000.0)),
                effect(4, "bob", mapOf("me" to 500.0)),
            )
        assertEquals(mapOf("bob" to 5_500.0, "cy" to 2_000.0), TakenNotices.collect(effects, "me", 1))
    }

    @Test
    fun totalsUnderTheThresholdAreDropped() {
        val effects =
            listOf(
                effect(2, "bob", mapOf("me" to 60.0)),
                effect(3, "cy", mapOf("me" to 99.0)),
                effect(4, "bob", mapOf("me" to 50.0)),
            )
        // Bob's slivers add up to 110 m², Cy's 99 m² stays under 100
        assertEquals(mapOf("bob" to 110.0), TakenNotices.collect(effects, "me", 1))
    }

    @Test
    fun nothingTakenFromMeIsEmpty() {
        val effects = listOf(effect(2, "bob", mapOf("cy" to 5_000.0)), effect(3, "cy", emptyMap()))
        assertTrue(TakenNotices.collect(effects, "me", 1).isEmpty())
    }

    @Test
    fun mergeAddsPerTaker() {
        assertEquals(
            mapOf("bob" to 3.0, "cy" to 2.0, "dee" to 4.0),
            TakenNotices.merge(mapOf("bob" to 1.0, "cy" to 2.0), mapOf("bob" to 2.0, "dee" to 4.0)),
        )
    }

    @Test
    fun aJointRunTakesAsItsGroup() {
        val joint =
            ClaimEffect(
                2,
                "bob",
                claimM2 = 50_000.0,
                gainedM2 = 50_000.0,
                takenFrom = mapOf("me" to 3_000.0),
                owners = listOf("ann", "bob"),
                sharedM2 = 40_000.0,
                jointWith = 1,
            )
        assertEquals(mapOf("ann+bob" to 3_000.0), TakenNotices.collect(listOf(joint), "me", 1))
        // Ann is one of its owners: her own group's run is no news of land taken
        assertTrue(TakenNotices.collect(listOf(joint.copy(takenFrom = mapOf("ann" to 3_000.0))), "ann", 1).isEmpty())
    }

    @Test
    fun claimSeqsAreThoseOfTheTakersKept() {
        val effects =
            listOf(
                effect(1, "bob", mapOf("me" to 5_000.0)),
                effect(2, "bob", mapOf("me" to 60.0)),
                effect(3, "cy", mapOf("me" to 99.0)),
                effect(4, "bob", mapOf("me" to 50.0)),
                effect(5, "me", mapOf("bob" to 1_000.0)),
            )
        // Cy's sliver is dropped with its total, Bob's add up past the threshold
        assertEquals(listOf(2L, 4L), TakenNotices.claimSeqs(effects, "me", 1))
    }
}
