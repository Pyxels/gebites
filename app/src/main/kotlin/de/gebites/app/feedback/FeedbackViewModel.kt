package de.gebites.app.feedback

import android.graphics.BitmapFactory
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.gebites.app.AppGraph
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunMeta
import de.gebites.core.RecordedRun
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.FeedbackDiagnostics
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackRun
import de.gebites.core.api.FeedbackTrailLine
import de.gebites.core.api.FeedbackUpload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Base64
import java.util.UUID

/** How long the Feedback button says "Saved" after a report went into the queue. */
private const val SAVED_MS = 3_000L

/** The run a report can carry: the one being recorded ([current]) with [points], or the last saved one. */
@Immutable
data class RunOffer(
    val current: Boolean,
    val points: Int,
    val startedAtMs: Long,
)

/** Why Send did not go through. */
enum class FeedbackLine {
    /** [FEEDBACK_QUEUE_MAX] reports wait already. */
    QueueFull,

    /** The report could not be written on the phone. */
    Failed,
}

/** The Feedback sheet and its markup view. */
@Immutable
data class FeedbackUi(
    val open: Boolean = false,
    val kind: FeedbackKind = FeedbackKind.Bug,
    val text: String = "",
    val includePicture: Boolean = true,
    /** The picture of the screen, null until it is made (or when it could not be). */
    val picture: ImageBitmap? = null,
    val capturing: Boolean = false,
    /** The marks drawn on the picture. */
    val strokes: List<Stroke> = emptyList(),
    /** The markup view is open with these marks. */
    val marking: Marks? = null,
    val includeRun: Boolean = false,
    val runOffer: RunOffer? = null,
    val sending: Boolean = false,
    val line: FeedbackLine? = null,
    /** A report was just saved: the button says so for a moment. */
    val justSaved: Boolean = false,
) {
    val canSend: Boolean get() = text.isNotBlank() && !sending
}

/** What a report holds from the moment of the tap, besides what the sheet asks. */
private class Draft(
    val id: String,
    val createdAtMs: Long,
    val diagnostics: FeedbackDiagnostics,
    val trail: List<FeedbackTrailLine>,
    /** The run being recorded (or paused) at the tap, with its points as they were then. */
    val liveRun: FeedbackRun?,
    /** Without one, the newest saved run: its points are read from its file only when the report goes with it. */
    val savedRun: RunMeta?,
) {
    var picture: Picture? = null
    var capture: Job? = null
}

/**
 * The saved run of [meta] for a report, its points read now with [loadRun] (blocking); null when it has none: its file
 * cannot be read, or it is an old run whose points the phone gave up (they are on the server). The report then goes
 * without it and says so.
 */
internal fun savedFeedbackRun(
    meta: RunMeta,
    loadRun: (String) -> RecordedRun?,
): FeedbackRun? {
    val run = loadRun(meta.id) ?: return null
    return FeedbackRun(
        source = "saved",
        runId = run.id,
        startedAtMs = run.startedAtMs,
        endedAtMs = run.endedAtMs,
        imported = run.imported,
        points = run.points,
        segmentStarts = run.segmentStarts,
    )
}

/**
 * Feedback mode and the Feedback sheet: [open] takes the report's details at the tap, [send] fits it to the size
 * limit and puts it in the [queue], which the next sync sends. Switching the mode off closes the sheet and empties
 * the [trail]; reports already waiting still go.
 */
