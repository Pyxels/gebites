package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.BuildConfig
import de.gebites.app.R
import de.gebites.app.account.Identity
import de.gebites.app.imports.garmin.GarminStatus
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

private val SettingsCardShape = RoundedCornerShape(20.dp)

/** Teal from the player colours: dark enough on white for a check mark. */
internal val OkColor = Color(0xFF0F766E)

/** Amber from the player colours, for a warning sign (never text). */
internal val WarningColor = Color(0xFFF59E0B)

/** What the settings do: each opens another screen, a dialog or a system settings page. */
class SettingsActions(
    val onBack: () -> Unit,
    val onChangeColor: () -> Unit,
    val onOpenMyRuns: () -> Unit,
    val onAllowBackground: () -> Unit,
    val onBatterySettings: () -> Unit,
    val onAppSettings: () -> Unit,
    val onHelp: () -> Unit,
    val onToggleFeedback: () -> Unit,
    val onHowItWorks: () -> Unit,
    val onAddGarminKey: () -> Unit,
    val onCheckGarmin: () -> Unit,
    val onRemoveGarminKey: () -> Unit,
    val onDevices: () -> Unit,
    /** "What's new": every entry. */
    val onWhatsNew: () -> Unit,
)

/** The place of the Garmin section in the settings' list: after the account and the links. */
private const val GARMIN_ITEM = 2

/** The place of the Polar section: after Garmin (the settings open there only while it is offered). */
private const val POLAR_ITEM = 3

/**
 * The settings, opened from the standings: the account (name, colour, server, my devices), "How it works", "My runs", the Garmin
 * import ([garmin], or the server's with my key there, [garminServer]), Polar when the host offers it ([polar]), whether Android lets a run record with the screen off ([background], read again whenever the app
 * comes back), feedback mode, and about.
 */
