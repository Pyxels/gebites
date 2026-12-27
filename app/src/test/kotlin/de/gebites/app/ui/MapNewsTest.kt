package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.sync.SyncData
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class MapNewsTest {
    private val ann = PlayerDto("p1", "Ann", 0)

    /** Ann is me. */
    private val owners = Owners(listOf(ann, PlayerDto("p2", "Bob", 1), PlayerDto("p3", "Cat", 2)), ann)
    private val marks = SyncData(newsTakenSeq = 1, newsSharedSeq = 1, newsLinkSeq = 0)

    private fun state(
        claims: List<ClaimDto>,
        links: List<LinkEventDto> = emptyList(),
    ) = ClaimState.of(World.replay(claims, links, CheckpointPolicy()), claims, links, emptySet(), 1)

    private fun joint(
        seq: Long,
        playerId: String,
    ) = claimOf(seq, playerId = playerId).copy(jointWith = 1, jointKind = "course")

    @Test
    fun landTakenAddsUpUntilItIsPutAway() {
        val claims = listOf(claimOf(1), claimOf(2, playerId = "p2"), claimOf(3), claimOf(4, playerId = "p3"))
        val news = assertIs<MapNews.Taken>(mapNewsOf(state(claims), marks, owners, 5_000).single())
        assertEquals(2, news.message.takers)
        assertEquals(80_000.0, news.message.m2, 800.0)
        assertEquals(listOf(2L, 4L), news.seqs)
        val seen = marks.without(news, 5_000)
        assertEquals(emptyList(), mapNewsOf(state(claims), seen, owners, 5_000))
        // What came after the card was shown still shows
        val more = claims + claimOf(5) + claimOf(6, playerId = "p2")
        val next = assertIs<MapNews.Taken>(mapNewsOf(state(more), seen, owners, 7_000).single())
        assertEquals(listOf("Bob"), next.message.names)
        // Put away twice, or an older card late: the mark never goes back
        assertEquals(6L, seen.without(next, 5_000).without(news, 5_000).newsTakenSeq)
    }

    @Test
    fun noneBeforeTheFirstSyncOrWithoutAnAccount() {
        val s = state(listOf(claimOf(1), claimOf(2, playerId = "p2")))
        assertEquals(emptyList(), mapNewsOf(s, SyncData(), owners, 5_000))
        assertEquals(emptyList(), mapNewsOf(s, marks, Owners(emptyList(), null), 5_000))
    }

    @Test
    fun sharedRunsShowOneByOneAndCanBeDisputedInTime() {
        val s = state(listOf(claimOf(1), joint(2, "p2"), joint(3, "p3")))
        val first = assertIs<MapNews.Shared>(mapNewsOf(s, marks, owners, 5_000).single())
        assertEquals(2L, first.claimSeq)
        assertEquals(2L, first.disputeSeq)
        assertEquals(listOf("Bob"), first.partners.map { it.name })
        val second = assertIs<MapNews.Shared>(mapNewsOf(s, marks.without(first, 5_000), owners, 5_000).single())
        assertEquals(3L, second.claimSeq)
        val late = mapNewsOf(s, marks, owners, 5_000 + ApiLimits.DISPUTE_WINDOW_MS).single()
        assertNull(assertIs<MapNews.Shared>(late).disputeSeq)
    }

    @Test
    fun anAcceptedJoinShowsAsAcceptedNotAsSharedAndGoesWhenDisputed() {
        val claims = listOf(claimOf(1), claimOf(2, playerId = "p2"))
        val join = LinkEventDto(1, "join", 2, 1, "p2", 3_000)
        // Bob's run took my land before we joined them: the replay has it shared from the start
        val news = assertIs<MapNews.Accepted>(mapNewsOf(state(claims, listOf(join)), marks, owners, 5_000).single())
        assertEquals("Bob", news.partner.name)
        assertEquals(emptyList(), mapNewsOf(state(claims, listOf(join)), marks.without(news, 5_000), owners, 5_000))
        val void = LinkEventDto(2, "void", 2, null, "p2", 4_000)
        val after = mapNewsOf(state(claims, listOf(join, void)), marks, owners, 5_000)
        assertIs<MapNews.Taken>(after.single())
    }

    @Test
    fun anAcceptedJoinStaysGoneWhenTheRunIsJoinedWithAnother() {
        val claims = listOf(claimOf(1, playerId = "p2"), claimOf(2, playerId = "p3"), claimOf(3))
        val links =
            listOf(
                LinkEventDto(1, "join", 3, 1, "p2", 3_000),
                LinkEventDto(2, "void", 3, null, "p2", 3_500),
                LinkEventDto(3, "join", 3, 2, "p3", 4_000),
            )
        val news = mapNewsOf(state(claims, links), marks.copy(newsTakenSeq = 3), owners, 5_000)
        assertEquals("Cat", assertIs<MapNews.Accepted>(news.single()).partner.name)
    }

    @Test
    fun aRunOthersOfTheGroupJoinedShowsAsShared() {
        val claims = listOf(claimOf(1), joint(2, "p2"), claimOf(3, playerId = "p3"))
        val join = LinkEventDto(1, "join", 3, 2, "p2", 3_000)
        val seen = marks.copy(newsSharedSeq = 2)
        val news = assertIs<MapNews.Shared>(mapNewsOf(state(claims, listOf(join)), seen, owners, 5_000).single())
        assertEquals(3L, news.claimSeq)
    }
}
