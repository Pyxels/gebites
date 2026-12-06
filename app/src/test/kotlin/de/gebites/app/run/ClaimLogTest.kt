package de.gebites.app.run

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
