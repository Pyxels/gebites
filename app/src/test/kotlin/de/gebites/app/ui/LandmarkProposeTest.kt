package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.ProposeOutcome
import de.gebites.app.sync.SyncData
import de.gebites.app.ui.map.landmarkImage
import de.gebites.app.ui.map.pendingMarkerOf
import de.gebites.core.RecordedRun
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.Landmarks
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val proj = LocalProjection(50.1, 8.6)
private const val DAY = 24 * 60 * 60 * 1000L

/** A landmark [xM] metres east of the test origin, proposed by [by] at [at], approved at [approvedAt]. */
private fun landmark(
    id: String,
    xM: Double,
    by: String = "p2",
    at: Long = 1_000,
    approvedAt: Long? = null,
    name: String = "Landmark $id",
) = LandmarkDto(id, name, "tower", proj.lon(xM), proj.lat(0.0), by, at, approvedAtMs = approvedAt)

class LandmarkProposeTest {
    private val now = 2 * DAY
    private val me = Identity("https://example.org", "p1", "t", "Ann", 0)

    // The spot and its validity: the core's rule, with the name in the way

    @Test
    fun aSpotIsAllowedAwayFromTheOthersAndNamesTheOneInTheWay() {
        val approved = landmark("a", 0.0, approvedAt = 2_000, name = "Westertoren")
        val pending = landmark("p", 1_000.0, name = "Mill")
        val all = listOf(approved, pending)
        assertNull(spotRefusal(proj.lon(500.0), proj.lat(0.0), "p1", all, now))
        assertEquals(SpotRefusal.TooClose("Westertoren", false), spotRefusal(proj.lon(200.0), 50.1, "p1", all, now))
        assertEquals(SpotRefusal.TooClose("Mill", false), spotRefusal(proj.lon(800.0), 50.1, "p1", all, now))
        assertEquals(SpotRefusal.BadPosition, spotRefusal(Double.NaN, 50.1, "p1", all, now))
        // The same answer as the whole proposal the server checks
        assertEquals(
            LandmarkRefusals.TOO_CLOSE,
            Landmarks.proposalRefusal("X", "tower", proj.lon(200.0), 50.1, "p1", all, now),
        )
    }

    @Test
    fun myOwnExpiredProposalKeepsMeAwayForThirtyDays() {
        val mine = landmark("old", 0.0, by = "p1", name = "Old mill")
        val expired = Landmarks.expiresAtMs(mine)
        assertEquals(
            SpotRefusal.TooClose("Old mill", expired = true),
            spotRefusal(proj.lon(100.0), 50.1, "p1", listOf(mine), expired + DAY),
        )
        // Not for others, nor after 30 days
        assertNull(spotRefusal(proj.lon(100.0), 50.1, "p2", listOf(mine), expired + DAY))
        assertNull(
            spotRefusal(proj.lon(100.0), 50.1, "p1", listOf(mine), expired + Landmarks.REPROPOSE_AFTER_MS),
        )
    }

    @Test
    fun threePendingOfMineAllowNoSpot() {
        val mine = (1..3).map { landmark("m$it", 5_000.0 * it, by = "p1") }
        assertEquals(SpotRefusal.TooMany, spotRefusal(proj.lon(-5_000.0), 50.1, "p1", mine, now))
    }

