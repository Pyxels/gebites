package de.gebites.app.ui.map

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PointF
import android.graphics.RectF
import android.location.LocationManager
import android.os.SystemClock
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import de.gebites.app.run.RunMeta
import de.gebites.app.ui.HistoryOutline
import de.gebites.app.ui.MapFrame
import de.gebites.app.ui.PickTarget
import de.gebites.app.ui.PlayerTrackUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.PlayerPalette
import de.gebites.core.TrackPoint
import de.gebites.core.geo.Geo
import kotlinx.coroutines.delay
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point
import kotlin.math.hypot

private const val STYLE_URI = "asset://board-style.json"
private const val MAX_ZOOM = 19.0
private const val FOLLOW_ZOOM = 16.5
private const val FOLLOW_ANIMATION_MS = 500
private const val LAST_KNOWN_ZOOM = 15.0
private const val COUNTRY_ZOOM = 5.0
private const val SINGLE_SPOT_ZOOM = 16.0

/** Picking a landmark spot zooms in at least this far, so 300 m show clearly. */
private const val PICK_ZOOM = 15.0

/** "My location" at home zooms in at least this far, to the streets around me. */
private const val MY_LOCATION_ZOOM = 15.0

/** How long the dot of "My location" shows: a single fix, not followed. */
private const val MY_LOCATION_DOT_MS = 60_000L

/** While the camera moves in picking mode, the pin's spot is told at most this often. */
private const val PICK_REPORT_MS = 150L

/** A run whose extent is below this (in degrees) is shown at [SINGLE_SPOT_ZOOM] around its centre. */
private const val MIN_BOUNDS_DEG = 1e-4
private val GERMANY = LatLng(51.16, 10.45)

/** Room above the run in a detail: the status bar and the Back button. */
private val DETAIL_TOP_SPACE = 96.dp

/** All land is framed at most this far out; land spread wider is shown around [landFocus] at this zoom. */
private const val LAND_MIN_ZOOM = 11.0

/**
 * Room above and below the land framed at home (besides the system bars): the header, and the dock with "My location"
 * over it (as the web app's insets).
 */
private val HOME_TOP_SPACE = 180.dp
private val HOME_BOTTOM_SPACE = 200.dp

/** Padding at the sides of a framed run, and the least of the map's size it leaves for the run. */
private val FIT_SIDE_SPACE = 64.dp
private val FIT_MIN_ROOM = 64.dp

/** The territory's fill opacity, and what it is dimmed to around a run's detail. */
private const val LAND_OPACITY = 0.88f
private const val LAND_DIMMED_OPACITY = 0.30f

/** The glow around land in its owner's colour, as in the board style. */
private const val GLOW_OPACITY = 0.2f
private const val BADGE_DIMMED_OPACITY = 0.45f

/** The claim reached in history shows outlined for its hold, then fades out over this. */
private const val REACHED_FADE_MS = 500

/** How far around a tap (beyond the badge or landmark itself) a badge or landmark counts as tapped. */
private val BADGE_TAP_SLOP = 12.dp

/** Which screen the map is under: it decides the camera and what is drawn. */
enum class MapMode { Home, Recording, Summary, Detail }

/** A spot that stays [bottom] above the lower edge of the map, but below [top]: once per tap ([key]) and room. */
@Immutable
data class MapReveal(
    val key: Long,
    val lon: Double,
    val lat: Double,
    val top: Dp,
    val bottom: Dp,
)

/**
 * What the map draws: the territory always; while recording the live track, position and pending loops; on the
 * summary the run's track; at home the [runs] (uploaded ones only); at home and on the summary the [pending] land of runs not yet
 * synced. A run's detail ([focusId]) draws its track and its [focusLand] (dashed when [focusPreview]) in the colours
 * of [focusColorIndex] over the dimmed territory. At home the [lostJson] land shows dashed and the [selectedLand]
 * (the land whose story is open, or what the loss picked in a player view took) outlined in the colours of
 * [selectedColorIndex].
 * A player view, a land story and a landmark keep the land of [highlightKeys] bright and dim the rest (all of it while a run is picked there: that
 * run's land shows as [focusLand], as in its detail, without my saved runs, pending and lost land), and the camera
 * goes to its [frame] above its card ([frameBottom]). In history ([historic]) the [territory] is the land at the time shown, and nothing of now (saved runs, pending and lost land) is drawn;
 * the claim reached there ([reached]) shows outlined in its claimer's colours for a moment (at home the land of an
 * aging step, the same way), and the camera goes to its bounds, if it has any, above history's panel ([frameBottom]). The [landmarks] draw
 * above the land and its badges (those of then in history), dimmed like the badges. My own
 * lines and land (track, position, live loops, pending land, saved runs) take the colours of [myColorIndex]. While
 * [picking] a landmark spot the [pickCircles] show around the landmarks and the camera goes to each [pickTarget]. At
 * home the camera goes to each [myLocation] and my position shows there.
 */
