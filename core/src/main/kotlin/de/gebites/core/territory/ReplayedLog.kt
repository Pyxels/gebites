package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LandmarkPoint
import org.locationtech.jts.geom.MultiPolygon
import java.util.Collections
import java.util.IdentityHashMap

/**
 * A [world] replayed from the claim log, with copies of it from before its recent claims, so a changed log is replayed
 * from the first claim the change touches and not from the start ([replayed]). A link event about a claim leaves
 * everything before that claim as it was.
 *
 * Copies are kept after each of the last claims and at growing gaps back to [SPAN] claims ago (see [staysAt]): runs can
 * be deleted, disputed and joined for a few days only. A change further back replays from the start. A copy shares the
 * land no later claim changed, but large land that changes often is there many times over, so the oldest copies go when
 * all of them hold more than [MAX_COORDS] coordinates.
 *
 * A log and its worlds stay as they are once made: every change gives another log. [replayed] leaves the world of this log as it is, so a change that is not stored after all is dropped with the
 * log it gave.
 */
class ReplayedLog private constructor(
    val world: World,
    private val taken: ArrayList<ClaimDto>,
    private val copies: ArrayList<Copy>,
    /** How many claims were applied to make [world]; for tests and the log. */
    val appliedClaims: Int,
    private val maxCoords: Int,
) {
    /** The world after the first [size] claims of the log. */
    private class Copy(
        val size: Int,
        val world: World,
    )

    /**
     * This log with the next claim applied, and what it did ([World.apply]). Worked out on a copy: a claim that cannot
     * be applied throws and leaves this log as it is.
     */
    fun with(c: ClaimDto): Pair<ReplayedLog, ClaimEffect?> {
        val next = world.copy()
        val effect = next.apply(c)
        val log = ReplayedLog(next, ArrayList(taken), ArrayList(copies), appliedClaims, maxCoords)
        log.taken += c
        log.copies += Copy(log.taken.size, next)
        log.thin()
        return log to effect
    }

    /**
     * This log with [landmark] approved after its last claim, the same as replaying it with the landmark, but without
     * replaying the land. [trace] must have gone through [world]'s history. Null when a claim or another approval is
     * later than it: only a replay gives that.
     */
    fun approved(
        landmark: LandmarkPoint,
        trace: LandmarkTrace,
    ): ReplayedLog? {
        require(trace.covers(world.history())) { "a trace of other claims" }
        val next = world.withApproved(landmark, trace) ?: return null
        val nextCopies = ArrayList<Copy>()
        for (copy in copies) {
            val with = if (copy.world === world) next else copy.world.withApproved(landmark, trace) ?: return null
            nextCopies += Copy(copy.size, with)
        }
        return ReplayedLog(next, ArrayList(taken), nextCopies, 0, maxCoords)
    }

    /** The oldest copy, for [snapshot]; null without one. The same object until another is the oldest. */
    val oldest: World? get() = copies.firstOrNull()?.world

    /**
     * The [oldest] copy to write down, as a function that makes the bytes ([restored] takes them): it may run on
     * another thread later, as nothing changes a copy. From there a start applies the claims after it, which makes the
     * copies of recent claims again. Null without a copy. [links] and [landmarks] are those of this log.
     */
    fun snapshot(
        links: List<LinkEventDto>,
        landmarks: List<LandmarkPoint>,
    ): (() -> ByteArray)? {
        val copy = copies.firstOrNull() ?: return null
        val inputs =
            ReplayInputs(ArrayList(taken.subList(0, copy.size)), ArrayList(links), SERVER_CHECKPOINTS, landmarks)
        return { WorldSnapshot.encode(copy.world, inputs, BUILD) }
    }

    /**
     * The log replayed from [claims] (in seq order), [links] and [landmarks]: from the newest copy they agree with,
     * the same as replaying all of it ([World.replay]). A changed landmark replays everything (holders follow every
     * claim).
     */
    fun replayed(
        claims: List<ClaimDto>,
        links: List<LinkEventDto>,
        landmarks: List<LandmarkPoint>,
    ): ReplayedLog {
        val overrides = LinkEvents.overrides(links)
        val joinedAt = LinkEvents.joinedAt(links)
        val retracted = LinkEvents.retracted(links)
        var same = 0
        while (same < taken.size && same < claims.size && taken[same] === claims[same]) same++
        val base =
            copies.lastOrNull { it.size <= same && it.world.agreesWith(overrides, joinedAt, retracted, landmarks) }
                ?: run {
                    // Two worlds that share nothing for a while: this one goes on without its copies, in case the
                    // change is not stored after all, and only replays more for a later one
                    copies.clear()
                    return of(claims, links, landmarks, maxCoords = maxCoords)
                }
        val next =
            ReplayedLog(
                base.world.copyWith(overrides, joinedAt, retracted),
                ArrayList(claims.subList(0, base.size)),
                copies.filterTo(ArrayList()) { it.size <= base.size },
                claims.size - base.size,
                maxCoords,
            )
        next.take(claims)
        return next
    }

    /** Applies the claims of [all] after those taken, keeping copies only where they will stay. */
    private fun take(all: List<ClaimDto>) {
        for (i in taken.size until all.size) {
            world.apply(all[i])
            taken += all[i]
            if (staysAt(taken.size, all.size)) copies += Copy(taken.size, world.copy())
        }
        thin()
    }

    /** Drops the copies that no longer stay, and the oldest while all hold too much land; the newest ([NEWEST] and one) stay. */
    private fun thin() {
        copies.removeAll { !staysAt(it.size, taken.size) }
        // Newest first; land shared by several counts once, as in the history's checkpoints
        val seen = Collections.newSetFromMap(IdentityHashMap<MultiPolygon, Boolean>())
        var coords = 0L
        for (i in copies.indices.reversed()) {
            val territory = copies[i].world.territory
            for (land in territory.byOwner.values) if (seen.add(land)) coords += land.numPoints
            for (piece in territory.pieces) if (seen.add(piece.land)) coords += piece.land.numPoints
            if (coords > maxCoords && copies.size - i > NEWEST + 1) {
                copies.subList(0, i + 1).clear()
                return
            }
        }
    }

    /** The sizes of the copies kept; for tests. */
    internal val copySizes: List<Int> get() = copies.map { it.size }

    companion object {
        /** Before each of this many last claims there is a copy, */
        private const val NEWEST = 4

        /** and none further back than this. */
        private const val SPAN = 128

        /** The most coordinates all copies hold. */
        private const val MAX_COORDS = 750_000

        /** Whether the copy after [size] claims stays when there are [of]. One that went never has to come back. */
        private fun staysAt(
            size: Int,
            of: Int,
        ): Boolean {
            val age = of - size
            return when {
                age <= NEWEST -> true
                age <= 16 -> size % 4 == 0
                age <= 32 -> size % 8 == 0
                age <= 64 -> size % 16 == 0
                age <= SPAN -> size % 32 == 0
                else -> false
            }
        }

        /** Snapshots are bound to [WorldSnapshot.REPLAY], not to a release, so they outlive updates. */
        private const val BUILD = "server"

        /**
         * The log of [claims] (in seq order) from the [bytes] of a [snapshot] and the claims after it; null, with
         * [onMiss] told why, when they are not of these claims, [links] and [landmarks]: then replay from the start.
         */
        fun restored(
            bytes: ByteArray,
            claims: List<ClaimDto>,
            links: List<LinkEventDto>,
            landmarks: List<LandmarkPoint>,
            onMiss: (WorldSnapshot.MissReason) -> Unit = {},
        ): ReplayedLog? {
            val inputs = ReplayInputs(claims, links, SERVER_CHECKPOINTS, landmarks)
            val hit =
                when (val r = WorldSnapshot.restore(bytes, inputs, BUILD)) {
                    is WorldSnapshot.Hit -> {
                        r
                    }

                    is WorldSnapshot.Miss -> {
                        onMiss(r.reason)
                        return null
                    }
                }
            val copies = arrayListOf(Copy(hit.covered, hit.world))
            val taken = ArrayList(claims.subList(0, hit.covered))
            return ReplayedLog(hit.world.copy(), taken, copies, hit.tail.size, MAX_COORDS).also { it.take(claims) }
        }

        /** [claims] (in seq order) replayed from the start, with history by the [checkpoints] policy. */
        fun of(
            claims: List<ClaimDto>,
            links: List<LinkEventDto>,
            landmarks: List<LandmarkPoint>,
            checkpoints: CheckpointPolicy? = SERVER_CHECKPOINTS,
            maxCoords: Int = MAX_COORDS,
        ): ReplayedLog {
            val world =
                World(
                    LinkEvents.overrides(links),
                    LinkEvents.joinedAt(links),
                    LinkEvents.retracted(links),
                    checkpoints,
                    landmarks,
                )
            return ReplayedLog(world, ArrayList(), ArrayList(), claims.size, maxCoords).also { it.take(claims) }
        }

        /**
         * The checkpoints of the server's history. A history frame or the land lost in a week replays the claims since
         * the checkpoint before it, on a busy map up to 25 ms each or more. The coordinates bound the memory: replaying
         * from the start (a landmark approved) holds two worlds for a while, which must fit the server's 512 MB.
         */
        val SERVER_CHECKPOINTS = CheckpointPolicy(every = 16, maxCount = 128, maxCoords = 1_000_000)
    }
}
