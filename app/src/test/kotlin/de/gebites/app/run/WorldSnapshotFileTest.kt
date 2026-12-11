package de.gebites.app.run

import de.gebites.core.api.ClaimDto
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.ReplayInputs
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldSnapshotFileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, "world.snapshot") }
    private val claims =
        listOf(claimOf(1), claimOf(2, squareLoop(50.2), playerId = "p2"), rectClaim(3, 100.0, 100.0, 300.0, 300.0))

    private fun inputs(claims: List<ClaimDto> = this.claims) = ReplayInputs(claims, checkpoints = CheckpointPolicy())

    private fun snapshot(build: String = "build-1") = WorldSnapshotFile(file, build)

    /** The files under the test directory. */
    private fun files() =
        tmp.root
            .list()
            .orEmpty()
            .sorted()

    @Test
    fun aSavedWorldIsRestoredWithTheClaimsAfterIt() {
        assertNull(snapshot().restore(inputs()))
        assertTrue(snapshot().save(inputs().replay(), inputs()))
        // Nothing but the snapshot is left
        assertEquals(listOf("world.snapshot"), files())
        val same = assertNotNull(snapshot().restore(inputs()))
        assertEquals(3, same.covered)
        assertTrue(same.tail.isEmpty())
        assertEquals(
            inputs().replay().territory.areasM2,
            same.world.territory.areasM2,
        )
        // With a claim that came after it: restored up to its own, the new one to apply
        val fourth = claimOf(4, squareLoop(50.3))
        val behind = assertNotNull(snapshot().restore(inputs(claims + fourth)))
        assertEquals(3, behind.covered)
        assertEquals(listOf(fourth), behind.tail)
        assertTrue(file.isFile)
    }

    @Test
    fun aFileThatIsNotTheSnapshotAskedForIsDeleted() {
        fun saved() = assertTrue(snapshot().save(inputs().replay(), inputs()))
        // Another build
        saved()
        assertNull(snapshot("build-2").restore(inputs()))
        assertEquals(emptyList(), files())
        // Other claims
        saved()
        assertNull(snapshot().restore(inputs(claims.drop(1))))
        assertEquals(emptyList(), files())
        // Cut short
        saved()
        file.writeBytes(file.readBytes().copyOf(100))
        assertNull(snapshot().restore(inputs()))
        assertEquals(emptyList(), files())
        // Not a snapshot at all
        file.writeText("[]")
        assertNull(snapshot().restore(inputs()))
        assertEquals(emptyList(), files())
        // And it restores again once saved again
        saved()
        assertNotNull(snapshot().restore(inputs()))
    }

    @Test
    fun aSaveThatFailsLeavesTheLastSnapshot() {
        assertTrue(snapshot().save(inputs().replay(), inputs()))
        val before = file.readBytes().toList()
        val more = inputs(claims + claimOf(4, squareLoop(50.3)))
        // A directory (not empty, so it stays) where the temporary file goes
        val block = File(tmp.root, "world.snapshot.tmp").also { File(it, "x").mkdirs() }
        assertFalse(snapshot().save(more.replay(), more))
        assertEquals(before, file.readBytes().toList())
        assertNotNull(snapshot().restore(inputs()))
        block.deleteRecursively()
        // A world that is not the replay of the inputs given: core refuses, nothing is written
        assertFalse(snapshot().save(inputs().replay(), more))
        assertEquals(before, file.readBytes().toList())
        assertEquals(listOf("world.snapshot"), files())
        assertTrue(snapshot().save(more.replay(), more))
        assertEquals(4, assertNotNull(snapshot().restore(more)).covered)
    }

    @Test
    fun deletingTakesWhatASaveLeftToo() {
        assertTrue(snapshot().save(inputs().replay(), inputs()))
        File(tmp.root, "world.snapshot.tmp").writeText("half")
        snapshot().delete()
        assertEquals(emptyList(), files())
        // Nothing there: nothing happens
        snapshot().delete()
        assertNull(snapshot().restore(inputs()))
    }

    @Test
    fun aDirectoryInItsPlaceIsNoSnapshotAndStopsNothing() {
        File(file, "x").mkdirs()
        assertNull(snapshot().restore(inputs()))
        assertFalse(snapshot().save(inputs().replay(), inputs()))
        snapshot().delete()
        assertTrue(file.isDirectory)
    }
}
