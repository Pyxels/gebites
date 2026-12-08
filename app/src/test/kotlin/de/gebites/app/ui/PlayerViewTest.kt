package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.Areas
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ann = PlayerDto("p1", "Ann", 0)
private val bob = PlayerDto("p2", "Bob", 1)
private val cat = PlayerDto("p3", "Cat", 2)

/** Ann is me. */
private val owners = Owners(listOf(ann, bob, cat), ann)

/** The test square (200 m at 50.1, 8.6) is about 4 ha. */
private const val SQUARE_M2 = 40_000.0

private fun stateOf(
    claims: List<ClaimDto>,
    retracted: Set<Long> = emptySet(),
): ClaimState {
    val w = World.replay(claims, checkpoints = CheckpointPolicy())
    return ClaimState(
        claims,
        w.territory.snapshot(),
        w.effects,
        w.timeline,
        1,
        groups = w.groups,
        retracted = retracted,
        history = w.history(),
    )
}

class PlayerViewTest {
    @Test
    fun theRunsAreThePlayersOwnClaimsNewestFirstWithoutDeletedOnes() {
        val claims =
            listOf(
                claimOf(1, acceptedAtMs = 10_000),
                claimOf(2, playerId = "p2", acceptedAtMs = 20_000),
                claimOf(3, playerId = "p2", acceptedAtMs = 30_000).copy(retracted = true),
                claimOf(4, playerId = "p2", acceptedAtMs = 40_000),
            )
        val bobs = buildPlayerView("p2", stateOf(claims), owners)
        assertEquals("Bob", bobs.player.name)
        assertEquals(listOf(4L, 2L), bobs.runs.map { it.seq })
        assertEquals(listOf(40_000L, 20_000L), bobs.runs.map { it.atMs })
        // The first took the square from me; the second took it from nobody (Bob held it)
        val first = bobs.runs.last()
        assertEquals(SQUARE_M2, first.claimM2, 400.0)
        assertEquals(listOf(true), first.takenFrom.map { it.isMe })
        assertTrue(
            bobs.runs
                .first()
                .takenFrom
                .isEmpty(),
        )
        assertTrue(first.sharedWith.isEmpty())
        assertEquals(listOf("p2"), bobs.landKeys)
        assertEquals(SQUARE_M2, bobs.heldM2, 400.0)
        assertEquals("player:p2", bobs.frame?.key)
        // A run deleted after it was accepted (a retract event) is left out too
        val retracted = buildPlayerView("p2", stateOf(claims, retracted = setOf(4)), owners)
        assertEquals(listOf(2L), retracted.runs.map { it.seq })
    }

    @Test
    fun aPlayerWithoutLandStillListsTheirRunsAndLeavesTheCamera() {
        val mine = buildPlayerView("p1", stateOf(listOf(claimOf(1), claimOf(2, playerId = "p2"))), owners)
        assertTrue(mine.player.isMe)
        assertEquals(listOf(1L), mine.runs.map { it.seq })
        assertTrue(mine.landKeys.isEmpty())
        assertEquals(0.0, mine.heldM2)
        assertNull(mine.frame)
        // Nobody known at all
        val nobody = buildPlayerView("p9", stateOf(emptyList()), owners)
        assertTrue(nobody.runs.isEmpty())
        assertEquals(UNKNOWN_NAME, nobody.player.name)
    }

    @Test
    fun sharedLandIsTheirsTooAndEachRunNamesItsPartners() {
        // Bob ran Ann's loop with her, then Cat joined the group
        val claims =
            listOf(
                claimOf(1),
                claimOf(2, playerId = "p2").copy(jointWith = 1),
                claimOf(3, playerId = "p3").copy(jointWith = 1),
            )
        val state = stateOf(claims)
        val bobs = buildPlayerView("p2", state, owners)
        assertEquals(listOf("p1+p2+p3"), bobs.landKeys)
        assertEquals(SQUARE_M2, bobs.heldM2, 400.0)
        assertEquals(listOf(listOf("p1", "p3")), bobs.runs.map { r -> r.sharedWith.map { it.id } })
        // The first run of the group lists every partner too
        val mine = buildPlayerView("p1", state, owners)
        assertEquals(listOf("p1+p2+p3"), mine.landKeys)
        assertEquals(
            listOf("p2", "p3"),
            mine.runs
                .single()
                .sharedWith
                .map { it.id },
        )
        // Land shared with partners is not land taken from them
        assertTrue(
            bobs.runs
                .single()
                .takenFrom
                .isEmpty(),
        )
    }

