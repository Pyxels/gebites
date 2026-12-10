package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.ui.map.LandmarkRender

/**
 * A pending proposal shown on the map from the Landmarks screen: the [proposal] with its facts as the list shows them
 * (at [nowMs], for the time left), where the camera goes when it opens ([frame]) and what the map draws for the
 * landmarks then ([render]: the approved ones as at home and the proposal's hollow marker on its spot).
 */
@Immutable
data class ProposalViewUi(
    val proposal: ProposalUi,
    val nowMs: Long,
    val frame: MapFrame,
    val render: LandmarkRender,
)

/**
 * The view of the pending proposal [id] of [list] with the [approved] landmarks around it, framed by [frame]; null
 * when it is not pending (approved, expired or gone).
 */
fun buildProposalView(
    id: String,
    frame: MapFrame,
    list: LandmarksUi,
    approved: List<LandmarkUi>,
): ProposalViewUi? {
    val p = list.pending(id) ?: return null
    return ProposalViewUi(p, list.nowMs, frame, LandmarkRender.withProposal(approved, p.lon, p.lat, p.icon))
}
