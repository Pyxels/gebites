package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.world.ServerWorld
import de.gebites.core.PlayerColor
import de.gebites.core.api.LandmarkDto
import de.gebites.core.landmark.LandmarkIcons
import de.gebites.core.landmark.LandmarkPhotos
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
    /** The photo of the holding (rule 38); null for none. */
    val photo: LandmarkPhotoUi? = null,
    /** I hold it now, so I may add, replace or remove its photo. */
    val mayChangePhoto: Boolean = false,
    /** My last picture of it to use again (rule 40), when there is one and it is not the one shown. */
    val reusablePhoto: String? = null,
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

/**
 * A holding's photo as a card shows it: the picture [pictureId] on the server, or the [localPath] of one this phone
 * still has to send. [by] names who set it on co-owned land ("by Y"), null on land held alone. [mine]: I added it, so
 * others react to it and I do not (rule 47).
 */
@Immutable
data class LandmarkPhotoUi(
    val pictureId: String? = null,
    val localPath: String? = null,
    val by: OwnerUi? = null,
    val mine: Boolean = false,
)

/**
 * A photo change of mine waiting for the sync, as the cards show it at once: the picture [pictureId] used again, a
 * new one at [localPath], or neither (removed).
 */
data class PendingPhoto(
    val landmarkId: String,
    val pictureId: String? = null,
    val localPath: String? = null,
)

/** The icon shown for the icon name [name]: itself when the app knows it, else [FALLBACK_LANDMARK_ICON]. */
fun landmarkIcon(name: String): String = if (LandmarkIcons.isKnown(name)) name else FALLBACK_LANDMARK_ICON

/**
 * The approved ones of [landmarks] as shown, oldest approval first, each with its holder by [holderOf] (null: nobody)
 * and the names and colours of [owners]. In history [atMs] is the time shown: only the landmarks approved by its
 * minute show (a landmark counts from the minute of its approval). Pending and expired proposals do not show.
 * [photosAtMs] is the time their photos are as of (default [atMs]; history's frames, which filter the landmarks
 * themselves, give it alone).
 */
fun buildLandmarks(
    landmarks: List<LandmarkDto>,
    owners: Owners,
    atMs: Long? = null,
    pending: Map<String, PendingPhoto> = emptyMap(),
    photosAtMs: Long? = atMs,
    holderOf: (LandmarkDto) -> LandmarkHolder?,
): List<LandmarkUi> =
    landmarks
        .filter { l -> l.approvedAtMs?.let { atMs == null || floorMinute(it) <= atMs } == true }
        .sortedWith(compareBy<LandmarkDto>({ it.approvedAtMs }, { it.id }))
        .map { l ->
            val holder = holderOf(l)
            val me = owners.meId
            // Only now: in history nothing changes
            val mine = atMs == null && photosAtMs == null && me != null && LandmarkPhotos.mayChange(me, holder)
            LandmarkUi(
                id = l.id,
                name = l.name,
                icon = landmarkIcon(l.icon),
                lon = l.lon,
                lat = l.lat,
                proposer = owners.resolve(l.proposedBy),
                holder = holder?.let { owners.resolveGroup(it.owners) },
                sinceMs = holder?.sinceMs,
                photo = photoOf(l, holder, owners, photosAtMs, pending[l.id]?.takeIf { mine }),
                mayChangePhoto = mine,
                reusablePhoto = if (mine) LandmarkPhotos.reusable(l, me!!, holder) else null,
            )
        }

/**
 * The photo [holder]'s holding of [l] shows at [atMs] (null: now), with who set it on co-owned land; a change of mine
 * still waiting ([pending]) shows instead.
 */
private fun photoOf(
    l: LandmarkDto,
    holder: LandmarkHolder?,
    owners: Owners,
    atMs: Long?,
    pending: PendingPhoto?,
): LandmarkPhotoUi? {
    val coOwned = holder?.owners?.isSolo == false
    if (pending != null) {
        if (pending.pictureId == null && pending.localPath == null) return null
        return LandmarkPhotoUi(
            pending.pictureId,
            pending.localPath,
            owners.meId?.let(owners::resolve)?.takeIf { coOwned },
            mine = true,
        )
    }
    // As the server's history frames decide it (the web app's): the changes up to the moment shown
    val change = LandmarkPhotos.deciding(l.photos, holder, atMs ?: Long.MAX_VALUE) ?: return null
    val picture = change.pictureId ?: return null
    return LandmarkPhotoUi(
        picture,
        by = owners.resolve(change.playerId).takeIf { coOwned },
        mine = change.playerId == owners.meId,
    )
}

/**
 * The approved [landmarks] now, with their holders from the world [state]: only those the server told the holder of
 * ([ServerWorld.landmarkIds]), so one approved in the last sync shows once its holder is known, never grey before.
 */
fun liveLandmarks(
    state: ServerWorld,
    landmarks: List<LandmarkDto>,
    owners: Owners,
    pending: Map<String, PendingPhoto> = emptyMap(),
): List<LandmarkUi> =
    buildLandmarks(landmarks.filter { it.id in state.landmarkIds }, owners, pending = pending) {
        state.landmarkHolders[it.id]
    }
