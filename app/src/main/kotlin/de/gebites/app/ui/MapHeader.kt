package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.feedback.FeedbackIcon
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.lightText
import de.gebites.core.score.DECIMAL_POINTS_BELOW
import de.gebites.core.score.Season
import kotlin.math.abs

/** How far a player is from the next rank, in the points shown (see [gapOf]). */
sealed interface Gap {
    /** No points to rank by yet. */
    data object None : Gap

    /** First, and nobody else has points. */
    data object Lead : Gap

    /** The same points as [name]. */
    data class Level(
        val name: String,
    ) : Gap

    data class Behind(
        val tenths: Long,
        val name: String,
    ) : Gap

    /** First, this far before the next. */
    data class Ahead(
        val tenths: Long,
        val name: String,
    ) : Gap
}

/** [tenths] as [formatPoints] shows them: whole points from 10 on. */
private fun visibleTenths(tenths: Long): Long = if (tenths < DECIMAL_POINTS_BELOW * 10L) tenths else tenths / 10 * 10

/**
 * How far [meId] is from the next rank in [rows] (best first), or on rank 1 from the one after. The difference is that
 * of the points shown.
 */
fun gapOf(
    rows: List<StandingUi>,
    meId: String?,
): Gap {
    val at = rows.indexOfFirst { it.owner.id == meId }
    val mine = rows.getOrNull(at)?.takeIf { it.ranked } ?: return Gap.None
    val other = (if (at > 0) rows[at - 1] else rows.getOrNull(1))?.takeIf { it.ranked } ?: return Gap.Lead
    val name = other.owner.name.orEmpty()
    val tenths = abs(visibleTenths(other.pointsTenths) - visibleTenths(mine.pointsTenths))
    return when {
        tenths == 0L -> Gap.Level(name)
        at > 0 -> Gap.Behind(tenths, name)
        else -> Gap.Ahead(tenths, name)
    }
}

/** Points apart: whole ones need no decimal, however close. */
fun formatGap(tenths: Long): String =
    if (tenths % 10 == 0L) formatPointsCompact(tenths).removeSuffix(".0") else formatPoints(tenths)

/** The others in the map's header: the best [count] of [rows] besides [meId], as they are ranked. */
fun rivalsOf(
    rows: List<StandingUi>,
    meId: String?,
    count: Int = 2,
): List<StandingUi> = rows.filter { it.owner.id != meId }.take(count)

/**
 * Whether a tap on [standing] in the map's header opens that player's view on the map (my own: "show my land"); a
 * player without land has nothing to frame, so theirs opens the standings instead.
 */
fun scoreOpensPlayer(standing: StandingUi): Boolean = formatHa(standing.areaM2) != formatHa(0.0)

/** Over this font scale beside a narrow screen the header shows one other player, so names keep their room. */
private const val RIVALS_NARROW_DP = 300f

/** From this width on the others' names get more room; below it my own line needs it. */
private const val NAMES_WIDE_DP = 400f

/** The header's fade into the map at its lower end. */
private val FadeHeight = 44.dp

/** The part of the fade below the header's last line: cards and framed land may stand in it. */
internal val HEADER_FADE = 34.dp

/**
 * The map's header (concept, Look > Dock): the month as its title line with feedback and my badge ([onYou]; a ring
 * turns around it while [syncing]), below it my rank, how far the next one is and my score, large, with the best two
 * others beside it, and [lines] (last month's end, a failed sync, land about to age). Text on a white fade over the
 * map, no cards. While [loading] (a new phone's first claims, a time in history not told yet) the numbers show as "…". In history ([live] false)
 * numbers just show and a score opens nothing.
 */
@Composable
fun MapHeader(
    season: Season,
    nowMs: Long,
    rows: List<StandingUi>,
    me: OwnerUi,
    myName: String,
    live: Boolean,
    onYou: () -> Unit,
    onHowItWorks: () -> Unit,
    modifier: Modifier = Modifier,
    onOpen: (StandingUi) -> Unit = {},
    syncing: Boolean = false,
    loading: Boolean = false,
    lines: @Composable () -> Unit = {},
) {
    val white = LocalGebitesColors.current.surface
    Column(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val solid = ((size.height - FadeHeight.toPx()) / size.height).coerceIn(0f, 1f)
                drawRect(Brush.verticalGradient(0f to white, solid to white, 1f to white.copy(alpha = 0f)))
            }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 20.dp, top = 4.dp, end = 8.dp, bottom = HEADER_FADE),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Feedback and my badge keep their room with large fonts
            Box(Modifier.weight(1f)) { SeasonTitle(season, nowMs, onHowItWorks) }
            FeedbackIcon()
            YouButton(myName, me.colorIndex, syncing, onYou)
        }
        // Anew on going into history and back, so its numbers there and on return just show
        key(live) { Scores(rows, me, live, loading, onOpen) }
        lines()
    }
}

