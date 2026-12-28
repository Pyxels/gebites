package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.imports.FetchedActivity
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.ServerFetch
import de.gebites.app.net.ApiError
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.PolarChecks
import de.gebites.core.api.PolarErrors
import de.gebites.core.api.RunRefusals
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.FetchStatus

/** Polar's privacy notice, linked from what connecting means. */
const val POLAR_PRIVACY_URL = "https://www.polar.com/en/legal/privacy-notice"

/** Why a call of a Polar or Garmin route did not work. */
enum class FetchProblem {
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
        fun of(e: ApiError): FetchProblem =
            when (e) {
                is ApiError.Network -> {
                    Offline
                }

                is ApiError.Http -> {
                    when (e.code) {
                        PolarErrors.OFF, GarminErrors.OFF -> Off

                        PolarErrors.CONNECTED -> Connected

                        PolarErrors.NOT_CONNECTED, GarminErrors.NO_KEY -> NotConnected

                        // The same code for both, as those of the activities below
                        PolarErrors.TOO_SOON -> TooSoon

                        PolarErrors.NO_ACTIVITY -> NoActivity

                        PolarErrors.TOO_OLD -> TooOld

                        PolarErrors.NOT_IMPORTABLE -> NotImportable

                        PolarErrors.FAILED, GarminErrors.FAILED -> Failed

                        PolarErrors.BUSY, GarminErrors.BUSY -> Busy

                        // The server is there, only this land it cannot work out now
                        RunRefusals.CLAIM_FAILED -> Other

                        else -> if (e.status >= SERVER_ERROR) Offline else Other
                    }
                }
            }

        private const val SERVER_ERROR = 500
    }
}

/** An activity as the Import screen's card of what the server fetched lists it. */
@Immutable
data class FetchRow(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    /** The source's own word for a run, walk or hike. */
    val kind: String,
    /** One of [FetchOutcomes]. */
    val outcome: String,
    val distanceM: Double?,
    val kmh: Int?,
    /** When my run a skipped duplicate covers started, when known. */
    val overlapStartMs: Long?,
    /** The run whose detail a tap opens: imported, and this phone knows it (its claim, or its row of "My runs"). */
    val openRunId: String?,
    val canImportAnyway: Boolean,
    val canImportAgain: Boolean,
)

/** "Connect Polar" with what it means: [opening] while the server is asked for Polar's page. */
@Immutable
data class FetchConnectDialog(
    val opening: Boolean = false,
    val problem: FetchProblem? = null,
)

/**
 * What the server fetches for me from Polar (rules 34 to 37) or, with my key on the server, from Garmin (rules 26 to
 * 29): its section of the import settings and its card on the Import screen. [state] is the server's, null until it answered
 * ([loadFailed] when it did not).
 */
@Immutable
data class FetchUi(
    val source: ImportSource,
    val state: ServerFetch? = null,
    val loadFailed: Boolean = false,
    /** Check now, Disconnect (Remove key) or a new interval is under way. */
    val acting: Boolean = false,
    /** What did not work of these. */
    val problem: FetchProblem? = null,
    /** Polar only. */
    val connect: FetchConnectDialog? = null,
    val rows: List<FetchRow> = emptyList(),
    /** The activity being imported by hand. */
    val importing: String? = null,
    val importProblem: FetchProblem? = null,
    /** The activity whose Import again waits for confirmation. */
    val confirmAgain: String? = null,
    val nowMs: Long = 0,
) {
    val connected: Boolean get() = state?.connected == true

    /** The server did not answer yet, and the last try failed. */
    val unanswered: Boolean get() = state == null && loadFailed

    /** The settings have a Polar section: offered or still connected, or it could not be asked for (Retry). */
    val showsSettings: Boolean get() = if (state == null) unanswered else state.offered || state.connected

    /** The Import screen offers "Connect Polar": the host offers it and I am not connected. */
    val connectable: Boolean get() = state != null && state.offered && !state.connected
}

/** The source asked to wait and the wait is not over at [nowMs]. */
fun ServerFetch.waiting(nowMs: Long): Boolean =
    status == FetchStatus.RATE_LIMITED && nextCheckMs.let { it == null || it > nowMs }

/** When Check now is taken again after the last check, null when it is now or not by waiting. */
fun ServerFetch.checkAgainAtMs(nowMs: Long): Long? =
    lastCheckedMs
        // The same for Garmin
        ?.let { it + PolarChecks.CHECK_NOW_MIN_GAP_MS }
        ?.takeIf { it > nowMs && offered && !checking && !stopped && !waiting(nowMs) }

/** Check now is taken: connected, no check running, the source neither stopped nor waiting, the last check not just now. */
fun ServerFetch.canCheck(nowMs: Long): Boolean = importsOpen(nowMs) && checkAgainAtMs(nowMs) == null

/** Activities can be imported by hand: the source takes the access or key and does not ask to wait, no check is under way. */
fun ServerFetch.importsOpen(nowMs: Long): Boolean = offered && connected && !checking && !stopped && !waiting(nowMs)

/** How many of the activities were imported. */
val ServerFetch.importedCount: Int get() = activities.count { it.outcome == FetchOutcomes.IMPORTED }

/** How many of the activities were skipped (Import anyway). */
val ServerFetch.skippedCount: Int get() = activities.count { it.outcome in FetchOutcomes.SKIPPED }

/**
 * How long to wait before asking for this state again, null for not by itself: while a check runs after [polls] asks,
 * longer each time; else shortly after the next check the server planned.
 */
fun ServerFetch.pollDelayMs(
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
 * The card's rows at [nowMs]: [known] says whether this phone knows a run (its detail opens then),
 * [startOf] when a run of mine started, if known.
 */
fun fetchRows(
    state: ServerFetch?,
    nowMs: Long,
    known: (String) -> Boolean,
    startOf: (String) -> Long?,
): List<FetchRow> {
    state ?: return emptyList()
    val open = state.importsOpen(nowMs)
    return state.activities.map { e ->
        val byHand = open && canClaim(e, nowMs)
        FetchRow(
            id = e.id,
            startMs = e.startMs,
            endMs = e.endMs,
            kind = e.kind,
            outcome = e.outcome,
            distanceM = e.distanceM,
            kmh = e.kmh,
            overlapStartMs = e.overlapRunId?.let(startOf),
            openRunId = e.runId?.takeIf { e.outcome == FetchOutcomes.IMPORTED && known(it) },
            canImportAnyway = byHand && e.outcome in FetchOutcomes.SKIPPED,
            canImportAgain = byHand && e.outcome == FetchOutcomes.DELETED,
        )
    }
}

/** The runs [state] says were imported that this phone does not know ([known]): their rows cannot open yet. */
fun unknownRuns(
    state: ServerFetch,
    known: (String) -> Boolean,
): Set<String> =
    state.activities
        .filter { it.outcome == FetchOutcomes.IMPORTED }
        .mapNotNullTo(HashSet()) { a -> a.runId?.takeIf { !known(it) } }

private fun canClaim(
    e: FetchedActivity,
    nowMs: Long,
): Boolean = e.importUntilMs.let { it != null && it > nowMs }
