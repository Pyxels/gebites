package de.gebites.core.landmark

import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.NearPoint
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import org.locationtech.jts.geom.MultiPolygon

/**
 * Which photo a landmark shows (rules 38 to 40), the same on the phone, the server and (through the server) the web
 * app. A holding of a landmark is its holder (one player, or co-owners together) since [LandmarkHolder.sinceMs]; a
 * photo change ([LandmarkPhotoDto]) belongs to the holding that covers its time and has its player among the holders.
 * The newest change of a holding wins: a picture shows, a removal shows none. Ties in time go to the later change in
 * the list (the server keeps them in the order it took them). Since holdings come from the replayed log, disputes,
 * joins and deletions move photos with the holdings they move. Pure.
 */
object LandmarkPhotos {
    /**
     * The change of [photos] that decides the photo of [holder]'s holding as of [atMs] (default: all of them), or null
     * when none does: then the holding has no photo. The holding must still last at [atMs] (as [holder] is the holder
     * now, or the holder of a past moment [atMs]).
     */
    fun deciding(
        photos: List<LandmarkPhotoDto>,
        holder: LandmarkHolder?,
        atMs: Long = Long.MAX_VALUE,
    ): LandmarkPhotoDto? {
        if (holder == null) return null
        var best: LandmarkPhotoDto? = null
        for (p in photos) {
            if (p.atMs < holder.sinceMs || p.atMs > atMs || p.playerId !in holder.owners) continue
            if (best == null || p.atMs >= best.atMs) best = p
        }
        return best
    }

    /** The picture id [holder]'s holding shows as of [atMs] (see [deciding]); null for none. */
    fun shown(
        photos: List<LandmarkPhotoDto>,
        holder: LandmarkHolder?,
        atMs: Long = Long.MAX_VALUE,
    ): String? = deciding(photos, holder, atMs)?.pictureId

    /** [shown] for landmark [l]. */
    fun shown(
        l: LandmarkDto,
        holder: LandmarkHolder?,
        atMs: Long = Long.MAX_VALUE,
    ): String? = shown(l.photos, holder, atMs)

    /**
     * The landmark of [landmarks] picture [pictureId] is of, and the id of the player who added it: whoever sent it, as
     * nobody else can use it again (rule 40). Null for a picture there is not (any more).
     */
    fun added(
        landmarks: Collection<LandmarkDto>,
        pictureId: String,
    ): Pair<LandmarkDto, String>? =
        landmarks.firstNotNullOfOrNull { l ->
            l.photos.firstOrNull { it.id == pictureId && it.pictureId == pictureId }?.let { l to it.playerId }
        }

    /** Whether [playerId] may change [l]'s photo now: they are among its holders ([holder] now). */
    fun mayChange(
        playerId: String,
        holder: LandmarkHolder?,
    ): Boolean = holder != null && playerId in holder.owners

    /**
     * The picture [playerId] may use again on [l] (rule 40): their newest picture of it from an earlier holding (a
     * change before [holder]'s holding began) that still exists, unless the holding shows it already; null for none. A
     * removed picture is gone from every change, so only changes with a picture count.
     */
    fun reusable(
        l: LandmarkDto,
        playerId: String,
        holder: LandmarkHolder?,
    ): String? {
        val since = holder?.sinceMs ?: Long.MAX_VALUE
        val newest =
            l.photos
                .filter { it.playerId == playerId && it.pictureId != null && it.atMs < since }
                .reduceOrNull { a, b -> if (b.atMs >= a.atMs) b else a }
                ?.pictureId
        return newest?.takeUnless { it == shown(l, holder) }
    }

    /**
     * The landmarks of [landmarks] a run's [land] holds now for [playerId] (rule 38, the run detail's photos): the
     * player is among their holders ([holders] now), and their holders' land within [LANDMARK_REACH_M] of the point
     * ([byOwner] now) is land this run claimed, so a landmark held through a later run elsewhere does not count. Ids,
     * oldest approved first.
     */
    fun heldThrough(
        land: MultiPolygon,
        playerId: String,
        byOwner: Map<OwnerSet, MultiPolygon>,
        holders: Map<String, LandmarkHolder>,
        landmarks: Collection<LandmarkDto>,
    ): List<String> {
        if (land.isEmpty) return emptyList()
        val envelope = land.envelopeInternal
        return landmarks
            .filter { l ->
                val holder = holders[l.id]
                val held = holder?.let { byOwner[it.owners] }
                if (holder == null || playerId !in holder.owners || held == null) return@filter false
                val near = NearPoint(l.lon, l.lat, LANDMARK_REACH_M)
                if (!near.envelope.intersects(envelope)) return@filter false
                val ofRun = Geo.intersection(land, held)
                !ofRun.isEmpty && near.distanceM(ofRun) != null
            }.sortedWith(compareBy<LandmarkDto>({ it.approvedAtMs }, { it.id }))
            .map { it.id }
    }
}
