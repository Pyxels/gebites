package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.imports.ServerFetch
import de.gebites.app.imports.garmin.GarminStatus
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.imports.garmin.SetKeyResult
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.core.api.GarminIntervals

/** Where Garmin Connect makes Personal API keys. */
const val GARMIN_KEY_URL = "https://connect.garmin.com/app/settings/personalApiToken"

/** Garmin's page on personal keys and what they may be used for. */
const val GARMIN_TERMS_URL = "https://developer.garmin.com/gc-developer-program/personal/personal-faq/"

/**
 * The Garmin status line: "Checked Dec 7, 21:47 · 3 imported, 1 skipped", or what is wrong and when it tries again.
 */
@Composable
fun garminStatusText(garmin: GarminUi): String {
    val last = garmin.lastCheckedMs
    val retry = garmin.retryAtMs
    val retryFormat = stringResource(R.string.garmin_status_retry)
    val retrying = { text: String ->
        retry?.let { String.format(java.util.Locale.ROOT, retryFormat, text, formatClock(it)) } ?: text
    }
    return when {
        garmin.busy -> {
            stringResource(R.string.garmin_status_checking)
        }

        !garmin.hasKey && garmin.keyLost -> {
            stringResource(R.string.garmin_key_lost)
        }

        !garmin.hasKey -> {
            stringResource(R.string.garmin_intro)
        }

        else -> {
            when (garmin.status) {
                GarminStatus.NotChecked -> {
                    stringResource(R.string.garmin_status_not_checked)
                }

                GarminStatus.Ok -> {
                    stringResource(
                        R.string.garmin_status_checked,
                        last?.let { formatRunTime(it) }.orEmpty(),
                        pluralStringResource(R.plurals.garmin_imported_count, garmin.imported, garmin.imported),
                        pluralStringResource(R.plurals.garmin_skipped_count, garmin.skipped, garmin.skipped),
                    )
                }

                GarminStatus.KeyRejected -> {
                    stringResource(R.string.garmin_status_key_rejected)
                }

                GarminStatus.RateLimited -> {
                    stringResource(R.string.garmin_status_busy, retry?.let { formatClock(it) }.orEmpty())
                }

                GarminStatus.Offline -> {
                    retrying(stringResource(R.string.garmin_status_offline))
                }

                GarminStatus.Failing -> {
                    retrying(stringResource(R.string.garmin_status_failing))
                }

                GarminStatus.PhoneFailing -> {
                    retrying(stringResource(R.string.garmin_status_phone_failing))
                }
            }
        }
    }
}

/**
 * Add key: where keys come from, that the key stays on this phone, Garmin's terms, and a hidden field. The key is
 * kept in plain `remember` (not saved state), so it never lands in the activity's saved instance state.
 */
@Composable
fun GarminKeyDialogView(
    state: GarminKeyDialog,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val colors = LocalGebitesColors.current
    var key by remember { mutableStateOf("") }
    AppDialog(
        title = stringResource(R.string.garmin_key_title),
        onDismiss = onCancel,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onCancel)
            DialogButton(
                stringResource(if (state.saving) R.string.garmin_key_saving else R.string.garmin_key_save),
                onClick = { onSave(key) },
                look = ButtonLook.MAIN,
                enabled = !state.saving,
            )
        },
    ) {
        DialogText(stringResource(R.string.garmin_key_help))
        TextAction(
            stringResource(R.string.garmin_key_open),
            onClick = { onOpenUrl(GARMIN_KEY_URL) },
            // In line with the text around it
            Modifier.offset(x = -ActionSides),
        )
        AppTextField(
            key,
            onValueChange = { key = it },
            label = stringResource(R.string.garmin_key_field),
            error = state.error?.let { stringResource(keyErrorText(it)) },
            enabled = !state.saving,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
            keyboardActions = KeyboardActions(onDone = { if (!state.saving) onSave(key) }),
        )
        Text(
            stringResource(R.string.garmin_key_privacy),
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
        )
        TextAction(
            stringResource(R.string.garmin_key_terms),
            onClick = { onOpenUrl(GARMIN_TERMS_URL) },
            // In line with the text around it
            Modifier.offset(x = -ActionSides),
        )
    }
}

private fun keyErrorText(error: SetKeyResult): Int =
    when (error) {
        SetKeyResult.Rejected -> R.string.garmin_key_rejected
        SetKeyResult.Failed -> R.string.garmin_key_failed
        else -> R.string.garmin_key_invalid
    }

