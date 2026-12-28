package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.OwnerSet
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon

/** Below this, land taken is noise (a sliver along a shared border) and would show as "0.00 ha". */
const val MIN_TAKEN_M2 = 100.0

/** A row of a player's story, by the claim [seq] (the list's key), accepted at [atMs]. */
sealed interface PlayerEntry {
    val seq: Long
    val atMs: Long
}

/**
 * One run of the player that claimed land: when its claim was accepted, the claim's area, whom it took land from
 * (player ids, most first) and, for a run run together, the partners who share its land (player ids, sorted).
 */
data class PlayerRun(
    override val seq: Long,
    override val atMs: Long,
    val claimM2: Double,
    val takenFrom: List<String>,
    val sharedWith: List<String>,
    /** The claim closed a run's loop by hand (rule 21): its own row, with its own time and land. */
    val closedByHand: Boolean = false,
) : PlayerEntry

/**
 * Land others took from the player: one run of [takers] (player ids, sorted; a run run together counts once, at its
 * first claim [seq]), [takenM2] in all, taken by its claims [claimSeqs].
 */
data class PlayerLoss(
    override val seq: Long,
    override val atMs: Long,
    val takenM2: Double,
    val takers: List<String>,
    val claimSeqs: List<Long>,
) : PlayerEntry

/**
 * A player as the claim log tells it: their land now ([land], the owner sets they are in, solo and shared; [heldM2] in
 * all), their runs that claimed land and the land others took from them ([entries], newest first), and the entry
 * [selected]: for a run its whole land ([focus], its claim and that of its closing by hand), for a loss the land it
 * took from them ([selection]). [frame] is what to frame (west, south, east, north): the selected entry's land (a
 * run's whole [focus], a loss's taking claims), else all their land; null when there is none. [frameSelected] tells
 * which of the two it is.
 */
data class PlayerStory(
    val playerId: String,
    val heldM2: Double,
    val land: List<OwnerSet>,
    val entries: List<PlayerEntry>,
    val selected: PlayerEntry? = null,
    val selection: MultiPolygon = Geo.EMPTY,
    val focus: MultiPolygon = Geo.EMPTY,
    val frame: List<Double>? = null,
    val frameSelected: Boolean = false,
)

/**
 * The story of [playerId] from the claim log: the land they hold now (co-owned land included), their own claims that
 * count (deleted runs left out) and the runs of others that took land from them, newest first. Each runner of a group
 * run together has a claim of their own, so a shared run shows in each partner's list once, with the others as
 * partners. [selectedSeq] selects one of them; a seq not among them selects nothing.
 */
fun playerStoryOf(
    playerId: String,
    claims: ClaimState,
    selectedSeq: Long? = null,
): PlayerStory {
    val held = claims.territory.byOwner.filterKeys { playerId in it }
    val entries = playerEntriesOf(playerId, claims)
    val selected = selectedSeq?.let { seq -> entries.firstOrNull { it.seq == seq } }
    val seqs = if (selected is PlayerLoss) selected.claimSeqs else listOfNotNull(selected?.seq)
    val claimLands = seqs.mapNotNull { claims.claimsBySeq[it] }.map { it.seq to GeoCodec.fromCoords(it.coordinates) }
    val selection = if (selected is PlayerLoss) takenPart(playerId, claimLands, claims) else Geo.EMPTY
    val focus = if (selected is PlayerRun) wholeRunLandOf(selected.seq, claims) else Geo.EMPTY
    // A run frames its whole land (with its closing by hand, from either row), a loss the claims that took it
    val framed = if (focus.isEmpty) claimLands.map { it.second } else listOf(focus)
    val frameSelected = selected != null && framed.isNotEmpty()
    return PlayerStory(
        playerId = playerId,
        heldM2 = claims.territory.areaM2(playerId),
        land = held.keys.toList(),
        entries = entries,
        selected = selected,
        selection = selection,
        focus = focus,
        frame = if (frameSelected) boundsOf(framed) else boundsOf(held.values.toList()),
        frameSelected = frameSelected,
    )
}

/**
 * The runs of [playerId] that claimed land and the land others took from them, newest first (see [playerStoryOf]);
 * needs no land, so the phone lists them from the facts it holds.
 */
