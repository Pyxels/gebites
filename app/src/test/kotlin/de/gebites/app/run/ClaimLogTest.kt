package de.gebites.app.run

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.geo.MAX_CLAIM_POLYGONS
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ClaimLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 5_000L

    private fun log() = ClaimLog(tmp.root) { now }

    @Test
    fun appendPersistsAndReloads() {
        val log = log()
        assertEquals(0, log.lastSeq)
        log.append(listOf(claimOf(1), claimOf(2, squareLoop(50.2), playerId = "p2")))
        assertEquals(2, log.lastSeq)
        val state = log.state.value
        assertEquals(40_000.0, state.territory.areaM2("p1"), 400.0)
        assertEquals(listOf(1L, 2L), state.effects.keys.toList())
        val reloaded = log().also { it.load() }
        assertEquals(state.claims, reloaded.state.value.claims)
        assertEquals(2, reloaded.lastSeq)
        assertEquals(
            state.territory.areaM2("p2"),
            reloaded.state.value.territory
                .areaM2("p2"),
            1e-6,
        )
    }

    @Test
    fun closingClaimsAreKeptAndFoundByRun() {
        val own = claimOf(1, runId = "a")
        val closing = rectClaim(2, 300.0, 0.0, 500.0, 200.0, runId = "a", closing = true)
        log().append(listOf(own, closing, claimOf(3, squareLoop(lat0 = 50.2), runId = "b")))
        // Read back from the file, the marker included
        val state = log().also { it.load() }.state.value
        assertEquals(mapOf("a" to closing), state.closingByRun)
        assertTrue(state.claimsBySeq.getValue(2).closing)
        assertFalse(state.claimsBySeq.getValue(1).closing)
    }

    @Test
    fun approvedLandmarksReplayTheLog() {
        val p = LocalProjection(50.1, 8.6)
        var approved = emptyList<LandmarkPoint>()
        val log = ClaimLog(tmp.root, { approved }) { now }
        log.append(listOf(claimOf(1)))
        assertTrue(
            log.state.value.timeline
                .all { it.bonusM2.isEmpty() },
        )
        // A landmark in the middle of p1's square, approved after the claim
        approved = listOf(LandmarkPoint("l1", p.lon(100.0), p.lat(100.0), 2_000))
        log.refreshLandmarks()
        val state = log.state.value
        assertEquals(listOf(1_000L, 2_000L), state.timeline.map { it.tMs })
        assertEquals(mapOf("p1" to LANDMARK_M2), state.timeline.last().bonusM2)
        // Its holder for the map, since the approval (p1 held the point before)
        assertEquals(LandmarkHolder(OwnerSet.solo("p1"), 2_000), state.landmarkHolders["l1"])
        assertEquals(setOf("l1"), state.landmarkIds)
        // The same landmarks again change nothing
        log.refreshLandmarks()
        assertEquals(state.version, log.state.value.version)
        // Loaded with them from the start
        val reloaded = ClaimLog(tmp.root, { approved }) { now }.also { it.load() }
        assertEquals(state.timeline, reloaded.state.value.timeline)
    }

    @Test
    fun aReplayThatFailsIsTriedAgainAtTheNextRefresh() {
        val p = LocalProjection(50.1, 8.6)
        var approved = emptyList<LandmarkPoint>()
        var failNext = false
        val log =
            ClaimLog(
                tmp.root,
                { approved },
                { c, l, points ->
                    if (failNext) {
                        failNext = false
                        throw IllegalStateException("cannot replay")
                    }
                    World.replay(c, l, CheckpointPolicy(), points)
                },
            ) { now }
        log.append(listOf(claimOf(1)))
        approved = listOf(LandmarkPoint("l1", p.lon(100.0), p.lat(100.0), 2_000))
        // The sync that brings the approval fails in the replay: nothing changes
        failNext = true
        assertFailsWith<IllegalStateException> { log.refreshLandmarks() }
        assertTrue(
            log.state.value.landmarkIds
                .isEmpty(),
        )
        // The next sync replays with it
        log.refreshLandmarks()
        assertEquals(setOf("l1"), log.state.value.landmarkIds)
        assertEquals(
            mapOf("p1" to LANDMARK_M2),
            log.state.value.timeline
                .last()
                .bonusM2,
        )
    }

    @Test
    fun linkEventsAndANewApprovalReplayOnce() {
        val p = LocalProjection(50.1, 8.6)
        var approved = emptyList<LandmarkPoint>()
        val log = ClaimLog(tmp.root, { approved }) { now }
        log.append(listOf(claimOf(1), claimOf(2, squareLoop(50.2), playerId = "p2")))
        approved = listOf(LandmarkPoint("l1", p.lon(100.0), p.lat(100.0), 5_000))
        val before = log.state.value.version
        // A sync that stores the landmarks, then brings a link event, then refreshes
        log.addLinkEvents(listOf(LinkEventDto(1, "void", 2, null, "p2", 4_000)))
        log.refreshLandmarks()
        assertEquals(before + 1, log.state.value.version)
        assertEquals(
            mapOf("p1" to LANDMARK_M2),
            log.state.value.timeline
                .last()
                .bonusM2,
        )
    }

    @Test
    fun oldOrDuplicateSeqIsIgnored() {
        val log = log()
        log.append(listOf(claimOf(1), claimOf(2, squareLoop(50.2))))
        val version = log.state.value.version
        log.append(listOf(claimOf(1), claimOf(2, squareLoop(50.2))))
        assertEquals(version, log.state.value.version)
        log.append(listOf(claimOf(2, squareLoop(50.2)), claimOf(3, squareLoop(50.3))))
        assertEquals(
            listOf(1L, 2L, 3L),
            log.state.value.claims
                .map { it.seq },
        )
    }

    @Test
    fun pagesPublishedOnceShowOnlyWhenAllAreIn() {
        val log = log()
        val version = log.state.value.version
        log.publishingOnce {
            log.append(listOf(claimOf(1)))
            log.append(listOf(claimOf(2, squareLoop(50.2))))
            // Held, though the log has them
            assertEquals(2, log.lastSeq)
            assertTrue(
                log.state.value.claims
                    .isEmpty(),
            )
        }
        assertEquals(
            listOf(1L, 2L),
            log.state.value.claims
                .map { it.seq },
        )
        assertEquals(version + 1, log.state.value.version)
        // Nothing new: nothing published
        log.publishingOnce { log.append(listOf(claimOf(2, squareLoop(50.2)))) }
        assertEquals(version + 1, log.state.value.version)
        // A page that fails still publishes what came before it
        assertFailsWith<IOException> {
            log.publishingOnce {
                log.append(listOf(claimOf(3, squareLoop(50.3))))
                throw IOException("network")
            }
        }
        assertEquals(
            3L,
            log.state.value.claims
                .last()
                .seq,
        )
    }

    @Test
    fun nestedBlocksPublishOnlyAtTheOutermostEnd() {
        val log = log()
        val version = log.state.value.version
        log.publishingOnce {
            log.publishingOnce { log.append(listOf(claimOf(1))) }
            // The inner end published nothing
            assertEquals(version, log.state.value.version)
            log.append(listOf(claimOf(2, squareLoop(50.2))))
        }
        assertEquals(version + 1, log.state.value.version)
        assertEquals(
            listOf(1L, 2L),
            log.state.value.claims
                .map { it.seq },
        )
    }

    @Test
    fun emptyPageWritesNothing() {
        val log = log()
        log.append(emptyList())
        assertFalse(File(tmp.root, "claims.json").exists())
    }

    @Test
    fun resetWithBackupKeepsTheSoloLog() {
        val log = log()
        log.append(listOf(claimOf(1, playerId = "local")))
        log.reset(backup = true)
        assertTrue(File(tmp.root, "claims-solo-5000.json").isFile)
        assertFalse(File(tmp.root, "claims.json").exists())
        assertTrue(
            log.state.value.claims
                .isEmpty(),
        )
        assertEquals(0, log.lastSeq)
        // The server's seq 1 is new again
        log.append(listOf(claimOf(1)))
        assertEquals(1, log.state.value.claims.size)
    }

    @Test
    fun resetWithoutBackupDeletes() {
        val log = log()
        log.append(listOf(claimOf(1)))
        log.reset(backup = false)
        assertTrue(
            tmp.root
                .list()
                .orEmpty()
                .none { it.startsWith("claims") },
        )
        assertTrue(
            log.state.value.territory.byOwner
                .isEmpty(),
        )
    }

    @Test
    fun corruptFileIsSetAside() {
        File(tmp.root, "claims.json").writeText("[{\"seq\": broken")
        val log = log()
        log.load()
        assertTrue(
            log.state.value.claims
                .isEmpty(),
        )
        assertTrue(File(tmp.root, "claims.json.corrupt-5000").isFile)
        log.append(listOf(claimOf(1)))
        assertEquals(
            1,
            log.state.value.claims
                .single()
                .seq,
        )
    }

    @Test
    fun logThatDoesNotReplayIsSetAside() {
        val log = log()
        log.append(listOf(claimOf(1)))
        val file = File(tmp.root, "claims.json")
        // Two claims with the same seq: valid JSON, but replay rejects it
        val text = file.readText()
        file.writeText("[" + text.trim().removePrefix("[").removeSuffix("]") + "," + text.trim().removePrefix("["))
        val reloaded = log()
        reloaded.load()
        assertTrue(
            reloaded.state.value.claims
                .isEmpty(),
        )
        assertTrue(File(tmp.root, "claims.json.corrupt-5000").isFile)
        assertEquals(0, reloaded.lastSeq)
    }

    /** A claim core refuses to apply: more polygons than a claim may have. */
    private fun unreplayable(seq: Long) =
        ClaimDto(seq, "p2", "r$seq", seq * 1_000, List(MAX_CLAIM_POLYGONS + 1) { emptyList() })

    /** The files set aside under the test directory. */
    private fun setAside() =
        tmp.root
            .list()
            .orEmpty()
            .filter { ".corrupt-" in it }
            .sorted()

    /** [state] is what replaying its claims and link events from the start gives. */
    private fun assertReplayOfWhatIsHeld(state: ClaimState) {
        val fresh = World.replay(state.claims, state.links, CheckpointPolicy())
        assertEquals(fresh.territory.areasM2, state.territory.areasM2)
        assertEquals(fresh.territory.byOwner.keys, state.territory.byOwner.keys)
        assertEquals(fresh.effects, state.effects)
        assertEquals(fresh.timeline, state.timeline)
        assertEquals(fresh.groups, state.groups)
    }

    /** A new log on the same files loads [state], and nothing is set aside for it. */
    private fun assertTheFilesHold(state: ClaimState) {
        val reloaded = log().also { it.load() }.state.value
        assertEquals(state.claims, reloaded.claims)
        assertEquals(state.links, reloaded.links)
        assertEquals(state.effects, reloaded.effects)
        assertEquals(state.timeline, reloaded.timeline)
        assertEquals(state.retracted, reloaded.retracted)
        assertEquals(emptyList(), setAside())
    }

    @Test
    fun aClaimThatDoesNotApplyKeepsThoseBeforeItAndIsNeverSkipped() {
        val log = log()
        val good = listOf(claimOf(1), claimOf(2, squareLoop(50.2), playerId = "p2"))
        val later = listOf(claimOf(4, squareLoop(50.3)), claimOf(5, squareLoop(50.4), playerId = "p2"))
        val failure = assertFailsWith<ReplayFailedException> { log.append(good + unreplayable(3) + later) }
        assertTrue("claim 3" in failure.message.orEmpty())
        // Those before it are held, and the next sync asks for the claims after them
        assertEquals(2, log.lastSeq)
        val state = log.state.value
        assertEquals(listOf(1L, 2L), state.claims.map { it.seq })
        assertReplayOfWhatIsHeld(state)
        assertTheFilesHold(state)
        // The same claims again, as the server hands them out: it fails again, and none after it gets in
        assertFailsWith<ReplayFailedException> { log.append(listOf(unreplayable(3)) + later) }
        assertEquals(2, log.lastSeq)
        // Nothing was kept, so nothing is published
        assertSame(state, log.state.value)
        assertTheFilesHold(state)
        // Once the claim applies (an app update that can replay it), the log goes on from there
        log.append(listOf(claimOf(3, squareLoop(50.25))) + later)
        assertEquals(5, log.lastSeq)
        assertReplayOfWhatIsHeld(log.state.value)
        assertTheFilesHold(log.state.value)
    }

    @Test
    fun aClaimThatDoesNotApplyAtTheStartKeepsNothing() {
        val log = log()
        assertFailsWith<ReplayFailedException> { log.append(listOf(unreplayable(1), claimOf(2))) }
        assertEquals(0, log.lastSeq)
        assertEquals(0, log.state.value.version)
        assertFalse(File(tmp.root, "claims.json").exists())
    }

    @Test
    fun aPageThatCannotBeWrittenLeavesTheWorldAsTheFile() {
        val log = log()
        log.append(listOf(claimOf(1)))
        val state = log.state.value
        val page = listOf(claimOf(2, squareLoop(50.2), playerId = "p2"), claimOf(3, playerId = "p2"))
        // A directory where the temporary file goes: the page applies, but cannot be written
        val block = File(tmp.root, "claims.json.tmp").also { it.mkdir() }
        assertFailsWith<IOException> { log.append(page) }
        assertEquals(1, log.lastSeq)
        assertSame(state, log.state.value)
        block.delete()
        assertTheFilesHold(state)
        // The world went back with it: the same page applies again (a world ahead of the file would refuse its seqs)
        log.append(page)
        assertEquals(3, log.lastSeq)
        assertReplayOfWhatIsHeld(log.state.value)
        assertTheFilesHold(log.state.value)
    }

    @Test
    fun linkEventsThatDoNotReplayChangeNothingAndAreTakenLater() {
        var fail = true
        val log =
            ClaimLog(
                tmp.root,
                replay = { c, l, points ->
                    check(!fail) { "cannot replay" }
                    World.replay(c, l, CheckpointPolicy(), points)
                },
            ) { now }
        log.append(listOf(claimOf(1), joint(2, 1, "p2"), claimOf(3, squareLoop(50.2), playerId = "p2")))
        val state = log.state.value
        val claimsFile = File(tmp.root, "claims.json")
        val text = claimsFile.readText()
        // A void, and a retract that would blank claim 3 in the file
        val events = listOf(void(1, 2), LinkEventDto(2, "retract", 3, null, "p2", 9_500))
        assertFailsWith<ReplayFailedException> { log.addLinkEvents(events) }
        assertEquals(0, log.lastLinkSeq)
        assertSame(state, log.state.value)
        assertEquals(text, claimsFile.readText())
        assertFalse(File(tmp.root, "links.json").exists())
        assertTheFilesHold(state)
        // The next sync brings them again
        fail = false
        log.addLinkEvents(events)
        assertEquals(2, log.lastLinkSeq)
        val after = log.state.value
        assertTrue(after.groups.isEmpty())
        assertEquals(setOf(3L), after.retracted)
        assertTrue(after.claimsBySeq.getValue(3).retracted)
        assertReplayOfWhatIsHeld(after)
        assertTheFilesHold(after)
    }

    @Test
    fun linkEventsThatCannotBeWrittenLeaveTheWorldAsTheFiles() {
        val log = log()
        log.append(listOf(claimOf(1), claimOf(2, squareLoop(50.2), playerId = "p2")))
        val retract = listOf(LinkEventDto(1, "retract", 2, null, "p2", 9_000))
        // The claims are written without the deleted run's land, then the events cannot be
        val block = File(tmp.root, "links.json.tmp").also { it.mkdir() }
        assertFailsWith<IOException> { log.addLinkEvents(retract) }
        assertEquals(0, log.lastLinkSeq)
        val state = log.state.value
        assertTrue(state.claimsBySeq.getValue(2).retracted)
        assertEquals(0.0, state.territory.areaM2("p2"))
        assertReplayOfWhatIsHeld(state)
        block.delete()
        assertTheFilesHold(state)
        // The next sync brings the event again
        log.addLinkEvents(retract)
        assertEquals(1, log.lastLinkSeq)
        assertReplayOfWhatIsHeld(log.state.value)
        assertTheFilesHold(log.state.value)
    }

    @Test
    fun onlyTheNewestCopySetAsideIsKept() {
        val claims = File(tmp.root, "claims.json")
        val links = File(tmp.root, "links.json")
        for (start in 1..3) {
            now = 5_000L + start
            claims.writeText("[{\"seq\": broken")
            links.writeText("[{broken")
            log().load()
        }
        assertEquals(listOf("claims.json.corrupt-5003", "links.json.corrupt-5003"), setAside())
        // A log that parses but does not replay, set aside at the next start: again one copy
        now = 6_000
        log().append(listOf(claimOf(1)))
        val text = claims.readText().trim()
        claims.writeText("[" + text.removePrefix("[").removeSuffix("]") + "," + text.removePrefix("["))
        now = 7_000
        log().load()
        assertEquals(listOf("claims.json.corrupt-7000", "links.json.corrupt-5003"), setAside())
    }

    private fun joint(
        seq: Long,
        with: Long,
        playerId: String,
    ) = claimOf(seq, playerId = playerId).copy(jointWith = with, jointKind = "together")

    private fun void(
        seq: Long,
        claimSeq: Long,
    ) = LinkEventDto(seq, "void", claimSeq, null, "p1", 9_000)

    @Test
    fun linkEventsReplayFromTheStartAndPersist() {
        val log = log()
        log.append(listOf(claimOf(1), joint(2, 1, "p2")))
        assertEquals(mapOf(1L to listOf(2L)), log.state.value.groups)
        assertEquals(mapOf(2L to 2_000L), log.state.value.linkedAt)
        assertEquals(
            40_000.0,
            log.state.value.territory
                .areaM2("p1"),
            400.0,
        )
        log.addLinkEvents(listOf(void(1, 2)))
        val state = log.state.value
        assertTrue(state.groups.isEmpty())
        assertEquals(1L, log.lastLinkSeq)
        // Solo from the start: the later claim wins the overlap
        assertTrue(state.territory.areaM2("p1") < 1_000)
        assertEquals(listOf(void(1, 2)), state.links)
        // Again: nothing new
        val version = state.version
        log.addLinkEvents(listOf(void(1, 2)))
        assertEquals(version, log.state.value.version)
        // A fresh log reads both files to the same state
        val reloaded = log().also { it.load() }
        assertEquals(state.links, reloaded.state.value.links)
        assertEquals(state.effects, reloaded.state.value.effects)
        assertEquals(1L, reloaded.lastLinkSeq)
    }

    @Test
    fun theHistoryIsPublishedAndFollowsTheLinkEvents() {
        val log = log()
        log.append(listOf(claimOf(1), joint(2, 1, "p2")))
        val history = log.state.value.history
        assertEquals(2, history.size)
        assertEquals(2L, history.seqAt(1))
        log.addLinkEvents(listOf(void(1, 2)))
        val state = log.state.value
        val replayed = state.history.territoryAt(state.history.size)
        assertEquals(state.territory.byOwner.keys, replayed.byOwner.keys)
        assertEquals(state.territory.areasM2, replayed.areasM2)
        // Solo from the start: the later claim holds the overlap
        val owners = state.history.pointHistory(8.6 + 0.001, 50.1 + 0.0009).map { it.owners.key }
        assertEquals(listOf("p1", "p2"), owners)
        // A reset forgets it
        log.reset(backup = false)
        assertEquals(0, log.state.value.history.size)
    }

    @Test
    fun aJoinEventReplaysTheRunsAsJoint() {
        val log = log()
        // Bob's run was not detected as run together: solo, so it took my overlap
        log.append(listOf(claimOf(1), claimOf(2, playerId = "p2")))
        assertTrue(
            log.state.value.groups
                .isEmpty(),
        )
        assertTrue(
            log.state.value.territory
                .areaM2("p1") < 1_000,
        )
        // Accepted a day later: joint from the start, linked at the join
        log.addLinkEvents(listOf(LinkEventDto(1, "join", 2, 1, "p1", 90_000)))
        val state = log.state.value
        assertEquals(mapOf(1L to listOf(2L)), state.groups)
        assertEquals(90_000L, state.linkedAt[2])
        assertEquals(1L, state.rootOf(2))
        assertEquals(40_000.0, state.territory.areaM2("p1"), 400.0)
        val reloaded = log().also { it.load() }
        assertEquals(state.groups, reloaded.state.value.groups)
    }

    @Test
    fun aLinkEventBeforeItsClaimIsHonoured() {
        val log = log()
        log.append(listOf(claimOf(1)))
        log.addLinkEvents(listOf(void(1, 2)))
        log.append(listOf(joint(2, 1, "p2")))
        assertTrue(
            log.state.value.groups
                .isEmpty(),
        )
        // Also after a reload with no claims held yet
        log.reset(backup = false)
        log.addLinkEvents(listOf(void(1, 2)))
        val fresh = log().also { it.load() }
        fresh.append(listOf(claimOf(1), joint(2, 1, "p2")))
        assertTrue(
            fresh.state.value.groups
                .isEmpty(),
        )
    }

    @Test
    fun resetDeletesTheLinks() {
        val log = log()
        log.append(listOf(claimOf(1), joint(2, 1, "p2")))
        log.addLinkEvents(listOf(void(1, 2)))
        log.reset(backup = false)
        assertFalse(File(tmp.root, "links.json").exists())
        assertEquals(0, log.lastLinkSeq)
        log.append(listOf(claimOf(1)))
        log.addLinkEvents(listOf(void(1, 2)))
        log.reset(backup = true)
        assertFalse(File(tmp.root, "links.json").exists())
        assertTrue(File(tmp.root, "links-solo-5000.json").isFile)
    }

    @Test
    fun aCorruptLinksFileIsSetAside() {
        File(tmp.root, "links.json").writeText("[{broken")
        val log = log()
        log.append(listOf(claimOf(1), joint(2, 1, "p2")))
        assertEquals(0, log.lastLinkSeq)
        assertTrue(File(tmp.root, "links.json.corrupt-5000").isFile)
        assertEquals(mapOf(1L to listOf(2L)), log.state.value.groups)
    }

    @Test
    fun anOldClaimsFileLoads() {
        // Written before joint runs: no link keys, no links.json
        val log = log()
        log.append(listOf(claimOf(1)))
        val text = File(tmp.root, "claims.json").readText()
        assertFalse("joint" in text)
        val reloaded = log().also { it.load() }
        assertEquals(1L, reloaded.lastSeq)
        assertEquals(0L, reloaded.lastLinkSeq)
    }
}
