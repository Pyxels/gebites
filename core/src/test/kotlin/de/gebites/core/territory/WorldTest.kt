package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorldTest {
    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double = 0.0,
    ) = ClaimDto(seq, player, "run-$seq", 1_000L * seq, GeoCodec.toCoords(land(sideM, xM)))

    private val claims = listOf(claim(1, "a", 100.0), claim(2, "b", 100.0, 50.0), claim(3, "a", 50.0, 500.0))

    @Test
    fun replayEqualsStepwise() {
        val stepwise = World()
        claims.forEach { stepwise.apply(it) }
        val replayed = World.replay(claims.reversed())
        assertEquals(stepwise.effects, replayed.effects)
        assertEquals(stepwise.timeline, replayed.timeline)
        for ((id, g) in stepwise.territory.byOwner) {
            assertTrue(g.equalsExact(replayed.territory.byOwner.getValue(id)))
        }
    }

    @Test
    fun aPreviewIsWhatTheNextClaimDoes() {
        for (seed in 1L..3L) {
            val log = RandomLogs.log(seed, count = 30)
            val inputs = log.inputs(null, upTo = 20)
            val world = inputs.replay()
            // After every claim a link event of the log names
            val seq = log.claims.last().seq + 1
            for (next in log.claims.drop(20).filter { !it.retracted }) {
                // Alone, as a preview takes it
                val c = next.copy(seq = seq, jointWith = null)
                val before = world.territory.snapshot()
                val preview = World.preview(world.territory, c)
                assertEquals(before.byOwner, world.territory.byOwner, "the land itself stays")
                assertEquals(inputs.replay().apply(c), preview, "log $seed, claim ${next.seq}")
            }
        }
    }

    @Test
    fun laterSeqWinsTheOverlap() {
        val w = World.replay(listOf(claim(2, "b", 100.0, 50.0), claim(1, "a", 100.0)))
        assertEquals(5_000.0, w.territory.areaM2("a"), 50.0)
        assertEquals(10_000.0, w.territory.areaM2("b"), 50.0)
        assertEquals(
            setOf("a"),
            w.effects
                .getValue(2)
                .takenFrom.keys,
        )
    }

    @Test
    fun eachOwnerKnowsItsLatestClaim() {
        // a, then b over part of a, then a far away: a's latest gain is seq 3, b's seq 2
        val w = World.replay(claims)
        assertEquals(3L, w.territory.lastGainSeq(OwnerSet.solo("a")))
        assertEquals(2L, w.territory.lastGainSeq(OwnerSet.solo("b")))
        assertEquals(-1L, w.territory.lastGainSeq(OwnerSet.solo("c")))
        // Snapshots keep it, and a set that loses all its land forgets it
        assertEquals(3L, w.territory.snapshot().lastGainSeq(OwnerSet.solo("a")))
        val gone = World.replay(listOf(claim(1, "a", 100.0), claim(2, "b", 300.0, -100.0)))
        assertEquals(-1L, gone.territory.lastGainSeq(OwnerSet.solo("a")))
    }

    @Test
    fun timelineHasOneEntryPerClaim() {
        val w = World.replay(claims)
        assertEquals(listOf(1_000L, 2_000L, 3_000L), w.timeline.map { it.tMs })
        assertEquals(10_000.0, w.timeline[0].areas.getValue("a"), 50.0)
        assertFalse("b" in w.timeline[0].areas)
        assertEquals(5_000.0, w.timeline[1].areas.getValue("a"), 50.0)
        assertEquals(10_000.0, w.timeline[1].areas.getValue("b"), 50.0)
        assertEquals(7_500.0, w.timeline[2].areas.getValue("a"), 50.0)
        assertEquals(listOf(1L, 2L, 3L), w.effects.keys.toList())
        assertEquals(3L, w.effects.getValue(3).seq)
    }

    @Test
    fun aClosingClaimReplaysAsAnOrdinaryOne() {
        // What an older app sees: the same log without the marker
        val closing = claims + claim(4, "a", 100.0, 80.0).copy(runId = "run-1", closing = true)
        val ordinary = closing.map { it.copy(closing = false) }
        val a = World.replay(closing)
        val b = World.replay(ordinary)
        assertEquals(b.effects, a.effects)
        assertEquals(b.timeline, a.timeline)
        assertEquals(b.territory.byOwner.keys, a.territory.byOwner.keys)
        for ((id, g) in b.territory.byOwner) {
            assertTrue(g.equalsExact(a.territory.byOwner.getValue(id)))
        }
    }

    @Test
    fun seqMustIncrease() {
        val w = World()
        w.apply(claim(2, "a", 100.0))
        assertFailsWith<IllegalArgumentException> { w.apply(claim(2, "b", 100.0)) }
        assertFailsWith<IllegalArgumentException> { w.apply(claim(1, "b", 100.0)) }
    }
}
