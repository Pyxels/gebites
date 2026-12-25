package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.flatShadow
import de.gebites.core.story.AwardKind
import de.gebites.core.story.AwardUnit
import java.util.Locale

private val AwardsCardShape = RoundedCornerShape(20.dp)

private val MyAwardShape = RoundedCornerShape(16.dp)

/** Below this width of my awards (a 320 dp screen) "1,208 ha" in half of it needs a smaller number. */
private val NARROW_AWARDS = 300.dp

/** The most colours a medal is split into; the names beside it say all its winners. */
private const val MAX_MEDAL_COLORS = 3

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
            AwardKind.CIRCLE -> R.string.award_circle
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
            AwardKind.CIRCLE -> R.string.help_award_circle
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
            AwardKind.CIRCLE -> R.drawable.ic_award_circle
            AwardKind.TEAM -> R.drawable.ic_award_team
        }

/**
 * The awards of [recap]: first mine as cards on my colour, or my best place when I won none, then who won the others,
 * a row each. The (i) opens "How it works" at them ([onHow]).
 */
@Composable
internal fun Awards(
    recap: SeasonRecapUi,
    onHow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val (mine, rest) = recap.awards.partition { a -> a.winners.flatten().any { it.isMe } }
    val best = recap.myBestAward?.takeIf { mine.isEmpty() }
    val me = best?.me ?: mine.firstNotNullOfOrNull { a -> a.winners.flatten().firstOrNull { it.isMe } }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (me != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .flatShadow(3.dp, colors.ink.copy(alpha = 0.10f), AwardsCardShape)
                    .background(Color(me.color.pastel), AwardsCardShape)
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            ) {
                AwardsHeader(
                    if (best != null) {
                        stringResource(R.string.award_best_title)
                    } else {
                        pluralStringResource(R.plurals.awards_won, mine.size, mine.size)
                    },
                    onHow,
                    Modifier.padding(start = 6.dp),
                    tint = colors.ink,
                )
                if (best != null) BestPlace(best) else MyAwards(mine, recap.nowMs)
            }
        }
        if (rest.isNotEmpty()) {
            val title =
                when {
                    me == null -> R.string.awards_title
                    best != null -> R.string.awards_who
                    else -> R.string.awards_rest
                }
            Column(
                Modifier
                    .fillMaxWidth()
                    .boardCard(colors, AwardsCardShape)
                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            ) {
                AwardsHeader(stringResource(title), onHow.takeIf { me == null })
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { rest.forEach { AwardRow(it) } }
            }
        }
    }
}

/** The title of a part of the awards, with an (i) when it has an [onHow]. */
@Composable
private fun AwardsHeader(
    title: String,
    onHow: (() -> Unit)?,
    modifier: Modifier = Modifier,
    tint: Color = LocalGebitesColors.current.inkSecondary,
) {
    Row(modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            style = boardText(16.sp, FontWeight.W900),
            color = LocalGebitesColors.current.ink,
        )
        if (onHow != null) {
            IconButton(onClick = onHow, Modifier.offset(x = 8.dp)) {
                Icon(
                    painterResource(R.drawable.ic_help),
                    stringResource(R.string.awards_how),
                    Modifier.size(22.dp),
                    tint = tint,
                )
            }
        }
    }
}

/** The awards I won, two in a row in equal heights; the last of an odd number, and all with large fonts, in full width. */
@Composable
private fun MyAwards(
    awards: List<AwardUi>,
    nowMs: Long,
) {
    val perRow = if (LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE) 1 else 2
    BoxWithConstraints {
        val narrow = maxWidth < NARROW_AWARDS
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            awards.chunked(perRow).forEach { row ->
                if (row.size == 1) MyAwardWide(row[0], nowMs, narrow) else MyAwardPair(row, nowMs, narrow)
            }
        }
    }
}

