package de.gebites.app.ui

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.gebites.app.R
import de.gebites.app.ui.map.LandmarkDrawables
import de.gebites.app.ui.map.hasLocationPermission
import de.gebites.app.ui.map.lastKnownLocation
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.softShadow
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.landmark.LandmarkIcons
import de.gebites.core.landmark.Landmarks
import kotlinx.coroutines.delay

private val PickCardShape = RoundedCornerShape(24.dp)
private val PillShape = RoundedCornerShape(24.dp)

/** The pin's size; its tip (with the white edge) stands [PinTip] below its top. */
private val PinWidth = 40.dp
private val PinHeight = 52.dp
private val PinTip = 51.dp

/** The pin's drop, drawn for [PinWidth] by [PinHeight]. */
private val PinShape =
    GenericShape { size, _ ->
        val u = size.width / 40f
        moveTo(20 * u, 50 * u)
        cubicTo(20 * u, 50 * u, 4 * u, 30 * u, 4 * u, 18 * u)
        arcTo(Rect(4 * u, 2 * u, 36 * u, 34 * u), 180f, 180f, forceMoveTo = false)
        cubicTo(36 * u, 30 * u, 20 * u, 50 * u, 20 * u, 50 * u)
        close()
    }

/** The pin where the spot is not allowed: the grey of a landmark nobody holds. */
private val BlockedPin = Color(UNHELD_LANDMARK_FILL)

/** How long "Your location is not known yet" shows. */
internal const val NO_FIX_MS = 3_000L

/**
 * Picking a spot for a new landmark over the map: a card on top says what to do or, in red, why no landmark can go
 * here (a screen reader hears the reason once the map comes to rest, not during a pan), with [feedback] (the Feedback
 * button in feedback mode) beside it; a pin fixed at the centre of the map, which moves under it (blue where allowed,
 * grey where not); and at the bottom "My location" (with location permission, precise or approximate, checked again on
 * each return to the app; a short line when no position is known), Cancel and "Place here" (only where allowed).
 */
@Composable
fun LandmarkPickingScreen(
    picking: PickingUi,
    actions: ProposeActions,
    modifier: Modifier = Modifier,
    feedback: (@Composable () -> Unit)? = null,
) {
    val reason = picking.refusal?.takeIf { picking.lon != null }?.let { refusalText(it) }
    // The reason as of the last time the map came to rest: what a screen reader hears
    var announced by remember { mutableStateOf("") }
    LaunchedEffect(picking.settled, reason) { if (picking.settled) announced = reason.orEmpty() }
    Box(modifier.fillMaxSize()) {
        // The tip on the very centre of the map (the map is full screen, under the system bars too)
        Pin(picking.allowed, Modifier.align(Alignment.Center).offset(y = PinHeight / 2 - PinTip))
        // Read out when the reason changes at rest, never with each step of a pan
        Box(
            Modifier.size(1.dp).semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = announced
            },
        )
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.align(Alignment.TopCenter).padding(horizontal = CARD_SIDES, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PickHint(reason, Modifier.weight(1f, fill = false))
                feedback?.invoke()
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .padding(start = CARD_SIDES, end = CARD_SIDES, bottom = DOCK_GUTTER),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                PickLocation(actions.onMyLocation)
                ButtonRow {
                    FloatingButton(stringResource(R.string.cancel), actions.onCancel)
                    BigButton(
                        stringResource(R.string.landmark_place_here),
                        actions.onPlace,
                        enabled = picking.allowed,
                    )
                }
            }
        }
    }
}

