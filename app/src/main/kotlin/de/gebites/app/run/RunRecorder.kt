package de.gebites.app.run

import de.gebites.app.logWarn
import de.gebites.core.Pause
import de.gebites.core.RecordedRun
import de.gebites.core.RunLog
import de.gebites.core.RunLogHeader
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.haversineM
import de.gebites.core.loop.ClaimTrim
import de.gebites.core.loop.Loop
import de.gebites.core.loop.LoopCount
import de.gebites.core.loop.LoopTracker
import de.gebites.core.pathLengthM
import de.gebites.core.recordedPausedMs
import de.gebites.core.track.RunTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.locationtech.jts.geom.MultiPolygon
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.io.Writer
import java.util.UUID

/** Whether a run is being recorded, and what it holds so far. */
sealed interface RecordingState {
    data object Idle : RecordingState

    data class Recording(
        val id: String,
        val startedAtMs: Long,
        /** A snapshot of the fixes so far. */
        val points: List<TrackPoint>,
        val distanceM: Double,
        /** The GPS provider is off or missing, so no fixes come in. */
        val gpsOff: Boolean = false,
        /** How many loops closed so far, small ones too (pending: they claim once the saved run is synced). */
        val loopCount: Int = 0,
        /** How many of them the Run screen counts ([LoopCount]). */
        val shownLoops: Int = 0,
        /** The union of the loops so far, drawn as one pending area; what is too thin to claim goes on Stop. */
        val loopUnion: MultiPolygon = Geo.EMPTY,
        /** The area of [loopUnion]. */
        val loopAreaM2: Double = 0.0,
        /** Since when the run is paused (fixes are ignored), null while running. */
        val pausedAtMs: Long? = null,
        /** The time of the pauses that ended. */
        val pausedMs: Long = 0,
        /** Indices into [points] where the run resumed after a pause. */
        val segmentStarts: List<Int> = emptyList(),
        /** The run holds [ApiLimits.MAX_POINTS] points: later fixes are ignored. */
        val full: Boolean = false,
        /** False once the run has [ApiLimits.MAX_SEGMENTS] pauses (the server refuses more): Pause is gone. */
        val canPause: Boolean = true,
        /**
         * When the last fix came in (kept or not, also while paused), on the monotonic clock of
         * `SystemClock.elapsedRealtime`; never moves backwards; null before the first one of this process. The Run
         * screen and the notification tell from it that the GPS is lost ([de.gebites.app.ui.gpsLostForMs]).
         */
        val lastFixAtMs: Long? = null,
        /**
         * The last write to the run log failed (a full or failing disk): the run goes on in memory and is saved on
         * Stop, but the process dying now would lose the fixes since. Cleared by the next write that works.
         */
        val logFailing: Boolean = false,
        /** The live loop detection failed (geometry it cannot handle): the run records on, without loops shown. */
        val loopPreviewOff: Boolean = false,
    ) : RecordingState {
        val paused: Boolean get() = pausedAtMs != null

        /**
         * Up to when the run is recorded, by the wall clock: the time of its newest point, its start before the first
         * one (and never before the start).
         */
        val recordedUntilMs: Long get() = maxOf(startedAtMs, points.maxOfOrNull { it.tMs } ?: startedAtMs)

        /** Time spent running at [nowMs]: the elapsed time without the pauses. */
        fun movingMs(nowMs: Long): Long = ((pausedAtMs ?: nowMs) - startedAtMs - pausedMs).coerceAtLeast(0)
    }
}

/** How [RunRecorder.stop] went. */
sealed interface StopResult {
    data class Saved(
        val run: RecordedRun,
        /** The run's loops, equal to the final detection on the saved points (the server runs that on upload). */
        val loops: List<Loop>,
        /** The run's claim: the union of [loops] without its thin parts ([ClaimTrim]); empty when nothing is left. */
        val claim: MultiPolygon,
        /** The area of [claim]. */
        val claimM2: Double,
        /**
         * The live loop detection had failed ([RecordingState.Recording.loopPreviewOff]): [loops] and [claim] are empty
         * and unknown, not "no loop"; the server detects them on upload.
         */
        val loopsUnknown: Boolean = false,
    ) : StopResult

