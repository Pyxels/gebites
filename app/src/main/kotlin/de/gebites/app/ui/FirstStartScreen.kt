package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.account.PAIRING_GROUP
import de.gebites.app.account.Prefill
import de.gebites.app.account.groupPairingCode
import de.gebites.app.account.normalizePairingCode
import de.gebites.app.account.parsePairLink
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.PlayerPalette
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.normalizeName

/**
 * First start: the server address, a name, a colour and the invite code. Opaque over the map. Colours may repeat: once
 * the server has been checked the chips say who uses which, and without a prefill the least used one is suggested
 * until the player picks one. "I already play" switches to the server address and a pairing code from another device
 * of mine instead (rule 23); a pasted link of "Add a device" fills in both. [localRuns] saved runs upload after
 * joining.
 */
@Composable
fun FirstStartScreen(
    state: FirstStartState,
    prefill: Prefill,
    localRuns: Int,
    actions: FirstStartActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val onCheckServer = actions.onCheckServer
    val onJoin = actions.onJoin
    var pairing by rememberSaveable { mutableStateOf(false) }
    var pairCode by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf(prefill.serverUrl.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(prefill.name.orEmpty()) }
    var color by rememberSaveable { mutableIntStateOf(prefill.colorIndex ?: 0) }
    var colorTouched by rememberSaveable { mutableStateOf(prefill.colorIndex != null) }
    var code by rememberSaveable { mutableStateOf("") }

    // A prefilled server is checked right away (once: later checks come from the field)
    val checkServer by rememberUpdatedState(onCheckServer)
    LaunchedEffect(Unit) { if (url.isNotBlank()) checkServer(url) }
    // Without a choice yet: the colour fewest players use
    LaunchedEffect(state.colorCounts) { state.colorCounts?.let { if (!colorTouched) color = suggestedColor(it) } }

    val canJoin =
        url.isNotBlank() &&
            normalizeName(name) != null &&
            color in PlayerPalette.colors.indices &&
            code.isNotBlank() &&
            !state.submitting
    val canPair = url.isNotBlank() && pairCode.length == DeviceLimits.PAIRING_CODE_LENGTH && !state.submitting
    val error = state.error
    Column(
        modifier
            .fillMaxSize()
            .background(colors.surface)
            .verticalScroll(rememberScrollState())
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        LightTitle(
            stringResource(if (pairing) R.string.first_start_pair_title else R.string.first_start_title),
            // Beside it is room for the Feedback button
            Modifier.padding(top = 4.dp, end = 60.dp),
        )
        ScreenMessage()
        if (pairing) Intro(stringResource(R.string.first_start_pair_subtitle))
        if (!pairing || localRuns > 0) {
            Intro(
                if (localRuns > 0) {
                    pluralStringResource(R.plurals.first_start_runs, localRuns, localRuns)
                } else {
                    stringResource(R.string.first_start_subtitle)
                },
            )
        }
        ServerField(
            url,
            onValueChange = { url = it },
            onCheck = { onCheckServer(url) },
            error = error.at(FirstStartField.Server),
            hint =
                when {
                    state.checking -> R.string.checking_server
                    pairing -> R.string.pairing_server_hint
                    else -> R.string.server_url_hint
                },
        )
        if (pairing) {
            PairingCodeField(
                pairCode,
                onValueChange = { typed ->
                    // A pasted link of "Add a device" holds the server too
                    val link = parsePairLink(typed)
                    if (link != null) {
                        url = link.server
                        pairCode = link.code
                    } else {
                        pairCode = normalizePairingCode(typed)
                    }
                },
                onDone = { if (canPair) actions.onPair(url, pairCode) },
                error = error.at(FirstStartField.Code),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                AppTextField(
                    name,
                    onValueChange = { name = it.take(ApiLimits.MAX_NAME_CHARS * 2) },
                    label = stringResource(R.string.name_label),
                    modifier = Modifier.weight(1f),
                    error = error.at(FirstStartField.Name),
                    keyboardOptions =
                        KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                )
                BadgePreview(name, color)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldLabel(stringResource(R.string.color_label))
                ColorChips(
                    selected = color,
                    // Before joining there is no player list (it needs a token): no "used by" names
                    usedBy = emptyMap(),
                    onSelect = {
                        color = it
                        colorTouched = true
                    },
                )
            }
            AppTextField(
                code,
                onValueChange = { code = it },
                label = stringResource(R.string.invite_code),
                hint = stringResource(R.string.invite_code_hint),
                error = error.at(FirstStartField.Code),
                keyboardOptions = CodeKeyboard,
                keyboardActions = KeyboardActions(onDone = { if (canJoin) onJoin(url, name, color, code) }),
            )
        }
        error?.takeIf { it.field == null }?.let { FieldError(stringResource(it.text)) }
        BigButton(
            stringResource(R.string.join),
            onClick = { if (pairing) actions.onPair(url, pairCode) else onJoin(url, name, color, code) },
            Modifier.fillMaxWidth(),
            enabled = if (pairing) canPair else canJoin,
        )
        FlowRow(
            Modifier.align(Alignment.CenterHorizontally),
            horizontalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (!pairing) Intro(stringResource(R.string.first_start_pair_hint))
            TextAction(
                stringResource(if (pairing) R.string.first_start_new_switch else R.string.first_start_pair_switch),
                onClick = {
                    pairing = !pairing
                    actions.onSwitchForm()
                },
                enabled = !state.submitting,
            )
        }
    }
}

