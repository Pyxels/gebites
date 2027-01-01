package de.gebites.server

import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.SpecialAwardDto
import de.gebites.core.score.Season
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 60 * 60 * 1000L
private const val DAY = 24 * HOUR

/** The season recap and the new month's card for the web app. */
class RecapViewTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val nov = Season(2026, 11)
    private var now = nov.startMs + 10 * DAY
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }) }

    @After
    fun close() = service.close()

    private fun player(
        name: String,
        color: Int,
    ): PlayerRow = assertNotNull(service.authenticate(service.register(RegisterRequest(name, color, "code")).token))

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    /** [side] metres square around, 4 [side] long. */
    private fun block(side: Double) = trackM(listOf(0.0 to 0.0, side to 0.0, side to side, 0.0 to side, 0.0 to 0.0))

    @Test
    fun fullCircleTakesTheLengthOfEveryRunOfTheMonth() {
        val ann = player("Ann", 0)
        val bob = player("Bob", 1)
        // Of October: not hers in November
        now = nov.startMs - HOUR
        service.upload(ann, upload(outAndBack()))
        now = nov.startMs + 10 * DAY
        service.upload(ann, upload(block(3_000.0)))
        now += 2 * DAY
        service.upload(bob, upload(block(3_000.0)))
        // Out and back, and one he deletes
        now += 2 * DAY
        service.upload(bob, upload(outAndBack()))
        val deleted = upload(block(100.0))
        service.upload(bob, deleted)
        service.deleteRun(bob, deleted.id)
        // One on the last day, closed by hand after it: 1,109 m and the line back of 91 m, all of it November's
        now = nov.endMs - HOUR
        val late = upload(lateStart())
        service.upload(bob, late)
        now = nov.endMs + HOUR
        service.closeRun(bob, late.id)
        now = nov.finalAtMs
        val recap = assertNotNull(service.recapView(bob).body)
        val circle = recap.awards.single { it.kind == "circle" }
        assertEquals(listOf(listOf(ann.id)), circle.winners)
        // pi / 4 of a circle, a little under (the corners)
        assertEquals(78.5, circle.value, 0.5)
        val mine = assertNotNull(circle.mine)
        // Of his 13,800 m the 600 m out and back got nothing
        assertEquals(circle.value * 13_200 / 13_800, mine.value, 0.2)
        assertEquals(circle.value - mine.value, assertNotNull(circle.gap), 1e-9)
        assertEquals(2, circle.reached)
        val land = assertNotNull(circle.circles)
        assertEquals(9_090_000.0, land.claimedM2, 60_000.0)
        assertEquals((12_000.0 * 12_000 + 1_200 * 1_200 + 600 * 600) / (4 * Math.PI), land.circleM2, 60_000.0)
        val sketch = assertNotNull(circle.sketch)
        assertEquals(ann.id, sketch.shapes.single().playerId)
        assertTrue(assertNotNull(sketch.circle).r > 400)
        // Nobody asked who did not run
        val cleo = player("Cleo", 2)
        val hers = assertNotNull(service.recapView(cleo).body).awards.single { it.kind == "circle" }
        assertNull(hers.circles)
        assertEquals(circle.value, hers.value)
    }

    @Test
    fun aFinalSeasonIsRecappedForEveryPlayer() {
        val ann = player("Ann", 0)
        val bob = player("Bob", 1)
        // Ann runs 4 ha on Nov 11; Bob never runs
        service.upload(ann, upload(square()))
        // Cleo joins in December: November was before her
        now = nov.endMs + HOUR
        val cleo = player("Cleo", 2)
        assertApi(404, "not_final") { service.recapView(ann) }
        // The new month's card while November is provisional
        val start = assertNotNull(service.monthStartView(ann).body)
        assertEquals("2026-11", start.season)
        assertEquals(nov.finalAtMs, start.finalAtMs)
        assertEquals(1, start.mine?.rank)
        assertTrue(start.existed)
        // The land that ages comes along, so the web app can show it: Ann's square
        val startAging = assertNotNull(start.nextAging)
        assertEquals(1, startAging.polygons.size)
        assertEquals(4, assertNotNull(startAging.bounds).size)
        assertNull(assertNotNull(service.monthStartView(bob).body).mine)
        assertEquals(false, service.monthStartView(cleo).body?.existed)

        now = nov.finalAtMs
        assertApi(404, "not_provisional") { service.monthStartView(ann) }
        val (tag, recap) = service.recapView(ann).let { it.tag to assertNotNull(it.body) }
        assertEquals("2026-11", recap.season)
        assertEquals(listOf(ann.id), recap.podium.map { it.playerId })
        assertEquals("Ann", recap.podium.single().name)
        val mine = assertNotNull(recap.mine)
        // 4 ha for 20 days, a little under (the square's corners)
        assertEquals(790L, mine.shownTenths)
        assertEquals(mine.shownTenths, assertNotNull(mine.breakdown).landTenths)
        assertEquals(1, recap.runsClaimed)
        // Ann alone claimed land, all of it nobody's
        assertEquals(listOf("bite", "explorer"), recap.awards.map { it.kind })
        assertTrue(recap.awards.all { it.winners == listOf(listOf(ann.id)) })
        assertEquals(nov.startMs + 10 * DAY, recap.awards.first().atMs)
        assertNull(recap.myBestAward)
        // The story: Ann alone in each award, the bite with its land, and the month's one run in the picture
        val bite = recap.awards.first()
        assertEquals(1, bite.reached)
        assertEquals(listOf(1 to listOf(ann.id)), bite.top.map { it.rank to it.who })
        assertEquals(bite.top.single(), bite.mine)
        assertNull(bite.rival)
        assertEquals(ann.id, assertNotNull(bite.sketch).shapes.single().playerId)
        assertNull(recap.awards.last().sketch)
        val opening = assertNotNull(recap.opening)
        assertEquals(listOf(1, 1, 0), listOf(opening.runs, opening.players, opening.elsewhere))
        assertEquals(1, opening.sketch.shapes.size)
        // Claimed Nov 11: 75 % from Dec 11, within the month ahead
        val aging = assertNotNull(recap.nextAging)
        assertEquals(75 to nov.startMs + 40 * DAY, aging.percent to aging.atMs)
        assertEquals(1, aging.polygons.size)
        val (west, south, east, north) = assertNotNull(aging.bounds)
        assertTrue(west < east && south < north)
        assertTrue(recap.existed)
        // Only Ann scored
        assertEquals(1, recap.scorers)
        // The same question: the same tag, nothing computed for a known one
        assertEquals(tag, service.recapView(ann).tag)
        assertTrue(service.recapView(ann, known = setOf(tag)).notModified)
        assertEquals(tag, service.recapView(ann, nov).tag)
        // Bob did not score but was there; Cleo was not
        val forBob = assertNotNull(service.recapView(bob).body)
        assertNull(forBob.mine)
        assertEquals(0, forBob.runsClaimed)
        assertNull(forBob.nextAging)
        assertTrue(forBob.existed)
        assertEquals(false, service.recapView(cleo).body?.existed)
        // Past the step the next one is a month on: the answer changes
        now = nov.startMs + 40 * DAY + HOUR
        assertNotEquals(tag, service.recapView(ann, nov).tag)
        assertEquals(
            50,
            service
                .recapView(ann, nov)
                .body
                ?.nextAging
                ?.percent,
        )
        // A month that is not final has none
        assertApi(404, "not_final") { service.recapView(ann, Season(2026, 12)) }
    }

    @Test
    fun aSpecialAwardShowsInItsSeasonsRecapOnceFinal() {
        val awards =
            mapOf(
                nov to SpecialAward("Mud king", "Ran in\n  the rain.\n", "BOB", listOf("Nobody", "Ann", "bob")),
                nov.previous() to SpecialAward("Ghost", "Never seen.", "Casper"),
            )
        GameService(Store.open(tmp.root.resolve("s.db").path), "code", { now }, specialAwards = awards).use { service ->
            fun join(
                name: String,
                color: Int,
            ) = assertNotNull(service.authenticate(service.register(RegisterRequest(name, color, "code")).token))
            val ann = join("Ann", 0)
            val bob = join("Bob", 1)
            assertEquals(listOf("2026-11: Nobody", "2026-10: Casper"), service.unknownSpecialPlayers())
            now = nov.finalAtMs - 1
            assertApi(404, "not_final") { service.recapView(ann) }
            now = nov.finalAtMs
            // Also in a month nobody ran in, and to everyone the same
            val special = assertNotNull(assertNotNull(service.recapView(ann).body).special)
            assertEquals(SpecialAwardDto("Mud king", "Ran in the rain.", bob.id, listOf(ann.id)), special)
            assertEquals(special, service.recapView(bob).body?.special)
            // Its winner is nobody: left out
            assertNull(assertNotNull(service.recapView(ann, nov.previous()).body).special)
        }
    }
}
