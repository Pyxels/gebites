package de.gebites.app

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class GebitesApplication : Application() {
    lateinit var graph: AppGraph
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        graph = AppGraph(filesDir)
        // A run cut off by the process dying comes back as recording; the activity restarts the service
        graph.recorder.restore()
        scope.launch { graph.runStore.refresh() }
    }
}

/** The graph, from any context of the app. */
val Context.graph: AppGraph get() = (applicationContext as GebitesApplication).graph
