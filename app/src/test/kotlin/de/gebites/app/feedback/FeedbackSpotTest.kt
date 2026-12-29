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
    fun screensWithAHeaderHoldTheButtonThere() {
        val headered =
            listOf(
                Screen.Map,
                Screen.History,
                Screen.Recap,
                Screen.Leaderboard,
                Screen.Landmarks,
                Screen.Import,
                Screen.MyRuns,
                Screen.You,
                Screen.About,
                Screen.ImportSettings,
                Screen.Devices,
                Screen.Followed,
                Screen.HowItWorks,
                Screen.WhatsNew,
            )
        for (screen in headered) assertNull(feedbackSpot(screen), "$screen")
    }

    @Test
    fun aRunHoldsItAmongItsRoundButtons() {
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
        for (screen in listOf(summary, Screen.RunDetail(emptyRunDetail()))) assertNull(feedbackSpot(screen))
    }

    @Test
    fun itFloatsOverTheOthers() {
        assertEquals(FeedbackCorner.BottomStart, feedbackSpot(Screen.Run)?.corner)
        for (screen in listOf(Screen.Proposal, Screen.UpdateRequired, Screen.FirstStart)) {
            assertEquals(FeedbackCorner.TopEnd, feedbackSpot(screen)?.corner)
        }
    }
}
