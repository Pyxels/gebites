package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.core.api.LandmarkDto
import de.gebites.core.territory.Holding
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.TerritoryCursor
import de.gebites.core.territory.WorldHistory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicReference

/**
 * The approved ones of [landmarks] with who held each one over all of [history] (as the world kept it when it
 * replayed, see [WorldHistory.landmarkHoldings]): looked up once, when a frame first needs it, so each frame only
 * looks its holder up by binary search (see [LandmarkHolder.at]).
 */
internal class LandmarkHistory(
    val history: WorldHistory,
    landmarks: List<LandmarkDto>,
) {
    /** Those approved, and known to [history] (a newer approval shows once the log is replayed with it). */
    val approved: List<LandmarkDto> =
        landmarks.filter { it.approvedAtMs != null && it.id in history.landmarkIds }

    /** How often the holdings were worked out (once at most), for the tests. */
    @Volatile
    var builds = 0
        private set

    private val holdings: Map<String, List<Holding>> by lazy {
        builds++
        approved.associate { it.id to history.landmarkHoldings(it.id) }
    }

    /** The ids of the landmarks approved by the minute [atMs] (a landmark shows from the minute of its approval). */
    fun shownAt(atMs: Long): List<String> =
        approved.filter { l -> l.approvedAtMs?.let { floorMinute(it) <= atMs } == true }.map { it.id }

    /** The times of every photo change of the approved landmarks, oldest first. */
    private val photoTimes: LongArray by lazy {
        approved.flatMap { l -> l.photos.map { it.atMs } }.sorted().toLongArray()
    }

    /**
     * The time of the last photo change at or before [atMs] ([Long.MIN_VALUE] for none): the photos as of it are the
     * photos as of [atMs], so a frame keyed by it changes only when the time shown passes a photo change.
     */
    fun photosAt(atMs: Long): Long {
        var lo = 0
        var hi = photoTimes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (photoTimes[mid] <= atMs) lo = mid + 1 else hi = mid
        }
        return if (lo == 0) Long.MIN_VALUE else photoTimes[lo - 1]
    }

    /** The holder of landmark [l] after the first [index] claims of [history]; null for nobody. */
    fun holderAt(
        l: LandmarkDto,
        index: Int,
    ): LandmarkHolder? {
        val approvedAt = l.approvedAtMs ?: return null
        val seq = if (index > 0) history.seqAt(index - 1) else null
        return LandmarkHolder.at(holdings[l.id].orEmpty(), seq, approvedAt)
    }
}

/**
 * What the map shows in history: the first [index] claims of [history], and of [landmarks] those [shown] then (by
 * id), drawn by [owners].
 */
internal class FrameKey(
    val history: WorldHistory,
    val index: Int,
    val owners: Owners,
    val landmarks: LandmarkHistory? = null,
    val shown: List<String> = emptyList(),
    /** The photos of the landmarks as of this time ([LandmarkHistory.photosAt]). */
    val photosAt: Long = Long.MAX_VALUE,
) {
    override fun equals(other: Any?): Boolean =
        other is FrameKey && other.history === history && other.index == index && other.owners === owners &&
            other.landmarks === landmarks && other.shown == shown && other.photosAt == photosAt

    override fun hashCode(): Int =
        (
            ((System.identityHashCode(history) * 31 + index) * 31 + System.identityHashCode(owners)) * 31 +
                shown.hashCode()
        ) * 31 + photosAt.hashCode()
}

/**
 * The land at a time in history, ready for the map: the [render] of the first [index] claims of [history], and the
 * [landmarks] approved by then with their holders after those claims (made with it, so they always match).
 */
class HistoryFrame internal constructor(
    val history: WorldHistory,
    val index: Int,
    val render: TerritoryRender,
    val landmarks: LandmarkRender = LandmarkRender.EMPTY,
)

/**
 * Makes history frames with one [TerritoryCursor] per history, so moving a little steps a few claims on instead of
 * rebuilding. While it steps it follows the newest key ([latest]) of the same history, so a drag never waits for
 * a frame nobody wants any more; with no newest key (closed) or one of another history (the log changed) it gives
 * up. One caller at a time.
 */
internal class HistoryFrames(
    private val version: () -> Long,
) {
    private var cursor: TerritoryCursor? = null
    private var cursorOf: WorldHistory? = null
    private var last: FrameKey? = null

    /** The frame for [key] (or the newest), null when that frame was the last one made or it gave up. */
    suspend fun make(
        key: FrameKey,
        latest: () -> FrameKey?,
    ): HistoryFrame? {
        if (key == last) return null
        val history = key.history
        val c =
            cursor.takeIf { cursorOf === history } ?: history.cursor().also {
                cursor = it
                cursorOf = history
            }
        var target = key
        c.seek(target.index)
        while (true) {
            // History closed meanwhile, or the log changed: this frame is not wanted, the next key follows
            val newest = latest() ?: return null
            if (newest.history !== history) return null
            if (newest != target) {
                target = newest
                c.seek(target.index)
            }
            if (!c.step()) break
            yield()
        }
        last = target
        // Aged as of the minute the frame's last claim shows from, as the server's frames are
        val agedAt = if (target.index > 0) history.shownFrom(target.index - 1) else 0L
        val render = TerritoryRender.of(c.snapshot(), target.owners, version(), agedAt)
        val lm = target.landmarks
        val shown = target.shown.toSet()
        val landmarks =
            if (lm == null || shown.isEmpty()) {
                LandmarkRender.EMPTY
            } else {
                guarded("History landmarks", LandmarkRender.EMPTY) {
                    LandmarkRender.of(
                        buildLandmarks(
                            lm.approved.filter { it.id in shown },
                            target.owners,
                            photosAtMs = target.photosAt,
                        ) { lm.holderAt(it, target.index) },
                    )
                }
            }
        return HistoryFrame(history, target.index, render, landmarks)
    }

    /** Out of history: the cursor goes (its territory can be large). */
    fun reset() {
        cursor = null
        cursorOf = null
        last = null
    }
}

/**
 * The frames of history while [shown]: null at once when it opens or closes, then a frame for each new key of [keys]
 * (only collected while shown, so nothing is built while closed). Keys are conflated while a frame is made and frames
 * come at most every [gapMs], so a drag never queues stale frames. Each opening starts with a new cursor.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun historyFrames(
    shown: Flow<Boolean>,
    keys: Flow<FrameKey>,
    version: () -> Long,
    gapMs: Long,
): Flow<HistoryFrame?> =
    shown.distinctUntilChanged().flatMapLatest { open ->
        if (!open) {
            flowOf(null)
        } else {
            val frames = HistoryFrames(version)
            val latest = AtomicReference<FrameKey?>()
            keys
                .distinctUntilChanged()
                .onEach { latest.set(it) }
                .conflate()
                .transform<FrameKey, HistoryFrame?> { key ->
                    // A frame whose geometry fails is skipped; the next key tries again
                    val frame = guarded("History frame", null) { frames.make(key) { latest.get() } }
                    if (frame != null) {
                        emit(frame)
                        delay(gapMs)
                    }
                }.onStart { emit(null) }
        }
    }
