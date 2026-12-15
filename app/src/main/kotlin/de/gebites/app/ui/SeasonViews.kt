package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.blocksMap
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.flatShadow
import de.gebites.core.score.Season

/**
 * "November provisional": last month has ended but can still change for its first 48 hours (disputes, joins,
 * deletions). A tap opens its standings.
 */
@Composable
fun ProvisionalPill(
    season: Season,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.season_provisional_pill, formatMonth(season)),
        modifier
            .minimumInteractiveComponentSize()
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(colors.surface, CircleShape)
            .blocksMap()
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.standings_open), onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.ink,
    )
}
