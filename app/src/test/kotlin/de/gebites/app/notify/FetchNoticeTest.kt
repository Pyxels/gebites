package de.gebites.app.notify

import de.gebites.app.imports.FetchedActivity
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.ServerFetch
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.openSquare
import de.gebites.app.run.rectClaim
import de.gebites.app.sync.ServerRuns
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.VisitMark
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.MyUnclaimedRunDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.VersionDto
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.territory.World
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FetchNoticeTest {
    private val now = 3_000L
    private val none = stateOf(emptyList())

    private fun stateOf(claims: List<ClaimDto>): ClaimState {
        val w = World.replay(claims)
        return ClaimState(claims, w.territory.snapshot(), w.effects, w.timeline, 1)
    }

    private fun exercise(
        id: String,
        outcome: String,
        runId: String? = null,
        untilMs: Long = now + 1,
    ) = FetchedActivity(
        id,
        1,
        2,
        "RUNNING",
        outcome,
        runId,
        distanceM = 5_200.0,
        kmh = 24,
        overlapRunId = "mine",
        importUntilMs = untilMs,
    )

    private fun polar(vararg exercises: FetchedActivity) =
        ServerFetch(ImportSource.Polar, offered = true, connected = true, activities = exercises.toList())

    private fun notices(
        state: ServerFetch,
        data: SyncData,
        claims: ClaimState = none,
        onPhone: Set<String> = emptySet(),
    ) = fetchNotices(state, claims, data, "p1", now, { it in onPhone }) { if (it == "mine") 7L else null }

    private val nothingTold = SyncData(players = listOf(PlayerDto("p2", "Bob", 1)), notifiedPolarIds = emptySet())

    @Test
    fun theFirstLookTellsNothingAndLaterOnesOnlyWhatIsNew() {
        val first = polar(exercise("a", FetchOutcomes.IMPORTED, "r1"), exercise("n", FetchOutcomes.NO_GPS))
        val baseline = notices(first, SyncData())
        assertEquals(FetchNotices(toldAfter = setOf("a")), baseline)
        val later = polar(*first.activities.toTypedArray(), exercise("b", FetchOutcomes.IMPORTED, "r2"))
        val next = notices(later, SyncData(notifiedPolarIds = baseline.toldAfter))
        assertEquals(listOf("r2"), next.imported.map { it.runId })
        assertEquals(setOf("a", "b"), next.toldAfter)
        // Told once
        val again = notices(later, SyncData(notifiedPolarIds = next.toldAfter))
        assertTrue(again.imported.isEmpty() && again.skipped.isEmpty())
        // Not connected yet: the first run after connecting is news
        assertEquals(emptySet(), notices(ServerFetch(ImportSource.Polar, offered = true), SyncData()).toldAfter)
    }

    @Test
    fun whatWasToldStaysToldWhenTheAccessGoesAndComesBack() {
        val state = polar(exercise("a", FetchOutcomes.IMPORTED, "r1"))
        val told = notices(state, nothingTold).toldAfter
        val gone = notices(ServerFetch(ImportSource.Polar, offered = true), SyncData(notifiedPolarIds = told)).toldAfter
        // Connected again, before the first check: nothing listed yet
        val back = notices(polar(), SyncData(notifiedPolarIds = gone)).toldAfter
        assertEquals(emptyList(), notices(state, SyncData(notifiedPolarIds = back)).imported)
        // The oldest go first, what is listed never
        val many = (1..300).mapTo(LinkedHashSet()) { "old$it" }
        val kept = notices(state, SyncData(notifiedPolarIds = many)).toldAfter
        assertEquals(200, kept.size)
        assertTrue("a" in kept && "old300" in kept && "old1" !in kept)
    }

    @Test
    fun aRunThisPhoneImportedItselfIsNoNews() {
        val state = polar(exercise("a", FetchOutcomes.IMPORTED, "r1"), exercise("b", FetchOutcomes.IMPORTED, "r2"))
        val told = notices(state, nothingTold, onPhone = setOf("r1"))
        assertEquals(listOf("r2"), told.imported.map { it.runId })
        assertEquals(setOf("a", "b"), told.toldAfter)
    }

    @Test
    fun whatThisPhonesOwnGarminCheckFoundIsNotToldAgainFromTheServer() {
        val server = polar(exercise("7", FetchOutcomes.SKIPPED_FAST)).copy(source = ImportSource.Garmin)
        val data = nothingTold.withTold(ImportSource.Garmin, emptySet())
        assertEquals(1, notices(server, data).skipped.size)
        val told = data.withPhoneGarminTold(listOf("7"))
        assertEquals(emptyList(), notices(server, told).skipped)
        assertTrue(told.withPhoneGarminTold(listOf("7")) === told)
        // Nothing found, no baseline
        assertNull(nothingTold.withPhoneGarminTold(emptyList()).notifiedGarminIds)
        // The key moves: a look between, while the server lists nothing yet, keeps what the phone told
        val phone = nothingTold.withPhoneGarminTold(listOf("7"))
        val between = notices(ServerFetch(ImportSource.Garmin, offered = true), phone).toldAfter
        assertEquals(emptyList(), notices(server, phone.withTold(ImportSource.Garmin, between)).skipped)
    }

    @Test
    fun anImportSaysWhatItsClaimDid() {
        val own = claimOf(2, runId = "r1")
        val claims = stateOf(listOf(rectClaim(1, 0.0, 0.0, 200.0, 200.0, playerId = "p2"), own))
        val state = polar(exercise("a", FetchOutcomes.IMPORTED, "r1"))
        val notice = notices(state, nothingTold, claims).imported.single()
        assertEquals(ImportSource.Polar, notice.source)
        assertEquals("Bob", notice.takenFrom)
        assertNotNull(notice.claimM2)
        assertEquals(false, notice.noLoop)
        // The map showed it before the app was left
        val seen = nothingTold.copy(visit = VisitMark(atMs = 1, claimSeq = 2))
        assertTrue(notices(state, seen, claims).imported.isEmpty())
        // The sync brought no claim: no loop
        val plain = notices(state, nothingTold).imported.single()
        assertTrue(plain.noLoop)
        assertNull(plain.claimM2)
        // Closed by hand since
        val closed = stateOf(listOf(rectClaim(2, 0.0, 0.0, 200.0, 200.0, runId = "r1", closing = true)))
        assertEquals(false, notices(state, nothingTold, closed).imported.single().noLoop)
    }

    @Test
    fun garminKeepsItsOwnTold() {
        val state = polar(exercise("a", FetchOutcomes.IMPORTED, "r1")).copy(source = ImportSource.Garmin)
        // Told of Polar's "a", not of Garmin's: no baseline for it yet
        assertEquals(FetchNotices(toldAfter = setOf("a")), notices(state, nothingTold))
        val data = nothingTold.withTold(ImportSource.Garmin, emptySet())
        assertTrue(hasNewImports(state, data))
        assertEquals(ImportSource.Garmin, notices(state, data).imported.single().source)
        assertEquals(false, hasNewImports(state, data.withTold(ImportSource.Garmin, setOf("a"))))
    }

    @Test
    fun aRunThatLeftItsLoopOpenOffersToCloseIt() {
        val state = polar(exercise("a", FetchOutcomes.IMPORTED, "r1"))
        // Not listed yet: only the Import screen knows it
        assertEquals(NoticeTarget.Import, notices(state, nothingTold).imported.single().opens)
        val listed = ServerRuns(unclaimed = listOf(MyUnclaimedRunDto("r1", 1, 2, 2, true, "polar")))
        val data = nothingTold.copy(serverRuns = listed, serverVersion = VersionDto("0.17.0", "0.1.0"))
        val notice = notices(state, data).imported.single()
        assertEquals(NoticeTarget.ServerRun, notice.opens)
        val track = RunTrackDto("r1", "p1", 1, 2, openSquare())
        val open = notice.withOpenLoop(none, data, now) { track }
        assertEquals(91.0, assertNotNull(open.openLoop).lineM, 3.0)
        // No answer, or a server that closes none: as it was
        assertEquals(notice, notice.withOpenLoop(none, data, now) { null })
        val old = data.copy(serverVersion = null)
        assertEquals(notice, notice.withOpenLoop(none, old, now) { error("not asked") })
        // Closed since
        val closed = stateOf(listOf(rectClaim(2, 0.0, 0.0, 200.0, 200.0, runId = "r1", closing = true)))
        assertEquals(notice, notice.withOpenLoop(closed, data, now) { error("not asked") })
    }

    @Test
    fun aSkipSaysWhyUntilItIsTooOld() {
        val state =
            polar(
                exercise("ride", FetchOutcomes.SKIPPED_FAST),
                exercise("twice", FetchOutcomes.SKIPPED_DUPLICATE),
                exercise("late", FetchOutcomes.SKIPPED_FAST, untilMs = now),
            )
        val skipped = notices(state, nothingTold).skipped
        assertEquals(listOf("ride" to true, "twice" to false), skipped.map { it.activityId to it.ride })
        assertEquals(listOf<Long?>(7L, 7L), skipped.map { it.overlapStartMs })
        // Imported by hand later: told already
        val byHand = polar(exercise("ride", FetchOutcomes.IMPORTED, "r1"))
        assertTrue(notices(byHand, nothingTold.copy(notifiedPolarIds = setOf("ride"))).imported.isEmpty())
    }
}