@Composable
fun SettingsScreen(
    identity: Identity,
    garmin: GarminUi,
    polar: FetchUi,
    background: BackgroundStatus?,
    feedbackOn: Boolean,
    feedbackWaiting: Int,
    actions: SettingsActions,
    polarActions: FetchActions,
    garminServer: FetchUi,
    garminServerActions: FetchActions,
    modifier: Modifier = Modifier,
    at: SettingsPlace? = null,
) {
    val colors = LocalGebitesColors.current
    // From the Import screen's "Connect Garmin" or "Connect Polar": opened there
    val listState =
        rememberLazyListState(
            initialFirstVisibleItemIndex =
                when (at) {
                    SettingsPlace.Garmin -> GARMIN_ITEM
                    SettingsPlace.Polar -> POLAR_ITEM
                    null -> 0
                },
        )
    var licenses by rememberSaveable { mutableStateOf(false) }
    var removeGarmin by rememberSaveable { mutableStateOf(false) }
    HeaderedScreen(stringResource(R.string.settings_title), actions.onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "account") {
                SettingsSection(stringResource(R.string.settings_account)) {
                    AccountRow(identity)
                    SettingsDivider()
                    LinkRow(stringResource(R.string.settings_change_color), onClick = actions.onChangeColor)
                    SettingsDivider()
                    ValueRow(stringResource(R.string.settings_server), identity.serverUrl)
                }
            }
            // Plain rows that open a screen: their titles say what is there
            item(key = "links") {
                SettingsSection(null) {
                    LinkRow(stringResource(R.string.devices_title), onClick = actions.onDevices)
                    SettingsDivider()
                    LinkRow(stringResource(R.string.my_runs_entry), onClick = actions.onOpenMyRuns)
                    SettingsDivider()
                    LinkRow(stringResource(R.string.how_it_works), onClick = actions.onHowItWorks)
                }
            }
            item(key = "garmin") {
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
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.ink,
                        )
                        Text(
                            stringResource(R.string.garmin_on_server_note),
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkSecondary,
                        )
                    } else if (garmin.keyOnServer) {
                        // On both: no checks here until one of them goes
                        Text(
                            stringResource(R.string.garmin_on_both),
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.ink,
                        )
                    } else {
                        Text(
                            garminStatusText(garmin),
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (garmin.hasKey) colors.ink else colors.inkSecondary,
                        )
                    }
                    if (garmin.keyOnServer) {
                        GarminServerRows(garminServer, garminServerActions, onPhone = garmin.hasKey)
                    }
                    if (!garmin.keyOnServer && (!garmin.hasKey || garmin.status == GarminStatus.KeyRejected)) {
                        PrimaryPillButton(
                            stringResource(if (garmin.hasKey) R.string.garmin_add_new_key else R.string.garmin_add_key),
                            onClick = actions.onAddGarminKey,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                            compact = true,
                        )
                    }
                    if (garmin.hasKey) {
                        if (garmin.status != GarminStatus.KeyRejected && !garmin.keyOnServer) {
                            SettingsDivider()
                            SettingsActionRow(
                                stringResource(R.string.garmin_check_now),
                                onClick = actions.onCheckGarmin,
                                // Rate limited: the status line says until when, the button waits as well
                                enabled = !garmin.busy && !checkedJustNow && garmin.status != GarminStatus.RateLimited,
                            )
                        }
                        SettingsDivider()
                        SettingsActionRow(
                            stringResource(R.string.garmin_remove_key),
                            onClick = { removeGarmin = true },
                            danger = true,
                        )
                    }
                }
            }
            if (polar.showsSettings) {
                item(key = "polar") { PolarSection(polar, polarActions) }
            }
            item(key = "background") {
                SettingsSection(stringResource(R.string.settings_background)) {
                    BackgroundRows(background, actions)
                }
            }
            item(key = "feedback") {
                SettingsSection(null) {
                    FeedbackRow(feedbackOn, feedbackWaiting, actions.onToggleFeedback)
                }
            }
            item(key = "about") {
                SettingsSection(stringResource(R.string.settings_about)) {
                    ValueRow(stringResource(R.string.settings_version), BuildConfig.VERSION_NAME)
                    SettingsDivider()
                    LinkRow(stringResource(R.string.whats_new), onClick = actions.onWhatsNew)
                    SettingsDivider()
                    ValueRow(stringResource(R.string.settings_license), stringResource(R.string.settings_license_value))
                    SettingsDivider()
                    LinkRow(stringResource(R.string.settings_open_source), onClick = { licenses = true })
                    SettingsDivider()
                    ValueRow(
                        stringResource(R.string.settings_map_data),
                        stringResource(R.string.settings_map_data_value),
                    )
                }
            }
        }
    }
    if (licenses) LicensesDialog(onDismiss = { licenses = false })
    if (removeGarmin) {
        GarminRemoveDialog(
            onConfirm = {
                removeGarmin = false
                actions.onRemoveGarminKey()
            },
            onCancel = { removeGarmin = false },
        )
    }
}

/** A section [title] (none for plain rows that say what they are) over a white card holding [content]'s rows. */
@Composable
internal fun SettingsSection(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        title?.let {
            Text(
                it,
                Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() },
                style = boardText(14.sp, FontWeight.W800),
                color = colors.inkSecondary,
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, SettingsCardShape)
                .clip(SettingsCardShape),
        ) { content() }
    }
}

@Composable
internal fun SettingsDivider(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(colors.ground),
    )
}

/** My name next to my colour. */
@Composable
private fun AccountRow(
    identity: Identity,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val player = colors.players[identity.colorIndex % colors.players.size]
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .background(player.base, CircleShape),
        )
        Text(identity.name, Modifier.weight(1f), style = boardText(18.sp, FontWeight.W900), color = colors.ink)
    }
}

/** A row that opens something: [title], maybe a [subtitle], and a chevron. */
@Composable
internal fun LinkRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = boardText(16.sp, FontWeight.W800), color = colors.ink)
            subtitle?.let { Text(it, style = boardText(12.sp, FontWeight.W700), color = colors.inkSecondary) }
        }
        Icon(
            painterResource(R.drawable.ic_chevron_end),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = colors.inkSecondary,
        )
    }
}

