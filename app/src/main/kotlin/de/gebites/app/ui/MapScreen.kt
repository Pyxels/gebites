package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.flatShadow
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The home overlay on the map: title card, saved runs, notices and the Run button. */
@Composable
fun MapScreen(
    ui: UiState,
    onRun: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    // Seasons are UTC months (core gets Season in M3)
    val season = YearMonth.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .boardCard(colors)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.ink,
                )
                Text(
                    stringResource(R.string.tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.inkSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(stringResource(R.string.season_pill, season))
                    Pill(
                        pluralStringResource(
                            R.plurals.runs_land,
                            ui.runs.size,
                            ui.runs.size,
                            formatHa(ui.territory.myAreaM2),
                        ),
                    )
                }
            }
            ui.permissionProblem?.let { PermissionCard(it, onOpenAppSettings) }
            ui.message?.let { MessageCard(it) }
        }
        RunButton(onRun, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

@Composable
private fun Pill(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .background(colors.ground, CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = colors.ink,
    )
}

/** Location permission is missing; with "Open settings" when asking again will not help. */
@Composable
fun PermissionCard(
    problem: PermissionProblem,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(
            stringResource(R.string.permission_precise),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
        if (problem.openSettings) {
            TextButton(onClick = onOpenAppSettings, Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.open_settings), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** A one-shot notice card. */
@Composable
fun MessageCard(
    message: UiMessage,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val text =
        when (message) {
            UiMessage.TooShort -> stringResource(R.string.run_too_short)
            UiMessage.SaveFailed -> stringResource(R.string.run_save_failed)
            UiMessage.StartFailed -> stringResource(R.string.run_start_failed)
        }
    Text(
        text,
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        style = MaterialTheme.typography.titleMedium,
        color = colors.ink,
    )
}

/** The big round button of the Board look: Run in primary blue, Stop in ink. */
@Composable
fun RoundActionButton(
    label: String,
    color: Color,
    shadow: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(96.dp)
            .flatShadow(6.dp, shadow, CircleShape)
            .background(color, CircleShape)
            .border(5.dp, colors.surface, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ButtonTextStyle, color = colors.surface)
    }
}

@Composable
private fun RunButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    RoundActionButton(
        label = stringResource(R.string.run),
        color = colors.primary,
        shadow = colors.primary.copy(alpha = 0.35f),
        onClick = onClick,
        modifier = modifier,
    )
}
