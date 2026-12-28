package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.imports.garmin.GarminStatus
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import kotlinx.coroutines.delay

/** The words in a section of the import settings. */
internal val SectionText = boardText(15.sp, FontWeight.W600)

/** The place of the Polar section in the list: after the words on top and Garmin. */
private const val POLAR_ITEM = 2

/**
 * Where runs come in from by themselves, opened from the Run menu and the Import screen at one of its sections ([at]):
 * Garmin with my key on this phone ([garmin]) or on the server ([garminServer]), and Polar when the host offers it.
 */
@Composable
fun ImportSettingsScreen(
    garmin: GarminUi,
    garminActions: GarminActions,
    garminServer: FetchUi,
    garminServerActions: FetchActions,
    polar: FetchUi,
    polarActions: FetchActions,
    at: SettingsPlace,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState =
        rememberLazyListState(initialFirstVisibleItemIndex = if (at == SettingsPlace.Polar) POLAR_ITEM else 0)
    HeaderedScreen(stringResource(R.string.import_settings_title), onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "intro") {
                Text(
                    stringResource(R.string.import_settings_text),
                    Modifier.padding(horizontal = 4.dp),
                    style = boardText(16.sp, FontWeight.W600),
                    color = LocalGebitesColors.current.inkSecondary,
                )
            }
            item(key = "garmin") {
                GarminSection(
                    garmin,
                    garminServer,
                    garminServerActions,
                    onAddKey = garminActions.onAddKey,
                    onCheckNow = garminActions.onCheckNow,
                    onRemoveKey = garminActions.onRemoveKey,
                )
            }
            if (polar.showsSettings) {
                item(key = "polar") { PolarSection(polar, polarActions) }
            }
        }
    }
}

/** Garmin Connect: my key on this phone, or what the server does with the one it holds. */
@Composable
private fun GarminSection(
    garmin: GarminUi,
    garminServer: FetchUi,
    garminServerActions: FetchActions,
    onAddKey: () -> Unit,
    onCheckNow: () -> Unit,
    onRemoveKey: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    var removeGarmin by rememberSaveable { mutableStateOf(false) }
    // Check now waits a minute after the last check, like the sync: disabled rather than ignored
    val checkedJustNow by produceState(false, garmin.lastCheckedMs) {
        val wait = garmin.lastCheckedMs?.let { it + GarminSync.MIN_GAP_MS - System.currentTimeMillis() }
        value = wait != null && wait > 0
        if (wait != null && wait > 0) {
            delay(wait)
            value = false
        }
    }
    SettingsSection(stringResource(R.string.garmin_title)) {
        // The server holds my key (rule 27): the phone keeps none of its own
        val onServer = garmin.keyOnServer && !garmin.hasKey
        if (onServer) {
            Text(
                stringResource(R.string.garmin_on_server),
                Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp),
                style = SectionText,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.garmin_on_server_note),
                Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 14.dp),
                style = SectionText,
                color = colors.inkSecondary,
            )
        } else if (garmin.keyOnServer) {
            // On both: no checks here until one of them goes
            Text(
                stringResource(R.string.garmin_on_both),
                Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 8.dp),
                style = SectionText,
                color = colors.ink,
            )
        } else {
            Text(
                garminStatusText(garmin),
                Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 8.dp),
                style = SectionText,
                color = if (garmin.hasKey) colors.ink else colors.inkSecondary,
            )
        }
        if (garmin.keyOnServer) {
            GarminServerRows(garminServer, garminServerActions, onPhone = garmin.hasKey)
        }
        if (!garmin.keyOnServer && (!garmin.hasKey || garmin.status == GarminStatus.KeyRejected)) {
            BigButton(
                stringResource(if (garmin.hasKey) R.string.garmin_add_new_key else R.string.garmin_add_key),
                onAddKey,
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 18.dp),
            )
        }
        if (garmin.hasKey) {
            if (garmin.status != GarminStatus.KeyRejected && !garmin.keyOnServer) {
                BlockDivider()
                SettingsActionRow(
                    stringResource(R.string.garmin_check_now),
                    onClick = onCheckNow,
                    // Rate limited: the status line says until when, the button waits as well
                    enabled = !garmin.busy && !checkedJustNow && garmin.status != GarminStatus.RateLimited,
                )
            }
            BlockDivider()
            SettingsActionRow(
                stringResource(R.string.garmin_remove_key),
                onClick = { removeGarmin = true },
                danger = true,
            )
        }
    }
    if (removeGarmin) {
        GarminRemoveDialog(
            onConfirm = {
                removeGarmin = false
                onRemoveKey()
            },
            onCancel = { removeGarmin = false },
        )
    }
}
