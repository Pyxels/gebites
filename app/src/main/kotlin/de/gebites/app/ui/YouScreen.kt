package de.gebites.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.account.Identity
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.sync.SyncFailure
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.api.PlayerDto
import kotlinx.coroutines.delay

/** What the You screen does: each opens another screen or a system settings page, or changes something at once. */
class YouActions(
    val onBack: () -> Unit,
    val onPickColor: (index: Int, onFailed: () -> Unit) -> Unit,
    /** Android's page for this app's notifications. */
    val onNotifications: () -> Unit,
    val onAllowBackground: () -> Unit,
    val onBatterySettings: () -> Unit,
    val onAppSettings: () -> Unit,
    val onBackgroundHelp: () -> Unit,
    val onToggleAging: () -> Unit,
    val onToggleFeedback: () -> Unit,
    val onSync: () -> Unit,
    val onDevices: () -> Unit,
    /** Whom I follow. */
    val onFollowed: () -> Unit,
    val onHowItWorks: () -> Unit,
    /** "What's new": every entry. */
    val onWhatsNew: () -> Unit,
    val onAbout: () -> Unit,
)

/** How this phone stands, for the rows of "This device". */
@Immutable
data class DeviceUi(
    /** Android shows this app's notifications; null until looked up. */
    val notifications: Boolean? = null,
    /** Whether Android lets a run record with the screen off; null until looked up. */
    val background: BackgroundStatus? = null,
    val agingOn: Boolean = true,
    val feedbackOn: Boolean = false,
    /** Reports still to be sent. */
    val feedbackWaiting: Int = 0,
    val sync: SyncStatus = SyncStatus.Idle,
    /** When a sync last went through since the app started. */
    val lastSyncMs: Long? = null,
    /** My devices, this one included; null while not known. */
    val devices: Int? = null,
)

/**
 * What my badge on the map opens (concept, Screens > You): my name and colour, whom I follow ([follows], for all my
 * devices; no row while not known), this device (notifications, recording
 * with the screen off, feedback mode, syncing, my devices) and help. [newest] is the version of the newest What's new
 * entry.
 */
@Composable
fun YouScreen(
    identity: Identity,
    players: List<PlayerDto>,
    device: DeviceUi,
    follows: FollowsUi?,
    newest: String?,
    actions: YouActions,
    modifier: Modifier = Modifier,
) {
    var recording by rememberSaveable { mutableStateOf(false) }
    // The colour tapped shows at once, until the server took it or not
    var picked by remember(identity.colorIndex) { mutableStateOf<Int?>(null) }
    HeaderedScreen(stringResource(R.string.you), actions.onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "me") { Me(identity.name, picked ?: identity.colorIndex) }
            item(key = "colour") {
                Titled(stringResource(R.string.you_colour)) {
                    ColorChips(
                        selected = picked ?: identity.colorIndex,
                        usedBy = usedBy(players, exceptId = identity.playerId),
                        onSelect = {
                            if (it != identity.colorIndex) {
                                picked = it
                                actions.onPickColor(it) { picked = null }
                            }
                        },
                        enabled = picked == null,
                    )
                }
            }
            if (follows != null) {
                item(key = "followed") {
                    val others = remember(players, identity.playerId) { players.others(identity.playerId) }
                    Block {
                        item {
                            LinkRow(
                                stringResource(R.string.followed_title),
                                actions.onFollowed,
                                icon = R.drawable.ic_people,
                                subtitle = followedText(follows, others),
                            )
                        }
                    }
                }
            }
            item(key = "device") {
                Titled(stringResource(R.string.you_device)) {
                    DeviceBlock(device, actions, onRecording = { recording = true })
                }
            }
            item(key = "help") {
                Titled(stringResource(R.string.you_help)) {
                    Block {
                        item {
                            LinkRow(
                                stringResource(R.string.how_it_works),
                                actions.onHowItWorks,
                                icon = R.drawable.ic_help,
                            )
                        }
                        item {
                            LinkRow(
                                stringResource(R.string.whats_new),
                                actions.onWhatsNew,
                                icon = R.drawable.ic_spark,
                                subtitle = newest?.let { stringResource(R.string.you_version, it) },
                            )
                        }
                        item {
                            LinkRow(
                                stringResource(R.string.settings_about),
                                actions.onAbout,
                                icon = R.drawable.ic_info,
                                subtitle = stringResource(R.string.you_about_text),
                            )
                        }
                    }
                }
            }
        }
    }
    if (recording) RecordingSheet(device.background, actions, onDismiss = { recording = false })
}

@Composable
private fun Titled(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(title)
        content()
    }
}

/** My badge, large with a pale ring, beside my name. */
@Composable
private fun Me(
    name: String,
    colorIndex: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val player = colors.players[colorIndex.mod(colors.players.size)]
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InitialBadge(
            name,
            colorIndex,
            Modifier
                .border(4.dp, player.pastel, CircleShape)
                .padding(4.dp)
                .border(4.dp, colors.surface, CircleShape)
                .padding(4.dp),
            size = 68.dp,
        )
        Text(
            name,
            Modifier.weight(1f).semantics { heading() },
            style = boardText(27.sp, FontWeight.W900),
            color = colors.ink,
        )
    }
}

