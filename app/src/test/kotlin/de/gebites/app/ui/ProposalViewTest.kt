package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.sync.ProposeOutcome
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.VoteOutcome
import de.gebites.app.ui.map.landmarkImage
import de.gebites.app.ui.map.markerOf
import de.gebites.app.ui.map.pendingMarkerOf
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.Landmarks
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val proj = LocalProjection(50.1, 8.6)
private const val DAY = 24 * 60 * 60 * 1000L
private val viewOwners =
    Owners(listOf(PlayerDto("p2", "Lena", 1), PlayerDto("p3", "Max", 2)), PlayerDto("p1", "Dana", 0))

/** A proposal [xM] metres east of the test origin by [by] at [at], with [votes]. */
private fun proposal(
    id: String,
    by: String = "p2",
    at: Long = DAY,
    votes: List<LandmarkVoteDto> = emptyList(),
    xM: Double = 500.0,
    icon: String = "tower",
) = LandmarkDto(id, "Landmark $id", icon, proj.lon(xM), proj.lat(0.0), by, at, votes)

/** An approved landmark as the map shows it, [xM] metres east, nobody holding it. */
private fun approved(
    id: String,
    xM: Double = 0.0,
) = LandmarkUi(id, "Landmark $id", "church", proj.lon(xM), proj.lat(0.0), viewOwners.resolve("p2"))

class ProposalViewTest {
    private val now = 3 * DAY
    private val me = Identity("https://example.org", "p1", "t", "Dana", 0)

    // The frame

    @Test
    fun aProposalIsFramedFourHundredMetresToEachSideWiderThanALandmark() {
        val lon = proj.lon(500.0)
        val lat = proj.lat(0.0)
        val (w, s, e, n) = frameAround(lon, lat, PROPOSAL_FRAME_AROUND_M)
        assertEquals(400.0, Landmarks.distanceM(w, lat, lon, lat), 2.0)
        assertEquals(400.0, Landmarks.distanceM(e, lat, lon, lat), 2.0)
        assertEquals(400.0, Landmarks.distanceM(lon, s, lon, lat), 2.0)
        assertEquals(400.0, Landmarks.distanceM(lon, n, lon, lat), 2.0)
        assertTrue(w < lon && lon < e && s < lat && lat < n)
        // A landmark's frame stays as it was: 150 m
        val (lw, _, le, _) = frameAround(lon, lat)
        assertEquals(300.0, Landmarks.distanceM(lw, lat, le, lat), 2.0)
    }

    // The view's state

    @Test
    fun theViewHasTheRowsFactsAndDrawsTheHollowMarkerAmongTheLandmarks() {
        val all =
            listOf(
                proposal("a", votes = listOf(LandmarkVoteDto("p3", true, DAY + 1)), icon = "windmill"),
                proposal("mine", by = "p1", xM = 2_000.0),
            )
        val list = buildLandmarksUi(all, listOf(approved("l1")), viewOwners, "p1", now, sending = setOf("a"))
        val frame = MapFrame("k", listOf(0.0, 0.0, 1.0, 1.0))
        val view = assertNotNull(buildProposalView("a", frame, list, list.approved))
        // The facts are the row's: who proposed it, the approvals, the time left, my vote and its sending
        assertEquals(list.toVote.single(), view.proposal)
        assertEquals("Lena", view.proposal.proposer.name)
        assertEquals(1, view.proposal.approvals)
        assertEquals(DAY + Landmarks.EXPIRES_AFTER_MS, view.proposal.expiresAtMs)
        assertNull(view.proposal.myVote)
        assertTrue(view.proposal.sending)
        assertFalse(view.proposal.mine)
        assertEquals(now, view.nowMs)
        assertEquals(frame, view.frame)
        // The map: the approved landmark as at home (with its id, a tap target elsewhere), then the proposal's
        // hollow marker on its spot, without an id
        val hollow = pendingMarkerOf("windmill")
        assertTrue(hollow.pending)
        assertEquals(setOf(markerOf(approved("l1")), hollow), view.render.markers)
        val features = FeatureCollection.fromJson(view.render.json).features().orEmpty()
        assertEquals(listOf("l1", null), features.map { it.getStringProperty("id") })
        val spot = features.last()
        assertEquals(landmarkImage(hollow), spot.getStringProperty("icon"))
        assertNotEquals(features.first().getStringProperty("icon"), spot.getStringProperty("icon"))
        assertFalse(spot.hasProperty("key"))
        val point = spot.geometry() as Point
        // GeoJSON keeps 7 decimals: about a centimetre
        assertEquals(proj.lon(500.0), point.longitude(), 1e-6)
        assertEquals(proj.lat(0.0), point.latitude(), 1e-6)
        // My own: no vote on it
        val mine = assertNotNull(buildProposalView("mine", frame, list, list.approved))
        assertTrue(mine.proposal.mine)
        assertEquals("p1", mine.proposal.proposer.id)
    }