@Immutable
data class BoardMapState(
    val mode: MapMode = MapMode.Home,
    val track: List<TrackPoint> = emptyList(),
    /** Where [track] resumed after a pause. */
    val trackSegmentStarts: List<Int> = emptyList(),
    val runs: RunsRender = RunsRender.EMPTY,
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
    /** The room the summary's card takes at the bottom; null until it is measured (the map waits to frame the run). */
    val summaryBottom: Dp? = null,
    val lostJson: String = EMPTY_COLLECTION,
    /** At home: my land about to age, its edge dashed in amber. */
    val dueLand: List<MultiPolygon> = emptyList(),
    val selectedLand: MultiPolygon = Geo.EMPTY,
    val selectedColorIndex: Int = 0,
    /** At home: the owner set keys of the land a player view keeps bright; the other land is dimmed. Null dims nothing. */
    val highlightKeys: List<String>? = null,
    /** At home: what the camera frames, each time its key changes, once [frameBottom] is measured. */
    val frame: MapFrame? = null,
    /** The room the player view's card (in history: its panel) takes at the bottom; null until it is measured. */
    val frameBottom: Dp? = null,
    /** The room from the top of the screen that the header and the cards under it take; 0 until it is measured. */
    val frameTop: Dp = 0.dp,
    /** At home and in history: a spot tapped that the card it opened must not cover. */
    val reveal: MapReveal? = null,
    val historic: Boolean = false,
    /**
     * In history: the claim the time shown last passed or landed on, outlined and faded out; each one anew. At home:
     * the land of an aging step tapped, the same way; the land a news card shows, until the card goes.
     */
    val reached: HistoryOutline? = null,
    /** The run the camera frames at home (never a deleted or refused one); null frames all land, else the default view. */
    val cameraRun: RunMeta? = null,
    val myColorIndex: Int = 0,
    /** The runs and the land are loaded: the home camera waits for it (see [homeCameraAction]). */
    val cameraReady: Boolean = true,
    val landmarks: LandmarkRender = LandmarkRender.EMPTY,
    /** Picking a spot for a landmark: the map reports its centre (under the pin) as it moves. */
    val picking: Boolean = false,
    /** Where the camera goes while picking, once per key (the spot long pressed, my location). */
    val pickTarget: PickTarget? = null,
    /**
     * At home: "My location" tapped, the last known position, keyed by the tap's [SystemClock.elapsedRealtime]; the
     * camera goes there once per key and my position shows there as a dot for a minute. Null: none.
     */
    val myLocation: PickTarget? = null,
    /** The circles around the landmarks while picking, as GeoJSON. */
    val pickCircles: String = EMPTY_COLLECTION,
    /** Raised while picking when the map should tell its centre again. */
    val pickRead: Int = 0,
    /**
     * On the summary and in a run's detail: the straight line back of a run closed by hand (rule 21), from its last
     * point to its start, drawn dashed over the track (also while "Close the loop" asks, as a preview). Empty: none.
     */
    val closeLine: List<TrackPoint> = emptyList(),
    /**
     * At home, in a player view: the track of the run picked there, as uploaded (with its line back dashed when it was
     * closed by hand), in its runner's colours over its land; the same in the detail of another player's run. Null:
     * none.
     */
    val playerTrack: PlayerTrackUi? = null,
    /**
     * The map shows with nothing over it (at home, on a run's summary): land it has not shown yet stamps in (Look >
     * Motion).
     */
    val stamps: Boolean = false,
    /**
     * In a run's detail: the run plays back (Look > Motion) once the camera framed it with its track. Never while
     * recording.
     */
    val playback: Boolean = false,
    /** Raised to play the run of [playback] again (Replay run). */
    val playbackKey: Int = 0,
) {
    val recording: Boolean get() = mode == MapMode.Recording

    /**
     * At home, a run picked in a player view shows its [focusLand]: as in a run's detail, my saved runs, pending land
     * and lost land stay hidden until it is unpicked.
     */
    val runFocusedAtHome: Boolean get() = mode == MapMode.Home && !historic && !focusLand.isEmpty

    /** The lines of my [runs] show at home only: not in history, and not while a run picked in a player view shows. */
    val runsShown: Boolean get() = mode == MapMode.Home && !historic && !runFocusedAtHome
}

/**
 * The one map of the app, under both screens. Data goes into the GeoJSON sources declared (empty) by the bundled
 * Board style. While recording with [follow], the camera follows each new fix; a pan or zoom calls [onGesture], a
 * tap (not a pan) [onTap] with its position and either the key of the badge tapped or the id of the landmark tapped,
 * whichever is nearer (each the nearest within [BADGE_TAP_SLOP]; both null off them). [capture] holds the map while it is shown, for
 * feedback pictures. A long press calls [onLongPress] with its position. While [BoardMapState.picking] the map calls
 * [onCentre] with the position at its centre when the camera comes to rest (settled) and at most every
 * [PICK_REPORT_MS] while it moves, and [onReachTarget] once it went to a [BoardMapState.pickTarget] (so a new map
 * view does not go there again). At home it calls [onHomeIdle] with the camera's target each time the camera comes to
 * rest, and [onFrame] once it went to a [BoardMapState.frame].
 *
 * At home the camera follows [homeCameraAction]: it frames the [BoardMapState.cameraRun] (all land without one) when
 * the map first shows and for a newer run; else it stays where it was at home, also after another screen, a new map
 * view or a new process (it is saved).
 */
