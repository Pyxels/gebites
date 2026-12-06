package de.gebites.core

import kotlin.test.Test
import kotlin.test.assertEquals

class GeoTest {
    private fun p(
        lat: Double,
        lon: Double,
    ) = TrackPoint(lat, lon, 0)

    @Test
    fun oneDegreeOfLatitude() {
        assertEquals(111194.93, haversineM(p(50.0, 8.0), p(51.0, 8.0)), 0.5)
    }

    @Test
    fun samePointIsZero() {
        assertEquals(0.0, haversineM(p(52.5, 13.4), p(52.5, 13.4)))
    }

    @Test
    fun symmetric() {
        val a = p(52.5, 13.4)
        val b = p(48.1, 11.6)
        assertEquals(haversineM(a, b), haversineM(b, a))
    }

    @Test
    fun pathLengthSumsLegs() {
        val square = listOf(p(50.0, 8.0), p(50.001, 8.0), p(50.001, 8.001), p(50.0, 8.001), p(50.0, 8.0))
        val legs = square.zipWithNext { a, b -> haversineM(a, b) }.sum()
        assertEquals(legs, pathLengthM(square), 1e-9)
    }

    @Test
    fun shortPathsAreZero() {
        assertEquals(0.0, pathLengthM(emptyList()))
        assertEquals(0.0, pathLengthM(listOf(p(50.0, 8.0))))
    }
}
