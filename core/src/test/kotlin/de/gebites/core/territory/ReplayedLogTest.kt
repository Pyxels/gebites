package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.joint.LinkEvents
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A log replayed from a copy before the change is the log replayed from the start, to the last bit. */
class ReplayedLogTest {
    private val policy = ReplayedLog.SERVER_CHECKPOINTS

    private fun bytes(
        world: World,
        claims: List<ClaimDto>,
        links: List<LinkEventDto>,
        log: GeneratedLog,
    ) = WorldSnapshot.encode(world, ReplayInputs(claims, links, policy, log.landmarks), "t")

    @Test
    fun changesReplayedFromTheirClaimOnAreTheFullReplay() {
        var partial = 0
        for (seed in 1L..6L) {
            val log = RandomLogs.log(seed, count = 45)
            val random = Random(seed)
            var claims = log.claims.take(25)
            var links = log.links
            var held = ReplayedLog.of(claims, links, log.landmarks)
            repeat(12) { step ->
                val what = "seed $seed, step $step"
                // A few claims come in
                for (c in log.claims.drop(claims.size).take(random.nextInt(4))) {
                    held = held.with(c).first
                    claims = claims + c
                }
                assertContentEquals(
                    bytes(World.replay(claims, links, policy, log.landmarks), claims, links, log),
                    bytes(held.world, claims, links, log),
                    what,
                )
                // Then an event about a claim, mostly a recent one
                val i = if (random.nextInt(4) == 0) random.nextInt(claims.size) else claims.size - 1 - random.nextInt(6)
                val c = claims[i]
                val seq = (links.maxOfOrNull { it.seq } ?: 0) + 1
                val at = claims.last().acceptedAtMs
                val kind = listOf(LinkEvents.RETRACT, LinkEvents.VOID, LinkEvents.JOIN).random(random)
                val with = if (kind == LinkEvents.JOIN) claims[random.nextInt(i + 1)].seq else null
                val event = LinkEventDto(seq, kind, c.seq, with, c.playerId, at)
                links = links + event
                if (event.kind == LinkEvents.RETRACT) {
                    claims = claims.map { if (it === c) it.copy(coordinates = emptyList(), retracted = true) else it }
                }
                val before = bytes(held.world, claims0(held, claims, c), links.dropLast(1), log)
                val next = held.replayed(claims, links, log.landmarks)
                val full = World.replay(claims, links, policy, log.landmarks)
                assertContentEquals(bytes(full, claims, links, log), bytes(next.world, claims, links, log), what)
                // The log it came from stays as it was: a change not stored is dropped
                assertContentEquals(before, bytes(held.world, claims0(held, claims, c), links.dropLast(1), log), what)
                if (next.appliedClaims < claims.size) partial++
                held = next
            }
        }
        assertTrue(partial > 40, "$partial of 72 replayed from a copy")
    }

    /** [claims] with [was] as it was before the event. */
    private fun claims0(
        held: ReplayedLog,
        claims: List<ClaimDto>,
        was: ClaimDto,
    ): List<ClaimDto> = claims.map { if (it.seq == was.seq) checkNotNull(held.world.claim(was.seq) ?: was) else it }

    @Test
    fun aRecentClaimCostsOnlyTheClaimsAfterIt() {
        val log = RandomLogs.log(3, count = 60, oddities = false)
        val held = ReplayedLog.of(log.claims, log.links, log.landmarks)
        assertEquals(60, held.appliedClaims)
        val c = log.claims[56]
        val event = LinkEventDto(10_000, LinkEvents.RETRACT, c.seq, null, c.playerId, c.acceptedAtMs)
        assertEquals(4, held.replayed(log.claims, log.links + event, log.landmarks).appliedClaims)
        // A landmark approved, or one gone, replays everything
        assertEquals(60, held.replayed(log.claims, log.links, log.landmarks.drop(1)).appliedClaims)
    }

    @Test
    fun copiesThinOutWithAgeAndGoWhenTheyHoldTooMuchLand() {
        val log = RandomLogs.log(4, count = 150, landmarks = 0)
        var held = ReplayedLog.of(emptyList(), log.links, log.landmarks)
        for ((i, c) in log.claims.withIndex()) {
            held = held.with(c).first
            val sizes = held.copySizes
            assertEquals((maxOf(i - 3, 1)..i + 1).toList(), sizes.takeLast(minOf(5, i + 1)))
            assertTrue(sizes.size <= 14, "$sizes")
        }
        // The same ones as when all came at once
        assertEquals(held.copySizes, ReplayedLog.of(log.claims, log.links, log.landmarks).copySizes)
        assertEquals(listOf(32, 64, 96, 112, 120, 128, 136, 140, 144), held.copySizes.dropLast(5))
        // Too much land in them: the newest stay only
        val few = ReplayedLog.of(log.claims, log.links, log.landmarks, maxCoords = 1)
        assertEquals(listOf(146, 147, 148, 149, 150), few.copySizes)
        assertEquals(few.copySizes, few.replayed(log.claims, log.links, log.landmarks).copySizes)
    }

