package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.map.BadgeIcons
import de.gebites.app.ui.map.StripePatterns
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.PlayerColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.PlayerPalette

private val HelpCardShape = RoundedCornerShape(20.dp)
private val SampleShape = RoundedCornerShape(14.dp)

/**
 * "How it works": the rules in short (loops, taking land, points and seasons, running together), a legend of the map
 * drawn with its own badges and stripes in [myColorIndex], the land story, history, landmarks, deleting runs and
 * imports.
 * Opaque over the map, scrolls; Back returns to where it was opened.
 */
@Composable
fun HowItWorksScreen(
    myColorIndex: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HeaderedScreen(stringResource(R.string.how_it_works), onBack, modifier) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HelpSection(R.string.help_loops_title) {
                HelpText(R.string.help_loops_text)
                HelpText(R.string.help_take_text)
            }
            HelpSection(R.string.help_points_title) {
                HelpText(R.string.help_points_text)
                HelpText(R.string.help_aging_text)
                HelpText(R.string.help_bonus_text)
                HelpText(R.string.help_seasons_text)
            }
            HelpSection(R.string.help_together_title) {
                HelpText(R.string.help_together_text)
                HelpText(R.string.help_dispute_text)
            }
            HelpSection(R.string.help_map_title) { Legend(myColorIndex) }
            HelpSection(R.string.help_history_title) { HelpText(R.string.help_history_text) }
            HelpSection(R.string.help_landmarks_title) { HelpText(R.string.help_landmarks_text) }
            HelpSection(R.string.help_delete_title) { HelpText(R.string.help_delete_text) }
            HelpSection(R.string.help_close_title) { HelpText(R.string.help_close_text) }
            HelpSection(R.string.help_import_title) { HelpText(R.string.help_import_text) }
        }
    }
}

/** A heading over a white card. */
@Composable
private fun HelpSection(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, HelpCardShape)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(title),
            Modifier.semantics { heading() },
            style = boardText(19.sp, FontWeight.W900),
            color = colors.ink,
        )
        content()
    }
}

@Composable
private fun HelpText(
    @StringRes text: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(text),
        modifier,
        style = MaterialTheme.typography.bodyLarge,
        color = LocalGebitesColors.current.ink,
    )
}

/** What the map draws, each next to a sample made the way the map makes it (its badges and stripe patterns). */
@Composable
private fun Legend(
    myColorIndex: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = LocalGebitesColors.current
    val meName = stringResource(R.string.you)
    val samples =
        remember(myColorIndex, context, meName) {
            val me = OwnerUi("me", meName, myColorIndex, isMe = true)
            // Another player in the next colour, shown by an initial as the map shows others
            val other = OwnerUi("other", "A", (myColorIndex + 1).mod(PlayerPalette.size), isMe = false)
            val group = OwnerGroupUi("me,other", listOf(me, other))
            LegendImages(
                myBadge = BadgeIcons.render(context, me).asImageBitmap(),
                otherBadge = BadgeIcons.render(context, other).asImageBitmap(),
                groupBadge = BadgeIcons.render(context, group).asImageBitmap(),
                stripes = StripePatterns.render(context, group).asImageBitmap(),
            )
        }
    val mine = colors.players[myColorIndex.mod(colors.players.size)]
    val others = colors.players[(myColorIndex + 1).mod(colors.players.size)]
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LegendRow(R.string.help_legend_land) { size ->
            land(size, mine.pastel)
            badge(samples.myBadge, size)
        }
        LegendRow(R.string.help_legend_shared) { size ->
            stripedLand(size, samples.stripes)
            badge(samples.groupBadge, size)
        }
        LegendRow(R.string.help_legend_lost) { size ->
            land(size, others.pastel)
            outline(size, mine.base, 3.dp, dashed = DashLost)
            badge(samples.otherBadge, size)
        }
        LegendRow(R.string.help_legend_selected) { size ->
            land(size, others.pastel)
            outline(size, others.base, 4.dp)
            badge(samples.otherBadge, size)
        }
        LegendRow(R.string.help_legend_pending) { size -> pendingLand(size, mine) }
    }
}

