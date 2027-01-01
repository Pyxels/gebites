package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.story.AwardKind
import de.gebites.core.story.AwardUnit
import java.util.Locale

private val MyAwardShape = RoundedCornerShape(26.dp)

/** Below this width of my awards (a 320 dp screen) "1,208 ha" in half of it needs a smaller number. */
private val NARROW_AWARDS = 319.dp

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
 * The awards of [recap]: first mine as cards in my colour, or my best place when I won none, then who won the others,
 * a row each. The (?) opens "How it works" at them ([onHow]).
 */
@Composable
internal fun Awards(
    recap: SeasonRecapUi,
    onHow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (mine, rest) = recap.awards.partition { a -> a.winners.flatten().any { it.isMe } }
    val best = recap.myBestAward?.takeIf { mine.isEmpty() }
    val me = best?.me ?: mine.firstNotNullOfOrNull { a -> a.winners.flatten().firstOrNull { it.isMe } }
    Column(modifier.fillMaxWidth()) {
        if (me != null) {
            AwardsHeader(
                if (best != null) {
                    stringResource(R.string.award_best_title)
                } else {
                    pluralStringResource(R.plurals.awards_won, mine.size, mine.size)
                },
                onHow,
            )
            if (best != null) BestPlace(best) else MyAwards(mine, me, recap.nowMs)
        }
        if (rest.isNotEmpty()) {
            val title =
                when {
                    me == null -> R.string.awards_title
                    best != null -> R.string.awards_who
                    else -> R.string.awards_rest
                }
            AwardsHeader(stringResource(title), onHow.takeIf { me == null })
            rest.forEachIndexed { i, award ->
                if (i > 0) BlockDivider()
                AwardRow(award)
            }
        }
    }
}

/** The award given by hand: a card in its winner's colour with what it is for, who won it and the runners-up. */
@Composable
internal fun SpecialAward(
    award: SpecialAwardUi,
    modifier: Modifier = Modifier,
) {
    val ink = LocalGebitesColors.current.ink
    Column(modifier.fillMaxWidth()) {
        AwardsHeader(stringResource(R.string.award_special), null)
        Row(
            Modifier.myAwardCard(award.winner),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WonMedal(R.drawable.ic_award_special, listOf(listOf(award.winner)))
            Column(Modifier.weight(1f)) {
                Text(award.title, style = boardText(15.sp, FontWeight.W700), color = ink)
                Text(ownerName(award.winner), style = boardText(24.sp, FontWeight.W900), color = ink)
                Text(award.text, style = boardText(15.sp, FontWeight.W600), color = ink)
                if (award.runnersUp.isNotEmpty()) {
                    Text(
                        pluralStringResource(
                            R.plurals.award_runners_up,
                            award.runnersUp.size,
                            ownerNames(award.runnersUp),
                        ),
                        Modifier.padding(top = 6.dp),
                        style = boardText(13.sp, FontWeight.W600),
                        color = ink,
                    )
                }
            }
        }
    }
}

/** The title of a part of the awards, with a (?) when it has an [onHow]. */
@Composable
private fun AwardsHeader(
    title: String,
    onHow: (() -> Unit)?,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.padding(top = RECAP_GAP).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RecapHeading(title, Modifier.weight(1f))
        if (onHow != null) {
            val how = stringResource(R.string.awards_how)
            Box(
                // The circle ends with the cards below, its room to tap reaches past them
                Modifier
                    .offset(x = 11.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onHow)
                    .semantics { contentDescription = how },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.circleAround(26.dp).background(colors.divider, CircleShape), Alignment.Center) {
                    Text(
                        "?",
                        Modifier.clearAndSetSemantics {},
                        style = boardText(14.sp, FontWeight.W800),
                        color = colors.inkSecondary,
                    )
                }
            }
        }
    }
}

/** The awards I won, two in a row in equal heights; the last of an odd number, and all with large fonts, in full width. */
@Composable
private fun MyAwards(
    awards: List<AwardUi>,
    me: OwnerUi,
    nowMs: Long,
) {
    val perRow = if (LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE) 1 else 2
    BoxWithConstraints {
        val narrow = maxWidth < NARROW_AWARDS
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            awards.chunked(perRow).forEach { row ->
                if (row.size == 1) MyAwardWide(row[0], me, nowMs, narrow) else MyAwardPair(row, me, nowMs, narrow)
            }
        }
    }
}

/** An award of mine in the full width, its medal beside the text. */
@Composable
private fun MyAwardWide(
    award: AwardUi,
    me: OwnerUi,
    nowMs: Long,
    narrow: Boolean,
) {
    Row(
        Modifier.myAwardCard(me),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WonMedal(award.kind.icon, award.winners)
        MyAwardText(award, nowMs, narrow, Modifier.weight(1f))
    }
}