    @Test
    fun aLandmarkApprovedWithItsTraceIsTheFullReplay() {
        var attached = 0
        for (seed in 1L..12L) {
            val log = RandomLogs.log(seed, count = 45)
            val random = Random(seed)
            val last = log.claims.maxOf { it.acceptedAtMs }
            // Approved one after the other, after the log's claims so far
            val points = log.landmarks.mapIndexed { i, l -> l.copy(approvedAtMs = last + i / 2) }
            var claims = log.claims.take(30)
            var links = log.links.filter { e -> claims.any { it.seq == e.claimSeq } }
            var held = ReplayedLog.of(claims, links, emptyList())
            val traces = points.map { LandmarkTrace.of(held.world.history(), it.lon, it.lat) }
            // Claims and a link event since the traces were made
            for (c in log.claims.drop(30).take(random.nextInt(8))) {
                held = held.with(c).first
                claims = claims + c
            }
            val c = claims[claims.size - 1 - random.nextInt(12)]
            val kind = if (seed % 2 == 0L) LinkEvents.VOID else LinkEvents.RETRACT
            links = links + LinkEventDto(10_000, kind, c.seq, null, c.playerId, last)
            held = held.replayed(claims, links, emptyList())
            for (n in 1..points.size) {
                val what = "seed $seed, $n landmarks"
                val p = points[n - 1]
                val before = held
                val trace = LandmarkTrace.of(held.world.history(), p.lon, p.lat, traces[n - 1])
                val approved = held.approved(p, trace)
                held = approved ?: held.replayed(claims, links, points.take(n))
                val inputs = ReplayInputs(claims, links, policy, points.take(n))
                val full = WorldSnapshot.encode(inputs.replay(), inputs, "t")
                assertContentEquals(full, WorldSnapshot.encode(held.world, inputs, "t"), what)
                if (approved == null) continue
                attached++
                assertEquals(before.copySizes, held.copySizes, what)
            }
            // The copies have the landmarks too: a change of a recent claim still replays only from there
            val event = LinkEventDto(10_001, LinkEvents.RETRACT, claims[claims.size - 2].seq, null, "x", last)
            val next = held.replayed(claims, links + event, points)
            assertEquals(2, next.appliedClaims)
            val inputs = ReplayInputs(claims, links + event, policy, points)
            val full = WorldSnapshot.encode(inputs.replay(), inputs, "t")
            assertContentEquals(full, WorldSnapshot.encode(next.world, inputs, "t"), "seed $seed")
        }
        assertTrue(attached >= 48, "$attached of 72 without a replay")
    }

    @Test
    fun anApprovalBeforeAClaimNeedsAReplay() {
        val log = RandomLogs.log(5, count = 20, landmarks = 1)
        val held = ReplayedLog.of(log.claims, log.links, emptyList())
        val p = log.landmarks.single().copy(approvedAtMs = log.claims.minOf { it.acceptedAtMs })
        assertEquals(null, held.approved(p, LandmarkTrace.of(held.world.history(), p.lon, p.lat)))
    }

    @Test
    fun aLogFromItsSnapshotIsTheFullReplayWithTheCopiesOfRecentClaims() {
        for (seed in 1L..4L) {
            val log = RandomLogs.log(seed, count = 60)
            val first = log.claims.take(40)
            val held = ReplayedLog.of(first, log.links, log.landmarks)
            val bytes = checkNotNull(held.snapshot(log.links, log.landmarks))()
            val restored = checkNotNull(ReplayedLog.restored(bytes, log.claims, log.links, log.landmarks))
            assertTrue(restored.appliedClaims in 21..59, "${restored.appliedClaims}")
            val inputs = ReplayInputs(log.claims, log.links, policy, log.landmarks)
            assertContentEquals(
                WorldSnapshot.encode(inputs.replay(), inputs, "t"),
                WorldSnapshot.encode(restored.world, inputs, "t"),
            )
            val c = log.claims[50]
            val event = LinkEventDto(10_000, LinkEvents.RETRACT, c.seq, null, c.playerId, c.acceptedAtMs)
            assertTrue(restored.replayed(log.claims, log.links + event, log.landmarks).appliedClaims <= 16)
            // An event about a claim after the snapshot keeps it, one about a claim in it does not
            var why: WorldSnapshot.MissReason? = null
            val after = log.links + event
            assertTrue(ReplayedLog.restored(bytes, log.claims, after, log.landmarks) { why = it } != null)
            val early = event.copy(claimSeq = log.claims.first { !it.retracted }.seq)
            assertEquals(null, ReplayedLog.restored(bytes, log.claims, after + early, log.landmarks) { why = it })
            assertEquals(WorldSnapshot.MissReason.LINKS, why)
        }
    }

    @Test
    fun aClaimThatCannotBeAppliedLeavesTheLogAsItWas() {
        val log = RandomLogs.log(6, count = 12)
        val held = ReplayedLog.of(log.claims, log.links, log.landmarks)
        val before = bytes(held.world, log.claims, log.links, log)
        val bad = log.claims.last().copy(seq = 1)
        assertFailsWith<RuntimeException> { held.with(bad) }
        assertContentEquals(before, bytes(held.world, log.claims, log.links, log))
    }
}
