package de.gebites.app.ui

import de.gebites.app.run.RunMeta
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.TestServer
import de.gebites.app.world.replayed
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.PlayerViewDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Season
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The map's stories while the server is slow or gone. The screens collect these flows together, so one that says
 * nothing until the server does would hold up all of them.
 */
class SlowServerTest {
    private val dec = Season(2026, 12)
    private val now = dec.startMs + 20 * 24 * 60 * MS_PER_MINUTE
    private val me = PlayerDto("p1", "Ann", 0)
    private val owners = MutableStateFlow(Owners(listOf(me, PlayerDto("p2", "Bob", 1)), me))
    private val server =
        TestServer(
            replayed(
                listOf(
                    claimOf(1, playerId = "p2", acceptedAtMs = now - 60 * MS_PER_MINUTE),
                    claimOf(2, squareLoop(50.2), playerId = "p2", acceptedAtMs = now - 30 * MS_PER_MINUTE),
                ),
            ),
            players = listOf(me, PlayerDto("p2", "Bob", 1)),
            now = now,
        )

    /** Answers as [server] once [gate] opens. */
    private class Slow(
        private val server: TestServer,
    ) : ServerViews by server {
        var gate = CompletableDeferred(Unit)

        override suspend fun landStory(
            lon: Double,
            lat: Double,
            seq: Long?,
        ): Fetched<LandStoryDto?> {
            gate.await()
            return server.landStory(lon, lat, seq)
        }

        override suspend fun player(
            playerId: String,
            selected: Long,
        ): Fetched<PlayerViewDto> {
            gate.await()
            return server.player(playerId, selected)
        }

        override suspend fun claim(seq: Long): Fetched<ClaimDto?> {
            gate.await()
            return server.claim(seq)
        }
    }

    private val slow = Slow(server)
    private val pending = MutableStateFlow<List<Pair<RunInfo, MultiPolygon>>>(emptyList())
    private var told = 0
    private val land =
        LandStoryController(
            MutableStateFlow(server.world),
            owners,
            MutableStateFlow(emptyList()),
            pending,
            MutableStateFlow(null),
            MutableStateFlow(false),
            slow,
            onOffline = { told++ },
        ) { true }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking<Unit> { withTimeout(20_000) { block() } }

    private suspend fun LandStoryController.told(match: (LandStoryUi?) -> Boolean) = story.first(match)

    @Test
    fun aStoryOpenWhenTheAppComesBackShowsBeforeTheServerAnswers() =
        test {
            land.tap(8.601, 50.1009)
            val before = land.told { it != null }
            slow.gate = CompletableDeferred()
            // A new collection, as after some seconds in the background
            assertEquals(before, withTimeout(1_000) { land.told { it != null } })
            // And stays when the server is gone, without a word
            server.offline = true
            slow.gate.complete(Unit)
            val job = launch { land.story.collect { } }
            delay(100)
            job.cancel()
            assertTrue(land.isOpen)
            assertEquals(0, told)
        }

    @Test
    fun theFirstStoryNeverHoldsUpTheScreen() =
        test {
            slow.gate = CompletableDeferred()
            land.tap(8.601, 50.1009)
            assertNull(withTimeout(1_000) { land.story.first() })
            assertTrue(land.isOpen)
        }

    @Test
    fun myWaitingRunTellsItsStoryAtOnceAndTheEarlierHoldersLater() =
        test {
            val run = RecordedRun("mine", now - 10 * MS_PER_MINUTE, now, 600.0, squareLoop())
            pending.value = listOf(RunMeta.of(run) to GeoCodec.fromCoords(claimOf(9).coordinates))
            slow.gate = CompletableDeferred()
            land.tap(8.601, 50.1009)
            val first = assertNotNull(withTimeout(1_000) { land.told { it != null } })
            assertTrue(first.pending)
            assertTrue(first.previous.isEmpty())
            slow.gate.complete(Unit)
            assertEquals(1, land.told { it?.previous?.isNotEmpty() == true }?.previous?.size)
            // Uploaded meanwhile, after an answer that never came: no word of being offline
            land.close()
            assertNull(land.story.first())
            server.offline = true
            land.tap(8.6011, 50.1009)
            val job = launch { land.story.collect { } }
            delay(100)
            pending.value = emptyList()
            delay(100)
            job.cancel()
            assertEquals(0, told)
        }

