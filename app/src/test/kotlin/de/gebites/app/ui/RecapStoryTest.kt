package de.gebites.app.ui

import androidx.compose.ui.geometry.Offset
import de.gebites.core.api.AwardDto
import de.gebites.core.api.AwardStandDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.score.Season
import de.gebites.core.story.AwardKind
import de.gebites.core.story.SeasonOpening
import de.gebites.core.story.Sketch
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The recap's story as told: its pages, the places of an award and how I did (the web app's story.test.ts). */
class RecapStoryTest {
    private val owners =
        Owners(
            listOf(PlayerDto("bob", "Bob", 1), PlayerDto("cleo", "Cleo", 2), PlayerDto("dan", "Dan", 3)),
            PlayerDto("me", "Ann", 0),
        )

    private fun stand(
        rank: Int,
        value: Double,
        vararg who: String,
    ) = AwardStandDto(rank, who.toList(), value)

    private val top = listOf(stand(1, 20.0, "bob"), stand(2, 12.0, "cleo"), stand(3, 9.0, "dan"))

    /** An award as the server sends it, with the first three [top]. */
    private fun ranked(
        reached: Int,
        top: List<AwardStandDto>,
        mine: AwardStandDto? = null,
        rival: AwardStandDto? = null,
        gap: Double? = null,
    ) = AwardDto(
        "bite",
        20.0,
        listOf(listOf("bob")),
        reached = reached,
        top = top,
        mine = mine,
        rival = rival,
        gap = gap,
    )

    private fun award(
        ranking: AwardDto,
        winners: List<List<String>> = listOf(listOf("bob")),
        kind: AwardKind = AwardKind.BITE,
    ) = AwardUi(kind, 20.0, winners.map { w -> w.map(owners::resolve) }, ranking = awardRankingUi(ranking, owners))

    private fun recap(
        podium: List<StandingUi>,
        awards: List<AwardUi>,
    ) = SeasonRecapUi(
        Season(2026, 11),
        podium,
        mine = null,
        runsClaimed = 0,
        nextAging = null,
        nowMs = 0,
        awards = awards,
        opening = SeasonOpeningUi(SeasonOpening(3, 2, 1.0, Sketch(1, 1, emptyList()), 0), emptyMap()),
    )

    @Test
    fun theStoryOpensWithTheMonthAndEndsWithThePodium() {
        val bob = StandingUi(1, owners.resolve("bob"), 100, 1.0)
        val bite = award(ranked(3, top, null, null, null))
        val told = recap(listOf(bob), listOf(bite))
        val pages = storyPages(told)
        assertEquals(listOf(StoryPage.Opening(told.opening!!), StoryPage.OfAward(bite), StoryPage.Podium), pages)
        assertEquals(
            listOf(emptyList(), listOf("bob"), listOf("bob")),
            pages.map { p ->
                storyHeroes(p, told).map { it.id }
            },
        )
        // The award given by hand comes right before the podium
        val special = SpecialAwardUi("Mud king", "Rain.", owners.resolve("bob"))
        val withSpecial = told.copy(special = special)
        assertEquals(
            listOf(StoryPage.OfAward(bite), StoryPage.Special(special), StoryPage.Podium),
            storyPages(withSpecial).drop(1),
        )
        assertEquals(listOf("bob"), storyHeroes(StoryPage.Special(special), withSpecial).map { it.id })
        // Nothing to tell: the overview only
        assertEquals(emptyList(), storyPages(recap(emptyList(), emptyList())))
    }

    @Test
    fun anAwardShowsTheFirstThreeAndMyPlaceBelow() {
        val mine = stand(4, 3.0, "me")
        val below = awardRankingUi(ranked(4, top, mine, top.last(), 6.0), owners)
        assertEquals(listOf(1, 2, 3, 4), below.places.map { it.rank })
        assertEquals(listOf(false, false, false, true), below.places.map { it.isMine })
        val among =
            awardRankingUi(
                ranked(2, listOf(stand(1, 20.0, "me"), top[1]), stand(1, 20.0, "me"), top[1], 8.0),
                owners,
            )
        assertEquals(listOf(1, 2), among.places.map { it.rank })
    }

