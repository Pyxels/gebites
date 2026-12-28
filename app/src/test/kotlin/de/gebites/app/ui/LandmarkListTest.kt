package de.gebites.app.ui

import androidx.compose.ui.graphics.Color
import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.run.RunMeta
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.ProposeOutcome
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.VoteOutcome
import de.gebites.core.PlayerPalette
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.Landmarks
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val proj = LocalProjection(50.1, 8.6)
private const val DAY = 24 * 60 * 60 * 1000L
private val listOwners =
    Owners(listOf(PlayerDto("p2", "Lena", 1), PlayerDto("p3", "Max", 2)), PlayerDto("p1", "Dana", 0))

/** A proposal [xM] metres east of the test origin by [by] at [at], with [votes]. */
private fun proposal(
    id: String,
    by: String = "p2",
    at: Long = DAY,
    votes: List<LandmarkVoteDto> = emptyList(),
    xM: Double = 0.0,
) = LandmarkDto(id, "Landmark $id", "tower", proj.lon(xM), proj.lat(0.0), by, at, votes)

private fun yes(
    by: String,
    at: Long = DAY + 1,
) = LandmarkVoteDto(by, true, at)

private fun no(
    by: String,
    at: Long = DAY + 1,
) = LandmarkVoteDto(by, false, at)

/** An approved landmark as the map shows it, [xM] metres east, held by [holder] (null: nobody). */
private fun shown(
    id: String,
    xM: Double,
    holder: String? = null,
) = LandmarkUi(
    id,
    "Landmark $id",
    "tower",
    proj.lon(xM),
    proj.lat(0.0),
    listOwners.resolve("p2"),
    holder?.let { listOwners.resolveGroup(OwnerSet.solo(it)) },
    holder?.let { 1_000L },
)

class LandmarkListTest {
    private val now = 3 * DAY

    // Which proposals need my vote: the badge

    @Test
    fun onlyPendingProposalsOfOthersWithoutMyVoteNeedIt() {
        val all =
            listOf(
                proposal("open"),
                proposal("mine", by = "p1"),
                proposal("voted", votes = listOf(no("p1"))),
                proposal("other-voted", votes = listOf(yes("p3"))),
                proposal("expired", at = now - Landmarks.EXPIRES_AFTER_MS),
                proposal("approved").copy(approvedAtMs = DAY + 2),
            )
        assertEquals(2, needsVoteCount(all, "p1", now))
        assertEquals(0, needsVoteCount(all, null, now))
        // A week after it was proposed, it no longer counts
        assertEquals(0, needsVoteCount(all, "p1", DAY + Landmarks.EXPIRES_AFTER_MS))
    }

    // The sections

    @Test
    fun toVoteHoldsTheOnesWithoutMyVoteFirstThenThoseIVotedOn() {
        val all =
            listOf(
                proposal("late", at = 2 * DAY),
                proposal("early", at = DAY, votes = listOf(yes("p3"))),
                proposal("voted", at = DAY / 2, votes = listOf(yes("p1"), yes("p2"))),
                proposal("mine", by = "p1"),
            )
        val ui = buildLandmarksUi(all, emptyList(), listOwners, "p1", now, sending = setOf("late"))
        assertEquals(listOf("early", "late", "voted"), ui.toVote.map { it.id })
        assertEquals(listOf("early", "late"), ui.needsVote.map { it.id })
        assertEquals(listOf("voted"), ui.voted.map { it.id })
        val early = ui.toVote.first()
        assertEquals("Lena", early.proposer.name)
        assertEquals(1, early.approvals)
        assertEquals(DAY + Landmarks.EXPIRES_AFTER_MS, early.expiresAtMs)
        assertNull(early.myVote)
        assertTrue(ui.toVote[1].sending)
        // The proposer's own vote never counts as an approval
        val voted = ui.voted.single()
        assertEquals(true, voted.myVote)
        assertEquals(1, voted.approvals)
    }

