package de.gebites.app.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update

/**
 * A pending proposal on the map ([view]), opened from its map preview or its row on the Landmarks screen ([show]): a
 * spot one does not know cannot be found from the small preview. The map comes up with the spot framed
 * ([PROPOSAL_FRAME_AROUND_M] to each side, free to pan and zoom) under the proposal's hollow marker, and a card tells
 * its facts and, for a proposal of somebody else, takes the vote ([vote]).
 *
 * It is a screen of its own over the Landmarks screen ([Screen.Proposal]), as picking a spot is over the map: taps and
 * long presses on the map open nothing there, so it never shows with the land story, the player view or the landmark
 * card. The list stays open under it: Close and Back ([close]) return to it. A proposal that is no longer pending
 * (approved, expired or gone after a sync) closes the view, and so does a vote the server took: the list shows what
 * became of it.
 */
class ProposalViewController(
    /** The Landmarks screen's lists ([LandmarkListController.ui]): the proposal's facts are the ones its row shows. */
    private val list: StateFlow<LandmarksUi>,
    /** The approved landmarks as the map shows them now: they stay on the map around the proposal. */
    approved: StateFlow<List<LandmarkUi>>,
    /** A proposal opens only from the Landmarks screen. */
    private val canShow: () -> Boolean,
    private val land: LandStoryController,
    private val player: PlayerViewController,
    private val landmark: LandmarkViewController,
    /** Sends a vote ([LandmarkListController.vote]); `onTaken` runs once the server took it. */
    private val castVote: (id: String, yes: Boolean, onTaken: () -> Unit) -> Unit,
) {
    /** The proposal shown and where the camera went for it. */
    private data class Shown(
        val id: String,
        val frame: MapFrame,
    )

    private val shown = MutableStateFlow<Shown?>(null)
    private var frames = 0

    /**
     * Shows the pending proposal [id] on the map, framed (each time anew), and closes the cards over the map; ignored
     * off the Landmarks screen and for a proposal that is not pending.
     */
    fun show(id: String) {
        if (!canShow()) return
        val p = list.value.pending(id) ?: return
        land.close()
        player.close()
        landmark.close()
        shown.value =
            Shown(id, MapFrame("proposal:$id:${++frames}", frameAround(p.lon, p.lat, PROPOSAL_FRAME_AROUND_M)))
    }

    /**
     * Approve ([yes]) or Reject on the card of proposal [id]: the vote goes the list's way (it shows as sending, a
     * refusal or no answer says why and the card stays); once the server took it the view closes to the list. Ignored
     * for a proposal that is not shown.
     */
    fun vote(
        id: String,
        yes: Boolean,
    ) {
        if (shown.value?.id != id) return
        castVote(id, yes) { shown.update { if (it?.id == id) null else it } }
    }

    val isOpen: Boolean get() = shown.value != null

    /** Close and Back: back to the list; also on the way to any other screen. */
    fun close() {
        shown.value = null
    }

    /** The proposal shown, as it stands; null when none is. One that is no longer pending closes. */
    val view: Flow<ProposalViewUi?> =
        combine(shown, list, approved) { s, all, landmarks ->
            s ?: return@combine null
            val view = buildProposalView(s.id, s.frame, all, landmarks)
            if (view == null) shown.compareAndSet(s, null)
            view
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
}