/** An award of mine in the full width, its medal beside the text. */
@Composable
private fun MyAwardWide(
    award: AwardUi,
    nowMs: Long,
    narrow: Boolean,
) {
    Row(
        Modifier.myAwardCard(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WonMedal(award)
        MyAwardText(award, nowMs, narrow, Modifier.weight(1f))
    }
}

/** Two awards of mine side by side in equal heights, each medal above its text. */
@Composable
private fun MyAwardPair(
    awards: List<AwardUi>,
    nowMs: Long,
    narrow: Boolean,
) {
    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        awards.forEach { award ->
            Column(
                Modifier.weight(1f).fillMaxHeight().myAwardCard(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WonMedal(award)
                MyAwardText(award, nowMs, narrow)
            }
        }
    }
}

/** A white card on my colour, read out as one. */
@Composable
private fun Modifier.myAwardCard(): Modifier =
    fillMaxWidth()
        .background(LocalGebitesColors.current.surface, MyAwardShape)
        .padding(14.dp)
        .semantics(mergeDescendants = true) {}

/** What won me [award] in large (less so on a [narrow] screen), its name, and with whom or what for. */
@Composable
private fun MyAwardText(
    award: AwardUi,
    nowMs: Long,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(modifier) {
        Text(
            buildAnnotatedString {
                append(awardNumber(award.kind, award.value))
                withStyle(SpanStyle(fontSize = if (narrow) 14.sp else 17.sp)) {
                    append(" " + awardUnit(award.kind, award.value))
                }
            },
            style = boardText(if (narrow) 24.sp else 30.sp, FontWeight.W900),
            color = colors.ink,
        )
        Text(stringResource(award.kind.title), style = boardText(15.sp, FontWeight.W900), color = colors.ink)
        Text(myAwardDetail(award, nowMs), style = boardText(13.sp, FontWeight.W700), color = colors.inkSecondary)
    }
}

/** My best place in an award I did not win, with the winners' value and mine as bars. */
@Composable
private fun BestPlace(best: AwardPlaceUi) {
    val colors = LocalGebitesColors.current
    val names = winnerNames(best.winners)
    Column(Modifier.myAwardCard(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Medal(best.kind, best.winners)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(
                        R.string.award_best_place,
                        formatOrdinal(best.rank),
                        stringResource(best.kind.title),
                    ),
                    style = boardText(16.sp, FontWeight.W900),
                    color = colors.ink,
                )
                Text(
                    stringResource(
                        R.string.award_best_behind,
                        awardNumber(best.kind, best.gap),
                        awardUnit(best.kind, best.gap),
                        names,
                    ),
                    style = boardText(13.sp, FontWeight.W700),
                    color = colors.inkSecondary,
                )
            }
        }
        val winner = best.winners.first().first()
        AwardBar(names, awardAmount(best.kind, best.best), 1f, winner)
        AwardBar(
            if (best.kind == AwardKind.TEAM) stringResource(R.string.award_your_team) else ownerName(best.me),
            awardAmount(best.kind, best.mine),
            (best.mine / best.best).toFloat(),
            best.me,
        )
    }
}

/** A named value over a bar in [owner]'s colour, [share] of the full width. */
@Composable
private fun AwardBar(
    name: String,
    value: String,
    share: Float,
    owner: OwnerUi,
) {
    val colors = LocalGebitesColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(name, Modifier.weight(1f), style = boardText(15.sp, FontWeight.W800), color = colors.ink)
            Text(value, style = boardText(15.sp, FontWeight.W800), color = colors.ink)
        }
        Box(Modifier.fillMaxWidth().height(14.dp).background(colors.ground, CircleShape)) {
            Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(Color(owner.color.base), CircleShape))
        }
    }
}

/** An award others won: its medal, its name, who won it and what with. */
@Composable
private fun AwardRow(award: AwardUi) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Medal(award.kind, award.winners)
        val value = awardAmount(award.kind, award.value)
        // With large fonts the value goes under the names, which then keep the width
        val stacked = LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(award.kind.title),
                style = boardText(12.sp, FontWeight.W800),
                color = colors.inkSecondary,
            )
            Text(winnerNames(award.winners), style = boardText(15.sp, FontWeight.W900), color = colors.ink)
            if (stacked) Text(value, style = boardText(15.sp, FontWeight.W800), color = colors.ink)
        }
        if (!stacked) Text(value, style = boardText(15.sp, FontWeight.W900), color = colors.ink)
    }
}

/** The colours of a medal: its winners', the first [MAX_MEDAL_COLORS]. */
private fun medalOwners(winners: List<List<OwnerUi>>): List<OwnerUi> =
    winners.flatten().distinctBy { it.id }.take(MAX_MEDAL_COLORS)

/** The [owners]' pastels side by side in equal, sharp bands. */
private fun medalFill(owners: List<OwnerUi>): Brush {
    val stops =
        owners.flatMapIndexed { i, o ->
            val color = Color(o.color.pastel)
            listOf(i / owners.size.toFloat() to color, (i + 1) / owners.size.toFloat() to color)
        }
    return Brush.linearGradient(*stops.toTypedArray())
}

/** An award's medal in its [winners]' colours, split when they share it. */
@Composable
private fun Medal(
    kind: AwardKind,
    winners: List<List<OwnerUi>>,
) {
    Box(
        Modifier.size(40.dp).background(medalFill(medalOwners(winners)), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(kind.icon),
            contentDescription = null,
            Modifier.size(24.dp),
            tint = LocalGebitesColors.current.ink,
        )
    }
}

