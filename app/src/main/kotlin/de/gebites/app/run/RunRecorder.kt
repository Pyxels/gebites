package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.RunLog
import de.gebites.core.RunLogHeader
import de.gebites.core.TrackPoint
import de.gebites.core.haversineM
import de.gebites.core.pathLengthM
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    ) : RecordingState
}

/** How [RunRecorder.stop] went. */
sealed interface StopResult {
    data class Saved(
        val run: RecordedRun,
    ) : StopResult

    /** Fewer than 2 points: nothing worth saving, the run is dropped. */
    data object Discarded : StopResult

    /** The run could not be written; it keeps recording and its log stays, so nothing is lost. */
    data object Failed : StopResult
}

/** The log of the run in progress. */
private const val LOG_NAME = "current-run.ndjson"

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
    private val mutableState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = mutableState.asStateFlow()

    private var writer: Writer? = null
    private val points = ArrayList<TrackPoint>()

    /** Monotonic time of the last accepted fix; not stored, so null after a restore (the next fix is accepted). */
    private var lastElapsedNs: Long? = null

    /** Brings back a run left in the log by an earlier process; call once at app start. */
    fun restore(): Unit =
        synchronized(lock) {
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
            // A line cut off by the process dying would glue onto the next appended fix: cut the file back to its
            // last complete line
            try {
                truncateToLastLine()
            } catch (_: IOException) {
                // Appending then starts after the fragment; only that one fix line would be lost
            }
            points.clear()
            lastElapsedNs = null
            points += recovered.points
            mutableState.value =
                RecordingState.Recording(
                    id = recovered.header.id,
                    startedAtMs = recovered.header.startedAtMs,
                    points = points.toList(),
                    distanceM = pathLengthM(points),
                )
        }

    /** Starts a new run; false when one is recording already or the log cannot be written. */
    fun start(): Boolean =
        synchronized(lock) {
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
            val lastNs = lastElapsedNs
            if (lastNs != null && elapsedNs <= lastNs) return
            lastElapsedNs = elapsedNs
            val last = points.lastOrNull()
            append(RunLog.point(p))
            points += p
            val added = if (last == null) 0.0 else haversineM(last, p)
            mutableState.value = current.copy(points = points.toList(), distanceM = current.distanceM + added)
        }

    fun setGpsOff(off: Boolean): Unit =
        synchronized(lock) {
            val current = mutableState.value as? RecordingState.Recording ?: return
            if (current.gpsOff != off) mutableState.value = current.copy(gpsOff = off)
        }

    /** Ends the run: saved with 2 or more points, else dropped. Blocking (writes the run file). */
    fun stop(): StopResult =
        synchronized(lock) {
            val current = mutableState.value as? RecordingState.Recording ?: return StopResult.Discarded
            closeWriter()
            val result =
                if (points.size >= 2) {
                    val run =
                        RecordedRun(
                            id = current.id,
                            startedAtMs = current.startedAtMs,
                            endedAtMs = clock(),
                            distanceM = current.distanceM,
                            points = points.toList(),
                        )
                    try {
                        store.save(run)
                    } catch (_: IOException) {
                        // Still recording; the next fix reopens the log
                        return StopResult.Failed
                    }
                    StopResult.Saved(run)
                } else {
                    StopResult.Discarded
                }
            log.delete()
            points.clear()
            mutableState.value = RecordingState.Idle
            result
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