@Composable
fun BoardMap(
    state: BoardMapState,
    follow: Boolean,
    onGesture: () -> Unit,
    modifier: Modifier = Modifier,
    capture: MapCapture? = null,
    onTap: (lon: Double, lat: Double, badge: String?, landmark: String?) -> Unit = { _, _, _, _ -> },
    onLongPress: (lon: Double, lat: Double) -> Unit = { _, _ -> },
    onCentre: (lon: Double, lat: Double, settled: Boolean) -> Unit = { _, _, _ -> },
    onReachTarget: (key: Long) -> Unit = {},
    onHomeIdle: (lon: Double, lat: Double) -> Unit = { _, _ -> },
    /** The newest claim the map showed (Look > Motion); null: none yet. */
    stampSeen: Long? = null,
    /** The map showed the claims up to a seq: stamped in, or out of view. */
    onStampMark: (Long) -> Unit = {},
    /** When the map last showed the land's aging steps (Look > Motion); null: never. */
    agingSeen: Long? = null,
    /** The map showed the land's aging steps as of a time: faded, or out of view. */
    onAgingMark: (Long) -> Unit = {},
    onFrame: (MapFrame) -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val currentOnGesture by rememberUpdatedState(onGesture)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentMode by rememberUpdatedState(state.mode)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnCentre by rememberUpdatedState(onCentre)
    val currentOnTargetApplied by rememberUpdatedState(onReachTarget)
    val currentOnHomeIdle by rememberUpdatedState(onHomeIdle)
    val currentPicking by rememberUpdatedState(state.picking)
    // The camera at home (see saveCamera), what it last framed there and whether the player moved it since, kept
    // across screens, a new map view and a new process
    var homeCamera by rememberSaveable { mutableStateOf<DoubleArray?>(null) }
    var homeFramed by rememberSaveable(stateSaver = HomeFramedSaver) { mutableStateOf<HomeFramed?>(null) }
    var userMoved by rememberSaveable { mutableStateOf(false) }
    // The key of the last "My location" the camera went to: each goes once
    var myLocationApplied by rememberSaveable { mutableLongStateOf(0L) }
    // Set once this map view's camera was put at home: before that its idle camera is the default, not worth saving
    var placed by remember { mutableStateOf(false) }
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
                        // The app shows its own (see MapAttribution)
                        isAttributionEnabled = false
                    }
                    m.setMaxZoomPreference(MAX_ZOOM)
                    m.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                            if (currentMode == MapMode.Home) userMoved = true
                            currentOnGesture()
                        }
                    }
                    m.addOnCameraIdleListener {
                        if (currentMode == MapMode.Home && placed) {
                            val p = m.cameraPosition
                            homeCamera = saveCamera(p)
                            p.target?.let { currentOnHomeIdle(it.longitude, it.latitude) }
                        }
                        if (currentPicking) {
                            centreOf(m, this)?.let { currentOnCentre(it.longitude, it.latitude, true) }
                        }
                    }
                    // While the camera moves the pin's spot follows, but not with every frame
                    var reportedAt = 0L
                    m.addOnCameraMoveListener {
                        val now = SystemClock.uptimeMillis()
                        if (currentPicking && now - reportedAt >= PICK_REPORT_MS) {
                            reportedAt = now
                            centreOf(m, this)?.let { currentOnCentre(it.longitude, it.latitude, false) }
                        }
                    }
                    m.addOnMapLongClickListener { point ->
                        currentOnLongPress(point.longitude, point.latitude)
                        true
                    }
                    val slop = with(density) { BADGE_TAP_SLOP.toPx() }
                    m.addOnMapClickListener { point ->
                        val (badge, landmark) =
                            nearerHit(
                                nearestAt(m, point, slop, "badges", "key"),
                                nearestAt(m, point, slop, "landmarks", "id"),
                            )
                        currentOnTap(point.longitude, point.latitude, badge, landmark)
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

    val navigationBottom = WindowInsets.navigationBars.getBottom(density)

    LaunchedEffect(style, state.track, state.trackSegmentStarts, state.recording) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("track")?.setGeoJson(trackFeatures(state.track, state.trackSegmentStarts))
    }
    // My position: while recording the last fix; at home (not in history or picking) where "My location" last went,
    // for [MY_LOCATION_DOT_MS] after the tap (a single fix, not followed, so it does not stay as if it were live)
    val homeMe = state.myLocation.takeIf { state.mode == MapMode.Home && !state.historic && !state.picking }
    LaunchedEffect(style, state.track, state.recording, homeMe) {
        val s = style ?: return@LaunchedEffect
        val source = s.getSourceAs<GeoJsonSource>("me") ?: return@LaunchedEffect
        if (state.recording) {
            source.setGeoJson(meFeatures(state.track))
            return@LaunchedEffect
        }
        val left = homeMe?.let { MY_LOCATION_DOT_MS - (SystemClock.elapsedRealtime() - it.key) } ?: 0L
        if (homeMe != null && left > 0) {
            source.setGeoJson(meFeatures(listOf(TrackPoint(homeMe.lat, homeMe.lon, 0L))))
            delay(left)
        }
        source.setGeoJson(meFeatures(emptyList()))
    }
    LaunchedEffect(style, state.closeLine, state.mode) {
        val s = style ?: return@LaunchedEffect
        val shown = state.mode == MapMode.Summary || state.mode == MapMode.Detail
        s
            .getSourceAs<GeoJsonSource>(
                "close-line",
            )?.setGeoJson(trackFeatures(if (shown) state.closeLine else emptyList()))
    }
    // The lines of my runs come ready made (see RunsRender): the map takes them once per render, and hiding them only
    // switches their one layer off, with no data sent
    LaunchedEffect(style, state.runs.version) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("runs")?.setGeoJson(state.runs.json)
    }
    LaunchedEffect(style, state.runsShown) {
        val s = style ?: return@LaunchedEffect
        val visibility = if (state.runsShown) Property.VISIBLE else Property.NONE
        s.getLayerAs<LineLayer>("runs-line")?.setProperties(PropertyFactory.visibility(visibility))
    }
    LaunchedEffect(style, state.liveLoops, state.recording) {
        val s = style ?: return@LaunchedEffect
        val loops = if (state.recording) state.liveLoops else Geo.EMPTY
        s.getSourceAs<GeoJsonSource>("live-loops")?.setGeoJson(liveLoopsFeatures(loops))
    }
    LaunchedEffect(style, state.pending, state.recording, state.runFocusedAtHome) {
        val s = style ?: return@LaunchedEffect
        val pending = if (state.recording || state.runFocusedAtHome) emptyList() else state.pending
        s.getSourceAs<GeoJsonSource>("pending")?.setGeoJson(pendingFeatures(pending))
    }
    LaunchedEffect(style, state.focusLand, state.focusPreview, state.focusColorIndex, state.mode, state.historic) {
        val s = style ?: return@LaunchedEffect
        // A run's detail, and at home the run picked in a player view
        val shown = state.mode == MapMode.Detail || (state.mode == MapMode.Home && !state.historic)
        val land = if (shown) state.focusLand else Geo.EMPTY
        val color = PlayerPalette[state.focusColorIndex.mod(PlayerPalette.size)]
        s.getSourceAs<GeoJsonSource>("focus")?.setGeoJson(focusFeatures(land, color, state.focusPreview))
    }
    // At home only: lost land dashed (not while a run picked in a player view shows), the land whose story is open
    // outlined
    LaunchedEffect(style, state.lostJson, state.mode, state.runFocusedAtHome) {
        val s = style ?: return@LaunchedEffect
        val json = if (state.mode == MapMode.Home && !state.runFocusedAtHome) state.lostJson else EMPTY_COLLECTION
        s.getSourceAs<GeoJsonSource>("lost")?.setGeoJson(json)
    }
    val due = if (state.mode == MapMode.Home && !state.historic) state.dueLand else emptyList()
    LaunchedEffect(style, due) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("due")?.setGeoJson(pendingFeatures(due))
    }
    LaunchedEffect(style, state.selectedLand, state.selectedColorIndex, state.mode) {
        val s = style ?: return@LaunchedEffect
        val land = if (state.mode == MapMode.Home) state.selectedLand else Geo.EMPTY
        val color = PlayerPalette[state.selectedColorIndex.mod(PlayerPalette.size)]
        s.getSourceAs<GeoJsonSource>("selected")?.setGeoJson(outlineFeatures(land, color))
    }
    // A player view, or another player's run's detail: that run's track, never my own track's layers (those stay for
    // my runs)
    val playerTrack =
        state.playerTrack.takeIf { (state.mode == MapMode.Home && !state.historic) || state.mode == MapMode.Detail }
    LaunchedEffect(style, playerTrack) {
        val s = style ?: return@LaunchedEffect
        val track = playerTrack ?: PlayerTrackUi("", 0, emptyList())
        val base = argbToHex(PlayerPalette[track.colorIndex.mod(PlayerPalette.size)].base)
        for (id in listOf("player-track-line", "player-close-line")) {
            s.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineColor(base))
        }
        s.getSourceAs<GeoJsonSource>("player-track")?.setGeoJson(trackFeatures(track.points, track.segmentStarts))
        s.getSourceAs<GeoJsonSource>("player-close-line")?.setGeoJson(trackFeatures(track.closeLine))
    }
    // In history: the claim reached outlined (white casing, claimer's colour), held, then faded out; a newer one
    // starts over, leaving history clears it. Each reach plays once: not again after another screen, the background,
    // a new style or a rotation
    var playedReach by rememberSaveable { mutableLongStateOf(Long.MIN_VALUE) }
    val reached = state.reached
    LaunchedEffect(style, reached?.id) {
        val s = style ?: return@LaunchedEffect
        val source = s.getSourceAs<GeoJsonSource>("reached") ?: return@LaunchedEffect
        if (reached == null || (reached.id == playedReach && !reached.held)) {
            source.setGeoJson(EMPTY_COLLECTION)
            return@LaunchedEffect
        }
        playedReach = reached.id
        val layers = listOfNotNull(s.getLayerAs<LineLayer>("reached-casing"), s.getLayerAs<LineLayer>("reached-line"))
        layers.forEach { it.setProperties(PropertyFactory.lineOpacity(1f)) }
        source.setGeoJson(reached.json)
        // Until another or none takes its place
        if (reached.held) return@LaunchedEffect
        delay(reached.holdMs)
        animate(1f, 0f, animationSpec = tween(REACHED_FADE_MS)) { v, _ ->
            layers.forEach { it.setProperties(PropertyFactory.lineOpacity(v)) }
        }
        source.setGeoJson(EMPTY_COLLECTION)
    }
    // Motion (Look > Motion) while the map shows with nothing over it, the app is on screen and the home camera is
    // placed: land not shown yet stamps in or changes hands, land that reached its next aging step fades
    val resumed by lifecycle.currentStateFlow.collectAsState()
    val stampable =
        state.stamps && !state.historic && !state.recording && (state.mode != MapMode.Home || placed) &&
            resumed.isAtLeast(Lifecycle.State.RESUMED)
    // A new render's land waits for both to draw the old look over it (Look > Motion)
    val motionGate = remember { MotionGate(STAMP_PART, AGING_PART) }
    StampEffect(map, style, mapView, state.territory, stampable, stampSeen, onStampMark, motionGate)
    AgingEffect(map, style, mapView, state.territory, stampable, agingSeen, onAgingMark, motionGate)
    // My own lines and land in my colours
    LaunchedEffect(style, state.myColorIndex) {
        val s = style ?: return@LaunchedEffect
        val color = PlayerPalette[state.myColorIndex.mod(PlayerPalette.size)]
        val base = argbToHex(color.base)
        val pastel = argbToHex(color.pastel)
        for (id in listOf("runs-line", "live-loops-line", "pending-line", "track-line", "close-line")) {
            s.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineColor(base))
        }
        for (id in listOf("live-loops-fill", "pending-fill")) {
            s.getLayerAs<FillLayer>(id)?.setProperties(PropertyFactory.fillColor(pastel))
        }
        for (id in listOf("me-halo", "me-dot")) {
            s.getLayerAs<CircleLayer>(id)?.setProperties(PropertyFactory.circleColor(base))
        }
    }
    // A run's detail: the other land steps back; a player view, a land story and a landmark: all but their owners' land
    val dimmed = state.mode == MapMode.Detail
    val highlight = state.highlightKeys.takeIf { state.mode == MapMode.Home }
    LaunchedEffect(style, dimmed, highlight) {
        val s = style ?: return@LaunchedEffect
        val land = opacityOf(dimmed, highlight, LAND_OPACITY, LAND_DIMMED_OPACITY)
        for (id in listOf("territory-fill", "territory-stripes")) {
            s.getLayerAs<FillLayer>(id)?.setProperties(PropertyFactory.fillOpacity(land))
        }
        for (id in listOf("badges", "landmarks")) {
            s
                .getLayerAs<SymbolLayer>(
                    id,
                )?.setProperties(PropertyFactory.iconOpacity(opacityOf(dimmed, highlight, 1f, BADGE_DIMMED_OPACITY)))
        }
        s
            .getLayerAs<LineLayer>(
                "territory-edge",
            )?.setProperties(PropertyFactory.lineOpacity(opacityOf(dimmed, highlight, 1f, LAND_DIMMED_OPACITY)))
        val glow = opacityOf(dimmed, highlight, GLOW_OPACITY, GLOW_OPACITY * LAND_DIMMED_OPACITY)
        s.getLayerAs<LineLayer>("territory-line")?.setProperties(PropertyFactory.lineOpacity(glow))
    }
    // Badge and stripe images first (named by look, so only new looks are drawn; land without its image is
    // invisible), then the land and the badges, once motion drew the look the map showed before over it ([MotionGate]).
    // Images no longer used go one update later, when the map draws the new ones.
    val images = remember(style) { HashSet<String>() }
    val unused = remember(style) { HashSet<String>() }
    LaunchedEffect(style, state.territory.version) {
        val s = style ?: return@LaunchedEffect
        val territory = state.territory
        val wanted = HashSet<String>()
        for (group in territory.owners) {
            val badge = badgeImage(group)
            wanted += badge
            if (images.add(badge)) s.addImage(badge, LandNames.render(context, group))
            if (!group.isSolo) {
                // Every aging step: motion also draws the look the land had before
                for (percent in AGING_PERCENTS) {
                    val stripes = stripeImage(group, percent)
                    wanted += stripes
                    if (images.add(stripes)) s.addImage(stripes, StripePatterns.render(context, group, percent))
                }
            }
        }
        motionGate.await(territory.version)
        if (!s.live) return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("territory")?.setGeoJson(territory.landJson)
        s.getSourceAs<GeoJsonSource>("badges")?.setGeoJson(territory.badgesJson)
        for (name in unused - wanted) {
            s.removeImage(name)
            images -= name
        }
        unused.clear()
        unused += images - wanted
    }
    // The landmarks the same way: marker images first (named by look), then the points; unused images go one update
    // later
    val markerImages = remember(style) { HashSet<String>() }
    val markersUnused = remember(style) { HashSet<String>() }
    LaunchedEffect(style, state.landmarks) {
        val s = style ?: return@LaunchedEffect
        val wanted = HashSet<String>()
        for (marker in state.landmarks.markers) {
            val name = landmarkImage(marker)
            wanted += name
            if (markerImages.add(name)) s.addImage(name, MarkerIcons.render(context, marker))
        }
        s.getSourceAs<GeoJsonSource>("landmarks")?.setGeoJson(state.landmarks.json)
        for (name in markersUnused - wanted) {
            s.removeImage(name)
            markerImages -= name
        }
        markersUnused.clear()
        markersUnused += markerImages - wanted
    }
    // Picking a landmark spot: the circles around the landmarks, the centre at once (the pin stands on it), and the
    // camera to each spot asked for, without the home padding so the centre is the pin's
    LaunchedEffect(style, state.pickCircles, state.picking) {
        val s = style ?: return@LaunchedEffect
        s
            .getSourceAs<GeoJsonSource>(
                "pick-circles",
            )?.setGeoJson(if (state.picking) state.pickCircles else EMPTY_COLLECTION)
    }
    // The centre once on entering, and again each time it is asked for (after the sheet closed)
    LaunchedEffect(map, state.picking, state.pickRead) {
        val m = map ?: return@LaunchedEffect
        if (state.picking) centreOf(m, mapView)?.let { currentOnCentre(it.longitude, it.latitude, true) }
    }
    val pickTarget = state.pickTarget
    LaunchedEffect(map, style, pickTarget?.key) {
        val m = map ?: return@LaunchedEffect
        if (style == null || pickTarget == null || !state.picking) return@LaunchedEffect
        val camera =
            CameraPosition
                .Builder()
                .target(LatLng(pickTarget.lat, pickTarget.lon))
                .zoom(maxOf(m.cameraPosition.zoom, PICK_ZOOM))
                .padding(DoubleArray(4))
                .build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), FOLLOW_ANIMATION_MS)
        userMoved = true
        currentOnTargetApplied(pickTarget.key)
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

    // Map screen: see homeCameraAction. Not in history, where only a run picked moves it.
    val lastRun = state.cameraRun
    val runStart = lastRun?.startedAtMs
    val hasLand =
        state.territory.territory.byOwner
            .isNotEmpty()
    val systemTop = WindowInsets.statusBars.getTop(density)
    val atHome = state.mode == MapMode.Home && !state.historic
    // Never while picking a landmark spot: the camera is the player's (and the pin's) then
    val framesHome = atHome && !state.picking
    LaunchedEffect(style, framesHome, state.cameraReady, runStart, hasLand) {
        val m = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val saved = homeCamera
        when (
            homeCameraAction(
                framesHome && state.cameraReady,
                homeFramed,
                runStart,
                hasLand,
                userMoved,
                saved != null,
            )
        ) {
            HomeCameraAction.Leave -> {
                return@LaunchedEffect
            }

            HomeCameraAction.Restore -> {
                if (saved != null) m.moveCamera(CameraUpdateFactory.newCameraPosition(restoreCamera(saved)))
            }

            HomeCameraAction.Frame -> {
                // Clear of the system bars, the title card at the top and the bottom bar
                val top = with(density) { systemTop.toDp() } + HOME_TOP_SPACE
                val bottom = with(density) { navigationBottom.toDp() } + HOME_BOTTOM_SPACE
                // The box around the run, from its meta: its points are not in memory
                val run = lastRun?.bounds?.let { listOf(LatLng(it.north, it.east), LatLng(it.south, it.west)) }
                val camera =
                    fitCamera(emptyList(), density, mapView, top, bottom, extra = run.orEmpty())
                        ?: landCamera(m, state.territory, context, density, mapView, top, bottom)
                m.moveCamera(camera ?: fallbackCamera(context))
                homeFramed = framedAfter(homeFramed, runStart, hasLand)
                userMoved = false
            }
        }
        placed = true
        homeCamera = saveCamera(m.cameraPosition)
    }
    // "My location" tapped: the camera goes there, closer in if it was far out, once per tap (not again on a return
    // home, where the camera stays where the player left it)
    LaunchedEffect(style, homeMe?.key) {
        val m = map ?: return@LaunchedEffect
        if (style == null || homeMe == null || homeMe.key <= myLocationApplied) return@LaunchedEffect
        myLocationApplied = homeMe.key
        val camera =
            CameraPosition
                .Builder()
                .target(LatLng(homeMe.lat, homeMe.lon))
                .zoom(maxOf(m.cameraPosition.zoom, MY_LOCATION_ZOOM))
                .build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), FOLLOW_ANIMATION_MS)
        userMoved = true
    }
    // A player view: all their land, or the run selected in their list, between the header and the card; the camera
    // stays there when it closes
    val currentOnFrame by rememberUpdatedState(onFrame)
    val frameKey = state.frame?.key
    val frameMeasured = state.frameBottom != null
    LaunchedEffect(style, frameKey, frameMeasured) {
        val m = map ?: return@LaunchedEffect
        val b = state.frame?.bounds
        val cardSpace = state.frameBottom
        if (style == null || b == null || cardSpace == null || !atHome) return@LaunchedEffect
        val top =
            if (state.frameTop > 0.dp) {
                state.frameTop + 16.dp
            } else {
                with(density) { systemTop.toDp() } + HOME_TOP_SPACE
            }
        val corners = listOf(LatLng(b[3], b[2]), LatLng(b[1], b[0]))
        fitCamera(emptyList(), density, mapView, top, cardSpace + 16.dp, extra = corners)?.let {
            m.animateCamera(it, FOLLOW_ANIMATION_MS)
            userMoved = true
        }
        state.frame?.let(currentOnFrame)
    }
    // Land or a landmark tapped: the map slides up when the card covers the spot, its zoom stays; again when the card
    // grows, until the map is moved by hand
    LaunchedEffect(style, state.reveal) {
        val m = map ?: return@LaunchedEffect
        val spot = state.reveal ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val at = m.projection.toScreenLocation(LatLng(spot.lat, spot.lon))
        // Never up under the header, however little room the card leaves
        val lowest =
            maxOf(mapView.height - with(density) { spot.bottom.toPx() }, with(density) { (spot.top + 24.dp).toPx() })
        val hidden = at.y - lowest
        if (hidden <= 0) return@LaunchedEffect
        // From where the camera's target shows: framed land leaves a padding, so that is not the middle of the view
        val centre = m.cameraPosition.target?.let(m.projection::toScreenLocation) ?: return@LaunchedEffect
        val target = m.projection.fromScreenLocation(PointF(centre.x, centre.y + hidden))
        m.animateCamera(CameraUpdateFactory.newLatLng(target), FOLLOW_ANIMATION_MS)
        userMoved = true
    }
    // History: a run picked in Recent runs, between the header and history's panel, once per pick (not again after
    // another screen or a rotation); every other move in history leaves the camera
    var framedReach by rememberSaveable { mutableLongStateOf(Long.MIN_VALUE) }
    val picked = reached?.takeIf { state.historic && it.bounds != null }
    LaunchedEffect(style, picked?.id, frameMeasured) {
        val m = map ?: return@LaunchedEffect
        val b = picked?.bounds
        val cardSpace = state.frameBottom
        if (style == null || b == null || cardSpace == null || picked.id == framedReach) return@LaunchedEffect
        framedReach = picked.id
        val top = with(density) { systemTop.toDp() } + HOME_TOP_SPACE
        val corners = listOf(LatLng(b[3], b[2]), LatLng(b[1], b[0]))
        fitCamera(emptyList(), density, mapView, top, cardSpace + 16.dp, extra = corners)?.let {
            m.animateCamera(it, FOLLOW_ANIMATION_MS)
            userMoved = true
        }
    }
    // Summary: frame the run above the card, once the card is measured and again when it changes height (an action
    // row or the closed line added), so the end of the track and the line back stay clear of it
    LaunchedEffect(style, state.mode, state.track, state.summaryBottom) {
        val m = map
        val bottom = state.summaryBottom
        if (style == null || m == null || state.mode != MapMode.Summary || bottom == null) return@LaunchedEffect
        fitCamera(state.track, density, mapView, top = 64.dp, bottom = bottom + 16.dp)?.let(m::moveCamera)
    }
    // A run's detail: frame its track and land above the card, once the card is measured and again for another run,
    // other land (a preview replaced by the claim) or another player's track once loaded, and once more when the card
    // grew with that track's numbers; not on other changes of the card's height, which would undo a pan
    val focusEnvelope = state.focusLand.envelopeInternal
    val cardMeasured = state.focusBottom != null
    val detailTrack = state.track.ifEmpty { state.playerTrack?.points.orEmpty() }
    val trackRunId = state.playerTrack?.runId
    // The card's room when the track came, and its first new room after that (measured after the track's numbers)
    val bottomAtTrack = remember(state.focusId, trackRunId) { state.focusBottom }
    var bottomAfterTrack by remember(state.focusId, trackRunId) { mutableStateOf<Dp?>(null) }
    // The run the detail's camera framed, with its track; anew for another run or after leaving the detail
    var framedRun by remember(state.focusId, state.mode) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.focusId, trackRunId, state.focusBottom) {
        val bottom = state.focusBottom
        if (trackRunId != null && bottomAfterTrack == null && bottom != null && bottom != bottomAtTrack) {
            bottomAfterTrack = bottom
        }
    }
    LaunchedEffect(style, state.mode, state.focusId, focusEnvelope, cardMeasured, trackRunId, bottomAfterTrack) {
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
            detailTrack,
            density,
            mapView,
            top = DETAIL_TOP_SPACE,
            bottom = bottom + 16.dp,
            extra = corners,
        )?.let(m::moveCamera)
        if (detailTrack.isNotEmpty()) framedRun = state.focusId
    }
    // A run's detail plays the run once the camera framed it with its track, again for each replay
    val ownTrack = state.track.isNotEmpty()
    PlaybackEffect(
        map = map,
        style = style,
        playing = state.playback && state.mode == MapMode.Detail && !state.recording,
        playbackKey = state.playbackKey,
        framedRun = framedRun,
        runId = state.focusId,
        points = detailTrack,
        segmentStarts = if (ownTrack) state.trackSegmentStarts else state.playerTrack?.segmentStarts.orEmpty(),
        closeLine = if (ownTrack) state.closeLine else state.playerTrack?.closeLine.orEmpty(),
        colorIndex = state.focusColorIndex,
        // A preview's land is not claimed yet: only the dot plays
        runLand = if (state.focusPreview) Geo.EMPTY else state.focusLand,
    )

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** The position at the centre of [view] (under the picking pin); null before the map has a size. */
private fun centreOf(
    map: MapLibreMap,
    view: MapView,
): LatLng? {
    if (view.width <= 0 || view.height <= 0) return null
    return map.projection.fromScreenLocation(PointF(view.width / 2f, view.height / 2f))
}

