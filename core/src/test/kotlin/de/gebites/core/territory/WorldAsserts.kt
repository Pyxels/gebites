package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import kotlin.test.assertEquals
import kotlin.test.assertSame

private const val MINUTE = 60_000L

/** [g] ring by ring as the raw bits of its doubles: equal only for the very same geometry, position by position. */
internal fun bits(g: MultiPolygon): List<List<List<Long>>> =
    (0 until g.numGeometries).map { n ->
        val p = g.getGeometryN(n) as Polygon
        (listOf(p.exteriorRing) + (0 until p.numInteriorRing).map(p::getInteriorRingN)).map { ring ->
            ring.coordinates.flatMap { c ->
                assertSame(Coordinate::class.java, c.javaClass)
                listOf(c.x.toRawBits(), c.y.toRawBits(), c.z.toRawBits())
            }
        }
    }

/** Everything a [Territory] tells, in its order and to the bit. */
internal fun told(t: Territory): List<Any> =
    listOf(
        t.byOwner.map { (owners, land) -> owners.key to bits(land) },
        t.byOwner.keys.map { it to t.lastGainSeq(it) },
        t.areasM2.toList(),
        t.badgePoints(0.0),
        t.badgePoints(),
    )

/**
 * Everything [w] tells about the claims and landmarks of [log] through its public queries, in the order it tells it
 * and to the bit: two worlds that tell the same here are the same to the app. With [deep] also the land after every
 * number of claims and the land each player lost since several times (slow: they replay from checkpoints).
 */
internal fun told(
    w: World,
    log: GeneratedLog,
    withHistory: Boolean,
    deep: Boolean,
): Map<String, Any?> {
    val out = LinkedHashMap<String, Any?>()
    val seqs = log.claims.map { it.seq } + listOf(0L, -1L, log.claims.last().seq + 1)
    out["territory"] = told(w.territory)
    out["areas"] = (log.players + "nobody").map { w.territory.areaM2(it) }
    out["timeline"] = w.timeline.map { Triple(it.tMs, it.areas.toList(), it.bonusM2.toList()) }
    out["effects"] = w.effects.toList()
    out["taken"] = w.effects.values.map { it.takenFrom.toList() }
    out["groups"] = w.groups.toList()
    out["claims"] =
        seqs.map { seq ->
            val root = w.rootOf(seq)
            listOf(
                root,
                w.isJoint(seq),
                w.group(root),
                w.groupPlayers(root),
                w.claim(seq),
                w.linkedAt(seq),
                w.isRetracted(seq),
            )
        }
    out["holders"] = w.landmarkHolders().toList()
    if (!withHistory) return out
    val h = w.history()
    val times = log.claims.flatMap { listOf(it.acceptedAtMs - MINUTE, it.acceptedAtMs, it.acceptedAtMs + 59_999) }
    val points = log.landmarks.map { it.lon to it.lat } + log.claims.mapNotNull { c -> w.claim(c.seq)?.let(::inside) }
    out["size"] = h.size
    out["applied"] = (0 until h.size).map { listOf(h.seqAt(it), h.timeAt(it), h.shownFrom(it)) }
    out["indexOf"] = seqs.map(h::indexOf)
    out["indexAt"] = times.map(h::indexAt)
    out["checkpoints"] = (0..h.size).map { h.checkpointAt(it)?.index to h.replayCost(it) }
    out["landmarkIds"] = h.landmarkIds.toList()
    out["holdings"] =
        log.landmarks.map { l -> (0..h.size).map { h.landmarkHoldings(l.id, it) } + listOf(h.landmarkHoldings(l.id)) }
    out["points"] = points.map { (lon, lat) -> listOf(h.pointHistory(lon, lat), h.pointHistory(lon, lat, h.size / 2)) }
    if (!deep) return out
    out["territoryAt"] = (0..h.size).map { told(h.territoryAt(it)) }
    out["lost"] =
        log.players.map { me ->
            listOf(times.first(), times[times.size / 3], times[2 * times.size / 3], times.last()).map { since ->
                bits(h.lostLand(me, since, w.territory))
            }
        }
    val cursor = h.cursor()
    out["cursor"] =
        listOf(h.size / 2, h.size, h.size / 3, 0, h.size).map { target ->
            cursor.seek(target)
            var steps = 0
            while (cursor.step()) steps++
            listOf(steps, cursor.index, told(cursor.snapshot()))
        }
    return out
}

/** A point inside the land of claim [c]: the middle of its first ring's first three positions. */
private fun inside(c: ClaimDto): Pair<Double, Double>? {
    val ring = c.coordinates.firstOrNull()?.firstOrNull() ?: return null
    return ring.take(3).sumOf { it[0] } / 3 to ring.take(3).sumOf { it[1] } / 3
}

/** [actual] tells all that [expected] tells (see [told]), compared part by part so a failure names its part. */
internal fun assertSameWorld(
    expected: World,
    actual: World,
    log: GeneratedLog,
    withHistory: Boolean,
    deep: Boolean,
    what: String,
) {
    assertTells(told(expected, log, withHistory, deep), actual, log, what)
}

/** [actual] tells exactly [want], which another world [told] for the same [log] (with its history, deep or not). */
internal fun assertTells(
    want: Map<String, Any?>,
    actual: World,
    log: GeneratedLog,
    what: String,
) {
    val got = told(actual, log, withHistory = "size" in want, deep = "territoryAt" in want)
    assertEquals(want.keys, got.keys, what)
    for ((part, value) in want) assertEquals(value, got[part], "$what: $part")
}
