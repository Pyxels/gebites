package de.gebites.app.ui

import de.gebites.app.net.ApiError
import de.gebites.core.api.PolarExerciseDto
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.UploadResult
import de.gebites.core.imports.FetchOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The server's Polar calls, with this phone's account. They throw [ApiError]. */
interface PolarServer {
    suspend fun state(): PolarStateDto

    /** The address of Polar's own page, where the player allows the access; the notice was shown. */
    suspend fun connect(): String

    suspend fun check(): PolarStateDto

    suspend fun disconnect(): PolarStateDto

    suspend fun import(
        exerciseId: String,
        again: Boolean,
    ): UploadResult
}

/** What Polar leads to outside its section and card. */
interface PolarHooks {
    /** [state] is on screen: what it lists needs no notification. */
    fun seen(state: PolarStateDto)

    /** The server imported Polar runs: a sync brings their land. */
    fun imported()

    /** Back from Polar's page with the account connected. */
    fun connected()

    /** An exercise was imported by hand, [distanceM] long when known. */
    fun importedByHand(distanceM: Double?)
}

/**
 * Polar in the settings and on the Import screen (rules 34 to 37). The server does it all: this phone shows its state
 * ([watch] while a screen with it is open), sends the player to Polar's page in the browser ([pages]) and asks for
 * checks and imports. The access Polar grants never comes here. Main thread only.
 */
