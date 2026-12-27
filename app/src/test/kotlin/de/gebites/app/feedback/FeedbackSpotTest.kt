package de.gebites.app.feedback

import de.gebites.app.ui.RunClaimFacts
import de.gebites.app.ui.RunSummary
import de.gebites.app.ui.Screen
import de.gebites.app.ui.SummaryStatus
import de.gebites.app.ui.emptyRunDetail
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FeedbackSpotTest {
    @Test
    fun everyScreenHasASpot() {
        val summary =
            Screen.Summary(
                RunSummary(
                    "r1",
                    0.0,
                    0,
                    0,
                    RunClaimFacts(),
                    track = emptyList(),
                    status = SummaryStatus.Pending,
                ),
            )
        val screens =
            listOf(
                Screen.Map,
                Screen.Run,
                Screen.FirstStart,
                Screen.Leaderboard,
                Screen.Recap,
                Screen.History,
                Screen.Import,
                Screen.MyRuns,
                Screen.Settings,
                Screen.Devices,
                Screen.HowItWorks,
                Screen.WhatsNew,
                Screen.UpdateRequired,
                summary,
                Screen.RunDetail(emptyRunDetail()),
            )
        val spots = screens.associateWith(::feedbackSpot)
        assertEquals(screens.size, spots.size)
        // The Map and history hold it in their row of pills, so notices flow below it
        assertNull(feedbackSpot(Screen.Map))
        assertNull(feedbackSpot(Screen.History))
        // As does a recap in its story's header and beside its result, clear of its Play button
        assertNull(feedbackSpot(Screen.Recap))
        assertEquals(FeedbackCorner.BottomStart, feedbackSpot(Screen.Run)?.corner)
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(summary)?.corner)
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(Screen.Leaderboard)?.corner)
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(Screen.Settings)?.corner)
        assertEquals(feedbackSpot(Screen.Settings), feedbackSpot(Screen.HowItWorks))
        assertEquals(feedbackSpot(Screen.Settings), feedbackSpot(Screen.Devices))
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(Screen.UpdateRequired)?.corner)
        // Level with the detail's Back button, as over My runs
        assertEquals(feedbackSpot(Screen.MyRuns), feedbackSpot(Screen.RunDetail(emptyRunDetail())))
    }
}