    /** Fewer than 2 points: nothing worth saving, the run is dropped. */
    data object Discarded : StopResult

    /** The run could not be written; it keeps recording and its log stays, so nothing is lost. */
    data object Failed : StopResult
}

/** The log of the run in progress. */
private const val LOG_NAME = "current-run.ndjson"

/** A resumed run whose last fix is this far back ends at that fix, not at the Stop tap. */
private const val RESUMED_GAP_MS = 60 * 60 * 1000L

/**
 * A run found recording without its location service (the process died) that is recorded up to longer ago than this
 * is stale: the app asks before it records on ([RecordingNotices.interruptedRunStale]). Longer than the "Run
 * interrupted" notification takes to arrive (its job runs every 15 minutes, give or take 5, see
 * [de.gebites.app.sync.RunWatchJob]): a runner who taps it mid-run and pockets the phone records on unasked, instead
 * of leaving a question open while the rest of the run goes unrecorded.
 */
const val STALE_RUN_MS = 30 * 60 * 1000L

private const val NS_PER_MS = 1_000_000L

private const val TAG = "RunRecorder"

/**
 * The one run recording of the app. Every fix is appended to a log in [dir] and flushed, so the points survive the
 * process dying; [restore] brings such a run back as recording. Thread-safe: fixes arrive on the service's thread.
 */
