package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.core.version.AppVersion

/** On the map: a newer gebites, [latest], is out ("Update to 0.5.0"). Download, or Later for this version. */
@Composable
fun UpdateCard(
    latest: AppVersion,
    onDownload: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.update_available, latest.toString()),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
        Row(
            Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onLater) {
                Text(stringResource(R.string.update_later), style = MaterialTheme.typography.labelLarge)
            }
            SmallButton(stringResource(R.string.update_download), onDownload)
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
            .background(colors.surface)
            .pointerInput(Unit) {}
            .verticalScroll(rememberScrollState())
            .safeDrawingPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        ScreenMessage()
        LightTitle(stringResource(R.string.update_required_title))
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
        BigButton(stringResource(R.string.update_download), onDownload, Modifier.padding(top = 6.dp))
    }
}
