package de.gebites.app.run

import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