    @Test
    fun onlyAPendingProposalHasAView() {
        val expiredMine = proposal("old", by = "p1", at = now - Landmarks.EXPIRES_AFTER_MS - DAY)
        val rejectedMine = proposal("no", by = "p1").copy(rejectedAtMs = now - 1)
        val all = listOf(proposal("a"), expiredMine, rejectedMine, proposal("done").copy(approvedAtMs = DAY + 2))
        val list = buildLandmarksUi(all, listOf(approved("done")), viewOwners, "p1", now)
        val frame = MapFrame("k", listOf(0.0, 0.0, 1.0, 1.0))
        assertNotNull(buildProposalView("a", frame, list, list.approved))
        // My expired and rejected ones are in the list, greyed out, but on no map
        assertEquals(listOf("no", "old"), list.ended.map { it.id })
        assertNull(buildProposalView("old", frame, list, list.approved))
        assertNull(buildProposalView("no", frame, list, list.approved))
        assertNull(buildProposalView("done", frame, list, list.approved))
        assertNull(buildProposalView("nope", frame, list, list.approved))
        // A week after it was proposed it is no longer pending
        val later = buildLandmarksUi(all, emptyList(), viewOwners, "p1", DAY + Landmarks.EXPIRES_AFTER_MS)
        assertNull(buildProposalView("a", frame, later, emptyList()))
    }

    @Test
    fun theProposalShowsAsItsOwnScreenOverTheOpenList() {
        val list = buildLandmarksUi(listOf(proposal("a")), emptyList(), viewOwners, "p1", now)
        val view = assertNotNull(buildProposalView("a", MapFrame("k", listOf(0.0, 0.0, 1.0, 1.0)), list, emptyList()))
        val ui = UiState(identity = me, landmarksOpen = true)
        assertEquals(Screen.Landmarks, ui.screen)
        assertEquals(Screen.Proposal, ui.copy(proposalView = view).screen)
        // Never without the list under it, which Back returns to
        assertEquals(Screen.Map, ui.copy(landmarksOpen = false, proposalView = view).screen)
        // The screens over the list are over the proposal too
        assertEquals(Screen.Leaderboard, ui.copy(proposalView = view, leaderboardOpen = true).screen)
    }

    // The controller

    private class Harness(
        val proposal: ProposalViewController,
        val list: LandmarkListController,
        val syncData: MutableStateFlow<SyncData>,
        val messages: MessageController,
        val land: LandStoryController,
        val player: PlayerViewController,
        val landmark: LandmarkViewController,
        val votes: MutableList<Pair<String, Boolean>>,
        var answer: (String, Boolean) -> VoteOutcome,
        var gate: CompletableDeferred<Unit>? = null,
        var onList: Boolean = true,
    )

