package de.gebites.app.run

import de.gebites.core.TrackPoint
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClaimLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 5_000L

    private fun log() = ClaimLog(tmp.root) { now }

    @Test
    fun loopRunClaims() {
        val log = log()
        val effect = assertNotNull(log.claimRun(runOf("r1", squareLoop())))
        assertEquals(1, effect.seq)
        assertEquals(LOCAL_PLAYER_ID, effect.playerId)
        assertEquals(40_000.0, effect.gainedM2, 400.0)
        assertTrue(effect.takenFrom.isEmpty())
        val claim =
            log.state.value.claims
                .single()
        assertEquals("r1", claim.runId)
        assertEquals(5_000, claim.acceptedAtMs)
        assertEquals(
            effect.gainedM2,
            log.state.value.territory
                .areaM2(LOCAL_PLAYER_ID),
            1e-6,
        )
    }

    @Test
    fun sameRunClaimsOnce() {
        val log = log()
        val first = log.claimRun(runOf("r1", squareLoop()))
        val again = log.claimRun(runOf("r1", squareLoop()))
        assertEquals(first, again)
        assertEquals(1, log.state.value.claims.size)
    }

    @Test
    fun runWithoutLoopClaimsNothing() {
        val log = log()
        val line = List(100) { TrackPoint(50.0 + it * 0.0001, 8.0, it * 1_000L) }
        assertNull(log.claimRun(runOf("r1", line)))
        assertTrue(
            log.state.value.claims
                .isEmpty(),
        )
        assertFalse(File(tmp.root, "claims.json").exists())
    }

    @Test
    fun reloadGivesTheSameTerritory() {
        val log = log()
        log.claimRun(runOf("r1", squareLoop()))
        log.claimRun(runOf("r2", squareLoop(50.2)))
        val area =
            log.state.value.territory
                .areaM2(LOCAL_PLAYER_ID)
        val reloaded = log().also { it.load() }
        assertEquals(2, reloaded.state.value.claims.size)
        assertEquals(
            area,
            reloaded.state.value.territory
                .areaM2(LOCAL_PLAYER_ID),
            1e-6,
        )
        assertEquals(
            listOf(1L, 2L),
            reloaded.state.value.effects.keys
                .toList(),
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
        assertNotNull(log.claimRun(runOf("r1", squareLoop())))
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
        log.claimRun(runOf("r1", squareLoop()))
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
        assertFalse(reloaded.hasClaim("r1"))
    }
}
