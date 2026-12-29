package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.app.run.openSquare
import de.gebites.app.run.rectClaim
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.ServerRuns
import de.gebites.app.sync.SyncData
import de.gebites.app.world.TestServer
import de.gebites.app.world.orNull
import de.gebites.app.world.replayed
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.MyUnclaimedRunDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LandGeometry
import de.gebites.core.imports.ImportOutcome
import de.gebites.core.imports.Imports
import de.gebites.core.pathLengthM
import de.gebites.core.story.BRIEF_HOLDING_MS
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The test square (200 m at 50.1, 8.6) is about 4 ha. */
private const val SQUARE_M2 = 40_000.0

/** A day in milliseconds. */
private const val DAY_MS = 24 * 60 * 60 * 1000L

/** A point well inside the test square. */
private const val IN_LON = 8.6014
private const val IN_LAT = 50.1009

class OtherRunTest {
    /** Ann is me. */
    private val owners =
        Owners(listOf(PlayerDto("bob", "Bob", 2), PlayerDto("cleo", "Cleo", 1)), PlayerDto("me", "Ann", 0))

    private fun state(
        claims: List<ClaimDto>,
        links: List<LinkEventDto> = emptyList(),
        nowMs: Long = 3_000,
    ): TestServer = TestServer(replayed(claims, links), "me", now = nowMs)

    /** The detail with the land the server tells. */
    private fun buildOtherRun(
        runId: String,
        server: TestServer,
        owners: Owners,
        nowMs: Long,
        track: OtherTrackUi = OtherTrackUi.Loading,
    ): OtherRunUi? =
        buildOtherRun(
            runId,
            server.world,
            owners,
            nowMs,
            track,
            LandGeometry.of(runBlocking { server.run(runId) }.orNull()?.land.orEmpty()),
        )

    private fun runAt(
        server: TestServer,
        runs: List<RecordedRun>,
        open: RunTarget? = null,
        lon: Double = IN_LON,
        lat: Double = IN_LAT,
    ): RunTarget? = server.storyAt(lon, lat)?.let { runAt(it, server.world, runs, "me", open) }

    @Test
    fun myRunOnlyOnTheServerOffersToCloseItsLoop() {
        val now = DAY_MS
        val none = state(emptyList())
        val list = ServerRuns(unclaimed = listOf(MyUnclaimedRunDto("m", 0, 1_000, 2_000, true, "polar")))
        val data = SyncData(serverRuns = list)
        val row = assertNotNull(serverRunRow("m", emptyList(), data, none.world, owners, now))
        val points = openSquare()
        val stats = trackStatsOf(points, emptyList(), points.first().tMs, points.last().tMs)
        val track = OtherTrackUi.Loaded(PlayerTrackUi("m", 0, points), stats)
        val run = buildUnclaimedRun(row, "me", owners, track)
        assertTrue(run.noLoop)
        assertTrue(run.runner.isMe)

        fun offer(
            of: OtherRunUi,
            atMs: Long,
        ) = serverRunClose(of, null, atMs, RunClaimCache())
        val offer = assertNotNull(offer(run, now))
        assertEquals(91.0, offer.lineM, 3.0)
        assertEquals(SQUARE_M2, offer.addedM2, 2_000.0)
        assertTrue(offer.toRunStart)
        // Too late, no track yet, being deleted, or another player's run
        assertNull(offer(run, 2_000 + ApiLimits.DELETE_WINDOW_MS + 1))
        assertNull(offer(run.copy(track = OtherTrackUi.Loading), now))
        assertNull(offer(run.copy(mine = row.copy(deleting = true)), now))
        assertNull(offer(run.copy(mine = null), now))
        // With a claim of its own not before its land is there: closing adds only what lies beyond it
        val claimed = run.copy(facts = RunClaimFacts(seq = 1))
        assertNull(offer(claimed, now))
        assertNull(serverRunClose(claimed, GeoCodec.fromCoords(claimOf(1).coordinates), now, RunClaimCache()))
    }

