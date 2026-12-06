package de.gebites.core.api

import de.gebites.core.geo.MultiPolygonCoords
import kotlinx.serialization.Serializable

/**
 * One accepted claim of the append-only claim log: [coordinates] in GeoJSON MultiPolygon order. Local solo log in
 * M2 and M3, the server's log from M4 (the wire format is not frozen before then).
 */
@Serializable
data class ClaimDto(
    val seq: Long,
    val playerId: String,
    val runId: String,
    val acceptedAtMs: Long,
    val coordinates: MultiPolygonCoords,
)
