package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.lightText
import de.gebites.app.ui.theme.primaryShadow
import de.gebites.app.ui.theme.softShadow

/*
 * The parts every screen of the new look is made of (concept, Look > Dock): light titles, pale blocks of rows, big and
 * small buttons, bare and floating icon buttons, bottom sheets.
 */

/** Below this [textWidthDp] rows and titles are smaller. */
internal const val COMPACT_DP = 380f

/** The window's width. */
@Composable
internal fun screenWidth(): Dp =
    with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width
            .toDp()
    }

/** The window's height. */
@Composable
internal fun screenHeight(): Dp =
    with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height
            .toDp()
    }

/** The least map that stays free between the header and a card with a list, and the least of the list that shows. */
private val MapRoom = 160.dp
internal val ListLeast = 96.dp

/**
 * How high the list in a card in the dock's place may be, so the map keeps room for the land the card is about:
 * [headerBottom] is where the map's header ends, [around] what the card takes besides its list.
 */
@Composable
internal fun mapCardListMax(
    headerBottom: Dp,
    around: Dp,
): Dp = mapCardRoom(headerBottom, around).coerceAtLeast(ListLeast)

/** What the map leaves for a card in the dock's place, without [around]; may be less than its list needs at least. */
@Composable
internal fun mapCardRoom(
    headerBottom: Dp,
    around: Dp,
): Dp {
    val below = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + DOCK_GUTTER
    return screenHeight() - headerBottom - MapRoom - around - below
}

/** Tells [onSpace] the room from this one's top to the bottom of the screen, each time it is placed. */
@Composable
internal fun Modifier.reportsSpace(onSpace: (Dp) -> Unit): Modifier {
    val density = LocalDensity.current
    return onGloballyPositioned { card ->
        val below = card.findRootCoordinates().size.height - card.positionInRoot().y
        onSpace(with(density) { below.toDp() })
    }
}

/** The window's width in dp as the text sees it: less with large fonts. */
@Composable
internal fun textWidthDp(): Float = screenWidth().value / LocalDensity.current.fontScale

/** Disabled things show at this opacity. */
internal const val DISABLED = 0.45f

/** A screen's title or a month in large light letters, smaller only where the width does not hold it. */
@Composable
fun LightTitle(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 34.sp,
) {
    BasicText(
        text,
        modifier.semantics { heading() },
        style = lightText(size).copy(color = LocalGebitesColors.current.ink),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = size),
    )
}

/** An [icon] in blue on a pale blue disc, before a rule or something new. */
@Composable
fun IconDisc(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    val colors = LocalGebitesColors.current
    Box(modifier.size(size).background(colors.primaryTint, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(size * ICON_PART), tint = colors.primary)
    }
}

private const val ICON_PART = 0.54f

/** The quiet name of the block under it ("This device", "In short"). */
@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.padding(start = 4.dp).semantics { heading() },
        style = boardText(16.sp, FontWeight.W600),
        color = LocalGebitesColors.current.inkSecondary,
    )
}

/** The rows of a [Block]. */
class BlockScope internal constructor() {
    internal val items = mutableListOf<@Composable () -> Unit>()

    fun item(content: @Composable () -> Unit) {
        items += content
    }
}

private val BLOCK_CORNER = 24.dp
private val BlockShape = RoundedCornerShape(BLOCK_CORNER)

/** A pale rounded block of rows on a white screen or sheet, a thin line between each two; nothing without rows. */
@Composable
fun Block(
    modifier: Modifier = Modifier,
    build: BlockScope.() -> Unit,
) {
    val colors = LocalGebitesColors.current
    val items = BlockScope().apply(build).items
    if (items.isEmpty()) return
    Column(modifier.fillMaxWidth().clip(BlockShape).background(colors.ground, BlockShape)) {
        items.forEachIndexed { i, item ->
            if (i > 0) BlockDivider()
            item()
        }
    }
}

/**
 * Row [index] of [count] in a lazy list as part of one [Block]: the pale ground, the block's corners at its first and
 * last row, and the line over every other.
 */
@Composable
fun BlockPart(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val top = if (index == 0) BLOCK_CORNER else 0.dp
    val bottom = if (index == count - 1) BLOCK_CORNER else 0.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    Column(modifier.fillMaxWidth().clip(shape).background(LocalGebitesColors.current.ground, shape)) {
        if (index > 0) BlockDivider()
        content()
    }
}

/** The thin line between two rows. */
@Composable
fun BlockDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalGebitesColors.current.divider))
}

/**
 * A row of a [Block], at least 60 dp high: an [icon] in blue (or a [badge] in its place), [title] over [text], and what stands at its [end]; with
 * [chevron] it leads to a screen. Tappable with [onClick].
 */
@Composable
fun BlockRow(
    title: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    badge: (@Composable () -> Unit)? = null,
    text: String? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    chevron: Boolean = false,
    titleColor: Color = LocalGebitesColors.current.ink,
    end: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        enabled = enabled,
                        onClickLabel = onClickLabel,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ).alpha(if (enabled) 1f else DISABLED)
            .heightIn(min = 60.dp)
            .padding(horizontal = 18.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(painterResource(it), contentDescription = null, Modifier.size(22.dp), tint = colors.primary)
        }
        badge?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = boardText(16.sp, FontWeight.W800), color = titleColor)
            text?.let { Text(it, style = boardText(14.sp, FontWeight.W600), color = colors.inkSecondary) }
        }
        end?.invoke(this)
        if (chevron) {
            Icon(
                painterResource(R.drawable.ic_chevron_end),
                contentDescription = null,
                Modifier.size(20.dp),
                tint = colors.primary,
            )
        }
    }
}

