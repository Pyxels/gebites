package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.ServerWorld
import de.gebites.app.world.orNull
import de.gebites.core.api.PlayerViewDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update

/** The player shown, the run selected in their list and how often it was tapped. */
private data class Shown(
    val playerId: String,
    val selectedSeq: Long? = null,
    val taps: Int = 0,
)

/**
 * The player view ([view]): another player's (or my own) land highlighted on the map, their runs that claimed land and
 * the land others took from them, over the Map screen like the land story, and never with it: opening one closes the
 * other. It opens from a row of the leaderboard ([open]) and from a badge on the map ([tapMap]); it shows land now, so
 * not in history. The selected entry's run track comes from [tracks] (none without), loaded when it is selected; the
 * view shows at once and gets the track once it is there.
 */
class PlayerViewController(
    world: StateFlow<ServerWorld>,
    owners: StateFlow<Owners>,
    /** Whether the view opens now: see [opensOn] (taps can reach the map under other screens). */
    private val canOpen: () -> Boolean,
    /** Badges count only on the Map screen: in history a tap tells the land's story at the time shown. */
    private val canTapBadge: () -> Boolean,
    private val land: LandStoryController,
    private val views: ServerViews = ServerViews.NONE,
    private val tracks: PlayerTracks? = null,
    /** The land of the entry selected could not be asked for: said on the map. */
    private val onOffline: () -> Unit = {},
) {
    private val shown = MutableStateFlow<Shown?>(null)

    /** Opens the view of [playerId] (the land story closes); ignored where it cannot open. */
    fun open(playerId: String) {
        if (!canOpen()) return
        land.close()
        shown.value = Shown(playerId)
    }

    /**
     * A tap on the map at ([lon], [lat]) on the badge of [badge] (its owner set's key; null off the badges): a solo
     * owner's badge opens their view; anything else (co-owned badges, land, nothing) goes to the land story as before
     * and closes the view.
     */
    fun tapMap(
        lon: Double,
        lat: Double,
        badge: String?,
    ) {
        val player = badgePlayer(badge)
        if (player != null && canTapBadge()) {
            open(player)
            return
        }
        if (canTapBadge()) close()
        land.tap(lon, lat)
    }

    /**
     * Selects the entry [seq] in the list: the map frames its run and shows its whole land over all other land dimmed,
     * or for a loss outlines what it took from them.
     */
    fun select(seq: Long) {
        shown.update { s -> s?.copy(selectedSeq = seq, taps = if (s.selectedSeq == seq) s.taps + 1 else 0) }
    }

    val isOpen: Boolean get() = shown.value != null

    /** Close and Back; also on the way to any other screen. */
    fun close() {
        shown.value = null
    }

    /** The last answer for an entry selected, for a new collection too (the app comes back with the view open). */
    @Volatile
    private var held: PlayerViewDto? = null

    /**
     * The server's answer for the entry selected (its land), asked for again with each tap on it and with new claims;
     * null while it is on its way, or without an answer.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val selected: Flow<PlayerViewDto?> =
        combine(
            shown,
            world.distinctUntilChanged { a, b -> a.lastSeq == b.lastSeq && a.lastLinkSeq == b.lastLinkSeq },
        ) { s, state -> s?.selectedSeq?.let { Triple(s.playerId, it, s.taps) } to state }
            .distinctUntilChanged()
            .transformLatest { (row, _) ->
                if (row == null) {
                    held = null
                    emit(null)
                    return@transformLatest
                }
                // The land of the row before stays until this one's is there: it shows for its own row only
                val told = views.player(row.first, row.second)
                val had = held?.let { it.playerId == row.first && it.selectedSeq == row.second } == true
                if (told is Fetched.Failed && !had) onOffline()
                told.orNull()?.let {
                    held = it
                    emit(it)
                }
            }.onStart { emit(held) }

    /** The view of the player shown, as the world stands; null when none is open. */
    private val built: Flow<PlayerViewUi?> =
        combine(shown, world, owners, selected) { s, claims, owners, told ->
            s ?: return@combine null
            val view =
                guarded("Player view", null) {
                    buildPlayerView(s.playerId, claims, owners, s.selectedSeq, s.taps, told)
                }
            // A view that fails is closed, so it never shows up later on its own
            if (view == null) shown.compareAndSet(s, null)
            view
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * The track of the selected entry's run, loaded when that run changes and again with each tap on it (a failed
     * fetch is tried again); null while loading or none. The view keeps it only for its own [PlayerViewUi.trackRun]
     * (a seq that is no entry draws nothing).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val track: Flow<PlayerTrackUi?> =
        combine(shown, world, owners) { s, claims, owners ->
            s?.selectedSeq?.let { seq -> trackRunOf(seq, claims, owners)?.let { it to s.taps } }
        }.distinctUntilChanged()
            .transformLatest { selected ->
                val loader = tracks
                val run = selected?.first
                if (run == null || loader == null) {
                    emit(null)
                    return@transformLatest
                }
                val known = guarded("Track of run ${run.runId}", null) { loader.known(run) }
                if (known != null) {
                    emit(known)
                    return@transformLatest
                }
                // The previous run's track goes at once, not when the new one is there
                emit(null)
                emit(guarded("Track of run ${run.runId}", null) { loader.load(run) })
            }.flowOn(Dispatchers.Default)

    /** The view of the player shown with its selected run's track; null when none is open. */
    val view: Flow<PlayerViewUi?> =
        combine(built, track) { view, track ->
            view?.copy(track = track?.takeIf { it.runId == view.trackRun?.runId })
        }.distinctUntilChanged()

    companion object {
        /**
         * Whether the view opens on [screen]: on the Map screen, from the leaderboard's rows and from the recap's "Show
         * my land" (both close to the map with it).
         */
        fun opensOn(screen: Screen): Boolean = screen in OPENS_ON

        private val OPENS_ON = setOf(Screen.Map, Screen.Leaderboard, Screen.Recap)
    }
}
