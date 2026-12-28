package de.gebites.app.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import de.gebites.app.AppGraph
import de.gebites.app.graph
import de.gebites.app.guarded
import de.gebites.app.imports.ServerFetch
import de.gebites.app.imports.garmin.GarminCheck
import de.gebites.app.imports.garmin.GarminTrigger
import de.gebites.app.imports.toFetch
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.notify.fetchNotices
import de.gebites.app.notify.garminImportNotice
import de.gebites.app.notify.garminSkipNotice
import de.gebites.app.notify.hasNewImports
import de.gebites.app.notify.withOpenLoop
import de.gebites.app.notify.withPhoneGarminTold
import de.gebites.app.notify.withTold
import de.gebites.app.run.LocationService
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.RunTrackDto
import de.gebites.core.geo.GeoCodec
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.locationtech.jts.geom.MultiPolygon

/**
 * The background sync: uploads waiting runs, pulls the world and notifies about land taken. Platform JobScheduler
 * (no WorkManager): every 15 minutes with any network, kept across reboots, and only while this phone has an account
 * (nothing to sync before).
 */
object SyncJob {
    /** Also for `adb shell cmd jobscheduler run -f de.gebites.app 1`. */
    const val ID = 1

    private val PERIOD_MS = TimeUnit.MINUTES.toMillis(15)
    private val FLEX_MS = TimeUnit.MINUTES.toMillis(5)

    /** Schedules the job unless it already is; call off the main thread (a call into the system). */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(ID) != null) return
        val job =
            JobInfo
                .Builder(ID, ComponentName(context, SyncJobService::class.java))
                .setPeriodic(PERIOD_MS, FLEX_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
        scheduler.schedule(job)
    }

    /** No account (any more): no job. */
    fun cancel(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(ID)
    }
}

/**
 * "Run interrupted" without a network: while a run records, a job every 15 minutes with no constraints checks that
 * its location service still runs. The process dying takes the service (and its flag) along; the job starts the
 * process again, which restores the run, and tells the player to open the app. Kept across reboots (a reboot
 * interrupts a run too); cancelled once no run records.
 */
object RunWatchJob {
    /** Also for `adb shell cmd jobscheduler run -f de.gebites.app 2`. */
    const val ID = 2

    private val PERIOD_MS = TimeUnit.MINUTES.toMillis(15)
    private val FLEX_MS = TimeUnit.MINUTES.toMillis(5)

    /** Schedules the job unless it already is; call off the main thread. */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(ID) != null) return
        val job =
            JobInfo
                .Builder(ID, ComponentName(context, SyncJobService::class.java))
                .setPeriodic(PERIOD_MS, FLEX_MS)
                .setPersisted(true)
                .build()
        scheduler.schedule(job)
    }

    fun cancel(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(ID)
    }
}

/**
 * Runs [SyncJob] and [RunWatchJob] in the app scope; a thin wrapper. Both first check for a run that still records
 * without its location service ("Run interrupted"); the sync job then, after the start-up loading, checks Garmin
 * (with a key), tells about activities that check skipped, syncs, and tells about Garmin runs it imported, about
 * the runs the server's own checks fetched and about last month once it is final.
 */
class SyncJobService : JobService() {
    /** Both jobs can run at once: each by its id. */
    private val running = RunningJobs()

    override fun onStartJob(params: JobParameters): Boolean {
        val graph = graph
        val job =
            graph.appScope.launch(start = CoroutineStart.LAZY) {
                graph.recorder.isRestored.first { it }
                graph.interruptNotifier.check(graph.recorder.state.value, LocationService.running, graph.foreground)
                if (params.jobId == SyncJob.ID) {
                    graph.ready.await()
                    // Garmin first, so a new run uploads with this sync
                    val garmin =
                        guarded("Garmin check", GarminCheck.NONE) { graph.garmin.check(GarminTrigger.Background) }
                    // "Garmin run skipped", before the sync: the check has them down as told, and a sync can be cut off
                    guarded("Garmin skip notification", Unit) {
                        val now = graph.clock()
                        val skips = garmin.skipsToTell.mapNotNull { garminSkipNotice(it, now) }
                        graph.garminNotifier.postSkipped(skips, graph.foreground, now)
                    }
                    guarded("Garmin activities told", Unit) { keepPhoneGarminTold(graph) }
                    // Asked for before the sync, so the sync brings the claims of all the runs it lists
                    val askedAt = graph.clock()
                    val fetched = guarded("Fetched runs", emptyList()) { serverFetches(graph) }
                    if (fetched.any { hasNewImports(it, graph.syncStore.state.value) }) graph.sync.expectServerRuns()
                    graph.sync.syncNow()
                    // "Garmin run imported", with what it did once this sync brought the claim back
                    guarded("Garmin notification", Unit) {
                        val claims = graph.world.state.value
                        val notices =
                            garmin.imported.map {
                                garminImportNotice(
                                    it,
                                    claims,
                                    graph.syncStore.state.value,
                                    graph.identity.identity.value
                                        ?.playerId,
                                    graph.clock(),
                                )
                            }
                        graph.garminNotifier.post(notices, graph.foreground)
                    }
                    // The same for what the server fetched; after a sync that failed the next job tells
                    if ((graph.sync.lastOkMs.value ?: 0) >= askedAt) {
                        fetched.forEach { guarded("${it.source} notification", Unit) { tellFetched(graph, it) } }
                    }
                    // Last month final: "November is final", once
                    val me = graph.identity.identity.value
                    guarded("Season notification", Unit) {
                        graph.seasonNotifier.check(
                            graph.world.scores.value,
                            me?.playerId,
                            graph.clock(),
                            graph.sync.lastOkMs.value,
                            graph.foreground,
                        )
                    }
                }
                jobFinished(params, false)
            }
        running.start(params.jobId, job)
        return true
    }

