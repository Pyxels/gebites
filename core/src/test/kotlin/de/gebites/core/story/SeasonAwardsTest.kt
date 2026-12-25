package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.score.Season
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

/** The season awards (rules 42 to 44). */
class SeasonAwardsTest {
    private val nov = Season(2026, 11)

    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double,
        day: Int,
        jointWith: Long? = null,
        hour: Int = 0,
        retracted: Boolean = false,
    ) = ClaimDto(
        seq,
        player,
        "run-$seq",
        nov.startMs + day * DAY + hour * HOUR,
        GeoCodec.toCoords(land(sideM, xM)),
        jointWith,
        retracted = retracted,
    )

    private fun awards(
        claims: List<ClaimDto>,
        me: String = "ann",
        landmarks: List<LandmarkPoint> = emptyList(),
    ): SeasonAwards {
        val world = World.replay(claims, emptyList(), CheckpointPolicy(), landmarks)
        val state = ClaimState.of(world, claims, emptyList(), landmarks.map { it.id }.toSet(), 1)
        return assertNotNull(seasonRecap(state, nov, me, nov.finalAtMs)).awards
    }

    private fun SeasonAwards.of(kind: AwardKind) = awards.firstOrNull { it.kind == kind }

    private fun ha(
        expected: Double,
        award: Award?,
    ) = assertEquals(expected, assertNotNull(award).value / 10_000, expected * 0.01)

    private val ann = listOf(listOf("ann"))
    private val bob = listOf(listOf("bob"))

    @Test
    fun eachWayToPlayHasItsWinner() {
        val a =
            awards(
                listOf(
                    // Bob claims 9 ha, Ann takes 4 of them and runs those again twice
                    claim(1, "bob", 300.0, 0.0, 1),
                    claim(2, "ann", 200.0, 0.0, 5),
                    claim(3, "ann", 200.0, 0.0, 10),
                    claim(4, "ann", 200.0, 0.0, 15),
                    // Another month's
                    claim(5, "cleo", 900.0, 5_000.0, 31),
                ),
            )
        assertEquals(
            listOf(AwardKind.BITE, AwardKind.THIEF, AwardKind.EXPLORER, AwardKind.GARDENER),
            a.awards.map { it.kind },
        )
        val bite = a.of(AwardKind.BITE)
        assertEquals(bob to nov.startMs + DAY, bite?.winners to bite?.atMs)
        ha(9.0, bite)
        val thief = a.of(AwardKind.THIEF)
        assertEquals(ann to "bob", thief?.winners to thief?.from)
        ha(4.0, thief)
        assertEquals(bob, a.of(AwardKind.EXPLORER)?.winners)
        ha(9.0, a.of(AwardKind.EXPLORER))
        // The same land counts each time it is run, whatever its age
        assertEquals(ann, a.of(AwardKind.GARDENER)?.winners)
        ha(8.0, a.of(AwardKind.GARDENER))
        // Ann won some, so no best place is told; Bob did too; Cleo has none
        assertNull(a.myBest)
    }

    @Test
    fun aPlayerWithoutAnAwardHearsTheirBestPlace() {
        val claims =
            listOf(
                claim(1, "bob", 300.0, 0.0, 1),
                claim(2, "cleo", 250.0, 1_000.0, 2),
                claim(3, "ann", 200.0, 2_000.0, 3),
                claim(4, "dan", 50.0, 3_000.0, 3),
            )
        val best = assertNotNull(awards(claims).myBest)
        // Third in both biggest bite and explorer: the first in the list
        assertEquals(AwardKind.BITE to 3, best.kind to best.rank)
        assertEquals(bob, best.winners)
        assertEquals(50_000.0, best.gap, 500.0)
        // Dan's 0.25 ha reach no award
        assertNull(awards(claims, "dan").myBest)
        assertNull(awards(claims, "nobody").myBest)
    }

    @Test
    fun equalValuesShareAnAwardAndDeletedRunsWinNone() {
        val a =
            awards(
                listOf(
                    claim(1, "bob", 200.0, 0.0, 1),
                    claim(2, "ann", 200.0, 1_000.0, 2),
                    claim(3, "cleo", 900.0, 5_000.0, 3, retracted = true),
                ),
            )
        val bite = assertNotNull(a.of(AwardKind.BITE))
        assertEquals(ann + bob, bite.winners)
        assertNull(bite.atMs)
        assertTrue(awards(listOf(claim(1, "ann", 50.0, 0.0, 1))).awards.isEmpty())
    }

    @Test
    fun aGroupsRunsCountTheLandAsBeforeTheFirstOfThemWhoeverSyncsFirst() {
        // Bob holds 4 ha. Then Ann and Bob run 9 ha around them together
        fun together(
            first: String,
            second: String,
        ) = World.replay(
            listOf(
                claim(1, "bob", 200.0, 0.0, 1),
                claim(2, first, 300.0, 0.0, 2),
                claim(3, second, 300.0, 0.0, 2, jointWith = 2, hour = 1),
            ),
        )
        for ((first, second) in listOf("ann" to "bob", "bob" to "ann")) {
            val effects = together(first, second).effects.values.associateBy { it.playerId }
            for (id in listOf("ann", "bob")) {
                val e = effects.getValue(id)
                assertEquals(5.0, e.newM2 / 10_000, 0.05, "$id's new land, $first first")
                assertEquals(if (id == "bob") 4.0 else 0.0, e.ownM2 / 10_000, 0.05, "$id's own land, $first first")
            }
        }
    }

    @Test
    fun aJoinersLandOutsideTheGroupCountsAsItIsNow() {
        // Ann runs 4 ha; Bob's run together reaches 100 m further, over 2 ha of new land
        val world =
            World.replay(
                listOf(claim(1, "ann", 200.0, 0.0, 1), claim(2, "bob", 200.0, 100.0, 1, jointWith = 1, hour = 1)),
            )
        assertEquals(4.0, world.effects.getValue(2).newM2 / 10_000, 0.05)
        // Alone Bob would have taken half of it from Ann
        val alone =
            World.replay(listOf(claim(1, "ann", 200.0, 0.0, 1), claim(2, "bob", 200.0, 100.0, 1, hour = 1)))
        assertEquals(2.0, alone.effects.getValue(2).newM2 / 10_000, 0.05)
    }

    @Test
    fun theDreamTeamIsThePairWithTheMostSharedLand() {
        val a =
            awards(
                listOf(
                    // Three run 4 ha together, then Bob and Cleo 1 ha more
                    claim(1, "ann", 200.0, 0.0, 1),
                    claim(2, "bob", 200.0, 0.0, 1, jointWith = 1, hour = 1),
                    claim(3, "cleo", 200.0, 0.0, 1, jointWith = 1, hour = 2),
                    claim(4, "cleo", 100.0, 1_000.0, 5),
                    claim(5, "bob", 100.0, 1_000.0, 5, jointWith = 4, hour = 1),
                ),
            )
        val team = a.of(AwardKind.TEAM)
        assertEquals(listOf(listOf("bob", "cleo")), team?.winners)
        ha(5.0, team)
        // Ann shares the explorer? No: she claimed 4 ha of new land, Bob and Cleo 5
        assertEquals(listOf(listOf("bob"), listOf("cleo")), a.of(AwardKind.EXPLORER)?.winners)
    }

    @Test
    fun anotherPairOfMineIsNoRivalOfMyTeam() {
        fun teams(vararg more: ClaimDto) =
            assertNotNull(
                awards(
                    listOf(
                        claim(1, "ann", 300.0, 0.0, 1),
                        claim(2, "bob", 300.0, 0.0, 1, jointWith = 1, hour = 1),
                        claim(3, "ann", 200.0, 1_000.0, 2),
                        claim(4, "cleo", 200.0, 1_000.0, 2, jointWith = 3, hour = 1),
                    ) + more,
                    "ann",
                ).of(AwardKind.TEAM),
            ).ranking
        val mine = teams()
        assertEquals(1 to 2, mine.mine?.rank to mine.reached)
        assertNull(mine.rival)
        val others =
            teams(
                claim(5, "dan", 100.0, 3_000.0, 3),
                claim(6, "eve", 100.0, 3_000.0, 3, jointWith = 5, hour = 1),
            )
        assertEquals(listOf("dan", "eve"), others.rival?.who)
        assertEquals(80_000.0, assertNotNull(others.gap), 800.0)
    }

    @Test
    fun landmarkDaysAddUpInWholeDays() {
        val at = land(200.0, 0.0).centroid
        val landmark = LandmarkPoint("l1", at.x, at.y, nov.startMs + 2 * DAY)
        val a =
            awards(
                listOf(claim(1, "ann", 200.0, 0.0, 1), claim(2, "bob", 200.0, 0.0, 12, hour = 6)),
                "bob",
                listOf(landmark),
            )
        // Ann from its approval on the 3rd to the 13th, 6:00: 10; Bob the 17 whole days left
        val keeper = assertNotNull(a.of(AwardKind.LANDMARKS))
        assertEquals(bob to 17.0, keeper.winners to keeper.value)
        val annsView =
            awards(
                listOf(claim(1, "ann", 200.0, 0.0, 1), claim(2, "bob", 300.0, 0.0, 12, hour = 6)),
                "ann",
                listOf(landmark),
            )
        // Ann won nothing here: second in all; the first in the list is told
        assertEquals(AwardKind.BITE to 2, annsView.myBest?.let { it.kind to it.rank })
    }

    @Test
    fun valuesCompareAsTheyShow() {
        assertEquals(100, shownCentiHa(9_998.0))
        assertEquals(99, shownCentiHa(9_940.0))
        assertEquals(1_230, shownCentiHa(123_400.0))
        assertEquals(34_000, shownCentiHa(3_404_000.0))
    }

    @Test
    fun theStoryShowsTheFirstThreeMyPlaceAndWhoIsNextToMe() {
        val claims =
            listOf(
                claim(1, "bob", 400.0, 0.0, 1),
                claim(2, "cleo", 300.0, 1_000.0, 2),
                claim(3, "eve", 300.0, 3_000.0, 2),
                claim(4, "ann", 200.0, 2_000.0, 3),
                claim(5, "dan", 50.0, 4_000.0, 3),
            )

        fun bite(me: String) = assertNotNull(awards(claims, me).of(AwardKind.BITE)).ranking
        val anns = bite("ann")
        // Dan's 0.25 ha do not count
        assertEquals(4, anns.reached)
        assertEquals(listOf(1 to "bob", 2 to "cleo", 2 to "eve"), anns.top.map { it.rank to it.who.single() })
        assertEquals(4, anns.mine?.rank)
        // Behind the place next above, not the winner
        assertEquals(2 to listOf("cleo"), anns.rival?.let { it.rank to it.who })
        assertEquals(50_000.0, assertNotNull(anns.gap), 500.0)
        // The winner hears how far ahead they are
        val bobs = bite("bob")
        assertEquals(1 to listOf("cleo"), bobs.mine?.rank to bobs.rival?.who)
        assertEquals(70_000.0, assertNotNull(bobs.gap), 700.0)
        val dans = bite("dan")
        assertNull(dans.mine)
        assertNull(dans.gap)
        // Who shares the first place is ahead of nobody
        val tied = assertNotNull(awards(claims.drop(1), "cleo").of(AwardKind.BITE)).ranking
        assertEquals(1, tied.mine?.rank)
        assertNull(tied.rival)
    }

    @Test
    fun onlyTheBiggestBiteIsDrawn() {
        val a = awards(listOf(claim(1, "bob", 200.0, 0.0, 1), claim(2, "bob", 400.0, 1_000.0, 2)))
        val sketch = assertNotNull(a.of(AwardKind.BITE)?.sketch)
        assertEquals("bob", sketch.shapes.single().playerId)
        assertNull(a.of(AwardKind.EXPLORER)?.sketch)
    }
}
