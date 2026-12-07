package de.gebites.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import de.gebites.app.R
import de.gebites.app.imports.garmin.GarminStatus
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.imports.garmin.SetKeyResult
import de.gebites.app.ui.theme.LocalGebitesColors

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
                onClick = { if (!state.saving) onSave(key) },
            )
        },
    ) {
        Text(stringResource(R.string.garmin_key_help), style = MaterialTheme.typography.bodyMedium, color = colors.ink)
        DialogButton(stringResource(R.string.garmin_key_open), onClick = { onOpenUrl(GARMIN_KEY_URL) })
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.garmin_key_field)) },
            supportingText =
                state.error?.let { error ->
                    {
                        Text(
                            stringResource(keyErrorText(error)),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                },
            isError = state.error != null,
            enabled = !state.saving,
            singleLine = true,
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
        DialogButton(stringResource(R.string.garmin_key_terms), onClick = { onOpenUrl(GARMIN_TERMS_URL) })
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
) {
    AppDialog(
        title = stringResource(R.string.garmin_remove_title),
        onDismiss = onCancel,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onCancel)
            DialogButton(stringResource(R.string.garmin_remove_confirm), onConfirm, danger = true)
        },
    ) {
        Text(
            stringResource(R.string.garmin_remove_text),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalGebitesColors.current.ink,
        )
    }
}
