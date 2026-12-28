package de.gebites.server

import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkState
import de.gebites.core.api.RegisterRequest
import de.gebites.core.geo.LocalProjection
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** A start from the snapshot is a start from the whole log, only sooner; and a snapshot that does not fit is ignored. */
class SnapshotStartTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val db get() = tmp.root.resolve("g.db").path
    private val file get() = tmp.root.resolve("g.db.world")

    /** Every full replay, by how many claims it was of. */
    private val fullReplays = ArrayList<Int>()

    private fun <T> run(block: GameService.() -> T): T =
        GameService(
            Store.open(db),
            "code",
            { now },
            { c, l, m, before ->
                if (before == null) fullReplays += c.size
                replayOf(c, l, m, before)
            },
            snapshotFile = file,
        ).use(block)

    private fun GameService.newPlayer(
        name: String,
        color: Int,
    ): String = register(RegisterRequest(name, color, "code")).token

    private fun GameService.all(tokens: List<String>): List<Any?> =
        tokens.map { assertNotNull(authenticate(it)) }.flatMap {
            listOf(
                synced(it),
                mapView(it).second,
                historyFrame(it, claimsAfter(0).last().seq, now).body,
            )
        }

    /** What a start from the log alone tells, on a copy of the database. */
    private fun fromTheLog(tokens: List<String>): List<Any?> {
        val copy = tmp.newFolder().resolve("g.db")
        Store.open(db).use { it.execute("VACUUM INTO '${copy.path}'") }
        return GameService(Store.open(copy.path), "code", { now }).use { it.all(tokens) }
    }

    @Test
    fun aStartReplaysOnlyTheClaimsSinceTheSnapshot() {
        lateinit var tokens: List<String>
        lateinit var runs: List<String>
        run {
            tokens = listOf(newPlayer("Ann", 0), newPlayer("Bob", 1), newPlayer("Cat", 2))
            val players = tokens.map { assertNotNull(authenticate(it)) }
            runs =
                (0 until 40).map { k ->
                    now += 3 * HOUR
                    upload(square(30.0 * k)).also { upload(players[k % 3], it) }.id
                }
        }
        assertEquals(listOf(0), fullReplays)
        assertTrue(file.length() > 0)
        val stamp = file.readBytes()
        run {
            assertTrue(claimsReplayed in 1..32, "$claimsReplayed")
            assertEquals(fromTheLog(tokens), all(tokens))
        }
        assertEquals(listOf(0), fullReplays)
        assertTrue(stamp.contentEquals(file.readBytes()))
        // A recent run deleted keeps it, an old one makes another
        run {
            deleteRun(assertNotNull(authenticate(tokens[38 % 3])), runs[38])
            assertTrue(claimsReplayed <= 4)
        }
        run { assertEquals(fromTheLog(tokens), all(tokens)) }
        assertEquals(listOf(0), fullReplays)
        // A landmark approved is in the next one
        run {
            val (ann, bob, cat) = tokens.map { assertNotNull(authenticate(it)) }
            val id = UUID.randomUUID().toString()
            proposeLandmark(ann, LandmarkProposal(id, "Old Mill", "windmill", LON, LAT))
            voteLandmark(bob, id, true)
            assertEquals(LandmarkState.APPROVED, voteLandmark(cat, id, true).state)
            assertEquals(0, claimsReplayed)
        }
        run { assertEquals(fromTheLog(tokens), all(tokens)) }
        assertEquals(listOf(0), fullReplays)
    }

    @Test
    fun aSnapshotThatIsDamagedOrOfAnotherLogIsMadeAnew() {
        lateinit var tokens: List<String>
        run {
            tokens = listOf(newPlayer("Ann", 0))
            val ann = assertNotNull(authenticate(tokens[0]))
            repeat(12) {
                now += HOUR
                upload(ann, upload(square(30.0 * it)))
            }
        }
        fullReplays.clear()
        val whole = file.readBytes()
        file.writeBytes(whole.copyOf(whole.size / 2))
        run { assertEquals(12, claimsReplayed) }
        assertEquals(listOf(12), fullReplays)
        // Written again by that start
        run { assertTrue(claimsReplayed < 12) }
        assertEquals(listOf(12), fullReplays)
        // A claim changed by hand in the database
        Store.open(db).use {
            it.execute(
                "UPDATE claims SET geometry_json = (SELECT geometry_json FROM claims WHERE seq = 2) WHERE seq = 1",
            )
        }
        run { assertEquals(fromTheLog(tokens), all(tokens)) }
        assertEquals(listOf(12, 12), fullReplays)
        // An old one, as when the later ones could not be written: this start makes up for it
        val old = file.readBytes()
        run {
            val ann = assertNotNull(authenticate(tokens[0]))
            repeat(40) {
                now += HOUR
                upload(ann, upload(square(400 + 30.0 * it)))
            }
        }
        file.writeBytes(old)
        run { assertTrue(claimsReplayed >= 40) }
        run { assertTrue(claimsReplayed < 40, "$claimsReplayed") }
        // Where it cannot be written the server runs all the same
        file.delete()
        file.mkdir()
        file.resolve("in the way").writeText("")
        run { assertEquals(52, claimsReplayed) }
        // Nor does what was written of it stay: on a full disk it would take the database's room
        assertEquals(
            listOf("g.db", "g.db.world"),
            tmp.root
                .list()
                ?.filter { it.startsWith("g.db") }
                ?.sorted(),
        )
    }

    private companion object {
        /** Beside the first squares. */
        val at = LocalProjection(52.5, 13.4)
        val LON = at.lon(50.0)
        val LAT = at.lat(50.0)
    }
}