/** How a [BigButton] or [SmallButton] looks: the main action, a second one, or a final one (red on a pale red). */
enum class ButtonLook { MAIN, TINT, DANGER }

@Composable
private fun ButtonLook.fill(): Color =
    LocalGebitesColors.current.let {
        when (this) {
            ButtonLook.MAIN -> it.primary
            ButtonLook.TINT -> it.primaryTint
            ButtonLook.DANGER -> it.dangerTint
        }
    }

@Composable
private fun ButtonLook.ink(): Color =
    LocalGebitesColors.current.let {
        when (this) {
            ButtonLook.MAIN -> it.surface
            ButtonLook.TINT -> it.primary
            ButtonLook.DANGER -> it.danger
        }
    }

/**
 * A screen's or a card's large button, 60 dp high: the main one in blue with its glow, others tinted. It takes the
 * width given ([modifier]); disabled it fades.
 */
@Composable
fun BigButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    look: ButtonLook = ButtonLook.MAIN,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
) {
    val colors = LocalGebitesColors.current
    val ink = look.ink()
    Row(
        modifier
            .alpha(if (enabled) 1f else DISABLED)
            .then(if (look == ButtonLook.MAIN && enabled) Modifier.primaryShadow(colors, CircleShape) else Modifier)
            .clip(CircleShape)
            .background(look.fill(), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(painterResource(it), contentDescription = null, Modifier.size(24.dp), tint = ink) }
        Text(label, style = boardText(18.sp, FontWeight.W800), color = ink, textAlign = TextAlign.Center)
    }
}

/** A button in a card or a row, 48 dp high ("Show", "Connect"), tinted unless it is the main one. */
@Composable
fun SmallButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    look: ButtonLook = ButtonLook.TINT,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .alpha(if (enabled) 1f else DISABLED)
            .clip(CircleShape)
            .background(look.fill(), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = boardText(16.sp, FontWeight.W800), color = look.ink(), textAlign = TextAlign.Center)
    }
}

/** An action of a card or a sheet as text, 48 dp high, in blue unless in another [color] (red for a final one). */
@Composable
internal fun TextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalGebitesColors.current.primary,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .alpha(if (enabled) 1f else DISABLED)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = ActionSides, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = boardText(16.sp, FontWeight.W800), color = color)
    }
}

/** Room at the sides of a [TextAction]'s text. */
internal val ActionSides = 8.dp

/** One of a few [options] to choose, on a pale track, the chosen one white; 48 dp to tap. */
@Composable
internal fun <T> Segments(
    options: List<Pair<T, String>>,
    chosen: T,
    onChange: (T) -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.RadioButton,
    enabled: Boolean = true,
) {
    val colors = LocalGebitesColors.current
    val sides = if (textWidthDp() < COMPACT_DP) 12.dp else 16.dp
    Box(modifier.alpha(if (enabled) 1f else DISABLED)) {
        Box(Modifier.matchParentSize().padding(vertical = 3.dp).background(colors.ground, CircleShape))
        Row(Modifier.padding(horizontal = 3.dp).selectableGroup()) {
            for ((option, label) in options) {
                val on = option == chosen
                Box(
                    Modifier
                        .clip(CircleShape)
                        .selectable(selected = on, enabled = enabled, role = role, onClick = { onChange(option) })
                        .heightIn(min = 48.dp)
                        .padding(vertical = 6.dp)
                        .then(if (on) Modifier.optionGround(colors.surface) else Modifier)
                        .heightIn(min = 36.dp)
                        .padding(horizontal = sides),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = boardText(14.sp, FontWeight.W800),
                        color = if (on) colors.ink else colors.inkSecondary,
                    )
                }
            }
        }
    }
}

/** The chosen option's white pill, with a small soft shadow on its track. */
private fun Modifier.optionGround(surface: Color): Modifier =
    softShadow(CircleShape, blur = 6.dp, offsetY = 2.dp).background(surface, CircleShape)

/** An icon to tap without a shape of its own, 48 dp around it. */
@Composable
fun IconTap(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalGebitesColors.current.ink,
    size: Dp = 22.dp,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), description, Modifier.size(size), tint = tint)
    }
}

/** A round white button with the soft shadow, 48 dp, over the map or a pale screen. */
@Composable
fun FloatingIconButton(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalGebitesColors.current.ink,
) {
    IconTap(
        icon,
        description,
        onClick,
        modifier.boardCard(LocalGebitesColors.current, CircleShape),
        tint = tint,
    )
}

/** The small round "?" beside a line that opens How it works. */
@Composable
fun HelpMark(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Box(modifier.size(20.dp).background(colors.divider, CircleShape), contentAlignment = Alignment.Center) {
        Text("?", style = boardText(13.sp, FontWeight.W800), color = colors.inkSecondary)
    }
}

internal val SheetShape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)

/** A white bottom sheet over the dimmed map, its [title] beside an X; it scrolls when it is higher than the screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalGebitesColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = SheetShape,
        containerColor = colors.surface,
        contentColor = colors.ink,
        scrimColor = colors.ink.copy(alpha = 0.35f),
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    Modifier.weight(1f).semantics { heading() },
                    style = boardText(20.sp, FontWeight.W900),
                    color = colors.ink,
                )
                IconTap(R.drawable.ic_close, stringResource(R.string.close), onDismiss)
            }
            content()
        }
    }
}
