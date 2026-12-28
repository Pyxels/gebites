package de.gebites.app.imports

import de.gebites.core.api.GarminActivityDto
import de.gebites.core.api.GarminCheckStatus
import de.gebites.core.api.GarminPlace
import de.gebites.core.api.GarminStateDto
import de.gebites.core.api.PolarExerciseDto
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.PolarStatus
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.FetchStatus

/** A service runs come in from by themselves. */
enum class ImportSource { Garmin, Polar }

/**
 * What the server fetches for me from [source], the same for Polar (`GET /me/polar`) and Garmin with my key on the
 * server (`GET /me/garmin`): whether the host offers it, whether my account is [connected] (for Garmin: the server
 * holds my key), how the last check went ([status], of [FetchStatus] or the source's own) and what it found in the
 * last 8 days.
 */
data class ServerFetch(
    val source: ImportSource,
    val offered: Boolean,
    val connected: Boolean = false,
    val status: String = FetchStatus.NOT_CHECKED,
    val lastCheckedMs: Long? = null,
    val nextCheckMs: Long? = null,
    val checking: Boolean = false,
    val activities: List<FetchedActivity> = emptyList(),
    /** How often the server checks Garmin (min); null for Polar, which has no choice. */
    val intervalMinutes: Int? = null,
) {
    /**
     * The checks stopped until I do something: Polar withdrew the access or its consents are not accepted (Connect
     * again), or Garmin refused the key.
     */
    val stopped: Boolean get() = status in STOPPED

    private companion object {
        val STOPPED = setOf(PolarStatus.REVOKED, PolarStatus.CONSENTS, GarminCheckStatus.KEY_REJECTED)
    }
}

/** An activity the server looked at: [kind] is the source's word for it, [outcome] one of [FetchOutcomes]. */
data class FetchedActivity(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val kind: String,
    val outcome: String,
    val runId: String? = null,
    val distanceM: Double? = null,
    val kmh: Int? = null,
    val overlapRunId: String? = null,
    /** Until when Import anyway (skipped) or Import again (deleted) can still claim. */
    val importUntilMs: Long? = null,
)

fun PolarStateDto.toFetch() =
    ServerFetch(
        ImportSource.Polar,
        offered,
        connected,
        status,
        lastCheckedMs,
        nextCheckMs,
        checking,
        activities.map(PolarExerciseDto::toFetched),
    )

private fun PolarExerciseDto.toFetched() =
    FetchedActivity(id, startMs, endMs, sport, outcome, runId, distanceM, kmh, overlapRunId, importUntilMs)

fun GarminStateDto.toFetch() =
    ServerFetch(
        ImportSource.Garmin,
        offered,
        connected = place == GarminPlace.SERVER,
        status,
        lastCheckedMs,
        nextCheckMs,
        checking,
        activities.map(GarminActivityDto::toFetched),
        intervalMinutes,
    )

private fun GarminActivityDto.toFetched() =
    FetchedActivity(
        id.toString(),
        startMs,
        endMs,
        typeKey,
        outcome,
        runId,
        distanceM,
        kmh,
        overlapRunId,
        importUntilMs,
    )
