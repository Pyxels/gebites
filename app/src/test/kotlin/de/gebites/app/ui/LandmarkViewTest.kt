package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.world.TestServer
import de.gebites.app.world.replayed
import de.gebites.core.PlayerPalette
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.LandmarkState
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ann = PlayerDto("p1", "Ann", 0)
private val bob = PlayerDto("p2", "Bob", 1)
private val cat = PlayerDto("p3", "Cat", 2)

/** Ann is me. */
private val owners = Owners(listOf(ann, bob, cat), ann)

private val proj = LocalProjection(50.1, 8.6)

/** A landmark at [xM]/[yM] metres from the test square's corner (in it below 200 m), approved at [approvedAtMs]. */
private fun landmark(
    id: String,
    approvedAtMs: Long? = 5_000,
    icon: String = "tower",
    xM: Double = 100.0,
    yM: Double = 100.0,
    proposedBy: String = "p3",
) = LandmarkDto(
    id,
    "Landmark $id",
    icon,
    proj.lon(xM),
    proj.lat(yM),
    proposedBy,
    proposedAtMs = 1_000,
    state = if (approvedAtMs != null) LandmarkState.APPROVED else LandmarkState.PENDING,
    approvedAtMs = approvedAtMs,
)

/** A landmark as shown, nobody holding it. */
internal fun landmarkUi(id: String) = LandmarkUi(id, "Landmark $id", "tower", 8.6, 50.1, owners.resolve("p3"))

/** The server with the log of [claims] and [landmarks]. */
private fun stateOf(
    claims: List<ClaimDto>,
    landmarks: List<LandmarkDto>,
) = TestServer(replayed(claims, landmarks = landmarks), landmarks = landmarks)

class LandmarkViewTest {
    @Test
    fun theHoldingsPhotoShowsWithMyChangeWaitingFirst() {
        val photos =
            listOf(
                LandmarkPhotoDto("old", "p2", 6_000, "old"),
                LandmarkPhotoDto("bob", "p3", 9_000, "bob"),
                LandmarkPhotoDto("mine", "p1", 200_000, "mine"),
            )
        val l = landmark("a").copy(photos = photos)
        val holder = LandmarkHolder(OwnerSet.of("p1", "p3"), 8_000)
        val now = buildLandmarks(listOf(l), owners) { holder }.single()
        // The newest of the co-owners' changes, named
        assertEquals("mine", now.photo?.pictureId)
        assertEquals("p1", now.photo?.by?.id)
        // I added it: others react to it, I do not
        assertEquals(true, now.photo?.mine)
        assertTrue(now.mayChangePhoto)
        // Shown: nothing else of mine to use again
        assertNull(now.reusablePhoto)
        // In history the minute's photo; nothing to change
        val then = buildLandmarks(listOf(l), owners, atMs = 60_000) { holder }.single()
        assertEquals("bob", then.photo?.pictureId)
        assertEquals(false, then.photo?.mine)
        assertFalse(then.mayChangePhoto)
        // A change of mine waiting shows at once; a removal shows none
        val waiting = mapOf("a" to PendingPhoto("a", localPath = "/x.jpg"))
        assertEquals(
            "/x.jpg",
            buildLandmarks(listOf(l), owners, pending = waiting) { holder }.single().photo?.localPath,
        )
        val removed = mapOf("a" to PendingPhoto("a"))
        assertNull(buildLandmarks(listOf(l), owners, pending = removed) { holder }.single().photo)
        // Not mine to change: the waiting change does not show
        val bobs = LandmarkHolder(OwnerSet.solo("p2"), 300_000)
        val held = buildLandmarks(listOf(l), owners, pending = waiting) { bobs }.single()
        assertNull(held.photo)
        assertFalse(held.mayChangePhoto)
    }

    @Test
    fun onlyApprovedLandmarksShowOldestFirst() {
        val shown =
            buildLandmarks(
                listOf(landmark("b", 6_000), landmark("pending", null), landmark("a", 5_000)),
                owners,
            ) { null }
        assertEquals(listOf("a", "b"), shown.map { it.id })
        assertEquals("Landmark a", shown.first().name)
        assertEquals("Cat", shown.first().proposer.name)
    }

    @Test
    fun anUnknownIconShowsTheFallback() {
        val shown =
            buildLandmarks(listOf(landmark("a", icon = "volcano"), landmark("b", icon = "church")), owners) {
                null
            }
        assertEquals(listOf(FALLBACK_LANDMARK_ICON, "church"), shown.map { it.icon })
    }

