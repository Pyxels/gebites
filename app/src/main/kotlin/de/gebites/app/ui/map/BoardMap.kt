package de.gebites.app.ui.map

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.view.Gravity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.gebites.app.feedback.MapCapture
import de.gebites.core.PlayerPalette
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.Geo
import org.locationtech.jts.geom.MultiPolygon
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

private const val STYLE_URI = "asset://board-style.json"
private const val MAX_ZOOM = 19.0
private const val FOLLOW_ZOOM = 16.5
private const val FOLLOW_ANIMATION_MS = 500
private const val LAST_KNOWN_ZOOM = 15.0
private const val COUNTRY_ZOOM = 5.0
private const val SINGLE_SPOT_ZOOM = 16.0

/** A run whose extent is below this (in degrees) is shown at [SINGLE_SPOT_ZOOM] around its centre. */
private const val MIN_BOUNDS_DEG = 1e-4
private val GERMANY = LatLng(51.16, 10.45)

/** Room for the summary card under the framed run. */
private val SUMMARY_CARD_SPACE = 320.dp

/** Room above the run in a detail: the status bar and the Back button. */
private val DETAIL_TOP_SPACE = 96.dp

/** Padding at the sides of a framed run, and the least of the map's size it leaves for the run. */
private val FIT_SIDE_SPACE = 64.dp
private val FIT_MIN_ROOM = 64.dp

/** The territory's fill opacity, and what it is dimmed to around a run's detail. */
private const val LAND_OPACITY = 0.88f
private const val LAND_DIMMED_OPACITY = 0.30f
private const val BADGE_DIMMED_OPACITY = 0.45f

/** Which screen the map is under: it decides the camera and what is drawn. */
enum class MapMode { Home, Recording, Summary, Detail }

/**
 * What the map draws: the territory always; while recording the live track, position and pending loops; on the
 * summary the run's track; at home the [savedRuns] (uploaded ones only); at home and on the summary the [pending] land of runs not yet
 * synced. A run's detail ([focusId]) draws its track and its [focusLand] (dashed when [focusPreview]) in the colours
 * of [focusColorIndex] over the dimmed territory. At home the [lostJson] land shows dashed and the [selectedLand]
 * (the land whose story is open) outlined in the colours of [selectedColorIndex]. In history ([historic]) the
 * [territory] is the land at the time shown, and nothing of now (saved runs, pending and lost land) is drawn.
 */
@Immutable
data class BoardMapState(
    val mode: MapMode = MapMode.Home,
    val track: List<TrackPoint> = emptyList(),
    /** Where [track] resumed after a pause. */
    val trackSegmentStarts: List<Int> = emptyList(),
    val savedRuns: List<RecordedRun> = emptyList(),
    val territory: TerritoryRender = TerritoryRender.EMPTY,
    val liveLoops: MultiPolygon = Geo.EMPTY,
    val pending: List<MultiPolygon> = emptyList(),
    val focusLand: MultiPolygon = Geo.EMPTY,
    val focusPreview: Boolean = false,
    val focusColorIndex: Int = 0,
    /** The run whose detail shows. */
    val focusId: String? = null,
    /** The room the detail's card takes at the bottom; null until it is measured (the map waits to frame the run). */
    val focusBottom: Dp? = null,
    val lostJson: String = EMPTY_COLLECTION,
    val selectedLand: MultiPolygon = Geo.EMPTY,
    val selectedColorIndex: Int = 0,
    val historic: Boolean = false,
    /** The run the camera frames at home (never a deleted or refused one); null frames the default view. */
    val cameraRun: RecordedRun? = null,
) {
    val recording: Boolean get() = mode == MapMode.Recording
}

/**
 * The one map of the app, under both screens. Data goes into the GeoJSON sources declared (empty) by the bundled
 * Board style. While recording with [follow], the camera follows each new fix; a pan or zoom calls [onGesture], a
 * tap (not a pan) [onTap] with its position. [capture] holds the map while it is shown, for feedback pictures.
 */
