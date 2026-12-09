package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.notify.TakenNotices
import de.gebites.app.run.ClaimState
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.OwnerSet
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon

/**
 * A player tapped on the map or in the leaderboard: their land now ([landKeys], the owner sets they are in, solo and
 * shared, as [OwnerSet.key]; [heldM2] in all), their runs that claimed land and the land others took from them
 * ([entries], newest first), and the entry selected in the list ([selectedSeq]): for a run its whole land ([focus], its
 * claim and that of its closing by hand, as its own detail shows it), for a loss the land it took from them
 * ([selection]). [frame] is what the camera frames: the selected entry's land (a run's whole [focus], a loss's taking
 * claims), else all their land; null leaves the camera. [trackRun] is the run whose track the map draws for the
 * selected entry (the run itself, or for a loss the taking run), [track] that track once loaded.
 */
@Immutable
data class PlayerViewUi(
    val player: OwnerUi,
    val heldM2: Double,
    val landKeys: List<String>,
    val entries: List<PlayerEntryUi>,
    val selectedSeq: Long? = null,
    val selection: MultiPolygon = Geo.EMPTY,
    val focus: MultiPolygon = Geo.EMPTY,
    val frame: MapFrame? = null,
    val trackRun: PlayerTrackRun? = null,
    val track: PlayerTrackUi? = null,
) {
    /**
     * The owner set keys of the land the map keeps bright: the player's land, none while a run is selected (its
     * [focus] stands out over all other land dimmed, as in a run's detail).
     */
    val brightKeys: List<String> get() = if (focus.isEmpty) landKeys else emptyList()
}

/** A row of the player view's list: a claim, by [seq] (the list's key), accepted at [atMs]. */
sealed interface PlayerEntryUi {
    val seq: Long
    val atMs: Long
}

/**
 * One run of the player that claimed land: when its claim was accepted, the claim's area, whom it took land from
 * (most first) and, for a run run together, the partners who share its land.
 */
@Immutable
data class PlayerRunUi(
    override val seq: Long,
    override val atMs: Long,
    val claimM2: Double,
    val takenFrom: List<OwnerUi>,
    val sharedWith: List<OwnerUi>,
    /** The claim closed a run's loop by hand (rule 21): its own row, with its own time and land. */
    val closedByHand: Boolean = false,
) : PlayerEntryUi

/**
 * Land others took from the player: one run of [takers] (a run run together counts once, at its first claim [seq]),
 * [takenM2] in all, taken by its claims [claimSeqs].
 */
@Immutable
data class PlayerLossUi(
    override val seq: Long,
    override val atMs: Long,
    val takenM2: Double,
    val takers: List<OwnerUi>,
    val claimSeqs: List<Long>,
) : PlayerEntryUi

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
 * The player view of [playerId] from the claim log: the land they hold now (co-owned land included), their own claims
 * that count (deleted runs left out) and the runs of others that took land from them, newest first. Each runner of a
 * group run together has a claim of their own, so a shared run shows in each partner's list once, with the others as
 * partners. [selectedSeq] selects one of them ([taps] counts the taps on it, so tapping it again frames it again); a
 * seq not among them selects nothing.
 */
fun buildPlayerView(
    playerId: String,
    claims: ClaimState,
    owners: Owners,
    selectedSeq: Long? = null,
    taps: Int = 0,
): PlayerViewUi {
    val held = claims.territory.byOwner.filterKeys { playerId in it }
    val counted = claims.claims.filter { !it.retracted && it.seq !in claims.retracted }
    val runs =
        counted
            .filter { it.playerId == playerId }
            .mapNotNull { c -> claims.effects[c.seq]?.let { c to it } }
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
                    closedByHand = c.closing,
                )
            }
    val entries = (runs + lossesOf(playerId, counted, claims, owners)).sortedByDescending { it.seq }
    val selected = selectedSeq?.let { seq -> entries.firstOrNull { it.seq == seq } }
    val seqs = if (selected is PlayerLossUi) selected.claimSeqs else listOfNotNull(selected?.seq)
    val claimLands = seqs.mapNotNull { claims.claimsBySeq[it] }.map { it.seq to GeoCodec.fromCoords(it.coordinates) }
    val selection = if (selected is PlayerLossUi) takenPart(playerId, claimLands, claims) else Geo.EMPTY
    val focus = if (selected is PlayerRunUi) runLandOf(selected.seq, claims) else Geo.EMPTY
    // A run frames its whole land (with its closing by hand, from either row), a loss the claims that took it
    val framed = if (focus.isEmpty) claimLands.map { it.second } else listOf(focus)
    val frame =
        if (selected != null && framed.isNotEmpty()) {
            boundsOf(framed)?.let { MapFrame("run:${selected.seq}:$taps", it) }
        } else {
            boundsOf(held.values.toList())?.let { MapFrame("player:$playerId", it) }
        }
    return PlayerViewUi(
        player = owners.resolve(playerId),
        heldM2 = claims.territory.areaM2(playerId),
        landKeys = held.keys.map { it.key },
        entries = entries,
        selectedSeq = selected?.seq,
        selection = selection,
        focus = focus,
        frame = frame,
        trackRun = selected?.let { trackRunOf(it.seq, claims, owners) },
    )
}

