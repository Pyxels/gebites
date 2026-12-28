package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.OWN_STRIP_HALF_WIDTH_M
import de.gebites.core.geo.RIVAL_STRIP_HALF_WIDTH_M
import de.gebites.core.geo.STRIP_NEAR_M
import de.gebites.core.geo.ThinStrips
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.landmark.LANDMARK_REACH_M
import de.gebites.core.landmark.LANDMARK_TAKE_M
import de.gebites.core.landmark.LandmarkPoint
import java.security.MessageDigest

/** What a [World] is replayed from: the arguments of [World.replay]. */
class ReplayInputs(
    val claims: List<ClaimDto>,
    val links: List<LinkEventDto> = emptyList(),
    val checkpoints: CheckpointPolicy? = null,
    val landmarks: List<LandmarkPoint> = emptyList(),
) {
    /** The world of these inputs, replayed from the start. */
    fun replay(): World = World.replay(claims, links, checkpoints, landmarks)
}

/**
 * A replayed [World] as bytes, so a log that only grows is not replayed from its first claim at every start: the world
 * is restored from its snapshot, and only the claims after it are applied.
 *
 * A restored world is the replayed one, not one like it: every geometry comes back with the very same doubles in the
 * same order (nothing is put on the grid again), a geometry held in several places is one object again, and every
 * number replay worked out (areas, effects, the timeline) comes back as it was. So the claims applied after it give
 * what they give after a full replay, to the last bit.
 *
 * A snapshot holds only what replaying built. What the inputs give again without replaying (the claims themselves,
 * the settled link events, the landmarks) is taken from the inputs, and the snapshot is bound to them: it carries a
 * digest of every claim it covers, of the link events as replay settles them, of the landmarks in the order replay
 * goes through them, and of the checkpoint policy, the constants results depend on and the [REPLAY] version, a
 * [FORMAT] number, and a build string of the caller's. Unless all of them match, [restore] is a [Miss] and the caller
 * replays in full. A checksum over the whole snapshot catches a file
 * cut short or damaged.
 *
 * Layout: the magic, [FORMAT] and the length of the body (ints); the body (the build string, the digests, the number
 * of claims covered, then the state as [World.writeState] writes it); a CRC32 of all before it.
 */
object WorldSnapshot {
    /** The layout of the bytes; raised whenever it changes. */
    const val FORMAT = 6

    /**
     * How claims replay: raised with every change to core (or to JTS) that makes a replay come out differently, so a
     * snapshot made before is not taken for what replaying gives now. A snapshot outlives app updates that leave it as
     * it is; that is all it is for. `ReplayVersionTest` fails when the replay of its fixed logs changes, as a reminder.
     */
    const val REPLAY = 8

    /** Why a snapshot was not taken; in the order [restore] checks. */
    enum class MissReason {
        /** Shorter than its header or than the length the header names. */
        TRUNCATED,

        /** Not a snapshot. */
        MAGIC,

        /** Of another [WorldSnapshot.FORMAT]. */
        FORMAT,

        /** Damaged. */
        CHECKSUM,

        /** Made by another build. */
        BUILD,

        /** Made with another checkpoint policy, other constants, or by another [WorldSnapshot.REPLAY]. */
        POLICY,

        /** Made with other landmarks. */
        LANDMARKS,

        /** Made with link events that settle the claims it covers differently. */
        LINKS,

        /** The claims it covers are not the first of the claims given: one was changed, or there are fewer. */
        CLAIMS,

        /** Its state cannot be read, or does not fit its inputs. */
        DECODE,
    }

    /** The outcome of [restore]. */
    sealed interface Restored

    /**
     * The [world] as it was replayed from the first [covered] claims of the inputs (in seq order). To get the world
     * of all of them, apply the [tail] (the claims after those, in seq order) to it.
     */
    class Hit(
        val world: World,
        val covered: Int,
        val tail: List<ClaimDto>,
    ) : Restored

    /** No world: the snapshot is not one of the inputs given, for [reason]. Replay in full. */
    class Miss(
        val reason: MissReason,
    ) : Restored

