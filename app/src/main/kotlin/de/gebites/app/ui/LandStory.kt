package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.RunInfo
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.StoryHolderDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.LandGeometry
import de.gebites.core.score.AgingState
import de.gebites.core.story.ClaimFacts
import de.gebites.core.story.STORY_PREVIOUS_MAX
import de.gebites.core.story.componentAt
import de.gebites.core.story.groupOf
import de.gebites.core.territory.OwnerSet
import org.locationtech.jts.geom.MultiPolygon

/**
 * The story of a tapped piece of land: its [owners] since [sinceMs], the [run] that began their holding, the earlier
 * holders ([previous], newest first, and [moreEarlier] beyond them), and the [selection]: the part of that run's land
 * the holders still hold, around the point tapped.
 * [pending]: the land of my run not uploaded yet (a preview); the holders on the map then count as earlier ones.
 *
 * What the land earns, by the claim of the piece under the finger: its [aging] (rule 30; null when not known; in
 * history as of the minute the frame's claim shows from, with no next step told before [shownMs], the time shown), the [groupBonusPercent] of its [runners] (rule 31; 0 for solo land), and the steal bonus that claim paid
 * ([stealPoints], rule 32; the card does not say from whom).
 */
@Immutable
data class LandStoryUi(
    val owners: OwnerGroupUi,
    val sinceMs: Long,
    val run: StoryRunUi,
    val previous: List<StoryHolderUi>,
    val moreEarlier: Int,
    val selection: MultiPolygon,
    val pending: Boolean = false,
    val aging: AgingState? = null,
    val shownMs: Long? = null,
    val groupBonusPercent: Int = 0,
    val runners: Int = 1,
    val stealPoints: Double = 0.0,
)

/**
 * The run that took the land: its [claimer], when, the claim's area, the run "Open run" opens ([target]: my run saved
 * on this phone, else the run as the server knows it), and whether the claim was a run's loop closed by hand.
 */
@Immutable
data class StoryRunUi(
    val claimer: OwnerUi,
    val atMs: Long,
    /** Null when the claim's effect is not known here (the amount is not shown). */
    val claimM2: Double?,
    /** Null when the claim is not known here. */
    val target: RunTarget?,
    /** The claim closed the run's loop by hand (rule 21): the land its line back added. */
    val closedByHand: Boolean = false,
) {
    /** The id of my run saved on this phone, else null. */
    val myRunId: String? get() = (target as? RunTarget.Mine)?.id
}

/** An earlier holder of the land, from [fromMs] until [untilMs] (null: still on the map, under my pending run). */
@Immutable
data class StoryHolderUi(
    val owners: OwnerGroupUi,
    val fromMs: Long,
    val untilMs: Long?,
)

/**
 * The land's story as the server [told] it, with the claims [facts] and this phone's [runs] (which "Open run" opens).
 */
fun landStoryUi(
    told: LandStoryDto,
    facts: ClaimFacts,
    runs: List<RunInfo>,
    owners: Owners,
): LandStoryUi {
    val percent = told.agingPercent
    val since = told.agingSinceMs
    return LandStoryUi(
        owners = owners.resolveGroup(OwnerSet.of(told.owners)),
        sinceMs = told.sinceMs,
        run =
            StoryRunUi(
                claimer = owners.resolve(told.claimer),
                atMs = told.sinceMs,
                claimM2 = told.claimM2,
                target = runTargetOf(told, facts, runs, owners.meId),
                closedByHand = told.closedByHand,
            ),
        previous = told.previous.map { it.toUi(owners) },
        moreEarlier = told.moreEarlier,
        selection = LandGeometry.of(told.outline),
        aging =
            if (percent != null && since != null) {
                AgingState(percent, since, told.nextAgingPercent, told.nextAgingAtMs)
            } else {
                null
            },
        groupBonusPercent = told.groupBonusPercent,
        runners = told.runners,
        stealPoints = told.stealPoints,
    )
}

private fun StoryHolderDto.toUi(owners: Owners) =
    StoryHolderUi(owners.resolveGroup(OwnerSet.of(this.owners)), fromMs, untilMs)