/**
 * The fill or icon opacity of land: [dimmed] all of it (a run's detail), else with [highlight] (a player view) [bright]
 * for the land of those owner set keys and [dim] for the rest, else [bright].
 */
private fun opacityOf(
    dimmed: Boolean,
    highlight: List<String>?,
    bright: Float,
    dim: Float,
): Expression =
    when {
        dimmed -> {
            Expression.literal(dim)
        }

        highlight == null -> {
            Expression.literal(bright)
        }

        highlight.isEmpty() -> {
            Expression.literal(dim)
        }

        else -> {
            Expression.match(
                Expression.get("key"),
                Expression.literal(dim),
                *highlight.map { Expression.stop(it, bright) }.toTypedArray(),
            )
        }
    }

/** A feature hit by a tap: its [value] (a badge's key, a landmark's id) and its distance from the tap in px. */
internal class TapHit(
    val value: String,
    val distancePx: Float,
)

/**
 * The badge key and landmark id a tap goes to: only the nearer of the [badge] and [landmark] hit (a tie goes to the
 * landmark, drawn on top); nulls without a hit.
 */
internal fun nearerHit(
    badge: TapHit?,
    landmark: TapHit?,
): Pair<String?, String?> =
    when {
        landmark != null && (badge == null || landmark.distancePx <= badge.distancePx) -> null to landmark.value
        else -> badge?.value to null
    }

