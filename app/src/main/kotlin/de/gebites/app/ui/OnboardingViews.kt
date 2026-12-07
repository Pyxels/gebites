package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard

/** The first card on the map for a player without land or runs: what to do, and "How it works". */
@Composable
fun WelcomeCard(
    onHowItWorks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(start = 20.dp, end = 12.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.welcome_title),
            Modifier.padding(end = 8.dp),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
        Text(
            stringResource(R.string.welcome_text),
            Modifier.padding(end = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
        TextButton(onClick = onHowItWorks, Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.how_it_works), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Why gebites wants notifications, shown once: [beforeRun] at the first Run (the run's notification and a warning when
 * recording stops), else at the first land of mine. Allow goes on to Android's own question. Either answer counts as
 * decided; [onDismiss] (Back, a tap outside) is the caller's: before a run it cancels the run, undecided.
 */
@Composable
fun NotificationAskDialog(
    beforeRun: Boolean,
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    AppDialog(
        title = stringResource(if (beforeRun) R.string.notify_ask_run_title else R.string.notify_ask_title),
        onDismiss = onDismiss,
        buttons = {
            DialogButton(stringResource(R.string.notify_ask_later), onNotNow)
            DialogButton(stringResource(R.string.notify_ask_allow), onAllow)
        },
    ) {
        Text(
            stringResource(if (beforeRun) R.string.notify_ask_run_text else R.string.notify_ask_text),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
    }
}