/**
 * The run of claim [seq] (a run's row, or a loss's first taking claim) whose track the map draws, in its runner's
 * colour; closed when a claim that counts closes its loop by hand. Joint runs: the tapped run's own track. Cheap: no
 * geometry, so the track can load without waiting for the view.
 */
fun trackRunOf(
    seq: Long,
    claims: ClaimState,
    owners: Owners,
): PlayerTrackRun? {
    val claim = claims.claimsBySeq[seq] ?: return null
    val closed =
        claims.claims.any { it.closing && it.runId == claim.runId && !it.retracted && it.seq !in claims.retracted }
    return PlayerTrackRun(claim.runId, claim.playerId, owners.resolve(claim.playerId).colorIndex, closed)
}

/**
 * The whole land of the run of claim [seq] (its claim row or its closing row): the runner's claims of that run that
 * count, its claim and that of its closing by hand, as the run's own detail shows it; empty when the overlay fails.
 */
private fun runLandOf(
    seq: Long,
    claims: ClaimState,
): MultiPolygon {
    val claim = claims.claimsBySeq[seq] ?: return Geo.EMPTY
    val lands =
        claims.claims
            .filter { it.runId == claim.runId && it.playerId == claim.playerId }
            .filter { !it.retracted && it.seq !in claims.retracted }
            .map { GeoCodec.fromCoords(it.coordinates) }
    return runCatching { Geo.unionAll(lands) }.getOrDefault(Geo.EMPTY)
}

/**
 * The runs of others among the [counted] claims that took land from [playerId], by group (a run run together once,
 * with all its runners):
 * claims [playerId] co-owns do not count, and a run's total under [TakenNotices.MIN_M2] (a sliver along a border) is
 * left out, as for the notifications.
 */
private fun lossesOf(
    playerId: String,
    counted: List<ClaimDto>,
    claims: ClaimState,
    owners: Owners,
): List<PlayerLossUi> =
    counted
        .mapNotNull { c ->
            val effect = claims.effects[c.seq] ?: return@mapNotNull null
            if (effect.playerId == playerId || playerId in effect.owners) return@mapNotNull null
            val m2 = effect.takenFrom[playerId] ?: return@mapNotNull null
            Triple(c, effect, m2)
        }.groupBy { (c, _, _) -> claims.rootOf(c.seq) }
        .mapNotNull { (root, members) ->
            val total = members.sumOf { it.third }
            if (total < TakenNotices.MIN_M2) return@mapNotNull null
            val first = members.minBy { it.first.seq }.first
            PlayerLossUi(
                seq = first.seq,
                atMs = first.acceptedAtMs,
                takenM2 = total,
                // Everyone who ran it, also those whose own claim of the group took nothing
                takers =
                    (members.flatMap { it.second.owners } + partnersOf(root, playerId, claims))
                        .distinct()
                        .sorted()
                        .map(owners::resolve),
                claimSeqs = members.map { it.first.seq }.sorted(),
            )
        }

/**
 * What the claims [claimLands] (seq to land) took from [playerId]: each claim's land within the player's land just
 * before it (from the history); empty when the history does not have them or the overlay fails.
 */
private fun takenPart(
    playerId: String,
    claimLands: List<Pair<Long, MultiPolygon>>,
    claims: ClaimState,
): MultiPolygon {
    val parts =
        claimLands.flatMap { (seq, land) ->
            val index = claims.history.indexOf(seq)
            if (index < 0) return@flatMap emptyList()
            val before =
                claims.history
                    .territoryAt(index)
                    .byOwner
                    .filterKeys { playerId in it }
                    .values
            listOf(heldPart(land, before))
        }
    return runCatching { Geo.unionAll(parts) }.getOrDefault(Geo.EMPTY)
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
