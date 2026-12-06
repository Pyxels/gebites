package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
 * First start: the server address, a name, a colour and the invite code. Opaque over the map. Taken colours are
 * greyed out once the server has been checked; [localRuns] saved runs upload after joining.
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
    var code by rememberSaveable { mutableStateOf("") }
    val takenBy = state.players?.associate { it.colorIndex to it.name }.orEmpty()
    val freeColor = PlayerPalette.colors.indices.firstOrNull { it !in takenBy }

    // A prefilled server is checked right away (once: later checks come from the field)
    val checkServer by rememberUpdatedState(onCheckServer)
    LaunchedEffect(Unit) { if (url.isNotBlank()) checkServer(url) }
    // Taken colours cannot be picked: move to the first free one
    LaunchedEffect(state.players) { if (color in takenBy && freeColor != null) color = freeColor }

    val canJoin =
        url.isNotBlank() &&
            normalizeName(name) != null &&
            color in PlayerPalette.colors.indices &&
            color !in takenBy &&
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
            ServerField(url, onValueChange = { url = it }, onCheck = { onCheckServer(url) })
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
                    singleLine = true,
                    shape = FieldShape,
                    keyboardOptions =
                        KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                )
                BadgePreview(name, color, Modifier.padding(start = 12.dp))
            }
            Text(stringResource(R.string.color_label), style = MaterialTheme.typography.labelLarge, color = colors.ink)
            ColorChips(selected = color, takenBy = takenBy, onSelect = { color = it })
            if (freeColor == null && state.players != null) {
                Text(
                    stringResource(R.string.all_colors_taken),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink,
                )
            }
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.invite_code)) },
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
            state.error?.let { ErrorLine(it) }
            JoinButton(enabled = canJoin, onClick = { onJoin(url, name, color, code) })
        }
    }
}

@Composable
private fun ServerField(
    url: String,
    onValueChange: (String) -> Unit,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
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

@Composable
private fun ColorChips(
    selected: Int,
    takenBy: Map<Int, String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val names = stringArrayResource(R.array.color_names)
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        colors.players.forEachIndexed { i, player ->
            val taken = takenBy[i]
            val label = names.getOrElse(i) { "" }
            val description = if (taken != null) stringResource(R.string.color_taken_by, label, taken) else label
            val ring = if (i == selected) colors.primary else Color.Transparent
            Box(
                Modifier
                    .size(52.dp)
                    .border(3.dp, ring, CircleShape)
                    .padding(4.dp)
                    .alpha(if (taken != null) TAKEN_ALPHA else 1f)
                    .clip(CircleShape)
                    .background(player.base)
                    .selectable(
                        selected = i == selected,
                        enabled = taken == null,
                        role = Role.RadioButton,
                        onClick = { onSelect(i) },
                    ).semantics { contentDescription = description },
            )
        }
    }
}

private const val TAKEN_ALPHA = 0.3f

@Composable
private fun ErrorLine(
    error: FirstStartError,
    modifier: Modifier = Modifier,
) {
    val text =
        when (error) {
            FirstStartError.InvalidUrl -> R.string.error_invalid_url
            FirstStartError.Insecure -> R.string.error_insecure
            FirstStartError.Unreachable -> R.string.error_unreachable
            FirstStartError.WrongCode -> R.string.error_wrong_code
            FirstStartError.RateLimited -> R.string.error_rate_limited
            FirstStartError.NameTaken -> R.string.error_name_taken
            FirstStartError.ColorTaken -> R.string.error_color_taken
            FirstStartError.BadName -> R.string.error_bad_name
            FirstStartError.Failed -> R.string.error_join_failed
        }
    Text(
        stringResource(text),
        modifier,
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.W800),
        color = ERROR_RED,
    )
}

/** Dark red on white: 7:1. */
private val ERROR_RED = Color(0xFFB91C1C)

@Composable
private fun JoinButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(CircleShape)
            .background(colors.primary)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.join), style = MaterialTheme.typography.titleMedium, color = colors.surface)
    }
}

private const val DISABLED_ALPHA = 0.4f