class FeedbackViewModel(
    private val settings: FeedbackSettings,
    private val trail: FeedbackTrail,
    private val queue: FeedbackQueue,
    private val recording: StateFlow<RecordingState>,
    private val runs: StateFlow<List<RunMeta>>,
    /** The saved run of an id with its points, read from its file (blocking); null when it cannot be read. */
    private val loadRun: (String) -> RecordedRun?,
    private val requestSync: () -> Unit,
    private val clock: () -> Long,
) : ViewModel() {
    private val mutableUi = MutableStateFlow(FeedbackUi())
    val ui: StateFlow<FeedbackUi> = mutableUi.asStateFlow()

    /** Feedback mode is on. */
    val on: StateFlow<Boolean> = settings.on

    /** Reports waiting for the sync. */
    val waiting: StateFlow<Int> = queue.count

    private var draft: Draft? = null
    private var lastView: TrailView? = null
    private var lastShown: Boolean? = null
    private var savedJob: Job? = null

    fun toggleMode() {
        val next = !settings.on.value
        settings.set(next)
        if (!next) {
            draft?.capture?.cancel()
            draft = null
            mutableUi.value = FeedbackUi()
        }
    }

    /** The screens' state as the trail sees it; records what changed while the mode is [on]. */
    fun watch(
        view: TrailView,
        on: Boolean,
    ) {
        trail.on(on)
        if (!on) {
            lastView = null
            return
        }
        trailEvents(lastView, view).forEach(trail::record)
        lastView = view
    }

    /** The app came to the front or went from it. */
    fun shown(shown: Boolean) {
        // A configuration change starts the activity again: no new line
        if (shown == lastShown) return
        lastShown = shown
        trail.record(TrailEvent.Shown(shown))
    }

    /** Feedback tapped with [diagnostics] taken then; the [picture] of the screen is being made. */
    fun open(
        diagnostics: FeedbackDiagnostics,
        picture: Deferred<Picture?>,
    ) {
        if (mutableUi.value.open) return
        trail.record(TrailEvent.Feedback("opened"))
        val live = liveRun()
        val saved = if (live == null) runs.value.maxByOrNull { it.endedAtMs } else null
        val d =
            Draft(
                id = UUID.randomUUID().toString(),
                createdAtMs = clock(),
                diagnostics = diagnostics,
                trail = trail.snapshot(),
                liveRun = live,
                savedRun = saved,
            )
        draft = d
        mutableUi.value =
            FeedbackUi(
                open = true,
                capturing = true,
                runOffer =
                    live?.let { RunOffer(true, it.points.size, it.startedAtMs) }
                        ?: saved?.let { RunOffer(false, it.pointCount, it.startedAtMs) },
                justSaved = mutableUi.value.justSaved,
            )
        d.capture =
            viewModelScope.launch {
                val made =
                    try {
                        picture.await()
                    } catch (_: CancellationException) {
                        // The capture was cancelled, not this: go on without a picture
                        ensureActive()
                        null
                    }
                d.picture = made
                val image = made?.let { decode(it.png) }
                if (draft === d) mutableUi.update { it.copy(picture = image, capturing = false) }
            }
    }

    fun pick(kind: FeedbackKind) {
        mutableUi.update { it.copy(kind = kind) }
    }

    fun type(text: String) {
        val max = ApiLimits.MAX_FEEDBACK_TEXT_CHARS
        val kept =
            if (text.codePointCount(0, text.length) >
                max
            ) {
                text.substring(0, text.offsetByCodePoints(0, max))
            } else {
                text
            }
        mutableUi.update { it.copy(text = kept, line = null) }
    }

    fun includePicture(include: Boolean) {
        mutableUi.update { it.copy(includePicture = include) }
    }

    fun includeRun(include: Boolean) {
        mutableUi.update { it.copy(includeRun = include && it.runOffer != null) }
    }

    fun markUp() {
        mutableUi.update { if (it.picture == null) it else it.copy(marking = Marks(it.strokes)) }
    }

    fun draw(stroke: Stroke) {
        mutableUi.update { ui -> ui.copy(marking = ui.marking?.draw(stroke)) }
    }

    fun undo() {
        mutableUi.update { ui -> ui.copy(marking = ui.marking?.undo()) }
    }

    fun clear() {
        mutableUi.update { ui -> ui.copy(marking = ui.marking?.clear()) }
    }

    /** Back or Cancel in the markup view: the marks as before it opened. */
    fun cancelMarks() {
        mutableUi.update { it.copy(marking = null) }
    }

    fun doneMarks() {
        mutableUi.update { ui -> ui.copy(strokes = ui.marking?.strokes ?: ui.strokes, marking = null) }
    }

    /** Cancel, or the sheet dismissed: the report is dropped. */
    fun cancel() {
        if (!mutableUi.value.open || mutableUi.value.sending) return
        trail.record(TrailEvent.Feedback("cancelled"))
        draft?.capture?.cancel()
        draft = null
        mutableUi.value = FeedbackUi(justSaved = mutableUi.value.justSaved)
    }

    fun send() {
        val d = draft ?: return
        val ui = mutableUi.value
        if (!ui.canSend) return
        mutableUi.update { it.copy(sending = true, line = null) }
        viewModelScope.launch {
            d.capture?.join()
            val picture = d.picture?.takeIf { ui.includePicture }
            // A saved run's points are read only now that a report goes with it
            val run = if (ui.includeRun) d.liveRun ?: d.savedRun?.let { savedRun(it) } else null
            // The run was asked for and its file cannot be read: the report goes without it and says so
            val runLeftOut = ui.includeRun && run == null && d.savedRun != null
            val report =
                withContext(Dispatchers.Default) {
                    val marked = picture?.takeIf { ui.strokes.isNotEmpty() }?.let { markPng(it.png, ui.strokes) }
                    val base64 = Base64.getEncoder()
                    fitFeedback(
                        FeedbackUpload(
                            id = d.id,
                            createdAtMs = d.createdAtMs,
                            kind = ui.kind,
                            text = ui.text.trim(),
                            diagnostics = d.diagnostics.copy(mapInPicture = picture?.mapIncluded),
                            trail = d.trail,
                            screenPng = picture?.png?.let(base64::encodeToString),
                            markedPng = marked?.let(base64::encodeToString),
                            run = run,
                            dropped = if (runLeftOut) listOf("run") else emptyList(),
                        ),
                    )
                }
            val added =
                withContext(Dispatchers.IO) {
                    try {
                        queue.add(report)
                    } catch (_: IOException) {
                        null
                    }
                }
            // The sheet may be gone meanwhile (the mode switched off): its state is only this draft's to change
            val current = draft === d
            when (added) {
                true -> {
                    trail.record(TrailEvent.Feedback("sent"))
                    if (current) {
                        draft = null
                        mutableUi.value = FeedbackUi(justSaved = true)
                    } else {
                        mutableUi.update { it.copy(justSaved = true) }
                    }
                    requestSync()
                    savedJob?.cancel()
                    savedJob =
                        viewModelScope.launch {
                            delay(SAVED_MS)
                            mutableUi.update { it.copy(justSaved = false) }
                        }
                }

                false -> {
                    if (current) mutableUi.update { it.copy(sending = false, line = FeedbackLine.QueueFull) }
                }

                null -> {
                    if (current) mutableUi.update { it.copy(sending = false, line = FeedbackLine.Failed) }
                }
            }
        }
    }

    /** The run being recorded (or paused) as it is now; null when there is none with a point. */
    private fun liveRun(): FeedbackRun? {
        val live = recording.value as? RecordingState.Recording
        if (live == null || live.points.isEmpty()) return null
        return FeedbackRun(
            source = if (live.paused) "paused" else "recording",
            runId = live.id,
            startedAtMs = live.startedAtMs,
            points = live.points,
            segmentStarts = live.segmentStarts,
        )
    }

    /** The saved run of [meta] for a report, read from its file now (see [savedFeedbackRun]). */
    private suspend fun savedRun(meta: RunMeta): FeedbackRun? =
        withContext(Dispatchers.IO) { savedFeedbackRun(meta, loadRun) }

    private suspend fun decode(png: ByteArray): ImageBitmap? =
        withContext(Dispatchers.Default) {
            try {
                BitmapFactory.decodeByteArray(png, 0, png.size)?.asImageBitmap()
            } catch (_: OutOfMemoryError) {
                null
            }
        }

    companion object {
        fun factory(graph: AppGraph): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    FeedbackViewModel(
                        graph.feedbackSettings,
                        graph.feedbackTrail,
                        graph.feedbackQueue,
                        graph.recorder.state,
                        graph.runStore.runs,
                        graph.runStore::load,
                        graph.sync::requestSync,
                        graph.clock,
                    )
                }
            }
    }
}
