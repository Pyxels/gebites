package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.claimOf
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.CloseOutcome
import de.gebites.app.sync.DeleteOutcome
import de.gebites.app.sync.DisputeOutcome
import de.gebites.app.sync.JoinOutcome
import de.gebites.app.sync.ProposeOutcome
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The controllers wired with the hooks MainViewModel uses ([navigationHooks], [runSessionHooks]); the view model
 * itself needs Android's main dispatcher.
 */
class ControllerWiringTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val now = 10L * 24 * 60 * 60_000
    private val me = Identity("https://example.org", "p1", "t", "Me", 0)

    private object NoJoins : JoinServer {
        override suspend fun dispute(
            seq: Long,
            noticeSeq: Long?,
        ) = DisputeOutcome.Failed

        override suspend fun acceptJoin(id: String) = JoinOutcome.Failed

        override suspend fun declineJoin(id: String) = JoinOutcome.Failed

        override suspend fun proposeJoin(
            mySeq: Long,
            toSeq: Long,
        ) = JoinOutcome.Failed

        override fun forgetJoinRequest(id: String) = Unit
    }

    private class Wired(
        val nav: NavigationController,
        val history: HistoryController,
        val land: LandStoryController,
        val player: PlayerViewController,
        val landmark: LandmarkViewController,
        val propose: LandmarkProposeController,
        val recorder: RunRecorder,
        val join: JoinController,
        val session: RunSessionController,
        val runs: RunsController,
        val deleted: MutableList<String>,
        val closeLoop: CloseLoopController,
        val proposal: ProposalViewController,
    )

    private fun wired(block: suspend Wired.() -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val world = World.replay(listOf(claimOf(1, acceptedAtMs = now - 60_000)), checkpoints = CheckpointPolicy())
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
            val syncData = MutableStateFlow(SyncData())
            val identity = MutableStateFlow<Identity?>(me)
            val owners = MutableStateFlow(Owners(emptyList(), null))
            val store = RunStore(tmp.root)
            val messages = MessageController(scope)
            val cache = RunClaimCache()
            val history = HistoryController(scope, { now }, { claims.value.history }, { true })
            val land =
                LandStoryController(
                    claims,
                    owners,
                    store.runs,
                    flowOf(emptyList()),
                    MutableStateFlow(null),
                    MutableStateFlow(false),
                ) {
                    true
                }
            val player = PlayerViewController(claims, owners, { true }, { true }, land)
            val landmark = LandmarkViewController(MutableStateFlow(listOf(landmarkUi("l1"))), { true }, land, player)
            val join = JoinController(scope, claims, syncData, owners, identity, { now }, NoJoins, messages)
            val recorder = RunRecorder(tmp.root, store, { now })
            val propose =
                LandmarkProposeController(
                    scope,
                    syncData,
                    MutableStateFlow(emptyList()),
                    identity,
                    { now },
                    { ProposeOutcome.Offline },
                    messages,
                    // The Map screen: not while recording (the Run screen shows then)
                    canPick = { recorder.state.value !is RecordingState.Recording },
                    land = land,
                    player = player,
                    landmark = landmark,
                )
            val closeLoop = CloseLoopController(scope, { CloseOutcome.Offline }, messages)
            // The Landmarks screen's lists hold one pending proposal of another player
            val pending =
                ProposalUi("x1", "Landmark x1", "tower", 8.6, 50.1, OwnerUi("p2", "Lena", 1, false), 0, now + 60_000)
            val proposal =
                ProposalViewController(
                    MutableStateFlow(LandmarksUi(toVote = listOf(pending), nowMs = now)),
                    MutableStateFlow(emptyList()),
                    canShow = { true },
                    land = land,
                    player = player,
                    landmark = landmark,
                    castVote = { _, _, _ -> },
                )
            lateinit var session: RunSessionController
            lateinit var runs: RunsController
            val nav =
                NavigationController(
                    history,
                    { claims.value.history.size > 0 },
                    navigationHooks(
                        { land },
                        { player },
                        { landmark },
                        { session },
                        { error("Import is not wired here") },
                        { runs },
                        { join },
                        { propose },
                        { closeLoop },
                        { proposal },
                    ),
                )
            session =
                RunSessionController(
                    scope,
                    recorder,
                    claims,
                    syncData,
                    owners,
                    identity,
                    { now },
                    cache,
                    messages,
                    runSessionHooks(
                        { nav },
                        { land },
                        { player },
                        { landmark },
                        { propose },
                        { join },
                        { closeLoop },
                        { proposal },
                        sync = {},
                    ),
                    closeLoop.closing,
                )
            val deleted = mutableListOf<String>()
            runs =
                RunsController(
                    scope,
                    store.runs,
                    syncData,
                    claims,
                    owners,
                    { now },
                    cache,
                    nav,
                    messages,
                    deleteRun = {
                        deleted += it
                        DeleteOutcome.Ok
                    },
                    onDeleted = session::runDeleted,
                    closingIds = closeLoop.closing,
                )
            Wired(
                nav,
                history,
                land,
                player,
                landmark,
                propose,
                recorder,
                join,
                session,
                runs,
                deleted,
                closeLoop,
                proposal,
            ).block()
            scope.cancel()
        }

    private fun run(): RecordedRun = runOf("r1", squareLoop())

    @Test
    fun leavingARunDetailDropsItsDeleteQuestionAndJoinCandidates() =
        wired {
            nav.openRunDetail("r1")
            runs.requestDelete("r1")
            join.openJoinCandidates(1)
            assertNotNull(join.ui.first().sheet)
            nav.closeRunDetail()
            assertNull(join.ui.first().sheet)
            // The question is gone: a confirm now deletes nothing
            runs.confirmDelete()
            assertTrue(deleted.isEmpty())
        }

    @Test
    fun leavingARunDetailOrItsSummaryDropsTheCloseQuestion() =
        wired {
            val offer = RunCloseUi("r1", 91.0, 40_000.0, emptyList())
            nav.openRunDetail("r1")
            closeLoop.request(offer)
            assertEquals(offer, closeLoop.confirm.value)
            nav.closeRunDetail()
            assertNull(closeLoop.confirm.value)
            session.showImported(run(), SummaryKind.Imported)
            closeLoop.request(offer)
            session.dismissSummary()
            assertNull(closeLoop.confirm.value)
            // Confirmed: asked once, the question goes and nothing stays in flight
            closeLoop.request(offer)
            closeLoop.confirm()
            assertNull(closeLoop.confirm.value)
            withTimeout(10_000) { closeLoop.closing.first { it.isEmpty() } }
        }

    @Test
    fun aDeleteDismissesItsSummaryAndClosesItsDetail() =
        wired {
            session.showImported(run(), SummaryKind.Imported)
            assertEquals("r1", session.summary.first()?.runId)
            nav.openRunDetail("r1")
            runs.requestDelete("r1")
            runs.confirmDelete()
            withTimeout(10_000) { nav.state.first { it.runDetailId == null } }
            assertEquals(listOf("r1"), deleted)
            assertNull(session.summary.first())
        }

    @Test
    fun startingARunClosesHistoryAndTheLandStory() =
        wired {
            nav.openHistory()
            assertTrue(history.open.value)
            land.tap(8.6, 50.1)
            assertTrue(land.isOpen)
            session.startRun {}
            assertFalse(history.open.value)
            assertFalse(land.isOpen)
        }

    @Test
    fun startingARunAndOpeningScreensCloseThePlayerView() =
        wired {
            player.open("p2")
            assertTrue(player.isOpen)
            session.startRun {}
            assertFalse(player.isOpen)
            player.open("p2")
            nav.openHistory()
            assertFalse(player.isOpen)
            nav.closeHistory()
            // From the leaderboard: it closes, the view opens
            nav.openLeaderboard()
            nav.openPlayer("p2")
            assertTrue(player.isOpen)
            assertFalse(nav.state.value.leaderboard)
            nav.back(Screen.Map, landStory = true)
            assertFalse(player.isOpen)
        }

    @Test
    fun startingARunAndOpeningScreensCloseTheLandmarkCard() =
        wired {
            landmark.open("l1")
            assertTrue(landmark.isOpen)
            session.startRun {}
            assertFalse(landmark.isOpen)
            landmark.open("l1")
            nav.openHistory()
            assertFalse(landmark.isOpen)
            nav.closeHistory()
            landmark.open("l1")
            nav.openLeaderboard()
            assertFalse(landmark.isOpen)
            nav.closeLeaderboard()
            // Back on the map closes it
            landmark.open("l1")
            assertTrue(NavigationController.handlesBack(Screen.Map, landStory = landmark.isOpen))
            nav.back(Screen.Map, landStory = true)
            assertFalse(landmark.isOpen)
        }

    @Test
    fun pickingALandmarkSpotClosesTheCardsAndAnotherScreenEndsIt() =
        wired {
            land.tap(8.6, 50.1)
            assertTrue(land.isOpen)
            // A long press with a card open does nothing; the card's action closes it
            propose.longPress(8.6, 50.1)
            assertFalse(propose.isPicking)
            land.close()
            landmark.open("l1")
            propose.openHere()
            assertTrue(propose.isPicking)
            assertFalse(landmark.isOpen)
            // Another screen on the way (history, the standings) ends picking
            nav.openLeaderboard()
            assertFalse(propose.isPicking)
            nav.closeLeaderboard()
            propose.longPress(8.6, 50.1)
            assertTrue(propose.isPicking)
            // Back ends it
            nav.back(Screen.PickLandmark, landStory = false)
            assertFalse(propose.isPicking)
        }

    @Test
    fun pickingIsBlockedWhileRecordingAndARunEndsIt() =
        wired {
            propose.longPress(8.6, 50.1)
            assertTrue(propose.isPicking)
            session.startRun {}
            withTimeout(10_000) { recorder.state.first { it is RecordingState.Recording } }
            assertFalse(propose.isPicking)
            propose.longPress(8.6, 50.1)
            propose.openHere()
            assertFalse(propose.isPicking)
        }

    @Test
    fun openingTheLandmarksScreenClosesTheCardsAndPicking() =
        wired {
            landmark.open("l1")
            nav.openLandmarks()
            assertFalse(landmark.isOpen)
            nav.closeLandmarks()
            propose.openHere()
            assertTrue(propose.isPicking)
            nav.openLandmarks()
            assertFalse(propose.isPicking)
            // A landmark tapped in the list: the card opens although the screen was not the map
            landmark.show("l1")
            assertTrue(landmark.isOpen)
            assertNotNull(landmark.frame.value)
            nav.openLeaderboard()
            assertFalse(landmark.isOpen)
            assertNull(landmark.frame.value)
        }

    @Test
    fun aProposalShownOnTheMapClosesBackToTheListAndWithTheCardsOverTheMap() =
        wired {
            nav.openLandmarks()
            proposal.show("x1")
            assertTrue(proposal.isOpen)
            val view = withTimeout(10_000) { proposal.view.first { it != null } }
            assertEquals("x1", view?.proposal?.id)
            // Back: the view closes, the list under it stays open
            nav.back(Screen.Proposal, landStory = false)
            assertFalse(proposal.isOpen)
            assertTrue(nav.state.value.landmarks)
            // Any screen that closes the cards over the map on its way closes the view too (a proposal's
            // notification, which opens the list anew, does the same)
            proposal.show("x1")
            nav.openLandmarks()
            assertFalse(proposal.isOpen)
            proposal.show("x1")
            nav.openLeaderboard()
            assertFalse(proposal.isOpen)
            // The cards over the map close when it opens
            nav.closeLeaderboard()
            landmark.show("l1")
            proposal.show("x1")
            assertFalse(landmark.isOpen)
            assertTrue(proposal.isOpen)
        }

    @Test
    fun aRunThatStartsClosesTheProposalShownAndLeavesTheRecordingAlone() =
        wired {
            nav.openLandmarks()
            proposal.show("x1")
            assertTrue(proposal.isOpen)
            session.startRun {}
            withTimeout(10_000) { recorder.state.first { it is RecordingState.Recording } }
            assertFalse(proposal.isOpen)
            // Neither picking nor a card came with it
            assertFalse(propose.isPicking)
            assertFalse(landmark.isOpen)
        }
}
