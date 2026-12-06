package de.gebites.app.feedback

import de.gebites.app.ui.RunSummary
import de.gebites.app.ui.Screen
import de.gebites.app.ui.SummaryStatus
import de.gebites.app.ui.emptyRunDetail
import kotlin.test.Test
import kotlin.test.assertEquals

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
                    0.0,
                    0.0,
                    0.0,
                    emptyList(),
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
                Screen.History,
                Screen.Import,
                Screen.MyRuns,
                Screen.Settings,
                Screen.UpdateRequired,
                summary,
                Screen.RunDetail(emptyRunDetail()),
            )
        val spots = screens.associateWith(::feedbackSpot)
        assertEquals(screens.size, spots.size)
        assertEquals(FeedbackCorner.BottomStart, feedbackSpot(Screen.Map).corner)
        assertEquals(FeedbackCorner.BottomStart, feedbackSpot(Screen.Run).corner)
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(summary).corner)
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(Screen.Leaderboard).corner)
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(Screen.Settings).corner)
        assertEquals(FeedbackCorner.TopEnd, feedbackSpot(Screen.UpdateRequired).corner)
        // Level with the detail's Back button, as over My runs
        assertEquals(feedbackSpot(Screen.MyRuns), feedbackSpot(Screen.RunDetail(emptyRunDetail())))
        // A land story's card covers the bottom: the button moves up, under the season pill
        assertEquals(FeedbackSpot(FeedbackCorner.TopEnd, 14, 132), feedbackSpot(Screen.Map, landOpen = true))
        assertEquals(feedbackSpot(Screen.Run), feedbackSpot(Screen.Run, landOpen = true))
        // History's panel covers the bottom: up under the season pill, with or without a land story
        assertEquals(feedbackSpot(Screen.Map, landOpen = true), feedbackSpot(Screen.History))
        assertEquals(feedbackSpot(Screen.History), feedbackSpot(Screen.History, landOpen = true))
    }
}
