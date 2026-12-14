package de.gebites.core.polar

import de.gebites.core.GebitesJson
import de.gebites.core.api.PolarStateDto
import de.gebites.core.imports.FetchRules
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PolarRulesTest {
    private val now = Instant.parse("2026-12-07T12:00:00Z").toEpochMilli()

    private fun exercise(
        detailed: String? = "RUNNING",
        sport: String? = "RUNNING",
        start: String? = "2026-12-07T11:00:00",
        offset: Int? = 60,
        duration: String? = "PT30M",
        hasRoute: Boolean? = true,
    ) = PolarExercise(
        id = "aQlC83",
        uploadTime = "2026-12-07T10:40:00.000Z",
        startTime = start,
        startTimeUtcOffset = offset,
        duration = duration,
        distance = 5000.0,
        sport = sport,
        detailedSportInfo = detailed,
        hasRoute = hasRoute,
    )

    @Test
    fun startAndEndComeFromTheLocalTimeItsOffsetAndTheDuration() {
        val ex = exercise()
        assertEquals(Instant.parse("2026-12-07T10:00:00Z").toEpochMilli(), ex.startMs)
        assertEquals(Instant.parse("2026-12-07T10:30:00Z").toEpochMilli(), ex.endMs)
        assertEquals(Instant.parse("2026-12-07T10:40:00Z").toEpochMilli(), ex.uploadMs)
        // West of UTC, fractions of seconds in both
        val west = exercise(start = "2026-12-07T05:00:00.500", offset = -300, duration = "PT2H44M45.25S")
        assertEquals(Instant.parse("2026-12-07T10:00:00.500Z").toEpochMilli(), west.startMs)
        assertEquals(Instant.parse("2026-12-07T12:44:45.750Z").toEpochMilli(), west.endMs)
        // A start with its own zone wins over the offset
        assertEquals(
            Instant.parse("2026-12-07T11:00:00Z").toEpochMilli(),
            exercise(start = "2026-12-07T11:00:00Z").startMs,
        )
    }

    @Test
    fun aStartWithoutAnOffsetIsTakenAsUtc() {
        val ex = exercise(offset = null)
        assertEquals(Instant.parse("2026-12-07T11:00:00Z").toEpochMilli(), ex.startMs)
        assertEquals(Instant.parse("2026-12-07T11:30:00Z").toEpochMilli(), ex.endMs)
        assertTrue(ex.offsetMissing)
        assertFalse(exercise().offsetMissing)
        assertFalse(exercise(start = "2026-12-07T11:00:00Z", offset = null).offsetMissing)
    }

    @Test
    fun unreadableTimesGiveNone() {
        assertNull(exercise(offset = 20 * 60).startMs)
        assertNull(exercise(start = null).startMs)
        assertNull(exercise(start = "yesterday").startMs)
        assertNull(exercise(duration = null).endMs)
        assertNull(exercise(duration = "30 minutes").endMs)
        assertNull(exercise(duration = "-PT30M").endMs)
        assertNull(exercise().copy(uploadTime = "soon").uploadMs)
    }

    @Test
    fun runsWalksAndHikesOfTheLastTwoDaysAreTakenUp() {
        assertEquals("RUNNING", PolarRules.listed(exercise(), now)?.type)
        assertEquals("TRAIL_RUNNING", PolarRules.listed(exercise("trail_running"), now)?.type)
        assertNotNull(PolarRules.listed(exercise("NORDIC_WALKING"), now))
        assertNotNull(PolarRules.listed(exercise("MOUNTAINEERING"), now))
        assertNull(PolarRules.listed(exercise("ROAD_BIKING", "CYCLING"), now))
        // Without a detailed sport, the sport decides
        assertEquals("HIKING", PolarRules.listed(exercise(null, "HIKING"), now)?.type)
        assertNull(PolarRules.listed(exercise(null, "CYCLING"), now))
        assertNull(PolarRules.listed(exercise(null, null), now))
        // No route, or a treadmill: listed without GPS
        assertFalse(PolarRules.listed(exercise(hasRoute = false), now)!!.hasRoute)
        assertFalse(PolarRules.listed(exercise("TREADMILL_RUNNING"), now)!!.hasRoute)
        assertTrue(PolarRules.listed(exercise(hasRoute = null), now)!!.hasRoute)
        // The window
        val end = exercise().endMs!!
        assertNotNull(PolarRules.listed(exercise(), end + FetchRules.LIST_WINDOW_MS))
        assertNull(PolarRules.listed(exercise(), end + FetchRules.LIST_WINDOW_MS + 1))
        assertNull(PolarRules.listed(exercise(duration = null), now))
        assertTrue(PolarRules.unknownSport(exercise("KITESURFING")))
        assertFalse(PolarRules.unknownSport(exercise("TREADMILL_RUNNING")))
        assertFalse(PolarRules.unknownSport(exercise(null)))
    }

    @Test
    fun theAuthorizeUrlIsEncoded() {
        val url = PolarRules.authorizeUrl("client id", "https://g.example/api/v1/polar/callback", "a+b/c=")
        assertEquals(
            "https://flow.polar.com/oauth2/authorization?response_type=code&client_id=client+id" +
                "&redirect_uri=https%3A%2F%2Fg.example%2Fapi%2Fv1%2Fpolar%2Fcallback&scope=accesslink.read_all" +
                "&state=a%2Bb%2Fc%3D",
            url,
        )
    }

    @Test
    fun webhookSignaturesAreHmacSha256OfTheBody() {
        val body = """{"event":"EXERCISE","user_id":475,"entity_id":"aQlC83"}""".toByteArray()
        val sig = "fcd5f688ffd5e3302cdc323f283942ef419ed8d5fa72b78bd203e9c35e9bd8f3"
        assertTrue(PolarRules.signatureOk("whsec-123", body, sig))
        assertTrue(PolarRules.signatureOk("whsec-123", body, " ${sig.uppercase()} "))
        assertFalse(PolarRules.signatureOk("whsec-124", body, sig))
        assertFalse(PolarRules.signatureOk("whsec-123", body + ' '.code.toByte(), sig))
        assertFalse(PolarRules.signatureOk("whsec-123", body, sig.dropLast(1)))
        assertFalse(PolarRules.signatureOk("whsec-123", body, null))
        assertFalse(PolarRules.signatureOk("whsec-123", body, ""))
        assertFalse(PolarRules.signatureOk("", body, sig))
    }

    @Test
    fun theStateCarriesEveryFieldOnTheWire() {
        val json = GebitesJson.encodeToString(PolarStateDto.serializer(), PolarStateDto(offered = true))
        assertEquals(
            """{"offered":true,"connected":false,"status":"not_checked","checking":false,"activities":[]}""",
            json,
        )
    }
}
