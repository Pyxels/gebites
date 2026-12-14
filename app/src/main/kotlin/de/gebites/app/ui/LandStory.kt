package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.RunInfo
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Areas
import de.gebites.core.score.AgingState
import de.gebites.core.story.STORY_PREVIOUS_MAX
import de.gebites.core.story.componentAt
import de.gebites.core.story.foldBriefHoldings
import de.gebites.core.story.groupOf
import de.gebites.core.story.landStoryOf
import de.gebites.core.territory.Holding
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import org.locationtech.jts.geom.MultiPolygon

/**
 * The story of a tapped piece of land: its [owners] since [sinceMs], the [run] that began their holding, the earlier
 * holders ([previous], newest first, and [moreEarlier] beyond them), and the [selection]: the part of that run's land
 * the holders still hold, around the point tapped.
 * [pending]: the land of my run not uploaded yet (a preview); the holders on the map then count as earlier ones.
 *
 * What the land earns, by the claim of the piece under the finger: its [aging] (rule 30; null when not known; in
 * history as of the minute the frame's claim shows from, with no next step told before [shownMs], the time shown), the [groupBonusPercent] of its [runners] (rule 31; 0 for solo land), and the steal bonus that claim paid
 * ([stealPoints], rule 32) for the land it took from [stealFrom] (most first).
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
    val stealFrom: List<OwnerUi> = emptyList(),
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
 * The story of the point ([lon], [lat]) from its [holdings] (see [de.gebites.core.territory.WorldHistory.pointHistory]),
 * with the claims of [claims], this phone's [runs] and the land [shown] on the map; null when nobody holds the point.
 * The land of my runs not uploaded yet ([pending], each with its claim) comes first: the newest that covers the point.
 * The claim told of is that of the piece under the finger, and the land's age is that at [atMs] (none without).
 */
fun buildLandStory(
    holdings: List<Holding>,
    claims: ClaimState,
    runs: List<RunInfo>,
    owners: Owners,
    shown: Territory,
    lon: Double,
    lat: Double,
    pending: List<Pair<RunInfo, MultiPolygon>> = emptyList(),
    atMs: Long? = null,
): LandStoryUi? {
    pendingStory(holdings, owners, pending, lon, lat)?.let { return it }
    val story = landStoryOf(holdings, claims, shown, lon, lat, atMs) ?: return null
    val claim = story.claim
    return LandStoryUi(
        owners = owners.resolveGroup(story.owners),
        sinceMs = story.sinceMs,
        run =
            StoryRunUi(
                claimer = owners.resolve(story.claimer),
                atMs = story.sinceMs,
                claimM2 = story.claimM2,
                target = claim?.let { runTargetOf(it, runs, owners.meId) },
                closedByHand = story.closedByHand,
            ),
        previous = story.previous.map { StoryHolderUi(owners.resolveGroup(it.owners), it.fromMs, it.untilMs) },
        moreEarlier = story.moreEarlier,
        selection = story.selection,
        aging = story.aging,
        groupBonusPercent = story.groupBonusPercent,
        runners = story.runners,
        stealPoints = story.stealPoints,
        stealFrom = story.stealFrom.map(owners::resolve),
    )
}

/**
 * The run whose detail a tap on land opens while the detail of [open] shows: the run that took the land for its
 * holders now ([holdings] of the point, see [buildLandStory]), as the land story names it. My land the claim log does
 * not have yet ([pending]: my runs not uploaded, or uploaded but not synced, each with its land) comes first: the newest
 * that covers the point. Null when nobody holds the point, its claim is not known, or the holding came from the open
 * run's group with its runner among the holders (a partner's claim that made the open run's land shared): the open
 * run's own land opens nothing.
 */
fun runAt(
    holdings: List<Holding>,
    claims: ClaimState,
    runs: List<RunInfo>,
    meId: String?,
    lon: Double,
    lat: Double,
    pending: List<Pair<RunInfo, MultiPolygon>> = emptyList(),
    open: RunTarget? = null,
): RunTarget? {
    pending
        .sortedByDescending { it.first.startedAtMs }
        .firstOrNull { (_, land) -> !componentAt(land, lon, lat).isEmpty }
        ?.let { return RunTarget.Mine(it.first.id) }
    val current = foldBriefHoldings(holdings).lastOrNull() ?: return null
    val claim = claims.claimsBySeq[current.fromSeq] ?: return null
    if (open != null && fromOpenGroup(claim, current.owners, claims, open.id)) return null
    return runTargetOf(claim, runs, meId)
}

/** [claim] belongs to the group of a claim of run [runId], whose runner is among the [holders]. */
private fun fromOpenGroup(
    claim: ClaimDto,
    holders: OwnerSet,
    claims: ClaimState,
    runId: String,
): Boolean =
    claims.claims
        .filter { it.runId == runId && !it.closing && !it.retracted && it.seq !in claims.retracted }
        .any { own -> own.playerId in holders && claim.seq in groupOf(claims, own.seq) }

/** The run of [claim]: my run when this phone has it ([runs]), else the run as the server knows it. */
private fun runTargetOf(
    claim: ClaimDto,
    runs: List<RunInfo>,
    meId: String?,
): RunTarget =
    if (claim.playerId == meId && runs.any { it.id == claim.runId }) {
        RunTarget.Mine(claim.runId)
    } else {
        RunTarget.Other(claim.runId)
    }

/** The story of my newest pending run whose land covers the point, or null. */
private fun pendingStory(
    holdings: List<Holding>,
    owners: Owners,
    pending: List<Pair<RunInfo, MultiPolygon>>,
    lon: Double,
    lat: Double,
): LandStoryUi? {
    val me = owners.meId ?: return null
    val (run, land, selection) =
        pending
            .sortedByDescending { it.first.startedAtMs }
            .firstNotNullOfOrNull { (run, land) ->
                componentAt(land, lon, lat).takeUnless { it.isEmpty }?.let { Triple(run, land, it) }
            } ?: return null
    val earlier = foldBriefHoldings(holdings).asReversed()
    return LandStoryUi(
        owners = owners.resolveGroup(OwnerSet.solo(me)),
        sinceMs = run.endedAtMs,
        run = StoryRunUi(owners.resolve(me), run.startedAtMs, Areas.m2(land), RunTarget.Mine(run.id)),
        previous =
            earlier.take(STORY_PREVIOUS_MAX).map {
                StoryHolderUi(owners.resolveGroup(it.owners), it.fromMs, it.untilMs)
            },
        moreEarlier = (earlier.size - STORY_PREVIOUS_MAX).coerceAtLeast(0),
        selection = selection,
        pending = true,
    )
}
