package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import de.gebites.app.R
import de.gebites.app.ui.map.agedPastel
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max

private val StoryCardShape = RoundedCornerShape(30.dp)

/** The land's shape fits a square of this side; around it is room for its white edge. */
private val ShapeSide = 84.dp

/** The shape's white edge, on either side of its line. */
private val ShapeEdge = 7.dp

/** How far the land's shape, with its white edge, stands out over the card's top. */
private val ShapeAbove = 25.dp

/** What stands between the card's top and its run button takes at most this share of the screen, then it scrolls. */
private const val MIDDLE_MAX_SHARE = 0.3f

/**
 * The story of the land tapped, told apart from other cards by its own shape breaking out of the top (concept, Look >
 * Dock): whose it is and since when, who held it on a strip of time, what it earns, the earlier holders, and the
 * button to the run that took it.
 */
@Composable
fun LandStoryCard(
    story: LandStoryUi,
    onOpenRun: (RunTarget) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val nowMs = story.shownMs ?: System.currentTimeMillis()
    Box(modifier.fillMaxWidth().padding(top = ShapeAbove)) {
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, StoryCardShape)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.padding(start = 122.dp, end = 10.dp, top = 4.dp).heightIn(min = 78.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                    Text(
                        landTitle(story.owners),
                        Modifier.semantics { heading() },
                        style = boardText(23.sp, FontWeight.W800),
                        color = colors.ink,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(sinceText(story), style = boardText(15.sp, FontWeight.W600), color = colors.inkSecondary)
                }
                IconTap(R.drawable.ic_close, stringResource(R.string.close), onClose)
            }
            Column(
                Modifier
                    // Whatever the room, the button below keeps its own
                    .weight(1f, fill = false)
                    .heightIn(max = LocalConfiguration.current.screenHeightDp.dp * MIDDLE_MAX_SHARE)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val holds = holdsOf(story, nowMs, stringResource(R.string.you))
                if (holds.isNotEmpty()) {
                    HoldStrip(
                        holds,
                        from = formatShortDay(story.previous.minOf { it.fromMs }, nowMs),
                        until = story.shownMs?.let { formatShortDay(it) } ?: stringResource(R.string.land_strip_now),
                    )
                }
                EarningLines(story)
                if (story.previous.isNotEmpty()) Holders(story)
            }
            RunButton(story.run, onOpenRun, Modifier.padding(horizontal = 18.dp))
        }
        LandShape(story, Modifier.offset(x = 15.dp, y = -ShapeAbove))
    }
}

/** "Your land", "Bob's land", "You and Bob" for shared land. */
@Composable
private fun landTitle(group: OwnerGroupUi): String {
    val owner = group.members.singleOrNull() ?: return groupNames(group)
    return if (owner.isMe) {
        stringResource(R.string.land_yours)
    } else {
        stringResource(R.string.land_of, owner.name ?: UNKNOWN_NAME)
    }
}

/** "since Dec 4, 08:10", with "loop closed by hand" for the land of a line back; "not uploaded yet" for a preview. */
@Composable
private fun sinceText(story: LandStoryUi): String =
    when {
        story.pending -> stringResource(R.string.land_pending)
        story.run.closedByHand -> stringResource(R.string.land_since_closed, formatRunTime(story.sinceMs))
        else -> stringResource(R.string.land_since, formatRunTime(story.sinceMs))
    }

/** The rings of [land] within a square of side 1, north up and in the middle, each as x and y in turn. */
internal fun shapeRings(land: MultiPolygon): List<FloatArray> {
    if (land.isEmpty) return emptyList()
    val box = land.envelopeInternal
    // A degree of longitude is shorter than one of latitude, the more so further north
    val squeeze = cos(Math.toRadians((box.minY + box.maxY) / 2))
    val w = box.width * squeeze
    val h = box.height
    val side = max(max(w, h), 1e-9)

    fun ring(line: LineString): FloatArray {
        val points = line.coordinates
        return FloatArray(points.size * 2) {
            val p = points[it / 2]
            if (it % 2 == 0) {
                (((side - w) / 2 + (p.x - box.minX) * squeeze) / side).toFloat()
            } else {
                (((side - h) / 2 + (box.maxY - p.y)) / side).toFloat()
            }
        }
    }
    return (0 until land.numGeometries).flatMap { i ->
        val polygon = land.getGeometryN(i) as Polygon
        listOf(ring(polygon.exteriorRing)) +
            (0 until polygon.numInteriorRing).map { ring(polygon.getInteriorRingN(it)) }
    }
}

