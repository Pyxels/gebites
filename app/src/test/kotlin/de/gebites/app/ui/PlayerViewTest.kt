package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.rectClaim
import de.gebites.app.run.squareLoop
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RunTrackDto
import de.gebites.core.geo.Areas
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.locationtech.jts.geom.Coordinate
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

/** The runs among the entries. */
private val PlayerViewUi.runs get() = entries.filterIsInstance<PlayerRunUi>()

/** The losses among the entries. */
private val PlayerViewUi.losses get() = entries.filterIsInstance<PlayerLossUi>()

/** 100 m east of the test square's origin, in degrees of longitude at 50.1. */
private const val HUNDRED_M_LON = 0.0014

class PlayerViewTest {
    @Test
    fun theViewOpensOnTheMapFromTheLeaderboardAndFromTheRecap() {
        // "Show my land" in the recap opens it while the recap is still the screen
        assertTrue(PlayerViewController.opensOn(Screen.Recap))
        assertTrue(PlayerViewController.opensOn(Screen.Leaderboard))
        assertTrue(PlayerViewController.opensOn(Screen.Map))
        assertFalse(PlayerViewController.opensOn(Screen.History))
        assertFalse(PlayerViewController.opensOn(Screen.Settings))
    }

    @Test
    fun aClosingClaimIsItsOwnRowMarkedClosedByHand() {
        val own = claimOf(1, playerId = "p2", runId = "b", acceptedAtMs = 10_000)
        val closing = rectClaim(2, 300.0, 0.0, 500.0, 200.0, "p2", "b", 20_000, closing = true)
        val bobs = buildPlayerView("p2", stateOf(listOf(own, closing)), owners)
        assertEquals(listOf(2L, 1L), bobs.runs.map { it.seq })
        assertEquals(listOf(true, false), bobs.runs.map { it.closedByHand })
        assertEquals(SQUARE_M2, bobs.runs.first().claimM2, 400.0)
    }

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
    fun aSelectedRunShowsItsWholeLandOverAllOtherLandDimmedAndFramesIt() {
        // Bob's square, 100 m east, takes half of mine
        val claims = listOf(claimOf(1), claimOf(2, squareLoop(lon0 = 8.6014), playerId = "p2"))
        val state = stateOf(claims)
        assertEquals(listOf("p1"), buildPlayerView("p1", state, owners).brightKeys)
        val mine = buildPlayerView("p1", state, owners, selectedSeq = 1)
        assertEquals(1L, mine.selectedSeq)
        // All it claimed, also the half Bob took since; no outline, and no land stays bright
        assertEquals(SQUARE_M2, Areas.m2(mine.focus), 2_000.0)
        assertTrue(mine.selection.isEmpty)
        assertTrue(mine.brightKeys.isEmpty())
        assertEquals(listOf("p1"), mine.landKeys)
        assertEquals("run:1:0", mine.frame?.key)
        // Tapped again: framed again
        assertNotEquals(mine.frame, buildPlayerView("p1", state, owners, selectedSeq = 1, taps = 1).frame)
        // A seq not among the player's entries selects nothing
        val other = buildPlayerView("p1", state, owners, selectedSeq = 9)
        assertNull(other.selectedSeq)
        assertTrue(other.selection.isEmpty)
        assertTrue(other.focus.isEmpty)
        assertEquals(listOf("p1"), other.brightKeys)
        assertEquals("player:p1", other.frame?.key)
    }