    private val MAGIC = "GEBWORLD".toByteArray(Charsets.US_ASCII)
    private val LENGTH_AT = MAGIC.size + Int.SIZE_BYTES
    private val BODY_AT = LENGTH_AT + Int.SIZE_BYTES
    private const val DIGEST = "SHA-256"
    private const val DIGEST_BYTES = 32

    /**
     * The snapshot of [world], which must be the replay of all of [inputs]. Throws [IllegalArgumentException] when
     * the world was made with other arguments or took other claims (as far as it can tell without replaying), and
     * [IllegalStateException] for a world holding a geometry that would not come back exactly.
     */
    fun encode(
        world: World,
        inputs: ReplayInputs,
        build: String,
    ): ByteArray {
        val read = AsRead(inputs)
        require(
            world.hasPolicy(inputs.checkpoints) &&
                world.agreesWith(read.overrides, read.joinedAtMs, read.retracted, inputs.landmarks),
        ) {
            "the world was not made with these link events, landmarks and policy"
        }
        require(world.hasTaken(read.claims)) { "the world did not take exactly these claims" }
        val out = SnapshotWriter()
        out.raw(MAGIC)
        out.int(FORMAT)
        out.int(0)
        out.text(build)
        out.raw(policyDigest(inputs.checkpoints))
        out.raw(landmarksDigest(read.landmarks))
        out.count(read.claims.size)
        out.raw(linksDigest(read, read.claims.size))
        out.raw(claimsDigest(read.claims))
        world.writeState(out)
        out.putInt(LENGTH_AT, out.size - BODY_AT)
        out.int(out.crc32())
        return out.toByteArray()
    }

    /**
     * The world [bytes] hold, when they are a snapshot made by [build] of a world replayed from the first claims of
     * [inputs] with the same link events, landmarks and policy. Anything else is a [Miss]; never throws for what the
     * bytes hold.
     */
    fun restore(
        bytes: ByteArray,
        inputs: ReplayInputs,
        build: String,
    ): Restored =
        try {
            read(bytes, inputs, build)
        } catch (_: RuntimeException) {
            // A count past the end, a ring JTS refuses, a state that does not fit the claims
            Miss(MissReason.DECODE)
        }

    private fun read(
        bytes: ByteArray,
        inputs: ReplayInputs,
        build: String,
    ): Restored {
        if (bytes.size < BODY_AT) return Miss(MissReason.TRUNCATED)
        if (!bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) return Miss(MissReason.MAGIC)
        if (SnapshotReader.intAt(bytes, MAGIC.size) != FORMAT) return Miss(MissReason.FORMAT)
        val end = BODY_AT.toLong() + SnapshotReader.intAt(bytes, LENGTH_AT)
        if (end < BODY_AT) return Miss(MissReason.CHECKSUM)
        if (bytes.size < end + Int.SIZE_BYTES) return Miss(MissReason.TRUNCATED)
        if (SnapshotReader.intAt(bytes, end.toInt()) != SnapshotWriter.crc32(bytes, end.toInt())) {
            return Miss(MissReason.CHECKSUM)
        }
        if (bytes.size > end + Int.SIZE_BYTES) return Miss(MissReason.DECODE)
        val input = SnapshotReader(bytes, BODY_AT, end.toInt())
        val read = AsRead(inputs)
        if (input.text() != build) return Miss(MissReason.BUILD)
        if (!input.raw(DIGEST_BYTES).contentEquals(policyDigest(inputs.checkpoints))) return Miss(MissReason.POLICY)
        if (!input.raw(DIGEST_BYTES).contentEquals(landmarksDigest(read.landmarks))) return Miss(MissReason.LANDMARKS)
        val covered = input.number()
        if (covered > read.claims.size) return Miss(MissReason.CLAIMS)
        if (!input.raw(DIGEST_BYTES).contentEquals(linksDigest(read, covered))) return Miss(MissReason.LINKS)
        val taken = read.claims.subList(0, covered)
        if (!input.raw(DIGEST_BYTES).contentEquals(claimsDigest(taken))) return Miss(MissReason.CLAIMS)
        val world = World(read.overrides, read.joinedAtMs, read.retracted, inputs.checkpoints, read.landmarks)
        world.readState(input, taken)
        if (!input.atEnd) return Miss(MissReason.DECODE)
        return Hit(world, covered, read.claims.subList(covered, read.claims.size))
    }