private class LegendImages(
    val myBadge: ImageBitmap,
    val otherBadge: ImageBitmap,
    val groupBadge: ImageBitmap,
    val stripes: ImageBitmap,
)

/** One legend entry: a little piece of map, then its words. */
@Composable
private fun LegendRow(
    @StringRes text: Int,
    modifier: Modifier = Modifier,
    draw: DrawScope.(Size) -> Unit,
) {
    val colors = LocalGebitesColors.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Canvas(
            Modifier
                .size(width = SampleWidth, height = SampleHeight)
                .clip(SampleShape),
        ) {
            drawRect(colors.ground)
            // A street under the land, as on the map
            drawLine(
                Color.White,
                Offset(0f, size.height * 0.92f),
                Offset(size.width, size.height * 0.18f),
                strokeWidth = 7.dp.toPx(),
                cap = StrokeCap.Round,
            )
            draw(size)
        }
        Text(
            stringResource(text),
            Modifier
                .weight(1f)
                .padding(start = 14.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink,
        )
    }
}

private val SampleWidth = 116.dp
private val SampleHeight = 80.dp

/** The map's dash patterns, in line widths: lost land 1.2 on 1.2, land waiting to upload 2 on 1.5. */
private val DashLost = floatArrayOf(1.2f, 1.2f)
private val DashPending = floatArrayOf(2f, 1.5f)

/** A piece of land, a rounded five-corner shape inside [size]. */
private fun DrawScope.landPath(size: Size): Path =
    Path().apply {
        val corners =
            listOf(0.12f to 0.30f, 0.50f to 0.10f, 0.90f to 0.24f, 0.86f to 0.86f, 0.18f to 0.88f)
        corners.forEachIndexed { i, (x, y) ->
            if (i == 0) moveTo(x * size.width, y * size.height) else lineTo(x * size.width, y * size.height)
        }
        close()
    }

/** Opaque pastel land with the thick white rounded border of the map. Line widths as in the map's style. */
private fun DrawScope.land(
    size: Size,
    pastel: Color,
) {
    val path = landPath(size)
    drawPath(path, pastel, alpha = LAND_OPACITY)
    whiteBorder(path)
}

private fun DrawScope.stripedLand(
    size: Size,
    stripes: ImageBitmap,
) {
    val path = landPath(size)
    drawPath(path, ShaderBrush(ImageShader(stripes, TileMode.Repeated, TileMode.Repeated)), alpha = LAND_OPACITY)
    whiteBorder(path)
}

private fun DrawScope.whiteBorder(path: Path) {
    drawPath(path, Color.White, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The land's outline in [color], [width] wide; with [dashed] in that pattern (in line widths). */
private fun DrawScope.outline(
    size: Size,
    color: Color,
    width: Dp,
    dashed: FloatArray? = null,
) {
    val px = width.toPx()
    val effect = dashed?.let { d -> PathEffect.dashPathEffect(d.map { it * px }.toFloatArray()) }
    drawPath(
        landPath(size),
        color,
        style =
            Stroke(
                px,
                cap = if (dashed == null) StrokeCap.Round else StrokeCap.Butt,
                join = StrokeJoin.Round,
                pathEffect = effect,
            ),
    )
}

/** Land of a run waiting to upload: half-transparent in my pastel with a dashed edge in my colour. */
private fun DrawScope.pendingLand(
    size: Size,
    mine: PlayerColors,
) {
    drawPath(landPath(size), mine.pastel, alpha = PENDING_OPACITY)
    outline(size, mine.base, 3.dp, dashed = DashPending)
}

/** A badge bitmap (made at the display's density, so drawn 1:1) in the middle of the land. */
private fun DrawScope.badge(
    image: ImageBitmap,
    size: Size,
) {
    drawImage(image, Offset((size.width - image.width) / 2f, (size.height - image.height) / 2f + 2.dp.toPx()))
}

private const val LAND_OPACITY = 0.88f
private const val PENDING_OPACITY = 0.5f