    @Test
    fun pickingDrawsPendingProposalsHollowAndCirclesAroundAll() {
        val approved = landmark("a", 0.0, approvedAt = 2_000)
        val pending = landmark("p", 1_000.0, name = "Mill")
        val gone = landmark("gone", 3_000.0, at = now - Landmarks.EXPIRES_AFTER_MS - 1)
        val render = PickRender.of(listOf(landmarkUi("a")), listOf(approved, pending, gone), now)
        val hollow = pendingMarkerOf("tower")
        assertTrue(hollow in render.landmarks.markers)
        assertTrue(landmarkImage(hollow) in render.landmarks.json)
        assertTrue("\"id\":\"a\"" in render.landmarks.json)
        // The pending one has no id: picking opens no card
        assertFalse("\"id\":\"p\"" in render.landmarks.json)
        // A circle around the approved and the pending one, none around the expired one
        assertEquals(2, Regex("\"Polygon\"").findAll(render.circlesJson).count())
        // One approved since the last replay has no marker yet, so no circle either
        val newer = landmark("new", 6_000.0, approvedAt = 3_000)
        val withNewer = PickRender.of(listOf(landmarkUi("a")), listOf(approved, pending, newer), now)
        assertEquals(2, Regex("\"Polygon\"").findAll(withNewer.circlesJson).count())
        // A week later the pending one expired: no marker, no circle
        val later = PickRender.of(listOf(landmarkUi("a")), listOf(approved, pending), now + Landmarks.EXPIRES_AFTER_MS)
        assertEquals(1, Regex("\"Polygon\"").findAll(later.circlesJson).count())
        assertTrue(later.landmarks.markers.none { it.pending })
    }

    @Test
    fun aPendingMarkerIsNamedApartFromAnApprovedOne() {
        val approved = markerOfIcon("tower")
        assertNotEquals(landmarkImage(approved), landmarkImage(pendingMarkerOf("tower")))
        // An unknown icon shows the fallback
        assertEquals(FALLBACK_LANDMARK_ICON, pendingMarkerOf("volcano").icon)
    }

    private fun markerOfIcon(icon: String) =
        de.gebites.app.ui.map
            .markerOf(landmarkUi("x").copy(icon = icon))

    // The sheet

    @Test
    fun theSheetTakesANameAsTheServerCleansItAndAnIcon() {
        val sheet = ProposeSheetUi("id", 8.6, 50.1)
        assertFalse(sheet.canPropose)
        assertFalse(sheet.nameInvalid)
        val named = sheet.copy(name = "  Old   Mill ")
        assertEquals("Old Mill", named.cleanName)
        assertFalse(named.canPropose)
        assertTrue(named.copy(icon = "windmill").canPropose)
        assertFalse(named.copy(icon = "windmill", sending = true).canPropose)
        assertTrue(sheet.copy(name = "x".repeat(41)).nameInvalid)
        assertFalse(sheet.copy(name = "x".repeat(40)).nameInvalid)
        assertTrue(sheet.copy(name = "a\u200Bb").nameInvalid)
        assertFalse(sheet.copy(name = "   ").nameInvalid)
    }

    // The controller

    /** The server: answers each proposal with the next of [answers] (default Ok), once [gate] completes. */
    private class Server : LandmarkServer {
        val sent = mutableListOf<LandmarkProposal>()
        val answers = ArrayDeque<ProposeOutcome>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun propose(p: LandmarkProposal): ProposeOutcome {
            sent += p
            gate?.await()
            return answers.removeFirstOrNull()
                ?: ProposeOutcome.Ok(LandmarkDto(p.id, p.name, p.icon, p.lon, p.lat, "p1", 0))
        }
    }

    private class Env(
        val propose: LandmarkProposeController,
        val server: Server,
        val messages: MessageController,
        val syncData: MutableStateFlow<SyncData>,
        val land: LandStoryController,
        val player: PlayerViewController,
        val landmark: LandmarkViewController,
        var onMap: Boolean = true,
    ) {
        suspend fun ui(match: (ProposeUi) -> Boolean): ProposeUi = withTimeout(10_000) { propose.ui.first(match) }
    }

