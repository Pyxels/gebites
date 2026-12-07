package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.account.Prefill
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.PlayerPalette
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.normalizeName

private val FirstStartCardShape = RoundedCornerShape(20.dp)
private val FieldShape = RoundedCornerShape(14.dp)

/**
 * First start: the server address, a name, a colour and the invite code. Opaque over the map. Colours may repeat: once
 * the server has been checked the chips say who uses which, and without a prefill the least used one is suggested
 * until the player picks one. [localRuns] saved runs upload after joining.
 */
@Composable
fun FirstStartScreen(
    state: FirstStartState,
    prefill: Prefill,
    localRuns: Int,
    onCheckServer: (String) -> Unit,
    onJoin: (url: String, name: String, colorIndex: Int, inviteCode: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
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
    Column(
        modifier
            .fillMaxSize()
            .background(colors.ground)
            .verticalScroll(rememberScrollState())
            .safeDrawingPadding()
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        ScreenMessage(Modifier.padding(bottom = 12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, FirstStartCardShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.first_start_title),
                style = boardText(28.sp, FontWeight.W900),
                color = colors.ink,
            )
            Text(
                if (localRuns > 0) {
                    pluralStringResource(R.plurals.first_start_runs, localRuns, localRuns)
                } else {
                    stringResource(R.string.first_start_subtitle)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkSecondary,
            )
            val error = state.error
            ServerField(
                url,
                onValueChange = { url = it },
                onCheck = { onCheckServer(url) },
                error = error?.takeIf { it.field == FirstStartField.Server },
            )
            if (state.checking) {
                Text(
                    stringResource(R.string.checking_server),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(ApiLimits.MAX_NAME_CHARS * 2) },
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.name_label)) },
                    supportingText = error?.takeIf { it.field == FirstStartField.Name }?.let { { ErrorText(it) } },
                    isError = error?.field == FirstStartField.Name,
                    singleLine = true,
                    shape = FieldShape,
                    keyboardOptions =
                        KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                )
                BadgePreview(name, color, Modifier.padding(start = 12.dp))
            }
            Text(stringResource(R.string.color_label), style = MaterialTheme.typography.labelLarge, color = colors.ink)
            ColorChips(
                selected = color,
                // Before joining there is no player list (it needs a token): no "used by" names
                usedBy = emptyMap(),
                onSelect = {
                    color = it
                    colorTouched = true
                },
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.invite_code)) },
                supportingText = {
                    val codeError = error?.takeIf { it.field == FirstStartField.Code }
                    if (codeError != null) ErrorText(codeError) else Text(stringResource(R.string.invite_code_hint))
                },
                isError = error?.field == FirstStartField.Code,
                singleLine = true,
                shape = FieldShape,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { if (canJoin) onJoin(url, name, color, code) }),
            )
            error?.takeIf { it.field == null }?.let { ErrorText(it, large = true) }
            PrimaryPillButton(
                stringResource(R.string.join),
                onClick = { onJoin(url, name, color, code) },
                enabled = canJoin,
                dimWhenDisabled = true,
            )
        }
    }
}

@Composable
private fun ServerField(
    url: String,
    onValueChange: (String) -> Unit,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
    error: FirstStartError? = null,
) {
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = url,
        onValueChange = onValueChange,
        modifier =
            modifier
                .fillMaxWidth()
                .onFocusChanged {
                    // Leaving the field checks the server
                    if (focused && !it.isFocused) onCheck()
                    focused = it.isFocused
                },
        label = { Text(stringResource(R.string.server_url)) },
        supportingText = { if (error != null) ErrorText(error) else Text(stringResource(R.string.server_url_hint)) },
        isError = error != null,
        singleLine = true,
        shape = FieldShape,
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
            .size(44.dp)
            .background(player.base, CircleShape)
            .border(3.dp, LocalGebitesColors.current.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().take(1).uppercase(),
            style = boardText(18.sp, FontWeight.W900),
            color = player.badgeText,
        )
    }
}

/** The field an error belongs to (it shows under it); null for one that belongs to none (shown above Join). */
private val FirstStartError.field: FirstStartField?
    get() =
        when (this) {
            FirstStartError.InvalidUrl, FirstStartError.Insecure, FirstStartError.Unreachable -> FirstStartField.Server
            FirstStartError.NameTaken, FirstStartError.BadName -> FirstStartField.Name
            FirstStartError.WrongCode, FirstStartError.RateLimited -> FirstStartField.Code
            FirstStartError.Failed -> null
        }

private enum class FirstStartField { Server, Name, Code }

/** [error] in plain words, in red; [large] on its own line above Join, else under its field. */
@Composable
private fun ErrorText(
    error: FirstStartError,
    modifier: Modifier = Modifier,
    large: Boolean = false,
) {
    val text =
        when (error) {
            FirstStartError.InvalidUrl -> R.string.error_invalid_url
            FirstStartError.Insecure -> R.string.error_insecure
            FirstStartError.Unreachable -> R.string.error_unreachable
            FirstStartError.WrongCode -> R.string.error_wrong_code
            FirstStartError.RateLimited -> R.string.error_rate_limited
            FirstStartError.NameTaken -> R.string.error_name_taken
            FirstStartError.BadName -> R.string.error_bad_name
            FirstStartError.Failed -> R.string.error_join_failed
        }
    val errorText = stringResource(text)
    Text(
        errorText,
        // Read out when it appears, and marked as an error
        modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            error(errorText)
        },
        style =
            (if (large) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall)
                .copy(fontWeight = FontWeight.W800),
        color = ERROR_RED,
    )
}

/** Dark red on white: 7:1. */
private val ERROR_RED = Color(0xFFB91C1C)
