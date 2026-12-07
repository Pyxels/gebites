package de.gebites.app

import android.app.Application
import android.content.Context
import de.gebites.app.run.RecordingState
import de.gebites.app.sync.RunWatchJob
import de.gebites.app.sync.SyncJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class GebitesApplication : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        graph = AppGraph(this)
        val scope = graph.appScope
        // A run cut off by the process dying comes back as recording (off the main thread: loop replay); the
        // activity restarts the service once it is done
        scope.launch { graph.recorder.restore() }
        // The files first, then the sync loop and the background job (they read them); requests made meanwhile wait
        scope.launch {
            try {
                graph.notifier.createChannel()
                graph.interruptNotifier.createChannel()
                graph.seasonNotifier.createChannel()
                graph.garminNotifier.createChannel()
                graph.claimLog.load()
                graph.syncStore.load()
                graph.runStore.refresh()
            } finally {
                graph.ready.complete(Unit)
            }
            graph.sync.start()
        }
        // The periodic background sync, which also tells about land taken: only with an account (idempotent;
        // persisted across reboots)
        scope.launch {
            graph.identity.identity
                .map { it != null }
                .distinctUntilChanged()
                .collect { registered ->
                    val app = this@GebitesApplication
                    if (registered) SyncJob.schedule(app) else SyncJob.cancel(app)
                }
        }
        // "Run interrupted" needs no network: its own job, only while a run records (decided once restored)
        scope.launch {
            graph.recorder.isRestored.first { it }
            graph.recorder.state
                .map { it is RecordingState.Recording }
                .distinctUntilChanged()
                .collect { recording ->
                    if (recording) {
                        RunWatchJob.schedule(this@GebitesApplication)
                    } else {
                        RunWatchJob.cancel(this@GebitesApplication)
                    }
                }
        }
    }
}

/** The graph, from any context of the app. */
val Context.graph: AppGraph get() = (applicationContext as GebitesApplication).graph