    /** The inputs as replay reads them: what [World.replay] makes of them before the first claim. */
    private class AsRead(
        inputs: ReplayInputs,
    ) {
        val claims = inputs.claims.sortedBy { it.seq }
        val overrides = LinkEvents.overrides(inputs.links)
        val joinedAtMs = LinkEvents.joinedAt(inputs.links)
        val retracted = LinkEvents.retracted(inputs.links)
        val landmarks = World.approvalOrder(inputs.landmarks)
    }

    private fun digest(write: (SnapshotWriter, MessageDigest) -> Unit): ByteArray {
        val digest = MessageDigest.getInstance(DIGEST)
        val out = SnapshotWriter()
        write(out, digest)
        out.drainTo(digest)
        return digest.digest()
    }

    /**
     * Every field of every claim, in seq order: the snapshot is of these claims and no others. A claim blanked since
     * (its run was deleted) no longer matches, and neither does one whose land differs in a single position.
     */
    private fun claimsDigest(claims: List<ClaimDto>): ByteArray =
        digest { out, digest ->
            for (c in claims) {
                out.long(c.seq)
                out.text(c.playerId)
                out.text(c.runId)
                out.long(c.acceptedAtMs)
                out.count(c.coordinates.size)
                for (polygon in c.coordinates) {
                    out.count(polygon.size)
                    for (ring in polygon) {
                        out.count(ring.size)
                        for (position in ring) {
                            out.count(position.size)
                            position.forEach(out::double)
                        }
                    }
                }
                out.optionalLong(c.jointWith)
                out.bool(c.jointKind != null)
                c.jointKind?.let(out::text)
                out.bool(c.retracted)
                out.bool(c.closing)
                // Claim by claim, so the bytes of the whole log are never held at once
                out.drainTo(digest)
            }
        }

    /**
     * The link events as replay settles them: each claim's link target, the time of its join, and the claims
     * retracted. Events that settle the same (a kind this build does not know, added by a newer server) make the same
     * world, so they keep the snapshot. So do events about claims after the first [covered]: they come with the tail.
     */
    private fun linksDigest(
        read: AsRead,
        covered: Int,
    ): ByteArray =
        digest { out, _ ->
            val last = if (covered == 0) 0L else read.claims[covered - 1].seq
            out.sorted(read.overrides.filterKeys { it <= last }) { seq, target ->
                out.long(seq)
                out.optionalLong(target)
            }
            out.sorted(read.joinedAtMs.filterKeys { it <= last }) { seq, ms ->
                out.long(seq)
                out.long(ms)
            }
            val retracted = read.retracted.filter { it <= last }.sorted()
            out.count(retracted.size)
            retracted.forEach(out::long)
        }

    /** The landmarks in the order replay goes through them: the state names them by their place in it. */
    private fun landmarksDigest(landmarks: List<LandmarkPoint>): ByteArray =
        digest { out, _ ->
            out.count(landmarks.size)
            for (l in landmarks) {
                out.text(l.id)
                out.double(l.lon)
                out.double(l.lat)
                out.long(l.approvedAtMs)
            }
        }

    /**
     * The checkpoint policy (it decides which checkpoints a world keeps), the constants a written number depends on,
     * and the [REPLAY] version.
     */
    private fun policyDigest(policy: CheckpointPolicy?): ByteArray =
        digest { out, _ ->
            out.bool(policy != null)
            if (policy != null) {
                out.int(policy.every)
                out.int(policy.maxCount)
                out.int(policy.maxCoords)
            }
            out.int(KEEP_NEWEST_CHECKPOINTS)
            out.double(TAKEN_EPSILON_M2)
            out.double(LANDMARK_M2)
            out.double(LANDMARK_REACH_M)
            out.double(LANDMARK_TAKE_M)
            out.double(Geo.PRECISION.scale)
            out.double(OWN_STRIP_HALF_WIDTH_M)
            out.double(RIVAL_STRIP_HALF_WIDTH_M)
            out.double(STRIP_NEAR_M)
            out.double(ThinStrips.PRECISION.scale)
            out.int(REPLAY)
        }
}