    @Test
    fun aRunClosedByHandShowsItsClaimAndItsClosingOnEitherRow() {
        val own = claimOf(1, playerId = "p2", runId = "b", acceptedAtMs = 10_000)
        val closing = rectClaim(2, 300.0, 0.0, 500.0, 200.0, "p2", "b", 20_000, closing = true)
        val other = claimOf(3, squareLoop(lon0 = 8.6 + HUNDRED_M_LON * 10), playerId = "p2", runId = "c")
        val state = stateOf(listOf(own, closing, other))
        for (seq in listOf(1L, 2L)) {
            val view = buildPlayerView("p2", state, owners, selectedSeq = seq)
            assertEquals(SQUARE_M2 * 2, Areas.m2(view.focus), 2_000.0)
            // Either row frames the whole land, claim and closing; tapped again, framed again
            assertEquals("run:$seq:0", view.frame?.key)
            val env = view.focus.envelopeInternal
            assertEquals(listOf(env.minX, env.minY, env.maxX, env.maxY), view.frame?.bounds)
            assertNotEquals(view.frame, buildPlayerView("p2", state, owners, selectedSeq = seq, taps = 1).frame)
        }
        // Deleted, the closing adds nothing
        val deleted = stateOf(listOf(own, closing, other), retracted = setOf(2))
        val bare = buildPlayerView("p2", deleted, owners, selectedSeq = 1)
        assertEquals(SQUARE_M2, Areas.m2(bare.focus), 2_000.0)
    }

    /**
     * Ann's square; Bob takes its east half; Cat's square touches Ann's land by a sliver; Bob and Cat run the west
     * half together; Ann runs her square again.
     */
    private val lossClaims =
        listOf(
            claimOf(1),
            claimOf(2, squareLoop(lon0 = 8.6 + HUNDRED_M_LON), playerId = "p2"),
            claimOf(3, squareLoop(lat0 = 50.1 + 199.7 / 111_320.0), playerId = "p3"),
            claimOf(4, squareLoop(lon0 = 8.6 - HUNDRED_M_LON), playerId = "p2"),
            claimOf(5, squareLoop(lon0 = 8.6 - HUNDRED_M_LON), playerId = "p3").copy(jointWith = 4),
            claimOf(6),
        )

    @Test
    fun theLandOthersTookShowsAmongTheRunsOncePerRunWithoutSlivers() {
        val state = stateOf(lossClaims)
        val mine = buildPlayerView("p1", state, owners)
        assertEquals(listOf(6L, 4L, 2L, 1L), mine.entries.map { it.seq })
        val (together, bobs) = mine.losses
        // The run together counts once, at its first claim, with both runners
        assertEquals(listOf("p2", "p3"), together.takers.map { it.id })
        assertEquals(SQUARE_M2 / 2, together.takenM2, 1_000.0)
        assertEquals(listOf("p2"), bobs.takers.map { it.id })
        assertEquals(SQUARE_M2 / 2, bobs.takenM2, 1_000.0)
        assertEquals(2_000L, bobs.atMs)
        // Each co-owner of shared land lost it; my own runs and runs I am in are no loss of mine
        val bobsView = buildPlayerView("p2", state, owners)
        assertEquals(listOf(6L, 4L, 2L), bobsView.entries.map { it.seq })
        assertEquals(
            listOf(true),
            bobsView.losses
                .single()
                .takers
                .map { it.isMe },
        )
        assertEquals(SQUARE_M2, bobsView.losses.single().takenM2, 2_000.0)
        assertEquals(listOf(6L, 5L, 3L), buildPlayerView("p3", state, owners).entries.map { it.seq })
        // Deleted, the run took nothing
        assertEquals(
            listOf(
                6L,
                4L,
                1L,
            ),
            buildPlayerView("p1", stateOf(lossClaims, retracted = setOf(2)), owners).entries.map {
                it.seq
            },
        )
    }

