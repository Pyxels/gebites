package de.gebites.core.api

import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeedbackWireTest {
    private val diagnostics =
        FeedbackDiagnostics(
            appVersion = "1.2.0",
            appVersionCode = 12,
            sdkInt = 35,
            manufacturer = "Google",
            model = "Pixel",
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            densityDpi = 420,
            fontScale = 1f,
            locale = "de-DE",
            zone = "Europe/Berlin",
            screen = "map",
            syncStatus = "ok",
            runState = "idle",
        )

    private val upload =
        FeedbackUpload(
            id = "6f1c2a8e-3b4d-4e5f-8a9b-0c1d2e3f4a5b",
            createdAtMs = 1_000,
            kind = FeedbackKind.Idea,
            text = "More colours",
            diagnostics = diagnostics,
            trail = listOf(FeedbackTrailLine(900, "screen: map to standings")),
            screenPng = "iVBORw0KGgo=",
            run =
                FeedbackRun(
                    source = "saved",
                    runId = "r1",
                    startedAtMs = 1,
                    endedAtMs = 2,
                    points = listOf(TrackPoint(50.0, 8.0, 1)),
                ),
        )

    @Test
    fun roundTrips() {
        val json = GebitesJson.encodeToString(FeedbackUpload.serializer(), upload)
        assertEquals(upload, GebitesJson.decodeFromString(FeedbackUpload.serializer(), json))
        val result = FeedbackResult("x", duplicate = true)
        assertEquals(
            result,
            GebitesJson.decodeFromString(
                FeedbackResult.serializer(),
                GebitesJson.encodeToString(FeedbackResult.serializer(), result),
            ),
        )
    }

    @Test
    fun kindsAreLowerCase() {
        val names = FeedbackKind.entries.map { GebitesJson.encodeToString(FeedbackKind.serializer(), it) }
        assertEquals(listOf("\"bug\"", "\"idea\"", "\"other\""), names)
    }

    @Test
    fun defaultsAreOmittedAndUnknownKeysIgnored() {
        val json = GebitesJson.encodeToString(FeedbackUpload.serializer(), upload.copy(trail = emptyList(), run = null))
        assertFalse("markedPng" in json)
        assertFalse("dropped" in json)
        assertFalse("trail" in json)
        assertFalse("offlineSinceMs" in json)
        assertTrue("screenPng" in json)
        val extra = json.dropLast(1) + ",\"future\":1}"
        assertEquals(
            upload.copy(trail = emptyList(), run = null),
            GebitesJson.decodeFromString(FeedbackUpload.serializer(), extra),
        )
    }

    @Test
    fun noticesRoundTripAndANonAdminAnswerIsShort() {
        val notices =
            FeedbackNoticesDto(
                admin = true,
                reports = listOf(FeedbackNoticeDto(upload.id, "p1", "Lena", FeedbackKind.Bug, "The map jumps", 5)),
            )
        val json = GebitesJson.encodeToString(FeedbackNoticesDto.serializer(), notices)
        assertTrue(json.contains("\"kind\":\"bug\""))
        assertEquals(notices, GebitesJson.decodeFromString(FeedbackNoticesDto.serializer(), json))
        assertEquals(
            FeedbackNoticesDto(admin = false),
            GebitesJson.decodeFromString(FeedbackNoticesDto.serializer(), """{"admin":false}"""),
        )
    }
}