class PolarController(
    private val scope: CoroutineScope,
    private val server: PolarServer,
    private val clock: () -> Long,
    private val hooks: PolarHooks,
) {
    private val mutableUi = MutableStateFlow(PolarUi())
    private val pageRequests = Channel<String>(Channel.BUFFERED)

    /** Counts the answers (failed ones too), which [watch] waits for. */
    private val answers = MutableStateFlow(0)

    /** Counts what was asked for: an answer that a later ask or action overtook is dropped. */
    private var asked = 0

    /** Polar's page was opened: the account connected next is what the player came back with. */
    private var awaitingReturn = false

    /** The state without the rows and the time, which depend on more than the server's answer (see [PolarUi]). */
    val ui: StateFlow<PolarUi> = mutableUi.asStateFlow()

    /** Polar's page to open in the browser. */
    val pages: Flow<String> = pageRequests.receiveAsFlow()

    /**
     * Keeps the state fresh while a screen shows it: asked for now (also back from the browser), and again while a
     * check runs or once the next one is due. Never returns; cancel it when the screen goes.
     */
    suspend fun watch() {
        load()
        var polls = 0
        while (true) {
            val state = mutableUi.value.state
            if (state?.checking != true) polls = 0
            val delay = state?.pollDelayMs(polls, clock())
            val seen = answers.value
            if (delay == null) {
                answers.first { it != seen }
            } else if (withTimeoutOrNull(delay) { answers.first { it != seen } } == null) {
                polls++
                load()
            }
        }
    }

    /** Asks for the state again (Retry). */
    fun reload() {
        scope.launch { load() }
    }

    private suspend fun load() {
        val mine = ++asked
        try {
            val state = server.state()
            if (mine == asked) accept(state)
        } catch (e: ApiError) {
            if (mine != asked) return
            if (e is ApiError.Http && e.status == NOT_FOUND) {
                // An older server, without Polar
                accept(PolarStateDto(offered = false))
            } else {
                mutableUi.update { it.copy(loadFailed = true) }
                answers.value++
            }
        }
    }

    /** The server's newest [state]. */
    private fun accept(state: PolarStateDto) {
        val before = mutableUi.value.state
        mutableUi.update { it.copy(state = state, loadFailed = false) }
        answers.value++
        hooks.seen(state)
        if (before != null && (importedIds(state) - importedIds(before)).isNotEmpty()) hooks.imported()
        if (awaitingReturn && state.connected && !state.stopped) {
            awaitingReturn = false
            hooks.connected()
        }
    }

    private fun importedIds(state: PolarStateDto): Set<String> =
        state.activities
            .filter { it.outcome == FetchOutcomes.IMPORTED }
            .mapTo(HashSet(), PolarExerciseDto::id)

    /** "Connect Polar" and "Connect again": first says what it means. */
    fun openConnect() {
        mutableUi.update { it.copy(connect = PolarConnectDialog(), problem = null) }
    }

    /** Cancel or Back, unless Polar's page is about to open. */
    fun closeConnect() {
        mutableUi.update { if (it.connect?.opening == true) it else it.copy(connect = null) }
    }

    /** "Continue to Polar": the browser opens Polar's page; the server hears from Polar how it went. */
    fun connect() {
        if (mutableUi.value.connect?.opening != false) return
        mutableUi.update { it.copy(connect = PolarConnectDialog(opening = true)) }
        scope.launch {
            try {
                val page = server.connect()
                // Only ever a web page: nothing else of what an address can open
                if (page.startsWith("https://")) {
                    awaitingReturn = true
                    pageRequests.send(page)
                    mutableUi.update { it.copy(connect = null) }
                } else {
                    mutableUi.update { it.copy(connect = PolarConnectDialog(problem = PolarProblem.Other)) }
                }
            } catch (e: ApiError) {
                val problem = PolarProblem.of(e)
                if (problem == PolarProblem.Connected || problem == PolarProblem.Off) {
                    // The server's state changed under the dialog
                    mutableUi.update { it.copy(connect = null) }
                    load()
                } else {
                    mutableUi.update { it.copy(connect = PolarConnectDialog(problem = problem)) }
                }
            }
        }
    }

    fun checkNow() = act { server.check() }

    fun disconnect() {
        awaitingReturn = false
        act { server.disconnect() }
    }

    private fun act(call: suspend () -> PolarStateDto) {
        if (mutableUi.value.acting) return
        mutableUi.update { it.copy(acting = true, problem = null) }
        scope.launch {
            try {
                val state = call()
                asked++
                accept(state)
            } catch (e: ApiError) {
                mutableUi.update { it.copy(problem = PolarProblem.of(e)) }
                // What the server knows now (disconnected elsewhere, a check under way)
                load()
            } finally {
                mutableUi.update { it.copy(acting = false) }
            }
        }
    }

    /** Import anyway on a skipped exercise. */
    fun importAnyway(exerciseId: String) = import(exerciseId, again = false)

    /** Import again on an exercise whose run I deleted: asked first. */
    fun requestAgain(exerciseId: String) {
        if (mutableUi.value.importing != null) return
        mutableUi.update { it.copy(confirmAgain = exerciseId, importProblem = null) }
    }

    fun cancelAgain() {
        mutableUi.update { it.copy(confirmAgain = null) }
    }

    fun confirmAgain() {
        val id = mutableUi.value.confirmAgain ?: return
        mutableUi.update { it.copy(confirmAgain = null) }
        import(id, again = true)
    }

    private fun import(
        exerciseId: String,
        again: Boolean,
    ) {
        if (mutableUi.value.importing != null) return
        mutableUi.update { it.copy(importing = exerciseId, importProblem = null) }
        scope.launch {
            try {
                server.import(exerciseId, again)
                // The row as imported, with the run's distance; its new outcome asks for the sync
                load()
                hooks.imported()
                val row =
                    mutableUi.value.state
                        ?.activities
                        ?.firstOrNull { it.id == exerciseId }
                hooks.importedByHand(row?.distanceM)
            } catch (e: ApiError) {
                mutableUi.update { it.copy(importProblem = PolarProblem.of(e)) }
                // The row's outcome may say why now
                load()
            } finally {
                mutableUi.update { it.copy(importing = null) }
            }
        }
    }

    /** Leaving the settings or Import: an error there is not shown again, nor a question left open. */
    fun left() {
        mutableUi.update { it.copy(problem = null, importProblem = null, connect = null, confirmAgain = null) }
    }

    /** Another account on this phone (or none): nothing of the one before shows. */
    fun forget() {
        asked++
        awaitingReturn = false
        mutableUi.value = PolarUi()
        answers.value++
    }

    private companion object {
        const val NOT_FOUND = 404
    }
}