class RunRecorder(
    dir: File,
    private val store: RunStore,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The live loop detection of each run; tests put in one that fails. */
    private val newTracker: () -> LoopTracker = ::LoopTracker,
) {
    private val log = File(dir, LOG_NAME)
    private val lock = Any()

    /** Serialises [stop], which writes files without holding [lock] (the UI thread takes [lock] too). */
    private val stopLock = Any()

    /** Set while [stop] saves the run: fixes are ignored. Guarded by [lock]. */
    private var stopping = false

    /** Whether the current run was brought back from an earlier process's log. Guarded by [lock]. */
    private var resumed = false

    /** Whether [restore] has run. Guarded by [lock]. */
    private var restored = false
    private val mutableRestored = MutableStateFlow(false)

    /** True once [restore] has run (it runs off the main thread at app start); the state is final for it then. */
    val isRestored: StateFlow<Boolean> = mutableRestored.asStateFlow()
    private val mutableState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = mutableState.asStateFlow()

    private var writer: Writer? = null

    /** The kept points: only these are logged and stored. */
    private val points = ArrayList<TrackPoint>()

    /**
     * Filter and live loop detection with pauses; the stored points pass its filter unchanged (it is idempotent), so
     * the final detection on save (and on the server) gives the same loops.
     */
    private var track = newTrack()

    /** The live loop detection; null once it failed (see [newTrack]). */
    private val tracker: LoopTracker? get() = track.tracker

    /** The last log write failed; see [RecordingState.Recording.logFailing]. Guarded by [lock]. */
    private var logFailing = false

    /** The pauses that ended, for the paused time up to the run's end. Guarded by [lock]. */
    private val pauses = ArrayList<Pause>()

    /** How many points came before the pause that runs ([Pause.afterPoints]). Guarded by [lock]. */
    private var pausedAfterPoints = 0

    /** Monotonic time of the last accepted fix; not stored, so null after a restore (the next fix is accepted). */
    private var lastElapsedNs: Long? = null

    /**
     * A track whose loop detection, should it throw (geometry JTS cannot handle), is dropped instead of crashing the
     * app (and again at the next start, replaying the same log): the run records on without the loop preview.
     */
    private fun newTrack(): RunTrack =
        RunTrack(newTracker()) { e -> logWarn(TAG, "Loop preview failed; the run records on without it", e) }

    /** Publishes [s] with the log and preview flags as they stand. Under [lock]. */
    private fun publish(s: RecordingState.Recording) {
        mutableState.value = s.copy(logFailing = logFailing, loopPreviewOff = tracker == null)
    }

    /**
     * Brings back a run left in the log by an earlier process. Call once at app start, off the main thread: it
     * replays the loops. [start] runs it first if it has not run yet.
     */
    fun restore(): Unit =
        synchronized(lock) {
            if (restored) return
            try {
                restoreLocked()
            } finally {
                restored = true
                mutableRestored.value = true
            }
        }

    private fun restoreLocked() {
        if (mutableState.value != RecordingState.Idle || !log.isFile) return
        var recovered: RunLog.Recovered? = null
        try {
            recovered =
                try {
                    log.useLines { RunLog.parse(it) }
                } catch (e: IOException) {
                    logWarn(TAG, "Run log unreadable; set aside", e)
                    setLogAside()
                    return
                }
            if (recovered == null) {
                // Not even a header: nothing to bring back, kept for a look all the same
                setLogAside()
                return
            }
            replayLog(recovered)
        } catch (e: RuntimeException) {
            // Whatever it is, it would fail at every start: the points are saved as a run (its loops unknown, the
            // server finds them), the log goes aside (kept for a look) and the app starts
            logWarn(TAG, "Run log could not be restored; saved as it is and set aside", e)
            closeWriter()
            points.clear()
            // No new detection here: making it may be what failed; [start] makes one
            track = RunTrack(tracker = null)
            mutableState.value = RecordingState.Idle
            recovered?.let(::saveAsIs)
            setLogAside()
        }
    }

    /**
     * The run of a log that cannot be restored, saved with its points as logged (2 or more) and ended at its last fix,
     * unless it is saved already. No loop detection: that may be what failed.
     */
    private fun saveAsIs(r: RunLog.Recovered) {
        if (r.points.size < 2 || store.has(r.header.id)) return
        try {
            val end = maxOf(r.header.startedAtMs, r.points.maxOf { it.tMs })
            val pauses = r.pauses + listOfNotNull(r.pausedAtMs?.let { Pause(it, end, r.pausedAfterPoints) })
            val run =
                RecordedRun(
                    id = r.header.id,
                    startedAtMs = r.header.startedAtMs,
                    endedAtMs = end,
                    distanceM = pathLengthM(r.points, r.segmentStarts),
                    points = r.points,
                    version = RecordedRun.VERSION,
                    segmentStarts = r.segmentStarts,
                    pausedMs = recordedPausedMs(r.points, r.segmentStarts, pauses, r.header.startedAtMs, end),
                )
            store.save(run)
        } catch (e: IOException) {
            logWarn(TAG, "Run of a broken log could not be saved", e)
        } catch (e: RuntimeException) {
            logWarn(TAG, "Run of a broken log could not be saved", e)
        }
    }

    /**
     * Moves the log aside (`current-run.ndjson.corrupt-<time>`). Never deleted: when the rename fails, a copy keeps it
     * should the next run's log overwrite it.
     */
    private fun setLogAside() {
        closeWriter()
        val aside = File(log.parentFile, "$LOG_NAME.corrupt-${clock()}")
        if (log.renameTo(aside)) return
        try {
            log.copyTo(aside)
        } catch (e: IOException) {
            logWarn(TAG, "Run log could not be set aside", e)
        }
    }

    private fun replayLog(recovered: RunLog.Recovered) {
        // The process died after the run was saved, before the log went: the run is done. Resuming would record
        // points that the saved (and maybe uploaded) run never gets
        if (store.has(recovered.header.id)) {
            log.delete()
            return
        }
        // A line cut off by the process dying would glue onto the next appended fix: cut the file back to its
        // last complete line
        try {
            truncateToLastLine()
        } catch (_: IOException) {
            // Appending then starts after the fragment; only that one fix line would be lost
        }
        points.clear()
        lastElapsedNs = null
        resumed = true
        // Logs from before the filter hold raw fixes: the replay keeps what the filter keeps, as the final detection
        // will (for newer logs that is every point)
        track = newTrack()
        track.replay(recovered.points, recovered.segmentStarts) { p, added -> if (added.kept) points += p }
        if (recovered.breakPending) track.breakSegment()
        pauses.clear()
        pauses += recovered.pauses
        pausedAfterPoints = recovered.pausedAfterPoints
        val starts = track.segmentStarts.toList()
        publish(
            RecordingState.Recording(
                id = recovered.header.id,
                startedAtMs = recovered.header.startedAtMs,
                points = points.toList(),
                distanceM = pathLengthM(points, starts),
                loopCount = tracker?.loops?.size ?: 0,
                shownLoops = LoopCount.of(tracker?.loops.orEmpty()),
                loopUnion = tracker?.union ?: Geo.EMPTY,
                loopAreaM2 = tracker?.unionAreaM2 ?: 0.0,
                pausedAtMs = recovered.pausedAtMs,
                pausedMs = recovered.pausedMs,
                segmentStarts = starts,
                full = points.size >= ApiLimits.MAX_POINTS,
                canPause = canPause(),
            ),
        )
    }

    /**
     * Whether another pause stays within [ApiLimits.MAX_SEGMENTS] segment starts. A pause right after a resume with no
     * point since adds none (it joins the pending break). Under [lock].
     */
    private fun canPause(): Boolean = track.breakPending || track.segmentStarts.size < ApiLimits.MAX_SEGMENTS

    /**
     * The end time of a run being stopped: now, except for a run resumed after process death whose last fix lies more
     * than [RESUMED_GAP_MS] back (stopped long after the process died): then its last fix, so the stored duration is
     * the run's, not the time the phone lay around. With [atLastFix] (the player finished an interrupted run instead
     * of recording on) its last fix whatever its age. Never before [startedAtMs].
     */
    private fun endOf(
        startedAtMs: Long,
        atLastFix: Boolean,
    ): Long {
        val now = clock()
        if (!resumed && !atLastFix) return now
        val lastFix = points.maxOf { it.tMs }
        return if (atLastFix || lastFix < now - RESUMED_GAP_MS) maxOf(startedAtMs, lastFix) else now
    }

    /** Starts a new run; false when one is recording already or the log cannot be written. */
    fun start(): Boolean =
        synchronized(lock) {
            // A run left by an earlier process comes first; its log must not be overwritten
            if (!restored) restore()
            if (mutableState.value != RecordingState.Idle) return false
            val header = RunLogHeader(UUID.randomUUID().toString(), clock())
            try {
                log.parentFile?.mkdirs()
                val out = FileOutputStream(log, false).bufferedWriter()
                try {
                    out.write(RunLog.header(header))
                    out.write("\n")
                    out.flush()
                } catch (e: IOException) {
                    out.close()
                    throw e
                }
                writer = out
            } catch (e: IOException) {
                logWarn(TAG, "Run log could not be started", e)
                log.delete()
                return false
            }
            points.clear()
            lastElapsedNs = null
            resumed = false
            logFailing = false
            pauses.clear()
            track = newTrack()
            publish(RecordingState.Recording(header.id, header.startedAtMs, emptyList(), 0.0))
            true
        }

    /**
     * Pauses the run: fixes are ignored until [resume] (GPS and the service keep running, so the position stays live).
     * False when not recording or paused already.
     */
    fun pause(): Boolean =
        synchronized(lock) {
            val current = mutableState.value as? RecordingState.Recording ?: return false
            if (current.paused || stopping || !canPause()) return false
            val now = clock()
            append(RunLog.paused(now))
            pausedAfterPoints = points.size
            publish(current.copy(pausedAtMs = now))
            true
        }

    /**
     * Resumes a paused run: the next kept fix starts a new segment, so no loop closes across the pause and the
     * distance does not count the way between. False when not paused.
     */
    fun resume(): Boolean =
        synchronized(lock) {
            val current = mutableState.value as? RecordingState.Recording ?: return false
            val pausedAt = current.pausedAtMs ?: return false
            if (stopping) return false
            val now = clock()
            append(RunLog.resumed(now))
            track.breakSegment()
            val pause = Pause(pausedAt, now, pausedAfterPoints)
            pauses += pause
            publish(
                current.copy(pausedAtMs = null, pausedMs = current.pausedMs + pause.lengthMs, canPause = canPause()),
            )
            true
        }

    /**
     * A GPS fix, with [elapsedNs] from a monotonic clock (`Location.elapsedRealtimeNanos`) for ordering: the fix's
     * own [TrackPoint.tMs] can jump (a future-dated GNSS time would otherwise block every later fix). Recorded while
     * recording and not paused, unless it is not newer than the last accepted fix or the track filter drops it; the
     * points are exactly the kept fixes, in order. At [ApiLimits.MAX_POINTS] points further fixes are ignored (the
     * server would refuse a longer run).
     */
    fun onFix(
        p: TrackPoint,
        elapsedNs: Long,
    ): Unit =
        synchronized(lock) {
            val recording = mutableState.value as? RecordingState.Recording ?: return
            // The run is being saved: a fix now would be in neither the saved run nor the (deleted) log
            if (stopping) return
            // A fix came, whether it is kept or not and also while paused: the GPS is there, so a resume does not
            // read as "GPS lost". Never backwards (a late fix from before)
            val fixAtMs = elapsedNs / NS_PER_MS
            val current = recording.copy(lastFixAtMs = maxOf(fixAtMs, recording.lastFixAtMs ?: fixAtMs))
            if (recording.paused) {
                if (current != recording) mutableState.value = current
                return
            }
            if (points.size >= ApiLimits.MAX_POINTS) {
                mutableState.value = current.copy(full = true)
                return
            }
            val lastNs = lastElapsedNs
            if (lastNs != null && elapsedNs <= lastNs) {
                mutableState.value = current
                return
            }
            lastElapsedNs = elapsedNs
            val added = track.add(p)
            if (!added.kept) {
                mutableState.value = current
                return
            }
            val last = points.lastOrNull()
            append(RunLog.point(p))
            val segmentStart = track.segmentStarts.lastOrNull() == points.size
            points += p
            // The way between a pause and the resume is not run
            val step = if (last == null || segmentStart) 0.0 else haversineM(last, p)
            val loops = tracker
            publish(
                current.copy(
                    points = points.toList(),
                    distanceM = current.distanceM + step,
                    loopCount = loops?.loops?.size ?: 0,
                    shownLoops = if (added.loop == null) current.shownLoops else LoopCount.of(loops?.loops.orEmpty()),
                    loopUnion =
                        when {
                            loops == null -> Geo.EMPTY
                            added.loop == null -> current.loopUnion
                            else -> loops.union
                        },
                    loopAreaM2 = loops?.unionAreaM2 ?: 0.0,
                    segmentStarts = if (segmentStart) track.segmentStarts.toList() else current.segmentStarts,
                    full = points.size >= ApiLimits.MAX_POINTS,
                    canPause = canPause(),
                ),
            )
        }

    fun setGpsOff(off: Boolean): Unit =
        synchronized(lock) {
            val current = mutableState.value as? RecordingState.Recording ?: return
            if (current.gpsOff != off) mutableState.value = current.copy(gpsOff = off)
        }

    /**
     * Ends the run: saved with 2 or more points, else dropped. Blocking (writes the run file). The log goes last, so a
     * crash before the save brings the run back; the land is claimed later, when the sync uploads the run. The run
     * ends now, or at its last fix: see [endOf] for when, and [atLastFix] asks for it.
     */
    fun stop(atLastFix: Boolean = false): StopResult =
        synchronized(stopLock) {
            // Under the lock only the snapshot; the files (with final detection) are written outside it
            val snapshot =
                synchronized(lock) {
                    val current = mutableState.value as? RecordingState.Recording ?: return StopResult.Discarded
                    closeWriter()
                    if (points.size < 2) {
                        finish()
                        return StopResult.Discarded
                    }
                    stopping = true
                    val endedAtMs = endOf(current.startedAtMs, atLastFix)
                    // Paused time up to the end only: a run resumed after process death may end at its last fix,
                    // before later pauses. Stopped while paused: that pause lasts up to the end
                    val running = current.pausedAtMs?.let { Pause(it, endedAtMs, pausedAfterPoints) }
                    val allPauses = pauses + listOfNotNull(running)
                    val segmentStarts = track.segmentStarts.toList()
                    val run =
                        RecordedRun(
                            id = current.id,
                            startedAtMs = current.startedAtMs,
                            endedAtMs = endedAtMs,
                            distanceM = current.distanceM,
                            points = points.toList(),
                            version = RecordedRun.VERSION,
                            segmentStarts = segmentStarts,
                            pausedMs =
                                recordedPausedMs(points, segmentStarts, allPauses, current.startedAtMs, endedAtMs),
                        )
                    val loops = tracker
                    if (loops == null) {
                        StopResult.Saved(run, emptyList(), Geo.EMPTY, 0.0, loopsUnknown = true)
                    } else {
                        StopResult.Saved(run, loops.loops.toList(), loops.union, loops.unionAreaM2)
                    }
                }
            try {
                store.save(snapshot.run)
            } catch (e: IOException) {
                logWarn(TAG, "Run could not be saved", e)
                return failed()
            } catch (e: RuntimeException) {
                // Serialisation trouble must not lose the run either
                logWarn(TAG, "Run could not be saved", e)
                return failed()
            }
            synchronized(lock) { finish() }
            // The live union still has the thin parts (cutting them at every loop is too dear); the claim has not
            val claim = ClaimTrim.of(snapshot.claim)
            if (claim === snapshot.claim) snapshot else snapshot.copy(claim = claim, claimM2 = Areas.m2(claim))
        }

    /** Still recording; the next fix reopens the log. */
    private fun failed(): StopResult {
        synchronized(lock) { stopping = false }
        return StopResult.Failed
    }

    /** The log goes, the run is over. Under [lock]. */
    private fun finish() {
        log.delete()
        points.clear()
        stopping = false
        mutableState.value = RecordingState.Idle
    }

    /**
     * Appends a line to the log and flushes it, so a crash keeps it. A full or failing disk: the run goes on in memory
     * and is still saved on Stop; [logFailing] says so (logged once per streak) until a write works again. Under
     * [lock]; the caller publishes the state.
     */
    private fun append(line: String) {
        try {
            val out = writer ?: FileOutputStream(log, true).bufferedWriter().also { writer = it }
            out.write(line)
            out.write("\n")
            out.flush()
            logFailing = false
        } catch (e: IOException) {
            if (!logFailing) logWarn(TAG, "Run log write failed; the run goes on in memory", e)
            logFailing = true
            // A broken stream stays broken: the next line opens the file again
            closeWriter()
        }
    }

    private fun truncateToLastLine() {
        RandomAccessFile(log, "rw").use { file ->
            var end = file.length()
            while (end > 0) {
                file.seek(end - 1)
                if (file.read() == '\n'.code) break
                end--
            }
            if (end < file.length()) file.setLength(end)
        }
    }

    private fun closeWriter() {
        try {
            writer?.close()
        } catch (_: IOException) {
            // Deleted or reopened next anyway
        }
        writer = null
    }
}
