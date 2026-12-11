package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.JointKind
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LandmarkPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val MINUTE = 60_000L

/** A generated log: what a world is replayed from. */
internal class GeneratedLog(
    val claims: List<ClaimDto>,
    val links: List<LinkEventDto>,
    val landmarks: List<LandmarkPoint>,
) {
    val players: List<String> = claims.map { it.playerId }.distinct().sorted()

    /** The inputs of the first [upTo] claims with all link events and landmarks. */
    fun inputs(
        policy: CheckpointPolicy?,
        upTo: Int = claims.size,
    ) = ReplayInputs(claims.take(upTo), links, policy, landmarks)
}

/**
 * Logs as a group of players makes them, generated from a seed: loops that overlap each other's, joint claims
 * (matched by the server, and some pointing at nothing), runs deleted (blanked claims and retract events), disputes and
 * joins, landmarks approved before, between and after the claims, times that go back now and then, and a claim or two
 * whose ring crosses itself (replay fixes those, which makes geometry by another road).
 */
internal object RandomLogs {
    private val projection = LocalProjection(50.1, 8.6)

    /**
     * A log of [count] claims by [players] players, each loop of about [positions] positions and [radiusM] metres
     * across half, on a square of [fieldM] metres.
     */
    fun log(
        seed: Long,
        count: Int,
        positions: Int = 10,
        players: Int = 4,
        fieldM: Double = 1_200.0,
        radiusM: Double = 220.0,
        landmarks: Int = 6,
        oddities: Boolean = true,
    ): GeneratedLog {
        val random = Random(seed)
        val claims = ArrayList<ClaimDto>(count)
        val centres = HashMap<Long, Pair<Double, Double>>()
        var seq = 0L
        var at = 1_000 * MINUTE
        repeat(count) { n ->
            seq += if (random.nextInt(8) == 0) 2 else 1
            // Mostly later than the last one, now and then the same minute or a little earlier
            at +=
                when (random.nextInt(10)) {
                    0 -> -3 * MINUTE
                    1 -> 0
                    else -> random.nextLong(1, 600) * MINUTE / 10
                }
            val player = "p${random.nextInt(players)}"
            val earlier = claims.filter { it.playerId != player && !it.retracted }
            val last = claims.lastOrNull()?.seq ?: 0
            val joint =
                when {
                    earlier.isNotEmpty() && random.nextInt(4) == 0 -> earlier.random(random).seq

                    // A target that is no earlier claim of another player: replay takes the claim as solo
                    oddities && random.nextInt(25) == 0 -> listOf(seq, seq + 5, last).random(random)

                    else -> null
                }
            // A joint run goes where its partner went
            val partner = joint?.let { centres[it] }
            val centre =
                if (partner == null) {
                    random.nextDouble(0.0, fieldM) to random.nextDouble(0.0, fieldM)
                } else {
                    partner.first + random.nextDouble(-40.0, 40.0) to partner.second + random.nextDouble(-40.0, 40.0)
                }
            centres[seq] = centre
            val radius = radiusM * random.nextDouble(0.4, 1.6)
            claims +=
                when {
                    oddities && n > 2 && random.nextInt(14) == 0 -> {
                        ClaimDto(seq, player, "run-$seq", at, emptyList(), retracted = true)
                    }

                    oddities && n > 2 && random.nextInt(17) == 0 -> {
                        ClaimDto(seq, player, "run-$seq", at, crossing(centre, radius))
                    }

                    else -> {
                        val kind = if (joint == null) null else JointKind.TOGETHER
                        val closing = joint == null && random.nextInt(12) == 0
                        ClaimDto(
                            seq,
                            player,
                            "run-$seq",
                            at,
                            loop(random, centre, radius, positions),
                            joint,
                            kind,
                            closing = closing,
                        )
                    }
                }
        }
        return GeneratedLog(
            claims,
            if (oddities) links(random, claims) else emptyList(),
            landmarks(random, landmarks, fieldM, claims),
        )
    }

