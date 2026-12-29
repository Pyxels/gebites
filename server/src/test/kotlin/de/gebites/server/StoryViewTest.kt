package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.CloseRefusals
import de.gebites.core.api.FreshDto
import de.gebites.core.api.HistoryDto
import de.gebites.core.api.HistoryFrameDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.PlayerEntryKind
import de.gebites.core.api.PlayerViewDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RunDetailDto
import de.gebites.core.api.RunPlaybackDto
import de.gebites.core.api.TakenDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.Landmarks
import de.gebites.core.territory.World
import kotlinx.serialization.KSerializer
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.locationtech.jts.geom.Envelope
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/** The stories of the web app (land story, player view, run detail, history, graph), on the service. */
class StoryViewTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }) }

    /** The origin of the test tracks. */
    private val projection = LocalProjection(52.5, 13.4)

    @After
    fun close() = service.close()

    private fun player(
        name: String,
        color: Int = 0,
    ): PlayerRow = assertNotNull(service.authenticate(service.register(RegisterRequest(name, color, "code")).token))

    /** The point [x] east and [y] north of the tracks' origin, in metres, as (lon, lat). */
    private fun at(
        x: Double,
        y: Double,
    ) = projection.lon(x) to projection.lat(y)

    private fun story(
        viewer: PlayerRow,
        x: Double,
        y: Double,
        seq: Long? = null,
    ) = at(x, y).let { (lon, lat) -> service.landStoryView(viewer, lon, lat, seq).body }

    /** Ann's square, then Bob's square 100 m east of it, taking half of it. */
    private fun aTake(
        ann: PlayerRow,
        bob: PlayerRow,
    ): Pair<String, String> {
        val a = upload(square())
        service.upload(ann, a)
        now += HOUR
        val b = upload(square(100.0))
        assertNull(service.upload(bob, b).jointWith)
        return a.id to b.id
    }

    @Test
    fun theLandStoryNamesTheRunThatTookItAndTheEarlierHolders() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (a, b) = aTake(ann, bob)
        val taken = assertNotNull(story(ann, 150.0, 100.0))
        assertEquals(listOf(bob.id), taken.owners)
        assertEquals(bob.id, taken.claimer)
        assertEquals(b, taken.runId)
        assertEquals(2L, taken.claimSeq)
        assertEquals(now, taken.sinceMs)
        assertEquals(40_000.0, assertNotNull(taken.claimM2), 400.0)
        assertFalse(taken.closedByHand)
        assertEquals(listOf(ann.id), taken.previous.single().owners)
        assertEquals(now - HOUR to now, taken.previous.single().fromMs to taken.previous.single().untilMs)
        assertEquals(0, taken.moreEarlier)
        // The outline: the part of Bob's land around the point, closed rings
        val ring = taken.outline.single().first()
        assertEquals(ring.first(), ring.last())
        // Ann's part: hers since her run, nobody before
        val kept = assertNotNull(story(bob, 50.0, 100.0))
        assertEquals(a, kept.runId)
        assertTrue(kept.previous.isEmpty())
        // Nobody's land has no story
        assertNull(story(ann, 5_000.0, 5_000.0))
        // In history, after Ann's claim: still hers
        assertEquals(a, story(ann, 150.0, 100.0, seq = 1)?.runId)
        assertFailsWith<ApiException> { story(ann, 150.0, 100.0, seq = 9) }
    }

    @Test
    fun theLandStoryFoldsABriefHoldingAndTellsALoopClosedByHand() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        service.upload(ann, upload(square()))
        // Bob ran with her and synced a minute later: one joint holding since his sync
        now += MINUTE
        assertEquals(1L, service.upload(bob, upload(square(10.0))).jointWith)
        val joint = assertNotNull(story(ann, 100.0, 100.0))
        assertEquals(listOf(ann.id, bob.id).sorted(), joint.owners)
        assertEquals(now, joint.sinceMs)
        assertEquals(bob.id, joint.claimer)
        assertTrue(joint.previous.isEmpty())
        // A run closed by hand, far away
        val late = upload(lateStart(dx = 2_000.0))
        service.upload(ann, late)
        // No loop of its own: nothing to play back until it is closed
        assertEquals("no_run", assertFailsWith<ApiException> { service.playbackView(bob, late.id) }.code)
        service.closeRun(ann, late.id)
        val closed = assertNotNull(story(bob, 2_150.0, 150.0))
        assertTrue(closed.closedByHand)
        assertEquals(late.id, closed.runId)
    }

    @Test
    fun thePlayerViewListsRunsAndLosses() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (a, b) = aTake(ann, bob)
        now += 24 * HOUR
        val view = assertNotNull(service.playerView(ann, ann.id).body)
        assertEquals("Ann", view.name)
        assertEquals(listOf(2L, 1L), view.entries.map { it.seq })
        val loss = view.entries[0]
        assertEquals(PlayerEntryKind.LOSS, loss.kind)
        assertEquals(listOf(bob.id), loss.takers)
        assertEquals(b, loss.runId)
        assertEquals(20_000.0, loss.m2, 400.0)
        val run = view.entries[1]
        assertEquals(PlayerEntryKind.RUN, run.kind)
        assertEquals(a, run.runId)
        assertEquals(20_000.0, view.heldM2, 400.0)
        assertEquals(listOf(listOf(ann.id)), view.land)
        assertNotNull(view.rank)
        assertTrue(view.points >= 2, "${view.points}")
        assertNotNull(view.frame)
        assertNull(view.selectedSeq)
        // The loss selected: what it took, framed, with the taking run's track
        val selected = assertNotNull(service.playerView(ann, ann.id, selected = 2).body)
        assertEquals(2L, selected.selectedSeq)
        assertTrue(selected.selection.isNotEmpty())
        assertTrue(selected.focus.isEmpty())
        assertEquals(b, selected.track?.runId)
        assertEquals(bob.id, selected.track?.playerId)
        // Bob's run took from Ann; selected, its whole land is the focus
        val bobs = assertNotNull(service.playerView(ann, bob.id, selected = 2).body)
        assertEquals(listOf(ann.id), bobs.entries.single().takenFrom)
        assertTrue(bobs.focus.isNotEmpty())
        assertEquals(1, bobs.rank)
        // Unknown
        assertEquals(404, assertFailsWith<ApiException> { service.playerView(ann, "nobody") }.status)
    }

    @Test
    fun theLandTakenCountsAsTheNotification() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val cleo = player("Cleo", 2)
        aTake(ann, bob)
        val all = assertNotNull(service.takenView(ann, 0).body)
        assertEquals(2L, all.lastSeq)
        assertEquals(listOf(bob.id), all.takers.single().owners)
        assertEquals(20_000.0, all.takers.single().m2, 400.0)
        // The land itself: the half of Ann's square Bob took
        assertTrue(all.polygons.isNotEmpty())
        val (west, _, east, _) = assertNotNull(all.bounds)
        assertEquals(at(100.0, 0.0).first, west, 1e-5)
        assertEquals(at(200.0, 0.0).first, east, 1e-5)
        // Nothing since Bob's claim
        val none = assertNotNull(service.takenView(ann, 2).body)
        assertTrue(none.takers.isEmpty() && none.polygons.isEmpty())
        assertNull(none.bounds)
        // Cleo ran with Bob and synced later: only what her claim took counts, under the two of them
        now += MINUTE
        assertEquals(2L, service.upload(cleo, upload(square(80.0))).jointWith)
        val joint = assertNotNull(service.takenView(ann, 2).body)
        assertEquals(3L, joint.lastSeq)
        assertEquals(listOf(bob.id, cleo.id).sorted(), joint.takers.single().owners)
        assertTrue(joint.takers.single().m2 < 10_000.0, "not Bob's part again: ${joint.takers.single().m2}")
        // An ETag as the other views
        val tag = service.takenView(ann, 2).tag
        assertTrue(service.takenView(ann, 2, setOf(tag)).notModified)
    }

    @Test
    fun theFreshLandIsTheClaimsAfterTheMarkAsTheySurvive() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        aTake(ann, bob)
        val all = assertNotNull(service.freshView(ann, 0).body)
        assertEquals(2L, all.lastSeq)
        assertEquals(listOf(1L, 2L), all.lands.map { it.seq })
        assertEquals(listOf(listOf(ann.id), listOf(bob.id)), all.lands.map { it.owners })
        assertTrue(all.lands.all { it.polygons.isNotEmpty() && it.agingPercent == 100 })
        // Ann's square as Bob left it: its west half
        val (west, _, east, _) = all.lands[0].bounds
        assertEquals(at(0.0, 0.0).first, west, 1e-5)
        assertEquals(at(100.0, 0.0).first, east, 1e-5)
        // Shown up to Bob's claim: nothing new
        val none = assertNotNull(service.freshView(ann, 2).body)
        assertEquals(2L, none.lastSeq)
        assertTrue(none.lands.isEmpty())
        val tag = service.freshView(ann, 2).tag
        assertTrue(service.freshView(ann, 2, setOf(tag)).notModified)
    }

    @Test
    fun landTakenSinceTheMarkChangesHandsFromTheLookShown() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        aTake(ann, bob)
        val fresh = assertNotNull(service.freshView(ann, 1).body)
        assertEquals(listOf(2L, 2L), fresh.lands.map { it.seq })
        assertTrue(fresh.lands.all { it.owners == listOf(bob.id) })
        // Bob's east half was nobody's: it stamps in; his west half was Ann's: it changes hands
        val taken = fresh.lands.single { it.from.isNotEmpty() }
        assertEquals(listOf(ann.id), taken.from)
        assertEquals(100, taken.fromAgingPercent)
        assertTrue(taken.fromBadges.all { it.size == 3 })
        val (west, _, east, _) = taken.bounds
        assertEquals(at(100.0, 0.0).first, west, 1e-5)
        assertEquals(at(200.0, 0.0).first, east, 1e-5)
        val free = fresh.lands.single { it.from.isEmpty() }
        assertEquals(at(200.0, 0.0).first, free.bounds[0], 1e-5)
        assertTrue(free.fromBadges.isEmpty())
        // From the start nobody held any of it: all stamps
        assertTrue(assertNotNull(service.freshView(ann, 0).body).lands.all { it.from.isEmpty() })
    }

    @Test
    fun noLandHasAgedYet() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        aTake(ann, bob)
        val aged = assertNotNull(service.agedView(ann, 0).body)
        assertEquals(now, aged.atMs)
        assertTrue(aged.lands.isEmpty())
        val tag = service.agedView(ann, 0).tag
        assertTrue(service.agedView(ann, 0, setOf(tag)).notModified)
    }

    @Test
    fun landThatSteppedDownSinceTheMarkFadesWithItsNewBorder() {
        val ann = player("Ann")
        service.upload(ann, upload(square()))
        val first = now
        now += 10 * DAY
        // Overlapping Ann's first square a little: its land is fresher by 10 days
        service.upload(ann, upload(square(190.0)))
        now = first + 31 * DAY
        val aged = assertNotNull(service.agedView(ann, first + 29 * DAY).body)
        assertEquals(now, aged.atMs)
        val land = aged.lands.single()
        assertEquals(listOf(ann.id), land.owners)
        assertEquals(100 to 75, land.fromPercent to land.toPercent)
        // The first square up to the second: 190 m wide
        val (west, _, east, _) = land.bounds
        assertEquals(at(0.0, 0.0).first, west, 1e-5)
        assertEquals(at(190.0, 0.0).first, east, 1e-5)
        // The border to the fresher square: one line along its west side, 200 m north
        val edge = land.edge.single()
        assertTrue(edge.all { kotlin.math.abs(it[0] - east) < 1e-5 })
        assertEquals(at(0.0, 200.0).second - at(0.0, 0.0).second, edge.maxOf { it[1] } - edge.minOf { it[1] }, 2e-5)
        // Shown as of now: nothing fades
        assertTrue(assertNotNull(service.agedView(ann, now).body).lands.isEmpty())
        // Only what is in view: a box elsewhere has none, under a tag of its own
        val (lon, lat) = at(5_000.0, 5_000.0)
        val elsewhere = Envelope(lon, lon + 0.01, lat, lat + 0.01)
        assertTrue(assertNotNull(service.agedView(ann, first + 29 * DAY, bounds = elsewhere).body).lands.isEmpty())
        val inView = Envelope(at(0.0, 0.0).first, at(50.0, 0.0).first, at(0.0, 0.0).second, at(0.0, 50.0).second)
        assertEquals(1, assertNotNull(service.agedView(ann, first + 29 * DAY, bounds = inView).body).lands.size)
        val tag = service.agedView(ann, first + 29 * DAY).tag
        assertFalse(service.agedView(ann, first + 29 * DAY, setOf(tag), bounds = inView).notModified)
    }

    @Test
    fun agedLandIsAskedAsOfTheMapViewsTime() {
        val ann = player("Ann")
        service.upload(ann, upload(square()))
        val first = now
        now += 10 * DAY
        service.upload(ann, upload(square(190.0)))
        now = first + 31 * DAY
        // The map view was aged as of before the first square stepped down (30 days): nothing fades yet
        val viewAt = first + 29 * DAY
        val before = assertNotNull(service.agedView(ann, first + 28 * DAY, at = viewAt).body)
        assertEquals(viewAt, before.atMs)
        assertTrue(before.lands.isEmpty())
        // Never later than now
        val after = assertNotNull(service.agedView(ann, first + 28 * DAY, at = now + DAY).body)
        assertEquals(now, after.atMs)
        assertEquals(1, after.lands.size)
        assertEquals(now, assertNotNull(service.mapView(ann).second).atMs)
    }

    @Test
    fun aRunPlaysBackLoopByLoop() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (a, _) = aTake(ann, bob)
        val playback = assertNotNull(service.playbackView(bob, a).body)
        val loop = playback.loops.single()
        // The square closes near its end
        assertTrue(loop.index in square().size - 10 until square().size, "${loop.index}")
        // Its land as one shape, stamped in the runner's look: not split by who holds it now
        assertEquals(1, loop.land.size)
        assertTrue(loop.lands.isEmpty())
        val tag = service.playbackView(bob, a).tag
        assertTrue(service.playbackView(bob, a, setOf(tag)).notModified)
        // A run closed by hand: the line back closes its loop at its end
        val late = upload(lateStart(dx = 2_000.0))
        service.upload(ann, late)
        // No loop of its own: nothing to play back until it is closed
        assertEquals("no_run", assertFailsWith<ApiException> { service.playbackView(bob, late.id) }.code)
        service.closeRun(ann, late.id)
        val closed = assertNotNull(service.playbackView(bob, late.id).body)
        assertEquals(listOf(late.points.size), closed.loops.map { it.index })
        assertTrue(
            closed.loops
                .single()
                .land
                .isNotEmpty(),
        )
        // Unknown and deleted runs have none
        assertEquals("no_run", assertFailsWith<ApiException> { service.playbackView(ann, "nope") }.code)
        service.deleteRun(ann, late.id)
        val gone = assertFailsWith<ApiException> { service.playbackView(ann, late.id) }
        assertEquals(404, gone.status)
        assertEquals("no_run", gone.code)
    }

    @Test
    fun theNewsTellWhatChangedSinceALookAndWhatAgesSoon() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val first = now
        service.upload(ann, upload(square()))
        now += HOUR
        val look = now
        // Soon after a look, or without one, only aging is told; nothing ages yet
        val soon = assertNotNull(service.newsView(ann, look, 1).body)
        assertNull(soon.visit)
        assertNull(soon.aging)
        assertEquals(1L, soon.lastSeq)
        // Bob claims more land elsewhere and passes Ann
        val bobs =
            upload(
                trackM(
                    listOf(
                        5_000.0 to 0.0,
                        5_400.0 to 0.0,
                        5_400.0 to 400.0,
                        5_000.0 to 400.0,
                        5_000.0 to 0.0,
                    ),
                ),
            )
        service.upload(bob, bobs)
        now += 2 * DAY
        val news = assertNotNull(service.newsView(ann, look, 1).body)
        assertEquals(2L, news.lastSeq)
        val visit = assertNotNull(news.visit)
        assertEquals(1 to 2, visit.rankFrom to visit.rankTo)
        assertTrue(visit.pointsTenths > 0)
        val claimed = assertNotNull(visit.claimed)
        assertEquals(listOf(bob.id), claimed.top)
        assertEquals(0, claimed.others)
        assertEquals(160_000.0, claimed.m2, 3_000.0)
        assertEquals(listOf(bob.id), claimed.lands.map { it.playerId })
        assertEquals(4, assertNotNull(claimed.bounds).size)
        // Known already: nobody claimed since, and Bob is no news to himself
        assertNull(assertNotNull(service.newsView(ann, look, 2).body).visit?.claimed)
        assertNull(assertNotNull(service.newsView(bob, look, 1).body).visit?.claimed)
        // The answer is kept for the minute, then rank and points may have changed
        val tag = service.newsView(ann, look, 1).tag
        assertTrue(service.newsView(ann, look, 1, setOf(tag)).notModified)
        now += MINUTE
        assertFalse(service.newsView(ann, look, 1, setOf(tag)).notModified)
        // Three days before it steps down, with the land
        now = first + 28 * DAY
        val soonest = assertNotNull(service.newsView(ann, null, null).body)
        val aging = assertNotNull(soonest.aging)
        assertEquals(75, aging.percent)
        assertTrue(aging.polygons.isNotEmpty())
        assertEquals(listOf(aging), soonest.agingSoon)
        // What it ages from, 30 days before it steps down
        assertEquals(aging.atMs - 30 * DAY, aging.fromMs)
    }

    @Test
    fun newClaimsExtendTheStoriesAsAFullReplayWould() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val cleo = player("Cleo", 2)
        val (a, _) = aTake(ann, bob)
        service.historyView(ann)

        // The views that read the stories' state, as JSON so two answers compare as a whole
        fun views(): List<String> =
            listOf(
                GebitesJson.encodeToString(FreshDto.serializer(), assertNotNull(service.freshView(ann, 0).body)),
                GebitesJson.encodeToString(FreshDto.serializer(), assertNotNull(service.freshView(ann, 1).body)),
                GebitesJson.encodeToString(TakenDto.serializer(), assertNotNull(service.takenView(ann, 0).body)),
                GebitesJson.encodeToString(TakenDto.serializer(), assertNotNull(service.takenView(ann, 1).body)),
                GebitesJson.encodeToString(
                    RunPlaybackDto.serializer(),
                    assertNotNull(service.playbackView(ann, a).body),
                ),
                GebitesJson.encodeToString(HistoryDto.serializer(), assertNotNull(service.historyView(ann).body)),
                assertNotNull(service.historyFrame(ann, 1, now).body),
                assertNotNull(service.historyFrame(ann, 3, now).body),
                GebitesJson.encodeToString(LandStoryDto.serializer(), assertNotNull(story(ann, 150.0, 100.0))),
            )

        // Runs synced one after the other, each read before the next: applied to the world of the last state
        for (k in 1..20) {
            now += HOUR
            service.upload(if (k % 2 == 0) cleo else ann, upload(square(50.0 * k)))
            assertNotNull(service.freshView(ann, 0).body)
        }
        assertEquals(0, service.claimsReplayed, "only the replay at the start")
        assertEquals(22, assertNotNull(service.historyView(ann).body).marks.size)
        val incremental = views()
        service.replayFromStart()
        val replayed = views()
        assertEquals(22, service.claimsReplayed)
        assertEquals(replayed, incremental)
        // A link event (a deletion) replays from the claim it is about, the claims after it are added again
        val last = upload(square(5_000.0))
        service.upload(bob, last)
        service.deleteRun(bob, last.id)
        assertNotNull(service.freshView(ann, 0).body)
        assertEquals(1, service.claimsReplayed)
        now += HOUR
        service.upload(cleo, upload(square(25.0)))
        val after = views()
        assertEquals(1, service.claimsReplayed)
        service.replayFromStart()
        assertEquals(views(), after)
    }

    private fun <T> json(
        serializer: KSerializer<T>,
        value: T?,
    ): String = GebitesJson.encodeToString(serializer, assertNotNull(value))

    /**
     * What the stories tell [viewer]: the views as JSON (every history frame, the land story at each of [points], the
     * player view of each of [players], the detail and playback of each of [runs]), so two answers compare as a whole,
     * and the stories' state itself.
     */
    private fun storyViews(
        viewer: PlayerRow,
        players: List<PlayerRow>,
        runs: List<String>,
        points: List<Pair<Double, Double>>,
    ): List<Any?> {
        val history = assertNotNull(service.historyView(viewer).body)
        val state = service.claimState()
        return listOf(
            json(FreshDto.serializer(), service.freshView(viewer, 0).body),
            json(FreshDto.serializer(), service.freshView(viewer, 1).body),
            json(TakenDto.serializer(), service.takenView(viewer, 0).body),
            json(TakenDto.serializer(), service.takenView(viewer, 1).body),
            json(HistoryDto.serializer(), history),
        ) + (listOf(0L) + history.marks.map { it.seq }).map { service.historyFrame(viewer, it, now).body } +
            points.map { (x, y) -> story(viewer, x, y)?.let { json(LandStoryDto.serializer(), it) } } +
            players.map { json(PlayerViewDto.serializer(), service.playerView(viewer, it.id).body) } +
            runs.flatMap {
                listOf(
                    json(RunDetailDto.serializer(), service.runView(viewer, it).body),
                    json(RunPlaybackDto.serializer(), service.playbackView(viewer, it).body),
                )
            } +
            listOf(
                state.effects,
                state.timeline,
                state.groups,
                state.linkedAt,
                state.landmarkHolders,
                state.territory.areasM2,
                state.history.size,
                state.history.landmarkIds.associateWith { state.history.landmarkHoldings(it) },
            )
    }

    /**
     * Asserts [views] read from the world as it stands (grown claim by claim, replayed from a claim on by link events)
     * are those of a full replay of the log, and returns them.
     */
    private fun assertAsReplayed(views: () -> List<Any?>): List<Any?> {
        val incremental = views()
        service.replayFromStart()
        val replayed = views()
        assertEquals(replayed, incremental)
        return incremental
    }

    @Test
    fun aJointMemberThatUntakesAnEarlierClaimTellsAsAFullReplayAndLeavesTheHeldStateAsItWas() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (a, b) = aTake(ann, bob)
        // The state the stories hold before the joint member: Bob's claim was paid for Ann's land
        val held = service.claimState()
        val stolen = held.effects.getValue(2)
        assertTrue(stolen.stolenM2 > 10_000.0, "${stolen.stolenM2}")
        assertEquals(setOf(ann.id), stolen.stolenFrom.keys)
        val timeline = held.timeline.toList()
        assertEquals(mapOf(bob.id to stolen.stolenM2), timeline.last().stealM2)
        val areas = held.territory.areasM2.toMap()
        val historySize = held.history.size
        assertTrue(held.groups.isEmpty())

        // Ann ran with Bob and synced a minute later: her claim joins his, so his no longer took from a partner
        now += MINUTE
        val c = upload(square(105.0))
        assertEquals(2L, service.upload(ann, c).jointWith)
        val points = listOf(50.0 to 100.0, 150.0 to 100.0, 250.0 to 100.0)
        assertAsReplayed {
            storyViews(ann, listOf(ann, bob), listOf(a, b, c.id), points) +
                storyViews(bob, listOf(ann, bob), emptyList(), listOf(150.0 to 100.0))
        }
        val untaken = service.claimState()
        assertEquals(0.0, untaken.effects.getValue(2).stolenM2)
        assertTrue(
            untaken.effects
                .getValue(2)
                .stolenFrom
                .isEmpty(),
        )
        assertTrue(untaken.timeline[1].stealM2.isEmpty())
        assertEquals(mapOf(2L to listOf(3L)), untaken.groups)

        // The state held before is as it was: the member rewrote the world's effects and timeline, not its copies
        assertEquals(stolen, held.effects.getValue(2))
        assertEquals(timeline, held.timeline)
        assertTrue(held.groups.isEmpty())
        assertTrue(held.linkedAt.isEmpty())
        assertEquals(areas, held.territory.areasM2)
        assertEquals(historySize, held.history.size)
        assertEquals(listOf(1L, 2L), held.claims.map { it.seq })
    }

    @Test
    fun landmarksApprovedAfterTheLastClaimAndTheirNewHoldersTellAsAFullReplay() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val cleo = player("Cleo", 2)
        val (a, b) = aTake(ann, bob)
        service.claimState()
        // A landmark in Bob's part, approved after the last claim: no claim is replayed
        now += MINUTE
        val id = UUID.randomUUID().toString()
        val (lon, lat) = at(175.0, 100.0)
        service.proposeLandmark(cleo, LandmarkProposal(id, "Old Mill", "windmill", lon, lat))
        service.voteLandmark(ann, id, true)
        service.voteLandmark(bob, id, true)
        val approved = service.claimState()
        assertEquals(0, service.claimsReplayed)
        assertEquals(
            listOf(bob.id),
            approved.landmarkHolders
                .getValue(id)
                .owners.ids,
        )
        // Its entry trails the claims' until a claim comes after it
        assertEquals(3, approved.timeline.size)

        fun views() =
            storyViews(ann, listOf(ann, bob, cleo), listOf(a, b), listOf(150.0 to 100.0, 175.0 to 100.0)) +
                storyViews(cleo, listOf(cleo), emptyList(), listOf(175.0 to 100.0))

        // A claim far away, then: applied to the world with the trailing approval
        now += HOUR
        service.upload(bob, upload(square(3_000.0)))
        assertAsReplayed(::views)
        assertEquals(4, service.claimState().timeline.size)
        // Cleo takes the land around the landmark: she holds it now, after Ann (from her square) and Bob
        now += HOUR
        val c = upload(square(150.0))
        assertNull(service.upload(cleo, c).jointWith)
        assertAsReplayed { views() + storyViews(cleo, emptyList(), listOf(c.id), emptyList()) }
        val state = service.claimState()
        assertEquals(
            listOf(cleo.id),
            state.landmarkHolders
                .getValue(id)
                .owners.ids,
        )
        assertEquals(
            listOf(listOf(ann.id), listOf(bob.id), listOf(cleo.id)),
            state.history.landmarkHoldings(id).map { it.owners.ids },
        )
    }

    @Test
    fun aLoopClosedByHandTellsAndPlaysBackAsAFullReplay() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (a, b) = aTake(ann, bob)
        service.claimState()
        val late = upload(lateStart(dx = 2_000.0))
        service.upload(ann, late)
        now += MINUTE
        service.closeRun(ann, late.id)
        assertAsReplayed {
            storyViews(bob, listOf(ann, bob), listOf(a, b, late.id), listOf(150.0 to 100.0, 2_150.0 to 150.0))
        }
        assertTrue(assertNotNull(story(bob, 2_150.0, 150.0)).closedByHand)
        assertEquals(
            listOf(late.points.size),
            assertNotNull(service.playbackView(bob, late.id).body).loops.map { it.index },
        )
    }

    @Test
    fun aClaimAfterTheGroupStealWindowTellsAsAFullReplay() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val cleo = player("Cleo", 2)
        val (a, b) = aTake(ann, bob)
        service.claimState()
        // More than 48 h after Bob's claim: the kept world drops what it was paid for as a replay would
        now += 3 * DAY
        val c = upload(square(150.0))
        assertNull(service.upload(cleo, c).jointWith)

        fun views(runs: List<String>) =
            storyViews(ann, listOf(ann, bob, cleo), runs, listOf(150.0 to 100.0, 175.0 to 100.0, 300.0 to 100.0))
        assertAsReplayed { views(listOf(a, b, c.id)) }
        assertTrue(
            service
                .claimState()
                .effects
                .getValue(3)
                .stolenFrom
                .containsKey(bob.id),
        )
        // Bob ran with Cleo: his claim joins hers, which no longer took from him
        now += MINUTE
        val d = upload(square(160.0))
        assertEquals(3L, service.upload(bob, d).jointWith)
        assertAsReplayed { views(listOf(a, b, c.id, d.id)) }
        assertFalse(
            service
                .claimState()
                .effects
                .getValue(3)
                .stolenFrom
                .containsKey(bob.id),
        )
    }

    @Test
    fun severalClaimsBetweenTwoReadsTellAsAFullReplay() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val cleo = player("Cleo", 2)
        aTake(ann, bob)
        service.claimState()
        val runs = ArrayList<String>()
        for ((k, p) in listOf(ann, bob, cleo, ann).withIndex()) {
            now += HOUR
            val run = upload(square(120.0 * (k + 1)))
            service.upload(p, run)
            runs += run.id
        }
        assertAsReplayed {
            storyViews(ann, listOf(ann, bob, cleo), runs, listOf(150.0 to 100.0, 250.0 to 100.0, 450.0 to 100.0))
        }
        assertEquals(6, service.claimState().claims.size)
    }

    @Test
    fun anOldMarkFadesAsOneOfFourStepsBack() {
        val ann = player("Ann")
        service.upload(ann, upload(square()))
        val first = now
        now = first + 200 * DAY
        val old = assertNotNull(service.agedView(ann, first).body).lands.single()
        // Four steps back it was at 50 %
        assertEquals(50 to 10, old.fromPercent to old.toPercent)
        // Marks that old share a tag
        val tag = service.agedView(ann, first).tag
        assertTrue(service.agedView(ann, first - 30 * DAY, setOf(tag)).notModified)
        assertFalse(service.agedView(ann, now - 100 * DAY, setOf(tag)).notModified)
    }

    @Test
    fun myRunsDetailSaysWhatICanDo() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (a, b) = aTake(ann, bob)
        val mine = assertNotNull(service.runView(ann, a).body)
        assertTrue(mine.mine)
        assertEquals(ann.id, mine.runner)
        assertEquals(1L, mine.claimSeq)
        assertEquals(800.0, mine.distanceM, 10.0)
        assertEquals(1, mine.loops)
        assertEquals(now - HOUR + 7 * 24 * HOUR, mine.deleteUntilMs)
        assertEquals(20_000.0, mine.heldNowM2, 400.0)
        assertTrue(mine.land.isNotEmpty())
        // It ends at its start: nothing to close
        val close = assertNotNull(mine.close)
        assertFalse(close.possible)
        assertEquals(CloseRefusals.NOTHING_TO_CLOSE, close.refusal)
        // "Ran with someone?": Bob's run overlaps
        val ask = assertNotNull(mine.askJoin)
        assertEquals(1L, ask.claimSeq)
        assertEquals(listOf(2L), ask.candidates.map { it.seq })
        assertEquals(bob.id, ask.candidates.single().playerId)
        // A request sent shows, also to a client that knew the run before
        val before = service.runView(ann, a).tag
        service.proposeJoin(ann, 1, 2)
        val asked = assertNotNull(service.runView(ann, a, setOf(before)).body)
        assertEquals(JoinStatus.OPEN, asked.joinRequests.single().status)
        // Bob's run seen by Ann: what it took from her, nothing to do
        val other = assertNotNull(service.runView(ann, b).body)
        assertFalse(other.mine)
        assertEquals(listOf(ann.id), other.takenFrom.map { it.playerId })
        assertNull(other.deleteUntilMs)
        assertNull(other.close)
        assertNull(other.askJoin)
        assertTrue(other.disputes.isEmpty())
        assertTrue(other.joinRequests.isEmpty())
        // Bob's own run lists no request he received: only those he sent show, as in the app
        assertTrue(assertNotNull(service.runView(bob, b).body).joinRequests.isEmpty())
        // Accepted, the request goes from Ann's list: Bob shows as shared instead
        val id = service.joinRequests(bob).single().id
        service.acceptJoin(bob, id)
        assertTrue(assertNotNull(service.runView(ann, a).body).joinRequests.isEmpty())
    }

    @Test
    fun aLongStopInARunIsPausedTimeAndNothingElse() {
        val ann = player("Ann")
        val points = square()
        val half = points.size / 2
        // The same run with 57 minutes standing halfway, in one segment: the next point is 5 m on
        val stopped = points.mapIndexed { k, p -> if (k < half) p else p.copy(tMs = p.tMs + 57 * MINUTE) }
        val plain = upload(points)
        service.upload(ann, plain)
        val run = assertNotNull(service.runView(ann, plain.id).body)
        val other = player("Bob", 1)
        now += HOUR
        val long = upload(stopped)
        service.upload(other, long)
        val seen = assertNotNull(service.runView(ann, long.id).body)
        assertEquals(0, run.pausedMs)
        // The gap is the stop and the 2 s to the next point
        assertEquals(57 * MINUTE + 2_000, seen.pausedMs)
        assertEquals(run.movingMs - 2_000, seen.movingMs)
        assertEquals((seen.movingMs / (seen.distanceM / 1_000)).toLong(), seen.paceMsPerKm)
        // Times, distance, loops and land are those of the run as uploaded
        assertEquals(long.startedAtMs to long.endedAtMs, seen.startedAtMs to seen.endedAtMs)
        assertEquals(run.distanceM, seen.distanceM)
        assertEquals(run.loops, seen.loops)
        assertEquals(run.claimM2, seen.claimM2)
        val stored = Store.open(tmp.root.resolve("g.db").path).use { it.findRun(long.id) }
        assertEquals(emptyList(), assertNotNull(stored).segmentStarts)
    }

    @Test
    fun closingALoopByHandIsPreviewedThenShown() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val late = upload(lateStart())
        service.upload(ann, late)
        val open = assertNotNull(service.runView(ann, late.id).body)
        assertNull(open.claimSeq)
        val offer = assertNotNull(open.close)
        assertTrue(offer.possible)
        assertEquals(91.0, offer.lineM, 5.0)
        assertTrue(offer.addedM2 > 80_000, "${offer.addedM2}")
        assertTrue(offer.toRunStart)
        assertEquals(2, offer.line.size)
        // Another player's run without a claim is not known
        assertEquals(404, assertFailsWith<ApiException> { service.runView(bob, late.id) }.status)
        val result = service.closeRun(ann, late.id)
        val closed = assertNotNull(service.runView(ann, late.id).body)
        assertNull(closed.close)
        val shown = assertNotNull(closed.closed)
        assertEquals(result.claim.seq, shown.seq)
        assertEquals(result.claimM2, shown.addedM2, 1.0)
        assertEquals(result.lineM, assertNotNull(shown.lineM), 0.01)
        assertEquals(result.loops, shown.loops)
        assertEquals(result.loops, closed.loops)
        assertEquals(result.claimM2, closed.claimM2, 1.0)
        // Now Bob sees it too, closed by hand, with its line
        assertEquals(2, assertNotNull(service.runView(bob, late.id).body?.closed).line.size)
        // A week later the window is over
        now += 8 * 24 * HOUR
        val other = upload(lateStart(dx = 2_000.0))
        service.upload(ann, other)
        now += 8 * 24 * HOUR
        assertEquals(
            CloseRefusals.CLOSE_CLOSED,
            service
                .runView(ann, other.id)
                .body
                ?.close
                ?.refusal,
        )
        assertNull(service.runView(ann, other.id).body?.deleteUntilMs)
    }

    @Test
    fun aRunRunTogetherOffersTheDisputesOfItsRunners() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val carl = player("Carl", 2)
        val a = upload(square())
        service.upload(ann, a)
        now += MINUTE
        val b = upload(square(10.0))
        assertEquals(1L, service.upload(bob, b).jointWith)
        // Ann's run (the first of the group): a dispute per partner
        val annsRun = assertNotNull(service.runView(ann, a.id).body)
        assertEquals(listOf(bob.id), annsRun.sharedWith)
        assertTrue(annsRun.sharedM2 > 30_000)
        val dispute = annsRun.disputes.single()
        assertEquals(2L, dispute.seq)
        assertEquals(listOf(bob.id), dispute.partners)
        assertEquals(bob.id, dispute.keeper)
        assertTrue(dispute.disputable)
        assertEquals(now + 24 * HOUR, dispute.untilMs)
        assertNull(annsRun.askJoin)
        // Bob sees the same on Ann's run, Carl nothing
        assertEquals(
            listOf(2L),
            service
                .runView(bob, a.id)
                .body
                ?.disputes
                ?.map { it.seq },
        )
        assertEquals(emptyList(), service.runView(carl, a.id).body?.disputes)
        // Disputed: alone again, Bob keeps the overlap
        service.voidLink(ann, 2)
        val alone = assertNotNull(service.runView(ann, a.id).body)
        assertTrue(alone.sharedWith.isEmpty())
        assertEquals(bob.id, alone.disputedKeeper)
        // "Ran with someone?" does not offer Bob again
        assertTrue(assertNotNull(alone.askJoin).candidates.none { it.playerId == bob.id })
    }

    @Test
    fun aDeletedRunIsNotKnown() {
        val ann = player("Ann")
        val run = upload(square())
        service.upload(ann, run)
        service.deleteRun(ann, run.id)
        assertEquals(404, assertFailsWith<ApiException> { service.runView(ann, run.id) }.status)
        assertEquals(404, assertFailsWith<ApiException> { service.runView(ann, "unknown") }.status)
        assertNull(story(ann, 100.0, 100.0))
    }

    @Test
    fun historyMarksTheClaimsAndItsFramesAreThoseOfAFreshReplay() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val carl = player("Carl", 2)
        aTake(ann, bob)
        // A landmark in Bob's part, approved a minute later
        now += MINUTE
        val id = UUID.randomUUID().toString()
        val (lon, lat) = at(150.0, 100.0)
        service.proposeLandmark(carl, LandmarkProposal(id, "Old Mill", "windmill", lon, lat))
        service.voteLandmark(ann, id, true)
        service.voteLandmark(bob, id, true)
        now += HOUR
        val c = upload(square(150.0))
        service.upload(carl, c)
        // A run deleted: its claim leaves the history
        now += HOUR
        val gone = upload(square(1_000.0))
        service.upload(ann, gone)
        service.deleteRun(ann, gone.id)

        val history = assertNotNull(service.historyView(ann).body)
        assertEquals(listOf(1L, 2L, 3L), history.marks.map { it.seq })
        assertEquals(listOf(false, true, false), history.marks.map { it.takesFromMe })
        assertEquals(listOf(ann.id, bob.id, carl.id), history.marks.map { it.playerId })
        assertEquals("2026-12", history.seasons.single().season)
        assertEquals(history.seasons.single().startMs, history.startMs)
        assertEquals(history.marks.last().ms, history.lastMs)
        // Recent runs: newest first, the deleted run left out, Bob's taking from me marked
        assertEquals(listOf(3L, 2L, 1L), history.runs.map { it.seq })
        assertEquals(listOf(listOf(carl.id), listOf(bob.id), listOf(ann.id)), history.runs.map { it.runners })
        assertEquals(listOf(false, true, false), history.runs.map { it.takesFromMe })
        assertEquals(listOf(ann.id), history.runs[1].takenFrom)
        assertEquals(history.marks.reversed().map { it.ms }, history.runs.map { it.ms })

        val claims = service.claimsAfter(0)
        val links = service.linksAfter(0)
        val marks = Landmarks.scored(service.landmarks())
        for (seq in listOf(0L, 1L, 2L, 3L)) {
            val json = assertNotNull(service.historyFrame(ann, seq, now).body)
            val frame = GebitesJson.decodeFromString(HistoryFrameDto.serializer(), json)
            val fresh = World.replay(claims.filter { it.seq <= seq }, links, landmarks = marks)
            assertEquals(seq, frame.seq)
            assertEquals(landsOf(fresh.territory, now), frame.lands, "lands after $seq")
            assertEquals(badgesOf(fresh.territory), frame.badges, "badges after $seq")
            assertEquals(holdersOf(fresh), frame.holders, "holders after $seq")
            // Everyone with land then, me always
            assertTrue(frame.standings.any { it.playerId == ann.id })
        }
        // Before the approval the landmark does not show
        val bare = assertNotNull(service.historyFrame(ann, 2, now, withLand = false).body)
        val full = GebitesJson.decodeFromString<HistoryFrameDto>(assertNotNull(service.historyFrame(ann, 2, now).body))
        assertTrue(full.lands.isNotEmpty())
        assertEquals(
            full.copy(lands = emptyList(), badges = emptyList()),
            GebitesJson.decodeFromString<HistoryFrameDto>(bare),
        )
        val early = service.historyFrame(ann, 2).body
        assertTrue(GebitesJson.decodeFromString(HistoryFrameDto.serializer(), assertNotNull(early)).holders.isEmpty())
        // Twice the same frame (from the cache): the same answer
        assertEquals(service.historyFrame(ann, 2, now).body, service.historyFrame(ann, 2, now).body)
        // The deleted run's claim is not in the history
        assertEquals(404, assertFailsWith<ApiException> { service.historyFrame(ann, 4) }.status)
    }

    @Test
    fun theGraphHasALinePerPlayerWithPoints() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val carl = player("Carl", 2)
        aTake(ann, bob)
        now += 24 * HOUR
        val graph = assertNotNull(service.standingsGraph(carl).body)
        assertEquals("2026-12", graph.season)
        val points = assertNotNull(graph.points)
        // Bob's 4 ha for a day beat Ann's 2 ha; Carl (me) has a line too
        assertEquals(listOf(bob.id, ann.id, carl.id), points.lines.map { it.playerId })
        assertTrue(points.lines.all { it.values.size == points.timesMs.size })
        val land = assertNotNull(graph.land)
        assertEquals(
            4.0,
            land.lines
                .first()
                .values
                .last(),
            0.1,
        )
        // A season without points has no graph
        assertNull(
            service
                .standingsGraph(
                    carl,
                    de.gebites.core.score
                        .Season(2026, 10),
                ).body
                ?.points,
        )
    }

    @Test
    fun theTagsChangeWithTheLog() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val (a, _) = aTake(ann, bob)
        val (lon, lat) = at(150.0, 100.0)
        val tag = service.landStoryView(ann, lon, lat).tag
        assertEquals(tag, service.landStoryView(ann, lon, lat).tag)
        assertTrue(service.landStoryView(ann, lon, lat, known = setOf(tag)).notModified)
        // Another point, another player: another tag
        assertNotEquals(tag, service.landStoryView(bob, lon, lat).tag)
        assertNotEquals(tag, service.landStoryView(ann, lon + 0.001, lat).tag)
        val history = service.historyView(ann).tag
        val run = service.runView(ann, a).tag
        assertTrue(service.runView(ann, a, setOf(run)).notModified)
        service.upload(bob, upload(square(3_000.0)))
        assertNotEquals(tag, service.landStoryView(ann, lon, lat).tag)
        assertNotEquals(history, service.historyView(ann).tag)
        assertNotEquals(run, service.runView(ann, a).tag)
        // And the new claim is in the stories at once
        assertEquals(
            3,
            service
                .historyView(ann)
                .body
                ?.marks
                ?.size,
        )
    }
}