/** A quiet line of the form. */
@Composable
private fun Intro(text: String) {
    Text(text, style = boardText(16.sp, FontWeight.W600), color = LocalGebitesColors.current.inkSecondary)
}

/** The keyboard for a secret typed as it is: no capitals, no corrections. */
private val CodeKeyboard =
    KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Password,
        imeAction = ImeAction.Done,
    )

@Composable
private fun ServerField(
    url: String,
    onValueChange: (String) -> Unit,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    @StringRes hint: Int = R.string.server_url_hint,
) {
    var focused by remember { mutableStateOf(false) }
    AppTextField(
        url,
        onValueChange,
        label = stringResource(R.string.server_url),
        modifier =
            modifier.onFocusChanged {
                // Leaving the field checks the server
                if (focused && !it.hasFocus) onCheck()
                focused = it.hasFocus
            },
        hint = stringResource(hint),
        error = error,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
        keyboardActions = KeyboardActions(onDone = { onCheck() }),
    )
}

/**
 * The pairing code of "I already play", kept as letters and digits (see [normalizePairingCode]) and shown in two groups
 * of four.
 */
@Composable
private fun PairingCodeField(
    code: String,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    AppTextField(
        code,
        onValueChange,
        label = stringResource(R.string.pairing_code),
        modifier = modifier,
        hint = stringResource(R.string.pairing_code_hint),
        error = error,
        monospace = true,
        visualTransformation = PairingCodeGroups,
        keyboardOptions = CodeKeyboard,
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

/** A space after the first group of a pairing code, as "Add a device" shows it. */
private val PairingCodeGroups =
    VisualTransformation { text ->
        val grouped = groupPairingCode(text.text)
        TransformedText(
            AnnotatedString(grouped),
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int =
                    if (offset > PAIRING_GROUP) offset + 1 else offset

                override fun transformedToOriginal(offset: Int): Int =
                    if (offset > PAIRING_GROUP) (offset - 1).coerceAtMost(text.length) else offset
            },
        )
    }

/** The badge as the map will show it to others: the initial in the chosen colour. */
@Composable
private fun BadgePreview(
    name: String,
    colorIndex: Int,
    modifier: Modifier = Modifier,
) {
    val player = LocalGebitesColors.current.players.let { it[colorIndex.mod(it.size)] }
    Box(
        modifier
            .size(48.dp)
            .background(player.base, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initialOf(name),
            style = boardText(18.sp, FontWeight.W900),
            color = player.badgeText,
        )
    }
}

/** The field an error belongs to (it shows under it); null for one that belongs to none (shown above Join). */
private val FirstStartError.field: FirstStartField?
    get() =
        when (this) {
            FirstStartError.InvalidUrl, FirstStartError.Insecure, FirstStartError.Unreachable -> {
                FirstStartField.Server
            }

            FirstStartError.NameTaken, FirstStartError.BadName -> {
                FirstStartField.Name
            }

            FirstStartError.WrongCode, FirstStartError.BadPairingCode, FirstStartError.RateLimited -> {
                FirstStartField.Code
            }

            FirstStartError.Failed -> {
                null
            }
        }

private enum class FirstStartField { Server, Name, Code }

/** This error in words when it belongs to [field]. */
@Composable
private fun FirstStartError?.at(field: FirstStartField): String? =
    this?.takeIf { it.field == field }?.let { stringResource(it.text) }

/** The error in plain words. */
private val FirstStartError.text: Int
    @StringRes get() =
        when (this) {
            FirstStartError.InvalidUrl -> R.string.error_invalid_url
            FirstStartError.Insecure -> R.string.error_insecure
            FirstStartError.Unreachable -> R.string.error_unreachable
            FirstStartError.WrongCode -> R.string.error_wrong_code
            FirstStartError.BadPairingCode -> R.string.error_bad_pairing_code
            FirstStartError.RateLimited -> R.string.error_rate_limited
            FirstStartError.NameTaken -> R.string.error_name_taken
            FirstStartError.BadName -> R.string.error_bad_name
            FirstStartError.Failed -> R.string.error_join_failed
        }
