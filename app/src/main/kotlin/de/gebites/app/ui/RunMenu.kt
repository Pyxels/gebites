package de.gebites.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText

/** My newest runs the menu shows before "All runs". */
private const val MENU_RUNS = 2

/** What the Run menu does; each closes it. */
class RunMenuActions(
    val onStart: () -> Unit,
    val onOpenRun: (RunTarget) -> Unit,
    val onOpenMyRuns: () -> Unit,
    val onChooseGpx: () -> Unit,
    /** The Import screen, which lists Health Connect's runs and what Garmin and Polar fetched. */
    val onOpenImport: () -> Unit,
    /** Where Garmin or Polar is connected and set up. */
    val onOpenImportSettings: (SettingsPlace) -> Unit,
    val onClose: () -> Unit,
)

/**
 * What the Run button opens (concept, Look > Dock): my newest runs and all of them, where runs come in from (a GPX
 * file, Health Connect, Garmin and Polar with how their last check went, or to connect them), and "Start a run".
 */
@Composable
fun RunMenu(
    myRuns: MyRunsUi,
    garmin: GarminUi,
    garminServer: FetchUi,
    polar: FetchUi,
    actions: RunMenuActions,
) {
    AppSheet(stringResource(R.string.run_menu_title), actions.onClose) {
        Block {
            for (run in myRuns.runs.take(MENU_RUNS)) item { MenuRun(run, actions.onOpenRun) }
            if (myRuns.runs.isNotEmpty()) {
                item {
                    BlockRow(
                        stringResource(R.string.run_menu_all),
                        icon = R.drawable.ic_list,
                        onClick = actions.onOpenMyRuns,
                        chevron = true,
                    )
                }
            }
        }
        Block {
            item {
                BlockRow(
                    stringResource(R.string.import_gpx_title),
                    icon = R.drawable.ic_file,
                    onClick = actions.onChooseGpx,
                    onClickLabel = stringResource(R.string.import_gpx_choose),
                    chevron = true,
                )
            }
            item {
                BlockRow(
                    stringResource(R.string.run_menu_health),
                    icon = R.drawable.ic_heart,
                    text = stringResource(R.string.run_menu_health_text),
                    onClick = actions.onOpenImport,
                    chevron = true,
                )
            }
            garminSource(garmin, garminServer, actions)
            polarSource(polar, actions)
        }
        BigButton(
            stringResource(R.string.run_menu_start),
            actions.onStart,
            Modifier.fillMaxWidth(),
            icon = R.drawable.ic_run,
        )
    }
}

/** Garmin: checked by this phone or by the server, else to connect. */
private fun BlockScope.garminSource(
    garmin: GarminUi,
    server: FetchUi,
    actions: RunMenuActions,
) {
    val state = server.state
    when {
        garmin.keyOnServer && server.connected && state != null -> {
            item {
                SourceRow(
                    stringResource(R.string.run_source_garmin),
                    fetchStatusText(state),
                    stringResource(R.string.run_menu_garmin_settings),
                    actions.onOpenImport,
                ) { actions.onOpenImportSettings(SettingsPlace.Garmin) }
            }
        }

        garmin.hasKey -> {
            item {
                SourceRow(
                    stringResource(R.string.run_source_garmin),
                    garminStatusText(garmin),
                    stringResource(R.string.run_menu_garmin_settings),
                    actions.onOpenImport,
                ) { actions.onOpenImportSettings(SettingsPlace.Garmin) }
            }
        }

        // On the server: nothing to connect, and nothing to say while its answer is still on its way
        garmin.keyOnServer -> {
            if (server.unanswered) {
                item { GarminUnansweredRow { actions.onOpenImportSettings(SettingsPlace.Garmin) } }
            }
        }

        else -> {
            item {
                ConnectRow(stringResource(R.string.import_connect_garmin)) {
                    actions.onOpenImportSettings(SettingsPlace.Garmin)
                }
            }
        }
    }
}

private fun BlockScope.polarSource(
    polar: FetchUi,
    actions: RunMenuActions,
) {
    val state = polar.state
    if (polar.connected && state != null) {
        item {
            SourceRow(
                stringResource(R.string.run_source_polar),
                fetchStatusText(state),
                stringResource(R.string.run_menu_polar_settings),
                actions.onOpenImport,
            ) { actions.onOpenImportSettings(SettingsPlace.Polar) }
        }
    } else if (polar.connectable) {
        item {
            ConnectRow(stringResource(R.string.polar_connect)) { actions.onOpenImportSettings(SettingsPlace.Polar) }
        }
    }
}

/** A run: when, whom its land is from and shared with or how it stands, and its hectares. */
@Composable
private fun MenuRun(
    run: MyRunUi,
    onOpen: (RunTarget) -> Unit,
) {
    val claimed = run.claimM2?.takeIf { it > 0 }
    val text =
        statusLabel(run.status, run.uploadFailedStatus)
            ?: when {
                claimed == null -> {
                    stringResource(R.string.run_menu_no_loop)
                }

                run.sharedWith.isEmpty() && run.takenFrom.isEmpty() -> {
                    stringResource(R.string.run_menu_claimed)
                }

                run.sharedWith.isEmpty() -> {
                    stringResource(R.string.player_run_from, ownerNames(run.takenFrom))
                }

                run.takenFrom.isEmpty() -> {
                    stringResource(R.string.run_shared_with, ownerNames(run.sharedWith))
                }

                else -> {
                    stringResource(
                        R.string.player_run_from_with,
                        ownerNames(run.takenFrom),
                        ownerNames(run.sharedWith),
                    )
                }
            }
    BlockRow(
        formatRunTime(run.startedAtMs),
        text = text,
        onClick = { onOpen(run.target) },
        onClickLabel = stringResource(R.string.run_open),
        end = claimed?.let { m2 -> { HaText(m2) } },
    )
}

/** "55.4 ha" at the end of a row. */
@Composable
internal fun HaText(m2: Double) {
    Text(
        stringResource(R.string.ha_value, formatHa(m2)),
        style = boardText(16.sp, FontWeight.W800),
        color = LocalGebitesColors.current.ink,
        maxLines = 1,
        softWrap = false,
    )
}

/** A connected source: what it fetched on a tap, its settings on the icon. */
@Composable
private fun SourceRow(
    name: String,
    status: String,
    settings: String,
    onOpen: () -> Unit,
    onSettings: () -> Unit,
) {
    BlockRow(name, icon = R.drawable.ic_import, text = status, onClick = onOpen) {
        IconTap(R.drawable.ic_settings, settings, onSettings, tint = LocalGebitesColors.current.primary)
    }
}

@Composable
private fun ConnectRow(
    label: String,
    onClick: () -> Unit,
) {
    BlockRow(label, icon = R.drawable.ic_import, onClick = onClick, chevron = true)
}