    private fun env(
        landmarks: List<LandmarkDto> = emptyList(),
        block: suspend Env.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val world = World.replay(listOf(claimOf(1, squareLoop())), checkpoints = CheckpointPolicy())
        val claims =
            MutableStateFlow(ClaimState(emptyList(), world.territory.snapshot(), emptyMap(), emptyList(), 1))
        val owners = MutableStateFlow(Owners(listOf(PlayerDto("p1", "Ann", 0), PlayerDto("p2", "Bob", 1)), null))
        lateinit var e: Env
        val land =
            LandStoryController(
                claims,
                owners,
                MutableStateFlow(emptyList<RecordedRun>()),
                flowOf(emptyList()),
                MutableStateFlow(null),
                MutableStateFlow(false),
            ) { e.onMap }
        val player = PlayerViewController(claims, owners, { e.onMap }, { e.onMap }, land)
        val landmark = LandmarkViewController(MutableStateFlow(listOf(landmarkUi("l1"))), { e.onMap }, land, player)
        val syncData = MutableStateFlow(SyncData(landmarks = landmarks))
        val server = Server()
        val messages = MessageController(scope)
        var ids = 0
        val propose =
            LandmarkProposeController(
                scope,
                syncData,
                MutableStateFlow(emptyList()),
                MutableStateFlow(me),
                { now },
                server,
                messages,
                canPick = { e.onMap },
                land = land,
                player = player,
                landmark = landmark,
                newId = { "id-${++ids}" },
            )
        e = Env(propose, server, messages, syncData, land, player, landmark)
        e.block()
        scope.cancel()
    }

    private val westertoren = landmark("w", 0.0, approvedAt = 2_000, name = "Westertoren")

    @Test
    fun aLongPressPicksThereAndThePinFollowsTheMap() =
        env(listOf(westertoren)) {
            propose.longPress(proj.lon(500.0), 50.1)
            val start = ui { it.picking != null }.picking!!
            assertEquals(proj.lon(500.0), start.target?.lon)
            assertTrue(start.allowed)
            // Moved next to the Westertoren: greyed out with the reason
            propose.moved(proj.lon(100.0), 50.1)
            val near = ui { it.picking?.lon == proj.lon(100.0) }.picking!!
            assertFalse(near.allowed)
            assertEquals(SpotRefusal.TooClose("Westertoren", false), near.refusal)
            // "Place here" does nothing there
            propose.place()
            assertNull(propose.ui.first().sheet)
            // "My location" moves the camera, a new target each time
            propose.centreOn(8.7, 50.2)
            val moved = ui { it.picking?.target?.lon == 8.7 }.picking!!
            assertNotEquals(start.target?.key, moved.target?.key)
        }

    @Test
    fun aLongPressWithACardOpenOrOffTheMapDoesNothing() =
        env {
            landmark.open("l1")
            propose.longPress(8.6, 50.1)
            assertFalse(propose.isPicking)
            landmark.close()
            onMap = false
            propose.longPress(8.6, 50.1)
            propose.openHere()
            assertFalse(propose.isPicking)
        }

    @Test
    fun proposeOnTheCardPicksWhereTheMapIsAndClosesTheCard() =
        env {
            landmark.open("l1")
            propose.openHere()
            assertTrue(propose.isPicking)
            assertFalse(landmark.isOpen)
            // No spot until the map tells its centre
            val waiting = ui { it.picking != null }.picking!!
            assertNull(waiting.target)
            assertFalse(waiting.allowed)
            propose.moved(8.6, 50.1)
            assertTrue(ui { it.picking?.lon == 8.6 }.picking!!.allowed)
        }

    @Test
    fun withThreePendingAMessageShowsInstead() =
        env((1..3).map { landmark("m$it", 5_000.0 * it, by = "p1") }) {
            propose.longPress(8.6, 50.1)
            assertFalse(propose.isPicking)
            assertEquals(UiMessage.LandmarkLimit, messages.message.value)
        }

