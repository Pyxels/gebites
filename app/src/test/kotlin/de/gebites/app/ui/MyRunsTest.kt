package de.gebites.app.ui

import de.gebites.app.run.RunMeta
import de.gebites.app.run.claimOf
import de.gebites.app.run.openSquare
import de.gebites.app.run.rectClaim
import de.gebites.app.run.squareLoop
import de.gebites.app.run.squareResumedAway
import de.gebites.app.sync.ServerRuns
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.UploadFailure
import de.gebites.app.sync.pending
import de.gebites.app.world.ServerWorld
import de.gebites.app.world.servedWorld
import de.gebites.core.RecordedRun
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.MyRunDto
import de.gebites.core.api.MyUnclaimedRunDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.UploadResult
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.LoopClosing
import de.gebites.core.loop.LoopDetector
import de.gebites.core.score.Season
import de.gebites.core.story.ClaimState
import de.gebites.core.story.disputedPartners
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.World
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L

/** A run detail of nothing much (a run [runId] not uploaded yet), for tests of the screens around it. */
fun emptyRunDetail(runId: String = "r1"): RunDetailUi =
    buildRunDetail(
        RecordedRun(runId, 0, 1_000, 0.0, emptyList()),
        SyncData(),
        ServerWorld.UNKNOWN,
        Owners.EMPTY,
        nowMs = 0,
        deleting = false,
        loops = 0,
        land = Geo.EMPTY,
    )

class MyRunsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private val now = 1_796_558_400_000L

    private fun run(
        id: String,
        startedAtMs: Long,
        source: String? = null,
    ) = RecordedRun(id, startedAtMs, startedAtMs + 1_000, 1_500.0, squareLoop(), source = source)

    @Test
    fun garminRunsShowTheirSource() {
        val claims = ServerWorld.UNKNOWN
        val row = buildMyRuns(listOf(run("g", now - DAY, "garmin")), SyncData(), claims, now).single()
        assertEquals(RunSource.Garmin, row.source)
    }

    @Test
    fun newestFirstWithStatusLandAndDelete() {
        val claim = claimOf(7, runId = "up", acceptedAtMs = now - DAY)
        val world = World.replay(listOf(claim))
        val claims = ClaimState(listOf(claim), world.territory.snapshot(), world.effects, world.timeline, 1)
        val data =
            SyncData(
                results =
                    mapOf(
                        "up" to UploadResult("up", 1, claim, claimM2 = 1.0),
                        "old" to UploadResult("old", 0, acceptedAtMs = now - 8 * DAY),
                        "gone" to UploadResult("gone", 0, deleted = true),
                        "legacy" to UploadResult("legacy", 0),
                    ),
                rejected = mapOf("bad" to "stale_import"),
            )
        val runs =
            listOf(
                run("old", now - 9 * DAY),
                run("up", now - 2 * DAY, "gpx"),
                run("pending", now - DAY, "health_connect"),
                run("gone", now - 3 * DAY),
                run("bad", now - 4 * DAY),
                run("legacy", now - 5 * DAY),
            )
        val rows = buildMyRuns(runs, data, claims, now, deleting = setOf("pending")).associateBy { it.runId }
        assertEquals(
            listOf("pending", "up", "gone", "bad", "legacy", "old"),
            buildMyRuns(runs, data, claims, now).map { it.runId },
        )
        rows.getValue("up").let {
            assertEquals(RunStatus.Uploaded, it.status)
            assertEquals(RunSource.Gpx, it.source)
            // The replayed effect, not the upload's answer
            assertEquals(world.effects.getValue(7).claimM2, it.claimM2)
            assertEquals(true, it.deletable)
        }
        rows.getValue("pending").let {
            assertEquals(RunStatus.Pending, it.status)
            assertEquals(RunSource.HealthConnect, it.source)
            assertNull(it.claimM2)
            assertEquals(true, it.deletable)
            assertEquals(true, it.deleting)
        }
        // No loop: nothing claimed; 8 days after the upload: too late
        assertEquals(0.0, rows.getValue("old").claimM2)
        assertEquals(false, rows.getValue("old").deletable)
        assertEquals(RunStatus.Deleted, rows.getValue("gone").status)
        assertEquals(false, rows.getValue("gone").deletable)
        assertEquals(RunStatus.Rejected, rows.getValue("bad").status)
        assertEquals(true, rows.getValue("bad").deletable)
        assertEquals(RunSource.Recorded, rows.getValue("legacy").source)
        // An older server did not say when: the server decides
        assertEquals(true, rows.getValue("legacy").deletable)
    }

    @Test
    fun aFinalSeasonClosesTheWindow() {
        val nov = Season(2026, 11)
        val empty = ServerWorld.UNKNOWN
        val deletable = { acceptedAtMs: Long, nowMs: Long ->
            val data = SyncData(results = mapOf("r" to UploadResult("r", 0, acceptedAtMs = acceptedAtMs)))
            buildMyRuns(listOf(run("r", acceptedAtMs)), data, empty, nowMs).single().deletable
        }
        // Uploaded on November 30: still deletable in the first 48 hours of December, not once November is final
        val nov30 = nov.endMs - DAY / 2
        assertEquals(true, deletable(nov30, nov.endMs + DAY))
        assertEquals(true, deletable(nov30, nov.finalAtMs - 1))
        assertEquals(false, deletable(nov30, nov.finalAtMs))
        // A run of December keeps its 7 days
        assertEquals(true, deletable(nov.endMs + 1, nov.finalAtMs))
    }

    @Test
    fun aFinalSeasonOffersNoJoinAndNoDispute() {
        val nov = Season(2026, 11)
        val lateNov = nov.endMs - 2 * 60 * 60 * 1000L
        val solo = claimOf(7, playerId = "me", runId = "s", acceptedAtMs = lateNov)
        val soloData = SyncData(results = mapOf("s" to UploadResult("s", 1, solo)))
        val bob = claimOf(6, playerId = "bob", runId = "b", acceptedAtMs = lateNov - 60_000)
        val soloState = state(listOf(bob, solo))
        assertEquals(7L, runClaimFacts("s", soloData, owners, soloState, lateNov + 60_000, null).askJoinSeq)
        assertNull(runClaimFacts("s", soloData, owners, soloState, nov.finalAtMs, null).askJoinSeq)
        // Guard only (a join this late cannot happen with the 24 hour windows): the dispute ends with the season
        val root = claimOf(1, playerId = "bob", acceptedAtMs = lateNov - 60_000)
        val mine = claimOf(2, playerId = "me", runId = "j", acceptedAtMs = lateNov)
        val joinedAt = nov.finalAtMs - 60 * 60 * 1000L
        val joined = state(listOf(root, mine), listOf(LinkEventDto(1, "join", 2, 1, "bob", joinedAt)))
        val data = SyncData(results = mapOf("j" to UploadResult("j", 1, mine)))
        val open = runClaimFacts("j", data, owners, joined, nov.finalAtMs - 1, null)
        assertTrue(open.disputes.single().disputable)
        val final = runClaimFacts("j", data, owners, joined, nov.finalAtMs, null)
        assertFalse(final.disputes.single().disputable)
        assertTrue(final.disputes.single().seq == 2L)
        assertNull(final.askJoinSeq)
    }

    private val owners =
        Owners(listOf(PlayerDto("bob", "Bob", 2), PlayerDto("cleo", "Cleo", 1)), PlayerDto("me", "Ann", 0))

    /** The world after a sync, as "me" (or p1 where nobody is). */
    private fun state(
        claims: List<ClaimDto>,
        links: List<LinkEventDto> = emptyList(),
    ): ServerWorld = servedWorld(claims, links, meId = if (claims.any { it.playerId == "me" }) "me" else "p1")

    private fun detail(
        run: RecordedRun,
        data: SyncData,
        claims: ServerWorld,
        nowMs: Long = now,
        loops: Int = 1,
    ) = buildRunDetail(
        run,
        data,
        claims,
        owners,
        nowMs,
        deleting = false,
        loops = loops,
        land = runLand(run, data, claims) { LoopDetector.claimGeometry(LoopDetector.detect(run.points)) },
    )

    @Test
    fun aPendingRunShowsItsPreviewLand() {
        val run = run("p", now - DAY, "health_connect")
        val d = detail(run, SyncData(), state(emptyList()))
        assertEquals(RunStatus.Pending, d.status)
        assertEquals(RunSource.HealthConnect, d.source)
        assertTrue(d.landIsPreview)
        assertFalse(d.land.isEmpty)
        assertEquals(Areas.m2(d.land), d.claimM2)
        assertTrue(d.deletable)
        assertNull(d.heldNowM2)
        assertNull(d.facts.seq)
        assertEquals(run.points, d.track)
        assertEquals(run.startedAtMs, d.startedAtMs)
        assertEquals(run.endedAtMs, d.endedAtMs)
    }

    @Test
    fun anUploadedRunShowsTheReplayedClaim() {
        val claim = claimOf(7, playerId = "me", runId = "up", acceptedAtMs = now - DAY)
        val claims = state(listOf(claim))
        val run = run("up", now - 2 * DAY, "gpx")
        val data = SyncData(results = mapOf("up" to UploadResult("up", 1, claim, claimM2 = 1.0)))
        val d = detail(run, data, claims, loops = 1)
        assertEquals(RunStatus.Uploaded, d.status)
        assertEquals(RunSource.Gpx, d.source)
        assertFalse(d.landIsPreview)
        assertEquals(GeoCodec.fromCoords(claim.coordinates), d.land)
        // The replayed effect, not the upload's answer
        val m2 = claims.effects.getValue(7).claimM2
        assertEquals(m2, d.claimM2)
        assertEquals(7L, d.facts.seq)
        // All of it is still mine
        assertEquals(m2, d.heldNowM2!!, 1.0)
        assertTrue(d.deletable)
        // Nobody to ask whether we ran together
        assertNull(d.facts.askJoinSeq)
        // Bob ran a loop over it later: less of it is still mine, and he can be asked
        val bob = claimOf(8, squareLoop(lat0 = 50.1005), playerId = "bob", acceptedAtMs = now)
        val taken = detail(run, data, state(listOf(claim, bob)), loops = 1)
        assertTrue(taken.heldNowM2!! < m2 - 1.0)
        assertEquals(7L, taken.facts.askJoinSeq)
        assertEquals(m2, taken.claimM2)
        // Too late to delete 8 days after the upload
        assertFalse(detail(run, data, claims, nowMs = now + 7 * DAY).deletable)
    }

    @Test
    fun aRunWhoseUploadFailedSaysSoWhileItWaits() {
        val data = SyncData(uploadFailures = mapOf("failed" to UploadFailure(2, now, 502)))
        val runs = listOf(run("failed", now - DAY), run("new", now - DAY))
        val rows = buildMyRuns(runs, data, state(emptyList()), now).associateBy { it.runId }
        assertEquals(RunStatus.Pending, rows.getValue("failed").status)
        assertEquals(502, rows.getValue("failed").uploadFailedStatus)
        assertNull(rows.getValue("new").uploadFailedStatus)
        assertEquals(502, detail(runs[0], data, state(emptyList())).uploadFailedStatus)
        assertNull(detail(runs[1], data, state(emptyList())).uploadFailedStatus)
    }

    @Test
    fun refusedAndDeletedRunsShowNoLand() {
        val rejected =
            detail(run("bad", now - DAY), SyncData(rejected = mapOf("bad" to "stale_import")), state(emptyList()))
        assertEquals(RunStatus.Rejected, rejected.status)
        assertEquals("stale_import", rejected.rejectedCode)
        assertTrue(rejected.land.isEmpty)
        assertNull(rejected.claimM2)
        assertTrue(rejected.deletable)
        assertEquals(RunSource.Recorded, rejected.source)

        val claim = claimOf(3, playerId = "me", runId = "gone", acceptedAtMs = now - DAY)
        val claims = state(listOf(claim), listOf(LinkEventDto(1, "retract", 3, null, "me", now)))
        val data = SyncData(results = mapOf("gone" to UploadResult("gone", 1, claim, deleted = true)))
        val deleted = detail(run("gone", now - DAY), data, claims)
        assertEquals(RunStatus.Deleted, deleted.status)
        assertTrue(deleted.land.isEmpty)
        assertNull(deleted.claimM2)
        assertNull(deleted.heldNowM2)
        assertFalse(deleted.deletable)
        // Deleted from another phone: the result does not say so yet, but the claim is retracted
        val elsewhere = SyncData(results = mapOf("gone" to UploadResult("gone", 1, claim)))
        assertTrue(detail(run("gone", now - DAY), elsewhere, claims).land.isEmpty)
    }

    @Test
    fun aRetractedClaimShowsTheRunAsDeleted() {
        // A joint run that took land from Bob, deleted on another phone: the result here does not say so yet
        val bobs = claimOf(1, squareLoop(lat0 = 50.1005), playerId = "bob", acceptedAtMs = now - 2 * DAY)
        val mine =
            claimOf(2, playerId = "me", runId = "j", acceptedAtMs = now - DAY).copy(jointWith = 1, jointKind = "course")
        val retract = LinkEventDto(1, "retract", 2, null, "me", now - 1)
        val claims = state(listOf(bobs, mine), listOf(retract))
        val data =
            SyncData(
                results =
                    mapOf("j" to UploadResult("j", 1, mine, claimM2 = 900.0, sharedWith = listOf("bob"))),
            )
        val d = detail(run("j", now - DAY), data, claims)
        assertEquals(RunStatus.Deleted, d.status)
        assertNull(d.claimM2)
        assertTrue(d.land.isEmpty)
        assertNull(d.heldNowM2)
        assertFalse(d.deletable)
        assertEquals(2L, d.facts.seq)
        assertEquals(0.0, d.facts.claimM2)
        assertTrue(d.facts.takenFrom.isEmpty())
        assertTrue(d.facts.sharedWith.isEmpty())
        assertTrue(d.facts.disputes.isEmpty())
        assertNull(d.facts.disputedKeeper)
        assertNull(d.facts.askJoinSeq)
        // My runs reads it the same way
        val row = buildMyRuns(listOf(run("j", now - DAY)), data, claims, now).single()
        assertEquals(RunStatus.Deleted, row.status)
        assertNull(row.claimM2)
        assertFalse(row.deletable)
        // Before the retraction it was shared with Bob
        val live = detail(run("j", now - DAY), data, state(listOf(bobs, mine)))
        assertEquals(RunStatus.Uploaded, live.status)
        assertEquals(listOf("bob"), live.facts.sharedWith.map { it.id })
        // My runs says so in the row ("with Bob"); once retracted, with nobody
        val owners = Owners(listOf(PlayerDto("bob", "Bob", 1)), PlayerDto("me", "Me", 0))
        val liveRow = buildMyRuns(listOf(run("j", now - DAY)), data, state(listOf(bobs, mine)), now, owners = owners)
        assertEquals(listOf("Bob"), liveRow.single().sharedWith.map { it.name })
        val goneRow = buildMyRuns(listOf(run("j", now - DAY)), data, claims, now, owners = owners).single()
        assertTrue(goneRow.sharedWith.isEmpty())
    }

    @Test
    fun aRowSaysWhomItsLandIsFrom() {
        val owners = Owners(listOf(PlayerDto("bob", "Bob", 1)), PlayerDto("me", "Me", 0))
        val bobs = claimOf(1, playerId = "bob", acceptedAtMs = now - 2 * DAY)
        val mine = claimOf(2, playerId = "me", runId = "j", acceptedAtMs = now - DAY)
        val data = SyncData(results = mapOf("j" to UploadResult("j", 1, mine, claimM2 = 900.0)))
        val runs = listOf(run("j", now - DAY))
        val took = buildMyRuns(runs, data, state(listOf(bobs, mine)), now, owners = owners).single()
        assertEquals(listOf("Bob"), took.takenFrom.map { it.name })
        val free = buildMyRuns(runs, data, state(listOf(mine)), now, owners = owners).single()
        assertTrue(free.takenFrom.isEmpty())
        // Not in the log yet: the server's answer
        val answer = UploadResult("j", 1, mine, claimM2 = 900.0, takenFrom = mapOf("bob" to 300.0))
        val fresh =
            buildMyRuns(runs, SyncData(results = mapOf("j" to answer)), state(emptyList()), now, owners = owners)
        assertEquals(listOf("Bob"), fresh.single().takenFrom.map { it.name })
    }

    @Test
    fun theSyncedLandIsMadeOnlyWhenNeeded() {
        val claim = claimOf(7, playerId = "me", runId = "up", acceptedAtMs = now - DAY)
        val claims = state(listOf(claim))
        val data = SyncData(results = mapOf("up" to UploadResult("up", 1, claim)))
        var made = 0
        val synced = { _: ClaimDto ->
            made++
            Geo.EMPTY
        }
        val land = runLand(run("up", now - DAY), data, claims, synced) { error("not pending") }
        assertTrue(land.isEmpty)
        assertEquals(1, made)
        val retracted = state(listOf(claim), listOf(LinkEventDto(1, "retract", 7, null, "me", now)))
        runLand(run("up", now - DAY), data, retracted, synced) { error("not pending") }
        assertEquals(1, made)
    }

    @Test
    fun pace() {
        val run = RecordedRun("r", 0, 1_000_000, 2_000.0, squareLoop(), pausedMs = 100_000)
        val d = detail(run, SyncData(), state(emptyList()))
        // 900 s moving for 2 km
        assertEquals(450_000L, d.paceMsPerKm)
        assertEquals(900_000L, d.movingMs)
        assertEquals(100_000L, d.pausedMs)
        assertNull(detail(run.copy(distanceM = 99.0), SyncData(), state(emptyList())).paceMsPerKm)
    }

    @Test
    fun aJointRunIsSharedUntilDisputed() {
        val root = claimOf(1, playerId = "bob", acceptedAtMs = 1_000)
        val mine =
            claimOf(
                2,
                playerId = "me",
                runId = "j",
                acceptedAtMs = 2_000,
            ).copy(jointWith = 1, jointKind = "course")
        val data = SyncData(results = mapOf("j" to UploadResult("j", 1, mine)))
        val shared = runClaimFacts("j", data, owners, state(listOf(root, mine)), 3_000, preview = null)
        assertEquals(listOf("bob"), shared.sharedWith.map { it.id })
        assertTrue(shared.sharedM2 > 0)
        assertEquals(listOf(2L), shared.disputes.map { it.seq })
        assertTrue(shared.disputes.single().disputable)
        assertEquals(
            true,
            shared.disputes
                .single()
                .keeper
                ?.isMe,
        )
        assertNull(shared.disputedKeeper)
        assertNull(shared.askJoinSeq)
        val late =
            runClaimFacts("j", data, owners, state(listOf(root, mine)), 2_001 + ApiLimits.DISPUTE_WINDOW_MS, null)
        assertFalse(late.disputes.single().disputable)

        val voided = state(listOf(root, mine), listOf(LinkEventDto(1, "void", 2, null, "me", 4_000)))
        val alone = runClaimFacts("j", data, owners, voided, 5_000, preview = null)
        assertEquals(true, alone.disputedKeeper?.isMe)
        assertTrue(alone.sharedWith.isEmpty())
        assertTrue(alone.disputes.isEmpty())
        // Not offered: Bob, whom I said it to, is the only one to ask
        assertNull(alone.askJoinSeq)
        // The detail reads the same facts
        assertEquals(alone, buildRunDetail(run("j", 0), data, voided, owners, 5_000, false, 1, Geo.EMPTY).facts)
    }

    @Test
    fun claimFactsFallBackToTheServerThenThePreview() {
        val preview = ClaimEffect(9, "me", 500.0, 300.0, mapOf("bob" to 100.0))
        val pending = runClaimFacts("r", SyncData(), owners, state(emptyList()), now, preview)
        assertEquals(500.0, pending.claimM2)
        assertEquals(300.0, pending.gainedM2)
        assertEquals(listOf(owners.resolve("bob") to 100.0), pending.takenFrom)
        assertNull(pending.seq)
        assertNull(pending.askJoinSeq)

        // Taken by the server, its claim not in the synced log yet: the server's numbers
        val claim = claimOf(4, playerId = "me", runId = "r")
        val result =
            UploadResult(
                "r",
                1,
                claim,
                claimM2 = 800.0,
                gainedM2 = 700.0,
                jointWith = 1,
                sharedWith = listOf("bob"),
                sharedM2 = 50.0,
            )
        val requests =
            listOf(
                JoinRequestDto("a", "me", 4, "bob", 1, 0, now - 1, JoinStatus.OPEN),
                JoinRequestDto("b", "me", 4, "bob", 1, 0, now + DAY, JoinStatus.OPEN),
                JoinRequestDto("c", "me", 4, "bob", 1, 0, now + DAY, JoinStatus.ACCEPTED),
                JoinRequestDto("d", "bob", 1, "me", 4, 0, now + DAY, JoinStatus.OPEN),
            )
        val synced =
            runClaimFacts(
                "r",
                SyncData(results = mapOf("r" to result), joinRequests = requests),
                owners,
                state(emptyList()),
                now,
                preview,
            )
        assertEquals(800.0, synced.claimM2)
        assertEquals(700.0, synced.gainedM2)
        assertEquals(listOf("bob"), synced.sharedWith.map { it.id })
        assertEquals(50.0, synced.sharedM2)
        assertEquals(listOf(4L), synced.disputes.map { it.seq })
        assertFalse(synced.disputes.single().disputable)
        assertNull(synced.askJoinSeq)
        assertEquals(listOf(JoinStatus.EXPIRED, JoinStatus.OPEN), synced.outgoingJoins.map { it.status })
    }

    @Test
    fun theFirstRunOfAGroupIsSharedAndDisputedPerPartner() {
        // My run 1 came first; Bob's 2 and Cleo's 3 were matched with it later
        val mine = claimOf(1, playerId = "me", runId = "first", acceptedAtMs = 1_000)
        val bobs = claimOf(2, playerId = "bob", acceptedAtMs = 2_000).copy(jointWith = 1, jointKind = "course")
        val cleos = claimOf(3, playerId = "cleo", acceptedAtMs = 3_000).copy(jointWith = 1, jointKind = "course")
        val data = SyncData(results = mapOf("first" to UploadResult("first", 1, mine)))
        val claims = listOf(mine, bobs, cleos)
        val group = runClaimFacts("first", data, owners, state(claims), 3_500, preview = null)
        assertEquals(listOf("bob", "cleo"), group.sharedWith.map { it.id })
        assertTrue(group.sharedM2 > 30_000, "${group.sharedM2}")
        // One dispute per partner, each voiding the partner's link. Cleo's run is the latest: without her link she
        // keeps all of the overlap. Without Bob's, the part Cleo ran too stays with her and me: nobody is named
        assertEquals(listOf(2L, 3L), group.disputes.map { it.seq })
        assertEquals(listOf(listOf("bob"), listOf("cleo")), group.disputes.map { d -> d.partners.map { it.id } })
        assertEquals(listOf(null, "cleo"), group.disputes.map { it.keeper?.id })
        assertTrue(group.disputes.all { it.disputable })
        // Already shared: not offered for another group
        assertNull(group.askJoinSeq)
        // Each window runs from that partner's link
        val later = runClaimFacts("first", data, owners, state(claims), 2_001 + ApiLimits.DISPUTE_WINDOW_MS, null)
        assertEquals(listOf(false, true), later.disputes.map { it.disputable })

        // Not with Bob: Cleo still shares it
        val notBob = listOf(LinkEventDto(1, "void", 2, null, "me", 4_000))
        val withCleo = runClaimFacts("first", data, owners, state(claims, notBob), 5_000, null)
        assertEquals(listOf("cleo"), withCleo.sharedWith.map { it.id })
        assertEquals(listOf(3L), withCleo.disputes.map { it.seq })
        assertNull(withCleo.disputedKeeper)
        // Bob's run is alone now, but the overlap went to him and to Cleo and me: nobody is named
        val bobOwners =
            Owners(listOf(PlayerDto("me", "Ann", 0), PlayerDto("cleo", "Cleo", 1)), PlayerDto("bob", "Bob", 2))
        val bobData = SyncData(results = mapOf("r2" to UploadResult("r2", 1, bobs)))
        val bobAlone = runClaimFacts("r2", bobData, bobOwners, state(claims, notBob), 5_000, null)
        assertTrue(bobAlone.sharedWith.isEmpty())
        assertNull(bobAlone.disputedKeeper)
        // Nor with Cleo: run alone, the overlap went two ways
        val neither = notBob + LinkEventDto(2, "void", 3, null, "me", 4_500)
        val alone = runClaimFacts("first", data, owners, state(claims, neither), 5_000, null)
        assertTrue(alone.sharedWith.isEmpty())
        assertTrue(alone.disputes.isEmpty())
        assertNull(alone.disputedKeeper)
        // Not offered: I said it to both, nobody else to ask
        assertNull(alone.askJoinSeq)
        // The detail reads the same facts
        assertEquals(
            alone,
            buildRunDetail(run("first", 0), data, state(claims, neither), owners, 5_000, false, 1, Geo.EMPTY).facts,
        )
    }

    @Test
    fun bothRunnersCanDisputeAManualJoin() {
        // Solo runs, joined by consent long after the later one was synced
        val mine = claimOf(1, playerId = "me", runId = "a", acceptedAtMs = 1_000)
        val bobs = claimOf(2, playerId = "bob", runId = "b", acceptedAtMs = 2_000)
        val joinedAt = 2_000 + DAY / 2
        val claims = state(listOf(mine, bobs), listOf(LinkEventDto(1, "join", 2, 1, "bob", joinedAt)))
        val atEnd = joinedAt + ApiLimits.DISPUTE_WINDOW_MS

        val ann =
            runClaimFacts(
                "a",
                SyncData(results = mapOf("a" to UploadResult("a", 1, mine))),
                owners,
                claims,
                atEnd,
                null,
            )
        assertEquals(listOf("bob"), ann.sharedWith.map { it.id })
        assertEquals(2L, ann.disputes.single().seq)
        assertEquals(
            "bob",
            ann.disputes
                .single()
                .keeper
                ?.id,
        )
        assertTrue(ann.disputes.single().disputable)
        assertNull(ann.askJoinSeq)

        val bobOwners = Owners(listOf(PlayerDto("me", "Ann", 0)), PlayerDto("bob", "Bob", 2))
        val bobData = SyncData(results = mapOf("b" to UploadResult("b", 1, bobs)))
        val bob = runClaimFacts("b", bobData, bobOwners, claims, atEnd, null)
        assertEquals(listOf("me"), bob.sharedWith.map { it.id })
        assertEquals(2L, bob.disputes.single().seq)
        assertEquals(
            true,
            bob.disputes
                .single()
                .keeper
                ?.isMe,
        )
        assertTrue(bob.disputes.single().disputable)
        assertNull(bob.askJoinSeq)

        assertFalse(runClaimFacts("b", bobData, bobOwners, claims, atEnd + 1, null).disputes.single().disputable)
    }

    @Test
    fun theDisputerIsNotOfferedTheDisputedPartner() {
        val mine = claimOf(1, playerId = "me", acceptedAtMs = 1_000)
        val bobs = claimOf(2, playerId = "bob", acceptedAtMs = 2_000).copy(jointWith = 1, jointKind = "course")
        val cleos = claimOf(3, playerId = "cleo", acceptedAtMs = 3_000).copy(jointWith = 1, jointKind = "course")
        // I sent Bob out of the group of my run; he may still ask me
        val iVoided = state(listOf(mine, bobs, cleos), listOf(LinkEventDto(1, "void", 2, null, "me", 4_000)))
        assertEquals(setOf("bob"), disputedPartners(iVoided, 1, "me"))
        assertTrue(disputedPartners(iVoided, 2, "bob").isEmpty())
        // Bob left the group himself: Ann and Cleo are not offered to him; they may still ask him
        val heLeft = state(listOf(mine, bobs, cleos), listOf(LinkEventDto(1, "void", 2, null, "bob", 4_000)))
        assertEquals(setOf("me", "cleo"), disputedPartners(heLeft, 2, "bob"))
        assertTrue(disputedPartners(heLeft, 1, "me").isEmpty())
        assertTrue(disputedPartners(heLeft, 3, "cleo").isEmpty())
    }

    @Test
    fun theHomeMapDrawsUploadedRunsAndFramesNoDeletedOne() {
        val up = claimOf(1, playerId = "me", runId = "up", acceptedAtMs = now - DAY)
        val gone = claimOf(2, playerId = "me", runId = "gone", acceptedAtMs = now - DAY)
        val claims = state(listOf(up, gone), listOf(LinkEventDto(1, "retract", 2, null, "me", now)))
        val data =
            SyncData(
                results =
                    mapOf(
                        "up" to UploadResult("up", 1, up),
                        "gone" to UploadResult("gone", 1, gone),
                        "deleted" to UploadResult("deleted", 0, deleted = true),
                    ),
                rejected = mapOf("bad" to "bad_run"),
            )
        val runs = listOf("up", "pending", "bad", "deleted", "gone").mapIndexed { i, id -> run(id, now - 5 * DAY + i) }
        assertEquals(listOf("up"), mapRuns(runs, data, claims).map { it.id })
        // A run refused during a sync stays framed; deleted ones never are
        assertEquals("bad", cameraRun(runs, data, claims)?.id)
        assertEquals("pending", cameraRun(runs - runs[2], data, claims)?.id)
        assertEquals("up", cameraRun(runs.take(1), data, claims)?.id)
        assertNull(cameraRun(runs.drop(3), data, claims))
    }

    @Test
    fun theListsSayTheSameFromTheMetasAsFromTheRunsWithTheirPoints() {
        val up = claimOf(1, playerId = "me", runId = "up", acceptedAtMs = now - DAY)
        val gone = claimOf(2, playerId = "me", runId = "gone", acceptedAtMs = now - DAY)
        val claims = state(listOf(up, gone), listOf(LinkEventDto(1, "retract", 2, null, "me", now)))
        val data =
            SyncData(
                results =
                    mapOf(
                        "up" to UploadResult("up", 1, up),
                        "gone" to UploadResult("gone", 1, gone),
                        "deleted" to UploadResult("deleted", 0, deleted = true),
                    ),
                rejected = mapOf("bad" to "bad_run"),
                uploadFailures = mapOf("pending" to UploadFailure(1, now, 500)),
            )
        val runs =
            listOf("up", "pending", "bad", "deleted", "gone").mapIndexed { i, id ->
                run(id, now - 5 * DAY + i, source = if (i % 2 == 0) "garmin" else null)
            }
        val metas = runs.map(RunMeta::of)
        assertEquals(buildMyRuns(runs, data, claims, now), buildMyRuns(metas, data, claims, now))
        assertEquals(5, buildMyRuns(metas, data, claims, now).size)
        // What comes back is the meta itself: the map draws its line, the camera frames its box
        assertEquals(listOf(metas[0]), mapRuns(metas, data, claims))
        assertEquals(metas[2], cameraRun(metas, data, claims))
        assertEquals(listOf(metas[1]), data.pending(metas))
        assertEquals(data.pending(runs).map { it.id }, data.pending(metas).map { it.id })
    }

    @Test
    fun aRunDetailFromTheMetaAndTheRouteIsTheOneOfTheFullRunAndWithoutTheRouteOnlyTheTrackIsMissing() {
        val (resumed, start) = squareResumedAway()
        val run =
            RecordedRun("r", now - DAY, now - DAY + 900_000, 1_500.0, resumed, 2, segmentStarts = listOf(start))
                .copy(pausedMs = 60_000, imported = true, source = "gpx")
        val claims = ServerWorld.UNKNOWN
        val land = LoopDetector.claimGeometry(LoopDetector.detect(run.points, run.segmentStarts))
        for (data in listOf(SyncData(), SyncData(results = mapOf("r" to UploadResult("r", 1, claimM2 = 9.0))))) {
            val full = buildRunDetail(run, data, claims, owners, now, deleting = false, loops = 1, land = land)
            assertEquals(run.points, full.track)
            assertFalse(full.routeMissing)
            val meta = RunMeta.of(run)
            val read =
                buildRunDetail(meta, data, claims, owners, now, deleting = false, loops = 1, land = land, route = run)
            assertEquals(full, read)
            // The file could not be read: the same facts, no track, and the detail says so
            val bare = buildRunDetail(meta, data, claims, owners, now, deleting = false, loops = 1, land = land)
            assertEquals(full.copy(track = emptyList(), segmentStarts = emptyList(), routeMissing = true), bare)
            assertEquals(run.movingMs, bare.movingMs)
            assertEquals(60_000L, bare.pausedMs)
            assertEquals(RunSource.Gpx, bare.source)
        }
    }

    @Test
    fun anOldRunsDetailTakesItsTimesFromTheServersTrack() =
        runBlocking {
            // 1.5 km in 15 minutes, 10 of them standing at its middle; the server has the track
            val points = squareLoop().let { all -> all.take(50) + all.drop(50).map { it.copy(tMs = it.tMs + 600_000) } }
            val track = RunTrackDto("r", "me", 0, 900_000, points)
            val tracks = PlayerTracks({ "me" }, { null }, { track }, { emptyList() })

            suspend fun shown(imported: Boolean): Pair<RunDetailUi, RunDetailUi> {
                // The points went before stops counted: the meta says 5 s
                val run = RecordedRun("r", 0, 900_000, 1_500.0, points, 2, imported = imported, pausedMs = 5_000)
                val meta = RunMeta.of(run)

                fun detail(route: RecordedRun?) =
                    buildRunDetail(
                        meta,
                        SyncData(),
                        ServerWorld.UNKNOWN,
                        owners,
                        now,
                        deleting = false,
                        loops = 1,
                        land = Geo.EMPTY,
                        route = route,
                    )
                return detail(tracks.serverRoute(meta)) to detail(null)
            }
            for (imported in listOf(true, false)) {
                val (online, offline) = shown(imported)
                assertEquals(601_000L, online.pausedMs)
                assertEquals(299_000L, online.movingMs)
                assertEquals(paceMsPerKm(1_500.0, 299_000), online.paceMsPerKm)
                assertEquals(1_500.0, online.distanceM)
                // As everybody else sees it
                assertEquals(trackStatsOf(points, emptyList(), 0, 900_000).pausedMs, online.pausedMs)
                // Offline there is only the meta
                assertTrue(offline.routeMissing)
                assertEquals(5_000L, offline.pausedMs)
            }
        }

    @Test
    fun aRetractedSeqCountsOnlyForTheRunsOwnClaim() {
        // My result says seq 1, but the log's seq 1 is Bob's claim of another run, deleted by him
        val bobs = claimOf(1, playerId = "bob", runId = "bobs", acceptedAtMs = now - DAY)
        val claims = state(listOf(bobs), listOf(LinkEventDto(1, "retract", 1, null, "bob", now)))
        val mineThen = claimOf(1, playerId = "me", runId = "x", acceptedAtMs = now - DAY)
        val data = SyncData(results = mapOf("x" to UploadResult("x", 1, mineThen)))
        assertEquals(RunStatus.Uploaded, buildMyRuns(listOf(run("x", now - DAY)), data, claims, now).single().status)
    }

    @Test
    fun onlyThePartnersOfTheTimeAreNotOffered() {
        val mine = claimOf(1, playerId = "me", acceptedAtMs = 1_000)
        val bobs = claimOf(2, playerId = "bob", acceptedAtMs = 2_000).copy(jointWith = 1, jointKind = "course")
        // Bob left my group at 4_000; Dan's run joined it at 5_000
        val dans = claimOf(3, playerId = "dan", acceptedAtMs = 5_000).copy(jointWith = 1, jointKind = "course")
        val claims = state(listOf(mine, bobs, dans), listOf(LinkEventDto(1, "void", 2, null, "bob", 4_000)))
        assertEquals(setOf("me"), disputedPartners(claims, 2, "bob"))
    }
    // Closing a loop by hand (rule 21)

    private val ann = PlayerDto("p1", "Ann", 0)
    private val annAndBob = Owners(listOf(ann, PlayerDto("p2", "Bob", 1)), ann)

    /** Bob's 8 ha, of which my run "mine" took the west half and its closing claim the east half. */
    private fun closedRun(closingPlayer: String = "p1"): Triple<List<ClaimDto>, SyncData, RecordedRun> {
        val bob = rectClaim(1, 0.0, 0.0, 400.0, 200.0, playerId = "p2", acceptedAtMs = now - 3 * DAY)
        val own = rectClaim(2, 0.0, 0.0, 200.0, 200.0, runId = "mine", acceptedAtMs = now - 2 * DAY)
        val closing =
            rectClaim(3, 200.0, 0.0, 400.0, 200.0, closingPlayer, "mine", now - DAY, closing = true)
        val data = SyncData(results = mapOf("mine" to UploadResult("mine", 1, own, claimM2 = 1.0)))
        return Triple(listOf(bob, own, closing), data, run("mine", now - 2 * DAY))
    }

    @Test
    fun aClosedRunCountsItsClosingClaim() {
        val (claimList, data, run) = closedRun()
        val claims = state(claimList)
        val own = claims.effects.getValue(2)
        val closing = claims.effects.getValue(3)
        val row = buildMyRuns(listOf(run), data, claims, now, owners = annAndBob).single()
        assertTrue(row.closedByHand)
        assertEquals(own.claimM2 + closing.claimM2, row.claimM2!!, 1e-6)
        assertEquals(80_000.0, row.claimM2!!, 1_000.0)
        val facts = runClaimFacts("mine", data, annAndBob, claims, now, preview = null)
        assertEquals(2L, facts.seq)
        assertEquals(3L, facts.closing?.seq)
        assertEquals(closing.claimM2, facts.closing!!.claimM2)
        assertEquals(own.claimM2 + closing.claimM2, facts.claimM2, 1e-6)
        assertEquals(own.gainedM2 + closing.gainedM2, facts.gainedM2, 1e-6)
        // Both took from Bob: one row with both
        val (bob, takenM2) = facts.takenFrom.single()
        assertEquals("Bob", bob.name)
        assertEquals(own.takenFrom.getValue("p2") + closing.takenFrom.getValue("p2"), takenM2, 1e-6)
        assertEquals(0.0, facts.alreadyOwnedM2, 1.0)
        // The land shown is both claims', as soon as the server answered the closing
        val answer = CloseRunResult("mine", claimList[2], 1, 91.0, 40_000.0, 40_000.0, acceptedAtMs = now - DAY)
        val land = runLand(run, data.copy(closes = mapOf("mine" to answer)), claims, meId = "p1") { Geo.EMPTY }
        assertEquals(80_000.0, Areas.m2(land), 1_000.0)
    }

    @Test
    fun anotherPlayersClosingClaimOfTheSameRunIdIsNotMine() {
        val (claimList, data, run) = closedRun(closingPlayer = "p2")
        val claims = state(claimList)
        val row = buildMyRuns(listOf(run), data, claims, now, owners = annAndBob).single()
        assertFalse(row.closedByHand)
        assertEquals(claims.effects.getValue(2).claimM2, row.claimM2!!, 1e-6)
        assertNull(runClaimFacts("mine", data, annAndBob, claims, now, preview = null).closing)
    }

    @Test
    fun theServersAnswerCountsUntilTheLogHasTheClosingClaim() {
        val (claimList, synced, run) = closedRun()
        val claims = state(claimList.take(2))
        val answer =
            CloseRunResult("mine", claimList[2], 1, 91.0, 40_000.0, 30_000.0, mapOf("p2" to 30_000.0), now - DAY)
        val data = synced.copy(closes = mapOf("mine" to answer))
        val own = claims.effects.getValue(2)
        val row = buildMyRuns(listOf(run), data, claims, now, owners = annAndBob).single()
        assertTrue(row.closedByHand)
        assertEquals(own.claimM2 + 40_000.0, row.claimM2!!, 1e-6)
        val facts = runClaimFacts("mine", data, annAndBob, claims, now, preview = null)
        assertEquals(ClosingFactsUi(3, 40_000.0, 30_000.0, mapOf("p2" to 30_000.0)), facts.closing)
        assertEquals(own.takenFrom.getValue("p2") + 30_000.0, facts.takenFrom.single().second, 1e-6)
        // The detail says how long the line back was, from the answer
        val detail = buildRunDetail(run, data, claims, annAndBob, now, deleting = false, loops = 1, land = Geo.EMPTY)
        assertEquals(ClosedByHandUi(91.0, 40_000.0), detail.closed)
        assertEquals(2, detail.loops)
        assertNull(detail.close)
    }

    @Test
    fun aRetractedClosingClaimMeansTheRunIsDeleted() {
        val (claimList, synced, run) = closedRun()
        // Deleted on another phone: both claims retracted
        val retracts = listOf(2L, 3L).map { LinkEventDto(it - 1, "retract", it, null, "p1", now) }
        val claims = state(claimList, retracts)
        val row = buildMyRuns(listOf(run), synced, claims, now, owners = annAndBob).single()
        assertEquals(RunStatus.Deleted, row.status)
        assertFalse(row.closedByHand)
        assertNull(runClaimFacts("mine", synced, annAndBob, claims, now, preview = null).closing)
        // A run whose only claim was the closing claim: the answer names the player
        val closing = claimList[2]
        val onlyClosing =
            SyncData(
                results = mapOf("mine" to UploadResult("mine", 0, acceptedAtMs = now - 2 * DAY)),
                closes = mapOf("mine" to CloseRunResult("mine", closing, 1, 91.0, 1.0, 1.0, acceptedAtMs = now)),
            )
        val retracted = state(claimList, listOf(LinkEventDto(1, "retract", 3, null, "p1", now)))
        assertEquals(RunStatus.Deleted, buildMyRuns(listOf(run), onlyClosing, retracted, now).single().status)
        assertNull(closingClaim("mine", onlyClosing, retracted, null))
    }

    @Test
    fun aRetractedClosingClaimAloneMeansTheRunIsDeleted() {
        val (claimList, synced, run) = closedRun()
        // Only the closing claim's retract arrived so far: deleting retracts both, so the run is gone
        val claims = state(claimList, listOf(LinkEventDto(1, "retract", 3, null, "p1", now)))
        assertEquals(setOf(3L), claims.retracted)
        val row = buildMyRuns(listOf(run), synced, claims, now, owners = annAndBob).single()
        assertEquals(RunStatus.Deleted, row.status)
        assertNull(row.claimM2)
        assertEquals(RunClaimFacts(seq = 2), runClaimFacts("mine", synced, annAndBob, claims, now, preview = null))
    }

    @Test
    fun theLineGoesToTheStartUnlessAPauseResumedAway() {
        val open = RecordedRun("o", 0, 1_000, 700.0, openSquare())
        assertTrue(closesToRunStart(open, LoopClosing.of(open.points).line!!))
        val (points, corner) = squareResumedAway()
        val away = RecordedRun("a", 0, 1_000, 900.0, points, segmentStarts = listOf(corner))
        val line = LoopClosing.of(points, away.segmentStarts).line!!
        assertEquals(points[corner], line.to)
        assertFalse(closesToRunStart(away, line))
        val offer =
            closeOffer(
                "a",
                RunStatus.Uploaded,
                false,
                now,
                now,
                LoopClosing.of(points, listOf(corner)),
                5_000.0,
                false,
            )
        assertEquals(false, offer?.toRunStart)
    }

    @Test
    fun theTakenLandIsMostFirst() {
        // My own claim took 1 ha from Cleo; the closing claim (not in the log yet) 3 ha from Bob
        val cleo = rectClaim(1, 150.0, 0.0, 200.0, 200.0, playerId = "p3", acceptedAtMs = now - 3 * DAY)
        val own = rectClaim(2, 0.0, 0.0, 200.0, 200.0, runId = "mine", acceptedAtMs = now - 2 * DAY)
        val closing = rectClaim(3, 200.0, 0.0, 400.0, 200.0, runId = "mine", acceptedAtMs = now, closing = true)
        val claims = state(listOf(cleo, own))
        val answer = CloseRunResult("mine", closing, 1, 91.0, 40_000.0, 30_000.0, mapOf("p2" to 30_000.0), now)
        val data =
            SyncData(
                results = mapOf("mine" to UploadResult("mine", 1, own)),
                closes = mapOf("mine" to answer),
            )
        val facts = runClaimFacts("mine", data, annAndBob, claims, now, preview = null)
        assertEquals(listOf("p2", "p3"), facts.takenFrom.map { it.first.id })
        assertEquals(30_000.0, facts.takenFrom[0].second)
        assertEquals(10_000.0, facts.takenFrom[1].second, 300.0)
    }

    @Test
    fun aRunWithoutItsOwnClaimCountsTheClosingClaimAlone() {
        val (claimList, _, run) = closedRun()
        val claims = state(listOf(claimList[0], claimList[2]))
        val data = SyncData(results = mapOf("mine" to UploadResult("mine", 0, acceptedAtMs = now - 2 * DAY)))
        val closing = claims.effects.getValue(3)
        val row = buildMyRuns(listOf(run), data, claims, now, owners = annAndBob).single()
        assertTrue(row.closedByHand)
        assertEquals(closing.claimM2, row.claimM2!!, 1e-6)
        val facts = runClaimFacts("mine", data, annAndBob, claims, now, preview = null)
        assertNull(facts.seq)
        assertNull(facts.askJoinSeq)
        assertEquals(closing.claimM2, facts.claimM2, 1e-6)
        val answer = CloseRunResult("mine", claimList[2], 1, 91.0, 40_000.0, 40_000.0, acceptedAtMs = now - DAY)
        val land = runLand(run, data.copy(closes = mapOf("mine" to answer)), claims, meId = "p1") { Geo.EMPTY }
        assertEquals(40_000.0, Areas.m2(land), 500.0)
    }

    @Test
    fun theServersLandCountsOnceItHasTheClosing() {
        val own = GeoCodec.fromCoords(claimOf(1).coordinates)
        val closing = GeoCodec.fromCoords(claimOf(2, squareLoop(lon0 = 8.61)).coordinates)
        assertFalse(tellsClosing(own, closing))
        assertTrue(tellsClosing(Geo.union(own, closing), closing))
        // A server update cut a part of it off since: still its land, without what the phone kept
        val cut =
            Geo.difference(
                closing,
                GeoCodec.fromCoords(claimOf(3, squareLoop(lat0 = 50.1005, lon0 = 8.61)).coordinates),
            )
        assertTrue(Areas.m2(cut) < Areas.m2(closing) / 3)
        assertTrue(tellsClosing(Geo.union(own, cut), closing))
    }

    @Test
    fun closeIsOfferedForAnUploadedRunThatDoesNotEndAtItsStart() {
        val closing = LoopClosing.of(openSquare())
        val offer = { status: RunStatus, closed: Boolean, acceptedAtMs: Long?, addedM2: Double ->
            closeOffer("r", status, closed, acceptedAtMs, now, closing, addedM2)
        }
        val open = offer(RunStatus.Uploaded, false, now - DAY, 40_000.0)!!
        assertEquals("r", open.runId)
        assertEquals(91.0, open.lineM, 1.0)
        assertEquals(40_000.0, open.addedM2)
        assertEquals(listOf(closing.line!!.from, closing.line!!.to), open.line)
        // Closed already, not uploaded, unknown acceptance (an older server), after the window
        assertNull(offer(RunStatus.Uploaded, true, now - DAY, 40_000.0))
        assertNull(offer(RunStatus.Pending, false, now - DAY, 40_000.0))
        assertNull(offer(RunStatus.Deleted, false, now - DAY, 40_000.0))
        assertNull(offer(RunStatus.Uploaded, false, null, 40_000.0))
        assertNull(offer(RunStatus.Uploaded, false, now - 8 * DAY, 40_000.0))
        // The line adds under 0.1 ha
        assertNull(offer(RunStatus.Uploaded, false, now - DAY, 999.0))
        assertNotNull(offer(RunStatus.Uploaded, false, now - DAY, 1_000.0))
        // It ends at its start: no line
        val ends = LoopClosing.of(squareLoop())
        assertNull(ends.line)
        assertNull(closeOffer("r", RunStatus.Uploaded, false, now - DAY, now, ends, 40_000.0))
    }

    @Test
    fun theDetailOffersCloseWithThePhonesPreviewThenShowsTheClosedRun() {
        val run = RecordedRun("open", now - 2 * DAY, now - 2 * DAY + 1_000, 700.0, openSquare())
        val data = SyncData(results = mapOf("open" to UploadResult("open", 0, acceptedAtMs = now - DAY)))
        val empty = state(emptyList())
        val cache = RunClaimCache()
        // Not after the window
        assertEquals(null to 0.0, closingInputs(run, data, empty, "p1", cache, now + 7 * DAY))
        val (closing, addedM2) = closingInputs(run, data, empty, "p1", cache, now)
        assertNotNull(closing?.line)
        assertEquals(40_000.0, addedM2, 1_000.0)
        val offered = buildRunDetail(run, data, empty, annAndBob, now, false, 0, Geo.EMPTY, null, closing, addedM2)
        assertEquals(addedM2, offered.close?.addedM2)
        assertEquals(true, offered.close?.toRunStart)
        assertNull(offered.closed)
        assertTrue(offered.closeLine.isEmpty())
        assertEquals(0, offered.loops)
        // Not while it is deleted, a spinner while it closes
        assertNull(buildRunDetail(run, data, empty, annAndBob, now, true, 0, Geo.EMPTY, null, closing, addedM2).close)
        val busy = buildRunDetail(run, data, empty, annAndBob, now, false, 0, Geo.EMPTY, null, closing, addedM2, true)
        assertTrue(busy.closing)
        // The server closed it with the land the phone worked out
        val added = cache.addedLandOf(run, null, Geo.EMPTY)
        val claim = ClaimDto(1, "p1", "open", now, GeoCodec.toCoords(added), closing = true)
        val claims = state(listOf(claim))
        // Closed: replayed for its line even after the window
        val (after, nothing) = closingInputs(run, data, claims, "p1", cache, now + 30 * DAY)
        assertEquals(0.0, nothing)
        val answer = CloseRunResult("open", claim, 1, 91.0, 40_000.0, 40_000.0, acceptedAtMs = now)
        val land = runLand(run, data.copy(closes = mapOf("open" to answer)), claims, cache::landOf, "p1") { Geo.EMPTY }
        val closed = buildRunDetail(run, data, claims, annAndBob, now, false, 0, land, null, after, 0.0)
        assertNull(closed.close)
        assertEquals(91.0, closed.closed!!.lineM!!, 1.0)
        assertEquals(claims.effects.getValue(1).claimM2, closed.closed!!.addedM2)
        assertEquals(claims.effects.getValue(1).claimM2, closed.claimM2!!, 1e-6)
        assertEquals(1, closed.loops)
        assertEquals(listOf(after!!.line!!.from, after.line!!.to), closed.closeLine)
        assertEquals(Areas.m2(added), Areas.m2(closed.land), 1.0)
        // Its window does not matter once closed, nor for the land it holds
        val late = buildRunDetail(run, data, claims, annAndBob, now + 30 * DAY, false, 0, land, null, after, 0.0)
        assertNotNull(late.closed)
    }

    @Test
    fun theDeleteQuestionSaysTheClosingGoesTooOnlyForARunClosedByHand() {
        val (claimList, data, closed) = closedRun()
        val plain = run("plain", now - DAY)
        val rows = buildMyRuns(listOf(closed, plain), data, state(claimList), now, owners = annAndBob)
        assertTrue(MyRunsUi(rows, confirm = "mine").confirmClosed)
        assertEquals("plain", MyRunsUi(rows, confirm = "plain").confirmRun?.runId)
        assertNull(MyRunsUi(rows, confirm = "gone").confirmRun)
        assertFalse(MyRunsUi(rows, confirm = "plain").confirmClosed)
        assertFalse(MyRunsUi(rows, confirm = null).confirmClosed)
        assertFalse(MyRunsUi(rows, confirm = "gone").confirmClosed)
    }

    private fun listed(
        runId: String,
        startedAtMs: Long,
        source: String? = null,
        sharedWith: List<String> = emptyList(),
        imported: Boolean = source != null,
    ) = MyRunDto(
        runId,
        0,
        startedAtMs,
        startedAtMs + 1_000,
        startedAtMs,
        imported = imported,
        claimM2 = 9.0,
        gainedM2 = 9.0,
        takenFrom = emptyMap(),
        sharedWith = sharedWith,
        sharedM2 = 0.0,
        source = source,
    )

    @Test
    fun runsOnlyOnTheServerJoinTheList() {
        val claims =
            state(
                listOf(
                    claimOf(1, squareLoop(lat0 = 50.10), playerId = "me", runId = "local"),
                    claimOf(2, squareLoop(lat0 = 50.12), playerId = "me", runId = "web"),
                    claimOf(3, squareLoop(lat0 = 50.14), playerId = "me", runId = "polar"),
                    claimOf(4, squareLoop(lat0 = 50.16), playerId = "me", runId = "gone"),
                    claimOf(5, squareLoop(lat0 = 50.18), playerId = "bob", runId = "bobs"),
                ),
                listOf(LinkEventDto(1, "retract", 4, null, "me", now)),
            )
        val data =
            SyncData(
                results = mapOf("local" to UploadResult("local", 1, claims.claimsBySeq.getValue(1), claimM2 = 1.0)),
                serverRuns =
                    ServerRuns(
                        "\"t\"",
                        "5:1",
                        listOf(
                            listed("local", now - DAY, "garmin"),
                            listed("web", now - 2 * DAY, sharedWith = listOf("bob")),
                            listed("polar", now - 3 * DAY, "polar"),
                            // Deleted since the list came, and not in the log yet: neither shows
                            listed("gone", now - 4 * DAY),
                            listed("later", now - 5 * DAY),
                            // Another player's run never shows, whatever a list says
                            listed("bobs", now - 6 * DAY),
                        ),
                    ),
            )
        val rows = buildMyRuns(listOf(run("local", now - DAY)), data, claims, now, owners = owners)
        assertEquals(listOf("local", "web", "polar"), rows.map { it.runId })
        // The run on the phone wins: its own source, distance and Delete
        rows[0].let {
            assertEquals(RunSource.Recorded, it.source)
            assertEquals(1_500.0, it.distanceM)
            assertTrue(it.onPhone)
            assertEquals(RunTarget.Mine("local"), it.target)
        }
        rows[1].let {
            // Not imported: recorded on another phone (the web app records nothing)
            assertEquals(RunSource.OtherPhone, it.source)
            assertEquals(now - 2 * DAY, it.acceptedAtMs)
            assertNull(it.distanceM)
            assertFalse(it.onPhone)
            // Taken 2 days ago: within the window
            assertTrue(it.deletable)
            assertEquals(RunStatus.Uploaded, it.status)
            assertEquals(listOf("Bob"), it.sharedWith.map { o -> o.name })
            // The land as replayed, not the list's number
            assertEquals(claims.effects.getValue(2).claimM2, it.claimM2)
            assertEquals(RunTarget.Other("web"), it.target)
        }
        assertEquals(RunSource.Polar, rows[2].source)
        // Without me known, or without a list: only the runs on the phone
        assertEquals(listOf("local"), buildMyRuns(listOf(run("local", now - DAY)), data, claims, now).map { it.runId })
        assertEquals(
            listOf("local"),
            buildMyRuns(listOf(run("local", now - DAY)), data.copy(serverRuns = null), claims, now, owners = owners)
                .map { it.runId },
        )
    }

    @Test
    fun aRunOnTheServerWithoutLandIsListedUntilDeleted() {
        val open = MyUnclaimedRunDto("open", now - DAY, now - DAY + 1_000, now - DAY, true, "polar")
        val data = SyncData(serverRuns = ServerRuns(unclaimed = listOf(open, open.copy(runId = "local"))))
        val local = listOf(run("local", now - DAY))
        val row = assertNotNull(serverRunRow("open", local, data, state(emptyList()), owners, now))
        assertEquals(RunSource.Polar, row.source)
        assertEquals(0.0, row.claimM2)
        assertTrue(row.deletable)
        assertNull(serverRunRow("local", local, data, state(emptyList()), owners, now))
        // Closed by hand since the list came: the log has its land
        val closing = claimOf(1, playerId = "me", runId = "open").copy(closing = true)
        val closed = assertNotNull(serverRunRow("open", local, data, state(listOf(closing)), owners, now))
        assertTrue(closed.closedByHand)
        assertTrue(assertNotNull(closed.claimM2) > 30_000)
        // Then deleted
        val gone = state(listOf(closing), listOf(LinkEventDto(1, "retract", 1, null, "me", now)))
        assertNull(serverRunRow("open", local, data, gone, owners, now))
    }

    @Test
    fun aRunOnlyOnTheServerHasItsRowForItsDetailAndItsDeleteWindow() {
        val claims =
            state(
                listOf(
                    claimOf(1, squareLoop(lat0 = 50.10), playerId = "me", runId = "local"),
                    claimOf(2, squareLoop(lat0 = 50.12), playerId = "me", runId = "web"),
                    claimOf(3, squareLoop(lat0 = 50.14), playerId = "me", runId = "old"),
                    claimOf(4, squareLoop(lat0 = 50.16), playerId = "bob", runId = "bobs"),
                ),
            )
        val data =
            SyncData(
                serverRuns =
                    ServerRuns(
                        runs =
                            listOf(
                                listed("local", now - DAY),
                                listed("web", now - DAY, "garmin"),
                                listed("old", now - 8 * DAY),
                                listed("bobs", now - DAY),
                            ),
                    ),
            )
        val local = listOf(run("local", now - DAY))
        val web = serverRunRow("web", local, data, claims, owners, now, deleting = setOf("web"))
        assertNotNull(web)
        assertEquals(RunSource.Garmin, web.source)
        assertTrue(web.deletable)
        assertTrue(web.deleting)
        // Taken 8 days ago: too late, as for a run on the phone
        assertEquals(false, serverRunRow("old", local, data, claims, owners, now)?.deletable)
        // On the phone, another player's, or not listed: no row
        assertNull(serverRunRow("local", local, data, claims, owners, now))
        assertNull(serverRunRow("bobs", local, data, claims, owners, now))
        assertNull(serverRunRow("none", local, data, claims, owners, now))
        // Deleted (its claim retracted): gone, so its detail closes
        val deleted = state(claims.claims, listOf(LinkEventDto(1, "retract", 2, null, "me", now)))
        assertNull(serverRunRow("web", local, data, deleted, owners, now))
    }

    @Test
    fun anImportOnlyOnTheServerCameFromElsewhere() {
        val claims = state(listOf(claimOf(1, squareLoop(lat0 = 50.12), playerId = "me", runId = "gpx")))
        val data = SyncData(serverRuns = ServerRuns(runs = listOf(listed("gpx", now - DAY, imported = true))))
        val row = assertNotNull(serverRunRow("gpx", emptyList(), data, claims, owners, now))
        assertEquals(RunSource.Elsewhere, row.source)
        // Imports come back only by hand; recorded runs are no imports
        assertTrue(RunSource.Elsewhere.imported)
        assertTrue(RunSource.Gpx.imported)
        assertFalse(RunSource.OtherPhone.imported)
        assertFalse(RunSource.Recorded.imported)
    }

    @Test
    fun theDetailSaysUntilWhenARunCanBeDeletedOrWhyNot() {
        val dec = Season(2026, 12)
        val hour = 3_600_000L
        // Mid-month: 7 days from the upload
        val mid = dec.startMs + 10 * DAY
        assertEquals(DeletionUi.Until(mid + 7 * DAY), deletionOf(mid, mid + DAY))
        assertEquals(DeletionUi.TooOld, deletionOf(mid, mid + 8 * DAY))
        // On Dec 30 the month is final before the 7 days are up: until then, and then because of it
        val late = dec.endMs - DAY - hour
        assertEquals(DeletionUi.UntilFinal(dec), deletionOf(late, late + hour))
        assertEquals(DeletionUi.Final(dec), deletionOf(late, dec.finalAtMs))
        // Not known (an older server)
        assertNull(deletionOf(null, mid))
    }
}
