package de.gebites.app.run

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.geo.MAX_CLAIM_POLYGONS
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.ReplayInputs
import de.gebites.core.territory.World
import de.gebites.core.territory.WorldSnapshot
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A snapshot file that notes what is done with it. */
private class WatchedSnapshot(
    file: File,
    build: String,
) : WorldSnapshotFile(file, build) {
    /** `restored <covered>+<tail>` or `nothing restored`, `saved <claims>` or `not saved`, `deleted`. */
    val events = ArrayList<String>()

    override fun restore(inputs: ReplayInputs): WorldSnapshot.Hit? =
        super.restore(inputs).also {
            events += if (it == null) "nothing restored" else "restored ${it.covered}+${it.tail.size}"
        }

    override fun save(
        world: World,
        inputs: ReplayInputs,
    ): Boolean = super.save(world, inputs).also { events += if (it) "saved ${inputs.claims.size}" else "not saved" }

    override fun delete() {
        events += "deleted"
        super.delete()
    }

    /** The events since the last call. */
    fun seen(): List<String> = events.toList().also { events.clear() }
}

/**
 * The claim log with a snapshot file: a start takes the world from it, whatever it shows is what replaying the whole
 * log shows, and a snapshot that is of anything else than what is held is never taken.
 */
class ClaimLogSnapshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val now = 5_000L
    private val projection = LocalProjection(50.1, 8.6)
    private var approved = emptyList<LandmarkPoint>()
    private var build = "build-1"
    private val file by lazy { File(tmp.root, "world.snapshot") }

    /** The snapshot file of the log made last. */
    private lateinit var snapshot: WatchedSnapshot

    /** A new log on the files, as after a start of the app. */
    private fun start(): ClaimLog {
        snapshot = WatchedSnapshot(file, build)
        return ClaimLog(tmp.root, { approved }, snapshot = snapshot) { now }
    }

    private val first = listOf(claimOf(1), claimOf(2, squareLoop(50.2), playerId = "p2"), overlap(3, "p2"))

    /** A claim of [player] over part of the square of [claimOf]. */
    private fun overlap(
        seq: Long,
        player: String,
        shiftM: Double = 0.0,
    ) = rectClaim(seq, 100.0 + shiftM, 100.0, 300.0 + shiftM, 300.0, playerId = player)

    private fun landmark(id: String) = LandmarkPoint(id, projection.lon(50.0), projection.lat(50.0), 1_500)

    /** A claim core refuses to apply: more polygons than a claim may have. */
    private fun unreplayable(seq: Long) =
        ClaimDto(seq, "p2", "r$seq", seq * 1_000, List(MAX_CLAIM_POLYGONS + 1) { emptyList() })

    /** Whether the snapshot file is one of [state], covering all its claims. */
    private fun holds(state: ClaimState): Boolean {
        val inputs = ReplayInputs(state.claims, state.links, CheckpointPolicy(), approved)
        val hit =
            WorldSnapshotFile(
                File(tmp.root, "copy").also { file.copyTo(it, overwrite = true) },
                build,
            ).restore(inputs)
        return hit != null && hit.tail.isEmpty()
    }

    /**
     * [state] is what a log without any snapshot makes of the same files, to the last position of the land, and what
     * replaying its claims, link events and landmarks from the start gives.
     */
    private fun assertAsReplayed(state: ClaimState) {
        val plain = ClaimLog(tmp.root, { approved }) { now }.also { it.load() }.state.value
        val world = World.replay(state.claims, state.links, CheckpointPolicy(), approved)
        assertEquals(plain.claims, state.claims)
        assertEquals(plain.links, state.links)
        for (expected in listOf(plain.territory, world.territory)) {
            assertEquals(
                expected.byOwner.keys.toList(),
                state.territory.byOwner.keys
                    .toList(),
            )
            for ((owners, land) in expected.byOwner) {
                assertTrue(land.equalsExact(state.territory.byOwner.getValue(owners)), "the land of $owners")
            }
            assertEquals(expected.areasM2, state.territory.areasM2)
        }
        assertEquals(plain.effects.toList(), state.effects.toList())
        assertEquals(world.effects.toList(), state.effects.toList())
        assertEquals(plain.timeline, state.timeline)
        assertEquals(world.timeline, state.timeline)
        assertEquals(plain.groups, state.groups)
        assertEquals(plain.linkedAt, state.linkedAt)
        assertEquals(plain.retracted, state.retracted)
        assertEquals(plain.landmarkHolders.toList(), state.landmarkHolders.toList())
        assertEquals(world.landmarkHolders().toList(), state.landmarkHolders.toList())
        assertEquals(plain.landmarkIds, state.landmarkIds)
        val history = world.history()
        assertEquals(history.size, state.history.size)
        for (i in 0..history.size) {
            assertEquals(history.territoryAt(i).areasM2, state.history.territoryAt(i).areasM2, "after $i claims")
        }
        for (id in state.landmarkIds) assertEquals(history.landmarkHoldings(id), state.history.landmarkHoldings(id))
    }

    @Test
    fun aStartTakesTheSnapshotAndAppliesTheClaimsAfterIt() {
        approved = listOf(landmark("l1"))
        val log = start()
        log.append(first)
        // A few claims are not worth a save of their own: the end of the sync saves
        assertEquals(listOf("deleted"), snapshot.seen())
        assertFalse(file.exists())
        log.saveSnapshot()
        assertEquals(listOf("saved 3"), snapshot.seen())
        assertTrue(holds(log.state.value))
        // Saved once: asked again, there is nothing to do
        log.saveSnapshot()
        assertEquals(emptyList(), snapshot.seen())
        // The app dies after two more claims, before any save
        log.append(listOf(overlap(4, "p1", 50.0), overlap(6, "p3", -80.0)))
        val state = log.state.value
        val restarted = start()
        restarted.load()
        // No replay of the whole log: the three of the snapshot, then the two after it, saved for the next start
        assertEquals(listOf("restored 3+2", "saved 5"), snapshot.seen())
        assertEquals(6, restarted.lastSeq)
        assertAsReplayed(restarted.state.value)
        assertEquals(state.timeline, restarted.state.value.timeline)
        assertEquals(1L, restarted.state.value.version)
        // The start after that has nothing to apply and nothing to save
        val again = start()
        again.load()
        assertEquals(listOf("restored 5+0"), snapshot.seen())
        assertAsReplayed(again.state.value)
        again.saveSnapshot()
        assertEquals(emptyList(), snapshot.seen())
        // And it goes on as any log: the next claim applies to the restored world
        again.append(listOf(overlap(7, "p2", 20.0)))
        assertAsReplayed(again.state.value)
    }

    @Test
    fun aStartWithoutASnapshotReplaysAndSavesOne() {
        ClaimLog(tmp.root) { now }.append(first)
        val log = start()
        log.load()
        assertEquals(listOf("nothing restored", "saved 3"), snapshot.seen())
        assertAsReplayed(log.state.value)
        assertTrue(holds(log.state.value))
        start().load()
        assertEquals(listOf("restored 3+0"), snapshot.seen())
    }

    @Test
    fun aStartWithoutClaimsKeepsNoSnapshot() {
        val log = start()
        log.load()
        log.saveSnapshot()
        assertEquals(listOf("deleted"), snapshot.seen())
        assertFalse(file.exists())
        // Nor does a log that is not loaded yet save anything
        start().saveSnapshot()
        assertEquals(emptyList(), snapshot.seen())
    }

    @Test
    fun aSnapshotOfAnotherBuildIsReplacedByAReplay() {
        start().also { it.append(first) }.saveSnapshot()
        // The app was updated: its core may replay differently
        build = "build-2"
        val log = start()
        log.load()
        assertEquals(listOf("deleted", "nothing restored", "saved 3"), snapshot.seen())
        assertAsReplayed(log.state.value)
        assertTrue(holds(log.state.value))
        start().load()
        assertEquals(listOf("restored 3+0"), snapshot.seen())
    }

    @Test
    fun aDamagedSnapshotIsReplacedByAReplay() {
        start().also { it.append(first) }.saveSnapshot()
        val good = file.readBytes()
        for (damaged in listOf(good.copyOf(good.size / 2), good.copyOf().also { it[it.size / 2]++ }, ByteArray(0))) {
            file.writeBytes(damaged)
            val log = start()
            log.load()
            assertEquals(listOf("deleted", "nothing restored", "saved 3"), snapshot.seen())
            assertAsReplayed(log.state.value)
            assertEquals(good.toList(), file.readBytes().toList())
        }
    }

    @Test
    fun aSnapshotOfOtherLandmarksIsReplacedByAReplay() {
        start().also { it.append(first) }.saveSnapshot()
        // A landmark approved while the app was not running (the sync data holds it at the start)
        approved = listOf(landmark("l1"))
        val log = start()
        log.load()
        assertEquals(listOf("deleted", "nothing restored", "saved 3"), snapshot.seen())
        assertAsReplayed(log.state.value)
        assertEquals(setOf("l1"), log.state.value.landmarkHolders.keys)
        start().load()
        assertEquals(listOf("restored 3+0"), snapshot.seen())
    }

    @Test
    fun linkEventsSetAsideMakeTheSnapshotStale() {
        val log = start()
        log.append(first)
        log.addLinkEvents(listOf(LinkEventDto(1, "retract", 3, null, "p2", 4_000)))
        assertTrue(holds(log.state.value))
        File(tmp.root, "links.json").writeText("[{broken")
        val restarted = start()
        restarted.load()
        // Without the events claim 3 would count again, were it not blanked: either way not the world of the snapshot
        assertEquals(listOf("deleted", "nothing restored", "saved 3"), snapshot.seen())
        assertAsReplayed(restarted.state.value)
    }

    @Test
    fun linkEventsAndLandmarksReplayTheWholeLogAndSaveIt() {
        val log = start()
        log.append(first + rectClaim(4, 150.0, 150.0, 350.0, 350.0, playerId = "p1").copy(jointWith = 3))
        snapshot.seen()
        // A dispute: replayed from the start, and that replay is the snapshot from now on
        log.addLinkEvents(listOf(LinkEventDto(1, "void", 4, null, "p1", 9_000)))
        assertEquals(listOf("saved 4"), snapshot.seen())
        assertTrue(holds(log.state.value))
        assertAsReplayed(log.state.value)
        // A deleted run: its claim is blanked in the file, and the snapshot is of the blanked log
        log.addLinkEvents(listOf(LinkEventDto(2, "retract", 2, null, "p2", 9_500)))
        assertEquals(listOf("saved 4"), snapshot.seen())
        assertTrue(holds(log.state.value))
        // A new approval
        approved = listOf(landmark("l1"))
        log.refreshLandmarks()
        assertEquals(listOf("saved 4"), snapshot.seen())
        assertTrue(holds(log.state.value))
        // The same events and landmarks again replay nothing and save nothing
        log.addLinkEvents(listOf(LinkEventDto(2, "retract", 2, null, "p2", 9_500)))
        log.refreshLandmarks()
        assertEquals(emptyList(), snapshot.seen())
        val state = log.state.value
        val restarted = start()
        restarted.load()
        assertEquals(listOf("restored 4+0"), snapshot.seen())
        assertAsReplayed(restarted.state.value)
        assertEquals(state.groups, restarted.state.value.groups)
        assertEquals(state.retracted, restarted.state.value.retracted)
        assertEquals(state.landmarkHolders, restarted.state.value.landmarkHolders)
    }

    @Test
    fun linkEventsThatCannotBeWrittenLeaveNoSnapshotOfAnotherLog() {
        val log = start()
        log.append(first)
        log.saveSnapshot()
        snapshot.seen()
        // The claims are written without the deleted run's land, the events are not
        val block = File(tmp.root, "links.json.tmp").also { it.mkdir() }
        assertFailsWith<IOException> { log.addLinkEvents(listOf(LinkEventDto(1, "retract", 2, null, "p2", 4_000))) }
        block.delete()
        // The snapshot was of the claims with that land: not taken, the blanked log is replayed, and that is what
        // the end of the sync saves
        assertEquals(listOf("deleted", "nothing restored"), snapshot.seen())
        assertAsReplayed(log.state.value)
        log.saveSnapshot()
        assertEquals(listOf("saved 3"), snapshot.seen())
        assertTrue(holds(log.state.value))
        assertAsReplayed(log.state.value)
    }

    @Test
    fun manyClaimsSaveTheSnapshotByThemselves() {
        val log = start()
        // The same two squares taken back and forth, so the land stays small
        val claims = (1L..300L).map { overlap(it, if (it % 2 == 0L) "p1" else "p2", (it % 3) * 10.0) }
        log.append(claims.take(100))
        log.append(claims.subList(100, 255))
        assertEquals(listOf("deleted"), snapshot.seen())
        log.append(claims.subList(255, 256))
        assertEquals(listOf("saved 256"), snapshot.seen())
        // And the count starts again
        log.append(claims.subList(256, 300))
        assertEquals(emptyList(), snapshot.seen())
        val restarted = start()
        restarted.load()
        assertEquals(listOf("restored 256+44", "saved 300"), snapshot.seen())
        assertEquals(log.state.value.timeline, restarted.state.value.timeline)
        assertEquals(log.state.value.effects, restarted.state.value.effects)
    }

    @Test
    fun aClaimsFileSetAsideTakesTheSnapshotWithIt() {
        start().also { it.append(first) }.saveSnapshot()
        File(tmp.root, "claims.json").writeText("[{\"seq\": broken")
        val log = start()
        log.load()
        assertEquals(listOf("deleted"), snapshot.seen())
        assertFalse(file.exists())
        assertTrue(File(tmp.root, "claims.json.corrupt-5000").isFile)
        assertEquals(0, log.lastSeq)
        // The sync fetches it all again, and the log is saved as any
        log.append(first)
        log.saveSnapshot()
        assertEquals(listOf("saved 3"), snapshot.seen())
    }

    @Test
    fun aLogThatDoesNotReplayTakesTheSnapshotWithIt() {
        start().also { it.append(first) }.saveSnapshot()
        // The last claim twice: the snapshot is of the first three, but the fourth does not apply
        val claims = File(tmp.root, "claims.json")
        val text = claims.readText().trim()
        claims.writeText(text.removeSuffix("]") + "," + text.substring(text.lastIndexOf("{\"seq\":3")))
        val log = start()
        log.load()
        assertEquals(listOf("restored 3+1", "deleted"), snapshot.seen())
        assertFalse(file.exists())
        assertTrue(File(tmp.root, "claims.json.corrupt-5000").isFile)
        assertTrue(
            log.state.value.claims
                .isEmpty(),
        )
    }

    @Test
    fun resetDeletesTheSnapshot() {
        for (backup in listOf(true, false)) {
            val log = start()
            log.append(first)
            log.saveSnapshot()
            assertTrue(file.isFile)
            log.reset(backup)
            assertFalse(file.exists())
            assertEquals(listOf("saved 3", "deleted"), snapshot.seen().takeLast(2))
            // The new account's log starts over and is saved as any
            log.append(listOf(claimOf(1, playerId = "p9")))
            log.saveSnapshot()
            assertTrue(holds(log.state.value))
            log.reset(backup = false)
        }
    }

    @Test
    fun aPageThatFailsGoesBackToTheSnapshotNotToTheFirstClaim() {
        val log = start()
        log.append(first)
        log.saveSnapshot()
        snapshot.seen()
        // Claim 5 does not apply: claim 4 is kept, and the world is again the replay of what is held
        assertFailsWith<ReplayFailedException> { log.append(listOf(overlap(4, "p1", 30.0), unreplayable(5))) }
        assertEquals(listOf("restored 3+1"), snapshot.seen())
        assertEquals(4, log.lastSeq)
        assertAsReplayed(log.state.value)
        // The same again at the next sync, and nothing is kept
        assertFailsWith<ReplayFailedException> { log.append(listOf(unreplayable(5))) }
        assertEquals(listOf("restored 3+1"), snapshot.seen())
        // A page that cannot be written: the world went ahead of the file, and comes back
        val block = File(tmp.root, "claims.json.tmp").also { it.mkdir() }
        assertFailsWith<IOException> { log.append(listOf(overlap(5, "p2", 60.0))) }
        block.delete()
        assertEquals(listOf("restored 3+1"), snapshot.seen())
        assertEquals(4, log.lastSeq)
        assertAsReplayed(log.state.value)
        // Then it applies, and the save holds all five
        log.append(listOf(overlap(5, "p2", 60.0)))
        log.saveSnapshot()
        assertEquals(listOf("saved 5"), snapshot.seen())
        assertAsReplayed(log.state.value)
    }

    @Test
    fun aSnapshotThatCannotBeSavedOrDeletedChangesNothing() {
        // A directory (not empty, so it stays) where the temporary file goes, and one where the snapshot goes
        File(tmp.root, "world.snapshot.tmp/x").mkdirs()
        File(tmp.root, "world.snapshot/x").mkdirs()
        approved = listOf(landmark("l1"))
        val log = start()
        log.load()
        log.append(first)
        log.saveSnapshot()
        log.addLinkEvents(listOf(LinkEventDto(1, "void", 3, null, "p2", 4_000)))
        assertFailsWith<ReplayFailedException> { log.append(listOf(unreplayable(4))) }
        approved = emptyList()
        log.refreshLandmarks()
        log.saveSnapshot()
        assertEquals(setOf("deleted", "not saved", "nothing restored"), snapshot.seen().toSet())
        assertAsReplayed(log.state.value)
        // The next start replays, as without a snapshot
        val restarted = start()
        restarted.load()
        assertEquals(listOf("nothing restored", "not saved"), snapshot.seen())
        assertAsReplayed(restarted.state.value)
        restarted.reset(backup = false)
        assertEquals(0, restarted.lastSeq)
    }
}
