package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.whatsnew.WhatsNewEntry
import de.gebites.app.whatsnew.WhatsNewTarget
import java.time.LocalDate
import java.time.ZoneId

/** What the What's new list shows: the entries this phone has not seen ([New], from the map's card) or [All]. */
enum class WhatsNewList { New, All }

/** What the What's new card and list do. */
class WhatsNewActions(
    /** Show on the map's card. */
    val onOpen: () -> Unit = {},
    /** "What's new" on the You screen: every entry. */
    val onOpenAll: () -> Unit = {},
    /** The card's X. */
    val onDismiss: () -> Unit = {},
    /** Back on the list: its entries are seen. */
    val onClose: () -> Unit = {},
    /** An entry's button. */
    val onTry: (WhatsNewTarget) -> Unit = {},
)

/** The icons an entry may name; the web app has the same ones. */
@DrawableRes
internal fun whatsNewIcon(name: String): Int? =
    when (name) {
        "award_landmarks" -> R.drawable.ic_award_landmarks
        "award_team" -> R.drawable.ic_award_team
        "bell" -> R.drawable.ic_bell
        "check" -> R.drawable.ic_check
        "clock" -> R.drawable.ic_clock
        "crown" -> R.drawable.ic_crown
        "history" -> R.drawable.ic_history
        "import" -> R.drawable.ic_import
        "list" -> R.drawable.ic_list
        "photo" -> R.drawable.ic_photo
        "react" -> R.drawable.ic_react
        "recenter" -> R.drawable.ic_recenter
        "replay" -> R.drawable.ic_replay
        "settings" -> R.drawable.ic_settings
        "standings" -> R.drawable.ic_standings
        "sync" -> R.drawable.ic_sync
        else -> null
    }

/**
 * The map's card after an update: the first of [entries] by name and how many more, with Show and an X. Its first line
 * names the version, so it reads as news of the app and not of the game.
 */
@Composable
fun WhatsNewCard(
    entries: List<WhatsNewEntry>,
    actions: WhatsNewActions,
    modifier: Modifier = Modifier,
) {
    val first = entries.firstOrNull() ?: return
    val colors = LocalGebitesColors.current
    Column(modifier.fillMaxWidth().boardCard(colors).padding(start = 18.dp, end = 8.dp, top = 4.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.whats_new_in, versionsOf(entries).first().first),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            IconTap(R.drawable.ic_close, stringResource(R.string.close), actions.onDismiss, size = 20.dp)
        }
        Row(Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(first.title, style = boardText(18.sp, FontWeight.W900), color = colors.ink)
                if (entries.size > 1) {
                    Text(
                        pluralStringResource(R.plurals.whats_new_more, entries.size - 1, entries.size - 1),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkSecondary,
                    )
                }
            }
            SmallButton(stringResource(R.string.whats_new_show), actions.onOpen)
        }
    }
}

/** [entries] by version, the newest first, each version's entries in the order they have. */
internal fun versionsOf(entries: List<WhatsNewEntry>): List<Pair<String, List<WhatsNewEntry>>> =
    entries.groupBy { it.version }.toList().sortedByDescending { (_, of) -> of.maxOf { it.id } }

/**
 * The What's new list: a row per entry with what changed and, where there is something to see, a link to it, under a
 * heading per version.
 */
@Composable
fun WhatsNewScreen(
    entries: List<WhatsNewEntry>,
    actions: WhatsNewActions,
    modifier: Modifier = Modifier,
) {
    HeaderedScreen(stringResource(R.string.whats_new), actions.onClose, modifier) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            versionsOf(entries).forEachIndexed { v, (version, group) ->
                item(key = version) {
                    SectionLabel(
                        stringResource(R.string.you_version, version),
                        Modifier.padding(top = if (v > 0) 18.dp else 0.dp),
                    )
                }
                itemsIndexed(group, key = { _, entry -> entry.id }) { i, entry ->
                    if (i > 0) BlockDivider()
                    EntryRow(entry, actions.onTry)
                }
            }
        }
    }
}

@Composable
private fun EntryRow(
    entry: WhatsNewEntry,
    onTry: (WhatsNewTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = if (entry.open == null) 16.dp else 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        whatsNewIcon(entry.icon)?.let { IconDisc(it) }
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = boardText(18.sp, FontWeight.W800), color = colors.ink)
            Text(
                entry.text,
                Modifier.padding(top = 2.dp, bottom = 6.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (entry.rule) {
                    Text(
                        stringResource(R.string.whats_new_rule),
                        style = boardText(14.sp, FontWeight.W800),
                        color = colors.primary,
                    )
                }
                Text(
                    formatShortDay(dayMs(entry.date)),
                    style = boardText(14.sp, FontWeight.W600),
                    color = colors.inkSecondary,
                )
            }
            entry.open?.let { target ->
                val label = if (target.howItWorks != null) R.string.how_it_works else R.string.whats_new_try
                Row(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = { onTry(target) })
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(label), style = boardText(16.sp, FontWeight.W800), color = colors.primary)
                    Icon(
                        painterResource(R.drawable.ic_chevron_end),
                        contentDescription = null,
                        Modifier.size(17.dp),
                        tint = colors.primary,
                    )
                }
            }
        }
    }
}

/** The start of the day [date] ("2026-12-26") here, so it shows as that day. */
private fun dayMs(date: String): Long =
    LocalDate
        .parse(date)
        .atStartOfDay(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

/** The section of "How it works" this opens, null for another screen. */
internal val WhatsNewTarget.howItWorks: HelpTopic?
    get() =
        when (this) {
            WhatsNewTarget.HowLandmarks -> HelpTopic.LANDMARKS

            WhatsNewTarget.HowAwards -> HelpTopic.AWARDS

            WhatsNewTarget.HowPoints -> HelpTopic.POINTS

            WhatsNewTarget.HowLoops -> HelpTopic.LOOPS

            WhatsNewTarget.Standings, WhatsNewTarget.Landmarks, WhatsNewTarget.History, WhatsNewTarget.Import,
            -> null
        }
