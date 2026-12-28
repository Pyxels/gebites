package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.ServerFetch
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.core.api.GarminCheckStatus
import de.gebites.core.api.PolarStatus
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.FetchStatus

/** The source as the texts name it. */
@Composable
private fun sourceName(source: ImportSource): String =
    stringResource(
        when (source) {
            ImportSource.Garmin -> R.string.run_source_garmin
            ImportSource.Polar -> R.string.run_source_polar
        },
    )

/** "Checked Dec 7, 21:47 · 3 imported, 1 skipped", or what is wrong and when the server tries again. */
@Composable
internal fun fetchStatusText(state: ServerFetch): String {
    val name = sourceName(state.source)
    val next = state.nextCheckMs?.let { formatClock(it) }
    return when {
        state.checking -> {
            stringResource(R.string.fetch_status_checking, name)
        }

        state.status == FetchStatus.OK -> {
            stringResource(
                R.string.garmin_status_checked,
                state.lastCheckedMs?.let { formatRunTime(it) }.orEmpty(),
                pluralStringResource(R.plurals.garmin_imported_count, state.importedCount, state.importedCount),
                pluralStringResource(R.plurals.garmin_skipped_count, state.skippedCount, state.skippedCount),
            )
        }

        state.status == PolarStatus.REVOKED -> {
            stringResource(R.string.polar_status_revoked)
        }

        state.status == PolarStatus.CONSENTS -> {
            stringResource(R.string.polar_status_consents)
        }

        state.status == GarminCheckStatus.KEY_REJECTED -> {
            stringResource(R.string.garmin_server_key_rejected)
        }

        state.status == FetchStatus.RATE_LIMITED -> {
            next?.let { stringResource(R.string.fetch_status_busy_until, name, it) }
                ?: stringResource(R.string.fetch_status_busy, name)
        }

        state.status == FetchStatus.FAILING -> {
            next?.let { stringResource(R.string.fetch_status_failing_until, name, it) }
                ?: stringResource(R.string.fetch_status_failing, name)
        }

        else -> {
            stringResource(
                when (state.source) {
                    ImportSource.Garmin -> R.string.garmin_status_not_checked
                    ImportSource.Polar -> R.string.polar_status_not_checked
                },
            )
        }
    }
}

@Composable
private fun problemText(
    problem: FetchProblem,
    source: ImportSource,
): String {
    val name = sourceName(source)
    return when (problem) {
        FetchProblem.Offline -> {
            stringResource(R.string.fetch_error_offline)
        }

        FetchProblem.Off -> {
            stringResource(R.string.fetch_error_off, name)
        }

        FetchProblem.Connected -> {
            stringResource(R.string.polar_error_connected)
        }

        FetchProblem.NotConnected -> {
            when (source) {
                ImportSource.Garmin -> stringResource(R.string.garmin_error_no_key)
                ImportSource.Polar -> stringResource(R.string.polar_error_not_connected)
            }
        }

        FetchProblem.TooSoon -> {
            stringResource(R.string.fetch_error_too_soon, name)
        }

        FetchProblem.NoActivity -> {
            stringResource(R.string.fetch_error_no_activity)
        }

        FetchProblem.TooOld -> {
            stringResource(R.string.fetch_error_too_old)
        }

        FetchProblem.NotImportable -> {
            stringResource(R.string.fetch_error_not_importable)
        }

        FetchProblem.Failed -> {
            stringResource(R.string.fetch_error_failed, name)
        }

        FetchProblem.Busy -> {
            stringResource(R.string.fetch_error_busy, name)
        }

        FetchProblem.Other -> {
            stringResource(R.string.fetch_error_other)
        }
    }
}

/** Why it did not work, read out when it appears. */
@Composable
internal fun ProblemText(
    problem: FetchProblem,
    source: ImportSource,
    modifier: Modifier = Modifier,
) {
    Text(
        problemText(problem, source),
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = LocalGebitesColors.current.danger,
    )
}

/**
 * The part of the Import screen for one source ("From Polar", "Garmin Connect"): the status and what the server's
 * checks found in the last 8 days.
 */
@Composable
fun FetchSection(
    fetch: FetchUi,
    enabled: Boolean,
    actions: FetchActions,
    modifier: Modifier = Modifier,
) {
    val state = fetch.state ?: return
    val usable = enabled && fetch.importing == null
    val title =
        when (fetch.source) {
            ImportSource.Garmin -> R.string.garmin_title
            ImportSource.Polar -> R.string.run_origin_polar
        }
    val notOffered =
        when (fetch.source) {
            ImportSource.Garmin -> R.string.garmin_not_offered_import
            ImportSource.Polar -> R.string.polar_not_offered_import
        }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(title))
        Block {
            item {
                SectionNote(
                    if (fetch.importing != null) stringResource(R.string.fetch_importing) else fetchStatusText(state),
                )
            }
            if (!state.offered) item { SectionNote(stringResource(notOffered)) }
            fetch.importProblem?.let {
                item { ProblemText(it, fetch.source, Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) }
            }
            if (fetch.rows.isEmpty()) {
                item { SectionNote(stringResource(R.string.fetch_card_empty, sourceName(fetch.source))) }
            }
            fetch.rows.forEach { row ->
                item {
                    FetchedRowView(
                        stringResource(kindLabel(row.kind)),
                        row.startMs,
                        row.endMs,
                        row.distanceM,
                        fetchOutcomeText(row),
                        usable,
                        onAnyway = { actions.onAnyway(row.id) }.takeIf { row.canImportAnyway },
                        onAgain = { actions.onAgain(row.id) }.takeIf { row.canImportAgain },
                        onOpen = row.openRunId?.let { id -> { actions.onOpenRun(id) } },
                    )
                }
            }
        }
    }
}

/** Run, walk or hike for the source's word for an activity (the checks take only these). */
private fun kindLabel(kind: String): Int =
    when {
        kind.contains("walk", ignoreCase = true) -> R.string.session_walk
        kind.uppercase() in HIKES -> R.string.session_hike
        else -> R.string.session_run
    }

private val HIKES = setOf("HIKING", "MOUNTAINEERING")

@Composable
private fun fetchOutcomeText(row: FetchRow): String =
    when (row.outcome) {
        FetchOutcomes.IMPORTED -> {
            stringResource(R.string.garmin_outcome_imported)
        }

        FetchOutcomes.SKIPPED_FAST -> {
            row.kmh?.let { stringResource(R.string.garmin_outcome_fast, it) }
                ?: stringResource(R.string.garmin_outcome_fast_plain)
        }

        FetchOutcomes.SKIPPED_DUPLICATE -> {
            row.overlapStartMs?.let { stringResource(R.string.garmin_outcome_duplicate, formatRunTime(it)) }
                ?: stringResource(R.string.fetch_outcome_duplicate_plain)
        }

        FetchOutcomes.NO_GPS -> {
            stringResource(R.string.garmin_outcome_no_gps)
        }

        FetchOutcomes.STALE -> {
            stringResource(R.string.garmin_outcome_stale)
        }

        FetchOutcomes.UNREADABLE -> {
            stringResource(R.string.garmin_outcome_unreadable)
        }

        FetchOutcomes.DELETED -> {
            stringResource(R.string.garmin_outcome_deleted)
        }

        // NOT_IMPORTABLE, and whatever a newer server says
        else -> {
            stringResource(R.string.garmin_outcome_not_importable)
        }
    }
