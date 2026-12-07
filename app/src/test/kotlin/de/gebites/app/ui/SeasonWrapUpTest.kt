package de.gebites.app.ui

import de.gebites.app.run.ClaimLog
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.score.Season
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L

class SeasonWrapUpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val nov = Season(2026, 11)

    private val owners =
        Owners(listOf(PlayerDto("bob", "Bob", 2), PlayerDto("cleo", "Cleo", 1)), PlayerDto("me", "Ann", 0))

    private fun state(claims: List<ClaimDto>): ClaimState =
        ClaimLog(tmp.newFolder()).also { it.append(claims) }.state.value

    /** Bob from Nov 10, me from Nov 20 on land of our own (4 ha each); Cleo never ran. */
    private val claims =
        listOf(
            claimOf(1, squareLoop(lat0 = 50.2), playerId = "bob", acceptedAtMs = nov.startMs + 9 * DAY),
            claimOf(2, playerId = "me", acceptedAtMs = nov.startMs + 19 * DAY),
        )

    private fun score(
        state: ClaimState,
        nowMs: Long,
    ) = buildScoreUi(state.timeline, nowMs, owners.meId, owners::resolve, owners.ids)

    private fun wrapUp(
        state: ClaimState,
        nowMs: Long,
        dismissed: String? = null,
    ) = seasonWrapUp(score(state, nowMs), state, owners, dismissed)

    @Test
    fun lastMonthIsProvisionalForTwoDaysThenFinal() {
        val state = state(claims)
        val inNov = score(state, nov.endMs - 1)
        assertNull(inNov.provisional)
        val grace = score(state, nov.endMs + DAY)
        assertEquals(nov, grace.provisional?.season)
        assertFalse(grace.history.first().final)
        val final = score(state, nov.finalAtMs)
        assertNull(final.provisional)
        assertTrue(final.history.first().final)
    }

    @Test
    fun theWrapUpShowsOnceTheSeasonIsFinal() {
        val state = state(claims)
        assertNull(wrapUp(state, nov.finalAtMs - 1))
        val w = assertNotNull(wrapUp(state, nov.finalAtMs))
        assertEquals(nov, w.season)
        // Bob held land 10 days longer: first; me second; Cleo scored nothing, so past seasons leave her out
        assertEquals(listOf("bob", "me"), w.top.map { it.owner.id })
        assertTrue(w.mine.owner.isMe)
        assertEquals(2, w.mine.rank)
        assertTrue(w.mine.areaM2 > 30_000, "${w.mine.areaM2}")
        val biggest = assertNotNull(w.biggest)
        assertEquals(state.effects.values.maxOf { it.claimM2 }, biggest.m2)
        // Still there later in the month, gone once dismissed
        assertNotNull(wrapUp(state, nov.finalAtMs + 10 * DAY))
        assertNull(wrapUp(state, nov.finalAtMs, dismissed = "2026-11"))
        // A newer dismissal covers it too; an older one does not
        assertNull(wrapUp(state, nov.finalAtMs, dismissed = "2026-12"))
        assertNotNull(wrapUp(state, nov.finalAtMs, dismissed = "2026-10"))
    }

    @Test
    fun noWrapUpForAMonthIDidNotScoreIn() {
        val state = state(claims.take(1))
        assertNull(wrapUp(state, nov.finalAtMs))
    }

    @Test
    fun theBiggestClaimIsOfThatSeasonOnly() {
        val state =
            state(
                claims +
                    claimOf(3, squareLoop(lat0 = 50.3), playerId = "cleo", acceptedAtMs = nov.endMs + 60_000),
            )
        val biggest = assertNotNull(biggestClaim(state, nov, owners))
        assertTrue(biggest.owner.id in setOf("bob", "me"))
        assertNull(biggestClaim(state, Season(2026, 10), owners))
    }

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
        assertNotNull(wrapUp(state, late + 1))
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