/** Two awards of mine side by side in equal heights, each medal above its text. */
@Composable
private fun MyAwardPair(
    awards: List<AwardUi>,
    me: OwnerUi,
    nowMs: Long,
    narrow: Boolean,
) {
    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        awards.forEach { award ->
            Column(
                Modifier.weight(1f).fillMaxHeight().myAwardCard(me),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WonMedal(award.kind.icon, award.winners)
                MyAwardText(award, nowMs, narrow)
            }
        }
    }
}

/** A card in my colour ([me]), paler to its lower end, read out as one. */
private fun Modifier.myAwardCard(me: OwnerUi): Modifier {
    val pastel = Color(me.color.pastel)
    return fillMaxWidth()
        .background(CardBrush(pastel, lerp(Color.White, pastel, 0.4f)), MyAwardShape)
        .padding(16.dp)
        .semantics(mergeDescendants = true) {}
}

/** From [from] at the top to [to] at the bottom, slightly to the right (CSS's 160 degrees). */
private data class CardBrush(
    val from: Color,
    val to: Color,
) : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val (x, y) = 0.342f to 0.94f
        val half = Offset(x, y) * ((size.width * x + size.height * y) / 2)
        return LinearGradientShader(size.center - half, size.center + half, listOf(from, to))
    }
}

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
        LightAmount(
            awardNumber(award.kind, award.value),
            awardUnit(award.kind, award.value),
            if (narrow) 34.sp else 42.sp,
        )
        Text(stringResource(award.kind.title), style = boardText(17.sp, FontWeight.W900), color = colors.ink)
        Text(myAwardDetail(award, nowMs), style = boardText(13.sp, FontWeight.W600), color = colors.ink)
    }
}

/** My best place in an award I did not win, with the winners' value and mine as bars. */
@Composable
private fun BestPlace(best: AwardPlaceUi) {
    val colors = LocalGebitesColors.current
    val names = winnerNames(best.winners)
    Column(Modifier.myAwardCard(best.me), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Medal(best.kind, best.winners)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(
                        R.string.award_best_place,
                        formatOrdinal(best.rank),
                        stringResource(best.kind.title),
                    ),
                    style = boardText(17.sp, FontWeight.W900),
                    color = colors.ink,
                )
                Text(
                    stringResource(
                        R.string.award_best_behind,
                        awardNumber(best.kind, best.gap),
                        awardUnit(best.kind, best.gap),
                        names,
                    ),
                    style = boardText(13.sp, FontWeight.W600),
                    color = colors.ink,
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BarLabel(name, value)
        Box(Modifier.fillMaxWidth().height(7.dp).background(colors.surface.copy(alpha = 0.6f), CircleShape)) {
            Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(Color(owner.color.base), CircleShape))
        }
    }
}

/** A name (in bold when it [isMine]) and, at the end, its value, over a bar. */
@Composable
internal fun BarLabel(
    name: String,
    value: String,
    isMine: Boolean = false,
) {
    val ink = LocalGebitesColors.current.ink
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val weight = if (isMine) FontWeight.W800 else FontWeight.W600
        Text(name, Modifier.weight(1f), style = boardText(17.sp, weight), color = ink)
        Text(value, style = boardText(17.sp, FontWeight.W700), color = ink, maxLines = 1)
    }
}

/** An award others won: its medal, its name, who won it and what with. */
@Composable
private fun AwardRow(award: AwardUi) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 66.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Medal(award.kind, award.winners)
        val value = awardAmount(award.kind, award.value)
        // With large fonts the value goes under the names, which then keep the width
        val stacked = LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(
                stringResource(award.kind.title),
                style = boardText(13.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
            Text(winnerNames(award.winners), style = boardText(17.sp, FontWeight.W900), color = colors.ink)
            if (stacked) Text(value, style = boardText(19.sp, FontWeight.W600), color = colors.ink)
        }
        if (!stacked) Text(value, style = boardText(19.sp, FontWeight.W600), color = colors.ink)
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
        Modifier.size(44.dp).background(medalFill(medalOwners(winners)), CircleShape),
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

/**
 * The medal of an award won, with its [icon]: larger, with a ring in the winner's colour and ribbons in its [winners]' colours, its
 * disc [white] on a page in the winner's colour.
 */
@Composable
internal fun WonMedal(
    @DrawableRes icon: Int,
    winners: List<List<OwnerUi>>,
    white: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val owners = medalOwners(winners)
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
                .background(if (white) SolidColor(colors.surface) else medalFill(owners), CircleShape)
                .border(3.dp, left, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(32.dp), tint = colors.ink)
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
internal fun awardUnit(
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