    @Test
    fun aSelectedLossOutlinesWhatItTookAndFramesTheTakingRun() {
        val state = stateOf(lossClaims)
        val east = buildPlayerView("p1", state, owners, selectedSeq = 2)
        assertEquals(2L, east.selectedSeq)
        assertEquals(SQUARE_M2 / 2, Areas.m2(east.selection), 1_000.0)
        // A loss keeps the player's land bright, without the taking run's land
        assertTrue(east.focus.isEmpty)
        assertEquals(east.landKeys, east.brightKeys)
        assertTrue(
            east.selection.covers(east.selection.factory.createPoint(Coordinate(8.6 + HUNDRED_M_LON * 1.5, 50.1009))),
        )
        assertEquals("run:2:0", east.frame?.key)
        val west = buildPlayerView("p1", state, owners, selectedSeq = 4)
        assertEquals(SQUARE_M2 / 2, Areas.m2(west.selection), 1_000.0)
        assertTrue(
            west.selection.covers(west.selection.factory.createPoint(Coordinate(8.6 + HUNDRED_M_LON * 0.5, 50.1009))),
        )
        // Without the history the loss still frames its run
        val bare =
            buildPlayerView(
                "p1",
                ClaimState(lossClaims, state.territory, state.effects, state.timeline, 1, groups = state.groups),
                owners,
                selectedSeq = 2,
            )
        assertTrue(bare.selection.isEmpty)
        assertEquals("run:2:0", bare.frame?.key)
    }

    @Test
    fun theSelectedEntryNamesTheRunWhoseTrackShows() {
        val state = stateOf(lossClaims)
        assertNull(buildPlayerView("p2", state, owners).trackRun)
        // A run of the player: its own run, in their colour
        assertEquals(PlayerTrackRun("r2", "p2", 1), buildPlayerView("p2", state, owners, selectedSeq = 2).trackRun)
        // A loss: the taking run (a run together: its first claim's), in its runner's colour
        assertEquals(PlayerTrackRun("r2", "p2", 1), buildPlayerView("p1", state, owners, selectedSeq = 2).trackRun)
        assertEquals(PlayerTrackRun("r4", "p2", 1), buildPlayerView("p1", state, owners, selectedSeq = 4).trackRun)
        // Closed by hand: both of its rows show the run with its line back
        val own = claimOf(1, playerId = "p2", runId = "b", acceptedAtMs = 10_000)
        val closing = rectClaim(2, 300.0, 0.0, 500.0, 200.0, "p2", "b", 20_000, closing = true)
        val closed = stateOf(listOf(own, closing))
        assertEquals(PlayerTrackRun("b", "p2", 1, closed = true), trackRunOf(1, closed, owners))
        assertEquals(PlayerTrackRun("b", "p2", 1, closed = true), trackRunOf(2, closed, owners))
        // Deleted, the closing no longer counts
        assertEquals(false, trackRunOf(1, stateOf(listOf(own, closing), retracted = setOf(2)), owners)?.closed)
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

    private fun controllers(
        tracks: PlayerTracks? = null,
        block: suspend Controllers.() -> Unit,
    ) = runBlocking {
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
        val player = PlayerViewController(claims, ownersFlow, { c.screenOpen }, { c.onMap }, land, tracks)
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
            assertFalse(first.focus.isEmpty)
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

    @Test
    fun theSelectedRunsTrackComesWithTheView() {
        val points = squareLoop()
        val fetched = ArrayList<String>()
        val tracks =
            PlayerTracks(
                meId = { "p1" },
                localRun = { null },
                serverServes = { true },
                fetch = { id ->
                    fetched += id
                    RunTrackDto(id, "p2", 0, 1, points)
                },
                closeLineOf = { emptyList() },
            )
        controllers(tracks) {
            player.open("p2")
            assertNull(player.view.first()?.track)
            player.select(2)
            val view = player.view.first { it?.track != null }
            assertEquals(PlayerTrackUi("r2", 1, points, endedAtMs = 1), view?.track)
            // Kept: the next tap does not ask again
            player.select(2)
            assertEquals(
                points,
                player.view
                    .first { it?.track != null }
                    ?.track
                    ?.points,
            )
            assertEquals(listOf("r2"), fetched)
            // Another player: no track until a run is picked
            player.open("p1")
            assertNull(player.view.first()?.track)
        }
    }
}