    @Test
    fun myRunOnlyOnTheServerOffersRanWithSomeoneWhenSomeoneCanBeAsked() {
        val mine = claimOf(1, playerId = "me", runId = "m", acceptedAtMs = 1_000)
        assertNull(assertNotNull(buildOtherRun("m", state(listOf(mine)), owners, 3_000)).facts.askJoinSeq)
        val bobs = claimOf(2, playerId = "bob", runId = "b", acceptedAtMs = 2_000)
        val run = assertNotNull(buildOtherRun("m", state(listOf(mine, bobs)), owners, 3_000))
        assertEquals(1L, run.facts.askJoinSeq)
        // Not on Bob's run, and not once the window is over
        assertNull(assertNotNull(buildOtherRun("b", state(listOf(mine, bobs)), owners, 3_000)).facts.askJoinSeq)
        assertNull(
            assertNotNull(
                buildOtherRun("m", state(listOf(mine, bobs), nowMs = 3 * DAY_MS), owners, 3 * DAY_MS),
            ).facts.askJoinSeq,
        )
    }

    @Test
    fun anotherPlayersRunHasItsLandFromWhomAndNoActions() {
        val mine = claimOf(1, playerId = "me", runId = "m", acceptedAtMs = 1_000)
        val bobs = claimOf(2, playerId = "bob", runId = "b", acceptedAtMs = 2_000)
        val run = assertNotNull(buildOtherRun("b", state(listOf(mine, bobs)), owners, 3_000))
        assertEquals("Bob", run.runner.name)
        assertEquals(2, run.runner.colorIndex)
        assertEquals(2_000L, run.acceptedAtMs)
        assertEquals(SQUARE_M2, run.claimM2, 400.0)
        assertEquals(listOf(true), run.facts.takenFrom.map { it.first.isMe })
        assertTrue(run.facts.sharedWith.isEmpty())
        assertTrue(run.facts.disputes.isEmpty())
        assertNull(run.facts.askJoinSeq)
        assertNull(run.closed)
        assertTrue(!run.land.isEmpty)
        // No track yet: the facts show, the numbers wait
        assertEquals(OtherTrackUi.Loading, run.track)
        assertNull(run.stats)
    }

    @Test
    fun aRunClosedByHandCountsItsClosingAndTheLineFromTheTrack() {
        val own = claimOf(1, playerId = "bob", runId = "b", acceptedAtMs = 10_000)
        val closing = rectClaim(2, 300.0, 0.0, 500.0, 200.0, "bob", "b", 20_000, closing = true)
        val claims = state(listOf(own, closing))
        val loading = assertNotNull(buildOtherRun("b", claims, owners, 30_000))
        assertEquals(2 * SQUARE_M2, loading.claimM2, 800.0)
        assertEquals(SQUARE_M2, assertNotNull(loading.closed).addedM2, 400.0)
        // The line's length comes with the track
        assertNull(loading.closed?.lineM)
        val line = listOf(TrackPoint(50.1, 8.6, 0), TrackPoint(50.1, 8.6014, 0))
        val track = PlayerTrackUi("b", 2, squareLoop(), closeLine = line)
        val loaded =
            assertNotNull(buildOtherRun("b", claims, owners, 30_000, OtherTrackUi.Loaded(track, stats(track))))
        assertEquals(100.0, assertNotNull(loaded.closed?.lineM), 5.0)
        // Its track draws closed, in Bob's colour
        val trackRun = assertNotNull(otherTrackRunOf("b", claims.world, owners))
        assertTrue(trackRun.closed)
        assertEquals("bob", trackRun.playerId)
        assertEquals(2, trackRun.colorIndex)
    }

