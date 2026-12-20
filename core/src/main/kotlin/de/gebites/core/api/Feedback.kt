package de.gebites.core.api

import de.gebites.core.TrackPoint
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What a feedback report is about. */
@Serializable
enum class FeedbackKind {
    @SerialName("bug")
    Bug,

    @SerialName("idea")
    Idea,

    @SerialName("other")
    Other,
}

/**
 * The phone and app state at the moment the player tapped Feedback. The web app ([client] "web") has no version code,
 * SDK or manufacturer (0 and ""), says its browser ("Firefox on Linux") as [model] and its window as the screen.
 */
@Serializable
data class FeedbackDiagnostics(
    val appVersion: String,
    val appVersionCode: Int,
    val sdkInt: Int,
    val manufacturer: String,
    val model: String,
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val densityDpi: Int,
    val fontScale: Float,
    val locale: String,
    val zone: String,
    /** map, run, summary, standings, import, my-runs or first-start (the web app: also run-detail, settings, ...). */
    val screen: String,
    /**
     * ok, unauthorized, or failed with its class: failed-network, failed-server, failed-refused or failed-unexpected
     * (older apps said offline for the first two).
     */
    val syncStatus: String,
    /** Since when syncs fail (the name is older than the classes). */
    val offlineSinceMs: Long? = null,
    val lastSyncOkMs: Long? = null,
    val pendingRuns: Int = 0,
    /** idle, recording or paused. */
    val runState: String,
    val runPoints: Int = 0,
    val playerId: String? = null,
    val playerName: String? = null,
    /** False when the map snapshot did not arrive in time and the picture shows the overlay only. */
    val mapInPicture: Boolean? = null,
    /** The Garmin import: "off", or "on, status=..." (never the key). Absent from older apps. */
    val garmin: String? = null,
    /** "web" from the web app; absent from the Android app. */
    val client: String? = null,
    /** The browser's user agent (web app only). */
    val userAgent: String? = null,
)

/** One line of the trail: what happened at [atMs], in fixed words (never typed text). */
@Serializable
data class FeedbackTrailLine(
    val atMs: Long,
    val what: String,
)

/**
 * A run attached to a report: the one being recorded or paused, or the newest saved one; from the web app the run
 * whose detail is open, or my newest run on the server.
 */
@Serializable
data class FeedbackRun(
    /** recording, paused or saved; from the web app viewed (the run detail open) or last (my newest run). */
    val source: String,
    val runId: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val imported: Boolean = false,
    val points: List<TrackPoint>,
    val segmentStarts: List<Int> = emptyList(),
    /** The point count before thinning, when the phone thinned the run to fit the size limit. */
    val thinnedFrom: Int? = null,
)

/**
 * `POST /api/v1/feedback`: one report. [id] is a canonical lower-case UUID chosen by the phone; a repeat is answered
 * with [FeedbackResult.duplicate]. Pictures are base64 PNGs; [markedPng] is sent only when the player drew marks.
 * [dropped] lists what the phone left out to stay below [ApiLimits.MAX_FEEDBACK_BYTES]: run-thinned, run, screen or
 * pictures.
 */
@Serializable
data class FeedbackUpload(
    val id: String,
    val createdAtMs: Long,
    val kind: FeedbackKind,
    val text: String,
    val diagnostics: FeedbackDiagnostics,
    val trail: List<FeedbackTrailLine> = emptyList(),
    val screenPng: String? = null,
    val markedPng: String? = null,
    val run: FeedbackRun? = null,
    val dropped: List<String> = emptyList(),
)

/** The server kept report [id]; [duplicate] when it had it already. */
@Serializable
data class FeedbackResult(
    val id: String,
    val duplicate: Boolean = false,
)

/**
 * A report as a feedback admin is told about it: [playerName] sent a [kind] report [id] received at [receivedAtMs],
 * its words shortened to [preview] ([de.gebites.core.notify.FeedbackNotices.preview]). Never its pictures, run or
 * details.
 */
@Serializable
data class FeedbackNoticeDto(
    val id: String,
    val playerId: String,
    val playerName: String,
    val kind: FeedbackKind,
    val preview: String,
    val receivedAtMs: Long,
)

/**
 * `GET /api/v1/feedback/notices`: whether the calling player is a feedback admin ([admin], made by the host with the
 * admin command), and if so the reports of the other players the server received in the last
 * [de.gebites.core.notify.FeedbackNotices.WINDOW_MS], newest first, at most [ApiLimits.FEEDBACK_NOTICES] ([reports];
 * empty for everyone else). [atMs] is the server's clock at the answer, the clock of the reports' times.
 */
@Serializable
data class FeedbackNoticesDto(
    val admin: Boolean,
    val reports: List<FeedbackNoticeDto> = emptyList(),
    val atMs: Long? = null,
)
