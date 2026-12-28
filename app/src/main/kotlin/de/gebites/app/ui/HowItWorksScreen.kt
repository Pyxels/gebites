package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.map.LandNames
import de.gebites.app.ui.map.StripePatterns
import de.gebites.app.ui.theme.Effect
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.PlayerColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.PlayerPalette
import de.gebites.core.story.AwardKind

private val SectionsShape = RoundedCornerShape(24.dp)
private val SampleShape = RoundedCornerShape(14.dp)

/** A section of "How it works" that another screen can open directly, folded open and scrolled to. */
enum class HelpTopic { LOOPS, POINTS, AWARDS, TOGETHER, MAP, HISTORY, LANDMARKS, DELETE, CLOSE, IMPORT }

/**
 * "How it works": the rules in four lines ("In short"), then folded sections: loops and taking land, points and
 * seasons (aging as a bar of its steps, the group bonus as chips), the season awards, running together, a legend of the map drawn with
 * its own badges and stripes in [myColorIndex], history, landmarks, deleting runs, closing a loop by hand and imports.
 * [open] is folded open and scrolled to (the leaderboard's (i) opens points and seasons).
 * Opaque over the map, scrolls; Back returns to where it was opened.
 */
@Composable
fun HowItWorksScreen(
    myColorIndex: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    open: HelpTopic? = null,
) {
    var unfolded by rememberSaveable { mutableStateOf(listOfNotNull(open)) }
    val toggle: (HelpTopic) -> Unit = { topic ->
        unfolded = if (topic in unfolded) unfolded - topic else unfolded + topic
    }
    HeaderedScreen(stringResource(R.string.how_it_works), onBack, modifier) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InShort()
            SectionLabel(stringResource(R.string.help_in_detail), Modifier.padding(top = 12.dp))
            Column(Modifier.clip(SectionsShape).background(LocalGebitesColors.current.ground, SectionsShape)) {
                HelpSection(R.string.help_loops_title, HelpTopic.LOOPS, unfolded, open, toggle) {
                    HelpText(R.string.help_loops_text)
                    HelpText(R.string.help_take_text)
                }
                BlockDivider()
                HelpSection(R.string.help_points_title, HelpTopic.POINTS, unfolded, open, toggle) {
                    HelpText(R.string.help_points_text)
                    AgingSteps()
                    HelpText(R.string.help_aging_text)
                    GroupBonus()
                    HelpText(R.string.help_steal_text)
                    HelpText(R.string.help_seasons_text)
                }
                BlockDivider()
                HelpSection(R.string.help_awards_title, HelpTopic.AWARDS, unfolded, open, toggle) {
                    HelpText(R.string.help_awards_text)
                    Awards()
                    HelpText(R.string.help_awards_rules)
                }
                BlockDivider()
                HelpSection(R.string.help_together_title, HelpTopic.TOGETHER, unfolded, open, toggle) {
                    HelpText(R.string.help_together_text)
                    HelpText(R.string.help_dispute_text)
                }
                BlockDivider()
                HelpSection(R.string.help_map_title, HelpTopic.MAP, unfolded, open, toggle) {
                    Legend(myColorIndex)
                }
                BlockDivider()
                HelpSection(R.string.help_history_title, HelpTopic.HISTORY, unfolded, open, toggle) {
                    HelpText(R.string.help_history_text)
                }
                BlockDivider()
                HelpSection(R.string.help_landmarks_title, HelpTopic.LANDMARKS, unfolded, open, toggle) {
                    HelpText(R.string.help_landmarks_text)
                }
                BlockDivider()
                HelpSection(R.string.help_delete_title, HelpTopic.DELETE, unfolded, open, toggle) {
                    HelpText(R.string.help_delete_text)
                }
                BlockDivider()
                HelpSection(R.string.help_close_title, HelpTopic.CLOSE, unfolded, open, toggle) {
                    HelpText(R.string.help_close_text)
                }
                BlockDivider()
                HelpSection(R.string.help_import_title, HelpTopic.IMPORT, unfolded, open, toggle) {
                    HelpText(R.string.help_import_text)
                }
            }
        }
    }
}

/** The rules most players need, in four lines with an icon each. */
@Composable
private fun InShort() {
    SectionLabel(stringResource(R.string.help_in_short))
    listOf(
        R.drawable.ic_landmark_flag to R.string.help_short_loop,
        R.drawable.ic_standings to R.string.help_short_points,
        R.drawable.ic_expand to R.string.help_short_take,
        R.drawable.ic_clock to R.string.help_short_season,
    ).forEach { (icon, text) ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconDisc(icon, size = 42.dp)
            Text(
                stringResource(text),
                style = boardText(16.sp, FontWeight.W700),
                color = LocalGebitesColors.current.ink,
            )
        }
    }
}

/**
 * The aging steps as a bar, one part per step (100, 75, 50, 25, 10 %), each 30 days but the last: full points in the
 * neutral ground colour (not aged yet), the aged steps in the aging amber; the percentages are written on it, so colour is not the only cue. Read out as one sentence.
 */
