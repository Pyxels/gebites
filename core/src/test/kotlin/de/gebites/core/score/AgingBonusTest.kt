package de.gebites.core.score

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.story.ClaimState
import de.gebites.core.story.runStoryOf
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.ReplayInputs
import de.gebites.core.territory.TimelineEntry
import de.gebites.core.territory.World
import de.gebites.core.territory.WorldSnapshot
import de.gebites.core.territory.land
import java.time.Instant
import java.time.LocalDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HA = 10_000.0
private const val DAY_MINUTES = 1_440.0

/** Aging (rule 30), the group bonus (rule 31) and the steal bonus (rule 32), and the breakdown of the points. */
class AgingBonusTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    /** Epoch ms of a wall-clock time in German time, like "2026-12-15T00:00". */
    private fun berlin(local: String) =
        LocalDateTime
            .parse(local)
            .atZone(SEASON_ZONE)
            .toInstant()
            .toEpochMilli()

    private fun claim(
        seq: Long,
        player: String,
        atMs: Long,
        sideM: Double = 100.0,
        xM: Double = 0.0,
        jointWith: Long? = null,
        runId: String = "r$seq",
        closing: Boolean = false,
        yM: Double = 0.0,
    ) = ClaimDto(
        seq,
        player,
        runId,
        atMs,
        GeoCodec.toCoords(land(sideM, xM, yM)),
        jointWith = jointWith,
        closing = closing,
    )

    private fun near(
        expected: Double,
        actual: Double,
        what: String = "",
    ) = assertEquals(expected, actual, maxOf(1e-9, expected * 1e-6), what)

    private val nov = Season(2026, 11)
    private val dec = Season(2026, 12)
    private val jan = Season(2027, 1)

    private fun rows(
        world: World,
        season: Season,
        nowMs: Long,
    ): Map<String, Standing> = Scoring.standings(world.timeline, season, nowMs).rows.associateBy { it.playerId }

    @Test
    fun landEarnsLessInSteps() {
        val s = Aging.STEP_MINUTES
        assertEquals(100 * s, Aging.percentMinutes(0, 0, s))
        // To the minute: the last fresh minute, then the first at 75 %
        assertEquals(100L + 75, Aging.percentMinutes(0, s - 1, s + 1))
        assertEquals(75L + 50, Aging.percentMinutes(0, 2 * s - 1, 2 * s + 1))
        assertEquals(50L + 25, Aging.percentMinutes(0, 3 * s - 1, 3 * s + 1))
        assertEquals(25L + 10, Aging.percentMinutes(0, 4 * s - 1, 4 * s + 1))
        // The floor holds forever
        assertEquals(10L * 1_000, Aging.percentMinutes(0, 100 * s, 100 * s + 1_000))
        assertEquals(listOf(100, 75, 50, 25, 10, 10), (0..5).map { Aging.percent(it * s) })
        assertEquals(0, GroupBonus.percent(1))
        assertEquals(listOf(5, 10, 15, 20, 20), (2..6).map { GroupBonus.percent(it) })
    }

    @Test
    fun aStepChangesToTheMinute() {
        // 30 days after November 1 is December 1: all of December up to the 31st at 75 %, then 50 %
        val claimed = berlin("2026-11-01T00:00")
        val w = World.replay(listOf(claim(1, "a", claimed)))
        val area =
            w.timeline
                .last()
                .areas
                .getValue("a")
        val boundary = berlin("2026-12-31T00:00")
        val before = rows(w, dec, boundary).getValue("a")
        near(area / HA * 30 * 0.75, before.exactPoints, "30 days at 75 %")
        near(area / HA * 30 * 0.25, before.breakdown.agingCost, "aging cost")
        val after = rows(w, dec, boundary + 60_000).getValue("a")
        near(area / HA * (30 * 0.75 + 0.5 / DAY_MINUTES), after.exactPoints, "and a minute at 50 %")
        assertEquals(AgingState(75, berlin("2026-12-01T00:00"), 50, boundary), Aging.stateOf(claimed, boundary - 1))
        assertEquals(
            AgingState(50, boundary, 25, boundary + Aging.STEP_MINUTES * 60_000),
            Aging.stateOf(claimed, boundary),
        )
        // The graph bends there and ends where the standings are
        val graph = assertNotNullGraph(seasonGraph(w.timeline, dec, boundary + 3_600_000, listOf("a"), "a"))
        assertTrue(boundary in graph.timesMs)
        near(
            rows(w, dec, boundary + 3_600_000).getValue("a").exactPoints,
            graph.lines
                .single()
                .values
                .last(),
        )
    }

    private fun assertNotNullGraph(g: SeasonGraph?): SeasonGraph {
        assertTrue(g != null)
        return g
    }

    @Test
    fun oldLandNeverEarnsLessThanTheFloor() {
        val claimed = ms("2026-06-01T00:00:00Z")
        val w = World.replay(listOf(claim(1, "a", claimed)))
        val area =
            w.timeline
                .last()
                .areas
                .getValue("a")
        val a = rows(w, dec, berlin("2026-12-02T00:00")).getValue("a")
        near(area / HA * 0.1, a.exactPoints)
        near(area / HA * 0.9, a.breakdown.agingCost)
        val state = Aging.stateOf(claimed, berlin("2026-12-02T00:00"))
        assertEquals(10, state.percent)
        assertNull(state.nextPercent)
        assertNull(state.nextAtMs)
        // Hectares do not age
        assertEquals(area, a.areaM2)
    }

    @Test
    fun aNewClaimMakesLandFreshAgainAsItsOwnPiece() {
        val w =
            World.replay(
                listOf(
                    claim(1, "a", ms("2026-06-01T00:00:00Z"), sideM = 200.0),
                    claim(2, "a", berlin("2026-12-01T00:00"), xM = 50.0),
                ),
            )
        val pieces = w.territory.pieces.toList()
        assertEquals(listOf(1L, 2L), pieces.map { it.seq })
        assertEquals(30_000.0, pieces[0].areaM2, 30.0, "the old land around the new loop")
        assertEquals(10_000.0, pieces[1].areaM2, 10.0, "the new loop")
        val a = rows(w, dec, berlin("2026-12-02T00:00")).getValue("a")
        near(pieces[0].areaM2 / HA * 0.1 + pieces[1].areaM2 / HA, a.exactPoints)
    }

    @Test
    fun agedCoOwnedLandEarnsTheGroupBonusOnTheAgedPoints() {
        val t = berlin("2026-11-01T00:00")
        val w =
            World.replay(
                listOf(
                    claim(1, "a", t - 120_000),
                    claim(2, "b", t - 60_000, jointWith = 1),
                    claim(3, "c", t, jointWith = 1),
                ),
            )
        val area =
            w.timeline
                .last()
                .areas
                .getValue("a")
        val rows = rows(w, dec, berlin("2026-12-02T00:00"))
        for (p in listOf("a", "b", "c")) {
            val r = rows.getValue(p)
            near(area / HA * 0.75, r.breakdown.land, "$p land")
            near(area / HA * 0.075, r.breakdown.groupBonus, "$p group bonus")
            near(area / HA * 0.825, r.exactPoints, "$p: 75 % with 3 co-owners earns 82.5 %")
        }
    }

    @Test
    fun aDisputeLowersTheGroupBonusFromTheStart() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims =
            listOf(
                claim(1, "a", t),
                claim(2, "b", t + 60_000, jointWith = 1),
                claim(3, "c", t + 120_000, jointWith = 1),
            )
        val now = t + 86_400_000
        val joint = World.replay(claims)
        val area =
            joint.timeline
                .last()
                .areas
                .getValue("a")
        val minutes = DAY_MINUTES
        near(area / HA * (0.05 + 1_438 * 0.10) / minutes, rows(joint, dec, now).getValue("a").breakdown.groupBonus)
        // b says "we didn't run together": a and c share it from c's claim on, with 2 co-owners
        val void = LinkEventDto(1, LinkEvents.VOID, 2, null, "b", t + 3_600_000)
        val disputed = World.replay(claims, listOf(void))
        val a = rows(disputed, dec, now).getValue("a")
        near(area / HA * 1_438 * 0.05 / minutes, a.breakdown.groupBonus)
        near(area / HA * (1 + 1_438) / minutes, a.breakdown.land)
    }

    @Test
    fun landTakenFromCoOwnersPaysOnce() {
        val t = ms("2026-12-10T08:00:00Z")
        val w =
            World.replay(
                listOf(
                    claim(1, "a", t),
                    claim(2, "b", t + 60_000, jointWith = 1),
                    claim(3, "c", t + 3_600_000),
                ),
            )
        val effect = w.effects.getValue(3)
        val area = effect.claimM2
        near(area, effect.takenFrom.getValue("a"))
        near(area, effect.takenFrom.getValue("b"))
        near(area, effect.stolenM2, "once, not once per owner")
        val c = rows(w, dec, t + 7_200_000).getValue("c")
        near(StealBonus.points(area), c.breakdown.stealBonus)
        near(area / HA * 0.5, c.breakdown.stealBonus)
        // Paid at the claim, not before its minute is over
        assertNull(rows(w, dec, t + 3_600_000)["c"])
        // And only in its season
        assertEquals(0.0, rows(w, jan, berlin("2027-01-02T00:00")).getValue("c").breakdown.stealBonus)
    }

    @Test
    fun deletingARunTakesTheStealBonusAway() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims = listOf(claim(1, "a", t), claim(2, "c", t + 3_600_000))
        val now = t + 7_200_000
        assertTrue(rows(World.replay(claims), dec, now).getValue("c").breakdown.stealBonus > 0)
        // The stealing run deleted: no bonus
        val stealer = World.replay(claims, listOf(LinkEventDto(1, LinkEvents.RETRACT, 2, null, "c", now)))
        assertNull(rows(stealer, dec, now)["c"])
        // The victim's run deleted later: nothing was taken
        val victim = World.replay(claims, listOf(LinkEventDto(1, LinkEvents.RETRACT, 1, null, "a", now)))
        val c = rows(victim, dec, now).getValue("c")
        assertEquals(0.0, c.breakdown.stealBonus)
        assertEquals(0.0, victim.effects.getValue(2).stolenM2)
    }

    @Test
    fun landAddedByClosingALoopByHandPaysTheStealBonus() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims =
            listOf(
                claim(1, "a", t),
                claim(2, "c", t + 3_600_000, xM = 500.0, runId = "rc"),
                claim(3, "c", t + 7_200_000, runId = "rc", closing = true),
            )
        val w = World.replay(claims, checkpoints = CheckpointPolicy())
        val area = w.effects.getValue(3).claimM2
        near(area, w.effects.getValue(3).stolenM2)
        val now = t + 10_800_000
        near(StealBonus.points(area), rows(w, dec, now).getValue("c").breakdown.stealBonus)
        val state = ClaimState.of(w, claims, emptyList(), emptySet(), 1)
        val story = runStoryOf("rc", state, "c", now) { it }
        near(StealBonus.points(area), checkNotNull(story).stealPoints)
    }

    @Test
    fun eachRunnerOfAGroupGetsTheStealBonusForTheirOwnLoop() {
        val t = ms("2026-12-10T08:00:00Z")
        val w =
            World.replay(
                listOf(
                    claim(1, "a", t),
                    claim(2, "b", t + 3_600_000, sideM = 50.0),
                    // c ran with b around a's land, the larger loop; b's own loop took a part of it first
                    claim(3, "c", t + 3_660_000, jointWith = 2),
                ),
            )
        val bTook = w.effects.getValue(2)
        val cTook = w.effects.getValue(3)
        assertEquals(2_500.0, bTook.stolenM2, 2.5, "b's loop")
        // c's loop took the rest from a, and co-owns what b took from a: in full
        assertEquals(cTook.claimM2, cTook.stolenM2, 1.0, "c's loop")
        assertEquals(listOf("a"), cTook.stolenFrom.keys.toList())
        assertTrue("b" !in cTook.takenFrom, "b keeps their land as a co-owner")
        val rows = rows(w, dec, t + 7_200_000)
        near(StealBonus.points(bTook.stolenM2), rows.getValue("b").breakdown.stealBonus)
        near(StealBonus.points(cTook.stolenM2), rows.getValue("c").breakdown.stealBonus)
    }

    @Test
    fun aBreakdownAddsUpToThePoints() {
        val claims =
            listOf(
                // a's old land far away ages
                claim(1, "a", ms("2026-10-15T00:00:00Z"), xM = 1_000.0),
                claim(2, "e", ms("2026-11-20T00:00:00Z")),
                // a and b take e's land together
                claim(3, "a", ms("2026-12-05T00:00:00Z")),
                claim(4, "b", ms("2026-12-05T00:01:00Z"), jointWith = 3),
            )
        val inside = land(100.0).interiorPoint
        val landmark = LandmarkPoint("l1", inside.x, inside.y, ms("2026-11-25T00:00:00Z"))
        val w = World.replay(claims, landmarks = listOf(landmark))
        val now = ms("2026-12-20T00:00:00Z")
        val rows = rows(w, dec, now)
        for (p in listOf("a", "b", "e")) {
            val r = rows.getValue(p)
            val b = r.breakdown
            near(r.exactPoints, b.land + b.groupBonus + b.stealBonus + b.landmarks, "$p adds up")
            val shown = b.shown(r.shownTenths)
            assertEquals(r.shownTenths, shown.land + shown.groupBonus + shown.stealBonus + shown.landmarks, p)
        }
        val a = rows.getValue("a").breakdown
        assertTrue(a.land > 0 && a.agingCost > 0 && a.groupBonus > 0 && a.stealBonus > 0 && a.landmarks > 0, "$a")
        // The landmark's bonus neither ages nor gets the group bonus: 20 ha a day from December 5
        near(LANDMARK_M2 / HA * 15, a.landmarks)
    }

    @Test
    fun aJoinerWhoseLandWasTakenTakesTheStealBonusAway() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims = listOf(claim(1, "a", t), claim(2, "b", t + 3_600_000), claim(3, "a", t + 3_660_000, jointWith = 2))
        // Alone, b's run took a's land
        assertTrue(
            World
                .replay(claims.take(2))
                .effects
                .getValue(2)
                .stolenM2 > 0,
        )
        // a ran with b: they share it, nothing was taken, from the start
        val w = World.replay(claims)
        assertEquals(0.0, w.effects.getValue(2).stolenM2)
        assertEquals(emptyMap(), w.effects.getValue(2).stolenFrom)
        assertEquals(0.0, w.effects.getValue(3).stolenM2)
        val rows = rows(w, dec, t + 7_200_000)
        assertEquals(0.0, rows.getValue("a").breakdown.stealBonus)
        assertEquals(0.0, rows.getValue("b").breakdown.stealBonus)
        // A dispute makes a's run solo again: it takes the land back from b and pays for it
        val void = LinkEventDto(1, LinkEvents.VOID, 3, null, "b", t + 7_200_000)
        val disputed = World.replay(claims, listOf(void))
        assertTrue(disputed.effects.getValue(2).stolenM2 > 0)
        assertTrue(disputed.effects.getValue(3).stolenM2 > 0)
    }

    @Test
    fun aRunTogetherPaysNothingForAPartnersLandInItsRunnersOwnPart() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims =
            listOf(
                // a's older land east of the run, x's to the north
                claim(1, "a", t, xM = 150.0),
                claim(2, "x", t, yM = 150.0),
                claim(3, "a", t + 3_600_000),
                // b ran with a, a larger loop: its own part takes 50 m x 100 m of each
                claim(4, "b", t + 3_660_000, sideM = 200.0, jointWith = 3),
            )
        val w = World.replay(claims)
        val b = w.effects.getValue(4)
        assertEquals(5_000.0, b.stolenM2, 5.0, "only the outsider's land pays")
        assertEquals(listOf("x"), b.stolenFrom.keys.toList())
        assertEquals(5_000.0, b.takenFrom.getValue("a"), 5.0, "a is still told")
        val rows = rows(w, dec, t + 7_200_000)
        near(StealBonus.points(b.stolenM2), rows.getValue("b").breakdown.stealBonus)
        // A dispute splits the group: b's run is solo and pays for all of a's land it took
        val void = LinkEventDto(1, LinkEvents.VOID, 4, null, "a", t + 7_200_000)
        val solo = World.replay(claims, listOf(void)).effects.getValue(4)
        assertEquals(20_000.0, solo.stolenM2, 20.0)
        assertEquals(15_000.0, solo.stolenFrom.getValue("a"), 15.0)
    }

    @Test
    fun aJoinersLandOutsideTheSharedPartTakenByTheFirstRunPaysNothing() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims =
            listOf(
                claim(1, "b", t, xM = 150.0),
                // a's larger loop takes 50 m x 100 m of b's land, outside the loop b ran with a
                claim(2, "a", t + 3_600_000, sideM = 200.0),
                claim(3, "b", t + 3_660_000, jointWith = 2),
            )
        val alone = World.replay(claims.take(2)).effects.getValue(2)
        assertEquals(5_000.0, alone.stolenM2, 5.0)
        val w = World.replay(claims)
        val a = w.effects.getValue(2)
        assertEquals(0.0, a.stolenM2)
        assertEquals(emptyMap(), a.stolenFrom)
        assertEquals(5_000.0, a.takenFrom.getValue("b"), 5.0, "b is still told")
        assertEquals(0.0, rows(w, dec, t + 7_200_000).getValue("a").breakdown.stealBonus)
        // Disputed, a's run pays for it again
        val void = LinkEventDto(1, LinkEvents.VOID, 3, null, "a", t + 7_200_000)
        val disputed = World.replay(claims, listOf(void)).effects.getValue(2)
        assertEquals(5_000.0, disputed.stolenM2, 5.0)
    }

    @Test
    fun aLaterJoinerTakesAwayTheBonusAMembersOwnPartGotForTheirLand() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims =
            listOf(
                claim(1, "c", t, xM = 150.0),
                claim(2, "a", t + 3_600_000),
                // b ran with a, and b's own part took 50 m x 100 m of c's land
                claim(3, "b", t + 3_660_000, sideM = 200.0, jointWith = 2),
                // c ran with them too
                claim(4, "c", t + 3_720_000, jointWith = 2),
            )
        val before = World.replay(claims.take(3)).effects.getValue(3)
        assertEquals(5_000.0, before.stolenM2, 5.0)
        val w = World.replay(claims)
        assertEquals(0.0, w.effects.getValue(3).stolenM2)
        assertEquals(0.0, rows(w, dec, t + 7_200_000).getValue("b").breakdown.stealBonus)
    }

    @Test
    fun aGroupOverItsRunnersOwnLandPaysNothing() {
        val t = ms("2026-12-10T08:00:00Z")
        val w =
            World.replay(
                listOf(
                    claim(1, "a", t),
                    claim(2, "b", t, xM = 100.0),
                    claim(3, "a", t + 3_600_000, sideM = 200.0),
                    claim(4, "b", t + 3_660_000, sideM = 200.0, jointWith = 3),
                    claim(5, "c", t + 3_720_000, sideM = 200.0, jointWith = 3),
                ),
            )
        for (seq in 3L..5L) assertEquals(0.0, w.effects.getValue(seq).stolenM2, "claim $seq")
        val rows = rows(w, dec, t + 7_200_000)
        for (p in listOf("a", "b", "c")) assertEquals(0.0, rows.getValue(p).breakdown.stealBonus, p)
    }

    @Test
    fun anOutsidersLandPaysEachRunnerOfTheGroup() {
        val t = ms("2026-12-10T08:00:00Z")
        val w =
            World.replay(
                listOf(
                    claim(1, "x", t),
                    claim(2, "a", t + 3_600_000),
                    claim(3, "b", t + 3_660_000, jointWith = 2),
                    claim(4, "c", t + 3_720_000, jointWith = 2),
                ),
            )
        val area = w.effects.getValue(2).claimM2
        for (seq in 2L..4L) {
            assertEquals(area, w.effects.getValue(seq).stolenM2, 1.0, "claim $seq")
            assertEquals(
                listOf("x"),
                w.effects
                    .getValue(seq)
                    .stolenFrom.keys
                    .toList(),
                "claim $seq",
            )
        }
        val rows = rows(w, dec, t + 7_200_000)
        for (p in listOf(
            "a",
            "b",
            "c",
        )) {
            assertEquals(StealBonus.points(area), rows.getValue(p).breakdown.stealBonus, 1e-4)
        }
    }

    @Test
    fun theGraphEndsExactlyWhereTheStandingsAre() {
        val claims =
            listOf(
                claim(1, "a", berlin("2026-11-01T00:00"), sideM = 200.0),
                claim(2, "b", ms("2026-12-15T10:00:30Z")),
                claim(3, "c", ms("2026-12-20T10:00:00Z"), xM = 150.0, jointWith = 2),
            )
        val w = World.replay(claims)
        val now = berlin("2026-12-31T12:00")
        val ids = listOf("a", "b", "c")
        val graph = assertNotNullGraph(seasonGraph(w.timeline, dec, now, ids, "a"))
        val rows = rows(w, dec, now)
        for (line in graph.lines) {
            assertEquals(
                rows.getValue(line.playerId).exactPoints,
                line.values.last(),
                line.playerId,
            )
        }
        // It bends at the aging step and jumps the minute after the steal
        assertTrue(berlin("2026-12-31T00:00") in graph.timesMs)
        assertTrue(ms("2026-12-15T10:01:00Z") in graph.timesMs)
    }

    @Test
    fun theShownPartsAlwaysAddUpToTheShownScore() {
        val random = Random(7)
        repeat(20_000) {
            val scale = listOf(0.3, 3.0, 30.0, 3_000.0)[it % 4]
            val b =
                PointsBreakdown(
                    land = random.nextDouble() * scale,
                    agingCost = random.nextDouble() * scale,
                    groupBonus = if (random.nextBoolean()) random.nextDouble() * scale / 5 else 0.0,
                    stealBonus = if (random.nextBoolean()) random.nextInt(40) * 0.05 else 0.0,
                    landmarks = if (random.nextBoolean()) random.nextInt(3) * 20.0 * random.nextDouble() else 0.0,
                )
            val tenths = shownTenths(b.total)
            val s = b.shown(tenths)
            assertEquals(tenths, s.land + s.groupBonus + s.stealBonus + s.landmarks, "$b")
            assertTrue(listOf(s.land, s.groupBonus, s.stealBonus, s.landmarks, s.agingCost).all { v -> v >= 0 }, "$b")
        }
    }

    @Test
    fun aStealInTheLastMinuteOfASeasonCountsInIt() {
        val claims =
            listOf(claim(1, "a", ms("2026-12-20T08:00:00Z")), claim(2, "c", berlin("2026-12-31T23:59") + 30_000))
        val w = World.replay(claims)
        val area = w.effects.getValue(2).stolenM2
        assertTrue(area > 0)
        val end = berlin("2027-01-01T00:00")
        assertEquals(StealBonus.points(area), rows(w, dec, end).getValue("c").breakdown.stealBonus, 1e-7)
        assertEquals(0.0, rows(w, jan, end + 3_600_000).getValue("c").breakdown.stealBonus)
        // In the 48 hours of grace a's run is deleted: nothing was taken, the provisional December changes
        val graceMs = end + 24 * 3_600_000
        val deleted = World.replay(claims, listOf(LinkEventDto(1, LinkEvents.RETRACT, 1, null, "a", graceMs)))
        val standings = Scoring.standings(deleted.timeline, dec, graceMs)
        assertTrue(standings.provisional)
        assertEquals(
            0.0,
            standings.rows
                .single { it.playerId == "c" }
                .breakdown.stealBonus,
        )
    }

    @Test
    fun aRestoredWorldWithinTheWindowGivesAJoinerTheSameAsAFullReplay() {
        val t = ms("2026-12-10T08:00:00Z")
        val claims =
            listOf(
                claim(1, "x", t),
                claim(2, "a", t + 3_600_000),
                claim(3, "b", t + 3_660_000, jointWith = 2),
                claim(4, "x", t + 20 * 3_600_000, xM = 300.0),
                claim(5, "c", t + 30 * 3_600_000, jointWith = 2),
                claim(6, "a", t + 31 * 3_600_000, xM = 50.0),
            )
        val policy = CheckpointPolicy(every = 2)
        for (cut in 1 until claims.size) {
            val head = ReplayInputs(claims.take(cut), checkpoints = policy)
            val bytes = WorldSnapshot.encode(head.replay(), head, "test")
            val all = ReplayInputs(claims, checkpoints = policy)
            val hit = WorldSnapshot.restore(bytes, all, "test") as WorldSnapshot.Hit
            val world = hit.world.also { w -> hit.tail.forEach(w::apply) }
            val full = all.replay()
            assertEquals(full.timeline, world.timeline, "cut at $cut")
            assertEquals(full.effects, world.effects, "cut at $cut")
            assertTrue(WorldSnapshot.encode(full, all, "test").contentEquals(WorldSnapshot.encode(world, all, "test")))
        }
        // c joined 30 hours after a's run, within the window of b's: paid for x's land too
        assertTrue(
            World
                .replay(claims)
                .effects
                .getValue(5)
                .stolenM2 > 0,
        )
    }
}
