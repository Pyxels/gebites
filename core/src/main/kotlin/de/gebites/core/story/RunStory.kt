package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.DisputeWindow
import de.gebites.core.joint.LinkEvents
import de.gebites.core.score.StealBonus
import de.gebites.core.territory.WorldHistory
import org.locationtech.jts.geom.MultiPolygon

/** What the closing claim [seq] of a run closed by hand (rule 21) did: [claimM2] is the land the line back added. */
data class ClosingFacts(
    val seq: Long,
    val claimM2: Double,
    /** New land, land taken from others included. */
    val gainedM2: Double,
    /** Player id to the land taken from them. */
    val takenFrom: Map<String, Double> = emptyMap(),
)

/**
 * "We didn't run together" with [partners] (player ids, in the order given): it voids the link of claim [seq] (see
 * [disputeTarget]), possible while [disputable]. Afterwards [keeper] holds the land the runs have in common, when that
 * is one runner (see [overlapKeeper]).
 */
data class Dispute(
    val seq: Long,
    val partners: List<String>,
    val keeper: String?,
    val disputable: Boolean,
)

/**
 * A run as the claim log tells it, seen by a player: its [runner], its own claim [seq] (null when only its closing by
 * hand counts) and what its claims did together ([claimM2], [gainedM2], [takenFrom] by player id, most first, without
 * the runner), with whom it is shared ([sharedWith], by player id in the order given by [runStoryOf]) and how much
 * ([sharedM2]), "we didn't run together" ([disputes], only those the viewer can start), who keeps the land in common
 * after a dispute ([disputedKeeper]), what its closing by hand did ([closing]), when the server took it
 * ([acceptedAtMs], its first claim that counts) and its whole land ([claims], to union as needed).
 */
data class RunStory(
    val runId: String,
    val runner: String,
    val seq: Long?,
    val acceptedAtMs: Long,
    val claimM2: Double,
    val gainedM2: Double,
    val takenFrom: Map<String, Double>,
    val sharedWith: List<String>,
    val sharedM2: Double,
    val disputes: List<Dispute>,
    val disputedKeeper: String?,
    val closing: ClosingFacts?,
    /** The run's claims that count: its own claim and its closing by hand. */
    val claims: List<ClaimDto>,
    /** The run's group as replayed (its root first) when it was run together, else null. */
    val group: List<Long>?,
    /** The steal bonus its claims paid (rule 32): for the land they took from other players. */
    val stealPoints: Double = 0.0,
)

/** The claims of run [runId] that count (not deleted), all of one runner: its own claim and its closing by hand. */
fun countedClaimsOf(
    runId: String,
    claims: ClaimState,
): List<ClaimDto> {
    val counted = claims.claims.filter { it.runId == runId && claims.counts(it) }
    val runner = counted.firstOrNull()?.playerId ?: return emptyList()
    return counted.filter { it.playerId == runner }
}

/**
 * Run [runId] from the claim log at [nowMs] as [meId] sees it; null when no claim of the run counts (deleted, or never
 * known). Whom the run (with its closing by hand) took land from, with whom it is shared, sorted by [nameOf] (lower
 * case; the phone passes its names, "You" sorting as no name), and who keeps the land in common after a dispute. The
 * disputes are those [meId] can start: those of their own claim in the group that concern the runner; all of them when
 * the run is theirs. None when they did not run with them.
 */
fun runStoryOf(
    runId: String,
    claims: ClaimState,
    meId: String?,
    nowMs: Long,
    nameOf: (String) -> String,
): RunStory? {
    val counted = countedClaimsOf(runId, claims)
    val first = counted.firstOrNull() ?: return null
    val runner = first.playerId
    val own = counted.firstOrNull { !it.closing }
    val closingClaim = counted.firstOrNull { it.closing }
    val seq = own?.seq
    val effect = seq?.let { claims.effects[it] }
    val closing =
        closingClaim?.let { c ->
            val e = claims.effects[c.seq]
            ClosingFacts(c.seq, e?.claimM2 ?: 0.0, e?.gainedM2 ?: 0.0, e?.takenFrom.orEmpty())
        }
    val takenFrom = withClosingTaken(effect?.takenFrom.orEmpty(), closing).filterKeys { it != runner }
    // The run's group when it was run together
    val group = if (effect != null && seq != null) groupOf(claims, seq).takeIf { it.size > 1 } else null
    val sharedWith = group?.let { playersOf(it, claims, without = runner, nameOf) }.orEmpty()
    val sharedM2 =
        when {
            group == null || effect == null -> 0.0
            group.first() == seq -> rootSharedM2(claims, group)
            else -> effect.sharedM2
        }
    return RunStory(
        runId = runId,
        runner = runner,
        seq = seq,
        acceptedAtMs = counted.minOf { it.acceptedAtMs },
        claimM2 = (effect?.claimM2 ?: 0.0) + (closing?.claimM2 ?: 0.0),
        gainedM2 = (effect?.gainedM2 ?: 0.0) + (closing?.gainedM2 ?: 0.0),
        takenFrom = takenFrom,
        sharedWith = sharedWith,
        sharedM2 = sharedM2,
        disputes =
            if (group != null &&
                seq != null
            ) {
                myDisputes(claims, group, seq, runner, meId, nowMs, nameOf)
            } else {
                emptyList()
            },
        disputedKeeper = if (group == null && seq != null && effect != null) disputedKeeper(claims, seq) else null,
        closing = closing,
        claims = counted,
        group = group,
        stealPoints = counted.sumOf { StealBonus.points(claims.effects[it.seq]?.stolenM2 ?: 0.0) },
    )
}

