package de.gebites.app.ui.map

import androidx.compose.runtime.Immutable
import de.gebites.app.run.DisplayLine

/**
 * The lines of my uploaded runs ready for the map: their GeoJSON ([json], see [runsFeatures]) and how many runs it
 * draws ([count]). The map takes the data only when the [version] is new; showing and hiding the lines sends none.
 */
@Immutable
class RunsRender(
    val json: String,
    val version: Long,
    val count: Int,
) {
    companion object {
        val EMPTY = RunsRender(EMPTY_COLLECTION, -1, 0)

        /** Builds the render of [lines]; costly with many runs, so off the main thread. */
        fun of(
            lines: List<DisplayLine>,
            version: Long,
        ): RunsRender {
            val features = runsFeatures(lines)
            return RunsRender(features.toJson(), version, features.features().orEmpty().size)
        }
    }
}
