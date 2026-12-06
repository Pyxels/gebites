package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.RunLog
import de.gebites.core.RunLogHeader
import de.gebites.core.TrackPoint
import de.gebites.core.geo.Geo
import de.gebites.core.haversineM
import de.gebites.core.loop.Loop
import de.gebites.core.loop.LoopTracker
import de.gebites.core.pathLengthM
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
        /** How many loops closed so far (pending: they claim once the saved run is synced). */
        val loopCount: Int = 0,
        /** The union of the loops so far, drawn as one pending area. */
        val loopUnion: MultiPolygon = Geo.EMPTY,
        /** The area of [loopUnion]. */
        val loopAreaM2: Double = 0.0,
    ) : RecordingState
}

/** How [RunRecorder.stop] went. */
sealed interface StopResult {
    data class Saved(
        val run: RecordedRun,
        /** The run's loops, equal to the final detection on the saved points (the server runs that on upload). */
        val loops: List<Loop>,
        /** The run's claim: the union of [loops] (empty without one). */
        val claim: MultiPolygon,
        /** The area of [claim]. */
        val claimM2: Double,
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
 * The one run recording of the app. Every fix is appended to a log in [dir] and flushed, so the points survive the
 * process dying; [restore] brings such a run back as recording. Thread-safe: fixes arrive on the service's thread.
 */
class RunRecorder(
    dir: File,
    private val store: RunStore,
    private val clock: () -> Long = System::currentTimeMillis,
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
    private val points = ArrayList<TrackPoint>()

    /** Live loop detection, fed exactly the stored points, so it equals the final detection on save. */
    private var tracker = LoopTracker()

    /** Monotonic time of the last accepted fix; not stored, so null after a restore (the next fix is accepted). */
    private var lastElapsedNs: Long? = null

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
        val recovered =
            try {
                log.useLines { RunLog.parse(it) }
            } catch (_: IOException) {
                null
            }
        if (recovered == null) {
            log.delete()
            return
        }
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
        points += recovered.points
        tracker = LoopTracker().also { t -> points.forEach { t.add(it) } }
        mutableState.value =
            RecordingState.Recording(
                id = recovered.header.id,
                startedAtMs = recovered.header.startedAtMs,
                points = points.toList(),
                distanceM = pathLengthM(points),
                loopCount = tracker.loops.size,
                loopUnion = tracker.union,
                loopAreaM2 = tracker.unionAreaM2,
            )
    }

    /**
     * The end time of a run being stopped: now, except for a run resumed after process death whose last fix lies more
     * than [RESUMED_GAP_MS] back (stopped long after the process died): then its last fix, so the stored duration is
     * the run's, not the time the phone lay around. Never before [startedAtMs].
     */
    private fun endOf(startedAtMs: Long): Long {
        val now = clock()
        if (!resumed) return now
        val lastFix = points.maxOf { it.tMs }
        return if (lastFix < now - RESUMED_GAP_MS) maxOf(startedAtMs, lastFix) else now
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
            } catch (_: IOException) {
                log.delete()
                return false
            }
            points.clear()
            lastElapsedNs = null
            resumed = false
            tracker = LoopTracker()
            mutableState.value = RecordingState.Recording(header.id, header.startedAtMs, emptyList(), 0.0)
            true
        }

    /**
     * A GPS fix, with [elapsedNs] from a monotonic clock (`Location.elapsedRealtimeNanos`) for ordering: the fix's
     * own [TrackPoint.tMs] can jump (a future-dated GNSS time would otherwise block every later fix). Recorded while
     * recording, unless it is not newer than the last accepted fix; the points are exactly the accepted fixes, in
     * order.
     */
    fun onFix(
        p: TrackPoint,
        elapsedNs: Long,
    ): Unit =
        synchronized(lock) {
            val current = mutableState.value as? RecordingState.Recording ?: return
            // The run is being saved: a fix now would be in neither the saved run nor the (deleted) log
            if (stopping) return
            val lastNs = lastElapsedNs
            if (lastNs != null && elapsedNs <= lastNs) return
            lastElapsedNs = elapsedNs
            val last = points.lastOrNull()
            append(RunLog.point(p))
            points += p
            val added = if (last == null) 0.0 else haversineM(last, p)
            val closed = tracker.add(p)
            mutableState.value =
                current.copy(
                    points = points.toList(),
                    distanceM = current.distanceM + added,
                    loopCount = tracker.loops.size,
                    loopUnion = if (closed == null) current.loopUnion else tracker.union,
                    loopAreaM2 = tracker.unionAreaM2,
                )
        }

    fun setGpsOff(off: Boolean): Unit =
        synchronized(lock) {
            val current = mutableState.value as? RecordingState.Recording ?: return
            if (current.gpsOff != off) mutableState.value = current.copy(gpsOff = off)
        }

    /**
     * Ends the run: saved with 2 or more points, else dropped. Blocking (writes the run file). The log goes last, so a
     * crash before the save brings the run back; the land is claimed later, when the sync uploads the run.
     */
    fun stop(): StopResult =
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
                    val run =
                        RecordedRun(
                            id = current.id,
                            startedAtMs = current.startedAtMs,
                            endedAtMs = endOf(current.startedAtMs),
                            distanceM = current.distanceM,
                            points = points.toList(),
                        )
                    StopResult.Saved(run, tracker.loops.toList(), tracker.union, tracker.unionAreaM2)
                }
            try {
                store.save(snapshot.run)
            } catch (_: IOException) {
                return failed()
            } catch (_: RuntimeException) {
                // Serialisation trouble must not lose the run either
                return failed()
            }
            synchronized(lock) { finish() }
            snapshot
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

    /** Appends a line to the log and flushes it, so a crash keeps it. */
    private fun append(line: String) {
        try {
            val out = writer ?: FileOutputStream(log, true).bufferedWriter().also { writer = it }
            out.write(line)
            out.write("\n")
            out.flush()
        } catch (_: IOException) {
            // A full or failing disk: the run goes on in memory and is still saved on stop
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
