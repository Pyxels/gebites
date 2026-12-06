package de.gebites.core

import kotlinx.serialization.Serializable

/** One GPS fix: WGS84 degrees, epoch milliseconds, and the horizontal accuracy in metres when known. */
@Serializable
data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val tMs: Long,
    val acc: Float? = null,
)