/** The newest of my runs not uploaded yet ([pending], each with its land) that covers the point, with that part. */
private fun pendingAt(
    pending: List<Pair<RunInfo, MultiPolygon>>,
    lon: Double,
    lat: Double,
): Triple<RunInfo, MultiPolygon, MultiPolygon>? =
    pending
        .sortedByDescending { it.first.startedAtMs }
        .firstNotNullOfOrNull { (run, land) ->
            componentAt(land, lon, lat).takeUnless { it.isEmpty }?.let { Triple(run, land, it) }
        }

/**
 * My run that a tap at the point opens before the server is asked: my land it does not count yet ([pending]: my runs
 * not uploaded, or uploaded but not synced, each with its land), the newest that covers the point.
 */
fun pendingRunAt(
    pending: List<Pair<RunInfo, MultiPolygon>>,
    lon: Double,
    lat: Double,
): RunTarget? = pendingAt(pending, lon, lat)?.let { RunTarget.Mine(it.first.id) }

/**
 * The run whose detail a tap on land opens while the detail of [open] shows: the run that took the land for its
 * holders now, as the server [told] its story. Null when its claim is not known, or the holding came from the open
 * run's group with its runner among the holders (a partner's claim that made the open run's land shared): the open
 * run's own land opens nothing.
 */
fun runAt(
    told: LandStoryDto,
    facts: ClaimFacts,
    runs: List<RunInfo>,
    meId: String?,
    open: RunTarget? = null,
): RunTarget? {
    val claim = told.claimSeq?.let { facts.claimsBySeq[it] }
    if (claim != null && open != null && fromOpenGroup(claim, OwnerSet.of(told.owners), facts, open.id)) return null
    return runTargetOf(told, facts, runs, meId)
}

/** [claim] belongs to the group of a claim of run [runId], whose runner is among the [holders]. */
private fun fromOpenGroup(
    claim: ClaimDto,
    holders: OwnerSet,
    claims: ClaimFacts,
    runId: String,
): Boolean =
    claims.claims
        .filter { it.runId == runId && !it.closing && !it.retracted && it.seq !in claims.retracted }
        .any { own -> own.playerId in holders && claim.seq in groupOf(claims, own.seq) }

/** The run the server [told] of: my run when this phone has it ([runs]), else as the server knows it; null for none. */
private fun runTargetOf(
    told: LandStoryDto,
    facts: ClaimFacts,
    runs: List<RunInfo>,
    meId: String?,
): RunTarget? {
    // A run this phone did not hear of yet (or that is gone) has no detail
    val runId = told.runId?.takeIf { told.claimSeq in facts.claimsBySeq } ?: return null
    return if (told.claimer == meId && runs.any { it.id == runId }) RunTarget.Mine(runId) else RunTarget.Other(runId)
}

/**
 * The story of my newest run not uploaded yet ([pending], each with its land) that covers the point, or null; the
 * holders the server [told] of (null: nobody, or no answer) are the earlier ones.
 */
fun pendingStory(
    told: LandStoryDto?,
    owners: Owners,
    pending: List<Pair<RunInfo, MultiPolygon>>,
    lon: Double,
    lat: Double,
): LandStoryUi? {
    val me = owners.meId ?: return null
    val (run, land, selection) = pendingAt(pending, lon, lat) ?: return null
    // Who holds it now is still on the map, under my run
    val now = told?.let { StoryHolderUi(owners.resolveGroup(OwnerSet.of(it.owners)), it.sinceMs, null) }
    val earlier = listOfNotNull(now) + told?.previous.orEmpty().map { it.toUi(owners) }
    return LandStoryUi(
        owners = owners.resolveGroup(OwnerSet.solo(me)),
        sinceMs = run.endedAtMs,
        run = StoryRunUi(owners.resolve(me), run.startedAtMs, Areas.m2(land), RunTarget.Mine(run.id)),
        previous = earlier.take(STORY_PREVIOUS_MAX),
        moreEarlier = (earlier.size - STORY_PREVIOUS_MAX).coerceAtLeast(0) + (told?.moreEarlier ?: 0),
        selection = selection,
        pending = true,
    )
}