/**
 * The [property] of the feature of [layer] nearest to [point] within [slopPx] around it, with its distance, or null:
 * the owner set key of a badge, the id of a landmark.
 */
private fun nearestAt(
    map: MapLibreMap,
    point: LatLng,
    slopPx: Float,
    layer: String,
    property: String,
): TapHit? =
    runCatching {
        val at = map.projection.toScreenLocation(point)
        val box = RectF(at.x - slopPx, at.y - slopPx, at.x + slopPx, at.y + slopPx)
        map
            .queryRenderedFeatures(box, layer)
            .filter { it.hasNonNullValueForProperty(property) }
            .map { f ->
                val p = f.geometry() as? Point
                val d =
                    if (p == null) {
                        Float.MAX_VALUE
                    } else {
                        val s = map.projection.toScreenLocation(LatLng(p.latitude(), p.longitude()))
                        hypot(s.x - at.x, s.y - at.y)
                    }
                TapHit(f.getStringProperty(property), d)
            }.minByOrNull { it.distancePx }
    }.getOrNull()

/**
 * Frames [points] and [extra] with 64 dp at the sides; null without any. The paddings shrink to leave at least 64 dp
 * of the [view] for the run (in split screen), so the camera never gets an impossible zoom.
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

/**
 * A camera [position] as numbers that survive a new map view: target, zoom and the padding (a framed camera keeps the
 * padding it was framed with, and its target is the centre within it); null without a target.
 */
