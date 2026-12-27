package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.geo.NearPoint
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LANDMARK_REACH_M
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.WorldSnapshot.Hit
import de.gebites.core.territory.WorldSnapshot.Miss
import de.gebites.core.territory.WorldSnapshot.MissReason
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val BUILD = "test-build"

/**
 * A world restored from a snapshot and fed the claims after it is the world replayed in full: compared on generated
 * logs, on everything a world tells and on its own bytes. And a snapshot that is not of the inputs given is never
 * taken.
 */
class WorldSnapshotTest {
    /**
     * The phone's policy, one that drops checkpoints for their number and one for their coordinates, and none (a
     * world without history).
     */
    private val policies =
        listOf(
            CheckpointPolicy(),
            CheckpointPolicy(every = 2, maxCount = 7),
            CheckpointPolicy(every = 1, maxCoords = 5_000),
            null,
        )

    private fun hit(
        bytes: ByteArray,
        inputs: ReplayInputs,
        build: String = BUILD,
    ): Hit {
        val restored = WorldSnapshot.restore(bytes, inputs, build)
        return assertIs<Hit>(restored, "missed for ${(restored as? Miss)?.reason}")
    }

    private fun reason(
        bytes: ByteArray,
        inputs: ReplayInputs,
        build: String = BUILD,
    ): MissReason? = (WorldSnapshot.restore(bytes, inputs, build) as? Miss)?.reason

    /** [hit] with its tail applied: the world of all the inputs. */
    private fun Hit.complete(): World = world.also { w -> tail.forEach(w::apply) }

    @Test
    fun aSnapshotOfEveryPrefixWithItsTailIsTheFullReplay() {
        for (seed in 1L..3L) {
            val log = RandomLogs.log(seed, count = 30)
            for (policy in policies) {
                val all = log.inputs(policy)
                val full = all.replay()
                val whole = WorldSnapshot.encode(full, all, BUILD)
                val history = policy != null
                val shallow = told(full, log, history, deep = false)
                val deep = told(full, log, history, deep = true)
                // The world of each prefix, claim by claim
                val growing = log.inputs(policy, 0).replay()
                for (n in 0..log.claims.size) {
                    val what = "seed $seed, $policy, snapshot after $n claims"
                    if (n > 0) growing.apply(log.claims[n - 1])
                    val prefix = log.inputs(policy, n)
                    val bytes = WorldSnapshot.encode(growing, prefix, BUILD)
                    // Restored for the prefix alone, it writes the very bytes it came from
                    val alone = hit(bytes, prefix)
                    assertEquals(n, alone.covered, what)
                    assertTrue(alone.tail.isEmpty(), what)
                    assertContentEquals(bytes, WorldSnapshot.encode(alone.world, prefix, BUILD), what)
                    // Restored for the whole log: the claims after it are the tail, and with them it is the full replay
                    val restored = hit(bytes, all)
                    assertEquals(n, restored.covered, what)
                    assertEquals(log.claims.drop(n), restored.tail, what)
                    val world = restored.complete()
                    assertContentEquals(whole, WorldSnapshot.encode(world, all, BUILD), what)
                    assertTells(if (n % 7 == 0) deep else shallow, world, log, what)
                }
            }
        }
    }

    @Test
    fun aRestoredWorldSnapshotsAndRestoresAgain() {
        val log = RandomLogs.log(7, count = 40)
        val policy = CheckpointPolicy(every = 3, maxCount = 6)
        val full = log.inputs(policy).replay()
        // Start, apply a few, snapshot, restore, and on from the restored one: as an app that stops now and then
        var world = log.inputs(policy, 0).replay()
        var held = 0
        val random = Random(7)
        while (held < log.claims.size) {
            val next = minOf(log.claims.size, held + random.nextInt(1, 9))
            val bytes = WorldSnapshot.encode(world, log.inputs(policy, held), BUILD)
            world = hit(bytes, log.inputs(policy, next)).complete()
            held = next
        }
        assertSameWorld(full, world, log, withHistory = true, deep = true, what = "after many restarts")
        assertContentEquals(
            WorldSnapshot.encode(full, log.inputs(policy), BUILD),
            WorldSnapshot.encode(world, log.inputs(policy), BUILD),
        )
    }