/** The pin of the new landmark: a drop with a white edge and hole, on a soft shadow. */
@Composable
private fun Pin(
    allowed: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val description = stringResource(R.string.landmark_pin)
    Box(
        modifier
            .size(PinWidth, PinHeight)
            .softShadow(PinShape, colors.ink.copy(alpha = 0.3f), blur = 6.dp, offsetY = 4.dp)
            .drawBehind {
                val drop = PinShape.createOutline(size, layoutDirection, this)
                drawOutline(drop, if (allowed) colors.primary else BlockedPin)
                drawOutline(drop, colors.surface, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
                drawCircle(colors.surface, 6.dp.toPx(), Offset(size.width / 2, 18.dp.toPx()))
            }.semantics { contentDescription = description },
    )
}

/** "Propose a landmark" over what to do, or in red over the [reason] why not here. */
@Composable
private fun PickHint(
    reason: String?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(modifier.boardCard(colors, PickCardShape).padding(horizontal = 20.dp, vertical = 11.dp)) {
        Text(
            stringResource(R.string.landmark_propose),
            Modifier.semantics { heading() },
            style = boardText(16.sp, FontWeight.W800),
            color = colors.ink,
        )
        Text(
            reason ?: stringResource(R.string.landmark_pick_hint),
            style = boardText(16.sp, FontWeight.W600),
            color = if (reason != null) colors.danger else colors.ink,
        )
    }
}

/** "My location" as over the dock, with the short line while no position is known; nothing without permission. */
@Composable
private fun PickLocation(onMyLocation: (lon: Double, lat: Double) -> Unit) {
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
        Modifier.padding(end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (noFix > 0) {
            Text(
                stringResource(R.string.landmark_no_location),
                Modifier
                    .weight(1f, fill = false)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .boardCard(colors, PillShape)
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

/** A second [BigButton] over the map: white with the soft shadow, where the tint would drown in the land. */
@Composable
private fun FloatingButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .boardCard(colors, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = boardText(18.sp, FontWeight.W800), color = colors.primary, textAlign = TextAlign.Center)
    }
}

/** Whether the app may use the location, asked again each time the app comes back (from the settings, say). */
@Composable
internal fun locationPermission(context: Context): Boolean {
    var granted by remember(context) { mutableStateOf(hasLocationPermission(context)) }
    LifecycleResumeEffect(context) {
        granted = hasLocationPermission(context)
        onPauseOrDispose {}
    }
    return granted
}

/** The short reason a spot is not allowed, as the pin shows it. */
@Composable
private fun refusalText(refusal: SpotRefusal): String =
    when (refusal) {
        is SpotRefusal.TooClose -> {
            when {
                refusal.name.isEmpty() -> stringResource(R.string.landmark_pick_too_close_unnamed)
                refusal.expired -> stringResource(R.string.landmark_pick_too_close_expired, refusal.name)
                else -> stringResource(R.string.landmark_pick_too_close, refusal.name)
            }
        }

        SpotRefusal.TooMany -> {
            pluralStringResource(R.plurals.landmark_limit_message, Landmarks.MAX_PENDING, Landmarks.MAX_PENDING)
        }

        SpotRefusal.BadPosition -> {
            stringResource(R.string.landmark_pick_bad_position)
        }
    }

/**
 * The sheet of a new landmark: the name (1 to 40 characters, cleaned as the server does; the field keeps its own text
 * so fast typing loses nothing), the icons with the choice ringed, what happens next, the reason the last try
 * failed, and Cancel and Propose. Cancel and a swipe close it also while it is sending. After a try without answer
 * the name and the icon lock and Propose becomes Retry (the same proposal again).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProposeLandmarkSheet(
    sheet: ProposeSheetUi,
    actions: ProposeActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    var name by rememberSaveable(sheet.id) { mutableStateOf(sheet.name) }
    val editable = !sheet.sending && !sheet.locked
    AppSheet(stringResource(R.string.landmark_propose), actions.onCloseSheet, modifier) {
        NameField(
            // Locked: as it was sent
            name = if (sheet.locked) sheet.name else name,
            onName = {
                name = it
                actions.onName(it)
            },
            invalid = sheet.nameInvalid,
            enabled = editable,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel(stringResource(R.string.landmark_icon))
            IconGrid(sheet.icon, enabled = editable, onPick = actions.onIcon)
        }
        // What happens next as three chips; read out as one sentence
        val note = stringResource(R.string.landmark_note)
        FlowRow(
            Modifier.clearAndSetSemantics { contentDescription = note },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            InfoChip(
                pluralStringResource(R.plurals.landmark_note_approvals, Landmarks.YES_VOTES, Landmarks.YES_VOTES),
            )
            InfoChip(pluralStringResource(R.plurals.landmark_note_days, NOTE_DAYS, NOTE_DAYS))
            LandmarkBonusChip()
        }
        sheet.error?.let {
            Text(
                errorText(it),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = boardText(14.sp, FontWeight.W700),
                color = colors.danger,
            )
        }
        if (sheet.locked) {
            Text(
                stringResource(R.string.landmark_locked),
                style = boardText(16.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
        ButtonRow(Modifier.padding(top = 4.dp)) {
            BigButton(stringResource(R.string.cancel), actions.onCloseSheet, look = ButtonLook.TINT)
            BigButton(
                stringResource(
                    when {
                        sheet.sending -> R.string.landmark_proposing
                        sheet.locked -> R.string.landmark_retry
                        else -> R.string.landmark_propose_send
                    },
                ),
                actions.onPropose,
                enabled = sheet.canPropose,
            )
        }
    }
}

/** The name of a field of the sheet. */
@Composable
private fun FieldLabel(text: String) {
    Text(text, style = boardText(14.sp, FontWeight.W800), color = LocalGebitesColors.current.ink)
}

private val FieldShape = RoundedCornerShape(14.dp)

/** The landmark's name: a white field with a grey edge, blue with the focus and red when [invalid]. */
@Composable
private fun NameField(
    name: String,
    onName: (String) -> Unit,
    invalid: Boolean,
    enabled: Boolean,
) {
    val colors = LocalGebitesColors.current
    val label = stringResource(R.string.landmark_name)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    // The field's limit says it; a counter only near it
    val count =
        stringResource(R.string.landmark_name_count, name.length, Landmarks.MAX_NAME_CHARS)
            .takeIf { name.length >= Landmarks.MAX_NAME_CHARS - NAME_COUNT_FROM_END }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The field itself says its name to a screen reader
        Box(Modifier.clearAndSetSemantics {}) { FieldLabel(label) }
        BasicTextField(
            name,
            onName,
            Modifier.fillMaxWidth().semantics {
                contentDescription = label
                if (invalid && count != null) error(count)
            },
            enabled = enabled,
            textStyle = boardText(17.sp, FontWeight.W600).copy(color = colors.ink),
            keyboardOptions =
                KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            singleLine = true,
            interactionSource = source,
            cursorBrush = SolidColor(colors.primary),
        ) { field ->
            val edge =
                when {
                    invalid -> colors.danger
                    focused -> colors.primary
                    else -> colors.line
                }
            Box(
                Modifier
                    .alpha(if (enabled) 1f else DISABLED)
                    .border(2.dp, edge, FieldShape)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) { field() }
        }
        count?.let {
            Text(
                it,
                style = boardText(13.sp, FontWeight.W600),
                color = if (invalid) colors.danger else colors.inkSecondary,
            )
        }
    }
}

/** The name's counter shows from this many characters before the limit. */
private const val NAME_COUNT_FROM_END = 10

/** The days a proposal waits for its approvals ([Landmarks.EXPIRES_AFTER_MS]). */
private const val NOTE_DAYS = (Landmarks.EXPIRES_AFTER_MS / (24 * 60 * 60 * 1000L)).toInt()

/** The icons not chosen, faded while the grid is locked (sending, or after no answer). */
private const val DISABLED_ICON_ALPHA = 0.4f

/** An icon to pick is 48 dp to tap, as many side by side as fit with this gap. */
private val IconCell = 48.dp
private val IconGap = 4.dp

/** Every icon of [LandmarkIcons.ALL] as its marker, [selected] with a blue ring; the others fade unless [enabled]. */
@Composable
private fun IconGrid(
    selected: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = ((maxWidth + IconGap) / (IconCell + IconGap)).toInt().coerceAtLeast(1)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LandmarkIcons.ALL.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(IconGap)) {
                    row.forEach { icon ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            IconChoice(icon, icon == selected, enabled) { onPick(icon) }
                        }
                    }
                    // The last row keeps the columns
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun IconChoice(
    icon: String,
    chosen: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    val ring = LocalGebitesColors.current.primary
    Box(
        Modifier
            .size(IconCell)
            .alpha(if (enabled || chosen) 1f else DISABLED_ICON_ALPHA)
            .drawBehind {
                // Around the marker with a white gap, a little over the cell's edge
                if (chosen) drawCircle(ring, 25.5.dp.toPx(), style = Stroke(3.dp.toPx()))
            }.clip(CircleShape)
            .selectable(selected = chosen, enabled = enabled, role = Role.RadioButton, onClick = onPick),
        contentAlignment = Alignment.Center,
    ) {
        LandmarkBadge(icon, description = LandmarkDrawables.LABELS[icon]?.let { stringResource(it) } ?: icon)
    }
}

/** The friendly words for a failed proposal. */
@Composable
private fun errorText(error: ProposeError): String =
    when (error) {
        ProposeError.Offline -> {
            stringResource(R.string.offline)
        }

        ProposeError.Failed -> {
            stringResource(R.string.landmark_error_failed)
        }

        is ProposeError.Refused -> {
            when (error.code) {
                LandmarkRefusals.TOO_CLOSE -> {
                    stringResource(R.string.landmark_error_too_close)
                }

                LandmarkRefusals.TOO_MANY_PENDING -> {
                    pluralStringResource(
                        R.plurals.landmark_limit_message,
                        Landmarks.MAX_PENDING,
                        Landmarks.MAX_PENDING,
                    )
                }

                LandmarkRefusals.BAD_NAME -> {
                    pluralStringResource(
                        R.plurals.landmark_error_bad_name,
                        Landmarks.MAX_NAME_CHARS,
                        Landmarks.MAX_NAME_CHARS,
                    )
                }

                LandmarkRefusals.BAD_ICON -> {
                    stringResource(R.string.landmark_error_bad_icon)
                }

                LandmarkRefusals.BAD_POSITION -> {
                    stringResource(R.string.landmark_error_bad_position)
                }

                else -> {
                    stringResource(R.string.landmark_error_failed)
                }
            }
        }
    }
