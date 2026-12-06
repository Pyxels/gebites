package de.gebites.core.api

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import kotlinx.serialization.KSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class WireTest {
    private fun <T> roundTrip(
        serializer: KSerializer<T>,
        value: T,
    ): String {
        val json = GebitesJson.encodeToString(serializer, value)
        assertEquals(value, GebitesJson.decodeFromString(serializer, json))
        return json
    }

    private val claim =
        ClaimDto(3, "p1", "r1", 1_000, listOf(listOf(listOf(listOf(8.0, 50.0), listOf(8.1, 50.0), listOf(8.0, 50.1)))))

    @Test
    fun dtosRoundTrip() {
        val player = PlayerDto("p1", "Ann", 2)
        roundTrip(PlayerDto.serializer(), player)
        roundTrip(RegisterRequest.serializer(), RegisterRequest("Ann", 2, "code"))
        roundTrip(RegisterResponse.serializer(), RegisterResponse(player, "token"))
        roundTrip(
            RunUpload.serializer(),
            RunUpload("r1", 1, 2, listOf(TrackPoint(50.0, 8.0, 1, 4f), TrackPoint(50.1, 8.0, 2)), imported = true),
        )
        roundTrip(UploadResult.serializer(), UploadResult("r1", 1, claim, 40_000.0, 30_000.0, mapOf("p2" to 10.0)))
        roundTrip(
            StandingsDto.serializer(),
            StandingsDto("2026-12", false, listOf(StandingDto(1, "p1", "Ann", 2, 12, 40_000.0))),
        )
        roundTrip(ErrorDto.serializer(), ErrorDto("bad_name", "no"))
        assertEquals("""{"colorIndex":5}""", roundTrip(ColorChange.serializer(), ColorChange(5)))
    }

    @Test
    fun nullClaimIsOmitted() {
        val json = roundTrip(UploadResult.serializer(), UploadResult("r1", 0))
        assertFalse("claim" in json)
        assertNull(GebitesJson.decodeFromString(UploadResult.serializer(), """{"runId":"r1","loops":0}""").claim)
    }

    @Test
    fun runToUpload() {
        val points = listOf(TrackPoint(50.0, 8.0, 1), TrackPoint(50.1, 8.0, 2))
        assertEquals(RunUpload("r1", 1, 2, points), RecordedRun("r1", 1, 2, 10.0, points).toUpload())
        val paused = RecordedRun("r1", 1, 2, 10.0, points, segmentStarts = listOf(1)).toUpload()
        assertEquals(listOf(1), paused.segmentStarts)
        // An upload without the key (an older app) is one segment
        val json = GebitesJson.encodeToString(RunUpload.serializer(), RunUpload("r1", 1, 2, points))
        assertFalse("segmentStarts" in json)
        assertEquals(emptyList(), GebitesJson.decodeFromString(RunUpload.serializer(), json).segmentStarts)
        roundTrip(RunUpload.serializer(), paused)
    }

    @Test
    fun names() {
        assertEquals("Ann", normalizeName("  Ann "))
        assertEquals("Ann Lee", normalizeName("Ann \t  Lee"))
        assertEquals("ÄÖÜ", normalizeName("ÄÖÜ"))
        // 16 code points, emoji count once
        assertEquals("a".repeat(15) + "🏃", normalizeName("a".repeat(15) + "🏃"))
        assertNull(normalizeName("a".repeat(17)))
        assertNull(normalizeName(""))
        assertNull(normalizeName("   "))
        assertNull(normalizeName("A\u0000b"))
        assertNull(normalizeName("A\u007Fb"))
        // NBSP and other Unicode spaces collapse
        assertEquals("Ann Lee", normalizeName("\u00A0Ann\u00A0\u2003Lee\u3000"))
        // NFD becomes NFC (NFKC)
        assertEquals("\u00C4ra", normalizeName("A\u0308ra"))
        // Zero-width space, right-to-left override, lone surrogate, private use, unassigned
        assertNull(normalizeName("An\u200Bn"))
        assertNull(normalizeName("\u202EnnA"))
        assertNull(normalizeName("A\uD800b"))
        assertNull(normalizeName("A\uE000b"))
        assertNull(normalizeName("A\u0378b"))
    }

    @Test
    fun nameKeys() {
        assertEquals(nameKey("Ann"), nameKey("aNN"))
        assertEquals(nameKey("Ann"), nameKey("\uFF21\uFF4E\uFF4E"))
        assertEquals(nameKey("\u00C4ra"), nameKey("A\u0308RA"))
        assertEquals(nameKey("Strasse"), nameKey("STRAßE"))
    }
}
