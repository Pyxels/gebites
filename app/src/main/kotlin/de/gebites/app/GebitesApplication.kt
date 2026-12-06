package de.gebites.app

import android.app.Application
import android.content.Context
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
        // The files first, then the sync loop (it reads them); requests made meanwhile wait in its channel
        scope.launch {
            graph.claimLog.load()
            graph.syncStore.load()
            graph.runStore.refresh()
            graph.sync.start()
        }
    }
}

/** The graph, from any context of the app. */
val Context.graph: AppGraph get() = (applicationContext as GebitesApplication).graph
