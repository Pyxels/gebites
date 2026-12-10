package de.gebites.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.logWarn
import de.gebites.app.ui.map.LandmarkDrawables
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter

private const val STYLE_URI = "asset://board-style.json"

/** The zoom of a snippet: the streets around the spot. */
private const val SNIPPET_ZOOM = 15.5

/** Snippets made in this process, by landmark id and size; a few dozen small bitmaps at most. */
private val snippets = LruCache<String, Bitmap>(SNIPPET_CACHE)
private const val SNIPPET_CACHE = 32

private val SnippetShape = RoundedCornerShape(14.dp)

/**
 * A small still map of the spot at [lon]/[lat], with the proposal's [icon] as a hollow pin at its centre: a picture of
 * the app's own map style, made once per landmark ([MapSnapshotter], off screen, kept for the process), so a list of
 * them costs no live map. One made while the phone is offline is not kept (its tiles may be missing), so the screen
 * makes it anew next time. Until it is there (or when it fails) the pin shows on the ground colour. With [onOpen] the
 * snippet is a button that shows the spot on the map itself (the snippet cannot be moved or zoomed), and a small mark
 * in its corner says so.
 */
@Composable
fun LandmarkSnippet(
    id: String,
    lon: Double,
    lat: Double,
    icon: String,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val description = stringResource(R.string.landmark_snippet)
    val opens =
        if (onOpen == null) {
            Modifier
        } else {
            Modifier.clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.landmark_show),
                onClick = onOpen,
            )
        }
    BoxWithConstraints(
        modifier
            .clip(SnippetShape)
            .background(colors.ground)
            .border(1.dp, colors.line, SnippetShape)
            .then(opens)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val widthDp = maxWidth.value.toInt()
        val heightDp = maxHeight.value.toInt()
        val key = "$id:$widthDp:$heightDp"
        var bitmap by remember(key) { mutableStateOf(snippets.get(key)) }
        DisposableEffect(key) {
            if (bitmap != null || widthDp <= 0 || heightDp <= 0) return@DisposableEffect onDispose {}
            val options =
                MapSnapshotter
                    .Options(widthDp, heightDp)
                    .withStyleBuilder(Style.Builder().fromUri(STYLE_URI))
                    .withCameraPosition(
                        CameraPosition
                            .Builder()
                            .target(LatLng(lat, lon))
                            .zoom(SNIPPET_ZOOM)
                            .build(),
                    ).withPixelRatio(density.density)
                    .withLogo(false)
                    .withAttribution(false)
            val snapshotter = MapSnapshotter(context, options)
            val onlineAtStart = online(context)
            snapshotter.start({ snapshot ->
                // One made offline may lack its tiles: shown, but not kept, so the next visit makes it anew
                if (onlineAtStart && online(context)) snippets.put(key, snapshot.bitmap)
                bitmap = snapshot.bitmap
            }) { error -> logWarn("LandmarkSnippet", "No snippet: $error") }
            onDispose { snapshotter.cancel() }
        }
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                contentDescription = null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            // The map's data, as the live map credits it
            Text(
                stringResource(R.string.landmark_snippet_credit),
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .background(colors.surface.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 3.dp),
                style = boardText(7.sp, FontWeight.W700),
                color = colors.inkSecondary,
            )
        }
        Box(
            Modifier
                .size(30.dp)
                .background(colors.surface, CircleShape)
                .border(2.dp, Color(UNHELD_LANDMARK_FILL), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(LandmarkDrawables.of(icon)),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = Color(UNHELD_LANDMARK_FILL),
            )
        }
        if (onOpen != null) {
            // In the action colour, on white so it shows on any ground: the snippet opens
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(24.dp)
                    .background(colors.surface, CircleShape)
                    .border(1.dp, colors.line, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_expand),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = colors.primary,
                )
            }
        }
    }
}

/** Whether the phone has a network that reaches the internet now (the map's tiles come from there). */
private fun online(context: Context): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
