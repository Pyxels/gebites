package de.gebites.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.gebites.app.R
import de.gebites.app.ui.map.LandmarkDrawables
import de.gebites.app.ui.map.hasLocationPermission
import de.gebites.app.ui.map.lastKnownLocation
import de.gebites.app.ui.theme.Effect
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.blocksMap
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.landmark.LandmarkIcons
import de.gebites.core.landmark.Landmarks
import kotlinx.coroutines.delay

private val PickCardShape = RoundedCornerShape(20.dp)

/** The pin's size; its drawing's tip lies at 21.3 of its 24 units, so it is lifted to stand on the centre. */
private val PinSize = 52.dp
private val PinLift = PinSize * (21.3f / 24f) - PinSize / 2

/** The pin's hole is centred 2 of its 24 units above its middle. */
private val PinHoleAbove = PinSize * (2f / 24f)

/** The pin where the spot is not allowed: a solid grey that stands out on land and streets alike. */
private val BlockedPin = Color(0xFF5B6478)

/** How long "Your location is not known yet" shows. */
internal const val NO_FIX_MS = 3_000L

/**
 * Picking a spot for a new landmark over the map: on top what to do, a pin fixed at the centre of the map that moves
 * under it (in primary blue where allowed, solid grey with the reason where not; a screen reader hears the reason
 * once the map comes to rest, not during a pan), and at the bottom "My location" (with location permission, precise
 * or approximate, checked again on each return to the app; a short line when no position is known), Cancel and "Place
 * here" (only where allowed). [feedback] is the Feedback button in feedback mode.
 */
