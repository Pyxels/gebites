package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.GebitesColors
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.softShadow

private val PlayerCardShape = RoundedCornerShape(30.dp)
private val PlayerTopShape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
private val EntryShape = RoundedCornerShape(14.dp)

/** The list scrolls within this height, less where the map would not keep room for the player's land. */
private val EntriesMax = 240.dp

/** The room between the list and the bottom of the card. */
private val EntriesBelow = 16.dp

/** The player's large initial and its white edge, and how far they stand out over the card's top. */
private val FaceSide = 78.dp
private val FaceEdge = 5.dp
private val FaceAbove = 22.dp

/** What the player view's card does; [onCardSpace] gets the room the card takes at the bottom of the screen. */
class PlayerViewActions(
    val onSelectRun: (Long) -> Unit = {},
    val onClose: () -> Unit = {},
    val onCardSpace: (Dp) -> Unit = {},
    /** The bell: follow the player of that id, or no longer. */
    val onFollow: (playerId: String, follow: Boolean) -> Unit = { _, _ -> },
)

/**
 * The player view's card, told apart from other cards by its top in the player's soft colour with their large initial
 * breaking out of it (concept, Look > Dock): name, rank, points and land now ([standing], their row of this season's
 * standings; without one the land alone), the bell that follows them ([following], null without one: my own card, or
 * an older server), Close, and their runs that claimed land and the land others took from them, newest first, as a
 * line in time that scrolls; a tap on an entry frames it on the map.
 */
@Composable
fun PlayerViewCard(
    view: PlayerViewUi,
    standing: StandingUi?,
    actions: PlayerViewActions,
    modifier: Modifier = Modifier,
    following: Boolean? = null,
    /** My own name, for the initial on my card. */
    myName: String = "",
    /** Where the map's header ends. */
    headerBottom: Dp = 0.dp,
) {
    val colors = LocalGebitesColors.current
    val room = mapCardRoom(headerBottom, FaceAbove + EntriesBelow)
    // From the top of the initial to the bottom of the screen: the map frames the land above it
    Box(modifier.fillMaxWidth().reportsSpace(actions.onCardSpace).padding(top = FaceAbove)) {
        // The list gets what the top leaves, in one go: the map frames the land by the card's first height
        Layout(
            contents =
                listOf(
                    { PlayerTop(view, standing, actions, following) },
                    { Entries(view, actions.onSelectRun) },
                ),
            modifier = Modifier.fillMaxWidth().boardCard(colors, PlayerCardShape).padding(bottom = EntriesBelow),
        ) { (tops, lists), constraints ->
            val loose = constraints.copy(minHeight = 0)
            val top = tops.first().measure(loose)
            val most = (room.roundToPx() - top.height).coerceIn(ListLeast.roundToPx(), EntriesMax.roundToPx())
            val left = (constraints.maxHeight - top.height).coerceAtLeast(0)
            val list = lists.first().measure(loose.copy(maxHeight = minOf(most, left)))
            layout(top.width, top.height + list.height) {
                top.placeRelative(0, 0)
                list.placeRelative(0, top.height)
            }
        }
        Face(view.player, myName, Modifier.offset(x = 20.dp, y = -FaceAbove))
    }
}

/** The runs that claimed land and the land others took, newest first; one line when there are none. */
@Composable
private fun Entries(
    view: PlayerViewUi,
    onSelect: (Long) -> Unit,
) {
    val colors = LocalGebitesColors.current
    // The signed rows say what they are; the list keeps "Land claimed and lost" as its spoken name
    val listName = stringResource(R.string.player_runs)
    if (view.entries.isEmpty()) {
        Text(
            stringResource(R.string.player_runs_empty),
            Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp),
            style = boardText(16.sp, FontWeight.W600),
            color = colors.inkSecondary,
        )
    } else {
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 4.dp)
                .semantics { contentDescription = listName },
        ) {
            itemsIndexed(view.entries, key = { _, entry -> entry.seq }) { i, entry ->
                PlayerEntryRow(
                    entry,
                    Color(view.player.color.base),
                    first = i == 0,
                    last = i == view.entries.lastIndex,
                    selected = entry.seq == view.selectedSeq,
                    onClick = { onSelect(entry.seq) },
                )
            }
        }
    }
}

/** The card's coloured top: the name beside the initial, the bell and Close, and rank, points and land in numbers. */
@Composable
private fun PlayerTop(
    view: PlayerViewUi,
    standing: StandingUi?,
    actions: PlayerViewActions,
    following: Boolean?,
) {
    val colors = LocalGebitesColors.current
    val name = ownerName(view.player)
    val pastel = Color(view.player.color.pastel)
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.linearGradient(listOf(pastel, lerp(pastel, Color.White, 0.45f))), PlayerTopShape)
            .padding(bottom = 14.dp),
    ) {
        // With large fonts on a narrow screen the name goes below the buttons, so it keeps its room
        val width = textWidthDp()
        val beside = width >= NAME_BESIDE_DP
        Column(Modifier.heightIn(min = 76.dp).padding(start = 122.dp, end = 10.dp, top = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                if (beside) PlayerName(name, Modifier.weight(1f).padding(top = 10.dp)) else Spacer(Modifier.weight(1f))
                following?.let { on -> FollowBell(name, on, onChange = { actions.onFollow(view.player.id, it) }) }
                IconTap(R.drawable.ic_close, stringResource(R.string.close), actions.onClose)
            }
            if (!beside) PlayerName(name, Modifier.padding(end = 8.dp, bottom = 8.dp))
        }
        // On a player's colour grey is too pale
        Figures(playerFigures(view, standing), Modifier.padding(horizontal = 18.dp), labelColor = colors.ink)
    }
}

