package de.gebites.app.ui.map

import androidx.compose.runtime.saveable.SaverScope
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.ui.map.HomeCameraAction.Frame
import de.gebites.app.ui.map.HomeCameraAction.Leave
import de.gebites.app.ui.map.HomeCameraAction.Restore
import de.gebites.core.territory.World
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeCameraTest {
    private fun action(
        framed: HomeFramed?,
        run: Long? = null,
        land: Boolean = false,
        moved: Boolean = false,
        saved: Boolean = true,
        ready: Boolean = true,
    ) = homeCameraAction(ready, framed, run, land, moved, saved)

    @Test
    fun nothingBeforeTheDataIsLoaded() {
        // A cold start: no runs and no land yet, so no framing of an empty map (nor a restore over it)
        assertEquals(Leave, action(null, ready = false))
        assertEquals(Leave, action(HomeFramed(100, true), run = 200, ready = false))
    }

    @Test
    fun framesOnFirstShowThenRestores() {
        assertEquals(Frame, action(null, saved = false))
        assertEquals(Frame, action(null, run = 100))
        // Back from another screen, a new map view or a new process: where it was
        assertEquals(Restore, action(HomeFramed(100, true), run = 100, land = true))
        assertEquals(Leave, action(HomeFramed(100, true), run = 100, land = true, saved = false))
    }

    @Test
    fun framesOnlyANewerRun() {
        assertEquals(Frame, action(HomeFramed(100, true), run = 200, land = true, moved = true))
        assertEquals(Frame, action(HomeFramed(null, true), run = 200, land = true))
        // The newest run deleted: the older one left is no reason to jump
        assertEquals(Restore, action(HomeFramed(200, true), run = 100, land = true))
        assertEquals(Restore, action(HomeFramed(200, true), run = null, land = true))
    }

    @Test
    fun framesTheFirstLandUnlessMoved() {
        assertEquals(Frame, action(HomeFramed(null, false), land = true))
        assertEquals(Restore, action(HomeFramed(null, false), land = true, moved = true))
        assertEquals(Restore, action(HomeFramed(null, true), land = true))
        // Land after a run was framed (and deleted since) does not count
        assertEquals(Restore, action(HomeFramed(100, false), land = true))
    }

    @Test
    fun framedKeepsTheNewestRunAndLand() {
        assertEquals(HomeFramed(100, false), framedAfter(null, 100, false))
        assertEquals(HomeFramed(200, true), framedAfter(HomeFramed(200, true), 100, false))
        assertEquals(HomeFramed(300, true), framedAfter(HomeFramed(200, false), 300, true))
        assertEquals(HomeFramed(null, true), framedAfter(null, null, true))
    }

    @Test
    fun theSaverRoundTrips() {
        for (f in listOf(HomeFramed(null, false), HomeFramed(123, true))) {
            val scope = SaverScope { true }
            val saved = with(HomeFramedSaver) { scope.save(f) }!!
            assertEquals(f, HomeFramedSaver.restore(saved))
        }
    }

    @Test
    fun theFocusIsTheLandNearestToMeElseTheLargest() {
        // A square at 50.1 (4 ha), one at 52.5 half taken by Bob (2 ha left), and Bob's 4 ha there
        val claims =
            listOf(
                claimOf(1),
                claimOf(2, squareLoop(52.5, 13.4)),
                claimOf(3, squareLoop(52.5009, 13.4), playerId = "p2"),
            )
        val territory = World.replay(claims).territory
        val near = landFocus(territory, 13.41 to 52.49)!!
        assertTrue(near.y > 52.0)
        val largest = landFocus(territory)!!
        // Two 4 ha pieces: either is the largest, never the 2 ha one
        assertTrue(largest.y < 50.2 || largest.y > 52.5009)
        assertNull(landFocus(World.replay(emptyList()).territory))
    }
}
