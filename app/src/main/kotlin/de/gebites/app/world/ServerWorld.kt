package de.gebites.app.world

import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.Geo
import de.gebites.core.story.ClaimFacts
import de.gebites.core.territory.LandmarkHolder
import org.locationtech.jts.geom.MultiPolygon

/**
 * The world as the server last told it: what the claims did (the [ClaimFacts] it extends; the claims come without
 * their land), the [lands] now, who holds each approved landmark ([landmarkHolders], by id) of [landmarks], and my
 * land [lost] in the last week. Nothing here is worked out on the phone.
 */
class ServerWorld(
    /** The claims as told, without the rest: what the next world can share. */
    val facts: ClaimFacts,
    val lands: LandMap = LandMap.EMPTY,
    val landmarkHolders: Map<String, LandmarkHolder> = emptyMap(),
    /** The approved landmarks and pending proposals, as [landmarkHolders] knows them. */
    val landmarks: List<LandmarkDto> = emptyList(),
    val players: List<PlayerDto> = emptyList(),
    val lost: MultiPolygon = Geo.EMPTY,
    /** My join requests, incoming and outgoing. */
    val joinRequests: List<JoinRequestDto> = emptyList(),
    /** Whether the server told anything yet: a phone that just joined knows nothing until its first sync. */
    val known: Boolean = true,
) : ClaimFacts(facts) {
    /** The approved landmarks whose holders are known; one approved since the last sync is not among them. */
    val landmarkIds: Set<String> = landmarks.filter { it.approvedAtMs != null }.mapTo(HashSet()) { it.id }

    /** The seq of the last claim, 0 with none. */
    val lastSeq: Long get() = claims.lastOrNull()?.seq ?: 0

    /** The seq of the last link event, 0 with none. */
    val lastLinkSeq: Long get() = links.lastOrNull()?.seq ?: 0

    override fun sharedOfRoot(root: Long): Double = facts.sharedOfRoot(root)

    override fun areaOfGroup(root: Long): Double? = facts.areaOfGroup(root)

    override fun overlapOf(request: JoinRequestDto): Double = facts.overlapOf(request)

    companion object {
        /** Before the first sync. */
        val UNKNOWN = ServerWorld(EMPTY, known = false)
    }
}