    @Test
    fun aDeletedRunHasNoDetail() {
        val bobs = claimOf(1, playerId = "bob", runId = "b").copy(retracted = true)
        assertNull(buildOtherRun("b", state(listOf(bobs)), owners, 3_000))
        assertNull(buildOtherRun("unknown", state(listOf(claimOf(2))), owners, 3_000))
        assertNull(otherTrackRunOf("b", state(listOf(bobs)).world, owners))
    }

    @Test
    fun aJointRunWithMeOffersTheDisputeAsMyOwnRunDoes() {
        // Bob's run came first; mine and Cleo's were matched with it later
        val bobs = claimOf(1, playerId = "bob", runId = "b", acceptedAtMs = 1_000)
        val mine =
            claimOf(
                2,
                playerId = "me",
                runId = "m",
                acceptedAtMs = 2_000,
            ).copy(jointWith = 1, jointKind = "course")
        val cleos =
            claimOf(3, playerId = "cleo", runId = "c", acceptedAtMs = 3_000).copy(jointWith = 1, jointKind = "course")
        val claims = state(listOf(bobs, mine, cleos))
        val bob = assertNotNull(buildOtherRun("b", claims, owners, 3_500))
        assertEquals(listOf("me", "cleo"), bob.facts.sharedWith.map { it.id })
        assertTrue(bob.facts.sharedM2 > 30_000, "${bob.facts.sharedM2}")
        // My own link, as on my run's detail: with all its partners
        assertEquals(listOf(2L), bob.facts.disputes.map { it.seq })
        assertEquals(
            listOf("bob", "cleo"),
            bob.facts.disputes
                .single()
                .partners
                .map { it.id },
        )
        assertTrue(
            bob.facts.disputes
                .single()
                .disputable,
        )
        // The same on Cleo's run; closed once the window is over
        assertEquals(listOf(2L), buildOtherRun("c", claims, owners, 3_500)?.facts?.disputes?.map { it.seq })
        val late = buildOtherRun("b", claims, owners, 2_001 + ApiLimits.DISPUTE_WINDOW_MS)
        assertEquals(listOf(false), late?.facts?.disputes?.map { it.disputable })
        // Mine left the group: no dispute any more, Cleo still shares it
        val left = state(listOf(bobs, mine, cleos), listOf(LinkEventDto(1, "void", 2, null, "me", 4_000)))
        val after = assertNotNull(buildOtherRun("b", left, owners, 5_000))
        assertEquals(listOf("cleo"), after.facts.sharedWith.map { it.id })
        assertTrue(after.facts.disputes.isEmpty())
    }

    @Test
    fun asTheFirstRunnerIDisputeOnlyThisRunnersLink() {
        val mine = claimOf(1, playerId = "me", runId = "m", acceptedAtMs = 1_000)
        val bobs =
            claimOf(
                2,
                playerId = "bob",
                runId = "b",
                acceptedAtMs = 2_000,
            ).copy(jointWith = 1, jointKind = "course")
        val cleos =
            claimOf(3, playerId = "cleo", runId = "c", acceptedAtMs = 3_000).copy(jointWith = 1, jointKind = "course")
        val claims = state(listOf(mine, bobs, cleos))
        val bob = assertNotNull(buildOtherRun("b", claims, owners, 3_500))
        assertEquals(listOf("me", "cleo"), bob.facts.sharedWith.map { it.id })
        assertEquals(listOf(2L), bob.facts.disputes.map { it.seq })
        assertEquals(
            listOf("bob"),
            bob.facts.disputes
                .single()
                .partners
                .map { it.id },
        )
        assertEquals(listOf(3L), buildOtherRun("c", claims, owners, 3_500)?.facts?.disputes?.map { it.seq })
    }

    @Test
    fun aJointRunWithoutMeOffersNoDispute() {
        val bobs = claimOf(1, playerId = "bob", runId = "b", acceptedAtMs = 1_000)
        val cleos =
            claimOf(2, playerId = "cleo", runId = "c", acceptedAtMs = 2_000).copy(jointWith = 1, jointKind = "course")
        val bob = assertNotNull(buildOtherRun("b", state(listOf(bobs, cleos)), owners, 3_000))
        assertEquals(listOf("cleo"), bob.facts.sharedWith.map { it.id })
        assertTrue(bob.facts.disputes.isEmpty())
    }