    @Test
    fun myPendingProposalsAreOpenAndMyEndedOnesAreThoseOfTheLastThirtyDays() {
        val expiredAt = { p: LandmarkDto -> Landmarks.expiresAtMs(p) }
        val pending = proposal("pending", by = "p1", at = now - DAY, votes = listOf(yes("p2"), no("p3")))
        val newer = proposal("newer", by = "p1", at = now - DAY / 2)
        val recent = proposal("recent", by = "p1", at = now - Landmarks.EXPIRES_AFTER_MS - DAY)
        val older = proposal("older", by = "p1", at = now - Landmarks.EXPIRES_AFTER_MS - 3 * DAY)
        val gone = proposal("gone", by = "p1", at = now - Landmarks.EXPIRES_AFTER_MS - Landmarks.ENDED_SHOWN_MS)
        val rejected =
            proposal("rejected", by = "p1", at = now - 3 * DAY, votes = listOf(no("p2"), no("p3")))
                .copy(rejectedAtMs = now - 2 * DAY)
        val rejectedLong =
            proposal("rejected-long", by = "p1", at = now - 40 * DAY).copy(rejectedAtMs = now - 31 * DAY)
        val all = listOf(older, gone, recent, newer, pending, rejected, rejectedLong)
        val ui = buildLandmarksUi(all, emptyList(), listOwners, "p1", now)
        // Pending: expiring first, with approvals and rejections
        assertEquals(listOf("pending", "newer"), ui.mine.map { it.id })
        assertEquals(1, ui.mine[0].approvals)
        assertEquals(1, ui.mine[0].rejections)
        assertFalse(ui.mine[0].ended)
        // Ended: the latest end first, rejected ones as expired ones
        assertEquals(listOf("recent", "rejected", "older"), ui.ended.map { it.id })
        assertTrue(ui.ended[0].expired)
        assertTrue(ui.ended[1].rejected && !ui.ended[1].expired)
        assertTrue(ui.ended.all { it.ended && it.mine })
        assertTrue(expiredAt(recent) > expiredAt(older))
        // None of mine to vote on
        assertTrue(ui.toVote.isEmpty())
    }

    @Test
    fun aRejectedProposalOfOthersIsNotListed() {
        val rejected = proposal("rejected", votes = listOf(no("p1"), no("p3"))).copy(rejectedAtMs = now - 1)
        val ui = buildLandmarksUi(listOf(rejected, proposal("open")), emptyList(), listOwners, "p1", now)
        assertEquals(listOf("open"), ui.toVote.map { it.id })
        assertTrue(ui.ended.isEmpty())
        assertNull(ui.pending("rejected"))
        assertEquals(0, ui.toVote.single().rejections)
    }

    @Test
    fun aPendingProposalIsFoundByItsIdMineOrNot() {
        val all =
            listOf(
                proposal("open"),
                proposal("voted", votes = listOf(no("p1"))),
                proposal("mine", by = "p1"),
                proposal("mine-expired", by = "p1", at = now - Landmarks.EXPIRES_AFTER_MS - DAY),
                proposal("approved").copy(approvedAtMs = DAY + 2),
            )
        val ui = buildLandmarksUi(all, listOf(shown("approved", 0.0)), listOwners, "p1", now)
        assertEquals(false, ui.pending("open")?.mine)
        assertEquals(false, ui.pending("voted")?.myVote)
        assertEquals(true, ui.pending("mine")?.mine)
        // Expired ones of mine are listed, but not pending; approved landmarks and unknown ids neither
        assertTrue(ui.ended.any { it.id == "mine-expired" && it.expired && it.mine })
        assertNull(ui.pending("mine-expired"))
        assertNull(ui.pending("approved"))
        assertNull(ui.pending("nope"))
    }

    @Test
    fun withoutTheMapsCentreTheNearestAreCountedFromWhereMyNewestRunEnded() {
        val old = RunMeta("old", 0, 9_000, 100.0, pointCount = 2, endLon = 8.1, endLat = 50.1)
        val newest = RunMeta("newest", 5_000, 20_000, 100.0, pointCount = 2, endLon = 8.7, endLat = 50.7)
        assertEquals(8.7 to 50.7, newestRunEnd(listOf(newest, old)))
        assertEquals(8.1 to 50.1, newestRunEnd(listOf(old)))
        assertNull(newestRunEnd(emptyList()))
        // The newest run has no points: nowhere to count from (not from an older run)
        assertNull(newestRunEnd(listOf(old, RunMeta("empty", 30_000, 40_000, 0.0))))
        // As the store makes the meta: the run's last point
        val run = runOf("r", squareLoop())
        assertEquals(run.points.last().lon to run.points.last().lat, newestRunEnd(listOf(RunMeta.of(run))))
    }