/** From this width of the screen over the font scale on, a player's name stands beside the bell and Close. */
private const val NAME_BESIDE_DP = 300f

@Composable
private fun PlayerName(
    name: String,
    modifier: Modifier = Modifier,
) {
    BasicText(
        name,
        modifier.semantics { heading() },
        style = boardText(23.sp, FontWeight.W800).copy(color = LocalGebitesColors.current.ink),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 23.sp, stepSize = 1.sp),
    )
}

/** Rank (none before the first points, rule 5), points and land; without a [standing] the land alone. */
@Composable
private fun playerFigures(
    view: PlayerViewUi,
    standing: StandingUi?,
): List<Figure> =
    listOfNotNull(
        standing?.takeIf { it.ranked }?.let { Figure(formatOrdinal(it.rank), stringResource(R.string.figure_rank)) },
        standing?.let { Figure(formatPoints(it.pointsTenths), stringResource(R.string.figure_points)) },
        Figure(formatHa(view.heldM2), stringResource(R.string.figure_land)),
    )

/** [player]'s large initial (of [myName] for me) on their colour with a white edge; only a picture, their name is beside it. */
@Composable
private fun Face(
    player: OwnerUi,
    myName: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val text = initialOf(if (player.isMe) myName else player.name.orEmpty())
    // As large as the circle holds, whatever the font size: it is read from the name
    val size = with(LocalDensity.current) { (FaceSide * 0.47f).toSp() }
    Box(
        modifier
            .size(FaceSide + FaceEdge * 2)
            .softShadow(CircleShape, colors.ink.copy(alpha = 0.2f), blur = 18.dp, offsetY = 8.dp)
            .background(colors.surface, CircleShape)
            .padding(FaceEdge)
            .background(Color(player.color.base), CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = boardText(size, FontWeight.W800),
            color = Color(player.color.badgeText),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** The bell that follows the player called [name]: filled while [on]. A switch for a screen reader. */
@Composable
private fun FollowBell(
    name: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Icon(
        painterResource(if (on) R.drawable.ic_bell_on else R.drawable.ic_bell),
        contentDescription = stringResource(R.string.follow_player, name),
        modifier =
            modifier
                .clip(CircleShape)
                .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
                // 48 dp to tap
                .padding(13.dp)
                .size(22.dp),
        tint = if (on) colors.primary else colors.ink,
    )
}

/** The dot of an entry on the line in time, and where its middle is in the row. */
private val DotSide = 16.dp
private val DotAt = 16.dp

/**
 * An entry in the list, on the line in time from the one before to the one after ([first], [last]): a dot in the
 * player's [color] for a run, a ring in the taker's for a loss; when; for a run whom it took land from, with whom it
 * is shared and the land it claimed; for a loss who took it and how much.
 */
@Composable
private fun PlayerEntryRow(
    entry: PlayerEntryUi,
    color: Color,
    first: Boolean,
    last: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val loss = entry as? PlayerLossUi
    val ring = loss?.let { it.takers.firstOrNull()?.let { taker -> Color(taker.color.base) } ?: colors.inkSecondary }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(EntryShape)
            .background(if (selected) colors.ground else Color.Transparent)
            .drawBehind { entryMark(ring ?: color, ring != null, first, last, colors) }
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.player_run_show), onClick = onClick)
            .semantics { this.selected = selected }
            .padding(start = 40.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(formatRunTime(entry.atMs), style = boardText(16.sp, FontWeight.W900), color = colors.ink)
            val facts =
                when (entry) {
                    is PlayerRunUi -> runFacts(entry)
                    is PlayerLossUi -> stringResource(R.string.player_loss_by, ownerNames(entry.takers))
                }
            facts?.let { Text(it, style = boardText(14.sp, FontWeight.W600), color = colors.inkSecondary) }
        }
        Text(
            when (entry) {
                is PlayerRunUi -> stringResource(R.string.player_run_land, formatHa(entry.claimM2))
                is PlayerLossUi -> stringResource(R.string.player_loss_land, formatHa(entry.takenM2))
            },
            style = boardText(16.sp, FontWeight.W900),
            color = if (loss != null) colors.inkSecondary else colors.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** The dot (or [ring]) of an entry in [color], with the line in time above it unless [first] and below unless [last]. */
private fun DrawScope.entryMark(
    color: Color,
    ring: Boolean,
    first: Boolean,
    last: Boolean,
    colors: GebitesColors,
) {
    val center = Offset(DotAt.toPx(), size.height / 2)
    val radius = DotSide.toPx() / 2
    val line = 2.dp.toPx()
    if (!first) drawLine(colors.divider, Offset(center.x, 0f), center, line)
    if (!last) drawLine(colors.divider, center, Offset(center.x, size.height), line)
    drawCircle(color, radius, center)
    if (ring) drawCircle(colors.surface, radius - 4.dp.toPx(), center)
}

/**
 * "From You and Bob, with Cleo", either part alone, or null when the run took from nobody and ran alone; a loop
 * closed by hand adds ", closed by hand" ("Closed by hand" alone).
 */
@Composable
private fun runFacts(run: PlayerRunUi): String? {
    val from = run.takenFrom.takeIf { it.isNotEmpty() }?.let { ownerNames(it) }
    val shared = run.sharedWith.takeIf { it.isNotEmpty() }?.let { ownerNames(it) }
    val facts =
        when {
            from != null && shared != null -> stringResource(R.string.player_run_from_with, from, shared)
            from != null -> stringResource(R.string.player_run_from, from)
            shared != null -> stringResource(R.string.player_run_with, shared)
            else -> null
        }
    return when {
        !run.closedByHand -> facts
        facts != null -> stringResource(R.string.player_run_closed_too, facts)
        else -> stringResource(R.string.player_run_closed)
    }
}