    @Test
    fun cancelAndBackLeavePickingTheSheetFirst() =
        env {
            propose.longPress(8.6, 50.1)
            propose.moved(8.6, 50.1)
            propose.cancel()
            assertFalse(propose.isPicking)
            propose.longPress(8.6, 50.1)
            propose.moved(8.6, 50.1)
            propose.place()
            assertNotNull(ui { it.sheet != null }.sheet)
            propose.back()
            val back = ui { it.sheet == null }
            assertNotNull(back.picking)
            propose.back()
            assertNull(ui { it.picking == null }.picking)
        }

    @Test
    fun aProposalGoesOutWithTheSheetsIdAndCloses() =
        env {
            propose.longPress(8.6, 50.1)
            propose.moved(8.6, 50.1)
            propose.place()
            val sheet = ui { it.sheet != null }.sheet!!
            assertEquals("id-1", sheet.id)
            // The spot stays where "Place here" put it
            propose.moved(8.7, 50.1)
            propose.setName("  Old   Mill ")
            propose.setIcon("windmill")
            propose.propose()
            ui { it.picking == null && it.sheet == null }
            assertEquals(listOf(LandmarkProposal("id-1", "Old Mill", "windmill", 8.6, 50.1)), server.sent)
            assertEquals(UiMessage.LandmarkProposed("Old Mill"), messages.message.value)
        }

    @Test
    fun aRetryAfterNoAnswerIsTheSameProposal() =
        env {
            server.answers += ProposeOutcome.Offline
            propose.longPress(8.6, 50.1)
            propose.moved(8.6, 50.1)
            propose.place()
            propose.setName("Mill")
            propose.setIcon("windmill")
            propose.propose()
            val failed = ui { it.sheet?.error != null }.sheet!!
            assertEquals(ProposeError.Offline, failed.error)
            assertFalse(failed.sending)
            assertTrue(propose.isPicking)
            propose.propose()
            ui { it.sheet == null }
            assertEquals(listOf("id-1", "id-1"), server.sent.map { it.id })
            // A new sheet is a new proposal
            propose.longPress(8.6, 50.1)
            propose.moved(8.6, 50.1)
            propose.place()
            assertEquals("id-2", ui { it.sheet != null }.sheet!!.id)
        }

    @Test
    fun eachRefusalStaysOnTheSheet() =
        env {
            propose.longPress(8.6, 50.1)
            propose.moved(8.6, 50.1)
            propose.place()
            propose.setName("Mill")
            propose.setIcon("windmill")
            val codes =
                listOf(
                    LandmarkRefusals.TOO_CLOSE,
                    LandmarkRefusals.TOO_MANY_PENDING,
                    LandmarkRefusals.BAD_ICON,
                    LandmarkRefusals.BAD_POSITION,
                    LandmarkRefusals.BAD_NAME,
                )
            for (code in codes) {
                server.answers += ProposeOutcome.Refused(code)
                propose.propose()
                val sheet = ui { it.sheet?.error == ProposeError.Refused(code) }.sheet!!
                assertEquals("id-1", sheet.id)
                assertFalse(sheet.sending)
            }
            // A bad name's refusal goes once the name changes
            propose.setName("Mill 2")
            assertNull(ui { it.sheet?.name == "Mill 2" }.sheet!!.error)
            server.answers += ProposeOutcome.Failed
            propose.propose()
            assertEquals(ProposeError.Failed, ui { it.sheet?.error != null }.sheet!!.error)
            // Another player's id: the next try gets a new one
            server.answers += ProposeOutcome.Refused(LandmarkRefusals.LANDMARK_CONFLICT)
            propose.propose()
            assertEquals("id-2", ui { it.sheet?.id == "id-2" }.sheet!!.id)
            assertTrue(propose.isPicking)
            assertNull(messages.message.value)
        }

    /** Picking at (8.6, 50.1) with the sheet filled in: "Mill", windmill. */
    private fun Env.sheetFilled() {
        propose.longPress(8.6, 50.1)
        propose.moved(8.6, 50.1)
        propose.place()
        propose.setName("Mill")
        propose.setIcon("windmill")
    }

