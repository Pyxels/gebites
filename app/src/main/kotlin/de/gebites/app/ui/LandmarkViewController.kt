package de.gebites.app.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The landmark card ([view]): a landmark tapped on the map, with its name, who proposed it and who holds it since
 * when. It shows over the Map screen like the land story and the player view, and never with either: opening one
 * closes the others. It shows the landmark now, so it opens on the Map screen; in history a tap on a landmark opens
 * its card as it was then ([HistoryView.openLandmark]), with the photo of that holding.
 */
class LandmarkViewController(
    private val landmarks: StateFlow<List<LandmarkUi>>,
    /** Landmark taps count only on the Map screen (taps can reach the map under other screens). */
    private val canTap: () -> Boolean,
    private val land: LandStoryController,
    private val player: PlayerViewController,
    /** History's own landmark card; null without (tests). */
    private val history: HistoryView? = null,
    /** History is on screen: a landmark tapped opens its card as it was then. */
    private val inHistory: () -> Boolean = { false },
) {
    private val shown = MutableStateFlow<String?>(null)
    private val mutableFrame = MutableStateFlow<MapFrame?>(null)
    private val mutableWhole = MutableStateFlow<String?>(null)
    private var frames = 0

    /** The picture to show whole once the card of the landmark opened with it ([show]) has it; null: none. */
    val whole: StateFlow<String?> = mutableWhole.asStateFlow()

    /** Whether a card is open. */
    val open: Flow<Boolean> = shown.map { it != null }.distinctUntilChanged()

    /** Where the camera goes for the card opened from the Landmarks screen ([show]); null leaves the camera. */
    val frame: StateFlow<MapFrame?> = mutableFrame.asStateFlow()

    /** Opens the card of landmark [id] (the land story and the player view close); ignored off the Map screen. */
    fun open(id: String) {
        if (!canTap()) return
        land.close()
        player.close()
        mutableFrame.value = null
        mutableWhole.value = null
        shown.value = id
    }

    /**
     * Opens the card of landmark [id] from the Landmarks screen, which closes to the map at the same time (so the
     * screen check of [open] does not apply), and frames the landmark above the card.
     */
    fun show(
        id: String,
        /** From a notification about this photo: it shows whole at once, while the landmark still shows it. */
        pictureId: String? = null,
    ) {
        land.close()
        player.close()
        val l = landmarks.value.firstOrNull { it.id == id }
        mutableFrame.value = l?.let { MapFrame("landmark:$id:${++frames}", frameAround(it.lon, it.lat)) }
        shown.value = id
        mutableWhole.value = pictureId
    }

    /** The photo of the landmark shown went whole on screen: not again. */
    fun wholeShown() {
        mutableWhole.value = null
    }

    /**
     * A tap on the map at ([lon], [lat]) on the landmark [landmark] (its id; null off the landmarks) or the badge
     * [badge]: a landmark opens its card; anything else closes it and goes on as before (see
     * [PlayerViewController.tapMap]).
     */
    fun tapMap(
        lon: Double,
        lat: Double,
        badge: String?,
        landmark: String?,
    ) {
        if (history != null && inHistory()) {
            if (landmark != null) {
                land.close()
                history.openLandmark(landmark)
                return
            }
            history.closeLandmark()
        }
        if (landmark != null && canTap()) {
            open(landmark)
            return
        }
        if (canTap()) close()
        player.tapMap(lon, lat, badge)
    }

    val isOpen: Boolean get() = shown.value != null || history?.landmarkOpen == true

    /** Close, Back and a tap elsewhere; also on the way to any other screen. */
    fun close() {
        shown.value = null
        mutableFrame.value = null
        mutableWhole.value = null
        history?.closeLandmark()
    }

    /** The landmark shown, as it stands; null when none is open. One that is gone (no longer approved) closes. */
    val view: Flow<LandmarkUi?> =
        combine(shown, landmarks) { id, all ->
            id ?: return@combine null
            val view = all.firstOrNull { it.id == id }
            if (view == null) shown.compareAndSet(id, null)
            view
        }.distinctUntilChanged()
}

/** How far around a landmark the camera frames it from the Landmarks screen, metres to each side. */
private const val FRAME_AROUND_M = 150.0

/**
 * How far around a pending proposal the camera frames it from the Landmarks screen, metres to each side: wider than
 * around a landmark, since the player may not know the place and has to recognise the neighbourhood.
 */
internal const val PROPOSAL_FRAME_AROUND_M = 400.0

/** The bounds (west, south, east, north) [aroundM] metres around ([lon], [lat]). */
internal fun frameAround(
    lon: Double,
    lat: Double,
    aroundM: Double = FRAME_AROUND_M,
): List<Double> {
    val dLat = aroundM / METRES_PER_DEGREE
    val dLon = dLat / kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(MIN_COS)
    return listOf(lon - dLon, lat - dLat, lon + dLon, lat + dLat)
}

private const val METRES_PER_DEGREE = 111_320.0
private const val MIN_COS = 0.01