    @Test
    fun theMarkerTakesTheHoldersColourAndNobodysIsGrey() {
        val holders =
            mapOf(
                "solo" to LandmarkHolder(OwnerSet.solo("p2"), 7_000),
                "shared" to LandmarkHolder(OwnerSet.of("p1", "p3"), 8_000),
            )
        val shown =
            buildLandmarks(listOf(landmark("solo"), landmark("shared"), landmark("free")), owners) { holders[it.id] }
                .associateBy { it.id }
        val solo = shown.getValue("solo")
        assertEquals("p2", solo.holder?.key)
        assertEquals(7_000L, solo.sinceMs)
        assertEquals(listOf(PlayerPalette[1].base), solo.fills)
        assertEquals(PlayerPalette[1].badgeText, solo.ink)
        assertFalse(solo.halo)
        // Co-owned: a slice per owner in the badge's order (me first)
        val shared = shown.getValue("shared")
        assertEquals(listOf("p1", "p3"), shared.holder?.members?.map { it.id })
        assertEquals(listOf(PlayerPalette[0].base, PlayerPalette[2].base), shared.fills)
        // Both white on their colour: no halo needed
        assertEquals(PlayerPalette[0].badgeText, shared.ink)
        assertFalse(shared.halo)
        val free = shown.getValue("free")
        assertNull(free.holder)
        assertNull(free.sinceMs)
        assertEquals(listOf(UNHELD_LANDMARK_FILL), free.fills)
        assertEquals(UNHELD_LANDMARK_INK, free.ink)
        assertFalse(free.halo)
    }

    @Test
    fun inHistoryOnlyThoseApprovedByTheMinuteShown() {
        val at = 100 * MS_PER_MINUTE
        val shown =
            buildLandmarks(
                listOf(
                    landmark("before", at - MS_PER_MINUTE),
                    landmark("within", at + 59_000),
                    landmark("after", at + MS_PER_MINUTE),
                ),
                owners,
                atMs = at,
            ) { null }
        assertEquals(listOf("before", "within"), shown.map { it.id })
    }

    @Test
    fun theLiveHoldersComeFromTheServer() {
        val claims = listOf(claimOf(1, acceptedAtMs = 1_000), claimOf(2, playerId = "p2", acceptedAtMs = 9_000))
        val landmarks = listOf(landmark("l1", 5_000), landmark("far", 5_000, xM = 2_000.0))
        val state = stateOf(claims, landmarks).world
        val shown = liveLandmarks(state, landmarks, owners).associateBy { it.id }
        // Bob took the square after the approval: his since his claim
        assertEquals("p2", shown.getValue("l1").holder?.key)
        assertEquals(9_000L, shown.getValue("l1").sinceMs)
        assertNull(shown.getValue("far").holder)
        // One approved in a later sync waits for the sync that knows it, instead of showing grey
        val newer = landmarks + landmark("new", 10_000, xM = 150.0)
        assertEquals(listOf("far", "l1"), liveLandmarks(state, newer, owners).map { it.id })
        val synced = liveLandmarks(stateOf(claims, newer).world, newer, owners).associateBy { it.id }
        assertEquals("p2", synced.getValue("new").holder?.key)
    }

    private class Controllers(
        val landmark: LandmarkViewController,
        val player: PlayerViewController,
        val land: LandStoryController,
        val landmarks: MutableStateFlow<List<LandmarkUi>>,
        var onMap: Boolean = true,
    )

    private fun controllers(block: suspend Controllers.() -> Unit) =
        runBlocking {
            val server = stateOf(listOf(claimOf(1, squareLoop())), emptyList())
            val claims = MutableStateFlow(server.world)
            val ownersFlow = MutableStateFlow(owners)
            val landmarks = MutableStateFlow(listOf(landmarkUi("l1"), landmarkUi("l2")))
            lateinit var c: Controllers
            val land =
                LandStoryController(
                    claims,
                    ownersFlow,
                    MutableStateFlow(emptyList<RecordedRun>()),
                    flowOf(emptyList()),
                    MutableStateFlow(null),
                    MutableStateFlow(false),
                    server,
                ) { c.onMap }
            val player = PlayerViewController(claims, ownersFlow, { c.onMap }, { c.onMap }, land)
            val landmark = LandmarkViewController(landmarks, { c.onMap }, land, player)
            c = Controllers(landmark, player, land, landmarks)
            c.block()
        }