    /** The Landmarks screen with [landmarks] synced and the landmark "l1" on the map; the list is on screen. */
    private fun harness(
        landmarks: List<LandmarkDto>,
        block: suspend Harness.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val world = World.replay(listOf(claimOf(1)), checkpoints = CheckpointPolicy())
        val claims =
            MutableStateFlow(
                ClaimState(
                    emptyList(),
                    world.territory.snapshot(),
                    emptyMap(),
                    emptyList(),
                    0,
                    history = world.history(),
                ),
            )
        val syncData = MutableStateFlow(SyncData(landmarks = landmarks))
        val identity = MutableStateFlow<Identity?>(me)
        val owners = MutableStateFlow(viewOwners)
        val messages = MessageController(scope)
        val onMap = MutableStateFlow(listOf(approved("l1")))
        val land =
            LandStoryController(
                claims,
                owners,
                MutableStateFlow(emptyList()),
                flowOf(emptyList()),
                MutableStateFlow(null),
                MutableStateFlow(false),
            ) { true }
        val player = PlayerViewController(claims, owners, { true }, { true }, land)
        val landmark = LandmarkViewController(onMap, { true }, land, player)
        val propose =
            LandmarkProposeController(
                scope,
                syncData,
                onMap,
                identity,
                { now },
                { ProposeOutcome.Offline },
                messages,
                canPick = { false },
                land = land,
                player = player,
                landmark = landmark,
            )
        lateinit var h: Harness
        val list =
            LandmarkListController(
                scope,
                syncData,
                onMap,
                owners,
                identity,
                MutableStateFlow(emptyList()),
                { now },
                { id, yes ->
                    h.votes += id to yes
                    h.gate?.await()
                    h.answer(id, yes)
                },
                messages,
                landmark,
                propose,
                closeList = {},
            )
        val proposal =
            ProposalViewController(
                list.ui,
                onMap,
                canShow = { h.onList },
                land = land,
                player = player,
                landmark = landmark,
                castVote = list::vote,
            )
        h =
            Harness(
                proposal,
                list,
                syncData,
                messages,
                land,
                player,
                landmark,
                mutableListOf(),
                { _, _ -> VoteOutcome.Failed },
            )
        // The screen is on: its lists are collected, and built before anything is tapped
        scope.launch { list.ui.collect {} }
        withTimeout(10_000) { list.ui.first { it.nowMs == now } }
        h.block()
        scope.cancel()
    }

    private suspend fun Harness.view(until: (ProposalViewUi?) -> Boolean): ProposalViewUi? =
        withTimeout(10_000) { proposal.view.first(until) }

    @Test
    fun showingAProposalFramesItsSpotAndClosesTheCardsOverTheMap() =
        harness(listOf(proposal("a"))) {
            land.tap(8.6, 50.1)
            assertTrue(land.isOpen)
            proposal.show("a")
            assertTrue(proposal.isOpen)
            assertFalse(land.isOpen)
            val view = assertNotNull(view { it != null })
            assertEquals("a", view.proposal.id)
            assertEquals(frameAround(proj.lon(500.0), proj.lat(0.0), PROPOSAL_FRAME_AROUND_M), view.frame.bounds)
            assertTrue(pendingMarkerOf("tower") in view.render.markers)
            // Again: a new key, so the map frames it again
            proposal.close()
            player.open("p2")
            proposal.show("a")
            assertFalse(player.isOpen)
            assertNotEquals(view.frame.key, view { it != null }?.frame?.key)
            proposal.close()
            landmark.show("l1")
            proposal.show("a")
            assertFalse(landmark.isOpen)
            assertNull(landmark.frame.value)
            assertTrue(proposal.isOpen)
        }

    @Test
    fun closeReturnsToTheListWhichStaysAsItWas() =
        harness(listOf(proposal("a"))) {
            proposal.show("a")
            assertNotNull(view { it != null })
            proposal.close()
            assertFalse(proposal.isOpen)
            assertNull(view { it == null })
            // The proposal still waits in the list
            val waiting = list.ui.value.needsVote
            assertEquals(listOf("a"), waiting.map { it.id })
            assertTrue(votes.isEmpty())
        }

    @Test
    fun nothingShowsOffTheLandmarksScreenNorForWhatIsNotPending() =
        harness(
            listOf(
                proposal("a"),
                proposal("old", by = "p1", at = now - Landmarks.EXPIRES_AFTER_MS - DAY, xM = 3_000.0),
            ),
        ) {
            onList = false
            proposal.show("a")
            assertFalse(proposal.isOpen)
            onList = true
            // No such proposal, an approved landmark, my expired proposal
            for (id in listOf("nope", "l1", "old")) {
                proposal.show(id)
                assertFalse(proposal.isOpen, id)
            }
            assertNull(proposal.view.first())
            proposal.show("a")
            assertTrue(proposal.isOpen)
        }