fun playerEntriesOf(
    playerId: String,
    claims: ClaimFacts,
): List<PlayerEntry> {
    val counted = claims.claims.filter { claims.counts(it) }
    val runs =
        counted
            .filter { it.playerId == playerId }
            .mapNotNull { c -> claims.effects[c.seq]?.let { c to it } }
            .map { (c, effect) ->
                PlayerRun(
                    seq = c.seq,
                    atMs = c.acceptedAtMs,
                    claimM2 = effect.claimM2,
                    takenFrom =
                        effect.takenFrom.entries
                            .filter { it.key != playerId }
                            .sortedByDescending { it.value }
                            .map { it.key },
                    sharedWith = partnersOf(c.seq, playerId, claims),
                    closedByHand = c.closing,
                )
            }
    return (runs + lossesOf(playerId, counted, claims)).sortedByDescending { it.seq }
}

/**
 * The whole land of the run of claim [seq] (its claim row or its closing row): the runner's claims of that run that
 * count, its claim and that of its closing by hand, as the run's own detail shows it; empty when the overlay fails.
 */
fun wholeRunLandOf(
    seq: Long,
    claims: ClaimState,
): MultiPolygon {
    val claim = claims.claimsBySeq[seq] ?: return Geo.EMPTY
    val lands =
        claims.claims
            .filter { it.runId == claim.runId && it.playerId == claim.playerId }
            .filter { claims.counts(it) }
            .map { GeoCodec.fromCoords(it.coordinates) }
    return runCatching { Geo.unionAll(lands) }.getOrDefault(Geo.EMPTY)
}

/**
 * The runs of others among the [counted] claims that took land from [playerId], by group (a run run together once,
 * with all its runners): claims [playerId] co-owns do not count, and a run's total under [MIN_TAKEN_M2] (a sliver
 * along a border) is left out, as for the notifications.
 */
private fun lossesOf(
    playerId: String,
    counted: List<ClaimDto>,
    claims: ClaimFacts,
): List<PlayerLoss> =
    counted
        .mapNotNull { c ->
            val effect = claims.effects[c.seq] ?: return@mapNotNull null
            if (effect.playerId == playerId || playerId in effect.owners) return@mapNotNull null
            val m2 = effect.takenFrom[playerId] ?: return@mapNotNull null
            Triple(c, effect, m2)
        }.groupBy { (c, _, _) -> claims.rootOf(c.seq) }
        .mapNotNull { (root, members) ->
            val total = members.sumOf { it.third }
            if (total < MIN_TAKEN_M2) return@mapNotNull null
            val first = members.minBy { it.first.seq }.first
            PlayerLoss(
                seq = first.seq,
                atMs = first.acceptedAtMs,
                takenM2 = total,
                // Everyone who ran it, also those whose own claim of the group took nothing
                takers =
                    (
                        members.flatMap { it.second.owners } +
                            partnersOf(
                                root,
                                playerId,
                                claims,
                            )
                    ).distinct().sorted(),
                claimSeqs = members.map { it.first.seq }.sorted(),
            )
        }

/** What the claims [seqs] took from [playerId] (see [takenPart]): the land a notice of land taken shows. */
fun takenLandOf(
    playerId: String,
    seqs: Collection<Long>,
    claims: ClaimState,
): MultiPolygon =
    takenPart(
        playerId,
        seqs.mapNotNull { claims.claimsBySeq[it] }.map { it.seq to GeoCodec.fromCoords(it.coordinates) },
        claims,
    )

/**
 * What the claims [claimLands] (seq to land) took from [playerId]: each claim's land within the player's land just
 * before it (from the history); empty when the history does not have them or the overlay fails.
 */
private fun takenPart(
    playerId: String,
    claimLands: List<Pair<Long, MultiPolygon>>,
    claims: ClaimState,
): MultiPolygon {
    // Oldest first, so the land goes through the history once and not from a checkpoint for every claim
    val cursor = claims.history.cursor()
    val parts =
        claimLands
            .map { (seq, land) -> claims.history.indexOf(seq) to land }
            .filter { (index, _) -> index >= 0 }
            .sortedBy { (index, _) -> index }
            .map { (index, land) ->
                cursor.seek(index)
                while (cursor.step()) Unit
                heldPart(land, cursor.byOwner.filterKeys { playerId in it }.values)
            }
    return runCatching { Geo.unionAll(parts) }.getOrDefault(Geo.EMPTY)
}

/** The other players of the group [seq] belongs to (it run together with theirs), by id; none for a run run alone. */
private fun partnersOf(
    seq: Long,
    playerId: String,
    claims: ClaimFacts,
): List<String> {
    val group = groupOf(claims, seq)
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
fun boundsOf(lands: List<MultiPolygon>): List<Double>? {
    val env = Envelope()
    lands.forEach { env.expandToInclude(it.envelopeInternal) }
    return if (env.isNull) null else listOf(env.minX, env.minY, env.maxX, env.maxY)
}
