package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.version.AppVersion

private val UpdateCardShape = RoundedCornerShape(20.dp)

/** On the map: a newer gebites, [latest], is out; this app is [current]. Download, or Later for this version. */
@Composable
fun UpdateCard(
    latest: AppVersion,
    current: String,
    onDownload: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(start = 20.dp, end = 20.dp, top = 14.dp),
    ) {
        Text(
            stringResource(R.string.update_available, latest.toString(), current),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
        Row(Modifier.align(Alignment.End)) {
            TextButton(onClick = onLater) {
                Text(stringResource(R.string.update_later), style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = onDownload) {
                Text(stringResource(R.string.update_download), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * "Update required": the server needs at least [min], this app is [current]. Opaque over the map and takes every
 * touch; the one way on is Download. Syncing waits meanwhile, runs stay on the phone.
 */
@Composable
fun UpdateRequiredScreen(
    min: AppVersion,
    current: String,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxSize()
            .background(colors.ground)
            .pointerInput(Unit) {}
            .verticalScroll(rememberScrollState())
            .safeDrawingPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        ScreenMessage(Modifier.padding(bottom = 12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, UpdateCardShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.update_required_title),
                style = boardText(28.sp, FontWeight.W900),
                color = colors.ink,
            )
            Text(
                stringResource(R.string.update_required_text, min.toString(), current),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.update_required_runs),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            Box(
                Modifier
                    .padding(top = 4.dp)
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(CircleShape)
                    .background(colors.primary)
                    .clickable(role = Role.Button, onClick = onDownload),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.update_download),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.surface,
                )
            }
        }
    }
}
