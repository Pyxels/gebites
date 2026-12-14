package de.gebites.app.ui

import de.gebites.app.ui.map.TerritoryRender
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiStateTest {
    private fun score(fromClaims: Boolean) =
        buildScoreUi(emptyList(), 1_796_000_000_000, null, Owners.EMPTY::resolve, fromClaims = fromClaims)

    private fun territory(
        version: Long = 1,
        fromClaims: Boolean = false,
    ) = TerritoryRender("", "", emptyList(), 0.0, version, fromClaims = fromClaims)

    private fun ui(
        territory: TerritoryRender = territory(),
        historyAvailable: Boolean = false,
        loadingMap: Boolean = false,
        synced: Boolean = true,
    ) = UiState(territory = territory, historyAvailable = historyAvailable, loadingMap = loadingMap, synced = synced)

    @Test
    fun loadingBeforeTheLogIsLoadedFromThePhone() {
        assertTrue(ui(territory = territory(version = -1), historyAvailable = true).scoresLoading(score(true)))
    }

    @Test
    fun loadingWhileANewPhonePullsItsFirstClaims() {
        assertTrue(ui(loadingMap = true).scoresLoading(score(false)))
    }

    @Test
    fun loadingOnANewPhoneBeforeAnySyncWentThrough() {
        // Offline, or before the first page: the empty log says nothing yet
        assertTrue(ui(synced = false).scoresLoading(score(false)))
    }

    @Test
    fun anEmptyServerShowsItsZerosAfterItsFirstSync() {
        assertFalse(ui(synced = true).scoresLoading(score(false)))
    }

    @Test
    fun loadingUntilTerritoryAndScoreAreMadeFromTheClaims() {
        // The claims are in, but the score or the land still comes from the empty log
        assertTrue(ui(territory = territory(fromClaims = false), historyAvailable = true).scoresLoading(score(true)))
        assertTrue(ui(territory = territory(fromClaims = true), historyAvailable = true).scoresLoading(score(false)))
    }

    @Test
    fun scoresShowOnceMadeFromTheClaims() {
        val made = territory(fromClaims = true)
        assertFalse(ui(territory = made, historyAvailable = true).scoresLoading(score(true)))
        // A partial first pull, or an offline phone with claims on it, shows what it has
        assertFalse(ui(territory = made, historyAvailable = true, loadingMap = true).scoresLoading(score(true)))
        assertFalse(ui(territory = made, historyAvailable = true, synced = false).scoresLoading(score(true)))
    }
}