private fun saveCamera(position: CameraPosition): DoubleArray? {
    val target = position.target ?: return null
    val padding = position.padding ?: DoubleArray(4)
    return doubleArrayOf(target.latitude, target.longitude, position.zoom, *padding)
}

private fun restoreCamera(saved: DoubleArray): CameraPosition =
    CameraPosition
        .Builder()
        .target(LatLng(saved[0], saved[1]))
        .zoom(saved[2])
        .apply { if (saved.size >= 7) padding(saved.copyOfRange(3, 7)) }
        .build()

/**
 * All land of [territory] framed between the paddings, at most as far out as [LAND_MIN_ZOOM]; land spread wider shows
 * around [landFocus] (near the last location, else the largest piece) at that zoom. Null without land.
 */
private fun landCamera(
    map: MapLibreMap,
    territory: TerritoryRender,
    context: Context,
    density: Density,
    view: MapView,
    top: Dp,
    bottom: Dp,
): CameraUpdate? {
    val land = territory.territory.byOwner.values
    if (land.isEmpty()) return null
    val env = Envelope().apply { land.forEach { expandToInclude(it.envelopeInternal) } }
    val minRoom = with(density) { FIT_MIN_ROOM.roundToPx() }
    val sidePx = with(density) { FIT_SIDE_SPACE.roundToPx() }
    val side = fitPadding(sidePx, sidePx, view.width, minRoom).first
    val (topPx, bottomPx) =
        fitPadding(with(density) { top.roundToPx() }, with(density) { bottom.roundToPx() }, view.height, minRoom)
    val bounds = LatLngBounds.from(env.maxY, env.maxX, env.minY, env.minX)
    val fit = map.getCameraForLatLngBounds(bounds, intArrayOf(side, topPx, side, bottomPx))
    if (fit != null &&
        fit.zoom >= LAND_MIN_ZOOM
    ) {
        return CameraUpdateFactory.newLatLngBounds(bounds, side, topPx, side, bottomPx)
    }
    val near = lastKnownGps(context)?.let { it.longitude to it.latitude }
    val focus = landFocus(territory.territory, near) ?: return null
    val padding = doubleArrayOf(side.toDouble(), topPx.toDouble(), side.toDouble(), bottomPx.toDouble())
    return CameraUpdateFactory.newCameraPosition(
        CameraPosition
            .Builder()
            .target(LatLng(focus.y, focus.x))
            .zoom(LAND_MIN_ZOOM)
            .padding(padding)
            .build(),
    )
}

private fun fallbackCamera(context: Context): CameraUpdate {
    lastKnownGps(context)?.let { return CameraUpdateFactory.newLatLngZoom(it, LAST_KNOWN_ZOOM) }
    return CameraUpdateFactory.newLatLngZoom(GERMANY, COUNTRY_ZOOM)
}

/** Whether the app may use the location, precise or approximate. */
internal fun hasLocationPermission(context: Context): Boolean =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

private fun lastKnownGps(context: Context): LatLng? = lastKnown(context, LocationManager.GPS_PROVIDER)

/** The newest last known position of the GPS and the network provider ("my location" while picking); null without. */
internal fun lastKnownLocation(context: Context): LatLng? {
    val fixes =
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull { provider ->
            lastKnownFix(context, provider)
        }
    return fixes.maxByOrNull { it.time }?.let { LatLng(it.latitude, it.longitude) }
}

private fun lastKnown(
    context: Context,
    provider: String,
): LatLng? = lastKnownFix(context, provider)?.let { LatLng(it.latitude, it.longitude) }

private fun lastKnownFix(
    context: Context,
    provider: String,
): android.location.Location? {
    if (!hasLocationPermission(context)) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    return try {
        manager.getLastKnownLocation(provider)
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
