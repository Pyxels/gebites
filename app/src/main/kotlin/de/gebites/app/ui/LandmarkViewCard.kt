package de.gebites.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

private val LandmarkCardShape = RoundedCornerShape(20.dp)

/**
 * The card of a landmark tapped on the map: its marker and name, who holds it since when ("Nobody yet") with the
 * bonus it earns its holder as a green chip, Close, the holding's photo (rule 38) above them with "Add a photo" for a
 * holder whose holding has none, and "Propose a landmark" ([onPropose]: picking mode for a new
 * one where the map is). [onCardSpace] gets the room the card takes at the bottom of the screen.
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
) {
    val colors = LocalGebitesColors.current
    val density = LocalDensity.current
    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { card ->
                // From the card's top to the bottom of the screen: the map frames the landmark above it
                val below = card.findRootCoordinates().size.height - card.positionInRoot().y
                onCardSpace(with(density) { below.toDp() })
            }.boardCard(colors, LandmarkCardShape)
            .padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // The holding's photo first (rule 38); a holder replaces or removes it from its menu
        LandmarkPhoto(landmark, Modifier.padding(top = 14.dp, end = 14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LandmarkMarkerView(landmark, Modifier.padding(top = 14.dp))
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f).padding(top = 14.dp)) {
                Text(
                    landmark.name,
                    style = boardText(18.sp, FontWeight.W900),
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // Who holds it since when ("Nobody yet"), and the bonus it earns its holder as a chip
                val holder = landmark.holder
                val since = landmark.sinceMs
                Row(
                    Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (holder != null && since != null) {
                            stringResource(
                                R.string.landmark_held_line,
                                ownerNames(holder.members),
                                formatShortDay(since),
                            )
                        } else {
                            stringResource(R.string.landmark_nobody_yet)
                        },
                        Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (holder != null) colors.ink else colors.inkSecondary,
                    )
                    EffectChip(
                        stringResource(R.string.landmark_bonus, String.format(Locale.ENGLISH, "%.0f", LANDMARK_HA)),
                        Effect.BONUS,
                    )
                }
            }
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.close),
                modifier =
                    Modifier
                        .align(Alignment.Top)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClose)
                        // 48 dp to tap
                        .padding(14.dp)
                        .size(20.dp),
                tint = colors.inkSecondary,
            )
        }
        Row(Modifier.align(Alignment.End).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AddLandmarkPhotoButton(landmark)
            if (proposes) {
                TextButton(onClick = onPropose) {
                    Text(stringResource(R.string.landmark_propose), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * A landmark's marker as the map draws it: its icon on the holder's colour (co-owners in pie slices, grey for nobody),
 * white border.
 */
@Composable
internal fun LandmarkMarkerView(
    landmark: LandmarkUi,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(40.dp)
            .border(3.dp, colors.surface, CircleShape)
            .padding(3.dp)
            .pieSlices(landmark.fills),
        contentAlignment = Alignment.Center,
    ) {
        val painter = painterResource(LandmarkDrawables.of(landmark.icon))
        if (landmark.halo) {
            // The icon in the halo colour nudged 1 dp all around, under the icon itself
            for ((dx, dy) in HALO_OFFSETS) {
                Icon(
                    painter,
                    contentDescription = null,
                    modifier = Modifier.offset(dx.dp, dy.dp).size(22.dp),
                    tint = Color(LANDMARK_HALO),
                )
            }
        }
        Icon(painter, contentDescription = null, modifier = Modifier.size(22.dp), tint = Color(landmark.ink))
    }
}

/** A circle filled with [fills] as pie slices, clockwise from the top (one fill is a plain circle). */
internal fun Modifier.pieSlices(fills: List<Long>): Modifier =
    drawBehind {
        val sweep = 360f / fills.size
        fills.forEachIndexed { i, c -> drawArc(Color(c), -90f + i * sweep, sweep, useCenter = true) }
    }
