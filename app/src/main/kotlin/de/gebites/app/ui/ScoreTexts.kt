package de.gebites.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import de.gebites.app.R
import de.gebites.app.ui.theme.Effect
import de.gebites.core.score.AgingState
import de.gebites.core.score.DECIMAL_POINTS_BELOW
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.score.shownTenths
import java.time.ZoneId
import java.util.Locale

/*
 * The texts of aging and the bonuses (rules 30 to 32) on the land story, the run's facts and the leaderboard: chips
 * ([EffectUi], Look "Effects") and the leaderboard's lines with their numbers coloured. The patterns come from the
 * string resources ([ScoreStrings]), the logic stays here, so it can be checked without Android.
 */

/**
 * The patterns of the texts below as the string resources hold them (`%1$s` and the like, `%%` for a percent sign);
 * [runners] picks the plural for a number of runners.
 */
@Immutable
class ScoreStrings(
    val aged: String,
    val agedNext: String,
    val group: String,
    val runners: (Int) -> String,
    val steal: String,
    val land: String,
    val landAged: String,
    val agedPart: String,
    val bonusPart: String,
    val groupLine: String,
    val stealLine: String,
    val landmarks: String,
)

/** The [ScoreStrings] of the app's resources. */
@Composable
fun scoreStrings(): ScoreStrings {
    val resources = LocalResources.current
    return ScoreStrings(
        aged = stringResource(R.string.effect_aged),
        agedNext = stringResource(R.string.effect_aged_next),
        group = stringResource(R.string.effect_group),
        runners = { runners -> resources.getQuantityString(R.plurals.effect_runners, runners) },
        steal = stringResource(R.string.effect_steal),
        land = stringResource(R.string.breakdown_land),
        landAged = stringResource(R.string.breakdown_land_aged),
        agedPart = stringResource(R.string.breakdown_aged),
        bonusPart = stringResource(R.string.breakdown_bonus),
        groupLine = stringResource(R.string.breakdown_group),
        stealLine = stringResource(R.string.breakdown_steal),
        landmarks = stringResource(R.string.breakdown_landmarks),
    )
}

private fun String.fill(vararg args: Any): String = String.format(Locale.ROOT, this, *args)

/**
 * An effect as a chip ([de.gebites.app.ui.theme.EffectChip]): its [label], and [detail] after it in small grey; without
 * a label the detail alone (fresh land, when its aging begins).
 */
@Immutable
data class EffectUi(
    val effect: Effect,
    val label: String?,
    val detail: String? = null,
)

/**
 * Land's age as a chip (rule 30): what aging takes, "−25 % aged" (it earns 75 %), with the next step, "−50 % from
 * Feb 5"; at the floor no next step. Fresh land, earning in full, has no chip, only the first step in grey,
 * "−25 % from Feb 5". In history ([shownMs], the time shown) a next step before that time is left out; null when
 * there is then nothing to say.
 */
fun agingEffect(
    s: ScoreStrings,
    aging: AgingState,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    shownMs: Long? = null,
): EffectUi? {
    val nextPercent = aging.nextPercent
    val nextAt = aging.nextAtMs
    val next =
        if (nextPercent == null || nextAt == null || (shownMs != null && nextAt <= shownMs)) {
            null
        } else {
            s.agedNext.fill(FULL_PERCENT - nextPercent, formatShortDay(nextAt, nowMs, zone))
        }
    if (aging.percent >= FULL_PERCENT) return next?.let { EffectUi(Effect.AGING, null, it) }
    return EffectUi(Effect.AGING, s.aged.fill(FULL_PERCENT - aging.percent), next)
}

private const val FULL_PERCENT = 100

/** The group bonus of co-owned land as a chip (rule 31): "+10 % group" with "3 runners"; null when it earns none. */
fun groupEffect(
    s: ScoreStrings,
    percent: Int,
    runners: Int,
): EffectUi? =
    if (percent <=
        0
    ) {
        null
    } else {
        EffectUi(Effect.BONUS, s.group.fill(percent), s.runners(runners).fill(runners))
    }

/** The steal bonus a claim paid as a chip (rule 32): "+12 steal"; null when it paid none as shown. */
fun stealEffect(
    s: ScoreStrings,
    points: Double,
): EffectUi? {
    val tenths = shownTenths(points)
    return if (tenths <= 0) null else EffectUi(Effect.BONUS, s.steal.fill(formatPoints(tenths)))
}

/** A piece of a line, coloured as its [effect] when it has one. */
@Immutable
data class TextPart(
    val text: String,
    val effect: Effect? = null,
)

private val ARG = Regex("%(\\d+)\\\$s")

/** [pattern] with its `%1$s` and the like as [args], cut into parts there so each can keep its colour. */
internal fun partsOf(
    pattern: String,
    vararg args: TextPart,
): List<TextPart> =
    buildList {
        var at = 0

        fun text(until: Int) {
            if (until > at) add(TextPart(pattern.substring(at, until).replace("%%", "%")))
        }
        ARG.findAll(pattern).forEach { m ->
            text(m.range.first)
            add(args[m.groupValues[1].toInt() - 1])
            at = m.range.last + 1
        }
        text(pattern.length)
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
 * One line of a leaderboard row folded open: its [label] (with what aging cost next to it in amber, for land) and its
 * [value] in points, which the row shows right-aligned under its points so the lines add up in a column.
 */
@Immutable
data class BreakdownLine(
    val label: List<TextPart>,
    val value: TextPart,
)

/**
 * The lines of a leaderboard row folded open: where its [rowTenths] points come from, adding up to them. Land always,
 * with what aging cost next to its label in amber ("Land · −34 aged" | "120"), then "Group bonus" | "+12" and "Steal
 * bonus" | "+3" with their numbers in green, and "Landmarks" | "40", when they gave any.
 */
fun breakdownLines(
    s: ScoreStrings,
    breakdown: ShownBreakdown,
    rowTenths: Long,
): List<BreakdownLine> =
    buildList {
        val land = TextPart(formatPart(breakdown.land, rowTenths))
        add(
            if (breakdown.agingCost > 0) {
                val cost = s.agedPart.fill(formatPart(breakdown.agingCost, rowTenths))
                BreakdownLine(partsOf(s.landAged, TextPart(cost, Effect.AGING)), land)
            } else {
                BreakdownLine(listOf(TextPart(s.land)), land)
            },
        )

        fun bonus(
            line: String,
            tenths: Long,
        ) {
            if (tenths > 0) {
                add(
                    BreakdownLine(
                        listOf(TextPart(line)),
                        TextPart(s.bonusPart.fill(formatPart(tenths, rowTenths)), Effect.BONUS),
                    ),
                )
            }
        }
        bonus(s.groupLine, breakdown.groupBonus)
        bonus(s.stealLine, breakdown.stealBonus)
        if (breakdown.landmarks > 0) {
            add(BreakdownLine(listOf(TextPart(s.landmarks)), TextPart(formatPart(breakdown.landmarks, rowTenths))))
        }
    }
