package de.gebites.core.territory

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.squareM
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val LAT = 50.1
private const val LON = 8.6

/** A square on the grid, [sideM] metres, its south west corner [xM]/[yM] metres from the origin. */
fun land(
    sideM: Double,
    xM: Double = 0.0,
    yM: Double = 0.0,
): MultiPolygon = Geo.clean(squareM(LAT, LON, sideM, xM, yM))

class TerritoryTest {
    private fun near(
        expected: Double,
        actual: Double,
    ) = assertEquals(expected, actual, expected * 0.005)

    @Test
    fun laterClaimTakesFromEarlierOwner() {
        val t = Territory()
        t.apply(1, "a", land(100.0))
        val e = t.apply(2, "b", land(100.0, 50.0))
        near(5_000.0, e.takenFrom.getValue("a"))
        near(Areas.m2(land(100.0)), e.gainedM2)
        near(e.claimM2, e.gainedM2)
        near(5_000.0, t.areaM2("a"))
        near(10_000.0, t.areaM2("b"))
        assertTrue(
            Areas.m2(Geo.intersection(t.byOwner.getValue(OwnerSet.solo("a")), t.byOwner.getValue(OwnerSet.solo("b")))) <
                1.0,
        )
    }

    @Test
    fun reclaimingOwnLandGainsNothing() {
        val t = Territory()
        t.apply(1, "a", land(200.0))
        val e = t.apply(2, "a", land(100.0, 50.0, 50.0))
        assertEquals(0.0, e.gainedM2, 1e-6)
        assertTrue(e.takenFrom.isEmpty())
    }

    @Test
    fun edgeAdjacentClaimTakesNothing() {
        val t = Territory()
        t.apply(1, "a", land(100.0))
        val e = t.apply(2, "b", land(100.0, 100.0))
        assertTrue(e.takenFrom.isEmpty(), "${e.takenFrom}")
        near(10_000.0, t.areaM2("a"))
    }

    @Test
    fun coveringAllRemovesTheOwner() {
        val t = Territory()
        t.apply(1, "a", land(100.0, 50.0, 50.0))
        t.apply(2, "b", land(300.0))
        assertFalse(OwnerSet.solo("a") in t.byOwner)
        assertEquals(0.0, t.areaM2("a"))
    }

    @Test
    fun badgesInsideEachLargeComponentAndTheLargest() {
        val t = Territory()
        // a: a ring (200 m square with a 100 m hole in the middle), a far 80 m square (0.64 ha) and a 50 m one
        t.apply(1, "a", land(200.0))
        t.apply(2, "b", land(100.0, 50.0, 50.0))
        t.apply(3, "a", land(80.0, 1_000.0))
        t.apply(4, "a", land(50.0, 2_000.0))
        // b: also a 40 m square, below the minimum; c: only a 40 m square, below the minimum but its largest
        t.apply(5, "b", land(40.0, 50.0, 3_000.0))
        t.apply(6, "c", land(40.0, 50.0, 4_000.0))
        val badges = t.badgePoints()
        val a = badges.filter { it.owners.key == "a" }
        assertEquals(2, a.size)
        assertEquals(1, badges.count { it.owners.key == "b" })
        assertEquals(1, badges.count { it.owners.key == "c" })
        val factory = Geo.FACTORY
        for (badge in badges) {
            val point = factory.createPoint(Coordinate(badge.lon, badge.lat))
            assertTrue(t.byOwner.getValue(badge.owners).contains(point), "$badge")
        }
        // The one in the ring lies on the ring, not in the hole
        val ringBadge = a.maxBy { it.areaM2 }
        assertFalse(land(100.0, 50.0, 50.0).contains(factory.createPoint(Coordinate(ringBadge.lon, ringBadge.lat))))
    }

    @Test
    fun emptyTerritory() {
        val t = Territory()
        assertTrue(t.badgePoints().isEmpty())
        assertEquals(0.0, t.areaM2("a"))
    }
}