    /**
     * What the server's own checks fetched: Polar, and Garmin unless only this phone holds my key. A state
     * the server did not give is left out.
     */
    private suspend fun serverFetches(graph: AppGraph): List<ServerFetch> =
        listOfNotNull(
            stateOf(graph) { it.polarState().toFetch() },
            garminOnServer(graph),
        )

    /** Asked for whenever this phone has no key: one may have been given to the server in the web app since. */
    private suspend fun garminOnServer(graph: AppGraph): ServerFetch? {
        if (graph.garmin.ui.value.hasKey && !graph.garminPlace.onServer.value) return null
        val state = stateOf(graph) { it.garminState().toFetch() }
        if (state != null && state.connected != graph.garminPlace.onServer.value) graph.garminPlace.refresh()
        return state
    }

    /** What this phone's own check found is told by it (or listed on Import), not again should the server find it. */
    private fun keepPhoneGarminTold(graph: AppGraph) {
        val ids =
            graph.garmin.ui.value.rows
                .map { it.id.toString() }
        val data = graph.syncStore.state.value
        if (data.withPhoneGarminTold(ids) === data) return
        try {
            graph.syncStore.update { it.withPhoneGarminTold(ids) }
        } catch (_: IOException) {
            // The next job tries again
        }
    }

    private suspend fun stateOf(
        graph: AppGraph,
        ask: (GebitesApi) -> ServerFetch,
    ): ServerFetch? =
        try {
            graph.sync.withAccount(ask)
        } catch (_: ApiError) {
            null
        }

    /** Tells about the runs in [fetched] not told yet; while the app is on screen they only count as told. */
    private suspend fun tellFetched(
        graph: AppGraph,
        fetched: ServerFetch,
    ) {
        val me = graph.identity.identity.value ?: return
        val now = graph.clock()
        val data = graph.syncStore.state.value
        val claims = graph.world.state.value
        val mine = graph.runStore.runs.value
        val notices =
            fetchNotices(
                fetched,
                claims,
                data,
                me.playerId,
                now,
                onPhone = { id -> mine.any { it.id == id } },
                startOf = { id -> myRunStart(id, mine, data) },
            )
        val imported =
            if (graph.foreground || notices.imported.isEmpty()) {
                emptyList()
            } else {
                graph.sync.withAccount { api ->
                    notices.imported.map { notice ->
                        guarded("Open loop of ${notice.runId}", notice) {
                            notice.withOpenLoop(claims, data, now, { trackOf(api, it) }, { landOf(api, it) })
                        }
                    }
                }
            }
        try {
            // First, so a job cut off never tells twice
            graph.syncStore.update { it.withTold(fetched.source, notices.toldAfter) }
        } catch (_: IOException) {
            // The next job tries again
            return
        }
        graph.garminNotifier.post(imported, graph.foreground)
        graph.garminNotifier.postSkipped(notices.skipped, graph.foreground, now)
    }

    private fun trackOf(
        api: GebitesApi,
        runId: String,
    ): RunTrackDto? =
        try {
            api.runTrack(runId)
        } catch (_: ApiError) {
            null
        }

    /** The land of [claim], which the synced claims come without. */
    private fun landOf(
        api: GebitesApi,
        claim: ClaimDto,
    ): MultiPolygon? =
        try {
            api
                .claims(claim.seq - 1, 1)
                .firstOrNull { it.seq == claim.seq }
                ?.let { GeoCodec.fromCoords(it.coordinates) }
        } catch (_: ApiError) {
            null
        }

    /** The system stops the job (network gone, time up): cancel it (only this one), and run again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        running.stop(params.jobId)
        return true
    }
}

/** The coroutines of running jobs by job id: each removed when it ends, or cancelled by id. */
class RunningJobs {
    private val jobs = ConcurrentHashMap<Int, Job>()

    /** Registers [job] under [id] (cancelling one left there) and starts it. */
    fun start(
        id: Int,
        job: Job,
    ) {
        jobs.put(id, job)?.cancel()
        job.invokeOnCompletion { jobs.remove(id, job) }
        job.start()
    }

    /** Cancels and forgets the job [id], if one runs. */
    fun stop(id: Int) {
        jobs.remove(id)?.cancel()
    }

    /** The ids running now. */
    fun ids(): Set<Int> = jobs.keys.toSet()
}