    /** A loop around [centre] as the server hands it out: valid, on the grid, closed. */
    private fun loop(
        random: Random,
        centre: Pair<Double, Double>,
        radiusM: Double,
        positions: Int,
    ): MultiPolygonCoords {
        val n = maxOf(3, positions - 1)
        val ring =
            (0 until n).map { k ->
                val angle = 2 * PI * (k + random.nextDouble(-0.3, 0.3)) / n
                val r = radiusM * random.nextDouble(0.7, 1.3)
                listOf(projection.lon(centre.first + r * cos(angle)), projection.lat(centre.second + r * sin(angle)))
            }
        return GeoCodec.toCoords(GeoCodec.fromCoords(listOf(listOf(ring + listOf(ring.first())))))
    }

    /** A ring that crosses itself (a figure of eight), as it comes: replay has to fix it. */
    private fun crossing(
        centre: Pair<Double, Double>,
        radiusM: Double,
    ): MultiPolygonCoords {
        val (x, y) = centre
        val corners =
            listOf(
                x - radiusM to y - radiusM,
                x + radiusM to y + radiusM / 3,
                x + radiusM to y - radiusM,
                x - radiusM to y + radiusM,
            )
        val ring = corners.map { (cx, cy) -> listOf(projection.lon(cx), projection.lat(cy)) }
        return listOf(listOf(ring + listOf(ring.first())))
    }

    /** Disputes, joins and deleted runs for some of [claims], and a kind no build knows. */
    private fun links(
        random: Random,
        claims: List<ClaimDto>,
    ): List<LinkEventDto> {
        val out = ArrayList<LinkEventDto>()
        val last = claims.last().acceptedAtMs

        fun add(
            kind: String,
            claim: ClaimDto,
            with: Long? = null,
        ) {
            out += LinkEventDto(out.size + 1L, kind, claim.seq, with, claim.playerId, last + out.size * MINUTE)
        }
        val joint = claims.filter { it.jointWith != null }
        joint.shuffled(random).take(maxOf(1, joint.size / 3)).forEach { add(LinkEvents.VOID, it) }
        repeat(maxOf(1, claims.size / 12)) {
            val claim = claims.random(random)
            val partner = claims.filter { it.seq < claim.seq && it.playerId != claim.playerId }.randomOrNull(random)
            if (partner != null) add(LinkEvents.JOIN, claim, partner.seq)
        }
        // A join that is voided again, and one that comes after a void
        joint.firstOrNull()?.let { claim ->
            add(LinkEvents.JOIN, claim, claim.jointWith)
            add(LinkEvents.VOID, claim)
        }
        repeat(maxOf(1, claims.size / 15)) { add(LinkEvents.RETRACT, claims.random(random)) }
        add("from-a-newer-server", claims.first())
        return out
    }

    /**
     * Landmarks on the field, approved from before the first claim to after the last, two of them in one minute. Every
     * third one stands on a corner of a claim: where that claim cut into the land of others, the border runs through
     * it, and those on both sides are equally near (a tie).
     */
    private fun landmarks(
        random: Random,
        count: Int,
        fieldM: Double,
        claims: List<ClaimDto>,
    ): List<LandmarkPoint> {
        val fromMs = claims.first().acceptedAtMs
        val toMs = claims.maxOf { it.acceptedAtMs }
        val span = maxOf(1, toMs - fromMs)
        val corners =
            claims
                .drop(
                    claims.size / 3,
                ).mapNotNull {
                    it.coordinates
                        .firstOrNull()
                        ?.firstOrNull()
                        ?.firstOrNull()
                }
        val points =
            (0 until count).map { k ->
                val approved =
                    when (k) {
                        0 -> fromMs - 10 * MINUTE
                        1 -> toMs + 10 * MINUTE
                        2, 3 -> fromMs + span / 2
                        else -> fromMs + random.nextLong(span)
                    }
                val corner = if (k % 3 == 2) corners.randomOrNull(random) else null
                LandmarkPoint(
                    "l$k",
                    corner?.get(0) ?: projection.lon(random.nextDouble(0.0, fieldM)),
                    corner?.get(1) ?: projection.lat(random.nextDouble(0.0, fieldM)),
                    approved,
                )
            }
        // Not in the order of their approval, as a list from the server need not be
        return points.shuffled(random)
    }
}
