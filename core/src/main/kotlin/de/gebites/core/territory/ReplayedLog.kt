package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LandmarkPoint

/**
 * A [world] replayed from the claim log, with copies of it from before its recent claims, so a changed log is replayed
 * from the first claim the change touches and not from the start ([replayed]). A link event about a claim leaves
 * everything before that claim as it was.
 *
 * Copies are kept after each of the [NEWEST] last claims and after every [EVERY]th of the [SPAN] before them: runs can
 * be deleted, disputed and joined for a few days only. A change further back replays from the start. They share their
 * geometries with the world, so each costs little.
 *
 * Not thread-safe. [replayed] leaves this log as it is, so a change that is not stored after all is dropped with the
 * log it gave.
 */
class ReplayedLog private constructor(
    val world: World,
    private val taken: ArrayList<ClaimDto>,
    private val copies: ArrayList<Copy>,
    /** How many claims were applied to make [world]; for tests and the log. */
    val appliedClaims: Int,
) {
    /** The world after the first [size] claims of the log. */
    private class Copy(
        val size: Int,
        val world: World,
    )

    /** Applies the next claim, see [World.apply]. After a failure this log is of no use. */
    fun apply(c: ClaimDto): ClaimEffect? {
        val effect = world.apply(c)
        taken += c
        keep(taken.size)
        return effect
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
                ?: return of(claims, links, landmarks)
        val next =
            ReplayedLog(
                base.world.copyWith(overrides, joinedAt, retracted),
                ArrayList(claims.subList(0, base.size)),
                copies.filterTo(ArrayList()) { it.size <= base.size },
                claims.size - base.size,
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
        copies.removeAll { !staysAt(it.size, all.size) }
    }

    private fun keep(size: Int) {
        copies += Copy(size, world.copy())
        copies.removeAll { !staysAt(it.size, size) }
    }

    companion object {
        /** After each of this many last claims there is a copy, */
        private const val NEWEST = 8

        /** and after every so many claims before them, */
        private const val EVERY = 8

        /** back to this many claims before the last. */
        private const val SPAN = 128

        private fun staysAt(
            size: Int,
            of: Int,
        ): Boolean = of - size < NEWEST || (size % EVERY == 0 && of - size <= SPAN)

        /** [claims] (in seq order) replayed from the start, with history by the [checkpoints] policy. */
        fun of(
            claims: List<ClaimDto>,
            links: List<LinkEventDto>,
            landmarks: List<LandmarkPoint>,
            checkpoints: CheckpointPolicy? = SERVER_CHECKPOINTS,
        ): ReplayedLog {
            val world =
                World(
                    LinkEvents.overrides(links),
                    LinkEvents.joinedAt(links),
                    LinkEvents.retracted(links),
                    checkpoints,
                    landmarks,
                )
            return ReplayedLog(world, ArrayList(), ArrayList(), claims.size).also { it.take(claims) }
        }

        /**
         * The checkpoints of the server's history: a history frame then replays up to 16 claims, a few milliseconds
         * each, and the history stays far below the heap whatever the log's length.
         */
        val SERVER_CHECKPOINTS = CheckpointPolicy(every = 16, maxCount = 64, maxCoords = 150_000)
    }
}