/** A row that does something at once: [title] in ink, or in red when [danger]; dimmed when not [enabled]. */
@Composable
internal fun SettingsActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    Text(
        title,
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        style = boardText(16.sp, FontWeight.W800),
        color =
            when {
                !enabled -> colors.inkSecondary
                danger -> colors.danger
                else -> colors.ink
            },
    )
}

/** A label over its read-only [value]. */
@Composable
private fun ValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = boardText(12.sp, FontWeight.W700), color = colors.inkSecondary)
        Text(value, style = boardText(15.sp, FontWeight.W800), color = colors.ink)
    }
}

/**
 * Whether Android lets a run record with the screen off. All well: one row with a check that unfolds the details. Else
 * why it matters, what stands in the way, the one-tap Allow and the settings to change it.
 */
@Composable
private fun BackgroundRows(
    background: BackgroundStatus?,
    actions: SettingsActions,
) {
    val colors = LocalGebitesColors.current
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        if (background?.ok == true && !open) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.settings_more), onClick = {
                        open = true
                    })
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusIcon(R.drawable.ic_check, stringResource(R.string.settings_status_ok), OkColor)
                Text(
                    stringResource(R.string.background_ok),
                    Modifier.weight(1f),
                    style = boardText(15.sp, FontWeight.W700),
                    color = colors.ink,
                )
                Icon(
                    painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.inkSecondary,
                )
            }
        } else {
            Text(
                stringResource(R.string.settings_background_text),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            if (background != null) {
                BackgroundStatusRows(background)
                if (background.batteryOptimized) {
                    PrimaryPillButton(
                        stringResource(R.string.background_allow),
                        onClick = actions.onAllowBackground,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                        compact = true,
                    )
                }
            }
            SettingsDivider(Modifier.padding(top = 8.dp))
            LinkRow(stringResource(R.string.background_battery_settings), onClick = actions.onBatterySettings)
            if (background?.backgroundRestricted == true) {
                SettingsDivider()
                LinkRow(stringResource(R.string.background_app_settings), onClick = actions.onAppSettings)
            }
            SettingsDivider()
            LinkRow(
                stringResource(R.string.settings_help),
                subtitle = stringResource(R.string.settings_help_site),
                onClick = actions.onHelp,
            )
        }
    }
}

/** Battery optimisation and background use, each with a check when it lets a run record, else a warning sign. */
@Composable
internal fun BackgroundStatusRows(
    status: BackgroundStatus,
    modifier: Modifier = Modifier,
) {
    val battery = if (status.batteryOptimized) R.string.settings_battery_on else R.string.settings_battery_off
    val restricted =
        if (status.backgroundRestricted) R.string.settings_restricted_yes else R.string.settings_restricted_no
    Column(modifier.fillMaxWidth()) {
        StatusRow(stringResource(battery), ok = !status.batteryOptimized)
        StatusRow(stringResource(restricted), ok = !status.backgroundRestricted)
    }
}

/** One fact about the background: a check mark when [ok], else a warning sign. */
@Composable
internal fun StatusRow(
    text: String,
    ok: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusIcon(
            if (ok) R.drawable.ic_check else R.drawable.ic_warning,
            stringResource(if (ok) R.string.settings_status_ok else R.string.settings_status_problem),
            if (ok) OkColor else WarningColor,
        )
        Text(text, style = boardText(15.sp, FontWeight.W700), color = colors.ink)
    }
}

@Composable
internal fun StatusIcon(
    @DrawableRes icon: Int,
    description: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Icon(painterResource(icon), contentDescription = description, modifier = modifier.size(22.dp), tint = tint)
}

/** Feedback mode with a switch; the whole row toggles it. */
@Composable
private fun FeedbackRow(
    on: Boolean,
    waiting: Int,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.settings_feedback_mode),
                style = boardText(16.sp, FontWeight.W800),
                color = colors.ink,
            )
            if (waiting > 0) {
                Text(
                    pluralStringResource(R.plurals.settings_feedback_waiting, waiting, waiting),
                    style = boardText(12.sp, FontWeight.W800),
                    color = colors.ink,
                )
            }
        }
        // The row handles the tap, so the switch is only drawn
        Switch(
            checked = on,
            onCheckedChange = null,
            colors =
                SwitchDefaults.colors(
                    checkedTrackColor = colors.primary,
                    uncheckedTrackColor = colors.ground,
                ),
        )
    }
}