/** The players of [group] but [without], sorted by [nameOf] in lower case. */
fun playersOf(
    group: List<Long>,
    claims: ClaimState,
    without: String?,
    nameOf: (String) -> String,
): List<String> =
    group
        .mapNotNull { claims.claimsBySeq[it]?.playerId }
        .distinct()
        .filter { it != without }
        .sortedBy { nameOf(it).lowercase() }

/**
 * The disputes of run claim [seq] of [runner] in [group] that [meId] can start: those of their own claim in the group
 * (as its detail offers them) that concern [runner]; all of them when the run is theirs. None when they did not run
 * with them.
 */
private fun myDisputes(
    claims: ClaimState,
    group: List<Long>,
    seq: Long,
    runner: String,
    meId: String?,
    nowMs: Long,
    nameOf: (String) -> String,
): List<Dispute> {
    val me = meId ?: return emptyList()
    val mySeq = if (runner == me) seq else group.firstOrNull { claims.claimsBySeq[it]?.playerId == me }
    mySeq ?: return emptyList()
    val myPartners = playersOf(group, claims, without = me, nameOf)
    return disputesOf(claims, group, mySeq, myPartners, nowMs).filter { dispute ->
        runner == me || runner in dispute.partners
    }
}

/**
 * The whole land of a run's [counted] claims (its own and its closing by hand) together, with the land they moved by
 * rule 33 as [history] keeps it; empty when the overlay fails.
 */
fun runLandOf(
    counted: List<ClaimDto>,
    history: WorldHistory = WorldHistory.EMPTY,
): MultiPolygon = runCatching { Geo.unionAll(counted.map { history.claimLand(it) }) }.getOrDefault(Geo.EMPTY)

/** What a run's own claim took ([own], by player id) with what its [closing] took, merged per owner, most first. */
fun withClosingTaken(
    own: Map<String, Double>,
    closing: ClosingFacts?,
): Map<String, Double> {
    if (closing == null) return own
    return closing.takenFrom.entries
        .fold(own) { sum, (id, m2) -> sum + (id to (sum[id] ?: 0.0) + m2) }
        .entries
        .sortedByDescending { it.value }
        .associate { it.key to it.value }
}

/** The claims of [seq]'s group as replayed: its root first, then the members. */
fun groupOf(
    claims: ClaimState,
    seq: Long,
): List<Long> {
    val root = claims.rootOf(seq)
    return listOf(root) + claims.groups[root].orEmpty()
}

/** The land of the [group]'s root claim that its members ran around too. */
fun rootSharedM2(
    claims: ClaimState,
    group: List<Long>,
): Double {
    val root = claims.claimsBySeq[group.first()] ?: return 0.0
    val members = group.drop(1).mapNotNull { claims.claimsBySeq[it] }.map { GeoCodec.fromCoords(it.coordinates) }
    if (members.isEmpty()) return 0.0
    return Areas.m2(Geo.intersection(GeoCodec.fromCoords(root.coordinates), Geo.unionAll(members)))
}

/**
 * Which link "we didn't run together" voids between my claim [mySeq] and their claim [theirSeq] of the group
 * [root]: mine (I leave the group), unless mine is the root; then theirs (they leave).
 */
fun disputeTarget(
    mySeq: Long,
    theirSeq: Long,
    root: Long,
): Long = if (mySeq == root) theirSeq else mySeq

/**
 * Whether the joint member [seq]'s link can still be voided: less than
 * [de.gebites.core.api.ApiLimits.DISPUTE_WINDOW_MS] old, and its season not final ([DisputeWindow]).
 */
fun isDisputable(
    claims: ClaimState,
    seq: Long,
    nowMs: Long,
): Boolean = disputeClosesAt(claims, seq)?.let { nowMs <= it } == true