    @Test
    fun approvedLandmarksIHoldComeFirstThenTheNearest() {
        val far = shown("far", 5_000.0)
        val near = shown("near", 500.0, holder = "p2")
        val mineFar = shown("mine-far", 9_000.0, holder = "p1")
        val mineNear = shown("mine-near", 100.0, holder = "p1")
        val here = proj.lon(0.0) to proj.lat(0.0)
        val ui = buildLandmarksUi(emptyList(), listOf(far, near, mineFar, mineNear), listOwners, "p1", now, here)
        assertEquals(listOf("mine-near", "mine-far", "near", "far"), ui.approved.map { it.id })
        // From the other end the order turns, mine still first
        val there = proj.lon(10_000.0) to proj.lat(0.0)
        val back = buildLandmarksUi(emptyList(), listOf(far, near, mineFar, mineNear), listOwners, "p1", now, there)
        assertEquals(listOf("mine-far", "mine-near", "far", "near"), back.approved.map { it.id })
        // Without a place: by name
        val named = buildLandmarksUi(emptyList(), listOf(near, far), listOwners, "p1", now)
        assertEquals(listOf("far", "near"), named.approved.map { it.id })
    }

    @Test
    fun withoutAnIdentityTheScreenIsEmpty() {
        val ui = buildLandmarksUi(listOf(proposal("a")), listOf(shown("b", 0.0)), listOwners, null, now)
        assertEquals(LandmarksUi(nowMs = now), ui)
    }

    @Test
    fun theTimeLeftIsInDaysRoundedUpThenInHours() {
        assertEquals(TimeLeft.Days(7), TimeLeft.of(7 * DAY, 0))
        assertEquals(TimeLeft.Days(5), TimeLeft.of(4 * DAY + 1, 0))
        assertEquals(TimeLeft.Days(1), TimeLeft.of(DAY, 0))
        assertEquals(TimeLeft.Hours(3), TimeLeft.of(2 * 60 * 60_000L + 1, 0))
        assertEquals(TimeLeft.Hours(1), TimeLeft.of(0, 0))
    }

    // Answers over the synced landmarks

    @Test
    fun anAnswerShowsUntilASyncBringsMyVoteOrTheApproval() {
        val synced = proposal("a")
        val answer = synced.copy(votes = listOf(no("p1", at = 5_000)))
        assertEquals(listOf(answer), withAnswers(listOf(synced), mapOf("a" to answer), "p1"))
        assertEquals(emptySet(), staleAnswers(listOf(synced), mapOf("a" to answer), "p1"))
        // An older vote of mine in the sync (it ran before the vote) keeps the answer
        val before = synced.copy(votes = listOf(yes("p1", at = 4_000)))
        assertEquals(listOf(answer), withAnswers(listOf(before), mapOf("a" to answer), "p1"))
        // The sync has it: the answer goes
        val after = synced.copy(votes = listOf(no("p1", at = 5_000)))
        assertEquals(setOf("a"), staleAnswers(listOf(after), mapOf("a" to answer), "p1"))
        // Approved meanwhile, or gone
        val approved = synced.copy(approvedAtMs = 6_000)
        assertEquals(listOf(approved), withAnswers(listOf(approved), mapOf("a" to answer), "p1"))
        assertEquals(setOf("a"), staleAnswers(emptyList(), mapOf("a" to answer), "p1"))
    }

    // The controller: votes, a tap on a landmark and Propose

    private class Harness(
        val scope: CoroutineScope,
        val list: LandmarkListController,
        val syncData: MutableStateFlow<SyncData>,
        val messages: MessageController,
        val landmark: LandmarkViewController,
        val propose: LandmarkProposeController,
        val votes: MutableList<Pair<String, Boolean>>,
        var answer: (String, Boolean) -> VoteOutcome,
        var gate: CompletableDeferred<Unit>?,
        var closed: Int = 0,
    )

