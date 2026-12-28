package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.world.ServerWorld
import de.gebites.core.api.PlayerViewDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.LandGeometry
import de.gebites.core.story.ClaimFacts
import de.gebites.core.story.PlayerLoss
import de.gebites.core.story.PlayerRun
import de.gebites.core.story.boundsOf
import de.gebites.core.story.playerEntriesOf
import de.gebites.core.territory.OwnerSet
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
 * The player view of [playerId] from the world [claims]: the land they hold now (co-owned land included), their own claims
 * that count (deleted runs left out) and the runs of others that took land from them, newest first. Each runner of a
 * group run together has a claim of their own, so a shared run shows in each partner's list once, with the others as
 * partners. [selectedSeq] selects one of them ([taps] counts the taps on it, so tapping it again frames it again); a
 * seq not among them selects nothing. The land of the one selected only the server knows: it comes with [told], its
 * answer for that seq (null until then, and offline).
 */
fun buildPlayerView(
    playerId: String,
    claims: ServerWorld,
    owners: Owners,
    selectedSeq: Long? = null,
    taps: Int = 0,
    told: PlayerViewDto? = null,
): PlayerViewUi {
    val held = claims.lands.lands.filter { playerId in it.owners }
    val entries =
        playerEntriesOf(playerId, claims).map { e ->
            when (e) {
                is PlayerRun -> {
                    PlayerRunUi(
                        seq = e.seq,
                        atMs = e.atMs,
                        claimM2 = e.claimM2,
                        takenFrom = e.takenFrom.map(owners::resolve),
                        sharedWith = e.sharedWith.map(owners::resolve),
                        closedByHand = e.closedByHand,
                    )
                }

                is PlayerLoss -> {
                    PlayerLossUi(e.seq, e.atMs, e.takenM2, e.takers.map(owners::resolve), e.claimSeqs)
                }
            }
        }
    val selected = selectedSeq?.let { seq -> entries.firstOrNull { it.seq == seq } }
    val land = told?.takeIf { selected != null && it.selectedSeq == selected.seq && it.playerId == playerId }
    val frame =
        when {
            // Until the answer is there the camera stays where it is
            selected != null && land == null -> {
                null
            }

            else -> {
                land?.frame?.let { MapFrame("run:${selected?.seq}:$taps", it) }
                    ?: boundsOf(held.map { it.land })?.let { MapFrame("player:$playerId", it) }
            }
        }
    return PlayerViewUi(
        player = owners.resolve(playerId),
        heldM2 = claims.lands.areaM2(playerId),
        landKeys = held.map { it.owners.key }.distinct(),
        entries = entries,
        selectedSeq = selected?.seq,
        selection = land?.let { LandGeometry.of(it.selection) } ?: Geo.EMPTY,
        focus = land?.let { LandGeometry.of(it.focus) } ?: Geo.EMPTY,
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
    claims: ClaimFacts,
    owners: Owners,
): PlayerTrackRun? {
    val claim = claims.claimsBySeq[seq] ?: return null
    val closed =
        claims.claims.any { it.closing && it.runId == claim.runId && !it.retracted && it.seq !in claims.retracted }
    return PlayerTrackRun(claim.runId, claim.playerId, owners.resolve(claim.playerId).colorIndex, closed)
}

/**
 * The player a badge on the map stands for: the owner of solo land, by the badge's [key] (see [OwnerSet.key]); null
 * for no badge and for co-owned land (its badge is the group's, so a tap tells the land's story as before).
 */
fun badgePlayer(key: String?): String? = key?.takeIf { it.isNotEmpty() && OwnerSet.SEPARATOR !in it }