/** The medal of an [award] of mine: larger, with a ring in my colour and ribbons in its winners' colours. */
@Composable
internal fun WonMedal(award: AwardUi) {
    val colors = LocalGebitesColors.current
    val owners = medalOwners(award.winners)
    val left = Color(owners.first().color.base)
    val right = Color(owners.last().color.base)
    Box(
        Modifier.size(64.dp, 80.dp).drawBehind {
            ribbon(left, RIBBON_LEFT)
            ribbon(right, RIBBON_RIGHT)
        },
    ) {
        Box(
            Modifier
                .size(64.dp)
                .flatShadow(3.dp, colors.ink.copy(alpha = 0.25f), CircleShape)
                .background(medalFill(owners), CircleShape)
                .border(4.dp, left, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(award.kind.icon), contentDescription = null, Modifier.size(32.dp), tint = colors.ink)
        }
    }
}

/** The two ribbons under a 64 x 80 dp medal, their corners in dp. */
private val RIBBON_LEFT = listOf(17f to 47f, 32f to 47f, 26f to 78.5f, 19f to 72f, 10f to 75f)
private val RIBBON_RIGHT = listOf(32f to 47f, 47f to 47f, 54f to 75f, 45f to 72f, 38f to 78.5f)

private fun DrawScope.ribbon(
    color: Color,
    corners: List<Pair<Float, Float>>,
) {
    val path = Path()
    corners.forEachIndexed { i, (x, y) ->
        if (i == 0) path.moveTo(x.dp.toPx(), y.dp.toPx()) else path.lineTo(x.dp.toPx(), y.dp.toPx())
    }
    path.close()
    drawPath(path, color)
}

/** [value] of an award of [kind] without its unit: "1,208" (ha), "41" (days) or "39.1" (percent). */
internal fun awardNumber(
    kind: AwardKind,
    value: Double,
): String =
    when (kind.unit) {
        AwardUnit.M2 -> formatHa(value)
        AwardUnit.DAYS -> value.toInt().toString()
        AwardUnit.PERCENT -> String.format(Locale.ENGLISH, "%.1f", value)
    }

@Composable
private fun awardUnit(
    kind: AwardKind,
    value: Double,
): String =
    when (kind.unit) {
        AwardUnit.M2 -> stringResource(R.string.award_ha)
        AwardUnit.DAYS -> pluralStringResource(R.plurals.award_days, value.toInt())
        AwardUnit.PERCENT -> stringResource(R.string.award_percent)
    }

/** "340 ha", "41 days", "39.1 %". */
@Composable
internal fun awardAmount(
    kind: AwardKind,
    value: Double,
): String = awardNumber(kind, value) + " " + awardUnit(kind, value)

/**
 * The line under an [award] of mine: whom I won it with or share it with ("with Lena", "shared with Bob and Cleo"),
 * else what it counts ("Nov 9", "most from Lena", "new land").
 */
@Composable
private fun myAwardDetail(
    award: AwardUi,
    nowMs: Long,
): String {
    val (partners, others) = awardCompany(award.winners)
    val parts =
        listOfNotNull(
            partners.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.award_with, ownerNames(it)) },
            others.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.award_shared, winnerNames(it)) },
        )
    if (parts.isNotEmpty()) return parts.joinToString(" · ")
    return when (award.kind) {
        AwardKind.BITE -> {
            award.atMs?.let { formatShortDay(it, nowMs) } ?: stringResource(R.string.award_bite_detail)
        }

        AwardKind.THIEF -> {
            award.from?.let { stringResource(R.string.award_thief_from, ownerName(it)) }
                ?: stringResource(R.string.award_thief_detail)
        }

        AwardKind.EXPLORER -> {
            stringResource(R.string.award_explorer_detail)
        }

        AwardKind.GARDENER -> {
            stringResource(R.string.award_gardener_detail)
        }

        AwardKind.CIRCLE -> {
            stringResource(R.string.award_circle_detail)
        }

        AwardKind.LANDMARKS, AwardKind.TEAM -> {
            stringResource(R.string.award_landmarks_detail)
        }
    }
}

/** The winners of an award: "Bob", "Bob and Cleo" on a tie, a pair as "You & Bob". */
@Composable
internal fun winnerNames(winners: List<List<OwnerUi>>): String {
    val names =
        winners.map { w ->
            if (w.size == 2) {
                stringResource(R.string.award_pair, ownerName(w[0]), ownerName(w[1]))
            } else {
                ownerNames(w)
            }
        }
    val pairFormat = stringResource(R.string.names_pair)
    return joinNames(names) { a, b -> String.format(Locale.ROOT, pairFormat, a, b) }
}
