package de.gebites.app.sync

import de.gebites.app.logWarn
import de.gebites.app.run.RunMeta
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.core.RecordedRun
import de.gebites.core.api.RunTrackDto
import de.gebites.core.score.Season
import java.io.IOException

/**
 * Lets the phone give up the points of its old runs that the server holds ([RunStore.dropPoints]): every run is about
 * 48 KB of points, kept for good, while the server keeps the same track and hands it to anyone who asks. The run
 * keeps its facts and its line; its route is fetched from the server when it is shown.
 *
 * A run gives up its points only when all of this holds ([mayDrop], then a fetch):
 * - the server took it: its upload result is here, not deleted, and it is neither refused nor waiting after a failed
 *   upload, nor deleted on this phone (a tombstone, confirmed or not);
 * - it ended, and the server took it, more than [KEEP_MS] ago, and its season is final. Every window in which the
 *   phone still works with the points has passed by then: closing the loop by hand (7 days from the sync, rule 21),
 *   deleting (the same window, rule 15), disputes and joins (about 48 hours from the sync, rules 13 and 14), the
 *   claim preview (only before the upload), all of them over once the season is final (up to about 33 days after
 *   the sync). A run whose result does not say when the server took it (an older server) keeps its points;
 * - the server serves tracks ([serverServes]), and the track it gives for the run is the run as this phone holds it:
 *   the same id and player, times, points and segment starts. Never the only copy.
 *
 * One [pass] after each sync that got through, never while a run records ([recording]), with at most [perPass]
 * fetches, so a sync never downloads many tracks. A fetch that fails or differs keeps the points; that run is asked
 * again only [RETRY_MS] later, not at every sync. Blocking; called by [SyncEngine] under its mutex, so it never runs
 * beside an upload or a delete.
 */
class OldRunPoints(
    private val runStore: RunStore,
    private val tombstones: Tombstones,
    private val clock: () -> Long,
    private val recording: () -> Boolean,
    private val serverServes: (SyncData) -> Boolean,
    private val perPass: Int = PER_PASS,
) {
    /** When a run last failed the check, by id; in memory, so a restart asks again. */
    private val failedAtMs = HashMap<String, Long>()

    /**
     * One pass over the runs with [data] as the sync left it, for my player [meId]; [fetch] asks the server for a
     * run's track (null: no answer). Returns the ids of the runs that gave up their points. Never throws for a run:
     * what fails is logged and kept for a later pass.
     */
    fun pass(
        data: SyncData,
        meId: String,
        fetch: (String) -> RunTrackDto?,
    ): List<String> {
        if (recording() || !serverServes(data)) return emptyList()
        val now = clock()
        val candidates =
            runStore.runs.value
                .filter { mayDrop(it, data, now) && !waiting(it.id, now) && runStore.hasPoints(it.id) }
                .sortedBy { it.endedAtMs }
        val dropped = ArrayList<String>()
        var fetches = 0
        for (meta in candidates) {
            if (fetches >= perPass || recording()) break
            if (tombstones.isDeleted(meta.id)) continue
            val run = runStore.load(meta.id) ?: continue
            fetches++
            val track = fetch(meta.id)
            if (track == null || !sameRun(run, track, meId)) {
                logWarn(TAG, "Run ${run.id}: the server's track ${if (track == null) "not fetched" else "differs"}")
                failedAtMs[run.id] = now
                continue
            }
            try {
                runStore.dropPoints(run)
                failedAtMs -= run.id
                dropped += run.id
            } catch (e: IOException) {
                logWarn(TAG, "Run ${run.id}: points kept", e)
                failedAtMs[run.id] = now
            }
        }
        return dropped
    }

    private fun waiting(
        id: String,
        now: Long,
    ): Boolean = failedAtMs[id]?.let { now - it in 0 until RETRY_MS } == true

    companion object {
        /** How long after its end and its sync a run keeps its points at least: 30 days. */
        const val KEEP_MS = 30L * 24 * 60 * 60 * 1000

        /** Fetches in one pass at most. */
        const val PER_PASS = 5

        /** How long a run whose check failed waits before it is asked again: 12 hours. */
        const val RETRY_MS = 12L * 60 * 60 * 1000

        private const val TAG = "OldRunPoints"

        /**
         * Whether [run] may give up its points at [nowMs] as far as this phone can tell from [data] (see the class);
         * the server still has to show that it holds the track.
         */
        fun mayDrop(
            run: RunMeta,
            data: SyncData,
            nowMs: Long,
        ): Boolean {
            val result = data.results[run.id] ?: return false
            if (result.deleted || run.id in data.rejected || run.id in data.uploadFailures) return false
            val acceptedAtMs = result.claim?.acceptedAtMs ?: result.acceptedAtMs ?: return false
            return nowMs - run.endedAtMs > KEEP_MS &&
                nowMs - acceptedAtMs > KEEP_MS &&
                Season.of(acceptedAtMs).isFinal(nowMs)
        }

        /** Whether the server's [track] is [run] as this phone holds it, of my player [meId]. */
        fun sameRun(
            run: RecordedRun,
            track: RunTrackDto,
            meId: String,
        ): Boolean =
            track.runId == run.id &&
                track.playerId == meId &&
                track.startedAtMs == run.startedAtMs &&
                track.endedAtMs == run.endedAtMs &&
                track.segmentStarts == run.segmentStarts &&
                track.points == run.points
    }
}