    @Test
    fun theCameraGoesFromRunToRunAndStaysWhenTheAppComesBack() =
        test {
            val player =
                PlayerViewController(
                    MutableStateFlow(server.world),
                    owners,
                    { true },
                    { true },
                    land,
                    slow,
                    onOffline = { told++ },
                )
            player.open("p2")
            val keys = ArrayList<String?>()
            val job =
                launch {
                    player.view.collect { v ->
                        v?.frame?.key.let {
                            if (keys.lastOrNull() !=
                                it
                            ) {
                                keys += it
                            }
                        }
                    }
                }
            delay(100)
            for (seq in listOf(1L, 2L)) {
                slow.gate = CompletableDeferred()
                player.select(seq)
                delay(100)
                slow.gate.complete(Unit)
                delay(100)
            }
            job.cancel()
            assertEquals(listOf("player:p2", "run:1:0", "run:2:0"), keys.filterNotNull())
            slow.gate = CompletableDeferred()
            assertEquals("run:2:0", withTimeout(1_000) { player.view.first() }?.frame?.key)
            assertEquals(0, told)
        }

    @Test
    fun playShowsOutlinesOnASlowConnection() =
        history(
            object : ServerViews by server {
                override suspend fun claim(seq: Long): Fetched<ClaimDto?> {
                    delay(300)
                    return server.claim(seq)
                }
            },
        ) { h ->
            h.controller.open()
            h.view.ui.first { it?.render != null }
            val outlines = LinkedHashSet<Long>()
            val job = launch { h.view.ui.collect { u -> u?.outline?.let { outlines += it.id } } }
            h.controller.previousChange()
            delay(100)
            // On to another claim before the first one's answer
            h.controller.previousChange()
            delay(1_200)
            job.cancel()
            assertEquals(2, outlines.size)
        }

    @Test
    fun anOutlineWaitedForIsDroppedOnceItsRowIsLeft() =
        history(slow) { h ->
            h.controller.open()
            h.view.ui.first { it?.render != null }
            val outlines = LinkedHashSet<HistoryOutline>()
            val job = launch { h.view.ui.collect { u -> u?.outline?.let { outlines += it } } }
            // A row picked, then away from it
            slow.gate = CompletableDeferred()
            h.controller.showClaim(2)
            delay(100)
            h.controller.previousChange()
            slow.gate.complete(Unit)
            delay(700)
            assertEquals(1, outlines.size)
            assertNull(outlines.single().bounds)
            // Any claim, then closed and opened again
            outlines.clear()
            slow.gate = CompletableDeferred()
            h.controller.nextChange()
            delay(100)
            val left = assertNotNull(h.controller.reached.value).id
            h.controller.close()
            delay(100)
            h.controller.open()
            h.controller.previousChange()
            slow.gate.complete(Unit)
            delay(700)
            assertTrue(outlines.isNotEmpty())
            assertTrue(outlines.none { it.id == left })
            job.cancel()
        }

    @Test
    fun aRunDeletedEarlierChangesTheStandingsAtRest() {
        val before =
            listOf(
                claimOf(1, playerId = "p1", acceptedAtMs = now - 60 * MS_PER_MINUTE),
                claimOf(2, squareLoop(50.2), playerId = "p2", acceptedAtMs = now - 30 * MS_PER_MINUTE),
            )
        val players = listOf(me, PlayerDto("p2", "Bob", 1))
        val asked = TestServer(replayed(before), players = players, now = now)
        val after =
            TestServer(
                replayed(before, listOf(LinkEventDto(1, "retract", 1, null, "p1", now - 60_000))),
                players = players,
                now = now,
            )
        var current = asked
        val views =
            object : ServerViews by asked {
                override suspend fun historyAt(
                    seq: Long,
                    atMs: Long?,
                ) = current.historyAt(seq, atMs)

                override suspend fun standingsAt(
                    seq: Long,
                    atMs: Long,
                ) = current.standingsAt(seq, atMs)
            }
        history(views) { h ->
            h.world.value = asked.world
            h.controller.open()
            h.controller.scrubTo(now + 24 * 60 * MS_PER_MINUTE)
            val job = launch { h.view.ui.collect { } }

            fun mine(u: HistoryUi?) = u?.rows?.firstOrNull { it.owner.id == "p1" }?.pointsTenths ?: 0
            h.view.ui.first { mine(it) > 0 }
            delay(1_500)
            current = after
            h.world.value = after.world
            delay(2_000)
            assertEquals(0, mine(h.view.ui.first()))
            job.cancel()
        }
    }

    @Test
    fun aFrameOfALandmarksApprovalKeepsItsOwnMonthsPoints() {
        val approved = dec.endMs + 24 * 60 * MS_PER_MINUTE
        val mark = LandmarkDto("l1", "l1", "tower", 50.1009, 8.601, "p3", 0, approvedAtMs = approved)
        history(server, listOf(mark)) { h ->
            h.controller.open()
            h.controller.scrubTo(approved + 24 * 60 * MS_PER_MINUTE)
            h.view.ui.first { it?.rows?.isNotEmpty() == true }
            val job = launch { h.view.ui.collect { } }
            delay(1_000)
            server.offline = true
            // Back in December the frame held is of January
            h.controller.scrubTo(dec.endMs - 24 * 60 * MS_PER_MINUTE)
            delay(700)
            assertTrue(assertNotNull(h.view.ui.first()).rows.isEmpty())
            job.cancel()
        }
    }