    @Test
    fun aSecondTapWhileSendingSendsNothingAndCancelWorksWhileWaiting() =
        env {
            server.gate = CompletableDeferred()
            sheetFilled()
            propose.propose()
            assertTrue(ui { it.sheet?.sending == true }.sheet!!.sending)
            propose.propose()
            // Waiting long (a slow network): Cancel goes back to picking, the map tells its centre anew
            val before = ui { it.picking != null }.picking!!.read
            propose.closeSheet()
            val back = ui { it.sheet == null }.picking!!
            assertNull(back.lon)
            assertEquals(before + 1, back.read)
            propose.moved(8.61, 50.1)
            // The answer still counts: the message says so, picking stays as it is now
            server.gate!!.complete(Unit)
            withTimeout(10_000) { messages.message.first { it is UiMessage.LandmarkProposed } }
            assertTrue(propose.isPicking)
            assertEquals(8.61, ui { it.picking?.lon == 8.61 }.picking!!.lon)
            assertEquals(1, server.sent.size)
        }

    @Test
    fun afterNoAnswerTheSheetLocksAndRetriesWhatWasSent() =
        env {
            server.answers += ProposeOutcome.Offline
            // The server stored the name its way
            server.answers +=
                ProposeOutcome.Ok(LandmarkDto("id-1", "Mill (stored)", "windmill", 8.6, 50.1, "p1", 0))
            sheetFilled()
            propose.propose()
            val locked = ui { it.sheet?.locked == true }.sheet!!
            assertEquals(ProposeError.Offline, locked.error)
            // Edits between the tries change nothing
            propose.setName("Windmill")
            propose.setIcon("tower")
            val still = propose.ui.first().sheet!!
            assertEquals("Mill", still.name)
            assertEquals("windmill", still.icon)
            assertTrue(still.canPropose)
            propose.propose()
            ui { it.sheet == null }
            assertEquals(2, server.sent.size)
            assertEquals(server.sent[0], server.sent[1])
            assertEquals(UiMessage.LandmarkProposed("Mill (stored)"), messages.message.value)
        }

    @Test
    fun theCameraGoesToATargetOnce() =
        env {
            propose.longPress(8.6, 50.1)
            val target = ui { it.picking != null }.picking!!.target!!
            // The map applied it: a new map view finds no target to go to again
            propose.targetApplied(target.key)
            assertNull(ui { it.picking?.target == null }.picking!!.target)
            // An old key clears nothing newer
            propose.centreOn(8.7, 50.2)
            propose.targetApplied(target.key)
            assertEquals(8.7, ui { it.picking?.target != null }.picking!!.target!!.lon)
        }

    @Test
    fun theReasonSettlesOnlyAtRest() =
        env(listOf(westertoren)) {
            propose.longPress(8.6, 50.1)
            propose.moved(proj.lon(100.0), 50.1, settled = false)
            assertFalse(ui { it.picking?.lon == proj.lon(100.0) }.picking!!.settled)
            propose.moved(proj.lon(100.0), 50.1, settled = true)
            assertTrue(ui { it.picking?.settled == true }.picking!!.refusal is SpotRefusal.TooClose)
        }

    @Test
    fun theSyncsProposalsShowAsPendingInPicking() =
        env {
            propose.longPress(8.6, 50.1)
            assertEquals(EMPTY_JSON_COLLECTION, ui { it.picking != null }.picking!!.render.circlesJson)
            syncData.value = SyncData(landmarks = listOf(landmark("p", 0.0, by = "p1", at = now - 1)))
            val render =
                ui {
                    it.picking
                        ?.render
                        ?.landmarks
                        ?.markers
                        ?.isNotEmpty() == true
                }.picking!!.render
            assertEquals(setOf(pendingMarkerOf("tower")), render.landmarks.markers)
        }

    private companion object {
        const val EMPTY_JSON_COLLECTION = de.gebites.app.ui.map.EMPTY_COLLECTION
    }
}
