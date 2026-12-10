package de.gebites.app.ui.map

import de.gebites.app.run.claimOf
import de.gebites.core.geo.GeoCodec
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoardMapStateTest {
    private val land = GeoCodec.fromCoords(claimOf(1).coordinates)

    @Test
    fun aRunPickedInAPlayerViewHidesMyOwnExtrasAtHomeOnly() {
        // A run picked in a player view: my saved runs, pending and lost land step aside
        assertTrue(BoardMapState(MapMode.Home, focusLand = land).runFocusedAtHome)
        // Nothing picked (or unpicked, or the view closed): they come back
        assertFalse(BoardMapState(MapMode.Home).runFocusedAtHome)
        // History and the other screens keep their own rules
        assertFalse(BoardMapState(MapMode.Home, focusLand = land, historic = true).runFocusedAtHome)
        assertFalse(BoardMapState(MapMode.Detail, focusLand = land).runFocusedAtHome)
        assertFalse(BoardMapState(MapMode.Recording, focusLand = land).runFocusedAtHome)
    }

    @Test
    fun theLinesOfMyRunsShowAtHomeOnly() {
        assertTrue(BoardMapState(MapMode.Home).runsShown)
        // Not in history, which draws nothing of now
        assertFalse(BoardMapState(MapMode.Home, historic = true).runsShown)
        // Not while a run picked in a player view shows; back once it is unpicked
        assertFalse(BoardMapState(MapMode.Home, focusLand = land).runsShown)
        // Not under the other screens, whatever they focus
        for (mode in listOf(MapMode.Recording, MapMode.Summary, MapMode.Detail)) {
            assertFalse(BoardMapState(mode).runsShown, "$mode")
            assertFalse(BoardMapState(mode, focusLand = land).runsShown, "$mode")
        }
        // Whether there are any lines does not matter: hiding them is the layer's business, not the data's
        assertTrue(BoardMapState(MapMode.Home, runs = RunsRender("{}", 1, 3)).runsShown)
    }
}
