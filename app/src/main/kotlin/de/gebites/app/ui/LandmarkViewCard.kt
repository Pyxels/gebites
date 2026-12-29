package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.map.HALO_OFFSETS
import de.gebites.app.ui.map.LANDMARK_HALO
import de.gebites.app.ui.map.LandmarkDrawables
import de.gebites.app.ui.theme.Effect
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.landmark.LANDMARK_HA
import java.util.Locale

private val MapCardShape = RoundedCornerShape(30.dp)

/** On the card a photo takes this share of the screen's height, so the map keeps room for its landmark. */
private const val PHOTO_SHARE = 0.2f

/** The photo is at least this high, on a low screen too. */
private val MinPhotoHeight = 120.dp

/** The card's height at least, however small the screen. */
private val LeastHeight = 280.dp

/**
 * The card of a landmark tapped on the map: its marker, its name with the bonus it earns its holder as a green chip,
 * who holds it since when ("Nobody yet") and Close; below the holding's photo (rule 38), its reactions
 * ([PhotoReactions]) and, as rows, what I may do with it (see [landmarkPhotoRows]) and "Propose a landmark"
 * ([onPropose]: picking mode for a new one where the map is). [onCardSpace] gets the room the card takes at the bottom of the screen.
 */
@Composable
fun LandmarkViewCard(
    landmark: LandmarkUi,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onPropose: () -> Unit = {},
    onCardSpace: (Dp) -> Unit = {},
    /** "Propose a landmark" shows (not in history). */
    proposes: Boolean = true,
    /** Where the map's header ends. */
    headerBottom: Dp = 0.dp,
) {
    val holder = landmark.holder
    val since = landmark.sinceMs
    LandmarkCard(
        marker = { LandmarkMarkerView(landmark, size = 44.dp) },
        name = landmark.name,
        line =
            if (holder != null && since != null) {
                stringResource(R.string.landmark_held_since, ownerNames(holder.members), formatShortDay(since))
            } else {
                stringResource(R.string.landmark_nobody_yet)
            },
        onClose = onClose,
        onCardSpace = onCardSpace,
        // With a photo and its rows it scrolls, so the map keeps room for the landmark
        modifier = modifier.heightIn(max = mapCardRoom(headerBottom, 0.dp).coerceAtLeast(LeastHeight)),
    ) {
        val photoHeight = (screenHeight() * PHOTO_SHARE).coerceAtLeast(MinPhotoHeight)
        LandmarkPhoto(landmark, height = photoHeight, menu = false)
        landmark.photo?.let { PhotoReactions(it) }
        Block {
            landmarkPhotoRows(landmark)
            if (proposes) {
                item {
                    BlockRow(
                        stringResource(R.string.landmark_propose),
                        icon = R.drawable.ic_landmark_tower,
                        onClick = onPropose,
                        chevron = true,
                    )
                }
            }
        }
    }
}

/**
 * The frame of a landmark's or a proposal's card on the map: its [marker], its [name] with the bonus as a chip, a
 * [line] below (read out as [spokenLine]) and Close, then the [content]. Higher than its room (large fonts) the
 * [content] scrolls, in large letters the title with it. [onCardSpace] gets the room from the card's top to the bottom
 * of the screen: the map frames the spot above it.
 */
@Composable
internal fun LandmarkCard(
    marker: @Composable () -> Unit,
    name: String,
    line: String,
    onClose: () -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
    spokenLine: String = line,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .reportsSpace(onCardSpace)
            .boardCard(colors, MapCardShape)
            .clip(MapCardShape)
            .padding(start = 18.dp, end = 18.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Large letters: the title takes most of the room, so it scrolls along
        val titleScrolls = LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE
        val title: @Composable (Modifier) -> Unit = { LandmarkTitle(marker, name, line, spokenLine, it) }
        // Its 48 dp reach into the card's padding, so the X lines up with the rows below; on white over what scrolls by
        val close: @Composable (Modifier) -> Unit = {
            IconTap(
                R.drawable.ic_close,
                stringResource(R.string.close),
                onClose,
                it.offset(x = 10.dp).background(colors.surface, CircleShape),
            )
        }
        if (!titleScrolls) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                title(Modifier.weight(1f))
                close(Modifier)
            }
        }
        // Close stays in reach
        Box(Modifier.weight(1f, fill = false)) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (titleScrolls) title(Modifier.padding(end = 50.dp))
                content()
            }
            if (titleScrolls) {
                close(Modifier.align(Alignment.TopEnd))
            }
        }
    }
}

/** The top of [LandmarkCard]: the [marker], the [name] with the bonus and the [line] below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LandmarkTitle(
    marker: @Composable () -> Unit,
    name: String,
    line: String,
    spokenLine: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        marker()
        Column(Modifier.weight(1f)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, style = boardText(22.sp, FontWeight.W800), color = colors.ink)
                LandmarkBonusChip()
            }
            Text(
                line,
                Modifier.clearAndSetSemantics { contentDescription = spokenLine },
                style = boardText(15.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
    }
}

/** "+20 ha", what a landmark earns its holder. */
@Composable
internal fun LandmarkBonusChip() {
    EffectChip(
        stringResource(R.string.landmark_bonus, String.format(Locale.ENGLISH, "%.0f", LANDMARK_HA)),
        Effect.BONUS,
    )
}

/**
 * A landmark's marker as the map draws it: its icon on the holder's colour (co-owners in pie slices, grey for nobody).
 */
@Composable
internal fun LandmarkMarkerView(
    landmark: LandmarkUi,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    LandmarkBadge(landmark.icon, modifier, size, landmark.fills, landmark.ink, landmark.halo)
}

/** The icon named [icon] in [ink] on a circle of [fills]; grey as a landmark nobody holds by default. */
@Composable
internal fun LandmarkBadge(
    icon: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    fills: List<Long> = listOf(UNHELD_LANDMARK_FILL),
    ink: Long = UNHELD_LANDMARK_INK,
    halo: Boolean = false,
    description: String? = null,
) {
    Box(modifier.size(size).pieSlices(fills), contentAlignment = Alignment.Center) {
        val painter = painterResource(LandmarkDrawables.of(icon))
        val iconSize = size * ICON_SHARE
        if (halo) {
            // The icon in the halo colour nudged 1 dp all around, under the icon itself
            for ((dx, dy) in HALO_OFFSETS) {
                Icon(
                    painter,
                    contentDescription = null,
                    modifier = Modifier.offset(dx.dp, dy.dp).size(iconSize),
                    tint = Color(LANDMARK_HALO),
                )
            }
        }
        Icon(painter, contentDescription = description, modifier = Modifier.size(iconSize), tint = Color(ink))
    }
}

/** A circle filled with [fills] as pie slices, clockwise from the top (one fill is a plain circle). */
internal fun Modifier.pieSlices(fills: List<Long>): Modifier =
    drawBehind {
        val sweep = 360f / fills.size
        fills.forEachIndexed { i, c -> drawArc(Color(c), -90f + i * sweep, sweep, useCenter = true) }
    }
