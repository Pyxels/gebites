package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText

/** The server's code for an import that ended 24 hours ago or earlier. */
internal const val STALE_IMPORT = "stale_import"

/** A player's round badge with their initial. */
@Composable
internal fun OwnerBadge(
    owner: OwnerUi,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(30.dp)
            .background(Color(owner.color.base), CircleShape)
            .border(2.dp, colors.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (owner.name ?: stringResource(R.string.you)).take(1).uppercase(),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.W900),
            color = Color(owner.color.badgeText),
        )
    }
}

/** A small grey pill with [text], such as a run's status. */
@Composable
internal fun RunPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .background(colors.ground, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

/** "Waiting for sync": the numbers above are a preview until the server took the run. */
@Composable
internal fun WaitingPill(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.waiting_for_sync),
        modifier
            .background(colors.ground, CircleShape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

/** Where a run came from, in words. */
@Composable
internal fun sourceLabel(source: RunSource): String =
    stringResource(
        when (source) {
            RunSource.Recorded -> R.string.run_source_recorded
            RunSource.Gpx -> R.string.run_source_gpx
            RunSource.HealthConnect -> R.string.run_source_health
        },
    )

/** Where a run stands with the server, in words. */
@Composable
internal fun statusLabel(status: RunStatus): String =
    stringResource(
        when (status) {
            RunStatus.Pending -> R.string.run_status_pending
            RunStatus.Uploaded -> R.string.run_status_uploaded
            RunStatus.Rejected -> R.string.run_status_rejected
            RunStatus.Deleted -> R.string.run_status_deleted
        },
    )

/** One owner land was taken from: badge, name and hectares. */
@Composable
internal fun TakenRow(
    owner: OwnerUi,
    m2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val name = owner.name ?: stringResource(R.string.you)
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OwnerBadge(owner)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        Text(
            stringResource(R.string.ha_value, formatHa(m2)),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
}

/** "Shared with Bob": the partners' badges side by side, their names, and the shared hectares. */
@Composable
internal fun SharedRow(
    partners: List<OwnerUi>,
    m2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val you = stringResource(R.string.you)
    val pairFormat = stringResource(R.string.names_pair)
    val names =
        joinNames(partners.map { it.name ?: you }) { a, b -> String.format(java.util.Locale.ROOT, pairFormat, a, b) }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            partners.forEach { OwnerBadge(it) }
        }
        Text(
            stringResource(R.string.shared_with, names),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
        Text(
            stringResource(R.string.ha_value, formatHa(m2)),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
}
