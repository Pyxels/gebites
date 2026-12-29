package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import de.gebites.core.api.JointKind
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.SyncRequest
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.ClaimTrim
import de.gebites.core.loop.LoopClosing
import de.gebites.core.loop.LoopDetector
import de.gebites.core.score.Season
import de.gebites.core.sync.SyncParts
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val DAY = 24 * 60 * 60 * 1000L

/** The update that takes thin parts (rule 2) off the claims stored before: version 18 to 19 of the schema. */
class TrimmedClaimsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val path get() = tmp.root.resolve("g.db").path

    /** In December 2026; November is final. */
    private val now = Instant.parse("2026-12-20T12:00:00Z").toEpochMilli()

    /** The claim of [points] as it was stored before: with its thin parts. */
    private fun oldClaim(points: List<TrackPoint>): MultiPolygon =
        Geo.unionAll(LoopDetector.detect(points).map { it.geometry })

    /** The land closing [points] by hand added before, beside [own]: its pieces of at least 0.1 ha, thin or not. */
    private fun oldClosing(
        points: List<TrackPoint>,
        own: MultiPolygon,
    ): MultiPolygon {
        val rest = Geo.difference(Geo.unionAll(LoopClosing.of(points).closingLoops.map { it.geometry }), own)
        val parts =
            (0 until rest.numGeometries)
                .map {
                    rest.getGeometryN(
                        it,
                    ) as Polygon
                }.filter { Areas.m2(it) >= 1_000 }
        return Geo.FACTORY.createMultiPolygon(parts.toTypedArray())
    }

    private fun json(land: MultiPolygon) = GebitesJson.encodeToString(coordsSerializer, GeoCodec.toCoords(land))

    private fun land(json: String) = GeoCodec.fromCoords(GebitesJson.decodeFromString(coordsSerializer, json))

    private fun Store.player(id: String) = insertPlayer(PlayerRow(id, id, 0, 1), TokenRow("hash-$id", id, 1, "d-$id"))

    private fun Store.run(
        id: String,
        geometryJson: String,
        atMs: Long = now - DAY,
        playerId: String = "p1",
        jointWith: Long? = null,
    ): Long {
        val run = RunRow(id, playerId, atMs - 2, atMs - 1, atMs, false, 1, "[]")
        val kind = jointWith?.let { JointKind.COURSE }
        return assertNotNull(insertRun(run, ClaimInsert(atMs, geometryJson, jointWith, kind)))
    }

    /**
     * Back before version 19: the claims as they were stored, nobody follows whoever joins (version 20) and no
     * reactions (version 21).
     */
    private fun Store.toVersion18() {
        execute("DROP TABLE landmark_reactions")
        execute("ALTER TABLE players DROP COLUMN follows_new")
        execute("PRAGMA user_version = 18")
    }

    /** The database as [fill] leaves it, of version 18; then the claims' land after the update, by seq. */
    private fun updated(
        atMs: Long = now,
        fill: Store.() -> Unit,
    ): Map<Long, ClaimRow> {
        Store.open(path) { now }.use {
            it.player("p1")
            it.fill()
            it.toVersion18()
        }
        return reopened(atMs)
    }

    private fun reopened(atMs: Long): Map<Long, ClaimRow> =
        Store.open(path) { atMs }.use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            store.loadClaims().associateBy { it.seq }
        }

    @Test
    fun aDetourGoesAndTheRestStays() {
        val spur = oldClaim(squareWithDetour())
        assertTrue(spur.numGeometries > 1)
        // Written otherwise than the server does: what does not change keeps its text
        val whole = json(oldClaim(square(1_000.0))).replace(",", ", ")
        val thin = json(oldClaim(thinLoop()))
        assertTrue(ClaimTrim.of(land(thin)).isEmpty)
        val claims =
            updated {
                player("p2")
                run("spur", json(spur))
                run("whole", whole)
                run("thin", thin)
                run("broken", "[[")
                run("gone", "[]")
                execute("UPDATE runs SET deleted_at = 9 WHERE id = 'gone'")
                run("joint", json(spur), playerId = "p2", jointWith = 1)
            }
        val trimmed = claims.getValue(1)
        assertEquals(json(ClaimTrim.of(spur)), trimmed.geometryJson)
        assertEquals(1, land(trimmed.geometryJson).numGeometries)
        assertEquals(listOf(whole, thin, "[[", "[]"), (2L..5L).map { claims.getValue(it).geometryJson })
        // Only the land of the row changes
        val joint = claims.getValue(6)
        assertEquals(
            ClaimRow(
                6,
                "p2",
                "joint",
                now - DAY,
                trimmed.geometryJson,
                1,
                JointKind.COURSE,
                runEndedAtMs =
                    now - DAY - 1,
            ),
            joint,
        )
        assertTrue(Store.migrationCopy(path, 18).isFile)
        // Once more changes nothing
        Store.open(path) { now }.use { it.toVersion18() }
        assertEquals(claims, reopened(now))
    }

    @Test
    fun aClosingClaimLosesItsDetourToo() {
        val block = listOf(0.0 to 0.0, 300.0 to 0.0) + detour() + listOf(300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0)
        // On the way the line back closes, a street run up and back on its other side, 15 m apart
        val street = listOf(300.0 to -200.0, 500.0 to -200.0, 500.0 to -185.0, 300.0 to -185.0)
        val points = trackM(block + listOf(0.0 to -300.0, 300.0 to -300.0) + street + (300.0 to -100.0))
        val own = oldClaim(points)
        val closing = oldClosing(points, own)
        val claims =
            updated {
                run("closed", json(own))
                insertClosingClaim("closed", "p1", now, json(closing))
            }
        assertEquals(listOf(false, true), claims.values.map { it.closing })
        val (ownNow, closingNow) = claims.values.map { land(it.geometryJson) }
        assertEquals(1, ownNow.numGeometries)
        assertEquals(1, closingNow.numGeometries)
        assertTrue(Areas.m2(closingNow) < Areas.m2(closing) - 1_000)
        assertTrue(Areas.m2(Geo.intersection(ownNow, closingNow)) < 1.0)
        // As the run would be closed today, and nothing the own claim lost
        val today = LoopClosing.addedLand(LoopClosing.of(points), ownNow)
        assertEquals(0.0, Areas.m2(today.symDifference(closingNow)), 5.0)
        assertTrue(Areas.m2(Geo.intersection(closingNow, Geo.difference(own, ownNow))) < 1.0)
    }

    @Test
    fun aFinalSeasonIsLeftAlone() {
        val spur = json(oldClaim(squareWithDetour()))
        val trimmed = json(ClaimTrim.of(land(spur)))
        val december = Season(2026, 12)
        val fill: Store.() -> Unit = {
            run("november", spur, december.startMs - 1)
            run("december", spur, december.startMs)
        }
        // Up to the last moment December is open, November is final since Dec 3
        val claims = updated(december.finalAtMs - 1, fill)
        assertEquals(listOf(spur, trimmed), claims.values.map { it.geometryJson })
        tmp.root.listFiles()!!.forEach { it.delete() }
        assertEquals(listOf(spur, spur), updated(december.finalAtMs, fill).values.map { it.geometryJson })
    }

    @Test
    fun aClockThatIsBehindOpensNoFinalSeason() {
        val spur = json(oldClaim(squareWithDetour()))
        val trimmed = json(ClaimTrim.of(land(spur)))
        val december = Season(2026, 12)
        // The server took a claim when November was final already, so it is, whatever the clock says at the start
        val claims =
            updated(atMs = 0) {
                run("november", spur, december.startMs - 1)
                run("december", spur, december.startMs + 10 * DAY)
            }
        assertEquals(listOf(spur, trimmed), claims.values.map { it.geometryJson })
    }

    @Test
    fun aNewDatabaseHasNothingToTrim() {
        Store.open(path) { now }.use {
            assertEquals("${Store.SCHEMA_VERSION}", it.scalar("PRAGMA user_version"))
            assertEquals(emptyList(), it.loadClaims())
        }
        assertFalse(Store.migrationCopy(path, 18).exists())
    }

    @Test
    fun phonesGetTheChangedLandAndNoOldWorldIsUsed() {
        val snapshot = tmp.root.resolve("g.db.world")

        fun <T> start(block: GameService.() -> T): T =
            GameService(Store.open(path) { now }, "code", { now }, snapshotFile = snapshot).use(block)
        val token =
            start {
                val token = register(RegisterRequest("Ann", 0, "code")).token
                val ann = assertNotNull(authenticate(token))
                upload(ann, upload(squareWithDetour()))
                upload(ann, upload(square(2_000.0)))
                token
            }
        // As an older server stored and showed it
        Store.open(path) { now }.use {
            it.execute("UPDATE claims SET geometry_json = '${json(oldClaim(squareWithDetour()))}' WHERE seq = 1")
        }
        val held = start { sync(assertNotNull(authenticate(token)), SyncRequest()).parts }
        assertTrue(snapshot.length() > 0)
        Store.open(path) { now }.use { it.toVersion18() }
        start {
            // The world kept from before is of other claims: all are replayed
            assertEquals(2, claimsReplayed)
            val ann = assertNotNull(authenticate(token))
            val request = SyncRequest(have = held.mapValues { it.value.tag })
            val answer = sync(ann, request)
            val name = held.keys.single { it.startsWith("land-") }
            assertNotEquals(held.getValue(name).tag, answer.parts.getValue(name).tag)
            // The phone has what one that held nothing gets
            val merged = assertNotNull(SyncParts.world(assertNotNull(SyncParts.merge(held, request, answer))))
            val fresh = assertNotNull(SyncParts.world(sync(ann, SyncRequest()).parts))
            assertEquals(fresh, merged)
            assertEquals(
                2,
                merged.map.lands
                    .single()
                    .polygons.size,
            )
        }
    }
}
