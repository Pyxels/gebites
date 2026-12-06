package de.gebites.core.geo

import kotlin.test.Test
import kotlin.test.assertEquals

class LocalProjectionTest {
    @Test
    fun oneDegreeOfLatitude() {
        assertEquals(111_194.93, LocalProjection(50.0, 8.0).y(51.0), 0.5)
    }

    @Test
    fun roundTrip() {
        val p = LocalProjection(52.5, 13.4)
        assertEquals(13.4123, p.lon(p.x(13.4123)), 1e-12)
        assertEquals(52.4987, p.lat(p.y(52.4987)), 1e-12)
    }

    @Test
    fun longitudeScaleHalvesAt60() {
        assertEquals(LocalProjection(0.0, 0.0).x(1.0) / 2, LocalProjection(60.0, 0.0).x(1.0), 1e-6)
    }
}