    @Test
    fun aVoteOnTheCardShowsAsSendingAndClosesToTheListOnceTaken() =
        harness(listOf(proposal("a", votes = listOf(LandmarkVoteDto("p3", true, DAY + 1))))) {
            answer = { id, y ->
                VoteOutcome.Ok(
                    proposal(id, votes = listOf(LandmarkVoteDto("p3", true, DAY + 1), LandmarkVoteDto("p1", y, now))),
                )
            }
            proposal.show("a")
            gate = CompletableDeferred()
            proposal.vote("a", false)
            assertTrue(view { it?.proposal?.sending == true }?.proposal?.sending == true)
            assertTrue(proposal.isOpen)
            gate?.complete(Unit)
            assertNull(view { it == null })
            assertFalse(proposal.isOpen)
            assertEquals(listOf("a" to false), votes)
            // The list has the vote
            val voted = withTimeout(10_000) { list.ui.first { it.voted.isNotEmpty() } }.voted.single()
            assertEquals(false, voted.myVote)
            // Opened again from its row there, the card shows my vote, and the other one can be sent
            gate = null
            proposal.show("a")
            assertEquals(false, view { it != null }?.proposal?.myVote)
            proposal.vote("a", true)
            assertNull(view { it == null })
            assertEquals(listOf("a" to false, "a" to true), votes)
        }

    @Test
    fun theDecidingYesOnTheCardClosesItAndSaysSo() =
        harness(listOf(proposal("a", votes = listOf(LandmarkVoteDto("p3", true, DAY + 1))))) {
            answer = { id, _ ->
                VoteOutcome.Ok(
                    proposal(
                        id,
                        votes = listOf(LandmarkVoteDto("p3", true, DAY + 1), LandmarkVoteDto("p1", true, now)),
                    ).copy(approvedAtMs = now),
                )
            }
            proposal.show("a")
            proposal.vote("a", true)
            assertNull(view { it == null })
            assertFalse(proposal.isOpen)
            assertEquals(UiMessage.LandmarkApproved, withTimeout(10_000) { messages.message.first { it != null } })
        }

    @Test
    fun aVoteThatDidNotGoThroughLeavesTheCardOpenWithTheReason() =
        harness(listOf(proposal("a"))) {
            proposal.show("a")
            answer = { _, _ -> VoteOutcome.Offline }
            proposal.vote("a", true)
            assertEquals(
                UiMessage.LandmarkVoteOffline,
                withTimeout(10_000) { messages.message.first { it != null } },
            )
            assertTrue(proposal.isOpen)
            val view = assertNotNull(view { it != null && !it.proposal.sending })
            assertNull(view.proposal.myVote)
            // A vote for a proposal that is not the one shown goes nowhere
            proposal.vote("other", true)
            assertEquals(listOf("a" to true), votes)
        }

    @Test
    fun aProposalThatIsNoLongerPendingAfterASyncClosesTheView() =
        harness(listOf(proposal("a"), proposal("b", xM = 2_000.0))) {
            proposal.show("a")
            assertNotNull(view { it != null })
            // Approved by the others meanwhile
            syncData.value =
                SyncData(landmarks = listOf(proposal("a").copy(approvedAtMs = now - 1), proposal("b", xM = 2_000.0)))
            assertNull(view { it == null })
            assertFalse(proposal.isOpen)
            // Gone (its proposer was removed)
            proposal.show("b")
            assertEquals("b", view { it != null }?.proposal?.id)
            syncData.value = SyncData(landmarks = listOf(proposal("a").copy(approvedAtMs = now - 1)))
            assertNull(view { it == null })
            assertFalse(proposal.isOpen)
        }

    @Test
    fun theFactsFollowTheSyncWhileTheProposalShows() =
        harness(listOf(proposal("a"))) {
            proposal.show("a")
            val before = assertNotNull(view { it != null })
            assertEquals(0, before.proposal.approvals)
            syncData.value =
                SyncData(landmarks = listOf(proposal("a", votes = listOf(LandmarkVoteDto("p3", true, DAY + 1)))))
            val after = assertNotNull(view { it?.proposal?.approvals == 1 })
            // The same frame: the camera is not moved again
            assertEquals(before.frame, after.frame)
            assertTrue(proposal.isOpen)
        }
}
