package de.gebites.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import de.gebites.app.R
import de.gebites.app.ui.map.agedPastel
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.PlayerPalette
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import kotlin.math.cos
import kotlin.math.max

private val AgingCardShape = RoundedCornerShape(28.dp)

/** The dashed edge of land about to age, as on the map (the Board style's "due-line"). */
private val DueEdge = Color(0xFFB45309)

/** What the card about my land about to age does. */
class AgingCardActions(
    val onShow: (AgingLandUi) -> Unit = {},
    val onLetAge: (AgingLandUi, Boolean) -> Unit = { _, _ -> },
    val onClose: () -> Unit = {},
    /** The room the card takes from the bottom of the screen. */
    val onCardSpace: (Dp) -> Unit = {},
)

/**
 * Behind the line about land that ages soon (concept, Screens > Map): each piece with its shape, what it drops to and
 * when, the soonest first. The map frames the first one it tells of, or the one tapped, with my land bright. "Let it
 * age" keeps a piece quiet until it is claimed again.
 */
@Composable
fun AgingCard(
    lands: List<AgingLandUi>,
    colorIndex: Int,
    nowMs: Long,
    actions: AgingCardActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val density = LocalDensity.current
    val listMax =
        with(density) {
            LocalWindowInfo.current.containerSize.height
                .toDp()
        } * LIST_PART
    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { card ->
                // From the card's top to the bottom of the screen: the map frames the land above it
                val below = card.findRootCoordinates().size.height - card.positionInRoot().y
                actions.onCardSpace(with(density) { below.toDp() })
            }.boardCard(colors, AgingCardShape)
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.aging_title),
                Modifier.weight(1f).semantics { heading() },
                style = boardText(18.sp, FontWeight.W900),
                color = colors.ink,
            )
            IconTap(R.drawable.ic_close, stringResource(R.string.close), actions.onClose)
        }
        Column(Modifier.heightIn(max = listMax).verticalScroll(rememberScrollState())) {
            lands.forEachIndexed { i, land ->
                if (i > 0) BlockDivider()
                AgingLandRow(land, colorIndex, nowMs, actions)
            }
            Text(
                stringResource(R.string.aging_note),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun AgingLandRow(
    land: AgingLandUi,
    colorIndex: Int,
    nowMs: Long,
    actions: AgingCardActions,
) {
    val colors = LocalGebitesColors.current
    val name = stringResource(R.string.aging_land, formatHa(land.step.m2), land.step.percent)
    val what: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.aging_show),
                    onClick = { actions.onShow(land) },
                ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LandShape(land, colorIndex)
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = boardText(18.sp, FontWeight.W900),
                    color = if (land.quiet) colors.inkSecondary else colors.ink,
                )
                Text(
                    if (land.quiet) {
                        stringResource(R.string.aging_quiet)
                    } else {
                        formatComingDay(land.step.atMs, nowMs)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        }
    }
    val letAge: @Composable (Modifier) -> Unit = { modifier ->
        // Without the minute it ages from it could not be told apart from land claimed later
        if (land.step.fromMinutes.isNotEmpty()) {
            val label = stringResource(if (land.quiet) R.string.aging_undo else R.string.aging_let)
            val spoken = "$label, $name"
            SmallButton(
                label,
                onClick = { actions.onLetAge(land, !land.quiet) },
                modifier.semantics { contentDescription = spoken },
            )
        }
    }
    if (textWidthDp() < STACKED_DP) {
        // Large fonts: the button gets a line of its own
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            what(Modifier.fillMaxWidth())
            letAge(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            what(Modifier.weight(1f))
            letAge(Modifier)
        }
    }
}

/** Below this width (at the font's size) a row's button stands under its words. */
private const val STACKED_DP = 300f

/** The outer lines of [land] filled as on the map now, its edge dashed unless it is quiet. */
@Composable
private fun LandShape(
    land: AgingLandUi,
    colorIndex: Int,
) {
    val color = PlayerPalette[colorIndex.mod(PlayerPalette.size)]
    val fill = Color(agedPastel(color, land.percentNow).toColorInt())
    val outline = remember(land.land) { outlineOf(land.land).toPath() }
    Canvas(Modifier.size(SHAPE + SHAPE_EDGE * 2)) {
        val edge = SHAPE_EDGE.toPx()
        val size = SHAPE.toPx()
        translate(edge, edge) {
            scale(size, Offset.Zero) {
                drawPath(outline, fill)
                // The path is one wide: so are the strokes, in its units
                val unit = 1.dp.toPx() / size
                drawPath(
                    outline,
                    if (land.quiet) Color(color.base) else DueEdge,
                    style =
                        Stroke(
                            (if (land.quiet) 2f else 3f) * unit,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect =
                                PathEffect
                                    .dashPathEffect(floatArrayOf(5f * unit, 5.5f * unit))
                                    .takeUnless { land.quiet },
                        ),
                )
            }
        }
    }
}

/** The outer rings of [land] as x and y between 0 and 1, north up, in the middle. */
internal fun outlineOf(land: MultiPolygon): List<List<Pair<Float, Float>>> {
    if (land.isEmpty) return emptyList()
    val box = land.envelopeInternal
    val squeeze = cos(Math.toRadians((box.minY + box.maxY) / 2))
    val width = box.width * squeeze
    val side = max(max(width, box.height), MIN_SIDE)
    return (0 until land.numGeometries).map { i ->
        (land.getGeometryN(i) as Polygon).exteriorRing.coordinates.map { at ->
            val x = (1 - width / side) / 2 + (at.x - box.minX) * squeeze / side
            val y = (1 - box.height / side) / 2 + (box.maxY - at.y) / side
            x.toFloat() to y.toFloat()
        }
    }
}

private fun List<List<Pair<Float, Float>>>.toPath(): Path =
    Path().also { path ->
        for (ring in this) {
            ring.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            path.close()
        }
    }

/** The land's shape, and around it room for its edge. */
private val SHAPE = 44.dp
private val SHAPE_EDGE = 4.dp

/** Degrees: keeps a point from dividing by nothing. */
private const val MIN_SIDE = 1e-9

/** How much of the screen the list takes before it scrolls. */
private const val LIST_PART = 0.36f
