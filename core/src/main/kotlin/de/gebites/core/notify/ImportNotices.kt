package de.gebites.core.notify

import de.gebites.core.RecordedRun
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Metric
import de.gebites.core.geo.OWN_STRIP_HALF_WIDTH_M
import de.gebites.core.loop.LoopClosing
import de.gebites.core.loop.LoopCount
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.Standing
import de.gebites.core.story.ClaimState
import org.locationtech.jts.geom.MultiPolygon

/**
 * A run that ended near its start without closing its loop, as the notice about its import offers it: closing by hand
 * (rule 21) with a line back of [lineM] metres adds [addedM2]. The line goes to the run's start, or, when not
 * [toRunStart], to where its last part began.
 */
data class OpenLoop(
    val lineM: Double,
    val addedM2: Double,
    val toRunStart: Boolean,
)

/** Land taken from [playerId]: [m2]. */
data class TakenFrom(
    val playerId: String,
    val m2: Double,
)

/**
 * What a run's claim changed, for the notice about its import: at most [ImportNotices.MAX_NEWS] of the [rank] it
 * brought its runner to, the [landmarkIds] it took, and whom it took the most land from ([taken]), in this order.
 */
data class RunNews(
    val rank: Int? = null,
    val landmarkIds: List<String> = emptyList(),
    val taken: TakenFrom? = null,
)

/**
 * What the notice about an automatically imported run says beyond its distance and land, the same for the phone's
 * notification and the server's push. Pure.
 */
object ImportNotices {
    /** The longest line back worth a notice (m): further away the run was likely never meant to come back. */
    const val MAX_LINE_M = 500.0

    /** The line back is at most this part of the run's distance, so a short run from A to B is not taken for a loop. */
    const val MAX_LINE_PART = 0.25

    /** The least land closing has to add (m²): as much as a loop needs to count as one. */
    const val MIN_ADDED_M2 = LoopCount.MIN_ADDED_M2

    /** The most things a notice names. */
    const val MAX_NEWS = 2

    /**
     * The loop [run] left open, null when there is none worth telling: its line back is short ([MAX_LINE_M],
     * [MAX_LINE_PART]) and adds at least [MIN_ADDED_M2], and more than the land the run claimed itself ([own], empty
     * without a claim), so it is the main loop that stayed open. Only land at least 30 m wide counts for that
     * ([wideM2]): the strip between the two ways of a run out and back is no loop. Null too when the geometry fails. Replays the run:
     * off the main thread.
     */
    fun openLoop(
        run: RecordedRun,
        own: MultiPolygon,
    ): OpenLoop? =
        runCatching {
            val closing = LoopClosing.of(run.points, run.segmentStarts)
            val line = closing.line ?: return null
            if (line.lengthM > minOf(MAX_LINE_M, run.distanceM * MAX_LINE_PART)) return null
            val added = LoopClosing.addedLand(closing, own)
            val wide = wideM2(added)
            if (wide < MIN_ADDED_M2 || wide <= Areas.m2(own)) return null
            OpenLoop(line.lengthM, Areas.m2(added), LoopClosing.toRunStart(run.points, run.segmentStarts, line))
        }.getOrNull()

    /** The area of [land] without its parts narrower than twice [OWN_STRIP_HALF_WIDTH_M] (as rule 33 calls thin). */
    private fun wideM2(land: MultiPolygon): Double {
        if (land.isEmpty) return 0.0
        val metres = Metric(land.envelopeInternal).toMetres(land)
        return metres.buffer(-OWN_STRIP_HALF_WIDTH_M).buffer(OWN_STRIP_HALF_WIDTH_M).area
    }

    /**
     * What claim [seq] of [meId] changed, as [state] stands at [nowMs]. A rank or landmark
     * lost again to a later claim is not told, so "now" is true; land taken is, whoever holds it now. Null for a claim that does not count.
     */
    fun news(
        state: ClaimState,
        seq: Long,
        meId: String,
        nowMs: Long,
    ): RunNews? {
        val claim = state.claimsBySeq[seq]?.takeIf(state::counts) ?: return null
        val effect = state.effects[seq] ?: return null
        val rank = newRank(state, claim.acceptedAtMs, meId, nowMs)
        val landmarks = landmarksTaken(state, seq, claim.acceptedAtMs, meId)
        val taken =
            effect.takenFrom.entries
                .filter { it.key != meId && it.value >= TakenNotices.MIN_M2 }
                .maxByOrNull { it.value }
                ?.let { TakenFrom(it.key, it.value) }
        val told = (if (rank != null) 1 else 0) + (if (landmarks.isNotEmpty()) 1 else 0)
        return RunNews(rank, landmarks, taken.takeIf { told < MAX_NEWS })
    }

    /**
     * The rank the claim accepted at [atMs] brought [meId] to, when it is better than without the claim (or their
     * first, ahead of somebody who scored) and still theirs. A claim's steal bonus counts once its minute is over
     * ([Scoring]), so both standings are those of the next minute.
     */
    private fun newRank(
        state: ClaimState,
        atMs: Long,
        meId: String,
        nowMs: Long,
    ): Int? {
        val first = state.timeline.indexOfFirst { it.tMs == atMs }
        if (first < 0) return null
        val last = state.timeline.indexOfLast { it.tMs == atMs }
        val season = Season.of(atMs)
        val counted = (Math.floorDiv(atMs, MS_PER_MINUTE) + 1) * MS_PER_MINUTE

        fun scored(
            entries: Int,
            ms: Long,
        ): List<Standing> =
            Scoring.standings(state.timeline.take(entries), season, ms).rows.filter { it.shownTenths > 0 }

        fun List<Standing>.mine() = firstOrNull { it.playerId == meId }?.rank

        val after = scored(last + 1, counted)
        val rank = after.mine() ?: return null
        val before = scored(first, counted).mine()
        val better = if (before == null) after.any { it.rank > rank } else rank < before
        if (!better || Season.of(nowMs) != season) return null
        return rank.takeIf { scored(state.timeline.size, maxOf(nowMs, counted)).mine() == rank }
    }

    /** The landmarks claim [seq], accepted at [atMs], made [meId] a holder of, who was none before, and still is. */
    private fun landmarksTaken(
        state: ClaimState,
        seq: Long,
        atMs: Long,
        meId: String,
    ): List<String> =
        state.landmarkHolders.entries
            .filter { (id, holder) ->
                if (meId !in holder.owners || holder.sinceMs != atMs) return@filter false
                val holdings = state.history.landmarkHoldings(id)
                val before = holdings.getOrNull(holdings.lastIndex - 1)?.takeIf { it.untilSeq == seq }
                holdings.lastOrNull()?.fromSeq == seq && (before == null || meId !in before.owners)
            }.map { it.key }
}
