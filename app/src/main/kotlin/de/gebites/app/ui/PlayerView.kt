package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.OwnerSet
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon

/**
 * A player tapped on the map or in the leaderboard: their land now ([landKeys], the owner sets they are in, solo and
 * shared, as [OwnerSet.key]; [heldM2] in all), their runs that claimed land ([runs], newest first), and the run
 * selected in the list ([selectedSeq]) with [selection], the part of its land the player still holds. [frame] is what
 * the camera frames: the selected run's land, else all their land; null leaves the camera.
 */
@Immutable
data class PlayerViewUi(
    val player: OwnerUi,
    val heldM2: Double,
    val landKeys: List<String>,
    val runs: List<PlayerRunUi>,
    val selectedSeq: Long? = null,
    val selection: MultiPolygon = Geo.EMPTY,
    val frame: MapFrame? = null,
)

/**
 * One run of the player that claimed land: when its claim was accepted, the claim's area, whom it took land from
 * (most first) and, for a run run together, the partners who share its land.
 */
@Immutable
data class PlayerRunUi(
    val seq: Long,
    val atMs: Long,
    val claimM2: Double,
    val takenFrom: List<OwnerUi>,
    val sharedWith: List<OwnerUi>,
)

/**
 * Where the camera goes: [bounds] (west, south, east, north). A new [key] frames again, the same key not (a sync
 * that changes the land leaves the camera where the player put it).
 */
@Immutable
data class MapFrame(
    val key: String,
    val bounds: List<Double>,
)

/**
 * The player view of [playerId] from the claim log: the land they hold now (co-owned land included), and their own
 * claims that count (deleted runs left out), newest first. Each runner of a group run together has a claim of their
 * own, so a shared run shows in each partner's list once, with the others as partners. [selectedSeq] selects one of them ([taps] counts the
 * taps on it, so tapping it again frames it again); a seq not among them selects nothing.
 */
fun buildPlayerView(
    playerId: String,
    claims: ClaimState,
    owners: Owners,
    selectedSeq: Long? = null,
    taps: Int = 0,
): PlayerViewUi {
    val held = claims.territory.byOwner.filterKeys { playerId in it }
    val runs =
        claims.claims
            .filter { it.playerId == playerId && !it.retracted && it.seq !in claims.retracted }
            .mapNotNull { c -> claims.effects[c.seq]?.let { c to it } }
            .sortedByDescending { (c, _) -> c.seq }
            .map { (c, effect) ->
                PlayerRunUi(
                    seq = c.seq,
                    atMs = c.acceptedAtMs,
                    claimM2 = effect.claimM2,
                    takenFrom =
                        effect.takenFrom.entries
                            .filter { it.key != playerId }
                            .sortedByDescending { it.value }
                            .map { owners.resolve(it.key) },
                    sharedWith = partnersOf(c.seq, playerId, claims).map(owners::resolve),
                )
            }
    val selected = selectedSeq?.takeIf { seq -> runs.any { it.seq == seq } }?.let(claims.claimsBySeq::get)
    val claimLand = selected?.let { GeoCodec.fromCoords(it.coordinates) }
    val frame =
        if (selected != null && claimLand != null) {
            boundsOf(listOf(claimLand))?.let { MapFrame("run:${selected.seq}:$taps", it) }
        } else {
            boundsOf(held.values.toList())?.let { MapFrame("player:$playerId", it) }
        }
    return PlayerViewUi(
        player = owners.resolve(playerId),
        heldM2 = claims.territory.areaM2(playerId),
        landKeys = held.keys.map { it.key },
        runs = runs,
        selectedSeq = selected?.seq,
        selection = if (claimLand != null) heldPart(claimLand, held.values) else Geo.EMPTY,
        frame = frame,
    )
}

/** The other players of the group [seq] belongs to (it run together with theirs), by id; none for a run run alone. */
private fun partnersOf(
    seq: Long,
    playerId: String,
    claims: ClaimState,
): List<String> {
    val root = claims.rootOf(seq)
    val group = listOf(root) + claims.groups[root].orEmpty()
    if (group.size < 2) return emptyList()
    return group
        .mapNotNull { claims.claimsBySeq[it]?.playerId }
        .filter { it != playerId }
        .distinct()
        .sorted()
}

/** The part of [claimLand] within the player's [held] land (solo and shared); empty when the overlay fails. */
private fun heldPart(
    claimLand: MultiPolygon,
    held: Collection<MultiPolygon>,
): MultiPolygon {
    val envelope = claimLand.envelopeInternal
    val parts =
        held
            .filter { it.envelopeInternal.intersects(envelope) }
            .mapNotNull { land -> runCatching { Geo.intersection(claimLand, land) }.getOrNull() }
    return runCatching { Geo.unionAll(parts) }.getOrDefault(Geo.EMPTY)
}

/** The bounds (west, south, east, north) of [lands], null when all are empty. */
private fun boundsOf(lands: List<MultiPolygon>): List<Double>? {
    val env = Envelope()
    lands.forEach { env.expandToInclude(it.envelopeInternal) }
    return if (env.isNull) null else listOf(env.minX, env.minY, env.maxX, env.maxY)
}

/**
 * The player a badge on the map stands for: the owner of solo land, by the badge's [key] (see [OwnerSet.key]); null
 * for no badge and for co-owned land (its badge is the group's, so a tap tells the land's story as before).
 */
fun badgePlayer(key: String?): String? = key?.takeIf { it.isNotEmpty() && OwnerSet.SEPARATOR !in it }
