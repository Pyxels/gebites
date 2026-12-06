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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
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

/** What the map draws: the live track while recording, else the saved runs. */
@Immutable
data class BoardMapState(
    val track: List<TrackPoint> = emptyList(),
    val savedRuns: List<RecordedRun> = emptyList(),
    val recording: Boolean = false,
)

/**
 * The one map of the app, under both screens. Data goes into the GeoJSON sources declared (empty) by the bundled
 * Board style. While recording with [follow], the camera follows each new fix; a pan or zoom calls [onGesture].
 */
@Composable
fun BoardMap(
    state: BoardMapState,
    follow: Boolean,
    onGesture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val currentOnGesture by rememberUpdatedState(onGesture)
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
                    m.setStyle(Style.Builder().fromUri(STYLE_URI)) { style = it }
                    map = m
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

    LaunchedEffect(style, state.track) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("track")?.setGeoJson(trackFeatures(state.track))
        s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(meFeatures(state.track))
    }
    LaunchedEffect(style, state.savedRuns, state.recording) {
        val s = style ?: return@LaunchedEffect
        val runs = if (state.recording) emptyList() else state.savedRuns
        s.getSourceAs<GeoJsonSource>("runs")?.setGeoJson(runsFeatures(runs))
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

    // Map screen: frame the last saved run when the screen shows and whenever a new run is saved
    val lastRun = state.savedRuns.lastOrNull()
    LaunchedEffect(style, state.recording, lastRun?.id) {
        val m = map
        if (style == null || m == null || state.recording) return@LaunchedEffect
        m.moveCamera(homeCamera(context, lastRun, density))
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun homeCamera(
    context: Context,
    lastRun: RecordedRun?,
    density: Density,
): CameraUpdate {
    val points = lastRun?.points.orEmpty()
    if (points.isNotEmpty()) {
        val north = points.maxOf { it.lat }
        val south = points.minOf { it.lat }
        val east = points.maxOf { it.lon }
        val west = points.minOf { it.lon }
        if (north - south < MIN_BOUNDS_DEG && east - west < MIN_BOUNDS_DEG) {
            return CameraUpdateFactory.newLatLngZoom(LatLng((north + south) / 2, (east + west) / 2), SINGLE_SPOT_ZOOM)
        }
        // Room for the title card at the top and the Run button at the bottom
        val side = with(density) { 64.dp.roundToPx() }
        val top = with(density) { 200.dp.roundToPx() }
        val bottom = with(density) { 160.dp.roundToPx() }
        return CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, east, south, west), side, top, side, bottom)
    }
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
