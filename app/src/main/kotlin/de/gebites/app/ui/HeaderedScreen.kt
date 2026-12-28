package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import de.gebites.app.R
import de.gebites.app.feedback.FeedbackIcon
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText

/**
 * An opaque screen over the map, in one of two looks (concept, Look > Dock): white, with a bare back arrow and its
 * [title] in large light letters over pale blocks; or [pale], with round white buttons and white cards floating on the
 * map's ground, which fade out under the header. The header stays at the top, below the status bar, with the Feedback
 * button in feedback mode, and [body] scrolls under it, the message of the moment ([ScreenMessage]) in between.
 * [body] gets the padding for its content: the sides and the navigation bar. No touch reaches the map underneath.
 */
@Composable
fun HeaderedScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    pale: Boolean = false,
    /** The title in large light letters, else small and black. */
    lightTitle: Boolean = !pale,
    body: @Composable (PaddingValues) -> Unit,
) {
    val colors = LocalGebitesColors.current
    val ground = if (pale) colors.ground else colors.surface
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    val left = insets.calculateStartPadding(layoutDirection)
    val right = insets.calculateEndPadding(layoutDirection)
    val sides = if (pale) CARD_SIDES else 16.dp
    val headerSides = if (pale) 14.dp else 8.dp
    Column(
        modifier
            .fillMaxSize()
            .background(ground)
            // Takes the touches between the header's buttons, which would otherwise go to the map
            .pointerInput(Unit) {},
    ) {
        Row(
            Modifier
                // The body must not cut off the round buttons' shadows
                .zIndex(1f)
                .fillMaxWidth()
                .padding(
                    start = left + headerSides,
                    top = insets.calculateTopPadding() + 8.dp,
                    end = right + headerSides,
                    bottom = 8.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(if (pale) 12.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val back = stringResource(R.string.back)
            if (pale) {
                FloatingIconButton(R.drawable.ic_back, back, onBack)
            } else {
                IconTap(R.drawable.ic_back, back, onBack)
            }
            if (lightTitle) {
                LightTitle(title, Modifier.weight(1f))
            } else {
                Text(
                    title,
                    Modifier.weight(1f).semantics { heading() },
                    style = boardText(20.sp, FontWeight.W900),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FeedbackIcon(floating = pale)
        }
        // The message of the moment between header and body, so it covers neither
        ScreenMessage(Modifier.padding(start = left + sides, end = right + sides, top = 4.dp, bottom = 4.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            body(
                PaddingValues(
                    start = left + sides,
                    top = 10.dp,
                    end = right + sides,
                    bottom = insets.calculateBottomPadding() + 24.dp,
                ),
            )
            // Cards fade out under the title instead of ending at a line
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(if (pale) 14.dp else 8.dp)
                    .background(Brush.verticalGradient(listOf(ground, ground.copy(alpha = 0f)))),
            )
        }
    }
}
