package de.gebites.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import de.gebites.app.R
import de.gebites.core.score.AgingState
import de.gebites.core.score.DECIMAL_POINTS_BELOW
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.score.shownTenths
import java.time.ZoneId
import java.util.Locale

/*
 * The texts of aging and the bonuses (rules 30 to 32) on the land story, the run's facts and the leaderboard: the
 * patterns come from the string resources ([ScoreStrings]), the logic stays here, so it can be checked without
 * Android.
 */

/**
 * The patterns of the texts below as the string resources hold them (`%1$s` and the like, `%%` for a percent sign);
 * [groupBonus] picks the plural for a number of runners. [you] names me, [namesPair] joins the last two names.
 */
@Immutable
class ScoreStrings(
    val agingSince: String,
    val agingNext: String,
    val groupBonus: (Int) -> String,
    val stealBonus: String,
    val stealBonusFrom: String,
    val land: String,
    val landAged: String,
    val group: String,
    val steal: String,
    val landmarks: String,
    val you: String,
    val namesPair: String,
)

/** The [ScoreStrings] of the app's resources. */
@Composable
fun scoreStrings(): ScoreStrings {
    val resources = LocalResources.current
    return ScoreStrings(
        agingSince = stringResource(R.string.aging_since),
        agingNext = stringResource(R.string.aging_next),
        groupBonus = { runners -> resources.getQuantityString(R.plurals.group_bonus_runners, runners) },
        stealBonus = stringResource(R.string.steal_bonus),
        stealBonusFrom = stringResource(R.string.steal_bonus_from),
        land = stringResource(R.string.breakdown_land),
        landAged = stringResource(R.string.breakdown_land_aged),
        group = stringResource(R.string.breakdown_group),
        steal = stringResource(R.string.breakdown_steal),
        landmarks = stringResource(R.string.breakdown_landmarks),
        you = stringResource(R.string.you),
        namesPair = stringResource(R.string.names_pair),
    )
}

private fun String.fill(vararg args: Any): String = String.format(Locale.ROOT, this, *args)

/**
 * Land's age as the land story says it (rule 30): "Aging: 75 % since Jan 6 · 50 % from Feb 5", at the floor
 * "Aging: 10 % since Mar 7". In history ([shownMs], the time shown) a next step before that time is left out.
 */
fun agingText(
    s: ScoreStrings,
    aging: AgingState,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    shownMs: Long? = null,
): String {
    val since = s.agingSince.fill(aging.percent, formatShortDay(aging.sinceMs, nowMs, zone))
    val nextPercent = aging.nextPercent
    val nextAt = aging.nextAtMs
    return if (nextPercent == null || nextAt == null || (shownMs != null && nextAt <= shownMs)) {
        since
    } else {
        s.agingNext.fill(since, nextPercent, formatShortDay(nextAt, nowMs, zone))
    }
}

/** The group bonus of co-owned land (rule 31): "Group bonus +10 % · 3 runners"; null when it earns none. */
fun groupBonusText(
    s: ScoreStrings,
    percent: Int,
    runners: Int,
): String? = if (percent <= 0) null else s.groupBonus(runners).fill(percent, runners)

/**
 * The steal bonus a claim paid (rule 32): "Steal bonus +12 from Ann" ([from]: the owners it was taken from, me as
 * "You", joined: "from Ann and Bob"), "Steal bonus +12" without them; null when it paid none as shown.
 */
fun stealBonusText(
    s: ScoreStrings,
    points: Double,
    from: List<OwnerUi> = emptyList(),
): String? {
    val tenths = shownTenths(points)
    if (tenths <= 0) return null
    val amount = formatPoints(tenths)
    if (from.isEmpty()) return s.stealBonus.fill(amount)
    val names = joinNames(from.map { it.name ?: s.you }) { a, b -> s.namesPair.fill(a, b) }
    return s.stealBonusFrom.fill(amount, names)
}

/**
 * A breakdown's part of [tenths] in the unit of its row's points ([rowTenths], see [ShownBreakdown]): one decimal
 * while the row shows one ("3.4"), else whole points with thousands separators ("1,284").
 */
fun formatPart(
    tenths: Long,
    rowTenths: Long,
): String =
    if (rowTenths < DECIMAL_POINTS_BELOW * 10L) {
        String.format(Locale.ENGLISH, "%d.%d", tenths / 10, tenths % 10)
    } else {
        String.format(Locale.ENGLISH, "%,d", tenths / 10)
    }

/**
 * The lines of a leaderboard row folded open: where its [rowTenths] points come from, adding up to them. Land always,
 * with what aging cost next to it ("Land 120 · aging −34"), then "Group bonus 12", "Steal bonus 3" and
 * "Landmarks 40" when they gave any.
 */
fun breakdownLines(
    s: ScoreStrings,
    breakdown: ShownBreakdown,
    rowTenths: Long,
): List<String> =
    buildList {
        val land = formatPart(breakdown.land, rowTenths)
        add(
            if (breakdown.agingCost > 0) {
                s.landAged.fill(land, formatPart(breakdown.agingCost, rowTenths))
            } else {
                s.land.fill(land)
            },
        )
        if (breakdown.groupBonus > 0) add(s.group.fill(formatPart(breakdown.groupBonus, rowTenths)))
        if (breakdown.stealBonus > 0) add(s.steal.fill(formatPart(breakdown.stealBonus, rowTenths)))
        if (breakdown.landmarks > 0) add(s.landmarks.fill(formatPart(breakdown.landmarks, rowTenths)))
    }