    @Test
    fun aSelectedRunOutlinesWhatThePlayerStillHoldsOfItAndFramesIt() {
        // Bob's square, 100 m east, takes half of mine
        val claims = listOf(claimOf(1), claimOf(2, squareLoop(lon0 = 8.6014), playerId = "p2"))
        val state = stateOf(claims)
        val mine = buildPlayerView("p1", state, owners, selectedSeq = 1)
        assertEquals(1L, mine.selectedSeq)
        assertEquals(SQUARE_M2 / 2, Areas.m2(mine.selection), 2_000.0)
        assertEquals("run:1:0", mine.frame?.key)
        // Tapped again: framed again
        assertNotEquals(mine.frame, buildPlayerView("p1", state, owners, selectedSeq = 1, taps = 1).frame)
        // A seq not among the player's runs selects nothing
        val other = buildPlayerView("p1", state, owners, selectedSeq = 2)
        assertNull(other.selectedSeq)
        assertTrue(other.selection.isEmpty)
        assertEquals("player:p1", other.frame?.key)
    }

    @Test
    fun onlyASoloBadgeStandsForAPlayer() {
        assertEquals("p2", badgePlayer("p2"))
        assertNull(badgePlayer("p1+p2"))
        assertNull(badgePlayer(null))
        assertNull(badgePlayer(""))
    }

    private class Controllers(
        val player: PlayerViewController,
        val land: LandStoryController,
        var onMap: Boolean = true,
        var screenOpen: Boolean = true,
    )

    private fun controllers(block: suspend Controllers.() -> Unit) =
        runBlocking {
            val claims = MutableStateFlow(stateOf(listOf(claimOf(1), claimOf(2, playerId = "p2").copy(jointWith = 1))))
            val ownersFlow = MutableStateFlow(owners)
            lateinit var c: Controllers
            val land =
                LandStoryController(
                    claims,
                    ownersFlow,
                    MutableStateFlow(emptyList<RecordedRun>()),
                    flowOf(emptyList()),
                    MutableStateFlow(null),
                    MutableStateFlow(false),
                ) { c.onMap }
            val player = PlayerViewController(claims, ownersFlow, { c.screenOpen }, { c.onMap }, land)
            c = Controllers(player, land)
            c.block()
        }

    @Test
    fun aSoloBadgeOpensItsPlayerAndAnythingElseTheLandStory() =
        controllers {
            land.tap(8.601, 50.1009)
            assertTrue(land.isOpen)
            // A solo badge: the player view, the story closes
            player.tapMap(8.601, 50.1009, "p2")
            assertTrue(player.isOpen)
            assertFalse(land.isOpen)
            assertEquals(
                "p2",
                player.view
                    .first()
                    ?.player
                    ?.id,
            )
            // A co-owned badge: the story, as before
            player.tapMap(8.601, 50.1009, "p1+p2")
            assertFalse(player.isOpen)
            assertTrue(land.isOpen)
            // Land off the badges closes the view
            player.open("p1")
            player.tapMap(8.601, 50.1009, null)
            assertFalse(player.isOpen)
            assertTrue(land.isOpen)
        }

    @Test
    fun badgesOpenNothingOffTheMapScreen() =
        controllers {
            // In history (no badge taps, but land taps) and under other screens
            onMap = false
            player.tapMap(8.601, 50.1009, "p2")
            assertFalse(player.isOpen)
            screenOpen = false
            player.open("p2")
            assertFalse(player.isOpen)
            screenOpen = true
            player.open("p2")
            assertTrue(player.isOpen)
            player.close()
            assertNull(player.view.first())
        }

    @Test
    fun selectingARunFramesItEachTap() =
        controllers {
            player.open("p2")
            assertEquals(
                "player:p2",
                player.view
                    .first()
                    ?.frame
                    ?.key,
            )
            player.select(2)
            val first = player.view.first()
            assertNotNull(first)
            assertEquals(2L, first.selectedSeq)
            assertFalse(first.selection.isEmpty)
            player.select(2)
            assertNotEquals(
                first.frame?.key,
                player.view
                    .first()
                    ?.frame
                    ?.key,
            )
            // Another player starts with nothing selected
            player.open("p1")
            assertNull(player.view.first()?.selectedSeq)
        }
}