@Composable
fun LandmarkPickingScreen(
    picking: PickingUi,
    actions: ProposeActions,
    modifier: Modifier = Modifier,
    feedback: (@Composable () -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    val context = LocalContext.current
    val reason = picking.refusal?.let { refusalText(it) }
    // The reason as of the last time the map came to rest: what a screen reader hears
    var announced by remember { mutableStateOf("") }
    LaunchedEffect(picking.settled, reason) { if (picking.settled) announced = reason.orEmpty() }
    val located = locationPermission(context)
    var noFix by remember { mutableIntStateOf(0) }
    LaunchedEffect(noFix) {
        if (noFix > 0) {
            delay(NO_FIX_MS)
            noFix = 0
        }
    }
    Box(modifier.fillMaxSize()) {
        // The pin over the very centre of the map (the map is full screen, under the system bars too), on a white
        // halo so it shows on any land
        Box(Modifier.align(Alignment.Center).size(6.dp).background(colors.ink.copy(alpha = 0.6f), CircleShape))
        Icon(
            painterResource(R.drawable.ic_landmark_unknown),
            contentDescription = null,
            modifier = Modifier.align(Alignment.Center).offset(y = -PinLift).size(PinSize + 8.dp),
            tint = colors.surface,
        )
        // The pin's hole filled white, so no badge shows through it
        Box(
            Modifier
                .align(Alignment.Center)
                .offset(y = -PinLift - PinHoleAbove)
                .size(PinSize / 4)
                .background(colors.surface, CircleShape),
        )
        Icon(
            painterResource(R.drawable.ic_landmark_unknown),
            contentDescription = stringResource(R.string.landmark_pin),
            modifier = Modifier.align(Alignment.Center).offset(y = -PinLift).size(PinSize),
            tint = if (picking.allowed) colors.primary else BlockedPin,
        )
        if (reason != null && picking.lon != null) {
            Text(
                reason,
                Modifier
                    .align(Alignment.Center)
                    .offset(y = 28.dp)
                    .boardCard(colors, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                style = boardText(13.sp, FontWeight.W800),
                color = colors.ink,
            )
        }
        // Read out when the reason changes at rest, never with each step of a pan
        Box(
            Modifier.size(1.dp).semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = announced
            },
        )
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(start = 14.dp, end = 14.dp, top = 16.dp)
                    .fillMaxWidth()
                    .boardCard(colors, PickCardShape)
                    .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.landmark_pick_hint),
                    Modifier.weight(1f),
                    style = boardText(17.sp, FontWeight.W800),
                    color = colors.ink,
                )
                feedback?.invoke()
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, bottom = 26.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (noFix > 0) {
                    Text(
                        stringResource(R.string.landmark_no_location),
                        Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .boardCard(colors, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        style = boardText(13.sp, FontWeight.W800),
                        color = colors.ink,
                    )
                }
                if (located) {
                    MyLocationButton(onClick = {
                        val fix = lastKnownLocation(context)
                        if (fix == null) noFix++ else actions.onMyLocation(fix.longitude, fix.latitude)
                    })
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .boardCard(colors, PickCardShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = actions.onCancel) {
                        Text(stringResource(R.string.cancel), style = MaterialTheme.typography.labelLarge)
                    }
                    Button(onClick = actions.onPlace, enabled = picking.allowed) {
                        Text(stringResource(R.string.landmark_place_here), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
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

/** "My location": the map moves to the last known position. */
@Composable
internal fun MyLocationButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(56.dp)
            .boardCard(colors, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_recenter),
            contentDescription = stringResource(R.string.landmark_my_location),
            tint = colors.primary,
        )
    }
}

/**
 * The sheet of a new landmark: the name (1 to 40 characters, cleaned as the server does; the field keeps its own text
 * so fast typing loses nothing), the icon grid with the choice marked, what happens next, the reason the last try
 * failed, and Cancel and Propose. Cancel and a swipe close it also while it is sending. After a try without answer
 * the name and the icon lock and Propose becomes Retry (the same proposal again).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProposeLandmarkSheet(
    sheet: ProposeSheetUi,
    actions: ProposeActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by rememberSaveable(sheet.id) { mutableStateOf(sheet.name) }
    val editable = !sheet.sending && !sheet.locked
    ModalBottomSheet(
        onDismissRequest = actions.onCloseSheet,
        modifier = modifier,
        sheetState = state,
        containerColor = colors.ground,
        contentColor = colors.ink,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.landmark_propose), style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(
                // Locked: as it was sent
                value = if (sheet.locked) sheet.name else name,
                onValueChange = {
                    name = it
                    actions.onName(it)
                },
                label = { Text(stringResource(R.string.landmark_name)) },
                singleLine = true,
                isError = sheet.nameInvalid,
                // The field's limit says it; a counter only near it
                supportingText =
                    if (name.length >= Landmarks.MAX_NAME_CHARS - NAME_COUNT_FROM_END) {
                        {
                            Text(
                                stringResource(
                                    R.string.landmark_name_count,
                                    name.length,
                                    Landmarks.MAX_NAME_CHARS,
                                ),
                            )
                        }
                    } else {
                        null
                    },
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.landmark_icon), style = MaterialTheme.typography.titleSmall)
            IconGrid(sheet.icon, enabled = editable, onPick = actions.onIcon)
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
                EffectChip(stringResource(R.string.landmark_bonus, formatHa(LANDMARK_M2)), Effect.BONUS)
            }
            if (sheet.locked) {
                Text(
                    stringResource(R.string.landmark_locked),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink,
                )
            }
            sheet.error?.let {
                Text(
                    errorText(it),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.danger,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = actions.onCloseSheet) {
                    Text(stringResource(R.string.cancel))
                }
                Button(onClick = actions.onPropose, enabled = sheet.canPropose) {
                    Text(
                        stringResource(
                            when {
                                sheet.sending -> R.string.landmark_proposing
                                sheet.locked -> R.string.landmark_retry
                                else -> R.string.landmark_propose_send
                            },
                        ),
                    )
                }
            }
        }
    }
}

private val IconCellShape = RoundedCornerShape(12.dp)

/** The name's counter shows from this many characters before the limit. */
private const val NAME_COUNT_FROM_END = 10

/** The days a proposal waits for its approvals ([Landmarks.EXPIRES_AFTER_MS]). */
private const val NOTE_DAYS = (Landmarks.EXPIRES_AFTER_MS / (24 * 60 * 60 * 1000L)).toInt()

/** The icons not chosen, faded while the grid is locked (sending, or after no answer). */
private const val DISABLED_ICON_ALPHA = 0.4f

/** Every icon of [LandmarkIcons.ALL] to pick from, [selected] filled in primary blue; the others fade unless [enabled]. */
@Composable
private fun IconGrid(
    selected: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    FlowRow(
        modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LandmarkIcons.ALL.forEach { icon ->
            val chosen = icon == selected
            val label = LandmarkDrawables.LABELS[icon]?.let { stringResource(it) } ?: icon
            Box(
                Modifier
                    .size(48.dp)
                    .alpha(if (enabled || chosen) 1f else DISABLED_ICON_ALPHA)
                    .clip(IconCellShape)
                    .background(if (chosen) colors.primary else colors.surface, IconCellShape)
                    .border(1.dp, if (chosen) colors.primary else colors.line, IconCellShape)
                    .blocksMap()
                    .selectable(selected = chosen, enabled = enabled, role = Role.RadioButton) { onPick(icon) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(LandmarkDrawables.of(icon)),
                    contentDescription = label,
                    modifier = Modifier.size(26.dp),
                    tint = if (chosen) colors.surface else colors.ink,
                )
            }
        }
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
