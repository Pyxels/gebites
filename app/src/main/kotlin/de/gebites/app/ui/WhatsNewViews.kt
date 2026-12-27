package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.InfoChip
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
    /** "What's new" in the settings: every entry. */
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
        "recenter" -> R.drawable.ic_recenter
        "replay" -> R.drawable.ic_replay
        "settings" -> R.drawable.ic_settings
        "standings" -> R.drawable.ic_standings
        "sync" -> R.drawable.ic_sync
        else -> null
    }

/** The map's card after an update: the first of [entries] by name and how many more, with Show and an X. */
@Composable
fun WhatsNewCard(
    entries: List<WhatsNewEntry>,
    actions: WhatsNewActions,
    modifier: Modifier = Modifier,
) {
    val first = entries.firstOrNull() ?: return
    NewsCard(
        title = stringResource(R.string.whats_new),
        onDismiss = actions.onDismiss,
        modifier = modifier,
        text =
            if (entries.size == 1) {
                first.title
            } else {
                pluralStringResource(R.plurals.whats_new_more, entries.size - 1, first.title, entries.size - 1)
            },
        action = stringResource(R.string.whats_new_show),
        onAction = actions.onOpen,
    )
}

/**
 * The What's new list: a card per entry with what changed and, where there is something to see, a button to it; under
 * a heading per version with [byVersion] (the settings' list of all).
 */
@Composable
fun WhatsNewScreen(
    entries: List<WhatsNewEntry>,
    actions: WhatsNewActions,
    modifier: Modifier = Modifier,
    byVersion: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    HeaderedScreen(stringResource(R.string.whats_new), actions.onClose, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Without versions one group without a heading
            entries.groupBy { it.version.takeIf { byVersion } }.forEach { (version, group) ->
                version?.let {
                    item(key = it) {
                        Text(
                            stringResource(R.string.whats_new_version, it),
                            Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() },
                            style = boardText(14.sp, FontWeight.W800),
                            color = colors.inkSecondary,
                        )
                    }
                }
                items(group, key = { it.id }) { EntryCard(it, actions.onTry) }
            }
        }
    }
}

@Composable
private fun EntryCard(
    entry: WhatsNewEntry,
    onTry: (WhatsNewTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = if (entry.open == null) 14.dp else 2.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            whatsNewIcon(entry.icon)?.let {
                Icon(painterResource(it), contentDescription = null, Modifier.size(24.dp), tint = colors.ink)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                Text(entry.text, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (entry.rule) InfoChip(stringResource(R.string.whats_new_rule))
                    Text(
                        formatShortDay(dayMs(entry.date)),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                    )
                }
            }
        }
        entry.open?.let { target ->
            TextButton(onClick = { onTry(target) }, Modifier.align(Alignment.End)) {
                Text(
                    stringResource(if (target.howItWorks != null) R.string.how_it_works else R.string.whats_new_try),
                    style = MaterialTheme.typography.labelLarge,
                )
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
