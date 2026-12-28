package de.gebites.app.ui

import de.gebites.app.imports.FetchedActivity
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.ServerFetch
import de.gebites.app.net.ApiError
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

/** The server's calls for one source, with this phone's account. They throw [ApiError]. */
interface FetchServer {
    suspend fun state(): ServerFetch

    suspend fun check(): ServerFetch

    /** Polar: disconnects my account; Garmin: removes my key from the server. */
    suspend fun disconnect(): ServerFetch

    suspend fun import(
        activityId: String,
        again: Boolean,
    ): UploadResult

    /** Polar only: the address of its own page, where the player allows the access; the notice was shown. */
    suspend fun connect(): String = throw ApiError.Http(404, "not_found")

    /** Garmin only: how often the server checks. */
    suspend fun setInterval(minutes: Int): ServerFetch = throw ApiError.Http(404, "not_found")
}

/** What a source leads to outside its section and card. */
interface FetchHooks {
    /** The server answered with [state]. */
    fun answered(state: ServerFetch)

    /** The server imported runs: a sync brings their land. */
    fun imported()

    /** Back from Polar's page with the account connected. */
    fun connected()

    /** An activity was imported by hand, [distanceM] long when known. */
    fun importedByHand(distanceM: Double?)
}

/**
 * What the server fetches from [source], in the import settings and on the Import screen: Polar (rules 34 to 37), or Garmin
 * with my key on the server (rules 26 to 29). The server does it all: this phone shows its state ([watch] while a
 * screen with it is open) and asks for checks and imports; for Polar it sends the player to Polar's page in the
 * browser ([pages]). The access Polar grants and the key on the server never come here. Main thread only.
 */
class FetchController(
    private val source: ImportSource,
    private val scope: CoroutineScope,
    private val server: FetchServer,
    private val clock: () -> Long,
    private val hooks: FetchHooks,
) {
    private val mutableUi = MutableStateFlow(FetchUi(source))
    private val pageRequests = Channel<String>(Channel.BUFFERED)

    /** Counts the answers (failed ones too), which [watch] waits for. */
    private val answers = MutableStateFlow(0)

    /** Counts what was asked for: an answer that a later ask or action overtook is dropped. */
    private var asked = 0

    /** Counts the accounts ([forget]): what was under way for the one before changes nothing any more. */
    private var account = 0

    /** Polar's page was opened: the account connected next is what the player came back with. */
    private var awaitingReturn = false

    /** The state without the rows and the time, which depend on more than the server's answer (see [FetchUi]). */
    val ui: StateFlow<FetchUi> = mutableUi.asStateFlow()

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
                // The server does not have it
                accept(ServerFetch(source, offered = false))
            } else {
                mutableUi.update { it.copy(loadFailed = true) }
                answers.value++
            }
        }
    }

    /** The server's newest [state]. */
    private fun accept(state: ServerFetch) {
        val before = mutableUi.value.state
        mutableUi.update { it.copy(state = state, loadFailed = false) }
        answers.value++
        hooks.answered(state)
        if (before != null && (importedIds(state) - importedIds(before)).isNotEmpty()) hooks.imported()
        if (awaitingReturn && state.connected && !state.stopped) {
            awaitingReturn = false
            hooks.connected()
        }
    }

    private fun importedIds(state: ServerFetch): Set<String> =
        state.activities
            .filter { it.outcome == FetchOutcomes.IMPORTED }
            .mapTo(HashSet(), FetchedActivity::id)

    /** "Connect Polar" and "Connect again": first says what it means. */
    fun openConnect() {
        mutableUi.update { it.copy(connect = FetchConnectDialog(), problem = null) }
    }

    /** Cancel or Back, unless Polar's page is about to open. */
    fun closeConnect() {
        mutableUi.update { if (it.connect?.opening == true) it else it.copy(connect = null) }
    }

    /** "Continue to Polar": the browser opens Polar's page; the server hears from Polar how it went. */
    fun connect() {
        if (mutableUi.value.connect?.opening != false) return
        mutableUi.update { it.copy(connect = FetchConnectDialog(opening = true)) }
        val mine = account
        scope.launch {
            try {
                val page = server.connect()
                if (mine != account) return@launch
                // Only ever a web page: nothing else of what an address can open
                if (page.startsWith("https://")) {
                    awaitingReturn = true
                    pageRequests.send(page)
                    mutableUi.update { it.copy(connect = null) }
                } else {
                    mutableUi.update { it.copy(connect = FetchConnectDialog(problem = FetchProblem.Other)) }
                }
            } catch (e: ApiError) {
                if (mine != account) return@launch
                val problem = FetchProblem.of(e)
                if (problem == FetchProblem.Connected || problem == FetchProblem.Off) {
                    // The server's state changed under the dialog
                    mutableUi.update { it.copy(connect = null) }
                    load()
                } else {
                    mutableUi.update { it.copy(connect = FetchConnectDialog(problem = problem)) }
                }
            }
        }
    }

    fun checkNow() = act { server.check() }

    /** Garmin: how often the server checks. */
    fun setInterval(minutes: Int) = act { server.setInterval(minutes) }

    fun disconnect() {
        awaitingReturn = false
        act { server.disconnect() }
    }

    private fun act(call: suspend () -> ServerFetch) {
        if (mutableUi.value.acting) return
        mutableUi.update { it.copy(acting = true, problem = null) }
        val mine = account
        scope.launch {
            try {
                val state = call()
                if (mine != account) return@launch
                asked++
                accept(state)
            } catch (e: ApiError) {
                if (mine != account) return@launch
                mutableUi.update { it.copy(problem = FetchProblem.of(e)) }
                // What the server knows now (disconnected elsewhere, a check under way)
                load()
            } finally {
                if (mine == account) mutableUi.update { it.copy(acting = false) }
            }
        }
    }

    /** Import anyway on a skipped activity. */
    fun importAnyway(activityId: String) = import(activityId, again = false)

    /** Import again on an activity whose run I deleted: asked first. */
    fun requestAgain(activityId: String) {
        if (mutableUi.value.importing != null) return
        mutableUi.update { it.copy(confirmAgain = activityId, importProblem = null) }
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
        activityId: String,
        again: Boolean,
    ) {
        if (mutableUi.value.importing != null) return
        mutableUi.update { it.copy(importing = activityId, importProblem = null) }
        val mine = account
        scope.launch {
            try {
                server.import(activityId, again)
                if (mine != account) return@launch
                // The row as imported, with the run's distance; its new outcome asks for the sync
                load()
                if (mine != account) return@launch
                hooks.imported()
                val row =
                    mutableUi.value.state
                        ?.activities
                        ?.firstOrNull { it.id == activityId }
                hooks.importedByHand(row?.distanceM)
            } catch (e: ApiError) {
                if (mine != account) return@launch
                mutableUi.update { it.copy(importProblem = FetchProblem.of(e)) }
                // The row's outcome may say why now
                load()
            } finally {
                if (mine == account) mutableUi.update { it.copy(importing = null) }
            }
        }
    }

    /** No screen shows it any more: an error there is not shown again, nor a question left open. */
    fun left() {
        mutableUi.update {
            it.copy(loadFailed = false, problem = null, importProblem = null, connect = null, confirmAgain = null)
        }
    }

    /** Another account on this phone (or none): nothing of the one before shows. */
    fun forget() {
        account++
        asked++
        awaitingReturn = false
        mutableUi.value = FetchUi(source)
        answers.value++
    }

    private companion object {
        const val NOT_FOUND = 404
    }
}
