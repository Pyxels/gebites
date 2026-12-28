package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.map.lastKnownLocation
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.primaryShadow
import kotlinx.coroutines.delay

/** The gutter under the dock and the map's cards: the map's attribution stands in it. */
val DOCK_GUTTER = 34.dp

private val DockShape = RoundedCornerShape(41.dp)
private val DockButtonShape = RoundedCornerShape(24.dp)

/** Above this many, the badge says "9+". */
private const val MAX_BADGE_COUNT = 9

/**
 * The dock at the bottom of the map (concept, Look > Dock): Landmarks (its badge counting the proposals that need my
 * vote, [votes]), History (greyed out while there is no claim to look back on, [historyEnabled]) and Standings in one
 * white row with the Run button, which opens the Run menu. "My location" ([onMyLocation] with the last known position,
 * with location permission) floats above its right end; without a position a short line says so.
 */
@Composable
fun Dock(
    votes: Int,
    historyEnabled: Boolean,
    onOpenLandmarks: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onOpenRunMenu: () -> Unit,
    onMyLocation: (lon: Double, lat: Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ).padding(start = 12.dp, end = 12.dp, bottom = DOCK_GUTTER),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MyLocation(onMyLocation, Modifier.align(Alignment.End))
        Row(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .boardCard(colors, DockShape)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val landmarks = stringResource(R.string.landmarks_button)
            DockButton(
                R.drawable.ic_landmark_tower,
                landmarks,
                onOpenLandmarks,
                Modifier.weight(1.15f),
                count = votes,
                spoken =
                    if (votes > 0) pluralStringResource(R.plurals.landmarks_button_votes, votes, votes) else landmarks,
            )
            DockButton(
                R.drawable.ic_history,
                stringResource(R.string.history),
                onOpenHistory,
                Modifier.weight(0.9f),
                enabled = historyEnabled,
            )
            DockButton(
                R.drawable.ic_standings,
                stringResource(R.string.standings),
                onOpenLeaderboard,
                Modifier.weight(1.1f),
            )
            RunButton(onOpenRunMenu, Modifier.weight(1.6f))
        }
    }
}

/**
 * "My location" floating over the map: [onMyLocation] gets the last known position, a short line says when there is
 * none; nothing without permission.
 */
@Composable
internal fun MyLocation(
    onMyLocation: (lon: Double, lat: Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val context = LocalContext.current
    if (!locationPermission(context)) return
    var noFix by remember { mutableIntStateOf(0) }
    LaunchedEffect(noFix) {
        if (noFix > 0) {
            delay(NO_FIX_MS)
            noFix = 0
        }
    }
    Row(
        modifier.padding(end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (noFix > 0) {
            Text(
                stringResource(R.string.landmark_no_location),
                Modifier
                    .weight(1f, fill = false)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .boardCard(colors, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                style = boardText(14.sp, FontWeight.W700),
                color = colors.ink,
            )
        }
        FloatingIconButton(
            R.drawable.ic_recenter,
            stringResource(R.string.landmark_my_location),
            onClick = {
                val fix = lastKnownLocation(context)
                if (fix == null) noFix++ else onMyLocation(fix.longitude, fix.latitude)
            },
            tint = colors.primary,
        )
    }
}

/** An icon over its name; a [count] above 0 stands in a blue bubble on the icon. */
@Composable
private fun DockButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    count: Int = 0,
    spoken: String = label,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .clip(DockButtonShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .alpha(if (enabled) 1f else DISABLED)
            .heightIn(min = 62.dp)
            // Room for the bubble, which stands out over the icon, with large fonts too
            .padding(horizontal = 2.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(24.dp), tint = colors.ink)
            if (count > 0) CountBubble(count, Modifier.offset(x = 14.dp, y = (-7).dp))
        }
        DockLabel(label)
    }
}

/** One line, smaller only where the width does not hold the whole word. */
@Composable
private fun DockLabel(label: String) {
    BasicText(
        label,
        Modifier.clearAndSetSemantics {},
        style =
            boardText(14.sp, FontWeight.W700)
                .copy(color = LocalGebitesColors.current.ink, textAlign = TextAlign.Center),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 14.sp),
    )
}

@Composable
private fun CountBubble(
    count: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    // Grows with the digits, so one stays round
    val size = with(LocalDensity.current) { 22.sp.toDp() }
    Text(
        if (count > MAX_BADGE_COUNT) "$MAX_BADGE_COUNT+" else count.toString(),
        modifier
            .clearAndSetSemantics {}
            .heightIn(min = size)
            .widthIn(min = size)
            .background(colors.primary, CircleShape)
            .border(2.dp, colors.surface, CircleShape)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        style = boardText(12.sp, FontWeight.W900).copy(textAlign = TextAlign.Center),
        color = colors.surface,
    )
}

@Composable
private fun RunButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val shape = RoundedCornerShape(31.dp)
    Row(
        modifier
            .primaryShadow(colors, shape)
            .clip(shape)
            .background(colors.primary, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 62.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_run), contentDescription = null, Modifier.size(25.dp), tint = colors.surface)
        BasicText(
            stringResource(R.string.run),
            Modifier.weight(1f, fill = false),
            style = boardText(20.sp, FontWeight.W800).copy(color = colors.surface),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 20.sp),
        )
    }
}

private const val OSM_COPYRIGHT = "https://www.openstreetmap.org/copyright"

/** Whose data the map shows, small in the gutter; a tap opens their page. */
@Composable
fun MapAttribution(modifier: Modifier = Modifier) {
    val uris = LocalUriHandler.current
    val spoken = stringResource(R.string.map_attribution_spoken)
    Text(
        stringResource(R.string.map_attribution),
        modifier
            .clip(CircleShape)
            .clickable(role = Role.Button) { runCatching { uris.openUri(OSM_COPYRIGHT) } }
            .semantics { contentDescription = spoken }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        style = boardText(11.sp, FontWeight.W600),
        color = LocalGebitesColors.current.inkSecondary,
    )
}
