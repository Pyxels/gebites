package de.gebites.core

import kotlinx.serialization.Serializable

/** A finished run as stored on the device (and later sent to the server). [id] is a UUID string. */
@Serializable
data class RecordedRun(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceM: Double,
    val points: List<TrackPoint>,
    val version: Int = 1,
) {
    val durationMs: Long get() = endedAtMs - startedAtMs
}