    @Test
    fun aFixedClaimAtTheRootOfAGroupIsRestoredToo() {
        val projection = LocalProjection(50.1, 8.6)

        fun claim(
            seq: Long,
            player: String,
            jointWith: Long?,
            vararg cornersM: Pair<Double, Double>,
        ): ClaimDto {
            val ring =
                (cornersM.toList() + cornersM.first()).map { (x, y) ->
                    listOf(projection.lon(x), projection.lat(y))
                }
            return ClaimDto(seq, player, "run-$seq", seq * 60_000, listOf(listOf(ring)), jointWith)
        }
        // The first ring crosses itself, so the land the group shares starts from a geometry replay had to fix
        val claims =
            listOf(
                claim(1, "a", null, 0.0 to 0.0, 200.0 to 70.0, 200.0 to 0.0, 0.0 to 200.0),
                claim(2, "b", 1, 50.0 to 10.0, 150.0 to 10.0, 150.0 to 120.0, 50.0 to 120.0),
                claim(3, "c", 2, 60.0 to 0.0, 120.0 to 0.0, 120.0 to 90.0, 60.0 to 90.0),
                claim(4, "a", null, 20.0 to 20.0, 90.0 to 20.0, 90.0 to 60.0, 20.0 to 60.0),
            )
        val log = GeneratedLog(claims, emptyList(), emptyList())
        val policy = CheckpointPolicy(every = 1)
        val full = log.inputs(policy).replay()
        assertEquals(mapOf(1L to listOf(2L, 3L)), full.groups)
        for (n in 0..claims.size) {
            val prefix = log.inputs(policy, n)
            val bytes = WorldSnapshot.encode(prefix.replay(), prefix, BUILD)
            val world = hit(bytes, log.inputs(policy)).complete()
            assertSameWorld(full, world, log, withHistory = true, deep = true, what = "snapshot after $n claims")
        }
    }

    @Test
    fun landHeldInSeveralPlacesIsOneObjectAgain() {
        val log = RandomLogs.log(3, count = 24, oddities = false)
        val inputs = log.inputs(CheckpointPolicy(every = 1))
        val full = inputs.replay()
        val restored = hit(WorldSnapshot.encode(full, inputs, BUILD), inputs).world

        // Which lands of the last checkpoints are the very object of the land now: the same in both worlds
        fun shared(w: World): List<List<Boolean>> {
            val h = w.history()
            return (h.size - 3..h.size).map { i ->
                val then = checkNotNull(h.checkpointAt(i)).territory.byOwner
                w.territory.byOwner.map { (owners, land) -> then[owners] === land }
            }
        }
        assertEquals(shared(full), shared(restored))
        // The checkpoint after the last claim holds the land of now itself
        assertTrue(shared(restored).last().all { it })
        // And not everything is one object: land that changed since is its own
        assertTrue(shared(restored).first().any { !it })
    }

