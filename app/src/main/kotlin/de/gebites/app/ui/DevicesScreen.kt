package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.account.groupPairingCode
import de.gebites.app.account.pairLink
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.api.DeviceDto
import kotlinx.coroutines.delay

/** The QR code's side: large enough for a phone held at arm's length. */
private val QrSize = 220.dp

private const val SECOND_MS = 1_000L

/**
 * My devices, from the You screen (rules 22 to 24): this one first, the others with "Sign out" (asked first), and "Add a
 * device" with a one-time code, its countdown and a QR code of the link `[serverUrl]/#pair=CODE`. Online only.
 */
@Composable
fun DevicesScreen(
    ui: DevicesUi,
    serverUrl: String,
    actions: DevicesActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    HeaderedScreen(stringResource(R.string.devices_title), actions.onClose, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "devices") {
                SettingsSection(null) {
                    val devices = ui.devices
                    when {
                        devices == null && ui.error != null -> {
                            ErrorLine(ui.error)
                            BlockDivider()
                            SettingsActionRow(stringResource(R.string.devices_try_again), onClick = actions.onRetry)
                        }

                        devices == null -> {
                            Text(
                                stringResource(R.string.devices_loading),
                                Modifier.padding(18.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkSecondary,
                            )
                        }

                        else -> {
                            devices.forEachIndexed { i, device ->
                                if (i > 0) BlockDivider()
                                DeviceRow(
                                    device,
                                    signingOut = ui.signingOut == device.id,
                                    // One at a time
                                    canSignOut = ui.signingOut == null,
                                    onSignOut = { actions.onSignOut(device) },
                                )
                            }
                            ui.signOutError?.let {
                                BlockDivider()
                                ErrorLine(it)
                            }
                        }
                    }
                    BlockDivider()
                    SettingsActionRow(stringResource(R.string.devices_add), onClick = actions.onNewCode)
                }
            }
        }
    }
    ui.pairing?.let {
        AppSheet(stringResource(R.string.devices_add), actions.onClosePairing) { PairingCode(it, serverUrl, actions) }
    }
    ui.confirm?.let { device ->
        AppDialog(
            stringResource(R.string.devices_sign_out_title, device.label),
            onDismiss = actions.onCancelSignOut,
            buttons = {
                DialogButton(stringResource(R.string.cancel), onClick = actions.onCancelSignOut)
                DialogButton(
                    stringResource(R.string.devices_sign_out),
                    onClick = actions.onConfirmSignOut,
                    look = ButtonLook.DANGER,
                )
            },
        ) {
            DialogText(stringResource(R.string.devices_sign_out_text))
        }
    }
}

/** One device: its name, "This device" or when it was last used (added), and "Sign out" on the others. */
@Composable
private fun DeviceRow(
    device: DeviceDto,
    signingOut: Boolean,
    canSignOut: Boolean,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(start = 18.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Text(device.label, style = boardText(16.sp, FontWeight.W800), color = colors.ink)
            val seen = device.lastSeenAtMs
            Text(
                when {
                    device.current -> stringResource(R.string.devices_this_device)
                    seen != null -> stringResource(R.string.devices_last_used, formatRunTime(seen))
                    else -> stringResource(R.string.devices_added, formatShortDay(device.createdAtMs))
                },
                style = boardText(14.sp, FontWeight.W600),
                // Grey as the other lines: it cannot be tapped (primary blue is for actions)
                color = colors.inkSecondary,
            )
        }
        if (!device.current) {
            TextAction(
                stringResource(if (signingOut) R.string.devices_signing_out else R.string.devices_sign_out),
                onClick = { if (canSignOut) onSignOut() },
                color = colors.danger,
            )
        }
    }
}

/**
 * "Add a device" while it shows: the code big in two groups, a countdown chip, its QR code, one line on what to do on
 * the other device, "New code" and Done.
 */
@Composable
private fun PairingCode(
    pairing: PairingUi,
    serverUrl: String,
    actions: DevicesActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val code = pairing.code
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (code != null) {
            // Keyed on the deadline: a new code starts from its own time left, not from the run out one before it
            val left by key(pairing.validUntilMs) {
                produceState(pairing.validUntilMs - System.currentTimeMillis()) {
                    while (value > 0) {
                        delay(SECOND_MS)
                        value = pairing.validUntilMs - System.currentTimeMillis()
                    }
                }
            }
            val expired = left <= 0
            val grouped = groupPairingCode(code)
            Text(
                grouped,
                // Read out character by character
                Modifier.semantics { contentDescription = code.toList().joinToString(" ") },
                style = boardText(36.sp, FontWeight.W900).copy(fontFamily = FontFamily.Monospace),
                color = if (expired) colors.inkSecondary else colors.ink,
            )
            if (expired) {
                Text(
                    stringResource(R.string.devices_code_expired),
                    style = boardText(14.sp, FontWeight.W800),
                    color = colors.danger,
                )
            } else {
                // The countdown as a chip; read out as "Valid for 9:41"
                val shown = formatDuration(left + SECOND_MS - 1)
                InfoChip(shown, spoken = stringResource(R.string.devices_code_valid, shown))
            }
            if (!expired) {
                QrCodeView(
                    pairLink(serverUrl, code),
                    stringResource(R.string.devices_qr_description),
                    Modifier.size(QrSize),
                )
            }
            Text(
                stringResource(R.string.devices_code_text, serverUrl.removePrefix("https://")),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )
        } else if (pairing.loading) {
            Text(
                stringResource(R.string.devices_code_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        pairing.error?.let { ErrorLine(it, Modifier.fillMaxWidth()) }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(
                stringResource(R.string.devices_new_code),
                actions.onNewCode,
                Modifier.weight(1f).fillMaxHeight(),
                look = ButtonLook.TINT,
                enabled = !pairing.loading,
            )
            BigButton(stringResource(R.string.done), actions.onClosePairing, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/** What went wrong, in plain words and in red; read out when it appears. */
@Composable
private fun ErrorLine(
    error: DevicesError,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(
            when (error) {
                DevicesError.Offline -> R.string.offline
                DevicesError.SignedOut -> R.string.unauthorized
                DevicesError.Failed -> R.string.devices_failed
            },
        ),
        modifier
            .padding(18.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.W800),
        color = LocalGebitesColors.current.danger,
    )
}
