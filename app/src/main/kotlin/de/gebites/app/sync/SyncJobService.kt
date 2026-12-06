package de.gebites.app.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import de.gebites.app.graph
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * The background sync: uploads waiting runs, pulls the claims and notifies about land taken. Platform JobScheduler
 * (no WorkManager): every 15 minutes with any network, kept across reboots.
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
}

/** Runs one sync per [SyncJob] in the app scope, after the start-up loading; a thin wrapper around [SyncEngine]. */
class SyncJobService : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val graph = graph
        running =
            graph.appScope.launch {
                graph.ready.await()
                graph.sync.syncNow()
                jobFinished(params, false)
            }
        return true
    }

    /** The system stops the job (network gone, time up): cancel, and run again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }
}