    private fun harness(
        landmarks: List<LandmarkDto>,
        block: suspend Harness.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val world = World.replay(emptyList(), checkpoints = CheckpointPolicy())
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
        val identity = MutableStateFlow<Identity?>(Identity("https://example.org", "p1", "t", "Dana", 0))
        val owners = MutableStateFlow(listOwners)
        val messages = MessageController(scope)
        val approved = MutableStateFlow(listOf(shown("l1", 0.0, holder = "p2")))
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
        // As on the Landmarks screen: taps on the map do not count there
        val landmark = LandmarkViewController(approved, { false }, land, player)
        val propose =
            LandmarkProposeController(
                scope,
                syncData,
                approved,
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
                approved,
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
                closeList = { h.closed++ },
            )
        h =
            Harness(
                scope,
                list,
                syncData,
                messages,
                landmark,
                propose,
                mutableListOf(),
                { _, _ -> VoteOutcome.Failed },
                null,
            )
        h.block()
        scope.cancel()
    }

    private suspend fun Harness.ui(until: (LandmarksUi) -> Boolean): LandmarksUi =
        withTimeout(10_000) { list.ui.first(until) }

    private suspend fun Harness.message(until: (UiMessage?) -> Boolean): UiMessage? =
        withTimeout(10_000) { messages.message.first(until) }

    @Test
    fun aVoteShowsAtOnceAndCanBeChanged() =
        harness(listOf(proposal("a", votes = listOf(yes("p3"))))) {
            assertEquals(1, withTimeout(10_000) { list.needsVote.first { it == 1 } })
            gate = CompletableDeferred()
            answer = { id, y ->
                VoteOutcome.Ok(proposal(id, votes = listOf(yes("p3"), LandmarkVoteDto("p1", y, now + votes.size))))
            }
            list.vote("a", false)
            assertTrue(ui { it.toVote.singleOrNull()?.sending == true }.toVote.single().sending)
            // A second tap while it is on its way does nothing
            list.vote("a", true)
            gate?.complete(Unit)
            val voted = ui { it.voted.isNotEmpty() && !it.voted.single().sending }.voted.single()
            assertEquals(false, voted.myVote)
            assertEquals(0, withTimeout(10_000) { list.needsVote.first { it == 0 } })
            // Changed: still pending (not the second yes here), the card says so
            gate = null
            list.vote("a", true)
            assertEquals(true, ui { it.voted.singleOrNull()?.myVote == true }.voted.single().myVote)
            assertEquals(listOf("a" to false, "a" to true), votes)
            assertNull(messages.message.value)
        }

    @Test
    fun theDecidingYesApprovesAndSaysSo() =
        harness(listOf(proposal("a", votes = listOf(yes("p3"))))) {
            answer = { id, _ ->
                VoteOutcome.Ok(proposal(id, votes = listOf(yes("p3"), yes("p1"))).copy(approvedAtMs = now))
            }
            list.vote("a", true)
            assertEquals(UiMessage.LandmarkApproved, message { it != null })
            // It leaves the section: approved now
            assertTrue(ui { it.toVote.isEmpty() }.toVote.isEmpty())
        }

    @Test
    fun theDecidingNoRejectsAndSaysSo() =
        harness(listOf(proposal("a", votes = listOf(no("p3"))))) {
            answer = { id, _ ->
                VoteOutcome.Ok(proposal(id, votes = listOf(no("p3"), no("p1"))).copy(rejectedAtMs = now))
            }
            list.vote("a", false)
            assertEquals(UiMessage.LandmarkRejected, message { it != null })
            // It leaves the section: rejected now, and not mine to see among my past proposals
            val after = ui { it.toVote.isEmpty() }
            assertTrue(after.toVote.isEmpty() && after.ended.isEmpty())
        }

    @Test
    fun eachRefusalOfflineAndAFailureSayWhy() =
        harness(listOf(proposal("a"))) {
            for (code in listOf(
                LandmarkRefusals.NOT_PENDING,
                LandmarkRefusals.OWN_PROPOSAL,
                LandmarkRefusals.NO_LANDMARK,
            )) {
                answer = { _, _ -> VoteOutcome.Refused(code) }
                list.vote("a", true)
                assertEquals(UiMessage.LandmarkVoteRefused(code), message { it == UiMessage.LandmarkVoteRefused(code) })
            }
            answer = { _, _ -> VoteOutcome.Offline }
            list.vote("a", true)
            assertEquals(UiMessage.LandmarkVoteOffline, message { it == UiMessage.LandmarkVoteOffline })
            answer = { _, _ -> VoteOutcome.Failed }
            list.vote("a", false)
            assertEquals(UiMessage.LandmarkVoteFailed, message { it == UiMessage.LandmarkVoteFailed })
            // Nothing changed here: it still needs my vote
            val left = ui { it.toVote.isNotEmpty() && it.toVote.none { p -> p.sending } }
            assertNull(left.needsVote.single().myVote)
        }

