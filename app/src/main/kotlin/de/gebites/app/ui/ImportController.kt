package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.guarded
import de.gebites.app.imports.HealthReader
import de.gebites.app.imports.HealthSession
import de.gebites.app.imports.HealthStatus
import de.gebites.app.imports.ImportChecks
import de.gebites.app.imports.ImportError
import de.gebites.app.imports.ImportResult
import de.gebites.app.imports.ImportWarning
import de.gebites.app.imports.RoutePoint
import de.gebites.app.imports.RouteRead
import de.gebites.app.imports.RunImporter
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/** A Health Connect session as listed: [imported] when its run is saved already, [deleted] when the player deleted it. */
@Immutable
data class HealthSessionUi(
    val session: HealthSession,
    val imported: Boolean,
    val deleted: Boolean = false,
)

/** The Health Connect card of the Import screen. */
sealed interface HealthUi {
    data object Checking : HealthUi

    data object Unavailable : HealthUi

    data object NeedsInstall : HealthUi

    data object NeedsPermission : HealthUi

    data class Sessions(
        val sessions: List<HealthSessionUi>,
    ) : HealthUi

    data object Failed : HealthUi
}

/** The Import screen: progress, the last error, and the Health Connect card. */
@Immutable
data class ImportUi(
    val working: Boolean = false,
    val error: ImportError? = null,
    val health: HealthUi = HealthUi.Checking,
    /** With [ImportError.NoRoute]: the label of the app that wrote the session, null when unknown. */
    val noRouteApp: String? = null,
    /** The question before the run is saved (deleted before? a ride? a run I have?): Import or Cancel. */
    val confirm: ImportWarning? = null,
)

/** What an import leads to outside the Import screen. */
interface ImportHooks {
    /** The land story, the player view and the landmark card close. */
    fun closeLand()

    /** A run was imported: its summary shows. */
    suspend fun showImported(run: RecordedRun)

    /** The run was imported before: its detail says so. */
    fun openAlreadyImported(runId: String)
}

/**
 * The Import screen ([open], [ui]): a GPX file or a Health Connect session is read and built into a run, checked
 * ([ImportChecks]: a ride? a run on the phone already?), asked about when a check says so, and saved. Cancel or
 * leaving Import saves nothing. Main thread only.
 */