/** The last moment the link of the joint member [seq] can be voided ([DisputeWindow.closesAt]); null when not linked. */
fun disputeClosesAt(
    claims: ClaimState,
    seq: Long,
): Long? {
    val linkedAt = claims.linkedAt[seq] ?: return null
    val claimAt = claims.claimsBySeq[seq]?.acceptedAtMs ?: linkedAt
    return DisputeWindow.closesAt(linkedAt, claimAt)
}

/**
 * The disputes of claim [seq] in [group], as for the "Shared with" notification ([disputeTarget]): a member voids its
 * own link, with all its [partners]; the root voids each member's link, one dispute per member. Each is open while
 * its link is younger than the dispute window.
 */
fun disputesOf(
    claims: ClaimState,
    group: List<Long>,
    seq: Long,
    partners: List<String>,
    nowMs: Long,
): List<Dispute> {
    val root = group.first()
    val targets = if (seq == root) group.drop(1) else listOf(disputeTarget(seq, root, root))
    return targets.mapNotNull { target ->
        val owner = claims.claimsBySeq[target]?.playerId ?: return@mapNotNull null
        val with = if (seq == root) listOf(owner) else partners
        Dispute(target, with, overlapKeeper(claims, target), isDisputable(claims, target, nowMs))
    }
}

/**
 * Who holds the land in common since the last "we didn't run together" that left solo claim [seq] alone: its owner
 * when its own link was voided, else the partner whose link to it was. Null when none was (a partner's run deleted
 * since does not count).
 */
fun disputedKeeper(
    claims: ClaimState,
    seq: Long,
): String? {
    val voids = claimVoids(claims)
    val void =
        voids.lastOrNull { v ->
            v.claimSeq !in claims.retracted && claims.rootOf(v.claimSeq) == v.claimSeq &&
                (v.claimSeq == seq || v.targetSeq?.let { it == seq || claims.rootOf(it) == seq } == true)
        } ?: return null
    // The group this run left, or that left it; with more than one other run in it the overlap went several ways
    val root = if (void.claimSeq == seq) void.targetSeq?.let(claims::rootOf) ?: return null else seq
    if (everLinked(claims, voids, root) != setOf(void.claimSeq)) return null
    return claims.claimsBySeq[void.claimSeq]?.playerId
}

private fun claimVoids(claims: ClaimState): List<LinkEvents.Void> =
    LinkEvents.voids(claims.links) { claims.claimsBySeq[it]?.jointWith }

/** The claims ever linked to the group of [root] (not deleted): its members now and those voided out of it since. */
private fun everLinked(
    claims: ClaimState,
    voids: List<LinkEvents.Void>,
    root: Long,
): Set<Long> {
    val out = claims.groups[root].orEmpty().toHashSet()
    voids
        .filter { v ->
            v.targetSeq?.let { it == root || claims.rootOf(it) == root } == true
        }.mapTo(out) { it.claimSeq }
    return out - claims.retracted - root
}

/**
 * The player who keeps the overlap once the link of the joint member [target] is voided, when that is exact: [target]
 * is the latest claim ever linked to its group, so as a solo run it wins over all of them. Else null (the overlap
 * then goes several ways, and nobody is named).
 */
fun overlapKeeper(
    claims: ClaimState,
    target: Long,
): String? {
    val root = claims.rootOf(target)
    if (root == target) return null
    val linked = everLinked(claims, claimVoids(claims), root)
    return claims.claimsBySeq[target]?.playerId?.takeIf { linked.maxOrNull() == target }
}

/**
 * The players [meId] said "we didn't run together" to about my claim [mySeq]: "Ran with someone?" does not offer
 * them (they still can ask).
 */
fun disputedPartners(
    claims: ClaimState,
    mySeq: Long,
    meId: String,
): Set<String> {
    val out = HashSet<String>()
    val voids = claimVoids(claims)
    for (v in voids) {
        if (v.by != meId) continue
        val target = v.targetSeq ?: continue
        if (v.claimSeq == mySeq) {
            // I left the group of the target: its runs then, not those that joined it later
            val root = claims.rootOf(target)
            claims.claimsBySeq[root]?.playerId?.let(out::add)
            claims.groups[root].orEmpty().filter { (claims.linkedAt[it] ?: Long.MAX_VALUE) < v.atMs }.mapNotNullTo(
                out,
            ) {
                claims.claimsBySeq[it]?.playerId
            }
            // Those that left after me were in it too
            voids
                .filter { w -> w.seq > v.seq && w.claimSeq != mySeq && w.targetSeq?.let(claims::rootOf) == root }
                .mapNotNull { claims.claimsBySeq[it.claimSeq] }
                .filter { it.acceptedAtMs < v.atMs }
                .mapTo(out) { it.playerId }
        } else if (target == mySeq || claims.rootOf(target) == claims.rootOf(mySeq)) {
            // I sent a partner out of my group
            claims.claimsBySeq[v.claimSeq]?.playerId?.let(out::add)
        }
    }
    return out - meId
}