@Composable
private fun AgingSteps() {
    val colors = LocalGebitesColors.current
    val spoken = stringResource(R.string.help_aging_spoken)
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        AGING_STEPS.forEachIndexed { i, percent ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(
                    stringResource(R.string.help_aging_step, percent),
                    Modifier
                        .fillMaxWidth()
                        .background(if (i == 0) colors.surface else colors.agingTint, StepShape)
                        .padding(vertical = 4.dp),
                    style =
                        boardText(13.sp, FontWeight.W900)
                            .copy(color = if (i == 0) colors.ink else colors.aging, textAlign = TextAlign.Center),
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
                )
                val under = if (i < AGING_STEPS.lastIndex) R.string.help_aging_days else R.string.help_aging_then
                Text(
                    stringResource(under),
                    style = boardText(12.sp, FontWeight.W700),
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

/** The earning share of each aging step (rule 30). */
private val AGING_STEPS = listOf(100, 75, 50, 25, 10)

private val StepShape = RoundedCornerShape(6.dp)

/** The season awards (rule 42), each with its icon, name and what it goes to. */
@Composable
private fun Awards() {
    val colors = LocalGebitesColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AwardKind.entries.forEach { kind ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(kind.icon), contentDescription = null, Modifier.size(22.dp), tint = colors.ink)
                Column {
                    Text(stringResource(kind.title), style = boardText(15.sp, FontWeight.W900), color = colors.ink)
                    Text(
                        stringResource(kind.help),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkSecondary,
                    )
                }
            }
        }
    }
}

/** The group bonus by the number of runners, as green chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupBonus() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HelpText(R.string.help_bonus_text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GROUP_BONUS.forEach { (percent, runners) ->
                EffectChip(stringResource(R.string.help_bonus_chip, percent, runners), Effect.BONUS)
            }
        }
    }
}

/** The group bonus in percent and the runners it takes (rule 31). */
private val GROUP_BONUS = listOf(5 to "2", 10 to "3", 15 to "4", 20 to "5+")

/**
 * The section of [topic]: its heading, a tap on which folds it open or shut ([unfoldedTopics], [onToggle]), in the
 * block of all. As [focusTopic] the screen scrolls to it once.
 */
@Composable
private fun HelpSection(
    @StringRes title: Int,
    topic: HelpTopic,
    unfoldedTopics: List<HelpTopic>,
    focusTopic: HelpTopic?,
    onToggle: (HelpTopic) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val unfolded = topic in unfoldedTopics
    val focus = topic == focusTopic
    val requester = remember { BringIntoViewRequester() }
    if (focus) LaunchedEffect(Unit) { requester.bringIntoView() }
    val state = stringResource(if (unfolded) R.string.standing_unfolded else R.string.standing_folded)
    Column(
        modifier
            .fillMaxWidth()
            .bringIntoViewRequester(requester),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = { onToggle(topic) })
                .heightIn(min = 58.dp)
                .semantics { stateDescription = state }
                .padding(horizontal = 18.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(title),
                Modifier.weight(1f).semantics { heading() },
                style = boardText(17.sp, FontWeight.W800),
                color = colors.ink,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_down),
                contentDescription = null,
                modifier = Modifier.size(22.dp).rotate(if (unfolded) 180f else 0f),
                tint = colors.primary,
            )
        }
        if (unfolded) {
            Column(
                Modifier.padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { content() }
        }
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

/** What the map draws, each next to a sample made the way the map makes it (its names and stripe patterns). */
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
            // Another player in the next colour
            val other = OwnerUi("other", "Ann", (myColorIndex + 1).mod(PlayerPalette.size), isMe = false)
            val group = OwnerGroupUi("me,other", listOf(me, other))
            LegendImages(
                myName = LandNames.render(context, OwnerGroupUi(me.id, listOf(me))).asImageBitmap(),
                otherName = LandNames.render(context, OwnerGroupUi(other.id, listOf(other))).asImageBitmap(),
                groupName = LandNames.render(context, group).asImageBitmap(),
                stripes = StripePatterns.render(context, group).asImageBitmap(),
            )
        }
    val mine = colors.players[myColorIndex.mod(colors.players.size)]
    val others = colors.players[(myColorIndex + 1).mod(colors.players.size)]
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LegendRow(R.string.help_legend_land) { size ->
            land(size, mine)
            name(samples.myName, size)
        }
        LegendRow(R.string.help_legend_shared) { size ->
            stripedLand(size, samples.stripes, mine.base)
            name(samples.groupName, size)
        }
        LegendRow(R.string.help_legend_lost) { size ->
            land(size, others)
            outline(size, mine.base, 3.dp, dashed = DashLost)
            name(samples.otherName, size)
        }
        LegendRow(R.string.help_legend_selected) { size ->
            land(size, others)
            outline(size, others.base, 4.dp)
            name(samples.otherName, size)
        }
        LegendRow(R.string.help_legend_pending) { size -> pendingLand(size, mine) }
    }
}

private class LegendImages(
    val myName: ImageBitmap,
    val otherName: ImageBitmap,
    val groupName: ImageBitmap,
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
                strokeWidth = 4.dp.toPx(),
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

/** Pastel land with the map's glow and edge in its owner's colour. Line widths as in the map's style. */
private fun DrawScope.land(
    size: Size,
    owner: PlayerColors,
) {
    val path = landPath(size)
    drawPath(path, owner.pastel, alpha = LAND_OPACITY)
    border(path, owner.base)
}

private fun DrawScope.stripedLand(
    size: Size,
    stripes: ImageBitmap,
    edge: Color,
) {
    val path = landPath(size)
    drawPath(path, ShaderBrush(ImageShader(stripes, TileMode.Repeated, TileMode.Repeated)), alpha = LAND_OPACITY)
    border(path, edge)
}

private fun DrawScope.border(
    path: Path,
    color: Color,
) {
    fun line(width: Dp) = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path, color, alpha = GLOW_OPACITY, style = line(10.dp))
    drawPath(path, color, style = line(2.dp))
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

/** A name's bitmap (made at the display's density, so drawn 1:1) in the middle of the land. */
private fun DrawScope.name(
    image: ImageBitmap,
    size: Size,
) {
    drawImage(image, Offset((size.width - image.width) / 2f, (size.height - image.height) / 2f + 2.dp.toPx()))
}

private const val LAND_OPACITY = 0.88f
private const val GLOW_OPACITY = 0.2f
private const val PENDING_OPACITY = 0.5f
