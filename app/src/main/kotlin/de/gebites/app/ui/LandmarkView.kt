package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.PlayerColor
import de.gebites.core.api.LandmarkDto
import de.gebites.core.landmark.LandmarkIcons
import de.gebites.core.territory.LandmarkHolder

/** The icon of a landmark whose icon name the app does not know (one a newer server added). */
const val FALLBACK_LANDMARK_ICON = "unknown"

/** The fill of a landmark nobody holds: a neutral grey (the white icon on it passes 3:1). */
const val UNHELD_LANDMARK_FILL = 0xFF7B8499L

/** The icon on a landmark nobody holds. */
const val UNHELD_LANDMARK_INK = 0xFFFFFFFFL

/**
 * An approved landmark as the map and its card show it: its [name], its [icon] (a name of [LandmarkIcons], else
 * [FALLBACK_LANDMARK_ICON]), who proposed it, and who holds it ([holder], null for nobody) since [sinceMs]. The marker
 * is filled with the holder's colour, co-owners in slices of a pie, one per member in the badge's order, with the icon
 * in their badge text colour; a landmark nobody holds is grey.
 */
@Immutable
data class LandmarkUi(
    val id: String,
    val name: String,
    val icon: String,
    val lon: Double,
    val lat: Double,
    val proposer: OwnerUi,
    val holder: OwnerGroupUi? = null,
    val sinceMs: Long? = null,
) {
    /** The colours of the holders (co-owners in the badge's order), empty for nobody. */
    private val holderColors: List<PlayerColor> get() = holder?.members?.map { it.color }.orEmpty()

    /** The marker's slices clockwise from the top, one per holder (a single one for a solo holder or nobody). */
    val fills: List<Long> get() = holderColors.map { it.base }.ifEmpty { listOf(UNHELD_LANDMARK_FILL) }

    /**
     * The icon colour: the holders' badge text colour, white when theirs differ (dark on lime, white on violet:
     * neither reads on both), then with a [halo].
     */
    val ink: Long get() = holderColors.map { it.badgeText }.distinct().singleOrNull() ?: UNHELD_LANDMARK_INK

    /** Whether the icon needs a dark halo to stand out on slices of differing lightness. */
    val halo: Boolean get() = holderColors.map { it.badgeText }.distinct().size > 1
}

/** The icon shown for the icon name [name]: itself when the app knows it, else [FALLBACK_LANDMARK_ICON]. */
fun landmarkIcon(name: String): String = if (LandmarkIcons.isKnown(name)) name else FALLBACK_LANDMARK_ICON

/**
 * The approved ones of [landmarks] as shown, oldest approval first, each with its holder by [holderOf] (null: nobody)
 * and the names and colours of [owners]. In history [atMs] is the time shown: only the landmarks approved by its
 * minute show (a landmark counts from the minute of its approval). Pending and expired proposals do not show.
 */
fun buildLandmarks(
    landmarks: List<LandmarkDto>,
    owners: Owners,
    atMs: Long? = null,
    holderOf: (LandmarkDto) -> LandmarkHolder?,
): List<LandmarkUi> =
    landmarks
        .filter { l -> l.approvedAtMs?.let { atMs == null || floorMinute(it) <= atMs } == true }
        .sortedWith(compareBy<LandmarkDto>({ it.approvedAtMs }, { it.id }))
        .map { l ->
            val holder = holderOf(l)
            LandmarkUi(
                id = l.id,
                name = l.name,
                icon = landmarkIcon(l.icon),
                lon = l.lon,
                lat = l.lat,
                proposer = owners.resolve(l.proposedBy),
                holder = holder?.let { owners.resolveGroup(it.owners) },
                sinceMs = holder?.sinceMs,
            )
        }

/**
 * The approved [landmarks] now, with their holders from the claim log [state]: only those the log was replayed with
 * ([ClaimState.landmarkIds]), so one approved in the last sync shows once its holder is known, never grey before.
 */
fun liveLandmarks(
    state: ClaimState,
    landmarks: List<LandmarkDto>,
    owners: Owners,
): List<LandmarkUi> =
    buildLandmarks(landmarks.filter { it.id in state.landmarkIds }, owners) { state.landmarkHolders[it.id] }