    @Test
    fun theNumbersComeFromTheTrackWithoutThePauses() {
        val points =
            listOf(
                TrackPoint(50.1, 8.6, 0),
                TrackPoint(50.1, 8.601, 60_000),
                // Resumed 5 minutes later, 1 km away: neither the jump nor the pause counts
                TrackPoint(50.11, 8.601, 360_000),
                TrackPoint(50.11, 8.602, 420_000),
            )
        val stats = trackStatsOf(points, listOf(2), 0, 420_000)
        assertEquals(pathLengthM(points.take(2)) + pathLengthM(points.drop(2)), stats.distanceM, 0.01)
        assertEquals(300_000L, stats.pausedMs)
        assertEquals(120_000L, stats.movingMs)
        assertEquals(0L, stats.startedAtMs)
        assertEquals(420_000L, stats.endedAtMs)
        assertNotNull(stats.paceMsPerKm)
        // Too short for a pace
        assertNull(trackStatsOf(points.take(1), emptyList(), 0, 1_000).paceMsPerKm)
    }

    @Test
    fun aLongStopInsideAPartIsPausedTime() {
        // About 7 m on after 57 minutes: a stop
        val stop =
            listOf(
                TrackPoint(50.1, 8.6, 0),
                TrackPoint(50.1, 8.602, 60_000),
                TrackPoint(50.1, 8.6021, 3_480_000),
                TrackPoint(50.1, 8.604, 3_540_000),
            )
        val stats = trackStatsOf(stop, emptyList(), 0, 3_540_000)
        assertEquals(3_420_000L, stats.pausedMs)
        assertEquals(120_000L, stats.movingMs)
        assertEquals(pathLengthM(stop), stats.distanceM, 0.01)
        assertEquals(paceMsPerKm(stats.distanceM, 120_000), stats.paceMsPerKm)
        // Marked as a pause it counts once
        assertEquals(3_420_000L, trackStatsOf(stop, listOf(2), 0, 3_540_000).pausedMs)
        // 70 m on, it was run without GPS
        val tunnel = stop.toMutableList().also { it[2] = TrackPoint(50.1, 8.603, 3_480_000) }
        assertEquals(0L, trackStatsOf(tunnel, emptyList(), 0, 3_540_000).pausedMs)
    }

    @Test
    fun anImportShowsItsOwnerTheNumbersTheOthersSee() {
        // A watch's run with two stops (auto-pause): three parts of a minute each, 5 and 2 minutes apart
        val now = 1_796_558_400_000L

        fun part(
            startMs: Long,
            lat: Double,
        ) = (0..6).map { TrackPoint(lat, 8.6 + it * 0.0005, startMs + it * 10_000L) }
        val parts = listOf(part(now - 600_000, 50.1), part(now - 240_000, 50.101), part(now - 60_000, 50.102))
        val run = assertIs<ImportOutcome.Ok>(Imports.buildRun("r", parts, Imports.SOURCE_GARMIN, now)).run
        assertEquals(listOf(7, 14), run.segmentStarts)
        // What another player gets: the uploaded track with its start and end
        val stats = trackStatsOf(run.points, run.segmentStarts, run.startedAtMs, run.endedAtMs)
        assertEquals(300_000L + 120_000L, stats.pausedMs)
        assertEquals(stats.pausedMs, run.pausedMs)
        assertEquals(stats.movingMs, run.movingMs)
        assertEquals(180_000L, run.movingMs)
        assertEquals(stats.distanceM, run.distanceM, 1e-9)
        assertEquals(stats.paceMsPerKm, paceMsPerKm(run.distanceM, run.movingMs))
    }

