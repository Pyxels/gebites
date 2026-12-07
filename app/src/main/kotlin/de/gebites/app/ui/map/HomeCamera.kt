package de.gebites.app.ui.map

import androidx.compose.runtime.saveable.Saver
import de.gebites.core.geo.Areas
import de.gebites.core.territory.Territory
import org.locationtech.jts.algorithm.InteriorPointArea
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Polygon
import kotlin.math.cos
import kotlin.math.hypot

/**
 * What the home camera framed last: the run (by its start, null for none) and whether there was land then. Kept
 * across a new map view and the app's process (see [HomeFramedSaver]).
 */
data class HomeFramed(
    val runStartedAtMs: Long?,
    val land: Boolean,
)

/** [HomeFramed] as a LongArray for the saved state. */
val HomeFramedSaver: Saver<HomeFramed?, LongArray> =
    Saver(
        save = { f -> f?.let { longArrayOf(it.runStartedAtMs ?: Long.MIN_VALUE, if (it.land) 1 else 0) } },
        restore = { a -> HomeFramed(a[0].takeIf { it != Long.MIN_VALUE }, a[1] == 1L) },
    )

/** What the home camera does when its inputs change. */
enum class HomeCameraAction {
    /** Frames the run, else the land, else the last location or the country. */
    Frame,

    /** Goes back to where the camera was at home. */
    Restore,

    /** Stays where it is. */
    Leave,
}

/**
 * The home camera's decision. Nothing until the map is at home (not in history) and the data is [ready] (loaded
 * runs and land, so a cold start does not frame an empty map first). Then it frames when nothing was [framed] yet,
 * for a run newer than the one framed last ([runStartedAtMs]; an older one after deleting the newest does not count),
 * and once for the first land when there is no run, unless the player has [userMoved] the map since. Otherwise it
 * restores the [hasSaved] home camera.
 */
fun homeCameraAction(
    ready: Boolean,
    framed: HomeFramed?,
    runStartedAtMs: Long?,
    hasLand: Boolean,
    userMoved: Boolean,
    hasSaved: Boolean,
): HomeCameraAction {
    val framedRun = framed?.runStartedAtMs
    return when {
        !ready -> HomeCameraAction.Leave
        framed == null -> HomeCameraAction.Frame
        runStartedAtMs != null && (framedRun == null || runStartedAtMs > framedRun) -> HomeCameraAction.Frame
        runStartedAtMs == null && framedRun == null && hasLand && !framed.land && !userMoved -> HomeCameraAction.Frame
        hasSaved -> HomeCameraAction.Restore
        else -> HomeCameraAction.Leave
    }
}

/** What the camera framed after [action] Frame, from what it framed before. */
fun framedAfter(
    before: HomeFramed?,
    runStartedAtMs: Long?,
    hasLand: Boolean,
): HomeFramed {
    val newest = listOfNotNull(before?.runStartedAtMs, runStartedAtMs).maxOrNull()
    return HomeFramed(newest, hasLand || before?.land == true)
}

/**
 * Where to look when all land does not fit at a sensible zoom: the piece of land whose centre is nearest to [near] (lon, lat), else
 * the largest piece; an interior point of it, null without land.
 */
fun landFocus(
    territory: Territory,
    near: Pair<Double, Double>? = null,
): Coordinate? {
    val pieces =
        territory.byOwner.values.flatMap { land ->
            (0 until land.numGeometries).map { land.getGeometryN(it) as Polygon }
        }
    if (pieces.isEmpty()) return null
    val piece =
        if (near != null) {
            val (lon, lat) = near
            val scale = cos(Math.toRadians(lat))
            pieces.minBy { p ->
                val c = p.envelopeInternal.centre()
                hypot((c.x - lon) * scale, c.y - lat)
            }
        } else {
            pieces.maxBy { Areas.m2(it) }
        }
    return InteriorPointArea.getInteriorPoint(piece)
}
