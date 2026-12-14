package de.gebites.core.garmin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GarminRulesTest {
    private val now = 1_796_558_400_000L

    @Test
    fun keysLoseTheirWhitespaceAndMustBePrintable() {
        assertEquals("abc-123", GarminRules.key("  abc-\n123 ")?.value)
        assertNull(GarminRules.key(" \n"))
        assertNull(GarminRules.key("kéy"))
        assertNull(GarminRules.key("k".repeat(GarminRules.MAX_KEY_CHARS + 1)))
        assertNotNull(GarminRules.key("k".repeat(GarminRules.MAX_KEY_CHARS)))
    }

    private fun activity(
        type: String? = "running",
        endAgoMs: Long = 60_000,
        manual: Boolean? = null,
    ) = GarminActivity(
        1,
        type?.let { GarminActivityType(it) },
        beginTimestamp = now - endAgoMs - 600_000,
        elapsedDuration = 600.0,
        isManualActivity = manual,
    )

    @Test
    fun runsWalksAndHikesOfTheLastTwoDaysAreTakenUp() {
        val listed = GarminRules.listed(activity(), now)
        assertEquals("running", listed?.typeKey)
        assertEquals(now - 60_000, listed?.endMs)
        assertNotNull(GarminRules.listed(activity("hiking"), now))
        assertNull(GarminRules.listed(activity("cycling"), now))
        assertNull(GarminRules.listed(activity(null), now))
        assertNull(GarminRules.listed(activity(manual = true), now))
        assertNotNull(GarminRules.listed(activity(endAgoMs = GarminRules.LIST_WINDOW_MS), now))
        assertNull(GarminRules.listed(activity(endAgoMs = GarminRules.LIST_WINDOW_MS + 1), now))
        assertNull(GarminRules.listed(GarminActivity(1, GarminActivityType("running")), now))
    }

    @Test
    fun pagesAreFetchedWhileWholePagesAreRecent() {
        val recent = List(GarminRules.PAGE * 5) { activity() }
        val pages = ArrayList<Int>()
        val all =
            GarminRules.recentActivities(now) { start, limit ->
                pages += start
                recent.drop(start).take(limit)
            }
        assertEquals(GarminRules.PAGE * GarminRules.MAX_PAGES, all.size)
        assertEquals(listOf(0, GarminRules.PAGE, 2 * GarminRules.PAGE), pages)
        val old =
            List(GarminRules.PAGE) {
                if (it <
                    5
                ) {
                    activity()
                } else {
                    activity(endAgoMs = 3 * GarminRules.LIST_WINDOW_MS)
                }
            }
        pages.clear()
        assertEquals(5, GarminRules.recentActivities(now) { s, l -> old.drop(s).take(l).also { pages += s } }.size)
        assertEquals(listOf(0), pages)
    }

    @Test
    fun waits() {
        assertEquals(GarminRules.RATE_LIMIT_WAIT_MS, GarminRules.rateLimitWaitMs(null, 0))
        assertEquals(2 * GarminRules.RATE_LIMIT_WAIT_MS, GarminRules.rateLimitWaitMs(null, 1))
        assertEquals(120_000L, GarminRules.rateLimitWaitMs(120_000, 3))
        assertEquals(GarminRules.MAX_WAIT_MS, GarminRules.rateLimitWaitMs(Long.MAX_VALUE, 0))
        assertEquals(GarminRules.MAX_WAIT_MS, GarminRules.rateLimitWaitMs(null, 40))
        assertNull(GarminRules.failureWaitMs(GarminRules.FAILURES_BEFORE_WAIT - 1))
        assertEquals(GarminRules.FAILURE_WAIT_MS, GarminRules.failureWaitMs(GarminRules.FAILURES_BEFORE_WAIT))
        assertEquals(2 * GarminRules.FAILURE_WAIT_MS, GarminRules.failureWaitMs(GarminRules.FAILURES_BEFORE_WAIT + 1))
    }

    @Test
    fun tokensAreUsedUntilAnHourBeforeTheyExpire() {
        // {"exp":1796562000}
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjE3OTY1NjIwMDB9.sig"
        assertEquals(1_796_562_000_000L, GarminRules.jwtExpiryMs(jwt))
        assertEquals(1_796_562_000_000L - GarminRules.TOKEN_MARGIN_MS, GarminRules.validUntil(jwt, now))
        assertEquals(now + GarminRules.TOKEN_FALLBACK_MS, GarminRules.validUntil("opaque", now))
    }
}