    @Test
    fun aLandmarkInTheListReturnsToTheMapFramedWithItsCard() =
        harness(emptyList()) {
            list.openLandmark("l1")
            assertEquals(1, closed)
            assertTrue(landmark.isOpen)
            assertEquals("l1", withTimeout(10_000) { landmark.view.first { it != null } }?.id)
            val frame = assertNotNull(landmark.frame.value)
            val (w, s, e, n) = frame.bounds
            assertTrue(w < proj.lon(0.0) && proj.lon(0.0) < e && s < proj.lat(0.0) && proj.lat(0.0) < n)
            // Again: a new key, so it frames again
            list.openLandmark("l1")
            assertTrue(frame.key != landmark.frame.value?.key)
            // Closing the card forgets the frame
            landmark.close()
            assertNull(landmark.frame.value)
        }

    @Test
    fun proposeReturnsToTheMapInPickingModeUnlessAtTheLimit() =
        harness((1..3).map { proposal("m$it", by = "p1", at = now - DAY, xM = 1_000.0 * it) }) {
            list.propose()
            assertEquals(0, closed)
            assertFalse(propose.isPicking)
            assertEquals(UiMessage.LandmarkLimit, messages.message.value)
            syncData.value = SyncData()
            list.propose()
            assertEquals(1, closed)
            assertTrue(propose.isPicking)
        }

    @Test
    fun theButtonsDoNotComeBackBetweenSendingAndTheAnswer() =
        harness(listOf(proposal("a"))) {
            answer = { id, _ -> VoteOutcome.Ok(proposal(id, votes = listOf(no("p1", at = now)))) }
            val seen = mutableListOf<ProposalUi?>()
            val watch =
                scope.launch(Dispatchers.Unconfined) {
                    list.ui.collect { ui -> seen += ui.toVote.singleOrNull() }
                }
            ui { it.toVote.size == 1 }
            // Hold the answer until the card shows it sending
            gate = CompletableDeferred()
            list.vote("a", false)
            ui { it.toVote.singleOrNull()?.sending == true }
            gate?.complete(Unit)
            ui { it.voted.singleOrNull()?.let { p -> !p.sending } == true }
            watch.cancel()
            // Never unvoted and not sending once it was sending
            val from = seen.indexOfFirst { it?.sending == true }
            assertTrue(from >= 0)
            assertTrue(seen.drop(from).none { it != null && it.myVote == null && !it.sending })
        }

    @Test
    fun aSyncThatPulledBeforeTheVoteKeepsTheAnswer() =
        harness(listOf(proposal("a", votes = listOf(yes("p3"))))) {
            answer = { id, _ -> VoteOutcome.Ok(proposal(id, votes = listOf(yes("p3"), no("p1", at = now)))) }
            list.vote("a", false)
            ui { it.voted.isNotEmpty() }
            // The sync pulled before the vote reached the server and finishes now: its list lacks my vote
            syncData.value = SyncData(landmarks = listOf(proposal("a", votes = listOf(yes("p3"), yes("p2", at = 7)))))
            val after = ui { s -> s.toVote.singleOrNull()?.let { it.myVote != null } == true }
            assertEquals(false, after.voted.single().myVote)
            // The next sync has it: the synced one shows
            syncData.value =
                SyncData(landmarks = listOf(proposal("a", votes = listOf(yes("p3"), yes("p1", at = now + 1)))))
            assertEquals(true, ui { it.voted.singleOrNull()?.myVote == true }.voted.single().myVote)
        }

    @Test
    fun `a holder's name shows in their colour only where it reads on white`() {
        val reads = PlayerPalette.colors.filter { readsOnWhite(Color(it.base)) }.map { it.name }
        assertEquals(listOf("blue", "teal", "rose", "violet", "slate", "brown"), reads)
    }
}
