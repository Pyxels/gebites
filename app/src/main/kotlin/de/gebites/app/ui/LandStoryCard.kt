package de.gebites.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import java.util.Locale

private val StoryCardShape = RoundedCornerShape(20.dp)

/**
 * The story of the land tapped: who holds it and since when, the run that took it (with "Open run"), what the land
 * earns, the earlier holders, and Close.
 */
@Composable
fun LandStoryCard(
    story: LandStoryUi,
    onOpenRun: (RunTarget) -> Unit,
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
                // "Bob · since Dec 4, 08:10" in one line: the name heavy, the time grey
                val since =
                    if (story.pending) {
                        stringResource(R.string.land_pending)
                    } else {
                        stringResource(R.string.land_since, formatRunTime(story.sinceMs))
                    }
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.W900, fontSize = 18.sp)) {
                            append(groupNames(story.owners))
                        }
                        withStyle(SpanStyle(color = colors.inkSecondary)) { append(" · $since") }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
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
        RunLine(story.run, story.owners.members.any { it.id == story.run.claimer.id }, onOpenRun)
        EarningLines(story)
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
 * The run that took the land as one row, "Run · 4.0 ha ›" when its runner holds the land ([byHolder]), else "Bob's run
 * · 2.1 ha ›" (the land it claimed left out when not known), with "Loop closed by hand" under it for a closing claim.
 * The row is the button that opens the run (read out as "Open run"); without a run to open it is plain text.
 */
@Composable
private fun RunLine(
    run: StoryRunUi,
    byHolder: Boolean,
    onOpenRun: (RunTarget) -> Unit,
) {
    val colors = LocalGebitesColors.current
    val amount = run.claimM2?.let { stringResource(R.string.ha_value, formatHa(it)) }
    val name = run.claimer.name ?: UNKNOWN_NAME
    val text =
        when {
            byHolder && amount != null -> stringResource(R.string.land_run_row, amount)
            byHolder -> stringResource(R.string.land_run_row_plain)
            run.claimer.isMe && amount != null -> stringResource(R.string.land_run_yours, amount)
            run.claimer.isMe -> stringResource(R.string.land_run_yours_plain)
            amount != null -> stringResource(R.string.land_run_of, name, amount)
            else -> stringResource(R.string.land_run_of_plain, name)
        }
    val target = run.target
    Row(
        Modifier
            .fillMaxWidth()
            .padding(end = 10.dp)
            .heightIn(min = 48.dp)
            .clip(RunRowShape)
            .then(
                if (target != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.open_run),
                        onClick = { onOpenRun(target) },
                    )
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (target != null) colors.primary else colors.ink,
            )
            if (run.closedByHand) {
                Text(
                    stringResource(R.string.story_closed_by_hand),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        }
        if (target != null) {
            Icon(
                painterResource(R.drawable.ic_chevron_end),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = colors.primary,
            )
        }
    }
}

private val RunRowShape = RoundedCornerShape(8.dp)

/**
 * What the land earns (rules 30 to 32), as one row of chips with their detail in small grey: "−25 % aged" with
 * "−50 % from Feb 5", "+10 % group" with "3 runners", and "+12 steal"; nothing when there is nothing to say.
 */
@Composable
private fun EarningLines(story: LandStoryUi) {
    val s = scoreStrings()
    val effects =
        listOfNotNull(
            story.aging?.let { agingEffect(s, it, System.currentTimeMillis(), shownMs = story.shownMs) },
            groupEffect(s, story.groupBonusPercent, story.runners),
            stealEffect(s, story.stealPoints),
        )
    if (effects.isNotEmpty()) EffectRow(effects, Modifier.padding(end = 10.dp))
}

/** [effects] side by side, each chip with its detail after it, wrapping when they do not fit on one line. */
@Composable
private fun EffectRow(
    effects: List<EffectUi>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    FlowRow(
        modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        effects.forEach { effect ->
            // Chip and detail read as one; the detail goes under its chip when both do not fit (large fonts)
            FlowRow(
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                effect.label?.let { EffectChip(it, effect.effect) }
                effect.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary) }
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
