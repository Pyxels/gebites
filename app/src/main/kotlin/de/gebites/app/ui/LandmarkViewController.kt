package de.gebites.app.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The landmark card ([view]): a landmark tapped on the map, with its name, who proposed it and who holds it since
 * when. It shows over the Map screen like the land story and the player view, and never with either: opening one
 * closes the others. It shows the landmark now, so it opens on the Map screen only (in history a tap tells the land's
 * story at the time shown).
 */
class LandmarkViewController(
    landmarks: StateFlow<List<LandmarkUi>>,
    /** Landmark taps count only on the Map screen (taps can reach the map under other screens). */
    private val canTap: () -> Boolean,
    private val land: LandStoryController,
    private val player: PlayerViewController,
) {
    private val shown = MutableStateFlow<String?>(null)

    /** Opens the card of landmark [id] (the land story and the player view close); ignored off the Map screen. */
    fun open(id: String) {
        if (!canTap()) return
        land.close()
        player.close()
        shown.value = id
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
        if (landmark != null && canTap()) {
            open(landmark)
            return
        }
        if (canTap()) close()
        player.tapMap(lon, lat, badge)
    }

    val isOpen: Boolean get() = shown.value != null

    /** Close, Back and a tap elsewhere; also on the way to any other screen. */
    fun close() {
        shown.value = null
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