    @Test
    fun howIDidSaysMyPlaceAndTheGap() {
        val third =
            storyMine(award(ranked(3, top.take(2) + stand(3, 9.0, "me"), stand(3, 9.0, "me"), top[1], 3.0)))
        assertTrue(third is StoryMine.Placed)
        assertEquals(listOf(3, 3, 2), listOf(third.rank, third.reached, third.rival.rank))
        assertEquals(3.0, third.gap)
        val won =
            storyMine(
                award(
                    ranked(2, listOf(stand(1, 20.0, "me")), stand(1, 20.0, "me"), top[1], 8.0),
                    listOf(listOf("me")),
                ),
            )
        assertEquals(
            "cleo",
            (won as StoryMine.Won)
                .rival
                ?.owners
                ?.single()
                ?.id,
        )
        val mine = stand(1, 20.0, "me")
        val tied =
            storyMine(
                award(ranked(2, listOf(mine, top[0]), mine, null, null), listOf(listOf("me"), listOf("bob"))),
            )
        assertEquals(listOf("bob"), (tied as StoryMine.Won).shared.flatten().map { it.id })
        assertEquals(false, tied.alone)
        // Two pairs of mine and nobody else: ahead of nobody, but not alone either
        val pairs =
            ranked(
                2,
                listOf(stand(1, 20.0, "me", "bob"), stand(2, 12.0, "me", "cleo")),
                stand(1, 20.0, "me", "bob"),
            )
        assertEquals(
            StoryMine.Won(null, 0.0, emptyList(), alone = false),
            storyMine(award(pairs, listOf(listOf("me", "bob")), AwardKind.TEAM)),
        )
        val only = ranked(1, listOf(mine), mine)
        assertEquals(StoryMine.Won(null, 0.0, emptyList(), alone = true), storyMine(award(only, listOf(listOf("me")))))
        assertEquals(StoryMine.NotIn, storyMine(award(ranked(3, top, null, null, null))))
    }

    @Test
    fun anOlderServerSaysOnlyWhoWon() {
        val won = award(AwardDto("bite", 20.0, listOf(listOf("bob"), listOf("me"))))
        assertEquals(listOf(1 to "bob", 1 to "me"), won.ranking.places.map { it.rank to it.owners.single().id })
        assertNull(storyMine(won))
    }

    @Test
    fun placesShowFromThirdToFirstAndATieAtOnce() {
        assertEquals(
            listOf(STORY_REVEAL_MS, STORY_SECOND_MS, STORY_THIRD_MS, STORY_MINE_MS),
            (0..3).map { placeMs(it, it + 1) },
        )
        assertEquals(STORY_REVEAL_MS, placeMs(2, 1))
    }

    @Test
    fun motionStartsAndEndsInPlace() {
        assertEquals(listOf(0f, 0.5f, 1f), listOf(0f, 125f, 900f).map { progress(it, 100f, 50f) })
        for (f in listOf(::overshoot, ::bounce, ::easeOut)) {
            assertEquals(0f, f(0f), 1e-4f)
            assertEquals(1f, f(1f), 1e-4f)
        }
        assertEquals(21.0, countedAward(AwardKind.LANDMARKS, 41.0, 0.5f))
        assertEquals(19.55, countedAward(AwardKind.CIRCLE, 39.1, 0.5f), 1e-6)
        val line = listOf(Offset(0f, 0f), Offset(10f, 0f), Offset(10f, 30f))
        assertEquals(listOf(Offset(0f, 0f)), along(line, 0f))
        assertEquals(Offset(10f, 10f), along(line, 0.5f).last())
        assertEquals(Offset(10f, 30f), along(line, 1f).last())
    }
}
