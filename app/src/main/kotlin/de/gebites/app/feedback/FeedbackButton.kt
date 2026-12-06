package de.gebites.app.feedback

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.Screen
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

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
 * The Feedback button's place on [screen], clear of each screen's own buttons: on the Map it mirrors the Import pill,
 * or with a land story open ([landOpen]) moves up right under the season pill, clear of the card; in history it sits
 * there too (the panel covers the bottom); on the Run screen it mirrors the Recenter button; over the opaque screens
 * and a run's detail it sits level with their header (Back), on the standings left of the Settings button.
 */
fun feedbackSpot(
    screen: Screen,
    landOpen: Boolean = false,
): FeedbackSpot =
    when (screen) {
        Screen.Map -> {
            if (landOpen) {
                FeedbackSpot(
                    FeedbackCorner.TopEnd,
                    14,
                    132,
                )
            } else {
                FeedbackSpot(FeedbackCorner.BottomStart, 18, 116)
            }
        }

        Screen.Run -> {
            FeedbackSpot(FeedbackCorner.BottomStart, 16, 156)
        }

        Screen.History -> {
            FeedbackSpot(FeedbackCorner.TopEnd, 14, 132)
        }

        is Screen.Summary -> {
            FeedbackSpot(FeedbackCorner.TopEnd, 14, 16)
        }

        Screen.Leaderboard -> {
            FeedbackSpot(FeedbackCorner.TopEnd, 72, 20)
        }

        Screen.Import, Screen.MyRuns, Screen.Settings, is Screen.RunDetail -> {
            FeedbackSpot(
                FeedbackCorner.TopEnd,
                16,
                20,
            )
        }

        Screen.FirstStart, Screen.UpdateRequired -> {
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

private val PillShape = RoundedCornerShape(18.dp)

/** "Feedback" (or "Saved" right after a report was saved): opens the Feedback sheet. */
@Composable
fun FeedbackButton(
    saved: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .height(36.dp)
            .boardCard(colors, PillShape)
            .clip(PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(if (saved) R.string.feedback_saved else R.string.feedback_button),
            style = boardText(12.sp, FontWeight.W800),
            color = colors.ink,
        )
    }
}