@Composable
fun BoardMap(
    state: BoardMapState,
    follow: Boolean,
    onGesture: () -> Unit,
    modifier: Modifier = Modifier,
    capture: MapCapture? = null,
    onTap: (lon: Double, lat: Double) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val currentOnGesture by rememberUpdatedState(onGesture)
    val currentOnTap by rememberUpdatedState(onTap)
    val mapView =
        remember {
            MapView(context).apply {
                onCreate(null)
                getMapAsync { m ->
                    m.uiSettings.apply {
                        isRotateGesturesEnabled = false
                        isTiltGesturesEnabled = false
                        isCompassEnabled = false
                        isLogoEnabled = false
                        isAttributionEnabled = true
                        attributionGravity = Gravity.BOTTOM or Gravity.START
                    }
                    m.setMaxZoomPreference(MAX_ZOOM)
                    m.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) currentOnGesture()
                    }
                    m.addOnMapClickListener { point ->
                        currentOnTap(point.longitude, point.latitude)
                        false
                    }
                    m.setStyle(Style.Builder().fromUri(STYLE_URI)) { style = it }
                    map = m
                    capture?.map = m
                }
            }
        }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> mapView.onStart()
                    Lifecycle.Event.ON_RESUME -> mapView.onResume()
                    Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                    Lifecycle.Event.ON_STOP -> mapView.onStop()
                    else -> Unit
                }
            }
        lifecycle.addObserver(observer)
        onDispose {
            capture?.map = null
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Edge to edge: keep the attribution above the navigation bar
    val navigationBottom = WindowInsets.navigationBars.getBottom(density)
    LaunchedEffect(map, navigationBottom) {
        val margin = with(density) { 8.dp.roundToPx() }
        map?.uiSettings?.setAttributionMargins(margin, 0, 0, navigationBottom + margin)
    }

    LaunchedEffect(style, state.track, state.trackSegmentStarts, state.recording) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("track")?.setGeoJson(trackFeatures(state.track, state.trackSegmentStarts))
        s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(meFeatures(if (state.recording) state.track else emptyList()))
    }
    LaunchedEffect(style, state.savedRuns, state.mode, state.historic) {
        val s = style ?: return@LaunchedEffect
        val runs = if (state.mode == MapMode.Home && !state.historic) state.savedRuns else emptyList()
        s.getSourceAs<GeoJsonSource>("runs")?.setGeoJson(runsFeatures(runs))
    }
    LaunchedEffect(style, state.liveLoops, state.recording) {
        val s = style ?: return@LaunchedEffect
        val loops = if (state.recording) state.liveLoops else Geo.EMPTY
        s.getSourceAs<GeoJsonSource>("live-loops")?.setGeoJson(liveLoopsFeatures(loops))
    }
    LaunchedEffect(style, state.pending, state.recording) {
        val s = style ?: return@LaunchedEffect
        s
            .getSourceAs<GeoJsonSource>(
                "pending",
            )?.setGeoJson(pendingFeatures(if (state.recording) emptyList() else state.pending))
    }
    LaunchedEffect(style, state.focusLand, state.focusPreview, state.focusColorIndex, state.mode) {
        val s = style ?: return@LaunchedEffect
        val land = if (state.mode == MapMode.Detail) state.focusLand else Geo.EMPTY
        val color = PlayerPalette[state.focusColorIndex.mod(PlayerPalette.size)]
        s.getSourceAs<GeoJsonSource>("focus")?.setGeoJson(focusFeatures(land, color, state.focusPreview))
    }
    // At home only: lost land dashed, the land whose story is open outlined
    LaunchedEffect(style, state.lostJson, state.mode) {
        val s = style ?: return@LaunchedEffect
        val json = if (state.mode == MapMode.Home) state.lostJson else EMPTY_COLLECTION
        s.getSourceAs<GeoJsonSource>("lost")?.setGeoJson(json)
    }
    LaunchedEffect(style, state.selectedLand, state.selectedColorIndex, state.mode) {
        val s = style ?: return@LaunchedEffect
        val land = if (state.mode == MapMode.Home) state.selectedLand else Geo.EMPTY
        val color = PlayerPalette[state.selectedColorIndex.mod(PlayerPalette.size)]
        s.getSourceAs<GeoJsonSource>("selected")?.setGeoJson(outlineFeatures(land, color))
    }
    // A run's detail: the other land steps back
    val dimmed = state.mode == MapMode.Detail
    LaunchedEffect(style, dimmed) {
        val s = style ?: return@LaunchedEffect
        val land = if (dimmed) LAND_DIMMED_OPACITY else LAND_OPACITY
        for (id in listOf("territory-fill", "territory-stripes")) {
            s.getLayerAs<FillLayer>(id)?.setProperties(PropertyFactory.fillOpacity(land))
        }
        s
            .getLayerAs<SymbolLayer>(
                "badges",
            )?.setProperties(PropertyFactory.iconOpacity(if (dimmed) BADGE_DIMMED_OPACITY else 1f))
    }
    // Badge and stripe images first (named by look, so only new looks are drawn; land without its image is
    // invisible), then the land and the badges. Images no longer used go one update later, when the map draws the
    // new ones.
    val images = remember(style) { HashSet<String>() }
    val unused = remember(style) { HashSet<String>() }
    LaunchedEffect(style, state.territory.version) {
        val s = style ?: return@LaunchedEffect
        val territory = state.territory
        val wanted = HashSet<String>()
        for (group in territory.owners) {
            val badge = badgeImage(group)
            wanted += badge
            if (images.add(badge)) s.addImage(badge, BadgeIcons.render(context, group))
            if (!group.isSolo) {
                val stripes = stripeImage(group)
                wanted += stripes
                if (images.add(stripes)) s.addImage(stripes, StripePatterns.render(context, group))
            }
        }
        s.getSourceAs<GeoJsonSource>("territory")?.setGeoJson(territory.landJson)
        s.getSourceAs<GeoJsonSource>("badges")?.setGeoJson(territory.badgesJson)
        for (name in unused - wanted) {
            s.removeImage(name)
            images -= name
        }
        unused.clear()
        unused += images - wanted
    }

    val lastFix = state.track.lastOrNull()
    LaunchedEffect(style, lastFix, follow, state.recording) {
        val m = map
        if (style == null || m == null || !state.recording || !follow || lastFix == null) return@LaunchedEffect
        m.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(lastFix.lat, lastFix.lon), FOLLOW_ZOOM),
            FOLLOW_ANIMATION_MS,
        )
    }

    // Map screen: frame the camera run when the screen shows and whenever it changes (a new run is saved)
    val lastRun = state.cameraRun
    LaunchedEffect(style, state.mode, lastRun?.id) {
        val m = map
        if (style == null || m == null || state.mode != MapMode.Home) return@LaunchedEffect
        // Room for the title card at the top and the Run button at the bottom
        val camera = fitCamera(lastRun?.points.orEmpty(), density, mapView, top = 200.dp, bottom = 160.dp)
        m.moveCamera(camera ?: fallbackCamera(context))
    }
    // Summary: frame the run above the bottom card
    LaunchedEffect(style, state.mode, state.track) {
        val m = map
        if (style == null || m == null || state.mode != MapMode.Summary) return@LaunchedEffect
        fitCamera(state.track, density, mapView, top = 64.dp, bottom = SUMMARY_CARD_SPACE)?.let(m::moveCamera)
    }
    // A run's detail: frame its track and land above the card, once the card is measured and again for another run
    // or other land (a preview replaced by the claim); not when the card changes height, which would undo a pan
    val focusEnvelope = state.focusLand.envelopeInternal
    val cardMeasured = state.focusBottom != null
    LaunchedEffect(style, state.mode, state.focusId, focusEnvelope, cardMeasured) {
        val m = map
        val bottom = state.focusBottom
        if (style == null || m == null || state.mode != MapMode.Detail || bottom == null) return@LaunchedEffect
        val corners =
            if (focusEnvelope.isNull) {
                emptyList()
            } else {
                listOf(LatLng(focusEnvelope.maxY, focusEnvelope.maxX), LatLng(focusEnvelope.minY, focusEnvelope.minX))
            }
        fitCamera(
            state.track,
            density,
            mapView,
            top = DETAIL_TOP_SPACE,
            bottom = bottom + 16.dp,
            extra = corners,
        )?.let(m::moveCamera)
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/**
 * Frames [points] and [extra] with 64 dp at the sides; null without any. The paddings shrink to leave at least 64 dp
 * of the [view] for the run (rotated, in split screen), so the camera never gets an impossible zoom.
 */
private fun fitCamera(
    points: List<TrackPoint>,
    density: Density,
    view: MapView,
    top: Dp,
    bottom: Dp,
    extra: List<LatLng> = emptyList(),
): CameraUpdate? {
    val all = points.map { LatLng(it.lat, it.lon) } + extra
    if (all.isEmpty()) return null
    val north = all.maxOf { it.latitude }
    val south = all.minOf { it.latitude }
    val east = all.maxOf { it.longitude }
    val west = all.minOf { it.longitude }
    if (north - south < MIN_BOUNDS_DEG && east - west < MIN_BOUNDS_DEG) {
        return CameraUpdateFactory.newLatLngZoom(LatLng((north + south) / 2, (east + west) / 2), SINGLE_SPOT_ZOOM)
    }
    val minRoom = with(density) { FIT_MIN_ROOM.roundToPx() }
    val sidePx = with(density) { FIT_SIDE_SPACE.roundToPx() }
    val side = fitPadding(sidePx, sidePx, view.width, minRoom).first
    val (topPx, bottomPx) =
        fitPadding(with(density) { top.roundToPx() }, with(density) { bottom.roundToPx() }, view.height, minRoom)
    return CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, east, south, west), side, topPx, side, bottomPx)
}

/**
 * The paddings [start] and [end] at both ends of a map side of [size] px, scaled down together so at least [minRoom]
 * px stay between them; unchanged while the map has no size yet.
 */
internal fun fitPadding(
    start: Int,
    end: Int,
    size: Int,
    minRoom: Int,
): Pair<Int, Int> {
    val room = (size - minRoom).coerceAtLeast(0)
    if (size <= 0 || start + end <= room) return start to end
    val scale = room.toDouble() / (start + end)
    return (start * scale).toInt() to (end * scale).toInt()
}

private fun fallbackCamera(context: Context): CameraUpdate {
    lastKnownGps(context)?.let { return CameraUpdateFactory.newLatLngZoom(it, LAST_KNOWN_ZOOM) }
    return CameraUpdateFactory.newLatLngZoom(GERMANY, COUNTRY_ZOOM)
}

private fun lastKnownGps(context: Context): LatLng? {
    val granted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    return try {
        manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { LatLng(it.latitude, it.longitude) }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