class ImportController(
    private val scope: CoroutineScope,
    private val importer: RunImporter,
    private val health: HealthReader,
    private val runs: StateFlow<List<RunInfo>>,
    /** My player id; nothing is imported without one. */
    private val me: () -> String?,
    private val clock: () -> Long,
    private val hooks: ImportHooks,
    /** The Garmin card's Import anyway; null without it (tests). */
    private val garmin: GarminSync? = null,
) {
    private val mutableOpen = MutableStateFlow(false)
    private val mutableUi = MutableStateFlow(ImportUi())
    private val consentRequests = Channel<String>(Channel.BUFFERED)
    private var healthJob: Job? = null

    /** The session waiting for Health Connect's route consent. */
    private var consentSession: HealthSession? = null

    /** An import built but not saved, with the questions still to ask ([ImportUi.confirm] shows the first). */
    private var draft: Pair<RecordedRun, List<ImportWarning>>? = null

    /** The Garmin activity whose Import again waits for the answer to [ImportWarning.DeletedBefore]. */
    private var garminAgain: Long? = null

    val open: StateFlow<Boolean> = mutableOpen.asStateFlow()

    /** The Import screen's state. */
    val ui: StateFlow<ImportUi> = mutableUi.asStateFlow()

    /** Session ids whose route needs Health Connect's consent dialog; the activity launches it. */
    val routeConsentRequests: Flow<String> = consentRequests.receiveAsFlow()

    /** Opens the Import screen and looks at Health Connect. */
    fun openImport() {
        mutableOpen.value = true
        hooks.closeLand()
        mutableUi.update { it.copy(error = null, noRouteApp = null) }
        refreshHealth()
        garmin?.let { scope.launch { it.refresh() } }
    }

    /** Back in the app (for example from installing Health Connect): its state may have changed. */
    fun onResume() {
        if (mutableOpen.value) refreshHealth()
    }

    fun closeImport() {
        mutableOpen.value = false
        healthJob?.cancel()
        // A question left open: that import is cancelled
        if (draft != null || garminAgain != null) cancelImport()
    }

    /** Imports the GPX file [open] gives (read on IO, at most [RunImporter.MAX_GPX_BYTES]). */
    fun importGpx(open: () -> InputStream?) {
        val me = me() ?: return
        if (mutableUi.value.working) return
        mutableUi.update { it.copy(working = true, error = null, noRouteApp = null) }
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    try {
                        val bytes = open()?.use { RunImporter.readCapped(it) ?: TOO_LARGE }
                        when {
                            bytes == null -> ImportResult.Failed(ImportError.ReadFailed)

                            bytes === TOO_LARGE -> ImportResult.Failed(ImportError.TooLarge)

                            // A file deleted before asks first (DeletedBefore)
                            else -> importer.prepareGpx(bytes, me, again = true)
                        }
                    } catch (_: IOException) {
                        ImportResult.Failed(ImportError.ReadFailed)
                    } catch (_: RuntimeException) {
                        // A provider's SecurityException, or any parser bug: an error, never a crash
                        ImportResult.Failed(ImportError.ReadFailed)
                    }
                }
            finish(result)
        }
    }

    /** Reads Health Connect's state and, with access, the sessions of the last 7 days. */
    fun refreshHealth() {
        healthJob?.cancel()
        healthJob =
            scope.launch {
                val me = me()
                val state =
                    withContext(Dispatchers.IO) {
                        try {
                            when (health.status()) {
                                HealthStatus.Unavailable -> {
                                    HealthUi.Unavailable
                                }

                                HealthStatus.NeedsInstall -> {
                                    HealthUi.NeedsInstall
                                }

                                HealthStatus.Available -> {
                                    if (!health.hasPermission()) {
                                        HealthUi.NeedsPermission
                                    } else {
                                        val sessions = health.recentSessions(clock())
                                        HealthUi.Sessions(
                                            sessions.map { s ->
                                                val imported =
                                                    me != null && importer.importedHealthRun(s.id, me) != null
                                                val deleted = me != null && importer.isDeletedHealth(s.id, me)
                                                HealthSessionUi(s, imported && !deleted, deleted)
                                            },
                                        )
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Health Connect throws RemoteException, SecurityException, IllegalStateException and more
                            HealthUi.Failed
                        }
                    }
                mutableUi.update { it.copy(health = state) }
            }
    }

    /**
     * A tapped session: its run detail when imported already, else its route is read (asking consent if needed). A
     * session deleted before asks first ([ImportWarning.DeletedBefore]).
     */
    fun importHealthSession(session: HealthSession) {
        val me = me() ?: return
        if (mutableUi.value.working) return
        mutableUi.update { it.copy(working = true, error = null, noRouteApp = null) }
        scope.launch {
            val already = withContext(Dispatchers.IO) { importer.importedHealthRun(session.id, me) }
            if (already != null) return@launch finish(ImportResult.AlreadyImported(already))
            val route =
                withContext(Dispatchers.IO) {
                    try {
                        health.route(session.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            when (route) {
                is RouteRead.Points -> {
                    importRoute(session, route.points, me)
                }

                RouteRead.NeedsConsent -> {
                    consentSession = session
                    consentRequests.send(session.id)
                }

                // Garmin Connect, for one, writes sessions without their route: the text says what to do instead
                RouteRead.NoRoute -> {
                    finish(ImportResult.Failed(ImportError.NoRoute), session)
                }

                null -> {
                    finish(ImportResult.Failed(ImportError.HealthFailed))
                }
            }
        }
    }

    /** Health Connect's consent dialog answered: the route's points, or null when it was not allowed. */
    fun onRouteConsent(points: List<RoutePoint>?) {
        val session = consentSession ?: return
        consentSession = null
        val me = me() ?: return
        if (points == null) {
            mutableUi.update { it.copy(working = false, error = ImportError.RouteDenied) }
            return
        }
        scope.launch { importRoute(session, points, me) }
    }

    private suspend fun importRoute(
        session: HealthSession,
        points: List<RoutePoint>,
        me: String,
    ) {
        val result =
            withContext(Dispatchers.IO) {
                try {
                    importer.prepareHealth(session.id, points, me, again = true)
                } catch (_: RuntimeException) {
                    ImportResult.Failed(ImportError.HealthFailed)
                }
            }
        finish(result, session)
    }

    /**
     * Import anyway on a Garmin activity that was skipped (a ride? a run on the phone?): it is downloaded again and
     * saved without asking, then shows like any import.
     */
    fun importGarmin(activityId: Long) {
        if (garmin == null || mutableUi.value.working) return
        mutableUi.update { it.copy(working = true, error = null, noRouteApp = null) }
        scope.launch { finish(garminResult { it.importAnyway(activityId) }) }
    }

    /** [call] on Garmin; an unexpected error is [ImportError.GarminFailed]. */
    private suspend fun garminResult(call: suspend (GarminSync) -> ImportResult): ImportResult {
        val garmin = garmin ?: return ImportResult.Failed(ImportError.GarminFailed)
        return try {
            call(garmin)
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            ImportResult.Failed(ImportError.GarminFailed)
        }
    }

    /**
     * Import again on a Garmin activity whose run was deleted: asks first ([ImportWarning.DeletedBefore]), then it is
     * downloaded again and saved as a new run without the other checks, and shows like any import.
     */
    fun importGarminAgain(activityId: Long) {
        if (garmin == null || mutableUi.value.working) return
        garminAgain = activityId
        mutableUi.update {
            it.copy(working = true, error = null, noRouteApp = null, confirm = ImportWarning.DeletedBefore)
        }
    }

    /** Import on the question shown: the next question, or the run is saved. */
    fun confirmImport() {
        garminAgain?.let { id ->
            garminAgain = null
            mutableUi.update { it.copy(confirm = null) }
            scope.launch { finish(garminResult { it.importAgain(id) }) }
            return
        }
        val (run, warnings) = draft ?: return
        val rest = warnings.drop(1)
        if (rest.isNotEmpty()) {
            draft = run to rest
            mutableUi.update { it.copy(confirm = rest.first()) }
            return
        }
        draft = null
        mutableUi.update { it.copy(confirm = null) }
        scope.launch { save(run) }
    }

    /** Cancel on the question shown: the run is not saved. */
    fun cancelImport() {
        draft = null
        garminAgain = null
        mutableUi.update { it.copy(working = false, confirm = null) }
    }

    /**
     * Saves [run], unless the same activity was imported another way (looked up only now: the Garmin check may have
     * saved it while a question was open): then that run opens.
     */
    private suspend fun save(run: RecordedRun) {
        val saved =
            withContext(Dispatchers.IO) {
                try {
                    importer.sameImport(run)?.let { ImportResult.AlreadyImported(it) } ?: importer.save(run)
                } catch (_: RuntimeException) {
                    ImportResult.Failed(ImportError.SaveFailed)
                }
            }
        finish(saved)
    }

    /** [result] of importing (from [session] when it came from Health Connect). */
    private suspend fun finish(
        result: ImportResult,
        session: HealthSession? = null,
    ) {
        when (result) {
            // Built: the same activity imported another way opens that run; else asks first when it was deleted
            // before, looks like a ride or like a run on this phone, else saves
            is ImportResult.Ready -> {
                val checks =
                    withContext(Dispatchers.Default) {
                        guarded("Import checks", emptyList()) { ImportChecks.warnings(result.run, runs.value) }
                    }
                val warnings = listOfNotNull(ImportWarning.DeletedBefore.takeIf { result.again }) + checks
                // Import was left meanwhile: nothing is saved behind the player's back
                if (!mutableOpen.value) {
                    draft = null
                    mutableUi.update { it.copy(working = false, confirm = null) }
                    return
                }
                // Nothing to ask about the same activity either: save opens the run there is
                if (warnings.isEmpty() || importer.sameImport(result.run) != null) {
                    save(result.run)
                } else {
                    draft = result.run to warnings
                    mutableUi.update { it.copy(confirm = warnings.first()) }
                }
            }

            is ImportResult.Imported -> {
                hooks.showImported(result.run)
                mutableUi.update { it.copy(working = false) }
                mutableOpen.value = false
            }

            // Nothing new happened: its detail tells what it did back then
            is ImportResult.AlreadyImported -> {
                mutableUi.update { it.copy(working = false) }
                // Import was left meanwhile (during a download, say): nothing opens over what is there now
                if (!mutableOpen.value) return
                mutableOpen.value = false
                hooks.closeLand()
                hooks.openAlreadyImported(result.run.id)
            }

            is ImportResult.Failed -> {
                val app = session?.appLabel.takeIf { result.error == ImportError.NoRoute }
                mutableUi.update { it.copy(working = false, error = result.error, noRouteApp = app) }
            }
        }
    }

    private companion object {
        /** Marks a file over the size cap (compared by identity). */
        val TOO_LARGE = ByteArray(0)
    }
}