/**
 * Every third-party part the app ships, with its licence: what it is ([Licence.parts]) and the licence text from the
 * app's assets, shown when the entry is tapped; the map data's attribution has no file.
 */
@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val colors = LocalGebitesColors.current
    val context = LocalContext.current
    val texts by produceState<Map<String, String?>?>(null) {
        value =
            withContext(Dispatchers.IO) {
                LICENSES.mapNotNull { it.file }.associateWith { file ->
                    try {
                        context.assets
                            .open("licenses/$file")
                            .bufferedReader()
                            .use { it.readText() }
                    } catch (_: IOException) {
                        null
                    }
                }
            }
    }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val showText = R.string.licenses_show_text
    val hideText = R.string.licenses_hide_text
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.licenses_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LICENSES.forEach { licence ->
                    val file = licence.file
                    val expanded = file != null && open == file
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (file != null) {
                                    Modifier.clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(if (expanded) hideText else showText),
                                        onClick = { open = if (expanded) null else file },
                                    )
                                } else {
                                    Modifier
                                },
                            ).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            stringResource(licence.title),
                            style = boardText(15.sp, FontWeight.W800),
                            color = colors.ink,
                        )
                        Text(
                            stringResource(licence.parts),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary,
                        )
                        if (file != null && !expanded) {
                            Text(
                                stringResource(R.string.licenses_show_text),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.primary,
                            )
                        }
                    }
                    if (expanded) {
                        // As written: the texts are wrapped by hand, so they scroll sideways instead of wrapping again
                        Text(
                            texts?.get(file) ?: stringResource(R.string.licenses_missing),
                            Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 8.dp),
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
                            color = colors.inkSecondary,
                            softWrap = false,
                        )
                    }
                }
            }
        },
        containerColor = colors.surface,
    )
}

/** A licence entry: its [title] (part and licence), the [parts] under it, and its text in `assets/licenses/`. */
private class Licence(
    @param:StringRes val title: Int,
    @param:StringRes val parts: Int,
    val file: String?,
)

/** What the APK ships besides gebites itself (see the release runtime classpath), and the map data's attribution. */
private val LICENSES =
    listOf(
        Licence(R.string.licenses_maplibre, R.string.licenses_maplibre_parts, "maplibre-BSD-2.txt"),
        Licence(
            R.string.licenses_maplibre_native,
            R.string.licenses_maplibre_native_parts,
            "maplibre-native-third-party.txt",
        ),
        Licence(R.string.licenses_apache, R.string.licenses_apache_parts, "apache-2.0.txt"),
        Licence(R.string.licenses_material_symbols, R.string.licenses_material_symbols_parts, "apache-2.0.txt"),
        Licence(R.string.licenses_checker, R.string.licenses_checker_parts, "checker-qual-MIT.txt"),
        Licence(R.string.licenses_qrcodegen, R.string.licenses_qrcodegen_parts, "qrcodegen-MIT.txt"),
        Licence(R.string.licenses_protobuf, R.string.licenses_protobuf_parts, "protobuf-BSD-3.txt"),
        Licence(R.string.licenses_publicsuffix, R.string.licenses_publicsuffix_parts, "publicsuffix-MPL-2.0.txt"),
        Licence(R.string.licenses_jts, R.string.licenses_jts_parts, "jts-EDL.txt"),
        Licence(R.string.licenses_nunito, R.string.licenses_nunito_parts, "nunito-OFL.txt"),
        Licence(R.string.licenses_noto, R.string.licenses_noto_parts, "noto-OFL.txt"),
        Licence(R.string.licenses_map_data, R.string.licenses_map_data_parts, null),
    )
