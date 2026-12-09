package de.gebites.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import java.util.Locale

private val StoryCardShape = RoundedCornerShape(20.dp)

/**
 * The story of the land tapped: who holds it and since when, the run that took it ("Open run" for a run on this
 * phone), the earlier holders, and Close.
 */
@Composable
fun LandStoryCard(
    story: LandStoryUi,
    onOpenRun: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, StoryCardShape)
            .padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GroupBadges(story.owners)
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f).padding(top = 14.dp)) {
                Text(
                    groupNames(story.owners),
                    style = boardText(18.sp, FontWeight.W900),
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (story.pending) {
                        stringResource(R.string.land_pending)
                    } else {
                        stringResource(R.string.land_since, formatRunTime(story.sinceMs))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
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
        RunLine(story.run, onOpenRun)
        if (story.previous.isNotEmpty()) {
            Text(
                stringResource(R.string.land_before),
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkSecondary,
            )
            story.previous.forEach { HolderRow(it) }
            if (story.moreEarlier > 0) {
                Text(
                    pluralStringResource(R.plurals.land_more_earlier, story.moreEarlier, story.moreEarlier),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

/**
 * "Your run · 4.0 ha" with "Open run" for a run on this phone, or "Bob's run · 2.1 ha": the land the run claimed
 * (left out when it is not known), and "Loop closed by hand" under it for a closing claim.
 */
@Composable
private fun RunLine(
    run: StoryRunUi,
    onOpenRun: (String) -> Unit,
) {
    val colors = LocalGebitesColors.current
    val amount = run.claimM2?.let { stringResource(R.string.ha_value, formatHa(it)) }
    val name = run.claimer.name ?: UNKNOWN_NAME
    val text =
        when {
            run.claimer.isMe && amount != null -> stringResource(R.string.land_run_yours, amount)
            run.claimer.isMe -> stringResource(R.string.land_run_yours_plain)
            amount != null -> stringResource(R.string.land_run_of, name, amount)
            else -> stringResource(R.string.land_run_of_plain, name)
        }
    Row(Modifier.fillMaxWidth().padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            if (run.closedByHand) {
                Text(
                    stringResource(R.string.story_closed_by_hand),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        }
        val id = run.myRunId
        if (id != null) {
            TextButton(onClick = { onOpenRun(id) }) {
                Text(stringResource(R.string.open_run), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** An earlier holder: badges, names, and when (see [formatHoldRange]). */
@Composable
private fun HolderRow(holder: StoryHolderUi) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.fillMaxWidth().padding(end = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GroupBadges(holder.owners)
        Text(
            groupNames(holder.owners),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            formatHoldRange(holder.fromMs, holder.untilMs, System.currentTimeMillis()),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
}

/** The owners' badges side by side, overlapping. */
@Composable
private fun GroupBadges(group: OwnerGroupUi) {
    OverlappingBadges(group.members)
}

/** "You", "Bob", "You and Bob". */
@Composable
private fun groupNames(group: OwnerGroupUi): String {
    val you = stringResource(R.string.you)
    val pairFormat = stringResource(R.string.names_pair)
    return joinNames(group.members.map { it.name ?: you }) { a, b -> String.format(Locale.ROOT, pairFormat, a, b) }
}
