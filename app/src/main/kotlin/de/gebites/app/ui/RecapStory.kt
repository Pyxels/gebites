package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.api.AwardDto
import de.gebites.core.api.AwardStandDto
import de.gebites.core.story.AWARD_TOP
import de.gebites.core.story.AwardKind
import de.gebites.core.story.AwardUnit
import de.gebites.core.story.SeasonOpening
import de.gebites.core.territory.OwnerSet
import kotlin.math.pow

/*
 * The recap's story (a final month told one screen at a time before its overview): its pages, what each says about me
 * and when what moves (Look > Motion). The timing is the web app's (web/src/story.ts). Pure.
 */

/** A place in an award as shown: [owners] (the pair of a dream team, me first) on [rank] with [value]. */
@Immutable
data class StoryPlaceUi(
    val rank: Int,
    val owners: List<OwnerUi>,
    val value: Double,
) {
    val isMine: Boolean get() = owners.any { it.isMe }
}

/**
 * The places of an award ([AwardDto]): the first three and mine below them when it is not among them ([places]), my
 * best place ([mine], null when I did not get in) of the [reached] (0: an older server, which does not say), and the
 * [rival] I am [gap] behind, or ahead of when I won alone.
 */
@Immutable
data class AwardRankingUi(
    val reached: Int,
    val places: List<StoryPlaceUi>,
    val mine: StoryPlaceUi? = null,
    val rival: StoryPlaceUi? = null,
    val gap: Double? = null,
)

internal fun awardRankingUi(
    award: AwardDto,
    owners: Owners,
): AwardRankingUi {
    // An older server sends only who won
    val top = award.top.ifEmpty { award.winners.take(AWARD_TOP).map { AwardStandDto(1, it, award.value) } }

    fun place(s: AwardStandDto) = StoryPlaceUi(s.rank, owners.resolveGroup(OwnerSet.of(s.who)).members, s.value)
    val below = award.mine?.takeIf { it !in top }
    return AwardRankingUi(
        award.reached,
        (top + listOfNotNull(below)).map(::place),
        award.mine?.let(::place),
        award.rival?.let(::place),
        award.gap,
    )
}

/** How the story opens (core's [SeasonOpening]) with the [owners] of its land by id. */
@Immutable
data class SeasonOpeningUi(
    val opening: SeasonOpening,
    val owners: Map<String, OwnerUi>,
)

/** One screen of the story: how the month opens, an award each, the one given by hand, and the podium last. */
sealed interface StoryPage {
    data class Opening(
        val opening: SeasonOpeningUi,
    ) : StoryPage

    data class OfAward(
        val award: AwardUi,
    ) : StoryPage

    data class Special(
        val award: SpecialAwardUi,
    ) : StoryPage

    data object Podium : StoryPage
}

/** The story of [recap]; empty when nobody scored or won anything (then only its overview shows). */
fun storyPages(recap: SeasonRecapUi): List<StoryPage> {
    val told =
        recap.awards.map { StoryPage.OfAward(it) } +
            listOfNotNull(recap.special?.let { StoryPage.Special(it) }) +
            listOfNotNull(StoryPage.Podium.takeIf { recap.podium.isNotEmpty() })
    if (told.isEmpty()) return told
    return listOfNotNull(recap.opening?.let { StoryPage.Opening(it) }) + told
}

/** Who a page is about: the award's winners, or first on the podium; nobody on the opening. */
fun storyHeroes(
    page: StoryPage,
    recap: SeasonRecapUi,
): List<OwnerUi> =
    when (page) {
        is StoryPage.Opening -> emptyList()
        is StoryPage.OfAward -> page.award.winners.flatten()
        is StoryPage.Special -> listOf(page.award.winner)
        StoryPage.Podium -> recap.podium.filter { it.rank == 1 }.map { it.owner }
    }

/** How I did in an award (see [storyMine]). */
sealed interface StoryMine {
    /** I did not reach the award's least. */
    data object NotIn : StoryMine

    /** First: [gap] ahead of [rival], or [shared] with others; [alone] when nobody else got in (not even a pair of mine). */
    data class Won(
        val rival: StoryPlaceUi?,
        val gap: Double,
        val shared: List<List<OwnerUi>>,
        val alone: Boolean,
    ) : StoryMine

    /** On [rank] of [reached], [gap] behind [rival], the place next above. */
    data class Placed(
        val rank: Int,
        val reached: Int,
        val rival: StoryPlaceUi,
        val gap: Double,
    ) : StoryMine
}

/** How I did in [award]; null when the server does not say. */
fun storyMine(award: AwardUi): StoryMine? {
    val ranking = award.ranking
    if (ranking.reached == 0) return null
    val mine = ranking.mine ?: return StoryMine.NotIn
    val gap = ranking.gap ?: 0.0
    val rival = ranking.rival
    if (mine.rank > 1 && rival != null) return StoryMine.Placed(mine.rank, ranking.reached, rival, gap)
    return StoryMine.Won(rival, gap, awardCompany(award.winners).second, ranking.reached == 1)
}

/** When a page shows what (ms after it opens): third and second place, then who won, then how I did. */
const val STORY_THIRD_MS = 600f
const val STORY_SECOND_MS = 1_100f
const val STORY_REVEAL_MS = 1_700f
const val STORY_MINE_MS = 2_400f

/** From here on a page says all it has to say: a tap before shows it at once, a tap after goes on. */
const val STORY_TOLD_MS = 2_800f

/** From here on nothing moves (the confetti is down). */
const val STORY_STILL_MS = 4_300f

/** When the place at [index] of a page's list with [rank] shows; every winner of a tie only at the reveal. */
fun placeMs(
    index: Int,
    rank: Int,
): Float =
    when {
        rank == 1 -> STORY_REVEAL_MS
        index == 0 -> STORY_REVEAL_MS
        index == 1 -> STORY_SECOND_MS
        index == 2 -> STORY_THIRD_MS
        else -> STORY_MINE_MS
    }

/** How far [t] is through what starts at [start] and takes [length] ms: 0 to 1. */
fun progress(
    t: Float,
    start: Float,
    length: Float,
): Float = ((t - start) / length).coerceIn(0f, 1f)

fun easeOut(f: Float): Float = 1 - (1 - f).pow(3)

/** Eases out a little past the end and back. */
fun overshoot(f: Float): Float = 1 + 2.7f * (f - 1).pow(3) + 1.7f * (f - 1).pow(2)

/** Falls and bounces twice. */
fun bounce(f: Float): Float =
    when {
        f < 0.55f -> (f / 0.55f).pow(2)
        f < 0.82f -> 1 - 0.16f * (1 - ((f - 0.685f) / 0.135f).pow(2))
        else -> 1 - 0.04f * (1 - ((f - 0.91f) / 0.09f).pow(2))
    }

/** [value] of an award of [kind] on its way ([f] of it): whole days for the landmark keeper. */
fun countedAward(
    kind: AwardKind,
    value: Double,
    f: Float,
): Double = if (kind.unit == AwardUnit.DAYS) Math.round(value * f).toDouble() else value * f