    @Test
    fun aSnapshotIsOfItsBuild() {
        val log = RandomLogs.log(1, count = 8)
        val inputs = log.inputs(CheckpointPolicy())
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)
        assertEquals(MissReason.BUILD, reason(bytes, inputs, "another-build"))
        assertEquals(MissReason.BUILD, reason(bytes, inputs, ""))
        assertEquals(null, reason(bytes, inputs))
    }

    @Test
    fun aSnapshotIsOfItsPolicy() {
        val log = RandomLogs.log(1, count = 8)
        val inputs = log.inputs(CheckpointPolicy())
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)
        assertEquals(MissReason.POLICY, reason(bytes, log.inputs(CheckpointPolicy(every = 4))))
        assertEquals(MissReason.POLICY, reason(bytes, log.inputs(CheckpointPolicy(maxCount = 3))))
        assertEquals(MissReason.POLICY, reason(bytes, log.inputs(CheckpointPolicy(maxCoords = 10))))
        assertEquals(MissReason.POLICY, reason(bytes, log.inputs(null)))
        val without = WorldSnapshot.encode(log.inputs(null).replay(), log.inputs(null), BUILD)
        assertEquals(MissReason.POLICY, reason(without, inputs))
    }

    @Test
    fun aSnapshotIsOfItsLinkEventsAsTheySettle() {
        val log = RandomLogs.log(2, count = 12)
        val policy = CheckpointPolicy()
        val inputs = log.inputs(policy)
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)

        fun with(links: List<LinkEventDto>) = ReplayInputs(log.claims, links, policy, log.landmarks)
        val next = log.links.size + 1L
        val solo = log.claims.first { it.jointWith == null && !it.retracted }
        assertEquals(MissReason.LINKS, reason(bytes, with(log.links.dropLast(2))))
        assertEquals(MissReason.LINKS, reason(bytes, with(emptyList())))
        assertEquals(
            MissReason.LINKS,
            reason(bytes, with(log.links + LinkEventDto(next, LinkEvents.RETRACT, solo.seq, null, "x", 5))),
        )
        // Also for a claim the phone does not hold yet: it applies when the claim comes
        assertEquals(
            MissReason.LINKS,
            reason(bytes, with(log.links + LinkEventDto(next, LinkEvents.VOID, 9_999, null, "x", 5))),
        )
        // Events that settle the same make the same world: the order they are held in, a kind nobody knows
        assertEquals(null, reason(bytes, with(log.links.reversed())))
        assertEquals(null, reason(bytes, with(log.links + LinkEventDto(next, "from-the-future", solo.seq, 3, "x", 5))))
    }

    @Test
    fun aSnapshotIsOfItsLandmarks() {
        val log = RandomLogs.log(2, count = 12)
        val policy = CheckpointPolicy()
        val inputs = log.inputs(policy)
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)

        fun with(landmarks: List<LandmarkPoint>) = ReplayInputs(log.claims, log.links, policy, landmarks)
        val one = log.landmarks.first()
        assertEquals(MissReason.LANDMARKS, reason(bytes, with(log.landmarks.drop(1))))
        assertEquals(MissReason.LANDMARKS, reason(bytes, with(emptyList())))
        assertEquals(MissReason.LANDMARKS, reason(bytes, with(log.landmarks + one.copy(id = "new"))))
        assertEquals(MissReason.LANDMARKS, reason(bytes, with(log.landmarks.drop(1) + one.copy(lon = one.lon + 1e-7))))
        assertEquals(
            MissReason.LANDMARKS,
            reason(bytes, with(log.landmarks.drop(1) + one.copy(approvedAtMs = one.approvedAtMs + 1))),
        )
        // The order of the list is not the order replay goes through them
        assertEquals(null, reason(bytes, with(log.landmarks.reversed())))
    }

    @Test
    fun aSnapshotIsOfTheClaimsItCovers() {
        val log = RandomLogs.log(4, count = 14, oddities = false)
        val policy = CheckpointPolicy()
        val covered = 10
        val prefix = log.inputs(policy, covered)
        val bytes = WorldSnapshot.encode(prefix.replay(), prefix, BUILD)

        fun with(claims: List<ClaimDto>) = ReplayInputs(claims, log.links, policy, log.landmarks)

        fun changed(
            at: Int,
            change: (ClaimDto) -> ClaimDto,
        ) = with(log.claims.mapIndexed { i, c -> if (i == at) change(c) else c })

        fun moved(c: ClaimDto): ClaimDto {
            val ring = c.coordinates[0][0]
            val nudged = listOf(ring[0][0], ring[0][1] + 1e-7)
            // The first and the last position: the ring stays closed
            return c.copy(
                coordinates = listOf(listOf(listOf(nudged) + ring.subList(1, ring.size - 1) + listOf(nudged))),
            )
        }
        // Fewer claims than it covers
        assertEquals(MissReason.CLAIMS, reason(bytes, log.inputs(policy, covered - 1)))
        assertEquals(MissReason.CLAIMS, reason(bytes, with(emptyList())))
        // A covered claim blanked (its run was deleted), moved by one position, or changed in any other field
        for (at in listOf(0, 4, covered - 1)) {
            assertEquals(
                MissReason.CLAIMS,
                reason(bytes, changed(at) { it.copy(coordinates = emptyList(), retracted = true) }),
            )
            assertEquals(MissReason.CLAIMS, reason(bytes, changed(at, ::moved)))
            assertEquals(MissReason.CLAIMS, reason(bytes, changed(at) { it.copy(playerId = "someone") }))
            assertEquals(MissReason.CLAIMS, reason(bytes, changed(at) { it.copy(runId = "another") }))
            assertEquals(MissReason.CLAIMS, reason(bytes, changed(at) { it.copy(acceptedAtMs = it.acceptedAtMs + 1) }))
            assertEquals(MissReason.CLAIMS, reason(bytes, changed(at) { it.copy(jointWith = 1, jointKind = "course") }))
            assertEquals(MissReason.CLAIMS, reason(bytes, changed(at) { it.copy(closing = !it.closing) }))
        }
        // A claim that is missing, so another one takes its place among those covered
        assertEquals(MissReason.CLAIMS, reason(bytes, with(log.claims.drop(1))))
        // A claim after those covered may be anything: it is applied, not restored
        val later = changed(covered + 1, ::moved)
        val world = hit(bytes, later).complete()
        assertSameWorld(later.replay(), world, log, withHistory = true, deep = true, what = "a changed tail")
        // The claims in any order: replay sorts them
        assertEquals(null, reason(bytes, with(log.claims.reversed())))
    }

    @Test
    fun aSnapshotCutShortAtAnyLengthIsTruncated() {
        val log = RandomLogs.log(5, count = 5, positions = 5, landmarks = 2)
        val inputs = log.inputs(CheckpointPolicy(every = 2))
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)
        for (length in bytes.indices) {
            assertEquals(MissReason.TRUNCATED, reason(bytes.copyOf(length), inputs), "cut to $length of ${bytes.size}")
        }
        // And one with bytes after its end is no snapshot either
        assertEquals(MissReason.DECODE, reason(bytes + 0, inputs))
    }

    @Test
    fun aSnapshotWithAnyBitFlippedIsNeverTaken() {
        val log = RandomLogs.log(5, count = 5, positions = 5, landmarks = 2)
        val inputs = log.inputs(CheckpointPolicy(every = 2))
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)
        val reasons = HashSet<MissReason>()
        for (at in bytes.indices) {
            for (bit in 0 until Byte.SIZE_BITS) {
                val flipped = bytes.copyOf().also { it[at] = (it[at].toInt() xor (1 shl bit)).toByte() }
                val reason = reason(flipped, inputs)
                assertTrue(reason != null, "bit $bit of byte $at flipped was taken")
                reasons += reason
                // The header says what is wrong with it; anything after it fails the checksum
                val expected =
                    when {
                        at < 8 -> setOf(MissReason.MAGIC)
                        at < 12 -> setOf(MissReason.FORMAT)
                        at < 16 -> setOf(MissReason.TRUNCATED, MissReason.CHECKSUM)
                        else -> setOf(MissReason.CHECKSUM)
                    }
                assertTrue(reason in expected, "bit $bit of byte $at flipped: $reason")
            }
        }
        assertEquals(setOf(MissReason.MAGIC, MissReason.FORMAT, MissReason.TRUNCATED, MissReason.CHECKSUM), reasons)
    }

    /** [bytes] with the body changed by [change] and the length and checksum set right again. */
    private fun resealed(
        bytes: ByteArray,
        change: (ByteArray) -> ByteArray,
    ): ByteArray {
        val body = change(bytes.copyOfRange(16, bytes.size - 4))
        val out = SnapshotWriter()
        out.raw(bytes.copyOf(12))
        out.int(body.size)
        out.raw(body)
        out.int(out.crc32())
        return out.toByteArray()
    }

    @Test
    fun aStateThatCannotBeReadIsAMissAndNeverAnException() {
        val log = RandomLogs.log(5, count = 5, positions = 5, landmarks = 2)
        val inputs = log.inputs(CheckpointPolicy(every = 2))
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)
        assertEquals(null, reason(resealed(bytes) { it }, inputs))
        // The build string, three digests, the count of claims and their digest come before the state
        val stateAt = 1 + BUILD.length + 3 * 32 + 1 + 32
        // A state cut short, with a checksum that fits
        for (length in stateAt until bytes.size - 20) {
            assertEquals(
                MissReason.DECODE,
                reason(resealed(bytes) { it.copyOf(length) }, inputs),
                "state cut at $length",
            )
        }
        // Any byte of the state changed, with a checksum that fits: read as another state or not at all, never thrown
        val random = Random(5)
        var unreadable = 0
        for (at in stateAt until bytes.size - 20) {
            val broken = resealed(bytes) { it.copyOf().also { b -> b[at] = random.nextInt().toByte() } }
            when (val reason = reason(broken, inputs)) {
                null -> Unit
                else -> assertEquals(MissReason.DECODE, reason, "byte $at changed").also { unreadable++ }
            }
        }
        assertTrue(unreadable > 0)
        // A state for other claims than the header says: one claim fewer covered
        val fewer = log.inputs(CheckpointPolicy(every = 2), log.claims.size - 1)
        val other = WorldSnapshot.encode(fewer.replay(), fewer, BUILD)
        val mixed = resealed(bytes) { it.copyOf(stateAt) + other.copyOfRange(16 + stateAt, other.size - 4) }
        assertEquals(MissReason.DECODE, reason(mixed, inputs))
    }

    @Test
    fun whatIsNoSnapshotIsToldApart() {
        val log = RandomLogs.log(5, count = 5, positions = 5, landmarks = 2)
        val inputs = log.inputs(CheckpointPolicy(every = 2))
        val bytes = WorldSnapshot.encode(inputs.replay(), inputs, BUILD)
        assertEquals(MissReason.TRUNCATED, reason(ByteArray(0), inputs))
        assertEquals(MissReason.MAGIC, reason(ByteArray(64), inputs))
        assertEquals(MissReason.MAGIC, reason("[{\"seq\":1,\"playerId\":\"p\"}]".toByteArray(), inputs))
        // The next format: whatever its layout is, it is not read
        val next = bytes.copyOf().also { it[11] = (WorldSnapshot.FORMAT + 1).toByte() }
        assertEquals(MissReason.FORMAT, reason(next, inputs))
    }

    @Test
    fun onlyTheWorldOfTheInputsIsEncoded() {
        val log = RandomLogs.log(6, count = 10)
        val policy = CheckpointPolicy()
        val inputs = log.inputs(policy)
        val world = inputs.replay()
        WorldSnapshot.encode(world, inputs, BUILD)
        val others =
            listOf(
                log.inputs(policy, log.claims.size - 1),
                log.inputs(null),
                log.inputs(CheckpointPolicy(every = 2)),
                ReplayInputs(log.claims, emptyList(), policy, log.landmarks),
                ReplayInputs(log.claims, log.links, policy, log.landmarks.drop(1)),
                ReplayInputs(log.claims.map { it.copy(runId = "x") }, log.links, policy, log.landmarks),
                ReplayInputs(
                    log.claims + log.claims.last().let { it.copy(seq = it.seq + 1) },
                    log.links,
                    policy,
                    log.landmarks,
                ),
            )
        for (other in others) assertFailsWith<IllegalArgumentException> { WorldSnapshot.encode(world, other, BUILD) }
    }

    @Test
    fun anEmptyWorldHasASnapshotToo() {
        val log = RandomLogs.log(8, count = 6)
        val policy = CheckpointPolicy()
        val none = log.inputs(policy, 0)
        val bytes = WorldSnapshot.encode(none.replay(), none, BUILD)
        val restored = hit(bytes, log.inputs(policy))
        assertEquals(0, restored.covered)
        assertNotSame(restored.world, hit(bytes, log.inputs(policy)).world)
        val world = restored.complete()
        assertSameWorld(log.inputs(policy).replay(), world, log, withHistory = true, deep = true, what = "from nothing")
        // The claims a restored world holds are the ones given, not copies
        val applied = log.claims.last { !world.isRetracted(it.seq) }
        assertSame(applied, world.claim(applied.seq))
    }

    /** What a generated log has to hold for the tests here to mean something, and whether [log] holds it. */
    private fun signs(log: GeneratedLog): Map<String, Boolean> {
        val w = log.inputs(policies[0]).replay()
        val h = w.history()
        val claims = log.claims
        val (byCount, byCoords) =
            policies.subList(1, 3).map { policy ->
                val history = log.inputs(policy).replay().history()
                (0..h.size).mapNotNull { history.checkpointAt(it)?.index }.distinct()
            }
        val tied =
            log.landmarks.any { l ->
                val point = NearPoint(l.lon, l.lat, LANDMARK_REACH_M)
                (1 until h.size).any { World.nearestOwners(h.territoryAt(it), point).second.size > 1 }
            }
        val passed =
            log.landmarks.any { l ->
                val point = NearPoint(l.lon, l.lat, LANDMARK_REACH_M)
                val holdings = h.landmarkHoldings(l.id)
                (1..h.size).any { n ->
                    val held = LandmarkHolder.at(holdings, h.seqAt(n - 1), l.approvedAtMs)?.owners
                    held != World.nearestOwners(h.territoryAt(n), point).first
                }
            }
        val fixed = claims.mapNotNull { w.claim(it.seq) }.any { it.coordinates != cleaned(it.coordinates) }
        val lands = w.territory.byOwner
        return mapOf(
            "a group of three" to w.groups.values.any { it.size > 1 },
            "shared land" to w.effects.values.any { it.sharedM2 > 0 },
            "co-owned land now" to lands.keys.any { !it.isSolo },
            "a link undone" to claims.any { it.jointWith != null && !w.isJoint(it.seq) && !w.isRetracted(it.seq) },
            "a join by hand" to claims.any { w.isJoint(it.seq) && w.linkedAt(it.seq) != it.acceptedAtMs },
            "a blanked claim" to claims.any { it.retracted },
            "a retract event" to claims.any { !it.retracted && w.isRetracted(it.seq) },
            "land taken" to w.effects.values.any { it.takenFrom.isNotEmpty() },
            "a bonus" to w.timeline.any { it.bonusM2.isNotEmpty() },
            "an approval between claims" to (w.timeline.size > h.size),
            "a landmark held" to w.landmarkHolders().isNotEmpty(),
            "a landmark lost" to log.landmarks.any { l -> h.landmarkHoldings(l.id).any { it.untilSeq != null } },
            "a landmark two are equally near to" to tied,
            "a landmark held by a claim that passed it" to passed,
            "a claim replay has to fix" to fixed,
            "land with a hole" to lands.values.any { land -> bits(land).any { it.size > 1 } },
            "a time that goes back" to (1 until h.size).any { h.timeAt(it) < h.timeAt(it - 1) },
            "checkpoints dropped for their number" to byCount.zipWithNext().any { (a, b) -> b - a > 2 },
            "checkpoints dropped for their coordinates" to (byCoords.size in 5 until h.size),
            "thin strips moved" to (0 until h.size).any { !h.movedLand(h.seqAt(it)).isEmpty },
        )
    }

    private fun cleaned(c: MultiPolygonCoords) = GeoCodec.toCoords(GeoCodec.fromCoords(c))

    @Test
    fun theGeneratedLogsHoldWhatTheTestsAreFor() {
        val logs = (1L..3L).map { signs(RandomLogs.log(it, count = 30)) }
        val missing = logs.first().keys.filter { sign -> logs.none { it.getValue(sign) } }
        assertEquals(emptyList(), missing)
    }
}