/** The land of [shapeRings] as wide as asked for, for its picture and its shadow. */
private class LandOutline(
    private val rings: List<FloatArray>,
) : Shape {
    fun path(side: Float): Path =
        Path().apply {
            fillType = PathFillType.EvenOdd
            for (ring in rings) {
                for (i in ring.indices step 2) {
                    if (i == 0) moveTo(ring[0] * side, ring[1] * side) else lineTo(ring[i] * side, ring[i + 1] * side)
                }
                close()
            }
        }

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Generic(path(size.width))
}

/** The land tapped, cut out of the map: in its owner's pastel as aged as it is, striped when shared; only a picture. */
@Composable
private fun LandShape(
    story: LandStoryUi,
    modifier: Modifier = Modifier,
) {
    val outline = remember(story.selection) { LandOutline(shapeRings(story.selection)) }
    val members = story.owners.members
    val aged = story.aging?.percent ?: FRESH_PERCENT
    val fills = members.map { Color(agedPastel(it.color, aged).toColorInt()) }
    val line = Color(members.first().color.base)
    val ink = LocalGebitesColors.current.ink
    Box(
        modifier
            // The white edge reaches past the shape's own square
            .padding(ShapeEdge)
            .size(ShapeSide)
            .dropShadow(
                outline,
                Shadow(radius = 18.dp, color = ink.copy(alpha = 0.26f), spread = 0.dp, offset = DpOffset(0.dp, 7.dp)),
            ).drawWithCache {
                val path = outline.path(size.width)
                val fill = if (fills.size > 1) stripes(fills, 8.dp.toPx()) else SolidColor(fills.first())
                onDrawBehind {
                    drawPath(path, Color.White, style = Stroke(ShapeEdge.toPx() * 2, join = StrokeJoin.Round))
                    drawPath(path, Color.White)
                    drawPath(path, fill)
                    drawPath(path, line, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
                }
            },
    )
}

/** Land earning in full (rule 30). */
private const val FRESH_PERCENT = 100

/** [colors] as slanted stripes of [width] px in turn, as shared land has them on the map. */
private fun stripes(
    colors: List<Color>,
    width: Float,
): Brush {
    val n = colors.size
    val stops = colors.flatMapIndexed { i, c -> listOf(i.toFloat() / n to c, (i + 1f) / n to c) }
    val end = width * n * SLANT
    return Brush.linearGradient(
        *stops.toTypedArray(),
        start = Offset.Zero,
        end = Offset(end, end),
        tileMode = TileMode.Repeated,
    )
}

/** Half the square root of 2: how far 1 along a 45 degree slant goes to the side and down. */
private const val SLANT = 0.70710677f

/** A stretch of the strip on the land card: who held the land for how long, "B" or "You + B". */
internal data class Hold(
    val members: List<OwnerUi>,
    val label: String,
    val ms: Long,
)

/** Who held the land of [story] until [nowMs], oldest first, its holders now last; empty for land nobody held before. */
internal fun holdsOf(
    story: LandStoryUi,
    nowMs: Long,
    you: String,
): List<Hold> {
    if (story.previous.isEmpty()) return emptyList()
    val earlier = story.previous.map { Triple(it.owners, it.fromMs, it.untilMs ?: story.sinceMs) }
    return (earlier + Triple(story.owners, story.sinceMs, nowMs))
        .sortedBy { it.second }
        .map { (owners, from, until) ->
            Hold(
                owners.members,
                groupSegments(owners.members, you).joinToString(" + "),
                (until - from).coerceAtLeast(1),
            )
        }
}

/**
 * The widths of stretches of time [ms] on a strip [width] wide with [gap] between each two: as long as they took, but
 * none narrower than [min] (less when even that does not fit).
 */
internal fun stripWidths(
    ms: List<Long>,
    width: Int,
    gap: Int,
    min: Int,
): List<Int> {
    if (ms.isEmpty()) return emptyList()
    val room = (width - gap * (ms.size - 1)).coerceAtLeast(0)
    val least = minOf(min, room / ms.size)
    // The short ones get the least, the others share the rest; that may make another one too short
    val short = mutableSetOf<Int>()
    while (true) {
        val rest = room - least * short.size
        val total = ms.filterIndexed { i, _ -> i !in short }.sum()
        val next = ms.indices.filter { it !in short && ms[it].toDouble() / total * rest < least }
        if (next.isEmpty()) {
            return ms.mapIndexed { i, t -> if (i in short) least else (t.toDouble() / total * rest).toInt() }
        }
        short += next
    }
}

/**
 * Who held the land, each as long as they did, today at the right end ([from] and [until] under its ends). Only a
 * picture: the rows below say it in words. A name shows where its stretch holds it.
 */
@Composable
private fun HoldStrip(
    holds: List<Hold>,
    from: String,
    until: String,
) {
    val colors = LocalGebitesColors.current
    // Higher only with large fonts
    val height = with(LocalDensity.current) { 22.sp.toDp() }.coerceAtLeast(34.dp)
    Column(Modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Layout({ holds.forEachIndexed { i, hold -> HoldPart(hold, first = i == 0, last = i == holds.lastIndex) } }) {
            parts,
            constraints,
            ->
            val gap = 3.dp.roundToPx()
            val widths = stripWidths(holds.map { it.ms }, constraints.maxWidth, gap, HoldLeast.roundToPx())
            val placed = parts.mapIndexed { i, part -> part.measure(Constraints.fixed(widths[i], height.roundToPx())) }
            layout(constraints.maxWidth, height.roundToPx()) {
                var x = 0
                for (part in placed) {
                    part.place(x, 0)
                    x += part.width + gap
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (end in listOf(from, until)) {
                Text(end, style = boardText(13.sp, FontWeight.W600), color = colors.inkSecondary)
            }
        }
    }
}

/** One holder's stretch: their pastel, striped when shared; mine or theirs now ([last]) in their full colour. */
@Composable
private fun HoldPart(
    hold: Hold,
    first: Boolean,
    last: Boolean,
) {
    val solo = hold.members.singleOrNull()?.color
    val start = if (first) 17.dp else 6.dp
    val end = if (last) 17.dp else 6.dp
    val shape = RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end)
    val bands = with(LocalDensity.current) { 9.dp.toPx() }
    val fill =
        when {
            solo == null -> stripes(hold.members.map { Color(it.color.pastel) }, bands)
            last -> SolidColor(Color(solo.base))
            else -> SolidColor(Color(solo.pastel))
        }
    Box(Modifier.background(fill, shape), contentAlignment = Alignment.Center) {
        Text(
            hold.label,
            Modifier.shownIfItFits(),
            style = boardText(14.sp, FontWeight.W800),
            color = if (last && solo != null) Color(solo.badgeText) else LocalGebitesColors.current.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** A stretch is no narrower than a short name of two needs ("You + B"). */
private val HoldLeast = 60.dp

/** Draws nothing instead of a text cut in the middle. */
private fun Modifier.shownIfItFits(): Modifier =
    layout { measurable, constraints ->
        val text = measurable.measure(Constraints())
        if (text.width <=
            constraints.maxWidth
        ) {
            layout(text.width, text.height) { text.place(0, 0) }
        } else {
            layout(0, 0) {}
        }
    }

/** The run that took the land as the button that opens it, "Your run, 4.0 ha"; plain text without a run to open. */
@Composable
private fun RunButton(
    run: StoryRunUi,
    onOpenRun: (RunTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val whose = runOf(run.claimer)
    // The land it claimed is left out when not known
    val text = run.claimM2?.let { stringResource(R.string.land_run_ha, whose, formatHa(it)) } ?: whose
    val target = run.target
    if (target == null) {
        Text(text, modifier, style = boardText(16.sp, FontWeight.W600), color = colors.inkSecondary)
        return
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.primaryTint, CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.open_run)) { onOpenRun(target) }
            .heightIn(min = 50.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_run), null, Modifier.size(22.dp), tint = colors.primary)
        Text(text, Modifier.weight(1f, fill = false), style = boardText(16.sp, FontWeight.W800), color = colors.primary)
        Icon(painterResource(R.drawable.ic_chevron_end), null, Modifier.size(18.dp), tint = colors.primary)
    }
}

/** "Your run", "Bob's run". */
@Composable
internal fun runOf(runner: OwnerUi): String =
    if (runner.isMe) {
        stringResource(R.string.land_run_yours_plain)
    } else {
        stringResource(R.string.land_run_of_plain, runner.name ?: UNKNOWN_NAME)
    }

/**
 * What the land earns (rules 30 to 32), as one row of chips with their detail in small grey: "−25 % aged" with
 * "−50 % on Feb 5", "+10 % group" with "3 runners", and "+12 steal"; nothing when there is nothing to say.
 */
@Composable
private fun EarningLines(story: LandStoryUi) {
    val s = scoreStrings()
    val effects =
        listOfNotNull(
            story.aging?.let { agingEffect(s, it, System.currentTimeMillis(), shownMs = story.shownMs) },
            groupEffect(s, story.groupBonusPercent, story.runners),
            stealEffect(s, story.stealPoints),
        )
    if (effects.isNotEmpty()) EffectRow(effects)
}

/** [effects] side by side, each chip with its detail after it, wrapping when they do not fit on one line. */
@Composable
private fun EffectRow(
    effects: List<EffectUi>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    FlowRow(
        modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        effects.forEach { effect ->
            // Chip and detail read as one; the detail goes under its chip when both do not fit (large fonts)
            FlowRow(
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                effect.label?.let { EffectChip(it, effect.effect) }
                effect.detail?.let {
                    Text(it, style = boardText(13.sp, FontWeight.W600), color = colors.inkSecondary)
                }
            }
        }
    }
}

/** The earlier holders, newest first, and how many more there were; read out under "Before". */
@Composable
private fun Holders(story: LandStoryUi) {
    val colors = LocalGebitesColors.current
    val before = stringResource(R.string.land_before)
    Column(Modifier.semantics { contentDescription = before }) {
        story.previous.forEach { HolderRow(it) }
        if (story.moreEarlier > 0) {
            Text(
                pluralStringResource(R.plurals.land_more_earlier, story.moreEarlier, story.moreEarlier),
                style = boardText(14.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
    }
}

/** An earlier holder: badges, names, and when (see [formatHoldRange]). */
@Composable
private fun HolderRow(holder: StoryHolderUi) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 38.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OverlappingBadges(holder.owners.members)
        // The time goes under the names where both do not fit
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                groupNames(holder.owners),
                Modifier.padding(end = 10.dp),
                style = boardText(16.sp, FontWeight.W600),
                color = colors.ink,
            )
            Text(
                formatHoldRange(holder.fromMs, holder.untilMs, System.currentTimeMillis()),
                style = boardText(14.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
    }
}

/** "You", "Bob", "You and Bob". */
@Composable
private fun groupNames(group: OwnerGroupUi): String {
    val you = stringResource(R.string.you)
    val pairFormat = stringResource(R.string.names_pair)
    return joinNames(group.members.map { it.name ?: you }) { a, b -> String.format(Locale.ROOT, pairFormat, a, b) }
}