/** "December 3 days left ?": opens How it works. */
@Composable
private fun SeasonTitle(
    season: Season,
    nowMs: Long,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val month = formatMonth(season)
    val days = daysLeft(season, nowMs)
    val left = seasonDaysText(days)
    val spoken =
        if (days > 0) {
            pluralStringResource(R.plurals.season_pill_spoken, days, month, days)
        } else {
            stringResource(R.string.season_pill_spoken_last, month)
        }
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.how_it_works), onClick = onClick)
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // One text: smaller where the width does not hold it, the days are never cut
        BasicText(
            buildAnnotatedString {
                withStyle(SpanStyle(colors.ink, fontWeight = FontWeight.W800)) { append(month) }
                append("  $left")
            },
            Modifier.weight(1f, fill = false),
            style = boardText(16.sp, FontWeight.W600).copy(color = colors.inkSecondary),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 16.sp),
        )
        HelpMark()
    }
}

/** "3 days left", "Last day". */
@Composable
internal fun seasonDaysText(days: Int): String =
    if (days > 0) {
        pluralStringResource(R.plurals.season_days_left_spoken, days, days)
    } else {
        stringResource(R.string.season_ends_today)
    }

/** A player's initial of [name] on their colour, [size] wide and larger when large fonts need it. */
@Composable
fun InitialBadge(
    name: String,
    colorIndex: Int,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    val player = LocalGebitesColors.current.players.let { it[colorIndex.mod(it.size)] }
    Box(
        modifier.circleAround(size).background(player.base, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initialOf(name),
            Modifier.clearAndSetSemantics {},
            style = boardText((size.value * 0.44f).sp, FontWeight.W800),
            color = player.badgeText,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun YouButton(
    name: String,
    colorIndex: Int,
    syncing: Boolean,
    onClick: () -> Unit,
) {
    val spoken = stringResource(if (syncing) R.string.header_you_syncing else R.string.header_you)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        InitialBadge(name, colorIndex)
        if (syncing) SyncRing(Modifier.size(44.dp))
    }
}

/** One turn of the ring around my badge while the map syncs. */
private const val RING_MS = 1_000

/** A thin ring with a blue quarter that turns; it stands still with animations removed. */
@Composable
private fun SyncRing(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    val turn by rememberInfiniteTransition(label = "sync").animateFloat(
        0f,
        360f,
        infiniteRepeatable(tween(RING_MS, easing = LinearEasing)),
        label = "sync ring",
    )
    Box(
        modifier.padding(1.5.dp).drawBehind {
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            drawArc(colors.primaryTint, 0f, 360f, false, style = Stroke(3.dp.toPx()))
            drawArc(colors.primary, turn, 80f, false, style = stroke)
        },
    )
}

private val ScoreShape = RoundedCornerShape(14.dp)

@Composable
private fun Scores(
    rows: List<StandingUi>,
    me: OwnerUi,
    live: Boolean,
    loading: Boolean,
    onOpen: (StandingUi) -> Unit,
) {
    val mine = rows.firstOrNull { it.owner.id == me.id } ?: StandingUi(0, me, 0, 0.0)
    // With large fonts on a narrow screen one other player, so the names keep their room
    val width = textWidthDp()
    val rivals = rivalsOf(rows, me.id, if (width < RIVALS_NARROW_DP) 1 else 2)
    Row(
        Modifier.fillMaxWidth().padding(end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.Top,
    ) {
        MyScore(mine, gapOf(rows, me.id), live, loading, onOpen, Modifier.weight(1f))
        for (rival in rivals) key(rival.owner.id) { RivalScore(rival, live, loading, onOpen) }
    }
}

/** A tap on a score opens its player's land, or the standings for a player without any; none in history. */
@Composable
private fun Modifier.opens(
    standing: StandingUi,
    live: Boolean,
    onOpen: (StandingUi) -> Unit,
    spoken: String,
): Modifier {
    val label = if (scoreOpensPlayer(standing)) R.string.strip_show_land else R.string.standings_open
    val tap =
        if (live) {
            Modifier.clip(ScoreShape).clickable(
                onClickLabel = stringResource(label),
                role = Role.Button,
                onClick = { onOpen(standing) },
            )
        } else {
            Modifier
        }
    return this then tap.clearAndSetSemantics { contentDescription = spoken }
}

@Composable
private fun spokenScore(
    standing: StandingUi,
    loading: Boolean,
): String {
    val name = ownerName(standing.owner)
    val points = formatPointsCompact(standing.pointsTenths)
    return when {
        loading -> name
        standing.ranked -> stringResource(R.string.strip_card_spoken, name, standing.rank, points)
        else -> stringResource(R.string.strip_card_spoken_unranked, name, points)
    }
}

@Composable
private fun gapText(gap: Gap): String =
    when (gap) {
        Gap.None -> stringResource(R.string.gap_none)
        Gap.Lead -> stringResource(R.string.gap_lead)
        is Gap.Level -> stringResource(R.string.gap_level, gap.name)
        is Gap.Behind -> stringResource(R.string.gap_behind, formatGap(gap.tenths), gap.name)
        is Gap.Ahead -> stringResource(R.string.gap_ahead, formatGap(gap.tenths), gap.name)
    }

@Composable
private fun MyScore(
    standing: StandingUi,
    gap: Gap,
    live: Boolean,
    loading: Boolean,
    onOpen: (StandingUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    // Counts once known; read out as the new value at once
    val counted = if (loading) standing.pointsTenths else countedTenths(standing.pointsTenths, live)
    val apart =
        when {
            !loading -> gapText(gap)
            live -> stringResource(R.string.sync_loading_map)
            else -> UNKNOWN_NUMBER
        }
    val spoken = "${spokenScore(standing, loading)}, $apart"
    Column(modifier.opens(standing, live, onOpen, spoken)) {
        ScoreLine(standing, live, loading) {
            // The name at its end tells who: smaller where the width does not hold it
            BasicText(
                apart,
                style = boardText(15.sp, FontWeight.W600).copy(color = colors.inkSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 15.sp),
            )
        }
        BasicText(
            if (loading) UNKNOWN_NUMBER else formatPointsCompact(counted),
            style = lightText(56.sp).copy(color = colors.ink),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 28.sp, maxFontSize = 56.sp),
        )
    }
}

@Composable
private fun RivalScore(
    standing: StandingUi,
    live: Boolean,
    loading: Boolean,
    onOpen: (StandingUi) -> Unit,
) {
    Column(
        Modifier.opens(standing, live, onOpen, spokenScore(standing, loading)).heightIn(min = 60.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        ScoreLine(standing, live, loading) {
            Text(
                ownerName(standing.owner),
                Modifier.widthIn(max = if (textWidthDp() < NAMES_WIDE_DP) 52.dp else 84.dp),
                style = boardText(15.sp, FontWeight.W600),
                color = LocalGebitesColors.current.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            if (loading) UNKNOWN_NUMBER else formatPointsCompact(standing.pointsTenths),
            style = boardText(23.sp, FontWeight.W600),
            color = LocalGebitesColors.current.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** The rank circle with its [text] beside it. */
@Composable
private fun ScoreLine(
    standing: StandingUi,
    live: Boolean,
    loading: Boolean,
    text: @Composable () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        RankCircle(
            standing.rank.takeUnless { loading },
            standing.owner,
            unranked = !standing.ranked,
            slides = live,
            size = 24.dp,
            textSize = 13.sp,
        )
        text()
    }
}

/**
 * A line under the score, 48 dp high to tap: [icon] and [text] in [color], then [more] in a lighter weight, and at its
 * end [action] in blue or, with [chevron], an arrow. [spoken] replaces the words for screen readers.
 */
@Composable
fun HeaderLine(
    @DrawableRes icon: Int,
    text: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    more: String? = null,
    action: String? = null,
    chevron: Boolean = false,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    spoken: String? = null,
) {
    val style = boardText(15.sp, FontWeight.W700)
    Row(
        modifier
            .clip(ScoreShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .then(if (spoken != null) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier)
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(18.dp), tint = color)
        // One text, so it wraps as one with large fonts
        Text(
            buildAnnotatedString {
                append(text)
                more?.let {
                    append(" ")
                    withStyle(SpanStyle(fontWeight = FontWeight.W600)) { append(it) }
                }
            },
            Modifier.weight(1f, fill = false),
            style = style,
            color = color,
        )
        action?.let {
            Text(it, style = boardText(15.sp, FontWeight.W800), color = LocalGebitesColors.current.primary)
        }
        if (chevron) {
            Icon(
                painterResource(R.drawable.ic_chevron_end),
                contentDescription = null,
                Modifier.size(16.dp),
                tint = color,
            )
        }
    }
}
