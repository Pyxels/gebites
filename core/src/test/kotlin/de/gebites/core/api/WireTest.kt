package de.gebites.core.api

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import kotlinx.serialization.KSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun whitespaceMatchesUnicodeWhiteSpace() {
        // The JVM's Unicode \s (not available on Android) as the reference for every BMP code point
        val reference = Regex("(?U)\\s")
        for (cp in 0..0xFFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val s = "a" + String(Character.toChars(cp)) + "b"
            val expected = if (reference.matches(String(Character.toChars(cp)))) "a b" else null
            if (expected != null) assertEquals(expected, normalizeName(s), "U+%04X".format(cp))
        }
        assertEquals("Ann Lee", normalizeName("Ann\u2003\u2029Lee"))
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

    @Test
    fun jointKeysAreOptional() {
        val json = GebitesJson.encodeToString(ClaimDto.serializer(), claim)
        assertFalse("joint" in json)
        // An old claim without the keys decodes as solo
        assertNull(GebitesJson.decodeFromString(ClaimDto.serializer(), json).jointWith)
        val joint = claim.copy(jointWith = 1, jointKind = JointKind.TOGETHER)
        assertEquals(
            joint,
            GebitesJson.decodeFromString(ClaimDto.serializer(), roundTrip(ClaimDto.serializer(), joint)),
        )
        val result = UploadResult("r1", 1, joint, 1.0, 1.0, jointWith = 1, sharedWith = listOf("p2"), sharedM2 = 0.5)
        roundTrip(UploadResult.serializer(), result)
        assertFalse("shared" in GebitesJson.encodeToString(UploadResult.serializer(), UploadResult("r1", 0)))
    }

    @Test
    fun recapAndMonthStartAlwaysSayWhetherIExisted() {
        // The web app reads the keys as they are: a default left out would read as undefined there
        val recap = roundTrip(RecapDto.serializer(), RecapDto("2026-11", emptyList()))
        assertTrue("\"existed\":true" in recap)
        assertTrue("\"runsClaimed\":0" in recap)
        val start = roundTrip(MonthStartDto.serializer(), MonthStartDto("2026-11", 1_000))
        assertTrue("\"existed\":true" in start)
    }

    @Test
    fun registerResponseSaysWhenThePlayerJoined() {
        val response = RegisterResponse(PlayerDto("p1", "Ann", 2), "token", 1_000)
        assertTrue("\"createdAtMs\":1000" in roundTrip(RegisterResponse.serializer(), response))
        // An older server leaves it out
        val old =
            GebitesJson.decodeFromString(
                RegisterResponse.serializer(),
                """{"player":{"id":"p1","name":"Ann","colorIndex":2},"token":"t"}""",
            )
        assertNull(old.createdAtMs)
    }

    @Test
    fun retractedIsOmittedWhenFalse() {
        assertFalse("retracted" in GebitesJson.encodeToString(ClaimDto.serializer(), claim))
        val gone = claim.copy(coordinates = emptyList(), retracted = true)
        assertEquals(gone, GebitesJson.decodeFromString(ClaimDto.serializer(), roundTrip(ClaimDto.serializer(), gone)))
        assertFalse("deleted" in GebitesJson.encodeToString(UploadResult.serializer(), UploadResult("r1", 0)))
    }

    @Test
    fun closingIsOmittedWhenFalse() {
        val json = GebitesJson.encodeToString(ClaimDto.serializer(), claim)
        assertFalse("closing" in json)
        assertFalse(GebitesJson.decodeFromString(ClaimDto.serializer(), json).closing)
        val closing = claim.copy(closing = true)
        assertTrue("\"closing\":true" in roundTrip(ClaimDto.serializer(), closing))
        roundTrip(
            CloseRunResult.serializer(),
            CloseRunResult("r1", closing, 1, 91.0, 90_000.0, 80_000.0, mapOf("p2" to 10.0), 5_000),
        )
        roundTrip(CloseRunResult.serializer(), CloseRunResult("r1", closing, 2, 91.0, 1.0, 1.0, acceptedAtMs = 5))
        // A delete answer of an older server, without the closing claim
        val older = """{"runId":"r1","deletedAtMs":7,"claimSeq":3}"""
        assertEquals(DeleteRunResult("r1", 7, 3), GebitesJson.decodeFromString(DeleteRunResult.serializer(), older))
        roundTrip(DeleteRunResult.serializer(), DeleteRunResult("r1", 7, 3, 4))
    }

    @Test
    fun linkEventsRoundTrip() {
        roundTrip(LinkEventDto.serializer(), LinkEventDto(4, "void", 3, null, "p1", 5))
        roundTrip(LinkEventDto.serializer(), LinkEventDto(5, "join", 3, 1, "p1", 6))
        assertEquals("""{"claimSeq":3}""", roundTrip(VoidLinkRequest.serializer(), VoidLinkRequest(3)))
    }
}
