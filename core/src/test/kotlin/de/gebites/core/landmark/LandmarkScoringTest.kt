package de.gebites.core.landmark

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.joint.LinkEvents
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The landmark bonus in the shared scoring: whoever holds a landmark's point earns it from its approval on. */
class LandmarkScoringTest {
    private val proj = LocalProjection(50.1, 8.6)

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private val dec = Season(2026, 12)

    /** A claim of a [sideM] square with its south west corner at [xM]/[yM] metres. */
    private fun claim(
        seq: Long,
        player: String,
        at: String,
        sideM: Double = 100.0,
        xM: Double = 0.0,
        yM: Double = 0.0,
        jointWith: Long? = null,
    ) = ClaimDto(seq, player, "run-$seq", ms(at), GeoCodec.toCoords(land(sideM, xM, yM)), jointWith)

    /** A landmark at [xM]/[yM] metres, approved at [approved]. */
    private fun landmark(
        approved: String,
        xM: Double = 50.0,
        yM: Double = 50.0,
        id: String = "l1",
    ) = LandmarkPoint(id, proj.lon(xM), proj.lat(yM), ms(approved))

    /** Each player's exact points in [season] at [now], with [landmarks] less without them: the bonus alone. */
    private fun bonus(
        claims: List<ClaimDto>,
        landmarks: List<LandmarkPoint>,
        now: String,
        season: Season = dec,
        links: List<LinkEventDto> = emptyList(),
    ): Map<String, Double> {
        val with = Scoring.standings(World.replay(claims, links, landmarks = landmarks).timeline, season, ms(now))
        val without = Scoring.standings(World.replay(claims, links).timeline, season, ms(now))
        val base = without.rows.associate { it.playerId to it.exactPoints }
        return with.rows
            .associate { it.playerId to it.exactPoints - (base[it.playerId] ?: 0.0) }
            .filterValues { it > 1e-9 }
    }

    private fun assertBonus(
        expected: Map<String, Double>,
        actual: Map<String, Double>,
    ) {
        assertEquals(expected.keys, actual.keys)
        for ((p, v) in expected) assertEquals(v, actual.getValue(p), 1e-6, p)
    }

    @Test
    fun theHolderEarnsTwentyPointsADay() {
        val claims = listOf(claim(1, "a", "2026-12-02T00:00:00Z"))
        val l = listOf(landmark("2026-12-03T00:00:00Z"))
        assertBonus(mapOf("a" to 20.0), bonus(claims, l, "2026-12-04T00:00:00Z"))
        assertBonus(mapOf("a" to 40.0), bonus(claims, l, "2026-12-05T00:00:00Z"))
        // The land is still land only
        val s = Scoring.standings(World.replay(claims, landmarks = l).timeline, dec, ms("2026-12-04T00:00:00Z"))
        val plain = Scoring.standings(World.replay(claims).timeline, dec, ms("2026-12-04T00:00:00Z"))
        assertEquals(plain.rows.single().areaM2, s.rows.single().areaM2)
    }

    @Test
    fun nothingBeforeTheApprovalThenFromItsMinute() {
        val claims = listOf(claim(1, "a", "2026-12-02T00:00:00Z"))
        val l = listOf(landmark("2026-12-03T12:00:30Z"))
        assertBonus(emptyMap(), bonus(claims, l, "2026-12-03T12:00:00Z"))
        // Approved within 12:00, so the whole minute counts once it is over
        assertBonus(emptyMap(), bonus(claims, l, "2026-12-03T12:00:59Z"))
        assertBonus(mapOf("a" to 20.0 / 1_440), bonus(claims, l, "2026-12-03T12:01:00Z"))
    }

    @Test
    fun anUnheldLandmarkEarnsNothing() {
        val claims = listOf(claim(1, "a", "2026-12-02T00:00:00Z"))
        val far = listOf(landmark("2026-12-03T00:00:00Z", xM = 500.0))
        assertBonus(emptyMap(), bonus(claims, far, "2026-12-05T00:00:00Z"))
    }

