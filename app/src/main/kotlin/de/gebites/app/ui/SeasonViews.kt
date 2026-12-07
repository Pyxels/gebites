package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.blocksMap
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.flatShadow
import de.gebites.core.score.Season

private val WrapUpShape = RoundedCornerShape(18.dp)

/**
 * Last month is final: its top three, my rank and points, my land at its end and its biggest claim. A tap (or
 * Standings) opens the standings at that season; Close puts it away for good.
 */
@Composable
fun SeasonWrapUpCard(
    wrapUp: SeasonWrapUpUi,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val month = formatMonth(wrapUp.season)
    val openLabel = stringResource(R.string.wrap_up_open)
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, WrapUpShape)
            .clip(WrapUpShape)
            .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
            .padding(start = 20.dp, end = 12.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.wrap_up_title, month),
            Modifier.padding(end = 8.dp),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
        wrapUp.top.forEach { WrapUpRow(it) }
        val mine = wrapUp.mine
        if (wrapUp.top.none { it.owner.isMe }) {
            Text(
                stringResource(R.string.wrap_up_my_rank, mine.rank, formatPoints(mine.pointsTenths)),
                style = boardText(14.sp, FontWeight.W800),
                color = colors.ink,
            )
        }
        Text(
            stringResource(R.string.wrap_up_my_land, formatHa(mine.areaM2)),
            Modifier.padding(end = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
        wrapUp.biggest?.let { biggest ->
            Text(
                stringResource(R.string.wrap_up_biggest, ownerName(biggest.owner), formatHa(biggest.m2)),
                Modifier.padding(end = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        Row(Modifier.align(Alignment.End)) {
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.wrap_up_close), style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = onOpen) {
                Text(openLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** One of the top three: rank, name, points. */
@Composable
private fun WrapUpRow(
    standing: StandingUi,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RankCircle(standing.rank, standing.owner)
        Spacer(Modifier.width(10.dp))
        Text(
            ownerName(standing.owner),
            Modifier.weight(1f),
            style = boardText(15.sp, FontWeight.W800),
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.points_value, formatPoints(standing.pointsTenths)),
            style = boardText(15.sp, FontWeight.W900),
            color = colors.ink,
            maxLines = 1,
        )
    }
}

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
