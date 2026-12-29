package de.gebites.app.feedback

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.FloatingIconButton
import de.gebites.app.ui.IconTap
import de.gebites.app.ui.Screen
import de.gebites.app.ui.theme.LocalGebitesColors

/** The corner of the screen the Feedback button sits in. */
enum class FeedbackCorner {
    BottomStart,
    TopEnd,
}

/** Where the Feedback button sits: in [corner], [horizontalDp] from its side and [verticalDp] from its edge. */
data class FeedbackSpot(
    val corner: FeedbackCorner,
    val horizontalDp: Int,
    val verticalDp: Int,
)

/**
 * The Feedback button's place on [screen] where it floats over it, clear of the screen's own buttons and notices; null
 * where the screen holds it in its header or among its own round buttons (see [FeedbackIcon]). On the Run screen it
 * mirrors the Recenter button.
 */
fun feedbackSpot(screen: Screen): FeedbackSpot? =
    when (screen) {
        Screen.Map, Screen.History, Screen.PickLandmark, Screen.Recap, Screen.Leaderboard, Screen.Import,
        Screen.MyRuns, Screen.You, Screen.About, Screen.ImportSettings, Screen.Devices, Screen.Followed,
        Screen.HowItWorks,
        Screen.WhatsNew, Screen.Landmarks,
        is Screen.Summary, is Screen.RunDetail, is Screen.OtherRunDetail,
        -> {
            null
        }

        Screen.Run -> {
            FeedbackSpot(FeedbackCorner.BottomStart, 16, 156)
        }

        Screen.Proposal, Screen.FirstStart, Screen.UpdateRequired -> {
            FeedbackSpot(FeedbackCorner.TopEnd, 16, 16)
        }
    }

/** [this] placed at [spot] inside a full-screen box. */
fun Modifier.placedAt(spot: FeedbackSpot): Modifier =
    when (spot.corner) {
        FeedbackCorner.BottomStart -> padding(start = spot.horizontalDp.dp, bottom = spot.verticalDp.dp)
        FeedbackCorner.TopEnd -> padding(end = spot.horizontalDp.dp, top = spot.verticalDp.dp)
    }

/** The alignment of [corner] in a box. */
fun FeedbackCorner.alignment(): Alignment =
    when (this) {
        FeedbackCorner.BottomStart -> Alignment.BottomStart
        FeedbackCorner.TopEnd -> Alignment.TopEnd
    }

/** Feedback mode is on: what a tap on the button does, and whether a report was just [saved] (a tick shows). */
@Immutable
class FeedbackSlot(
    val saved: Boolean,
    val onTap: () -> Unit,
)

/** Feedback mode for the headers that hold its button; null while it is off. */
val LocalFeedback = compositionLocalOf<FeedbackSlot?> { null }

/**
 * The Feedback button of a header: a speech bubble, a green tick for a moment once a report is saved. Bare in a white
 * header, round and white where it is [floating] over the map or a pale screen. Nothing while feedback mode is off.
 */
@Composable
fun FeedbackIcon(
    modifier: Modifier = Modifier,
    floating: Boolean = false,
) {
    val slot = LocalFeedback.current ?: return
    val colors = LocalGebitesColors.current
    val icon = if (slot.saved) R.drawable.ic_check else R.drawable.ic_feedback
    val description = stringResource(if (slot.saved) R.string.feedback_saved else R.string.feedback_button)
    if (floating) {
        FloatingIconButton(icon, description, slot.onTap, modifier, if (slot.saved) colors.bonus else colors.ink)
    } else {
        IconTap(icon, description, slot.onTap, modifier, if (slot.saved) colors.bonus else colors.inkSecondary)
    }
}