    private class History(
        val controller: HistoryController,
        val view: HistoryView,
        val world: MutableStateFlow<de.gebites.app.world.ServerWorld>,
    )

    private fun history(
        views: ServerViews,
        landmarks: List<LandmarkDto> = emptyList(),
        block: suspend CoroutineScope.(History) -> Unit,
    ) = test {
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        try {
            val world = MutableStateFlow(server.world)
            val c =
                HistoryController(
                    scope,
                    { now + 40L * 24 * 60 * MS_PER_MINUTE },
                    { world.value.historyIndex },
                    { true },
                )
            val view =
                HistoryView(
                    scope,
                    c,
                    world,
                    flowOf(landmarks),
                    owners,
                    views,
                    { 1L },
                    { told++ },
                    { now + 40L * 24 * 60 * MS_PER_MINUTE },
                )
            block(History(c, view, world))
        } finally {
            job.cancel()
        }
    }

    @Test
    fun historyShowsWhileTheOutlineIsOnItsWay() =
        history(slow) { h ->
            h.controller.open()
            h.view.ui.first { it?.render != null }
            h.controller.previousChange()
            slow.gate = CompletableDeferred()
            assertNotNull(withTimeout(1_000) { h.view.ui.first { it != null } })
            slow.gate.complete(Unit)
            assertNotNull(h.view.ui.first { it?.outline != null })
        }

    @Test
    fun anotherMonthsStandingsNeverStandInAndComeOnceTheServerIsBack() =
        history(server) { h ->
            h.controller.open()
            h.view.ui.first { it?.render != null }
            val job = launch { h.view.ui.collect { } }
            delay(700)
            server.offline = true
            // January 5: the last claim was in December
            h.controller.scrubTo(dec.endMs + 5 * 24 * 60 * MS_PER_MINUTE)
            delay(700)
            assertTrue(assertNotNull(h.view.ui.first()).rows.isEmpty())
            assertEquals(1, told)
            server.offline = false
            val rows = h.view.ui.first { it?.rows?.isNotEmpty() == true }
            assertTrue(assertNotNull(rows).rows.first { it.owner.id == "p2" }.pointsTenths > 0)
            assertEquals(1, told)
            job.cancel()
        }

    @Test
    fun pointsOfALaterTimeNeverStandIn() =
        history(server) { h ->
            h.controller.open()
            // From one collection, as the screen's: a new one starts without the points of the time shown
            var bobs = 0L
            val job =
                launch {
                    h.view.ui.collect { u -> bobs = u?.rows?.firstOrNull { it.owner.id == "p2" }?.pointsTenths ?: 0 }
                }
            val hour = 60 * MS_PER_MINUTE
            val last = server.world.historyIndex.run { shownFrom(size - 1) }
            h.controller.scrubTo(last + 3 * hour)
            delay(1_500)
            val early = bobs
            assertTrue(early > 0)
            h.controller.scrubTo(last + 9 * hour)
            delay(1_500)
            assertTrue(bobs > early, "$early $bobs")
            server.offline = true
            h.controller.scrubTo(last + 3 * hour)
            delay(500)
            assertTrue(bobs <= early, "$early $bobs")
            job.cancel()
        }

    @Test
    fun theLandOfARunIsAskedForAgainUntilItIsThere() =
        test {
            server.offline = true
            val lands = async { runLands(flowOf("r2"), MutableStateFlow(server.world), server).first { it != null } }
            while (server.asked.isEmpty()) delay(5)
            assertEquals(listOf("run r2"), server.asked.filter { it.startsWith("run") })
            server.offline = false
            assertEquals("r2", withTimeout(10_000) { lands.await() }?.first)
        }

    @Test
    fun nothingIsAskedAgainWhileNobodyLooks() =
        history(server) { h ->
            server.offline = true
            h.controller.open()
            val job = launch { h.view.ui.collect { } }
            delay(500)
            job.cancel()
            delay(100)
            val asked = server.asked.size
            assertTrue(asked > 0)
            delay(6_000)
            assertEquals(asked, server.asked.size)
            // Back on screen it goes on
            server.offline = false
            assertNotNull(h.view.ui.first { it?.render != null })
        }

    @Test
    fun aServerThatNeverAnswersLeavesHistoryOpenable() =
        history(
            object : ServerViews by server {
                override suspend fun claim(seq: Long): Fetched<ClaimDto?> = awaitCancellation()
            },
        ) { h ->
            h.controller.open()
            assertNotNull(h.view.ui.first { it?.render != null })
            h.controller.previousChange()
            h.controller.close()
            assertNull(h.view.ui.first { it == null })
            assertFalse(h.controller.open.value)
        }
}