/** Remove the key? It stops the imports; imported runs stay. */
@Composable
fun GarminRemoveDialog(
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    @StringRes text: Int = R.string.garmin_remove_text,
) {
    AppDialog(
        title = stringResource(R.string.garmin_remove_title),
        onDismiss = onCancel,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onCancel)
            DialogButton(stringResource(R.string.garmin_remove_confirm), onConfirm, look = ButtonLook.DANGER)
        },
    ) {
        DialogText(stringResource(text))
    }
}

/**
 * My Garmin key on the server (rules 26 to 29), in the Garmin section of the import settings: the status, how often the server
 * checks, Check now and Remove key, as the web app has them. [onPhone] when this phone holds a key too: then the
 * section offers the phone's own Remove key as well, and this one says which key it means.
 */
@Composable
fun GarminServerRows(
    fetch: FetchUi,
    actions: FetchActions,
    onPhone: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        val state = fetch.state
        if (state?.connected == true) {
            ServerKeyRows(state, fetch, actions, onPhone)
        } else if (fetch.unanswered) {
            Text(
                stringResource(R.string.garmin_load_failed),
                Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
                style = SectionText,
                color = LocalGebitesColors.current.ink,
            )
            BlockDivider()
            SettingsActionRow(stringResource(R.string.fetch_retry), onClick = actions.onRetry)
        }
    }
}

/** My key is on the server, which did not answer: the way to its settings, with their Retry. */
@Composable
internal fun GarminUnansweredRow(onOpenSettings: () -> Unit) =
    BlockRow(
        stringResource(R.string.run_source_garmin),
        icon = R.drawable.ic_import,
        text = stringResource(R.string.garmin_load_failed),
        onClick = onOpenSettings,
        chevron = true,
    )

@Composable
private fun ColumnScope.ServerKeyRows(
    state: ServerFetch,
    fetch: FetchUi,
    actions: FetchActions,
    onPhone: Boolean,
) {
    val colors = LocalGebitesColors.current
    var removing by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val line = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp)
    Text(
        fetchStatusText(state),
        line.padding(top = if (onPhone) 0.dp else 8.dp),
        style = SectionText,
        color = colors.ink,
    )
    if (!state.offered) {
        Text(
            stringResource(R.string.garmin_not_offered),
            line,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    fetch.problem?.let { ProblemText(it, fetch.source, line) }
    // The server takes no change while it checks
    val free = !fetch.acting && !state.checking
    val interval = state.intervalMinutes
    if (state.offered && interval != null) {
        BlockDivider()
        SettingsActionRow(stringResource(intervalLabel(interval)), onClick = { choosing = true }, enabled = free)
    }
    if (state.offered && !state.stopped) {
        BlockDivider()
        SettingsActionRow(
            stringResource(R.string.garmin_check_now),
            onClick = actions.onCheckNow,
            enabled = free && state.canCheck(fetch.nowMs),
        )
        state.checkAgainAtMs(fetch.nowMs)?.let {
            Text(
                stringResource(R.string.fetch_check_again_at, formatClock(it)),
                line,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }
    }
    BlockDivider()
    SettingsActionRow(
        stringResource(if (onPhone) R.string.garmin_remove_server_key else R.string.garmin_remove_key),
        onClick = { removing = true },
        enabled = free,
        danger = true,
    )
    if (removing) {
        GarminRemoveDialog(
            onConfirm = {
                removing = false
                actions.onDisconnect()
            },
            onCancel = { removing = false },
            text = R.string.garmin_remove_server_text,
        )
    }
    if (choosing && interval != null) {
        GarminIntervalDialog(
            interval,
            onPick = {
                choosing = false
                if (it != interval) actions.onInterval(it)
            },
            onCancel = { choosing = false },
        )
    }
}

private fun intervalLabel(minutes: Int): Int =
    when (minutes) {
        INTERVAL_HALF_HOUR -> R.string.garmin_interval_30
        INTERVAL_THREE_HOURS -> R.string.garmin_interval_180
        else -> R.string.garmin_interval_60
    }

private const val INTERVAL_HALF_HOUR = 30
private const val INTERVAL_THREE_HOURS = 180

/** How often the server checks Garmin: a tap on a choice takes it. */
@Composable
private fun GarminIntervalDialog(
    minutes: Int,
    onPick: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    AppDialog(
        title = stringResource(R.string.garmin_interval_title),
        onDismiss = onCancel,
        buttons = { DialogButton(stringResource(R.string.cancel), onCancel) },
    ) {
        Column(Modifier.selectableGroup()) {
            for (choice in GarminIntervals.ALLOWED) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(choice == minutes, role = Role.RadioButton) { onPick(choice) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = choice == minutes, onClick = null)
                    Text(
                        stringResource(intervalLabel(choice)),
                        style = MaterialTheme.typography.bodyLarge,
                        color = LocalGebitesColors.current.ink,
                    )
                }
            }
        }
    }
}
