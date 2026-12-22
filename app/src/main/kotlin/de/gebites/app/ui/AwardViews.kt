package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.story.AwardKind

private val AwardsCardShape = RoundedCornerShape(20.dp)

/** The most badges an award's row shows; its names say them all. */
private const val MAX_AWARD_BADGES = 3

/** The award's name. */
@get:StringRes
internal val AwardKind.title: Int
    get() =
        when (this) {
            AwardKind.BITE -> R.string.award_bite
            AwardKind.THIEF -> R.string.award_thief
            AwardKind.EXPLORER -> R.string.award_explorer
            AwardKind.GARDENER -> R.string.award_gardener
            AwardKind.LANDMARKS -> R.string.award_landmarks
            AwardKind.TEAM -> R.string.award_team
        }

/** What the award goes to, in "How it works". */
@get:StringRes
internal val AwardKind.help: Int
    get() =
        when (this) {
            AwardKind.BITE -> R.string.help_award_bite
            AwardKind.THIEF -> R.string.help_award_thief
            AwardKind.EXPLORER -> R.string.help_award_explorer
            AwardKind.GARDENER -> R.string.help_award_gardener
            AwardKind.LANDMARKS -> R.string.help_award_landmarks
            AwardKind.TEAM -> R.string.help_award_team
        }

@get:DrawableRes
internal val AwardKind.icon: Int
    get() =
        when (this) {
            AwardKind.BITE -> R.drawable.ic_award_bite
            AwardKind.THIEF -> R.drawable.ic_award_thief
            AwardKind.EXPLORER -> R.drawable.ic_award_explorer
            AwardKind.GARDENER -> R.drawable.ic_award_gardener
            AwardKind.LANDMARKS -> R.drawable.ic_award_landmarks
            AwardKind.TEAM -> R.drawable.ic_award_team
        }

/**
 * The awards of [recap] in a card, a row each, with an (i) that opens "How it works" at them ([onHow]); below them my
 * best place when I won none.
 */
@Composable
internal fun Awards(
    recap: SeasonRecapUi,
    onHow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, AwardsCardShape)
            .padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.awards_title),
                Modifier.weight(1f).semantics { heading() },
                style = boardText(16.sp, FontWeight.W900),
                color = colors.ink,
            )
            IconButton(onClick = onHow) {
                Icon(
                    painterResource(R.drawable.ic_help),
                    stringResource(R.string.awards_how),
                    Modifier.size(22.dp),
                    tint = colors.inkSecondary,
                )
            }
        }
        recap.awards.forEach { AwardRow(it, recap.nowMs) }
        recap.myBestAward?.let { best ->
            Text(
                stringResource(
                    R.string.award_my_best,
                    formatOrdinal(best.rank),
                    stringResource(best.kind.title),
                    if (best.kind == AwardKind.LANDMARKS) {
                        pluralStringResource(R.plurals.award_days, best.gap.toInt(), best.gap.toInt())
                    } else {
                        stringResource(R.string.recap_ha, formatHa(best.gap))
                    },
                    winnerNames(best.winners),
                ),
                Modifier.padding(horizontal = 16.dp),
                style = boardText(13.sp, FontWeight.W800),
                color = colors.inkSecondary,
            )
        }
    }
}

/** One award: its icon (on my pastel when I won it), its name, who won it, what with, and their badges. */
@Composable
private fun AwardRow(
    award: AwardUi,
    nowMs: Long,
) {
    val colors = LocalGebitesColors.current
    val me = award.winners.flatten().firstOrNull { it.isMe }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(me?.let { Color(it.color.pastel) } ?: colors.ground, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(award.kind.icon), contentDescription = null, Modifier.size(24.dp), tint = colors.ink)
        }
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(award.kind.title),
                style = boardText(12.sp, FontWeight.W800),
                color = colors.inkSecondary,
            )
            Text(winnerNames(award.winners), style = boardText(15.sp, FontWeight.W900), color = colors.ink)
            Text(awardLine(award, nowMs), style = boardText(13.sp, FontWeight.W700), color = colors.inkSecondary)
        }
        // The names beside them say "You" already: my badge without the word
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            award.winners
                .flatten()
                .distinctBy { it.id }
                .take(MAX_AWARD_BADGES)
                .forEach { OwnerBadge(it, label = false) }
        }
    }
}

/** What won [award]: "1,208 ha · Dec 10", "340 ha · most from Bob", "41 landmark days". */
@Composable
private fun awardLine(
    award: AwardUi,
    nowMs: Long,
): String {
    val ha = formatHa(award.value)
    val from = award.from
    return when (award.kind) {
        AwardKind.BITE -> {
            award.atMs?.let { stringResource(R.string.award_bite_line, ha, formatShortDay(it, nowMs)) }
                ?: stringResource(R.string.award_bite_tied, ha)
        }

        AwardKind.THIEF -> {
            when {
                from == null -> stringResource(R.string.award_thief_tied, ha)
                from.isMe -> stringResource(R.string.award_thief_line_you, ha)
                else -> stringResource(R.string.award_thief_line, ha, ownerName(from))
            }
        }

        AwardKind.EXPLORER -> {
            stringResource(R.string.award_explorer_line, ha)
        }

        AwardKind.GARDENER -> {
            stringResource(R.string.award_gardener_line, ha)
        }

        AwardKind.LANDMARKS -> {
            pluralStringResource(R.plurals.award_landmarks_line, award.value.toInt(), award.value.toInt())
        }

        AwardKind.TEAM -> {
            stringResource(R.string.award_team_line, ha)
        }
    }
}

/** The winners of an award: "Bob", "Bob and Cleo" on a tie, a pair as "You & Bob". */
@Composable
private fun winnerNames(winners: List<List<OwnerUi>>): String {
    val names =
        winners.map { w ->
            if (w.size == 2) {
                stringResource(R.string.award_pair, ownerName(w[0]), ownerName(w[1]))
            } else {
                ownerNames(w)
            }
        }
    val pairFormat = stringResource(R.string.names_pair)
    return joinNames(names) { a, b -> String.format(java.util.Locale.ROOT, pairFormat, a, b) }
}