    @Test
    fun aReactionsNotificationShowsThePhotoWholeOnce() =
        controllers {
            landmark.show("l1", "pic")
            assertEquals("l1", landmark.view.first()?.id)
            assertEquals("pic", landmark.whole.value)
            landmark.wholeShown()
            assertNull(landmark.whole.value)
            // Never on a card opened later by hand
            landmark.show("l1", "pic")
            landmark.close()
            assertNull(landmark.whole.value)
            landmark.show("l1", "pic")
            landmark.open("l2")
            assertNull(landmark.whole.value)
        }

    @Test
    fun aLandmarkTapOpensItsCardAndClosesTheOthers() =
        controllers {
            land.tap(8.601, 50.1009)
            assertTrue(land.isOpen)
            landmark.tapMap(8.601, 50.1009, "p1", "l2")
            assertTrue(landmark.isOpen)
            assertFalse(land.isOpen)
            assertEquals("l2", landmark.view.first()?.id)
            // From a player view too
            player.open("p2")
            landmark.tapMap(8.601, 50.1009, null, "l1")
            assertFalse(player.isOpen)
            assertEquals("l1", landmark.view.first()?.id)
        }

    @Test
    fun aTapElsewhereClosesTheCardAndGoesOnAsBefore() =
        controllers {
            landmark.open("l1")
            // A solo badge: the player view
            landmark.tapMap(8.601, 50.1009, "p2", null)
            assertFalse(landmark.isOpen)
            assertTrue(player.isOpen)
            // Land: the story
            landmark.open("l1")
            assertFalse(player.isOpen)
            landmark.tapMap(8.601, 50.1009, null, null)
            assertFalse(landmark.isOpen)
            assertTrue(land.isOpen)
            landmark.close()
            assertNull(landmark.view.first())
        }

    @Test
    fun landmarksOpenNothingOffTheMapScreen() =
        controllers {
            onMap = false
            landmark.tapMap(8.601, 50.1009, null, "l1")
            assertFalse(landmark.isOpen)
            landmark.open("l1")
            assertFalse(landmark.isOpen)
        }

    @Test
    fun aLandmarkThatIsGoneClosesItsCard() =
        controllers {
            landmark.open("l2")
            assertNotNull(landmark.view.first())
            landmarks.value = listOf(landmarkUi("l1"))
            assertNull(landmark.view.first())
            assertFalse(landmark.isOpen)
        }

    @Test
    fun historyDrawsTheLandmarksOfThenWithTheirHoldersThen() =
        runBlocking {
            val minute = MS_PER_MINUTE
            val t0 = 1_000 * minute
            val claims =
                listOf(
                    claimOf(1, acceptedAtMs = t0),
                    claimOf(2, playerId = "p2", acceptedAtMs = t0 + 30 * minute),
                )
            val landmarks = listOf(landmark("early", t0 + 10 * minute), landmark("late", t0 + 50 * minute, xM = 150.0))
            val server = stateOf(claims, landmarks)
            val state = MutableStateFlow(server.world)
            val job = Job()
            val scope = CoroutineScope(coroutineContext + job)
            try {
                val clock = { t0 + 60 * minute }
                val c = HistoryController(scope, clock, { state.value.historyIndex }, { true })
                val view =
                    HistoryView(
                        scope,
                        c,
                        state,
                        flowOf(landmarks),
                        MutableStateFlow(owners),
                        server,
                        { 1L },
                        clock = clock,
                    )
                c.open()

                /** Shows [ms] and waits for its landmarks to [match] (the frame of a new time comes a little later). */
                suspend fun landmarksAt(
                    ms: Long,
                    match: (String) -> Boolean,
                ) {
                    c.scrubTo(ms)
                    withTimeout(10_000) { view.ui.first { it?.atMs == ms && it.landmarks?.json?.let(match) == true } }
                }
                // After the approval, before Bob's claim: only the early one, in Ann's colour
                landmarksAt(t0 + 20 * minute) {
                    "\"early\"" in it && "\"late\"" !in it && "\"key\":\"p1\"" in it
                }
                // After Bob's claim: his
                landmarksAt(t0 + 40 * minute) { "\"key\":\"p2\"" in it && "\"key\":\"p1\"" !in it }
                // Both once the late one is approved
                landmarksAt(t0 + 55 * minute) { "\"late\"" in it && "\"early\"" in it }
            } finally {
                job.cancel()
            }
        }
}
