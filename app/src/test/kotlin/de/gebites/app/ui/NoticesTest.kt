package de.gebites.app.ui

import de.gebites.app.whatsnew.WhatsNewEntry
import de.gebites.app.whatsnew.WhatsNewPlatform
import de.gebites.core.score.Season
import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals

class NoticesTest {
    private fun join(id: String) = JoinRequestUi(id, OwnerUi(id, "Ann", 1, false), myRunAtMs = 0, overlapM2 = 1.0)

    private val update = Verdict.UpdateAvailable(AppVersion(9, 0, 0))
    private val permission = PermissionProblem(openSettings = true)

    @Test
    fun noAccountThenMessageThenUpdatePermissionAndNewestJoinFirst() {
        val notices =
            mapNotices(
                unauthorized = true,
                update = update,
                permission = permission,
                joinRequests = listOf(join("old"), join("new")),
                message = UiMessage.RunDeleted,
            )
        assertEquals(
            listOf(
                MapNotice.Unauthorized,
                MapNotice.Message(UiMessage.RunDeleted),
                MapNotice.Update(update),
                MapNotice.Permission(permission),
                MapNotice.Join(join("new")),
                MapNotice.Join(join("old")),
            ),
            notices,
        )
        // No account and the message never fold; the update shows, the rest is behind "+3"
        assertEquals(3, foldedCount(notices))
    }

    @Test
    fun withoutUpdateTheNewestJoinShows() {
        val notices = mapNotices(false, Verdict.Ok, null, listOf(join("old"), join("new")), message = null)
        assertEquals(listOf(MapNotice.Join(join("new")), MapNotice.Join(join("old"))), notices)
        assertEquals(1, foldedCount(notices))
    }

    @Test
    fun aMessageAloneOrWithOneOtherFoldsNothing() {
        val alone = mapNotices(false, Verdict.Ok, null, emptyList(), UiMessage.JoinSent)
        assertEquals(1, foldedCount(alone))
        val withUpdate = mapNotices(false, update, null, emptyList(), UiMessage.JoinSent)
        assertEquals(2, foldedCount(withUpdate))
        assertEquals(0, foldedCount(emptyList()))
    }

    @Test
    fun theFirstNewsNeverFoldsAndLandTakenIsNoMessageOnTheMap() {
        val lost = UiMessage.LandTaken(listOf("Bob"), 40_000.0, 1)
        val taken = MapNews.Taken(lost, listOf(2))
        val shared = MapNews.Shared(listOf(OwnerUi("p2", "Bob", 1, false)), 1.0, 3, null)
        val notices =
            mapNotices(false, update, null, listOf(join("a")), UiMessage.JoinSent, news = listOf(taken, shared))
        assertEquals(
            listOf(
                MapNotice.Message(UiMessage.JoinSent),
                MapNotice.News(taken),
                MapNotice.Update(update),
                MapNotice.Join(join("a")),
                MapNotice.News(shared),
            ),
            notices,
        )
        assertEquals(3, foldedCount(notices))
        // The card says it
        assertEquals(
            listOf(MapNotice.News(taken)),
            mapNotices(false, Verdict.Ok, null, emptyList(), lost, news = listOf(taken)),
        )
    }

    @Test
    fun theNewMonthsCardComesAfterTheJoinRequests() {
        val me = StandingUi(2, OwnerUi("me", null, 0, true), 120, 10_000.0)
        val start = MonthStartUi(Season(2026, 11), Season(2026, 11).finalAtMs, me, null)
        val notices = mapNotices(false, update, permission, listOf(join("a")), null, start, welcome = true)
        assertEquals(
            listOf(
                MapNotice.Update(update),
                MapNotice.Permission(permission),
                MapNotice.Join(join("a")),
                MapNotice.MonthStart(start),
                MapNotice.Welcome,
            ),
            notices,
        )
        // The newest card, the rest behind "+4"
        assertEquals(1, foldedCount(notices))
        val alone = mapNotices(false, Verdict.Ok, null, emptyList(), null, start)
        assertEquals(listOf(MapNotice.MonthStart(start)), alone)
    }

    @Test
    fun besideAnOpenCardOnlyTheMessageAndNoAccountStay() {
        val notices = mapNotices(true, update, null, listOf(join("new")), UiMessage.JoinSent)
        assertEquals(listOf(MapNotice.Unauthorized, MapNotice.Message(UiMessage.JoinSent)), besideCard(notices))
    }

    @Test
    fun theVersionsOfWhatsNewGoByTheirNewestEntry() {
        fun entry(
            id: Int,
            version: String,
        ) = WhatsNewEntry(
            id,
            version,
            "2026-12-26",
            listOf(WhatsNewPlatform.App),
            icon = "bell",
            title = "A",
            text = "B.",
        )
        // A changed rule of an older version leads the list
        val versions = versionsOf(listOf(entry(2, "0.17.0"), entry(4, "0.18.0"), entry(3, "0.18.0")))
        assertEquals(listOf("0.18.0", "0.17.0"), versions.map { it.first })
        assertEquals(listOf(4, 3), versions.first().second.map { it.id })
    }

    @Test
    fun whatsNewComesAfterTheNewMonthsCard() {
        val me = StandingUi(2, OwnerUi("me", null, 0, true), 120, 10_000.0)
        val start = MonthStartUi(Season(2026, 11), Season(2026, 11).finalAtMs, me, null)
        val entry =
            WhatsNewEntry(
                1,
                "0.17.0",
                "2026-12-26",
                listOf(WhatsNewPlatform.App),
                icon = "bell",
                title = "A",
                text = "B.",
            )
        assertEquals(
            listOf(MapNotice.MonthStart(start), MapNotice.WhatsNew(listOf(entry)), MapNotice.Welcome),
            mapNotices(false, Verdict.Ok, null, emptyList(), null, start, welcome = true, whatsNew = listOf(entry)),
        )
    }

    @Test
    fun withoutLandOrPointsTheNewMonthsCardTakesTheFirstCardsPlace() {
        val nov = Season(2026, 11)
        val welcome = MonthStartUi(nov, nov.finalAtMs, null, null, holdsLand = false)
        assertEquals(
            listOf(MapNotice.MonthStart(welcome)),
            mapNotices(false, Verdict.Ok, null, emptyList(), null, welcome, welcome = true),
        )
        // Holding land, the first card would not show anyway; with last month's points both stay apart
        val me = StandingUi(2, OwnerUi("me", null, 0, true), 120, 0.0)
        val scored = MonthStartUi(nov, nov.finalAtMs, me, null, holdsLand = false)
        assertEquals(
            listOf(MapNotice.MonthStart(scored), MapNotice.Welcome),
            mapNotices(false, Verdict.Ok, null, emptyList(), null, scored, welcome = true),
        )
    }
}
