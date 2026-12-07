package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import de.gebites.app.ui.theme.LocalGebitesColors

/**
 * An opaque screen over the map: the [ScreenHeader] stays at the top, below the status bar, and [body] scrolls under
 * it, with the message of the moment ([ScreenMessage]) in between. [body] gets the padding for its content: the sides and the navigation bar. The status bar area shows the ground
 * colour only, as nothing scrolls past the header, and no touch reaches the map underneath.
 */
@Composable
fun HeaderedScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    body: @Composable (PaddingValues) -> Unit,
) {
    val colors = LocalGebitesColors.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    val start = insets.calculateStartPadding(layoutDirection) + 16.dp
    val end = insets.calculateEndPadding(layoutDirection) + 16.dp
    Column(
        modifier
            .fillMaxSize()
            .background(colors.ground)
            // Takes the touches between the header's buttons, which would otherwise go to the map
            .pointerInput(Unit) {},
    ) {
        ScreenHeader(
            title,
            onBack,
            Modifier.padding(start = start, top = insets.calculateTopPadding() + 16.dp, end = end),
            action,
        )
        // The message of the moment between header and body, so it covers neither
        ScreenMessage(Modifier.padding(start = start, end = end, top = 12.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            body(PaddingValues(start = start, top = 12.dp, end = end, bottom = insets.calculateBottomPadding() + 16.dp))
        }
    }
}