    @Test
    fun aLandmarkChangesHandsWithTheLand() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                // b's square covers the point at 50/50 from 30/30
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 30.0, yM = 30.0),
                // c's square lies beside it: the point stays b's
                claim(3, "c", "2026-12-04T12:00:00Z", xM = 200.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z"))
        assertBonus(mapOf("a" to 20.0, "b" to 20.0), bonus(claims, l, "2026-12-05T00:00:00Z"))
    }

    @Test
    fun aClaimBeforeTheApprovalSetsTheHolder() {
        // b takes the point a day before the approval: a never earns
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-02T12:00:00Z", xM = 30.0, yM = 30.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z"))
        assertBonus(mapOf("b" to 20.0), bonus(claims, l, "2026-12-04T00:00:00Z"))
    }

    @Test
    fun everyCoOwnerGetsTheFullBonus() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                // b ran with a, 50 m further east: x 50 to 100 is shared
                claim(2, "b", "2026-12-02T01:00:00Z", xM = 50.0, jointWith = 1),
            )
        val shared = listOf(landmark("2026-12-03T00:00:00Z", xM = 75.0))
        assertBonus(mapOf("a" to 20.0, "b" to 20.0), bonus(claims, shared, "2026-12-04T00:00:00Z"))
        // a's solo part stays a's alone
        val solo = listOf(landmark("2026-12-03T00:00:00Z", xM = 25.0))
        assertBonus(mapOf("a" to 20.0), bonus(claims, solo, "2026-12-04T00:00:00Z"))
        // b's solo part
        val bOnly = listOf(landmark("2026-12-03T00:00:00Z", xM = 125.0))
        assertBonus(mapOf("b" to 20.0), bonus(claims, bOnly, "2026-12-04T00:00:00Z"))
        // Two landmarks add up
        val both = shared + solo.map { it.copy(id = "l2") }
        assertBonus(mapOf("a" to 40.0, "b" to 20.0), bonus(claims, both, "2026-12-04T00:00:00Z"))
    }

    @Test
    fun aDeletedRunGivesTheLandmarkBack() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-03T12:00:00Z", xM = 30.0, yM = 30.0),
            )
        val retract = LinkEventDto(1, LinkEvents.RETRACT, 2, null, "b", ms("2026-12-04T00:00:00Z"))
        val l = listOf(landmark("2026-12-03T00:00:00Z"))
        assertBonus(mapOf("a" to 10.0, "b" to 10.0), bonus(claims, l, "2026-12-04T00:00:00Z"))
        assertBonus(mapOf("a" to 20.0), bonus(claims, l, "2026-12-04T00:00:00Z", links = listOf(retract)))
    }

    @Test
    fun claimByClaimGivesTheSameTimelineAsAtOnce() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-04T00:00:00Z", xM = 30.0, yM = 30.0),
            )
        val l = listOf(landmark("2026-12-03T00:00:00Z"), landmark("2026-12-05T00:00:00Z", xM = 60.0, id = "l2"))
        val stepwise = World(landmarks = l)
        stepwise.apply(claims[0])
        // Both approvals come after the only claim so far: they end the timeline
        assertEquals(
            listOf(
                ms("2026-12-02T00:00:00Z") to emptyMap(),
                ms("2026-12-03T00:00:00Z") to mapOf("a" to LANDMARK_M2),
                ms("2026-12-05T00:00:00Z") to mapOf("a" to 2 * LANDMARK_M2),
            ),
            stepwise.timeline.map { it.tMs to it.bonusM2 },
        )
        stepwise.apply(claims[1])
        val atOnce = World.replay(claims, landmarks = l)
        assertEquals(atOnce.timeline, stepwise.timeline)
        assertEquals(
            listOf(
                ms("2026-12-02T00:00:00Z") to emptyMap(),
                ms("2026-12-03T00:00:00Z") to mapOf("a" to LANDMARK_M2),
                ms("2026-12-04T00:00:00Z") to mapOf("b" to LANDMARK_M2),
                ms("2026-12-05T00:00:00Z") to mapOf("b" to 2 * LANDMARK_M2),
            ),
            atOnce.timeline.map { it.tMs to it.bonusM2 },
        )
    }

    @Test
    fun theBonusStopsAtTheSeasonEndAndStartsAgain() {
        val nov = Season(2026, 11)
        val claims = listOf(claim(1, "a", "2026-11-20T00:00:00Z"))
        // Approved a day before November ends (Berlin: 23:00 UTC on Nov 30 is midnight)
        val l = listOf(LandmarkPoint("l1", proj.lon(50.0), proj.lat(50.0), nov.endMs - 86_400_000))
        val now = "2026-12-02T00:00:00Z"
        assertBonus(mapOf("a" to 20.0), bonus(claims, l, now, nov))
        val decSoFar = (ms(now) - dec.startMs).toDouble() / (86_400_000)
        assertBonus(mapOf("a" to 20.0 * decSoFar), bonus(claims, l, now, dec))
    }

    @Test
    fun aFinalSeasonNeverChanges() {
        val nov = Season(2026, 11)
        val claims = listOf(claim(1, "a", "2026-11-20T00:00:00Z"))
        val novMark = LandmarkPoint("l1", proj.lon(50.0), proj.lat(50.0), ms("2026-11-25T00:00:00Z"))
        val now = nov.finalAtMs + 86_400_000
        val before = Scoring.standings(World.replay(claims, landmarks = listOf(novMark)).timeline, nov, now)
        assertTrue(before.final)
        // What happens after it is final: a landmark approved now on the same land, b taking the point in December
        val later = claims + claim(2, "b", "2026-12-03T12:00:00Z", xM = 30.0, yM = 30.0)
        val decMark = LandmarkPoint("l2", proj.lon(20.0), proj.lat(20.0), now)
        val after =
            Scoring.standings(World.replay(later, landmarks = listOf(novMark, decMark)).timeline, nov, now)
        assertEquals(before, after)
        // An approval in the season counts only from its minute: none of the past changes
        val minute = Math.floorDiv(now, MS_PER_MINUTE) * MS_PER_MINUTE
        val decBefore = Scoring.standings(World.replay(later, landmarks = listOf(novMark)).timeline, dec, minute)
        val decAfter =
            Scoring.standings(World.replay(later, landmarks = listOf(novMark, decMark)).timeline, dec, minute)
        assertEquals(decBefore, decAfter)
    }

    @Test
    fun anApprovalAndAClaimInTheSameMinute() {
        val a = claim(1, "a", "2026-12-02T00:00:00Z")
        // b takes the point at 12:00:10, the landmark is approved at 12:00:40: b's from 12:00
        val bFirst = listOf(a, claim(2, "b", "2026-12-03T12:00:10Z", xM = 30.0, yM = 30.0))
        val late = listOf(landmark("2026-12-03T12:00:40Z"))
        assertBonus(mapOf("b" to 20.0 / 1_440 * 60), bonus(bFirst, late, "2026-12-03T13:00:00Z"))
        // Approved at 12:00:05, b takes it at 12:00:40: still b's from 12:00, a gets nothing
        val bLater = listOf(a, claim(2, "b", "2026-12-03T12:00:40Z", xM = 30.0, yM = 30.0))
        val early = listOf(landmark("2026-12-03T12:00:05Z"))
        assertBonus(mapOf("b" to 20.0 / 1_440 * 60), bonus(bLater, early, "2026-12-03T13:00:00Z"))
        assertEquals(
            listOf("2026-12-02T00:00:00Z", "2026-12-03T12:00:05Z", "2026-12-03T12:00:40Z").map(::ms),
            World.replay(bLater, landmarks = early).timeline.map { it.tMs },
        )
    }

    @Test
    fun aGroupMembersSoloClaimTakesTheSharedLandmark() {
        val claims =
            listOf(
                claim(1, "a", "2026-12-02T00:00:00Z"),
                claim(2, "b", "2026-12-02T01:00:00Z", xM = 50.0, jointWith = 1),
                // A day after the approval b runs alone over the shared point: theirs alone from then
                claim(3, "b", "2026-12-04T00:00:00Z", xM = 60.0),
            )
        val shared = listOf(landmark("2026-12-03T00:00:00Z", xM = 75.0))
        assertBonus(mapOf("a" to 20.0, "b" to 40.0), bonus(claims, shared, "2026-12-05T00:00:00Z"))
    }
}
