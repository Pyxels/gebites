package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.RunDeletion
import de.gebites.core.imports.Imports

/** Where a saved run came from. */
enum class RunSource { Recorded, Gpx, HealthConnect }

/** Where a saved run stands with the server. */
enum class RunStatus { Pending, Uploaded, Rejected, Deleted }

/** One row of "My runs": [claimM2] once the server took it (null while pending or refused). */
@Immutable
data class MyRunUi(
    val runId: String,
    val startedAtMs: Long,
    val distanceM: Double,
    val claimM2: Double?,
    val source: RunSource,
    val status: RunStatus,
    /** Delete is offered: always before the upload, else within the window (see [RunDeletion]). */
    val deletable: Boolean,
    /** A delete of it is running. */
    val deleting: Boolean = false,
)

/** "My runs": the saved runs, newest first, and the run whose delete waits for confirmation. */
@Immutable
data class MyRunsUi(
    val runs: List<MyRunUi> = emptyList(),
    val confirm: String? = null,
)

/**
 * The rows of "My runs" from the saved [runs], their upload status in [data] and the synced [claims] (the land a
 * claim took as replayed, so it follows disputes and deletions of others), newest first. A run the server took counts
 * as deletable while [RunDeletion.isOpen] at [nowMs] (unknown acceptance, from an older server: the server decides).
 */
fun buildMyRuns(
    runs: List<RecordedRun>,
    data: SyncData,
    claims: ClaimState,
    nowMs: Long,
    deleting: Set<String> = emptySet(),
): List<MyRunUi> =
    runs
        .sortedWith(compareByDescending<RecordedRun> { it.startedAtMs }.thenBy { it.id })
        .map { run ->
            val result = data.results[run.id]
            val status =
                when {
                    result?.deleted == true -> RunStatus.Deleted
                    result != null -> RunStatus.Uploaded
                    run.id in data.rejected -> RunStatus.Rejected
                    else -> RunStatus.Pending
                }
            val claim = result?.claim
            val claimM2 =
                when {
                    status != RunStatus.Uploaded || result == null -> null
                    claim == null -> 0.0
                    else -> claims.effects[claim.seq]?.claimM2 ?: result.claimM2
                }
            val acceptedAtMs = claim?.acceptedAtMs ?: result?.acceptedAtMs
            val deletable =
                when (status) {
                    RunStatus.Pending, RunStatus.Rejected -> true
                    RunStatus.Uploaded -> acceptedAtMs == null || RunDeletion.isOpen(acceptedAtMs, nowMs)
                    RunStatus.Deleted -> false
                }
            MyRunUi(
                runId = run.id,
                startedAtMs = run.startedAtMs,
                distanceM = run.distanceM,
                claimM2 = claimM2,
                source =
                    when (run.source) {
                        Imports.SOURCE_GPX -> RunSource.Gpx
                        Imports.SOURCE_HEALTH_CONNECT -> RunSource.HealthConnect
                        else -> RunSource.Recorded
                    },
                status = status,
                deletable = deletable,
                deleting = run.id in deleting,
            )
        }
