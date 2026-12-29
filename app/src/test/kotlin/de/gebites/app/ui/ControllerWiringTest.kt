package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.imports.HealthReader
import de.gebites.app.imports.HealthSession
import de.gebites.app.imports.HealthStatus
import de.gebites.app.imports.RouteRead
import de.gebites.app.imports.RunImporter
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.claimOf
import de.gebites.app.run.rectClaim
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.app.run.squareWithSmallLoop
import de.gebites.app.sync.CloseOutcome
import de.gebites.app.sync.DeleteOutcome
import de.gebites.app.sync.DisputeOutcome
import de.gebites.app.sync.JoinOutcome
import de.gebites.app.sync.ProposeOutcome
import de.gebites.app.sync.SyncData
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.TestServer
import de.gebites.app.world.polygonsOf
import de.gebites.app.world.replayed
import de.gebites.core.RecordedRun
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.RunDetailDto
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.locationtech.jts.geom.MultiPolygon
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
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

    private object NoHealth : HealthReader {
        override fun status() = HealthStatus.Unavailable

        override suspend fun hasPermission() = false

        override suspend fun recentSessions(nowMs: Long) = emptyList<HealthSession>()

        override suspend fun route(id: String) = RouteRead.NoRoute
    }

    private object NoImports : ImportHooks {
        override fun closeLand() = Unit

        override suspend fun showImported(run: RecordedRun) = Unit

        override fun openAlreadyImported(runId: String) = Unit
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
        val store: RunStore,
        val syncData: MutableStateFlow<SyncData>,
        /** The run details as they come, collected once (as the screens do) from the first look at them on. */
        val details: StateFlow<RunDetailUi?>,
        /** The runs read for a detail, in order. */
        val loads: List<String>,
        /** Run files (by name) that cannot be read: a disk error. */
        val unreadable: MutableSet<String>,
        /** The tracks the server gives, by run id (none: no answer, as offline). */
        val serverTracks: MutableMap<String, RunTrackDto>,
        /** The tracks asked of the server, in order. */
        val fetched: List<String>,
        /** The land the server tells in a run's detail, by run id (none: no answer, as offline). */
        val toldLands: MutableMap<String, MultiPolygon>,
        val imports: ImportController,
        /** The landmarks on the map: l1. */
        val landmarks: MutableStateFlow<List<LandmarkUi>>,
    ) {
        /** A tap on the notification of a reaction to my photo "pic" of l1. */
        suspend fun openReactionNotice() =
            openLandmarkFromNotice("l1", "pic", landmarks, nav, landmark, recorder, session, imports, propose)

        suspend fun detail(match: (RunDetailUi?) -> Boolean): RunDetailUi? =
            withTimeout(10_000) { details.first(match) }
    }

    private fun wired(block: suspend Wired.() -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val server = TestServer(replayed(listOf(claimOf(1, acceptedAtMs = now - 60_000))))
            val claims = MutableStateFlow(server.world)
            val syncData = MutableStateFlow(SyncData())
            val identity = MutableStateFlow<Identity?>(me)
            val owners = MutableStateFlow(Owners(emptyList(), null))
            val unreadable = mutableSetOf<String>()
            val store =
                RunStore(tmp.root, { file ->
                    if (file.name in unreadable) throw IOException("unreadable")
                    file.readText()
                })
            store.refresh()
            val loads = CopyOnWriteArrayList<String>()
            val messages = MessageController(scope)
            val cache = RunClaimCache()
            val history = HistoryController(scope, { now }, { claims.value.historyIndex }, { true })
            val land =
                LandStoryController(
                    claims,
                    owners,
                    store.runs,
                    flowOf(emptyList()),
                    MutableStateFlow(null),
                    MutableStateFlow(false),
                    server,
                ) {
                    true
                }
            val serverTracks = java.util.concurrent.ConcurrentHashMap<String, RunTrackDto>()
            val fetched = CopyOnWriteArrayList<String>()
            val toldLands = java.util.concurrent.ConcurrentHashMap<String, MultiPolygon>()
            val views =
                object : ServerViews {
                    override suspend fun run(runId: String): Fetched<RunDetailDto> =
                        toldLands[runId]?.let {
                            Fetched.Ok(RunDetailDto(runId, "p1", true, 0, 0, 0, land = polygonsOf(it)))
                        } ?: Fetched.Failed
                }
            // As MainViewModel has them
            val tracks =
                PlayerTracks(
                    meId = { me.playerId },
                    localRun = store::load,
                    fetch = { id ->
                        fetched += id
                        serverTracks[id]
                    },
                    closeLineOf = { emptyList() },
                )
            val player = PlayerViewController(claims, owners, { true }, { true }, land)
            val landmarks = MutableStateFlow(listOf(landmarkUi("l1")))
            val landmark = LandmarkViewController(landmarks, { true }, land, player)
            val importer = RunImporter(store, Tombstones(tmp.root) { now }, { emptySet() }) { now }
            val imports = ImportController(scope, importer, NoHealth, store.runs, { me.playerId }, { now }, NoImports)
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
                    { claims.value.historyIndex.size > 0 },
                    navigationHooks(
                        { land },
                        { player },
                        { landmark },
                        { session },
                        { imports },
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
                    { id ->
                        loads += id
                        store.load(id)
                    },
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
                    serverRoute = { run -> if (store.pointsDropped(run.id)) tracks.serverRoute(run) else null },
                    views = views,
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
                store,
                syncData,
                runs.runDetail.stateIn(scope, SharingStarted.Lazily, null),
                loads,
                unreadable,
                serverTracks,
                fetched,
                toldLands,
                imports,
                landmarks,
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
    fun aRunDetailReadsItsRouteOncePerOpenedRun() =
        wired {
            val first = run()
            val second = runOf("r2", squareLoop().take(150)).copy(startedAtMs = 5_000)
            store.save(first)
            store.save(second)
            nav.openRunDetail("r1")
            val shown = detail { it?.runId == "r1" }
            assertEquals(first.points, shown?.track)
            assertEquals(false, shown?.routeMissing)
            assertEquals(1, shown?.loops)
            // What changes the detail but not the run (a sync: the server took it) reads nothing again
            syncData.value = SyncData(results = mapOf("r1" to UploadResult("r1", 1, claimM2 = 40_000.0)))
            assertEquals(first.points, detail { it?.status == RunStatus.Uploaded }?.track)
            // Another run saved neither
            store.save(runOf("r3", squareLoop()).copy(startedAtMs = 9_000))
            assertNull(withTimeoutOrNull(300) { details.first { it?.runId != "r1" } })
            assertEquals(listOf("r1"), loads)
            // The detail of another run: that one is read, once
            nav.hopToRun(RunTarget.Mine("r2"))
            assertEquals(second.points, detail { it?.runId == "r2" }?.track)
            assertEquals(listOf("r1", "r2"), loads)
            // Closed and opened again: read again, nothing was kept
            nav.closeRunDetail()
            detail { it == null }
            nav.openRunDetail("r1")
            assertEquals(first.points, detail { it?.runId == "r1" }?.track)
            assertEquals(listOf("r1", "r2", "r1"), loads)
        }

    @Test
    fun aRunDetailCountsAnOldResultsLoopsAgain() =
        wired {
            store.save(runOf("small", squareWithSmallLoop()))
            syncData.value = SyncData(results = mapOf("small" to UploadResult("small", 2, claimM2 = 43_600.0)))
            nav.openRunDetail("small")
            assertEquals(1, detail { it?.runId == "small" }?.loops)
        }

    @Test
    fun aRunWhoseFileCannotBeReadShowsItsFactsWithoutARoute() =
        wired {
            val taken = run()
            val waiting = runOf("r2", squareLoop()).copy(startedAtMs = 5_000)
            store.save(taken)
            store.save(waiting)
            syncData.value = SyncData(results = mapOf("r1" to UploadResult("r1", 1, claimM2 = 40_000.0)))
            unreadable += listOf("r1.json", "r2.json")
            // A run the server took: its numbers are all there, only the track is not
            nav.openRunDetail("r1")
            val shown = assertNotNull(detail { it?.runId == "r1" })
            assertTrue(shown.routeMissing)
            assertTrue(shown.track.isEmpty())
            assertEquals(taken.startedAtMs, shown.startedAtMs)
            assertEquals(taken.endedAtMs, shown.endedAtMs)
            assertEquals(taken.distanceM, shown.distanceM)
            assertEquals(taken.movingMs, shown.movingMs)
            assertEquals(RunStatus.Uploaded, shown.status)
            assertEquals(1, shown.loops)
            assertEquals(40_000.0, shown.claimM2)
            // The detail stays open, and the run stays in the list
            assertEquals("r1", nav.state.value.runDetailId)
            assertEquals(listOf("r1", "r2"), store.runs.value.map { it.id })
            // A run still waiting: no loops and no preview without its points, but its times, and it can be deleted
            nav.hopToRun(RunTarget.Mine("r2"))
            val pending = assertNotNull(detail { it?.runId == "r2" })
            assertTrue(pending.routeMissing)
            assertEquals(RunStatus.Pending, pending.status)
            assertEquals(0, pending.loops)
            assertTrue(pending.land.isEmpty)
            assertEquals(waiting.distanceM, pending.distanceM)
            assertTrue(pending.deletable)
            // Readable again and opened again: the route is back
            unreadable.clear()
            nav.closeRunDetail()
            detail { it == null }
            nav.openRunDetail("r2")
            val back = assertNotNull(detail { it?.runId == "r2" })
            assertFalse(back.routeMissing)
            assertEquals(waiting.points, back.track)
            assertEquals(1, back.loops)
        }

    @Test
    fun theDetailOfARunWithoutPointsTakesTheServersTrackOrShowsItIsNotAvailable() =
        wired {
            val run = run()
            store.save(run)
            store.dropPoints(run)
            syncData.value =
                SyncData(
                    results = mapOf("r1" to UploadResult("r1", 1, claimM2 = 40_000.0)),
                    serverVersion = VersionDto("0.9.0", "0.1.0"),
                )
            // Offline: the facts without a route
            nav.openRunDetail("r1")
            val offline = assertNotNull(detail { it?.runId == "r1" })
            assertTrue(offline.routeMissing)
            assertTrue(offline.track.isEmpty())
            assertEquals(run.distanceM, offline.distanceM)
            assertEquals(RunStatus.Uploaded, offline.status)
            assertEquals(1, offline.loops)
            assertEquals(listOf("r1"), fetched)
            nav.closeRunDetail()
            detail { it == null }
            // The server answers: its track is the route
            serverTracks["r1"] = RunTrackDto("r1", "p1", run.startedAtMs, run.endedAtMs, run.points, run.segmentStarts)
            nav.openRunDetail("r1")
            val online = assertNotNull(detail { it?.runId == "r1" })
            assertFalse(online.routeMissing)
            assertEquals(run.points, online.track)
            assertEquals(listOf("r1", "r1"), fetched)
            // Kept: opened again, it is not fetched again
            nav.closeRunDetail()
            detail { it == null }
            nav.openRunDetail("r1")
            assertEquals(run.points, detail { it?.runId == "r1" }?.track)
            assertEquals(listOf("r1", "r1"), fetched)
            // A run whose file cannot be read is not asked of the server
            store.save(runOf("r2", squareLoop()).copy(startedAtMs = 5_000))
            unreadable += "r2.json"
            nav.hopToRun(RunTarget.Mine("r2"))
            assertTrue(assertNotNull(detail { it?.runId == "r2" }).routeMissing)
            assertEquals(listOf("r1", "r1"), fetched)
        }

    @Test
    fun theServersLandAloneShowsOnceItHasTheClosing() =
        wired {
            store.save(run())
            val own = claimOf(1)
            // As the answer to closing it had it; an update of the server cut two thirds off since
            val kept = rectClaim(2, 200.0, 0.0, 400.0, 200.0, runId = "r1", closing = true)
            val closing = GeoCodec.fromCoords(rectClaim(2, 200.0, 0.0, 400.0, 66.0).coordinates)
            // Land only the server knows of, so the detail that has it is made with what the server told
            val moved = GeoCodec.fromCoords(rectClaim(3, 600.0, 0.0, 700.0, 100.0).coordinates)
            syncData.value =
                SyncData(
                    results = mapOf("r1" to UploadResult("r1", 1, own, claimM2 = 40_000.0)),
                    closes = mapOf("r1" to CloseRunResult("r1", kept, 1, 91.0, 40_000.0, 40_000.0, acceptedAtMs = 1)),
                )

            suspend fun landWith(told: MultiPolygon): MultiPolygon {
                toldLands["r1"] = told
                nav.openRunDetail("r1")
                val shown = detail { it?.runId == "r1" && it.land.intersects(moved.interiorPoint) }
                nav.closeRunDetail()
                detail { it == null }
                return assertNotNull(shown).land
            }
            val ownLand = GeoCodec.fromCoords(own.coordinates)
            val told = Geo.unionAll(listOf(ownLand, closing, moved))
            // The server's answer has six decimals: some square metres along the edges
            assertEquals(0.0, Areas.m2(landWith(told).symDifference(told)), 100.0)
            // Told without the closing: what the phone kept of it shows too
            val before = Geo.union(ownLand, moved)
            val both = Geo.union(before, GeoCodec.fromCoords(kept.coordinates))
            assertEquals(0.0, Areas.m2(landWith(before).symDifference(both)), 100.0)
        }

    @Test
    fun aRunDetailWhoseFileIsGoneClosesWithItsRun() =
        wired {
            store.save(run())
            assertTrue(File(tmp.root, "runs/r1.json").delete())
            assertEquals(listOf("r1"), store.runs.value.map { it.id })
            // The screens look at the details from here on
            detail { it == null }
            nav.openRunDetail("r1")
            withTimeout(10_000) { nav.state.first { it.runDetailId == null } }
            detail { it == null }
            assertTrue(store.runs.value.isEmpty())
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
    fun aReactionsNotificationOpensThePhotoFromWhereverTheAppIs() =
        wired {
            val places =
                mapOf<String, () -> Unit>(
                    "map" to {},
                    "standings" to nav::openLeaderboard,
                    "landmarks" to nav::openLandmarks,
                    "you" to nav::openYou,
                    "history" to nav::openHistory,
                    "run menu" to nav::openRunMenu,
                    "my run" to { nav.openRunDetail("r1") },
                    "import" to imports::openImport,
                    "picking" to propose::openHere,
                    "another card" to { land.tap(8.6, 50.1) },
                )
            for ((place, open) in places) {
                open()
                openReactionNotice()
                assertTrue(nav.onMap, place)
                assertEquals("l1", landmark.view.first()?.id, place)
                assertEquals("pic", landmark.whole.value, place)
                landmark.close()
            }
        }

    @Test
    fun aReactionsNotificationLeavesWhatWasOpenedWhileItsLandmarkLoads() =
        wired {
            val there = landmarks.value

            suspend fun noticeThen(open: suspend () -> Unit) {
                landmarks.value = emptyList()
                coroutineScope {
                    launch(start = CoroutineStart.UNDISPATCHED) { openReactionNotice() }
                    open()
                    landmarks.value = there
                }
            }
            noticeThen {}
            assertTrue(landmark.isOpen)
            landmark.close()
            val opened =
                mapOf<String, suspend () -> Unit>(
                    "standings" to { nav.openLeaderboard() },
                    "history" to { nav.openHistory() },
                    "import" to { imports.openImport() },
                    "picking" to { propose.openHere() },
                    "summary" to { session.showImported(run(), SummaryKind.Imported) },
                    "run" to {
                        session.startRun {}
                        withTimeout(10_000) { recorder.state.first { it is RecordingState.Recording } }
                    },
                )
            for ((what, open) in opened) {
                noticeThen(open)
                assertFalse(landmark.isOpen, what)
                session.dismissSummary()
            }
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
