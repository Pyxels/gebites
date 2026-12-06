package de.gebites.core

import kotlinx.serialization.Serializable

/**
 * A finished run as stored on the device (and later sent to the server). [id] is a UUID string. [imported] runs came
 * from a GPX file or Health Connect ([source] "gpx" or "health_connect"); they claim only when they ended in the last
 * 24 hours (rule 8).
 */
@Serializable
data class RecordedRun(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceM: Double,
    val points: List<TrackPoint>,
    val version: Int = 1,
    val imported: Boolean = false,
    val source: String? = null,
) {
    val durationMs: Long get() = endedAtMs - startedAtMs
}
