package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.core.RecordedRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import org.locationtech.jts.geom.MultiPolygon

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
    runs: StateFlow<List<RecordedRun>>,
    pendingClaims: Flow<List<Pair<RecordedRun, MultiPolygon>>>,
    historyFrame: StateFlow<HistoryFrame?>,
    historyShown: StateFlow<Boolean>,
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
            combine(pendingClaims, historyFrame, historyShown, ::Triple),
        ) { tap, claims, owners, runs, (pending, shownFrame, open) ->
            tap ?: return@combine null
            // A frame is used only while history shows; its claims may briefly be older than [claims] after a sync
            // (the next frame follows within a frame gap), which only shows in names and areas looked up by seq
            val frame = shownFrame?.takeIf { open }
            val story =
                guarded("Land story", null) {
                    if (frame != null) {
                        // In history: the story up to the time shown, on the land shown
                        val holdings = frame.history.pointHistory(tap.lon, tap.lat, frame.index)
                        buildLandStory(holdings, claims, runs, owners, frame.render.territory, tap.lon, tap.lat)
                    } else {
                        val holdings = claims.history.pointHistory(tap.lon, tap.lat)
                        buildLandStory(holdings, claims, runs, owners, claims.territory, tap.lon, tap.lat, pending)
                    }
                }
            if (story == null) tapped.compareAndSet(tap, null)
            story
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
}
