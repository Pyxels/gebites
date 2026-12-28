package de.gebites.core.territory

import de.gebites.core.api.ClaimDto

/**
 * Who held a point through the claims of a history, by the rule of [World]: what the world needs to take a landmark
 * there without replaying the land ([ReplayedLog.approved]). An approval changes no land, only who holds the landmark,
 * so the claims can be gone through beforehand, away from the world and any lock. Immutable.
 */
class LandmarkTrace private constructor(
    private val lon: Double,
    private val lat: Double,
    private val steps: List<Step>,
    private val states: List<State>,
) {
    /** A claim as it was applied: the land after it follows from these and the steps before. */
    private class Step(
        val claim: ClaimDto,
        val owners: OwnerSet?,
        val root: Long?,
    )

    /** What a world keeps of a landmark after claim [seq], until the next state. */
    internal class State(
        val seq: Long,
        val holder: OwnerSet?,
        val heldFromMs: Long?,
        val tied: List<OwnerSet>?,
        val passed: Boolean,
        val holdings: List<Holding>,
    ) {
        fun sameAs(other: State) =
            holder == other.holder && heldFromMs == other.heldFromMs && tied == other.tied &&
                passed == other.passed && holdings == other.holdings
    }

    /** The state after the claims up to [seq]; null when none changed anything. */
    internal fun stateAfter(seq: Long): State? = states.lastOrNull { it.seq <= seq }

    /** Whether this trace went through exactly the claims of [history], in it as they were. */
    internal fun covers(history: WorldHistory): Boolean =
        steps.size == history.size && sharedWith(history) == steps.size

    /** How many of the first claims of [history] are those this trace went through. */
    private fun sharedWith(history: WorldHistory): Int {
        var n = 0
        while (n < steps.size && n < history.size) {
            val step = steps[n]
            if (step.claim !== history.claimOf(n) || step.owners != history.jointOf(n)?.owners) break
            if (step.root != history.rootOf(n)) break
            n++
        }
        return n
    }

    companion object {
        /**
         * The trace of the point ([lon], [lat]) through [history], going on from [before] (an earlier trace of the
         * point) where the two part: after its last claim, or at the first claim a link event changed.
         */
        fun of(
            history: WorldHistory,
            lon: Double,
            lat: Double,
            before: LandmarkTrace? = null,
        ): LandmarkTrace {
            val held = before?.takeIf { it.lon == lon && it.lat == lat }
            if (held != null && held.covers(history)) return held
            val shared = held?.sharedWith(history) ?: 0
            val kept =
                if (held == null || shared == 0) {
                    emptyList()
                } else {
                    val upTo = history.seqAt(shared - 1)
                    held.states.filter { it.seq <= upTo }
                }
            val steps =
                List(history.size) { i -> Step(history.claimOf(i), history.jointOf(i)?.owners, history.rootOf(i)) }
            val states = World.landmarkStates(history, lon, lat, shared, kept.lastOrNull())
            return LandmarkTrace(lon, lat, steps, kept + states)
        }
    }
}