    @Test
    fun aTapOpensTheRunThatTookTheLandForItsHoldersNow() {
        val mine = claimOf(1, playerId = "me", runId = "m", acceptedAtMs = 1_000)
        val bobs = claimOf(2, playerId = "bob", runId = "b", acceptedAtMs = 2 * BRIEF_HOLDING_MS)
        val claims = state(listOf(mine, bobs))
        val myRun = RecordedRun("m", 0, 1_000, 1_000.0, squareLoop())
        assertEquals(RunTarget.Other("b"), runAt(claims, listOf(myRun)))
        // My land: my run on this phone, else as the server knows it
        val onlyMine = state(listOf(mine))
        assertEquals(RunTarget.Mine("m"), runAt(onlyMine, listOf(myRun)))
        assertEquals(RunTarget.Other("m"), runAt(onlyMine, emptyList()))
        // Nobody holds it
        assertNull(runAt(claims, emptyList(), lon = 9.0, lat = 51.0))
        // A claim this phone did not hear of yet has no detail to open
        assertNull(runAt(assertNotNull(claims.storyAt(IN_LON, IN_LAT)), onlyMine.world, emptyList(), "me"))
    }

    @Test
    fun myLandTheLogDoesNotHaveYetOpensMyRun() {
        val pending = RecordedRun("p", 5_000, 6_000, 1_000.0, squareLoop())
        val land = GeoCodec.fromCoords(claimOf(9, playerId = "me", runId = "p").coordinates)
        // My run not uploaded yet (or not synced yet) covers it: that run, so the detail of it stays
        assertEquals(RunTarget.Mine("p"), pendingRunAt(listOf(pending to land), IN_LON, IN_LAT))
        // Elsewhere it does not count
        assertNull(pendingRunAt(listOf(pending to land), 9.0, 51.0))
    }

    @Test
    fun theOpenJointRunsOwnLandOpensNothing() {
        // Bob ran first; my run, matched with his later, made his land ours: that holding comes from my claim
        val bobs = claimOf(1, playerId = "bob", runId = "b", acceptedAtMs = 1_000)
        val mine =
            claimOf(
                2,
                playerId = "me",
                runId = "m",
                acceptedAtMs = 2_000,
            ).copy(jointWith = 1, jointKind = "course")
        val claims = state(listOf(bobs, mine))
        assertEquals(RunTarget.Other("m"), runAt(claims, emptyList()))
        assertNull(runAt(claims, emptyList(), open = RunTarget.Other("b")))
        // Another run open: the joint run's
        assertEquals(RunTarget.Other("m"), runAt(claims, emptyList(), open = RunTarget.Other("x")))
    }

    @Test
    fun theLandStoryOpensEveryRun() {
        val bobs = claimOf(1, playerId = "bob", runId = "b")
        val claims = state(listOf(bobs))
        val told = assertNotNull(claims.storyAt(IN_LON, IN_LAT))
        val story = landStoryUi(told, claims.world, emptyList(), owners)
        assertEquals(RunTarget.Other("b"), story.run.target)
        assertNull(story.run.myRunId)
    }

    private fun stats(track: PlayerTrackUi): TrackStatsUi = trackStatsOf(track.points, track.segmentStarts, 0, 1_000)

    @Test
    fun aLoadedTrackGivesItsNumbers() {
        val bobs = claimOf(1, playerId = "bob", runId = "b")
        val track = PlayerTrackUi("b", 2, squareLoop(), startedAtMs = 5_000, endedAtMs = 900_000)
        val loaded = OtherTrackUi.Loaded(track, trackStatsOf(track.points, emptyList(), 5_000, 900_000))
        val run = assertNotNull(buildOtherRun("b", state(listOf(bobs)), owners, 3_000, loaded))
        assertIs<OtherTrackUi.Loaded>(run.track)
        assertEquals(track, run.trackUi)
        assertEquals(5_000L, run.stats?.startedAtMs)
        assertEquals(895_000L, run.stats?.movingMs)
    }
}
