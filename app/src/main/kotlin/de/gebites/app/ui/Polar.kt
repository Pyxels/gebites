package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.net.ApiError
import de.gebites.core.api.PolarChecks
import de.gebites.core.api.PolarErrors
import de.gebites.core.api.PolarExerciseDto
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.PolarStatus
import de.gebites.core.imports.FetchOutcomes

/** Polar's privacy notice, linked from what connecting means. */
const val POLAR_PRIVACY_URL = "https://www.polar.com/en/legal/privacy-notice"

/** Why a call of a Polar route did not work. */
enum class PolarProblem {
    /** No answer, or the server failing. */
    Offline,
    Off,
    Connected,
    NotConnected,
    TooSoon,
    NoActivity,
    TooOld,
    NotImportable,
    Failed,
    Busy,
    Other,
    ;

    companion object {
        fun of(e: ApiError): PolarProblem =
            when (e) {
                is ApiError.Network -> {
                    Offline
                }

                is ApiError.Http -> {
                    when (e.code) {
                        PolarErrors.OFF -> Off
                        PolarErrors.CONNECTED -> Connected
                        PolarErrors.NOT_CONNECTED -> NotConnected
                        PolarErrors.TOO_SOON -> TooSoon
                        PolarErrors.NO_ACTIVITY -> NoActivity
                        PolarErrors.TOO_OLD -> TooOld
                        PolarErrors.NOT_IMPORTABLE -> NotImportable
                        PolarErrors.FAILED -> Failed
                        PolarErrors.BUSY -> Busy
                        else -> if (e.status >= SERVER_ERROR) Offline else Other
                    }
                }
            }

        private const val SERVER_ERROR = 500
    }
}

/** An exercise as the Import screen's Polar card lists it. */
@Immutable
data class PolarRow(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val sport: String,
    /** One of [FetchOutcomes]. */
    val outcome: String,
    val distanceM: Double?,
    val kmh: Int?,
    /** When my run a skipped duplicate covers started, when known. */
    val overlapStartMs: Long?,
    /** The run whose detail a tap opens: imported, and its claim is on this phone. */
    val openRunId: String?,
    val canImportAnyway: Boolean,
    val canImportAgain: Boolean,
)

/** "Connect Polar" with what it means: [opening] while the server is asked for Polar's page. */
@Immutable
data class PolarConnectDialog(
    val opening: Boolean = false,
    val problem: PolarProblem? = null,
)

/**
 * The Polar section of the settings and the Import screen's card (rules 34 to 37). [state] is the server's, null until
 * it answered ([loadFailed] when it did not).
 */
@Immutable
data class PolarUi(
    val state: PolarStateDto? = null,
    val loadFailed: Boolean = false,
    /** Check now or Disconnect is under way. */
    val acting: Boolean = false,
    /** Check now or Disconnect did not work. */
    val problem: PolarProblem? = null,
    val connect: PolarConnectDialog? = null,
    val rows: List<PolarRow> = emptyList(),
    /** The exercise being imported by hand. */
    val importing: String? = null,
    val importProblem: PolarProblem? = null,
    /** The exercise whose Import again waits for confirmation. */
    val confirmAgain: String? = null,
    val nowMs: Long = 0,
) {
    val connected: Boolean get() = state?.connected == true

    /** The settings have a Polar section: offered or still connected, or it could not be asked for (Retry). */
    val showsSettings: Boolean get() = if (state == null) loadFailed else state.offered || state.connected

    /** The Import screen offers "Connect Polar": the host offers it and I am not connected. */
    val connectable: Boolean get() = state != null && state.offered && !state.connected
}

/**
 * Polar stopped the checks until I connect again: it withdrew the access, or its consents are not accepted. Connect
 * again is offered then, while still connected.
 */
val PolarStateDto.stopped: Boolean get() = status == PolarStatus.REVOKED || status == PolarStatus.CONSENTS

/** Polar asked to wait and the wait is not over at [nowMs]. */
fun PolarStateDto.waiting(nowMs: Long): Boolean =
    status == PolarStatus.RATE_LIMITED && nextCheckMs.let { it == null || it > nowMs }

/** When Check now is taken again after the last check, null when it is now or not by waiting. */
fun PolarStateDto.checkAgainAtMs(nowMs: Long): Long? =
    lastCheckedMs
        ?.let { it + PolarChecks.CHECK_NOW_MIN_GAP_MS }
        ?.takeIf { it > nowMs && offered && !checking && !stopped && !waiting(nowMs) }

/** Check now is taken: connected, no check running, Polar neither stopped nor waiting, the last check not just now. */
fun PolarStateDto.canCheck(nowMs: Long): Boolean = importsOpen(nowMs) && checkAgainAtMs(nowMs) == null

/** Exercises can be imported by hand: Polar takes the access and does not ask to wait, no check is under way. */
fun PolarStateDto.importsOpen(nowMs: Long): Boolean = offered && connected && !checking && !stopped && !waiting(nowMs)

/** How many of the exercises were imported. */
val PolarStateDto.importedCount: Int get() = activities.count { it.outcome == FetchOutcomes.IMPORTED }

/** How many of the exercises were skipped (Import anyway). */
val PolarStateDto.skippedCount: Int get() = activities.count { it.outcome in FetchOutcomes.SKIPPED }

/**
 * How long to wait before asking for this state again, null for not by itself: while a check runs after [polls] asks,
 * longer each time; else shortly after the next check the server planned.
 */
fun PolarStateDto.pollDelayMs(
    polls: Int,
    nowMs: Long,
): Long? {
    if (checking) return POLL_MS[polls.coerceAtMost(POLL_MS.lastIndex)]
    val next = nextCheckMs
    if (!offered || !connected || next == null || stopped) return null
    // Long overdue: the server has not got to it, asking on and on would not help
    if (nowMs - next > OVERDUE_MS) return null
    return (next - nowMs + AFTER_CHECK_MS).coerceAtLeast(POLL_MS.last())
}

private val POLL_MS = listOf(3_000L, 10_000L, 30_000L)
private const val OVERDUE_MS = 2 * 60_000L
private const val AFTER_CHECK_MS = 5_000L

/**
 * The card's rows at [nowMs]: [hasClaim] says whether a run's claim is on this phone (its detail opens then),
 * [startOf] when a run of mine started, if known.
 */
fun polarRows(
    state: PolarStateDto?,
    nowMs: Long,
    hasClaim: (String) -> Boolean,
    startOf: (String) -> Long?,
): List<PolarRow> {
    state ?: return emptyList()
    val open = state.importsOpen(nowMs)
    return state.activities.map { e ->
        val byHand = open && canClaim(e, nowMs)
        PolarRow(
            id = e.id,
            startMs = e.startMs,
            endMs = e.endMs,
            sport = e.sport,
            outcome = e.outcome,
            distanceM = e.distanceM,
            kmh = e.kmh,
            overlapStartMs = e.overlapRunId?.let(startOf),
            openRunId = e.runId?.takeIf { e.outcome == FetchOutcomes.IMPORTED && hasClaim(it) },
            canImportAnyway = byHand && e.outcome in FetchOutcomes.SKIPPED,
            canImportAgain = byHand && e.outcome == FetchOutcomes.DELETED,
        )
    }
}

private fun canClaim(
    e: PolarExerciseDto,
    nowMs: Long,
): Boolean = e.importUntilMs.let { it != null && it > nowMs }
