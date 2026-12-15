package de.gebites.core.notify

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Season
import de.gebites.core.story.ClaimState
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L

class SeasonNoticesTest {
    private val nov = Season(2026, 11)

    private fun state(claims: List<ClaimDto>): ClaimState {
        val world = World.replay(claims, emptyList(), CheckpointPolicy())
        return ClaimState.of(world, claims, emptyList(), emptySet(), 1)
    }

    /** Bob from Nov 10, me from Nov 20 on land of our own (4 ha each); Cleo never ran. */
    private val claims =
        listOf(
            ClaimDto(1, "bob", "r1", nov.startMs + 9 * DAY, GeoCodec.toCoords(land(200.0, xM = 1_000.0))),
            ClaimDto(2, "me", "r2", nov.startMs + 19 * DAY, GeoCodec.toCoords(land(200.0))),
        )

    private fun notice(
        state: ClaimState,
        nowMs: Long,
        me: String = "me",
        lastSyncOkMs: Long? = nowMs,
        notified: String? = null,
        dismissed: String? = null,
        foreground: Boolean = false,
        allowed: Boolean = true,
    ) = seasonNotice(state.timeline, me, nowMs, lastSyncOkMs, notified, dismissed, foreground, allowed)

    @Test
    fun theNotificationOnceForAPlayerWhoScored() {
        val state = state(claims)
        val at = nov.finalAtMs + 60_000
        assertEquals(SeasonNotice.Wait, notice(state, nov.finalAtMs - 1))
        val post = notice(state, at)
        assertTrue(post is SeasonNotice.Post, "$post")
        assertEquals(nov, post.result.season)
        assertEquals(2, post.result.rank)
        assertTrue(post.result.pointsTenths > 0)
        // Notified already, or its card was seen or closed first
        assertEquals(SeasonNotice.Wait, notice(state, at, notified = "2026-11"))
        assertEquals(SeasonNotice.Wait, notice(state, at, notified = "2026-10", dismissed = "2026-11"))
        // Cleo did not score: marked, nothing posted
        assertEquals(SeasonNotice.MarkOnly(nov), notice(state, at, me = "cleo"))
    }

    @Test
    fun noNotificationFromAStaleLog() {
        val state = state(claims)
        val at = nov.finalAtMs + 60_000
        // The last good sync was before finality (offline since): wait, unmarked, for a sync after it
        assertEquals(SeasonNotice.Wait, notice(state, at, lastSyncOkMs = nov.finalAtMs - 1))
        assertEquals(SeasonNotice.Wait, notice(state, at, lastSyncOkMs = null))
        assertTrue(notice(state, at, lastSyncOkMs = nov.finalAtMs) is SeasonNotice.Post)
    }

    @Test
    fun noNotificationOnScreenWithoutPermissionOrLate() {
        val state = state(claims)
        val at = nov.finalAtMs + 60_000
        assertEquals(SeasonNotice.MarkOnly(nov), notice(state, at, foreground = true))
        assertEquals(SeasonNotice.MarkOnly(nov), notice(state, at, allowed = false))
        // More than a day past final: old news, the card on the map says it
        val late = nov.finalAtMs + SEASON_NOTIFY_WINDOW_MS
        assertTrue(notice(state, late) is SeasonNotice.Post)
        assertEquals(SeasonNotice.MarkOnly(nov), notice(state, late + 1))
    }

    @Test
    fun seenKeysNeverGoBack() {
        assertEquals("2026-11", advanceSeen(null, "2026-11"))
        assertEquals("2026-12", advanceSeen("2026-11", "2026-12"))
        assertEquals("2026-12", advanceSeen("2026-12", "2026-11"))
        assertEquals("2026-12", advanceSeen("2026-12", "2026-12"))
        assertEquals("2026-11", advanceSeen("2026-11", "garbage"))
        assertEquals(null, advanceSeen(null, "2026-13"))
        // An unreadable stored key is overwritten
        assertEquals("2026-11", advanceSeen("garbage", "2026-11"))
    }

    @Test
    fun seenKeys() {
        assertTrue(isAfterSeen(nov, null))
        assertTrue(isAfterSeen(nov, "garbage"))
        assertTrue(isAfterSeen(nov, "2026-10"))
        assertFalse(isAfterSeen(nov, "2026-11"))
        assertFalse(isAfterSeen(nov, "2027-01"))
        assertNull(wrapUpSeason(nov.next().startMs + DAY))
        assertEquals(nov, wrapUpSeason(nov.finalAtMs))
    }
}
