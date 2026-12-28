package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.app.world.Fetched
import de.gebites.app.world.LandMap
import de.gebites.app.world.ServerViews
import de.gebites.core.api.HistoryFrameDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.StandingDto
import de.gebites.core.story.HistoryIndex
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/** The approved ones of [landmarks] through the past: which showed by a time, and with which photos. */
internal class LandmarkPast(
    landmarks: List<LandmarkDto>,
) {
    val approved: List<LandmarkDto> = landmarks.filter { it.approvedAtMs != null }

    /** The ids of the landmarks approved by the minute [atMs] (a landmark shows from the minute of its approval). */
    fun shownAt(atMs: Long): List<String> =
        approved.filter { l -> l.approvedAtMs?.let { floorMinute(it) <= atMs } == true }.map { it.id }

    /** The minute of the last approval after the minute [fromMs] up to [atMs]; null for none. */
    fun approvalBetween(
        fromMs: Long,
        atMs: Long,
    ): Long? =
        approved
            .mapNotNull { l ->
                l.approvedAtMs?.let(::floorMinute)
            }.filter { it in (fromMs + 1)..atMs }
            .maxOrNull()

    /** The times of every photo change of the approved landmarks, oldest first. */
    private val photoTimes: List<Long> by lazy { approved.flatMap { l -> l.photos.map { it.atMs } }.sorted() }

    /**
     * The time of the last photo change at or before [atMs] ([Long.MIN_VALUE] for none): the photos as of it are the
     * photos as of [atMs], so a frame keyed by it changes only when the time shown passes a photo change.
     */
    fun photosAt(atMs: Long): Long = photoTimes.lastOrNull { it <= atMs } ?: Long.MIN_VALUE
}

/**
 * The land the server is asked for: right after claim [seq] (0: before the first), at the time [atMs] of a landmark
 * approved after it (its holder shows from then), null at the claim itself.
 */
internal data class FrameSpot(
    val seq: Long,
    val atMs: Long? = null,
) {
    companion object {
        /** The spot of the time [atMs] in [history]: the same for every minute that shows the same land and holders. */
        fun of(
            history: HistoryIndex,
            landmarks: LandmarkPast,
            atMs: Long,
        ): FrameSpot {
            val index = history.indexAt(atMs)
            if (index == 0) return FrameSpot(0)
            return FrameSpot(history.seqAt(index - 1), landmarks.approvalBetween(history.shownFrom(index - 1), atMs))
        }
    }
}

/** What the map shows in history: the land of [spot], and of the landmarks those [shown] then, drawn by [owners]. */
internal data class FrameKey(
    val spot: FrameSpot,
    val owners: Owners,
    val landmarks: LandmarkPast,
    val shown: List<String>,
    /** The photos of the landmarks as of this time ([LandmarkPast.photosAt]). */
    val photosAt: Long,
)

/** The world at a time in history as the server told it: the land, who held which landmark, and the standings. */
internal class FrameLand(
    val lands: LandMap,
    val holders: Map<String, LandmarkHolder>,
    val standings: List<StandingDto>,
    /** The time of the [standings] and the [holders]. */
    val atMs: Long,
) {
    companion object {
        fun of(frame: HistoryFrameDto): FrameLand =
            FrameLand(
                LandMap.of(frame.lands, frame.badges, frame.atMs),
                holdersOf(frame),
                frame.standings,
                frame.atMs,
            )
    }
}

internal fun holdersOf(frame: HistoryFrameDto): Map<String, LandmarkHolder> =
    frame.holders.associate { it.landmarkId to LandmarkHolder(OwnerSet.of(it.owners), it.sinceMs) }

/**
 * The land at a time in history, ready for the map: the [render] of the land right after claim [seq], and the
 * [landmarks] approved by then with their [holders] (made with it, so they always match).
 */
class HistoryFrame internal constructor(
    val seq: Long,
    val render: TerritoryRender,
    val landmarks: LandmarkRender = LandmarkRender.EMPTY,
    val holders: Map<String, LandmarkHolder> = emptyMap(),
    val standings: List<StandingDto> = emptyList(),
    /** The time of the [standings]: the claim's, or that of a landmark approved after it. */
    val atMs: Long = 0,
) {
    internal companion object {
        /** The frame of [key] from its [land]. Off the main thread. */
        fun of(
            key: FrameKey,
            land: FrameLand,
            version: Long,
        ): HistoryFrame {
            val shown = key.shown.toSet()
            val landmarks =
                guarded("History landmarks", LandmarkRender.EMPTY) {
                    LandmarkRender.of(
                        buildLandmarks(
                            key.landmarks.approved.filter { it.id in shown },
                            key.owners,
                            photosAtMs = key.photosAt,
                        ) { land.holders[it.id] },
                    )
                }
            val render = TerritoryRender.of(land.lands, key.owners, version)
            return HistoryFrame(key.spot.seq, render, landmarks, land.holders, land.standings, land.atMs)
        }
    }
}

/**
 * The land of history's moments from the server, the last [capacity] kept: Play and a drag back and forth ask once.
 * A moment that could not be had is asked for again.
 */
internal class FrameCache(
    private val scope: CoroutineScope,
    private val views: ServerViews,
    private val capacity: Int = FRAMES_KEPT,
) {
    private val frames = LinkedHashMap<FrameSpot, Deferred<Fetched<FrameLand>>>(capacity, LOAD_FACTOR, true)

    /** The land of [spot], asked for when it is not kept. */
    suspend fun get(spot: FrameSpot): Fetched<FrameLand> {
        val answer = ask(spot).await()
        if (answer is Fetched.Failed) synchronized(frames) { frames.remove(spot) }
        return answer
    }

    /** Asks for [spot] ahead of its time. */
    fun ask(spot: FrameSpot): Deferred<Fetched<FrameLand>> =
        synchronized(frames) {
            frames
                .getOrPut(spot) {
                    // Making the land of an answer takes a while on a long log: never on the main thread
                    scope.async(Dispatchers.Default) {
                        val land =
                            when (val frame = views.historyAt(spot.seq, spot.atMs)) {
                                is Fetched.Ok -> {
                                    guarded(
                                        "History frame",
                                        Fetched.Failed,
                                    ) { Fetched.Ok(FrameLand.of(frame.value)) }
                                }

                                Fetched.Failed -> {
                                    Fetched.Failed
                                }
                            }
                        // Asked for ahead and not had: asked for again when its time comes
                        if (land is Fetched.Failed) synchronized(frames) { frames.remove(spot) }
                        land
                    }
                }.also {
                    val eldest = frames.entries.iterator()
                    while (frames.size > capacity) {
                        eldest.next()
                        eldest.remove()
                    }
                }
        }

    /** The past changed (a run deleted, a new claim), or history closed. */
    fun clear() = synchronized(frames) { frames.clear() }

    private companion object {
        const val FRAMES_KEPT = 24
        const val LOAD_FACTOR = 0.75f
    }
}