@Composable
private fun DeviceBlock(
    device: DeviceUi,
    actions: YouActions,
    onRecording: () -> Unit,
) {
    Block {
        item {
            val off = device.notifications == false
            LinkRow(
                stringResource(R.string.you_notifications),
                actions.onNotifications,
                icon = if (off) R.drawable.ic_bell else R.drawable.ic_bell_on,
                subtitle = stringResource(if (off) R.string.you_notifications_off else R.string.you_notifications_on),
            )
        }
        item {
            // Null until looked up: then the row says nothing yet
            val ok = device.background?.ok
            BlockRow(
                stringResource(R.string.settings_background),
                icon = R.drawable.ic_run,
                text =
                    ok?.let {
                        stringResource(if (it) R.string.background_ok else R.string.settings_background_text)
                    },
                onClick = onRecording,
                chevron = true,
            ) { if (ok == false) StatusIcon(ok = false) }
        }
        item {
            SwitchRow(
                stringResource(R.string.you_aging),
                device.agingOn,
                actions.onToggleAging,
                text = stringResource(R.string.you_aging_text),
                icon = R.drawable.ic_hourglass,
            )
        }
        item {
            SwitchRow(
                stringResource(R.string.you_feedback),
                device.feedbackOn,
                actions.onToggleFeedback,
                text =
                    if (device.feedbackWaiting > 0) {
                        pluralStringResource(
                            R.plurals.settings_feedback_waiting,
                            device.feedbackWaiting,
                            device.feedbackWaiting,
                        )
                    } else {
                        stringResource(R.string.you_feedback_text)
                    },
                icon = R.drawable.ic_feedback,
            )
        }
        item { SyncRow(device.sync, device.lastSyncMs, actions.onSync) }
        item {
            LinkRow(
                stringResource(R.string.devices_title),
                actions.onDevices,
                icon = R.drawable.ic_device,
                subtitle =
                    device.devices?.let {
                        if (it > 1) {
                            pluralStringResource(R.plurals.you_devices_more, it - 1, it - 1)
                        } else {
                            stringResource(R.string.you_devices_one)
                        }
                    },
            )
        }
    }
}

/** How long the check of a sync asked for shows. */
private const val SYNC_DONE_MS = 2_000L

/**
 * "Sync now" with how syncing stands. A sync asked for here that goes through ends in a green check for a moment; those
 * of their own accord do not, to stay calm.
 */
@Composable
private fun SyncRow(
    status: SyncStatus,
    lastMs: Long?,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val running = status == SyncStatus.Running
    // When the last sync was as it was asked for: a later one is the answer
    var askedAt by remember { mutableStateOf<Long?>(null) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(lastMs, status) {
        val asked = askedAt ?: return@LaunchedEffect
        if (status is SyncStatus.Failed || status == SyncStatus.Unauthorized) askedAt = null
        if (running || lastMs == null || lastMs <= asked) return@LaunchedEffect
        askedAt = null
        done = true
    }
    LaunchedEffect(done) {
        if (done) {
            delay(SYNC_DONE_MS)
            done = false
        }
    }
    BlockRow(
        stringResource(R.string.sync_now),
        // Read out for a sync asked for here only: the others change the words every minute
        // (merged, as without a tap nothing else makes the row one stop)
        modifier.semantics(mergeDescendants = true) {
            if (askedAt != null || done) liveRegion = LiveRegionMode.Polite
        },
        icon = R.drawable.ic_sync,
        text = syncText(status, lastMs),
        // Signed out: nothing to tap, but not dimmed, as the words stay
        onClick =
            {
                askedAt = lastMs ?: 0
                onSync()
            }.takeIf { status != SyncStatus.Unauthorized },
        enabled = !running,
    ) {
        if (done) Icon(painterResource(R.drawable.ic_check), stringResource(R.string.sync_done), tint = colors.bonus)
    }
}

/** "Last synced 12:30", with its day once that was not today; that this phone was signed out, as no sync helps then. */
@Composable
private fun syncText(
    status: SyncStatus,
    lastMs: Long?,
): String {
    val time = lastMs?.let { formatClockOrDay(it) }
    return when {
        status == SyncStatus.Running -> stringResource(R.string.you_syncing)
        status == SyncStatus.Unauthorized -> stringResource(R.string.unauthorized)
        (status as? SyncStatus.Failed)?.reason == SyncFailure.OldServer -> stringResource(R.string.sync_old_server)
        status is SyncStatus.Failed && time != null -> stringResource(R.string.you_sync_failed_since, time)
        status is SyncStatus.Failed -> stringResource(R.string.sync_failed)
        time != null -> stringResource(R.string.you_synced, time)
        else -> stringResource(R.string.you_not_synced)
    }
}

/** Whether Android lets a run record with the screen off: why it matters, what stands in the way and how to change it. */
@Composable
private fun RecordingSheet(
    background: BackgroundStatus?,
    actions: YouActions,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    AppSheet(stringResource(R.string.settings_background), onDismiss) {
        Text(
            stringResource(R.string.settings_background_text),
            style = boardText(16.sp, FontWeight.W600),
            color = colors.inkSecondary,
        )
        background?.let { BackgroundStatusRows(it) }
        Block {
            item { LinkRow(stringResource(R.string.background_battery_settings), actions.onBatterySettings) }
            if (background?.backgroundRestricted == true) {
                item { LinkRow(stringResource(R.string.background_app_settings), actions.onAppSettings) }
            }
            item {
                LinkRow(
                    stringResource(R.string.settings_help),
                    actions.onBackgroundHelp,
                    subtitle = stringResource(R.string.settings_help_site),
                )
            }
        }
        if (background?.batteryOptimized == true) {
            BigButton(stringResource(R.string.background_allow), actions.onAllowBackground, Modifier.fillMaxWidth())
        }
    }
}
