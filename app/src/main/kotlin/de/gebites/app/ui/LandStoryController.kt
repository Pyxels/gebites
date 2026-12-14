package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.core.RunInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import org.locationtech.jts.geom.MultiPolygon

/** What the land story takes from history and the runs waiting: see [LandStoryController.story]. */
private data class StorySources(
    val pending: List<Pair<RunInfo, MultiPolygon>>,
    val frame: HistoryFrame?,
    val open: Boolean,
    val at: Long,
)

/** A tapped point on the map. */
private data class LngLat(
    val lon: Double,
    val lat: Double,
)

/**
 * The story of the land tapped on the map ([story]): who held it since when, now or (while history shows) at the time
 * shown. The tap is kept while a run detail opened from the story shows.
 */
class LandStoryController(
    claimLog: StateFlow<ClaimState>,
    owners: StateFlow<Owners>,
    runs: StateFlow<List<RunInfo>>,
    pendingClaims: Flow<List<Pair<RunInfo, MultiPolygon>>>,
    historyFrame: StateFlow<HistoryFrame?>,
    historyShown: StateFlow<Boolean>,
    /** Now, for the age of the land tapped (rule 30). */
    private val clock: () -> Long = System::currentTimeMillis,
    /** The time history shows (its land story tells no next aging step before it). */
    historyAt: StateFlow<Long> = MutableStateFlow(0L),
    /** Taps count only on the Map and History screens (taps can reach the map under other screens). */
    private val canTap: () -> Boolean,
) {
    private val tapped = MutableStateFlow<LngLat?>(null)

    /**
     * A tap on the map at ([lon], [lat]): on the Map screen it opens the story of the land there; when nobody holds
     * it the story resolves to none and closes. Elsewhere it is ignored.
     */
    fun tap(
        lon: Double,
        lat: Double,
    ) {
        if (!canTap()) return
        tapped.value = LngLat(lon, lat)
    }

    /** A tap is kept (its story may still resolve to none and close). */
    val isOpen: Boolean get() = tapped.value != null

    /** Closes the land story; also on the way to any screen but a run detail opened from it. */
    fun close() {
        tapped.value = null
    }

    /**
     * The story of the land tapped, as it stands: null when none is tapped or nobody holds it now. Then the tap is
     * forgotten too, so the card never shows up later on its own.
     */
    val story: Flow<LandStoryUi?> =
        combine(
            tapped,
            claimLog,
            owners,
            runs,
            combine(pendingClaims, historyFrame, historyShown, historyAt) { p, f, o, at -> StorySources(p, f, o, at) },
        ) { tap, claims, owners, runs, (pending, shownFrame, open, shownAt) ->
            tap ?: return@combine null
            // A frame is used only while history shows; its claims may briefly be older than [claims] after a sync
            // (the next frame follows within a frame gap), which only shows in names and areas looked up by seq
            val frame = shownFrame?.takeIf { open }
            val story =
                guarded("Land story", null) {
                    if (frame != null) {
                        // In history: the story up to the time shown, on the land shown
                        val holdings = frame.history.pointHistory(tap.lon, tap.lat, frame.index)
                        val territory = frame.render.territory
                        val agedAt = frame.render.agedAtMs
                        buildLandStory(holdings, claims, runs, owners, territory, tap.lon, tap.lat, atMs = agedAt)
                            ?.copy(shownMs = shownAt)
                    } else {
                        val holdings = claims.history.pointHistory(tap.lon, tap.lat)
                        val territory = claims.territory
                        buildLandStory(holdings, claims, runs, owners, territory, tap.lon, tap.lat, pending, clock())
                    }
                }
            if (story == null) tapped.compareAndSet(tap, null)
            story
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
}
