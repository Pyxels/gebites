package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import de.gebites.core.api.FollowedDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PhotoReactionDto
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val path get() = tmp.root.resolve("g.db").path

    private val player = PlayerRow("p1", "Ann", 0, 1)

    private fun token(
        hash: String,
        playerId: String = "p1",
    ) = TokenRow(hash, playerId, 1, "d-$hash")

    /** Tokens without their ids, which a migration draws at random. */
    private fun List<TokenRow>.withoutIds() = map { it.copy(id = "") }

    private fun run(id: String) = RunRow(id, "p1", 1, 2, 3, false, 1, "[]")

    @Test
    fun commitsSyncFully() {
        Store.open(path).use { store -> assertEquals("2", store.scalar("PRAGMA synchronous")) }
    }

    @Test
    fun theDatabaseIsCopiedBeforeAMigrationAndTheCopyKept() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.execute("DROP TABLE handovers")
            dropLandmarks(store)
            dropPush(store)
            dropPolar(store)
            dropGarmin(store)
            dropDevices(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 6")
        }
        val copy = Store.migrationCopy(path, 6)
        assertFalse(copy.exists())
        Store.open(path).use { assertEquals("${Store.SCHEMA_VERSION}", it.scalar("PRAGMA user_version")) }
        assertTrue(copy.isFile)
        // The copy is the old database, whole
        DriverManager.getConnection("jdbc:sqlite:${copy.path}").use { c ->
            c.createStatement().use { st ->
                st.executeQuery("PRAGMA user_version").use { rs -> assertEquals(6, rs.getInt(1)) }
                st.executeQuery("SELECT name FROM players").use { rs -> assertEquals("Ann", rs.getString(1)) }
            }
        }
        // Opening an up-to-date database copies nothing
        val modified = copy.lastModified()
        Store.open(path).use {}
        assertEquals(modified, copy.lastModified())
        assertEquals(1, tmp.root.listFiles()!!.count { it.name.contains(".before-") })
    }

    /** A database of schema 18 with one claim, before the update to come. */
    private fun oldDatabase() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            dropFollowsNew(store)
            store.execute("PRAGMA user_version = 18")
        }
    }

    /** The copies beside the database, finished or not. */
    private fun copies(): Set<String> =
        tmp.root
            .list()!!
            .filter { it.contains(".before-") }
            .toSet()

    @Test
    fun anUnfinishedOrBrokenCopyIsNotTakenForOne() {
        oldDatabase()
        // What an older server left on a full disk under the copy's own name, and what one that was cut off leaves now
        val broken = Store.migrationCopy(path, 18)
        assertTrue(broken.createNewFile())
        Store.partialCopy(path).writeText("half a copy")
        File("${Store.partialCopy(path).path}-journal").writeText("its journal")
        Store.open(path).use { assertEquals("${Store.SCHEMA_VERSION}", it.scalar("PRAGMA user_version")) }
        val copy = Store.migrationCopy(path, 18, 2)
        assertEquals(setOf(broken.name, copy.name), copies())
        assertEquals(0, broken.length())
        assertNull(Store.copyFault(copy, 18, "1"))
    }

    @Test
    fun aFinishedCopyStaysAndLaterDaysGetTheirOwn() {
        oldDatabase()
        Store.open(path).use {}
        val first = Store.migrationCopy(path, 18)
        val bytes = first.readBytes()
        // The copy restored, days of the older version, and the update again
        first.copyTo(File(path), overwrite = true)
        DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
            c.createStatement().use { it.execute("UPDATE claims SET accepted_at = 6") }
        }
        Store.open(path).use { assertEquals("${Store.SCHEMA_VERSION}", it.scalar("PRAGMA user_version")) }
        val second = Store.migrationCopy(path, 18, 2)
        assertEquals(setOf(first.name, second.name), copies())
        assertContentEquals(bytes, first.readBytes())
        DriverManager.getConnection("jdbc:sqlite:${second.path}").use { c ->
            c.createStatement().use { st ->
                st.executeQuery("SELECT accepted_at FROM claims").use { rs -> assertEquals(6, rs.getInt(1)) }
            }
        }
    }

    @Test
    fun aMigrationThatFailsAtEveryStartMakesOneCopy() {
        oldDatabase()
        // A reference to a player who is not there: the step rolls back
        DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
            c.createStatement().use { it.execute("UPDATE claims SET player_id = 'nobody'") }
        }
        repeat(3) { assertFailsWith<IllegalStateException> { Store.open(path) } }
        assertEquals(setOf(Store.migrationCopy(path, 18).name), copies())
    }

    @Test
    fun withoutACopyNothingIsMigrated() {
        oldDatabase()
        // Nothing can be written where the copy goes
        val partial = Store.partialCopy(path)
        assertTrue(partial.mkdir() && partial.resolve("in the way").createNewFile())
        val e = assertFailsWith<IllegalStateException> { Store.open(path) }
        assertTrue("not migrated" in e.message.orEmpty(), e.message)
        assertEquals(setOf(partial.name), copies())
        DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
            c.createStatement().use { st ->
                st.executeQuery("PRAGMA user_version").use { rs -> assertEquals(18, rs.getInt(1)) }
            }
        }
        // Once it can, the next start migrates
        assertTrue(partial.deleteRecursively())
        Store.open(path).use { assertEquals("${Store.SCHEMA_VERSION}", it.scalar("PRAGMA user_version")) }
        assertEquals(setOf(Store.migrationCopy(path, 18).name), copies())
    }

    @Test
    fun aCopyIsForTheServersUserOnlyAndOneItCannotReadCountsAsAnother() {
        oldDatabase()
        val unreadable = Store.migrationCopy(path, 18)
        // Reading a folder as a file fails for every user, root too
        assertTrue(unreadable.mkdir())
        Store.open(path).use {}
        val copy = Store.migrationCopy(path, 18, 2)
        assertNull(Store.copyFault(copy, 18, "1"))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(copy.toPath())))
    }

    @Test
    fun aMigrationNeedsRoomForTheCopyAndItself() {
        assertNull(Store.noRoomFault(size = 1024, free = 2048))
        assertEquals("only 1 KB free, 2 KB needed", Store.noRoomFault(size = 1024, free = 2047))
    }

    @Test
    fun aTransactionThatSQLiteEndedItselfSaysWhatWentWrongFirst() {
        Store.open(path).use { store ->
            val e =
                assertFailsWith<IllegalStateException> {
                    store.transaction {
                        store.execute("ROLLBACK")
                        error("the disk is full")
                    }
                }
            assertEquals("the disk is full", e.message)
            // And the next one works
            store.transaction { store.insertPlayer(player, token("hash")) }
            assertEquals("1", store.scalar("SELECT count(*) FROM players"))
        }
    }

    @Test
    fun aCopyIsCheckedBeforeItCounts() {
        oldDatabase()
        Store.open(path).use {}
        val copy = Store.migrationCopy(path, 18)
        assertNull(Store.copyFault(copy, 18, "1"))
        assertNotNull(Store.copyFault(copy, 17, "1"))
        assertNotNull(Store.copyFault(copy, 18, "2"))
        assertNotNull(Store.copyFault(tmp.root.resolve("none"), 18, "1"))
        assertFalse(tmp.root.resolve("none").exists())
        assertNotNull(Store.copyFault(tmp.newFile("empty"), 18, "1"))
        val cut = tmp.newFile("cut").also { it.writeBytes(copy.readBytes().copyOf((copy.length() / 2).toInt())) }
        assertNotNull(Store.copyFault(cut, 18, "1"))
    }

    @Test
    fun aTransactionInsideAnotherJoinsIt() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            // insertRun's own transaction joins the outer one, which then fails: nothing is committed
            assertFailsWith<IllegalStateException> {
                store.transaction {
                    store.insertRun(run("r1"), ClaimInsert(5, "[]"))
                    error("refused before the commit")
                }
            }
            assertNull(store.findRunRef("r1"))
            store.transaction { store.insertRun(run("r1"), ClaimInsert(5, "[]")) }
            assertEquals(1, store.loadClaims().size)
        }
    }

    @Test
    fun walAndSchemaVersion() {
        Store.open(path).use { store ->
            assertEquals("wal", store.scalar("PRAGMA journal_mode"))
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals("1", store.scalar("PRAGMA foreign_keys"))
        }
    }

    @Test
    fun reopeningKeepsTheRows() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            assertEquals(1L, store.insertRun(run("r1"), ClaimInsert(5, "[]")))
            assertNull(store.insertRun(run("r2"), null))
        }
        Store.open(path).use { store ->
            assertEquals(listOf(player), store.loadPlayers())
            assertEquals(run("r1"), store.findRun("r1"))
            assertEquals(RunRef("p1", 1, 3), store.findRunRef("r1"))
            assertNull(store.findRunRef("nope"))
            assertEquals(listOf(ClaimRow(1, "p1", "r1", 5, "[]", runEndedAtMs = 2)), store.loadClaims())
            assertEquals(2L, store.insertRun(run("r3"), ClaimInsert(6, "[]")))
        }
    }

    @Test
    fun newerDatabaseIsRefused() {
        Store.open(path).use { it.execute("PRAGMA user_version = ${Store.SCHEMA_VERSION + 1}") }
        assertFailsWith<IllegalStateException> { Store.open(path) }
    }

    @Test
    fun segmentStartsAreStored() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1").copy(segmentStarts = listOf(4, 9)), null)
        }
        Store.open(path).use { assertEquals(listOf(4, 9), it.findRun("r1")?.segmentStarts) }
    }

    @Test
    fun version1IsMigrated() {
        // A version 1 database as M4 to M6 wrote it, with a run and a claim
        DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
            c.createStatement().use { st ->
                V1_SCHEMA.forEach(st::execute)
                st.execute("INSERT INTO players VALUES ('p1', 'Ann', 'ann', 0, 1, NULL)")
                st.execute("INSERT INTO tokens VALUES ('hash', 'p1', 1)")
                st.execute("INSERT INTO runs VALUES ('r1', 'p1', 1, 2, 3, 0, 1, '[]')")
                st.execute(
                    "INSERT INTO claims(player_id, run_id, accepted_at, geometry_json) VALUES ('p1', 'r1', 5, '[]')",
                )
                st.execute("PRAGMA user_version = 1")
            }
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(listOf(player), store.loadPlayers())
            assertEquals(listOf(token("hash")).withoutIds(), store.loadTokens().withoutIds())
            assertEquals(run("r1"), store.findRun("r1"))
            assertEquals(listOf(ClaimRow(1, "p1", "r1", 5, "[]", runEndedAtMs = 2)), store.loadClaims())
            assertEquals(2L, store.insertRun(run("r2").copy(segmentStarts = listOf(1)), ClaimInsert(6, "[]")))
        }
        Store.open(path).use { assertEquals(listOf(1), it.findRun("r2")?.segmentStarts) }
    }

    @Test
    fun failedClaimRollsBackTheRun() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            // r2's claim insert is made to fail, so r2's run row must go too
            store.execute(
                "CREATE TRIGGER fail BEFORE INSERT ON claims WHEN NEW.run_id = 'r2' BEGIN " +
                    "SELECT RAISE(ABORT, 'forced'); END",
            )
            assertFailsWith<SQLException> { store.insertRun(run("r2"), ClaimInsert(6, "[]")) }
            assertNull(store.findRun("r2"))
            assertEquals(1, store.loadClaims().size)
            // The connection still works afterwards, in autocommit
            assertNull(store.insertRun(run("r3"), null))
        }
        Store.open(path).use { assertEquals(run("r3"), it.findRun("r3")) }
    }

    @Test
    fun aPlayerCanHoldSeveralTokens() {
        Store.open(path).use { store ->
            store.insertPlayer(player.copy(registrationHash = "reg"), token("t1"))
            store.insertToken(token("t2"))
            assertEquals(listOf(token("t1"), token("t2")), store.loadTokens())
            assertEquals(listOf(player.copy(registrationHash = "reg")), store.loadPlayers())
            assertFailsWith<SQLException> { store.insertPlayer(PlayerRow("p2", "Bob", 1, 2, "reg"), token("t3", "p2")) }
            // The failed player insert took its token with it
            assertEquals(2, store.loadTokens().size)
            assertFailsWith<SQLException> { store.insertToken(token("t1")) }
        }
    }

    @Test
    fun uniqueNameKeyOnly() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            assertFailsWith<SQLException> { store.insertPlayer(PlayerRow("p2", "ann", 1, 2), token("h2", "p2")) }
            store.insertPlayer(PlayerRow("p3", "Bob", 0, 3), token("h3", "p3"))
            assertEquals(listOf(0, 0), store.loadPlayers().map { it.colorIndex })
        }
    }

    @Test
    fun updateColorPersists() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.updateColor("p1", 5)
            assertFailsWith<IllegalStateException> { store.updateColor("nope", 5) }
        }
        Store.open(path).use { assertEquals(listOf(player.copy(colorIndex = 5)), it.loadPlayers()) }
    }

    @Test
    fun version2IsMigrated() {
        // A version 2 database as M7 wrote it: colours unique, with players, tokens, a run and a claim
        DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
            c.createStatement().use { st ->
                V1_SCHEMA.forEach(st::execute)
                st.execute("ALTER TABLE runs ADD COLUMN segment_starts TEXT NOT NULL DEFAULT '[]'")
                st.execute("INSERT INTO players VALUES ('p1', 'Ann', 'ann', 0, 1, 'reg')")
                st.execute("INSERT INTO players VALUES ('p2', 'Bob', 'bob', 1, 2, NULL)")
                st.execute("INSERT INTO tokens VALUES ('hash', 'p1', 1)")
                st.execute("INSERT INTO tokens VALUES ('hash2', 'p2', 2)")
                st.execute("INSERT INTO runs VALUES ('r1', 'p1', 1, 2, 3, 0, 1, '[]', '[4]')")
                st.execute(
                    "INSERT INTO claims(player_id, run_id, accepted_at, geometry_json) VALUES ('p1', 'r1', 5, '[]')",
                )
                st.execute("PRAGMA user_version = 2")
            }
        }
        val ann = player.copy(registrationHash = "reg")
        val bob = PlayerRow("p2", "Bob", 1, 2)
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals("1", store.scalar("PRAGMA foreign_keys"))
            assertEquals(listOf(ann, bob), store.loadPlayers())
            assertEquals(
                listOf(token("hash"), token("hash2", "p2").copy(createdAtMs = 2)).withoutIds(),
                store.loadTokens().withoutIds(),
            )
            assertEquals(run("r1").copy(segmentStarts = listOf(4)), store.findRun("r1"))
            assertEquals(listOf(ClaimRow(1, "p1", "r1", 5, "[]", runEndedAtMs = 2)), store.loadClaims())
            assertEquals("0", store.scalar("SELECT count(*) FROM pragma_foreign_key_check"))
            assertEquals("0", store.scalar("SELECT count(*) FROM sqlite_master WHERE name = 'players_new'"))
            // The same colour now fits; name key and registration hash stay unique
            store.insertPlayer(PlayerRow("p3", "Cat", 0, 3), token("h3", "p3"))
            assertFailsWith<SQLException> { store.insertPlayer(PlayerRow("p4", "ANN", 2, 4), token("h4", "p4")) }
            assertFailsWith<SQLException> {
                store.insertPlayer(PlayerRow("p5", "Dan", 2, 5, "reg"), token("h5", "p5"))
            }
            // Foreign keys are live again
            assertFailsWith<SQLException> { store.insertToken(token("h6", "ghost")) }
            assertEquals(2L, store.insertRun(run("r2"), ClaimInsert(6, "[]")))
        }
    }

    @Test
    fun jointLinksAreStored() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("h2", "p2"))
            assertEquals(1L, store.insertRun(run("r1"), ClaimInsert(5, "[]")))
            val bobRun = run("r2").copy(playerId = "p2")
            assertEquals(2L, store.insertRun(bobRun, ClaimInsert(6, "[]", jointWith = 1, jointKind = "together")))
            // A link must point at a claim
            assertFailsWith<SQLException> {
                store.insertRun(run("r3"), ClaimInsert(7, "[]", jointWith = 99, jointKind = "course"))
            }
        }
        Store.open(path).use { store ->
            assertEquals(
                listOf(
                    ClaimRow(1, "p1", "r1", 5, "[]", runEndedAtMs = 2),
                    ClaimRow(2, "p2", "r2", 6, "[]", 1, "together", runEndedAtMs = 2),
                ),
                store.loadClaims(),
            )
        }
    }

    @Test
    fun linkEventsAreAppended() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            store.insertRun(run("r2"), ClaimInsert(6, "[]", jointWith = 1, jointKind = "course"))
            assertEquals(1L, store.insertLinkEvent("void", 2, null, "p1", 10))
            // The same claim again (void, join, void): not unique
            assertEquals(2L, store.insertLinkEvent("join", 2, 1, "p1", 11))
            assertFailsWith<SQLException> { store.insertLinkEvent("void", 99, null, "p1", 12) }
            assertFailsWith<SQLException> { store.insertLinkEvent("void", 2, null, "ghost", 12) }
        }
        Store.open(path).use { store ->
            assertEquals(
                listOf(LinkEventDto(1, "void", 2, null, "p1", 10), LinkEventDto(2, "join", 2, 1, "p1", 11)),
                store.loadLinkEvents(),
            )
        }
    }

    @Test
    fun version3IsMigrated() {
        // A version 3 database: claims without links, no link events
        DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
            c.createStatement().use { st ->
                V1_SCHEMA
                    .map {
                        it.replace(
                            "color INTEGER NOT NULL UNIQUE",
                            "color INTEGER NOT NULL",
                        )
                    }.forEach(st::execute)
                st.execute("ALTER TABLE runs ADD COLUMN segment_starts TEXT NOT NULL DEFAULT '[]'")
                st.execute("INSERT INTO players VALUES ('p1', 'Ann', 'ann', 0, 1, NULL)")
                st.execute("INSERT INTO runs VALUES ('r1', 'p1', 1, 2, 3, 0, 1, '[]', '[]')")
                st.execute(
                    "INSERT INTO claims(player_id, run_id, accepted_at, geometry_json) VALUES ('p1', 'r1', 5, '[]')",
                )
                st.execute("PRAGMA user_version = 3")
            }
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(listOf(ClaimRow(1, "p1", "r1", 5, "[]", runEndedAtMs = 2)), store.loadClaims())
            assertEquals(emptyList(), store.loadLinkEvents())
            assertEquals(2L, store.insertRun(run("r2"), ClaimInsert(6, "[]", 1, "together")))
            assertEquals(1L, store.insertLinkEvent("void", 2, null, "p1", 7))
            assertEquals("0", store.scalar("SELECT count(*) FROM pragma_foreign_key_check"))
        }
    }

    @Test
    fun joinRequestsAreStoredWithOneOpenPerPair() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("h2", "p2"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            store.insertRun(run("r2").copy(playerId = "p2"), ClaimInsert(6, "[]"))
            val open = JoinRequestRow("q1", "p1", 1, "p2", 2, 10, "open")
            store.insertJoinRequest(open)
            // The same pair the other way round while one is open
            assertFailsWith<SQLException> {
                store.insertJoinRequest(
                    JoinRequestRow("q2", "p2", 2, "p1", 1, 11, "open"),
                )
            }
            store.setJoinRequestStatus("q1", "declined", 12)
            store.insertJoinRequest(JoinRequestRow("q3", "p2", 2, "p1", 1, 13, "open"))
            assertEquals(1L, store.acceptJoinRequest("q3", 2, 1, "p1", 14))
        }
        Store.open(path).use { store ->
            assertEquals(
                listOf(
                    JoinRequestRow("q1", "p1", 1, "p2", 2, 10, "declined", 12),
                    JoinRequestRow("q3", "p2", 2, "p1", 1, 13, "accepted", 14),
                ),
                store.loadJoinRequests(),
            )
            assertEquals(listOf(LinkEventDto(1, "join", 2, 1, "p1", 14)), store.loadLinkEvents())
        }
    }

    @Test
    fun version4IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            // Back to version 4: no join requests and no deletions yet
            store.execute("DROP TABLE join_requests")
            store.execute("ALTER TABLE runs DROP COLUMN deleted_at")
            store.execute("DROP TABLE handovers")
            dropLandmarks(store)
            dropPush(store)
            dropPolar(store)
            dropGarmin(store)
            dropDevices(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 4")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(emptyList(), store.loadJoinRequests())
            assertEquals(1, store.loadClaims().size)
            store.insertJoinRequest(JoinRequestRow("q1", "p1", 1, "p1", 1, 10, "open"))
            assertEquals("1", store.scalar("SELECT count(*) FROM join_requests"))
        }
    }

    /** Back before version 18: nobody follows anybody. */
    private fun dropFollows(store: Store) {
        dropFollowsNew(store)
        store.execute("DROP TABLE follows")
    }

    /** Back before version 20: nobody follows whoever joins. */
    private fun dropFollowsNew(store: Store) {
        dropReactions(store)
        store.execute("ALTER TABLE players DROP COLUMN follows_new")
    }

    /** Back before version 21: no reactions to landmark photos. */
    private fun dropReactions(store: Store) = store.execute("DROP TABLE landmark_reactions")

    /** An approved landmark `l1` of [player] with one photo of theirs, `c1`. */
    private fun landmarkWithPhoto(store: Store) {
        store.execute(
            "INSERT INTO landmarks(id, name, icon, lon, lat, proposed_by, proposed_at, approved_at) " +
                "VALUES ('l1', 'Mill', 'windmill', 13.4, 52.5, 'p1', 10, 20)",
        )
        store.insertLandmarkPhoto("l1", LandmarkPhotoDto("c1", "p1", 30, "c1"), byteArrayOf(1, 2, 3))
    }

    @Test
    fun version20IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(player.copy(id = "p2", name = "Bob"), token("hash2", "p2"))
            landmarkWithPhoto(store)
            dropReactions(store)
            store.execute("PRAGMA user_version = 20")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            // The photo from before the update takes reactions
            assertEquals(emptyMap(), store.loadReactions())
            assertEquals(1, store.putReaction("c1", "p2", "fire", 40))
        }
        Store.open(path).use { store ->
            assertEquals(mapOf("c1" to listOf(PhotoReactionDto(1, "p2", "fire"))), store.loadReactions())
        }
        assertTrue(Store.migrationCopy(path, 20).isFile)
        // The table as a fresh database makes it
        val fresh = tmp.root.resolve("fresh.db").path
        Store.open(fresh).use {}

        fun table(db: String) =
            Store.open(db).use { it.scalar("SELECT sql FROM sqlite_master WHERE name = 'landmark_reactions'") }
        assertEquals(table(fresh), table(path))
    }

    @Test
    fun aReactionKeepsItsIdAndGoesWithItsPictureOrPlayer() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(player.copy(id = "p2", name = "Bob"), token("hash2", "p2"))
            store.insertPlayer(player.copy(id = "p3", name = "Cat"), token("hash3", "p3"))
            landmarkWithPhoto(store)
            assertEquals(1, store.putReaction("c1", "p2", "fire", 40))
            assertEquals(2, store.putReaction("c1", "p3", "heart", 41))
            assertEquals(1, store.putReaction("c1", "p2", null, 42))
            assertEquals(1, store.putReaction("c1", "p2", "wow", 43))
            assertEquals(
                listOf(PhotoReactionDto(1, "p2", "wow"), PhotoReactionDto(2, "p3", "heart")),
                store.loadReactions()["c1"],
            )
            // Taken back ones do not count as deleted
            store.putReaction("c1", "p2", null, 44)
            assertEquals(0, store.deleteReactionsOf("p2"))
            assertEquals(listOf(PhotoReactionDto(2, "p3", "heart")), store.loadReactions()["c1"])
            assertEquals(1, store.deleteLandmarkPictures(listOf("c1")))
            assertEquals(emptyMap(), store.loadReactions())
            // No id is given twice
            store.insertLandmarkPhoto("l1", LandmarkPhotoDto("c2", "p1", 50, "c2"), byteArrayOf(1))
            assertTrue(store.putReaction("c2", "p3", "heart", 60) > 2)
            assertEquals(1, store.deleteReactionsOf("p3"))
        }
    }

    @Test
    fun version19IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(player.copy(id = "p2", name = "Bob"), token("hash2", "p2"))
            store.insertFollow("p1", "p2", 5)
            dropFollowsNew(store)
            store.execute("PRAGMA user_version = 19")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(listOf(FollowedDto("p2", 5)), store.loadFollows("p1"))
            // Off for everybody, until turned on
            assertFalse(store.followsNewPlayers("p1"))
            store.insertPlayer(PlayerRow("p3", "Cat", 2, 7), token("hash3", "p3"))
            store.setFollowsNewPlayers("p1", true)
            store.insertPlayer(PlayerRow("p4", "Dan", 3, 8), token("hash4", "p4"))
            assertEquals(listOf(FollowedDto("p2", 5), FollowedDto("p4", 8)), store.loadFollows("p1"))
            assertEquals(emptyList(), store.loadFollows("p4"))
        }
        assertTrue(Store.migrationCopy(path, 19).isFile)
    }

    @Test
    fun aPlayerNotInsertedIsNotFollowed() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            assertFalse(store.followsNewPlayers("p1"))
            store.setFollowsNewPlayers("p1", true)
            assertFailsWith<SQLException> { store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("hash", "p2")) }
            assertEquals(emptyList(), store.loadFollows("p1"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("hash2", "p2"))
            assertEquals(listOf(FollowedDto("p2", 2)), store.loadFollows("p1"))
        }
        Store.open(path).use { store -> assertTrue(store.followsNewPlayers("p1")) }
    }

    @Test
    fun version17IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(player.copy(id = "p2", name = "Bob"), token("hash2"))
            dropFollows(store)
            store.execute("PRAGMA user_version = 17")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(emptyList(), store.loadFollows("p1"))
            store.insertFollow("p1", "p2", 5)
            // Already: kept as it is
            store.insertFollow("p1", "p2", 6)
            assertEquals(listOf(FollowedDto("p2", 5)), store.loadFollows("p1"))
            assertEquals(emptyList(), store.loadFollows("p2"))
            store.deleteFollow("p1", "p2")
            assertEquals(emptyList(), store.loadFollows("p1"))
        }
        assertTrue(Store.migrationCopy(path, 17).isFile)
    }

    /** Back before version 16: no landmark photos. */
    private fun dropLandmarkPhotos(store: Store) {
        store.execute("DROP TABLE landmark_photo_uploads")
        store.execute("DROP TABLE landmark_photos")
        store.execute("DROP TABLE landmark_pictures")
    }

    @Test
    fun version16CountsLoopsAgain() {
        val small = listOf(150.0 to 0.0, 150.0 to -60.0, 210.0 to -60.0, 210.0 to 0.0, 150.0 to 0.0)
        val square = listOf(400.0 to 0.0, 400.0 to 400.0, 0.0 to 400.0, 0.0 to 0.0)
        val track =
            GebitesJson.encodeToString(
                ListSerializer(TrackPoint.serializer()),
                trackM(listOf(0.0 to 0.0) + small + square),
            )
        val counts = mapOf("many" to 2, "none" to 0, "broken" to 4, "starts" to 5, "gone" to 3)
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            for ((id, loops) in counts) {
                val json = if (id == "broken") "{" else track
                store.insertRun(run(id).copy(loops = loops, trackJson = json), ClaimInsert(5, "[]"))
            }
            store.markDeleted("gone")
            store.execute("UPDATE runs SET segment_starts = '[' WHERE id = 'starts'")
            dropFollows(store)
            store.execute("PRAGMA user_version = 16")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            // The claims stay; a run without loops keeps none, one that cannot be read or is deleted keeps its count
            assertEquals(counts + ("many" to 1), counts.keys.associateWith { store.findRunRef(it)?.loops })
            assertEquals(counts.size, store.loadClaims().size)
        }
        assertTrue(Store.migrationCopy(path, 16).isFile)
    }

    /** Marks run [id] deleted, its track as it is. */
    private fun Store.markDeleted(id: String) = execute("UPDATE runs SET deleted_at = 9 WHERE id = '$id'")

    @Test
    fun version15IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.execute(
                "INSERT INTO landmarks(id, name, icon, lon, lat, proposed_by, proposed_at, approved_at) " +
                    "VALUES ('l1', 'Mill', 'windmill', 13.4, 52.5, 'p1', 10, 20)",
            )
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 15")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            val photo = LandmarkPhotoDto("c1", "p1", 30, "c1")
            store.insertLandmarkPhoto("l1", photo, byteArrayOf(1, 2, 3))
            assertEquals(listOf(photo), store.loadLandmarks().single().photos)
            assertContentEquals(byteArrayOf(1, 2, 3), store.loadLandmarkPicture("c1"))
        }
        assertTrue(Store.migrationCopy(path, 15).isFile)
    }

    /** Back before version 15: no feedback admins. */
    private fun dropFeedbackAdmins(store: Store) {
        store.execute("ALTER TABLE players DROP COLUMN feedback_admin")
    }

    @Test
    fun version14IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 14")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(listOf(player), store.loadPlayers())
            store.setFeedbackAdmin(player.id, true)
            assertEquals(listOf(player.copy(feedbackAdmin = true)), store.loadPlayers())
        }
        assertTrue(Store.migrationCopy(path, 14).isFile)
        // The player columns as a fresh database makes them, in the same order
        val fresh = tmp.root.resolve("fresh.db").path
        Store.open(fresh).use {}

        fun columns(db: String) =
            DriverManager.getConnection("jdbc:sqlite:$db").use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("PRAGMA table_info(players)").use { rs ->
                        buildList { while (rs.next()) add(rs.getString(2)) }
                    }
                }
            }
        assertEquals(columns(fresh), columns(path))
        assertEquals(listOf("feedback_admin", "follows_new"), columns(path).takeLast(2))
    }

    /** Back before version 14: no rejected landmark proposals. */
    private fun dropRejections(store: Store) {
        store.execute("ALTER TABLE landmarks DROP COLUMN rejected_at")
    }

    @Test
    fun version13IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            dropRejections(store)
            store.execute(
                "INSERT INTO landmarks(id, name, icon, lon, lat, proposed_by, proposed_at) " +
                    "VALUES ('l1', 'Mill', 'windmill', 13.4, 52.5, 'p1', 10)",
            )
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 13")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(listOf(LandmarkDto("l1", "Mill", "windmill", 13.4, 52.5, "p1", 10)), store.loadLandmarks())
        }
        assertTrue(Store.migrationCopy(path, 13).isFile)
        // The landmark columns as a fresh database makes them, in the same order
        val fresh = tmp.root.resolve("fresh.db").path
        Store.open(fresh).use {}

        fun columns(db: String) =
            DriverManager.getConnection("jdbc:sqlite:$db").use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("PRAGMA table_info(landmarks)").use { rs ->
                        buildList { while (rs.next()) add(rs.getString(2)) }
                    }
                }
            }
        assertEquals(columns(fresh), columns(path))
        assertEquals("rejected_at", columns(path).last())
    }

    /** Back before version 13: no Web Push. */
    private fun dropPush(store: Store) {
        store.execute("DROP TABLE push_subscriptions")
        store.execute("DROP TABLE push_state")
        store.execute("DROP TABLE server_keys")
    }

    @Test
    fun version12IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            dropPush(store)
            dropRejections(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 12")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(emptyList(), store.loadPushSubscriptions())
            assertEquals(emptyMap(), store.loadPushStates())
            assertNull(store.serverKey("vapid"))
            store.putPushSubscription(PushSubscriptionRow("https://e/1", "p1", "d-hash", "k", "a", 5), 10)
            assertEquals(listOf("https://e/1"), store.loadPushSubscriptions().map { it.endpoint })
        }
        assertTrue(Store.migrationCopy(path, 12).isFile)
        // The tables as a fresh database makes them
        val fresh = tmp.root.resolve("fresh.db").path
        Store.open(fresh).use {}

        fun schema(db: String) =
            DriverManager.getConnection("jdbc:sqlite:$db").use { c ->
                c.createStatement().use { st ->
                    val sql =
                        "SELECT name, sql FROM sqlite_master WHERE name LIKE 'push%' OR name = 'server_keys' " +
                            "ORDER BY name"
                    st.executeQuery(sql).use { rs ->
                        buildList { while (rs.next()) add(rs.getString(1) to rs.getString(2)) }
                    }
                }
            }
        assertEquals(schema(fresh), schema(path))
        assertEquals(4, schema(fresh).count { it.second != null })
    }

    @Test
    fun pushSubscriptionsStateAndKeysAreStoredAndGoWithTheDeviceOrPlayer() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertToken(token("hash2"))

            fun sub(
                n: Int,
                device: String = "d-hash",
            ) = PushSubscriptionRow("https://fcm.googleapis.com/fcm/send/$n", "p1", device, "k$n", "a$n", n.toLong())
            (1..4).forEach { store.putPushSubscription(sub(it), 3) }
            // At most 3: the oldest went
            assertEquals(listOf(2, 3, 4), store.loadPushSubscriptions().map { it.createdMs.toInt() })
            // The same endpoint again replaces it
            store.putPushSubscription(sub(2, "d-hash2").copy(createdMs = 9), 3)
            assertEquals(listOf(3L, 4L, 9L), store.loadPushSubscriptions().map { it.createdMs })
            assertFalse("send/3" in store.loadPushSubscriptions().first().toString())
            assertFalse(store.deletePushSubscription(sub(3).endpoint, "p2"))
            assertTrue(store.deletePushSubscription(sub(3).endpoint, "p1"))
            assertFalse(store.deletePushSubscription(sub(3).endpoint))
            store.putPushState("p1", "{}")
            assertEquals(mapOf("p1" to "{}"), store.loadPushStates())
            // Signing the device out removes its subscription
            store.deleteToken("hash2")
            assertEquals(listOf(4L), store.loadPushSubscriptions().map { it.createdMs })
            // Signing the player out removes the rest and the state
            store.deleteTokens("p1")
            assertEquals(emptyList(), store.loadPushSubscriptions())
            assertEquals(emptyMap(), store.loadPushStates())
            val key = ServerKeyRow("vapid", "s3cret", "pub", 1)
            assertEquals(key, store.putServerKeyIfAbsent(key))
            assertEquals(key, store.putServerKeyIfAbsent(key.copy(privateKey = "other")))
            assertFalse("s3cret" in key.toString())
        }
    }

    /** Back before version 12: no Polar, no run sources. */
    private fun dropPolar(store: Store) {
        store.execute("DROP TABLE polar_links")
        store.execute("DROP TABLE polar_webhook")
        store.execute("DROP TABLE polar_revocations")
        store.execute("ALTER TABLE runs DROP COLUMN source")
    }

    @Test
    fun version11IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1"), null)
            dropPush(store)
            dropRejections(store)
            dropPolar(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 11")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertNull(store.findRun("r1")?.source)
            store.insertRun(run("r2").copy(source = "polar"), null)
            assertEquals("polar", store.findRun("r2")?.source)
            assertEquals(listOf(null, "polar"), store.liveRunInfosOf("p1").map { it.source })
            assertEquals(emptyList(), store.loadPolarLinks())
        }
        assertTrue(Store.migrationCopy(path, 11).isFile)
    }

    @Test
    fun aFreshSchemaIsTheMigratedOne() {
        val fresh = tmp.root.resolve("fresh.db").path
        Store.open(fresh).use {}
        Store.open(path).use { store ->
            dropPush(store)
            dropRejections(store)
            dropPolar(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 11")
        }

        fun schema(db: String) =
            DriverManager.getConnection("jdbc:sqlite:$db").use { c ->
                c.createStatement().use { st ->
                    val sql = "SELECT name, sql FROM sqlite_master WHERE name LIKE 'polar%' ORDER BY name"
                    st.executeQuery(sql).use { rs ->
                        buildList { while (rs.next()) add(rs.getString(1) to rs.getString(2)) }
                    }
                }
            }
        Store.open(path).use {}
        assertEquals(schema(fresh), schema(path))
        assertEquals(3, schema(fresh).count { it.second != null })

        // The run columns, in the same order
        fun columns(db: String) =
            DriverManager.getConnection("jdbc:sqlite:$db").use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("PRAGMA table_info(runs)").use { rs ->
                        buildList { while (rs.next()) add(rs.getString(2)) }
                    }
                }
            }
        assertEquals(columns(fresh), columns(path))
    }

    @Test
    fun polarLinksWebhookAndRevocationsAreStored() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            val link = PolarLinkRow("p1", "475", "m1", "v1.abc", 5, "{}")
            store.putPolarLink(link)
            store.updatePolarState("p1", """{"failures":1}""")
            assertEquals(listOf(link.copy(stateJson = """{"failures":1}""")), store.loadPolarLinks())
            assertFalse("v1.abc" in link.toString())
            store.putPolarWebhook(PolarWebhookRow("w1", "https://x", "sealed-w", 6))
            store.putPolarWebhook(PolarWebhookRow("w2", "https://y", "sealed-w2", 7))
            assertEquals(PolarWebhookRow("w2", "https://y", "sealed-w2", 7), store.polarWebhook())
            assertFalse("sealed-w2" in store.polarWebhook().toString().replace("<sealed>", ""))
            store.deletePolarWebhook()
            assertNull(store.polarWebhook())
            // Removed: the token is queued for withdrawal, in the same transaction
            assertEquals("475", store.deletePolarOf("p1", 9)?.polarUserId)
            assertEquals(emptyList(), store.loadPolarLinks())
            assertEquals(listOf(PolarRevocationRow("475", "p1", "v1.abc", 9)), store.polarRevocations())
            assertNull(store.deletePolarOf("p1", 10))
            store.deletePolarRevocation("475")
            assertEquals(emptyList(), store.polarRevocations())
        }
    }

    /** Back before version 11: no Garmin keys on the server. */
    private fun dropGarmin(store: Store) {
        store.execute("DROP TABLE garmin_keys")
        store.execute("DROP TABLE garmin_phones")
    }

    @Test
    fun version10IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            dropPush(store)
            dropRejections(store)
            dropPolar(store)
            dropGarmin(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 10")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(emptyList(), store.loadGarminKeys())
            store.putGarminKey(GarminKeyRow("p1", "sealed", 60, 5, "{}"))
            assertEquals(listOf(GarminKeyRow("p1", "sealed", 60, 5, "{}")), store.loadGarminKeys())
        }
        assertTrue(Store.migrationCopy(path, 10).isFile)
    }

    @Test
    fun garminKeysAndPhonesAreStoredAndGoWithThePlayer() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertToken(token("hash2"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("hash3", "p2"))
            store.putGarminKey(GarminKeyRow("p1", "sealed", 60, 5, "{}"))
            store.putGarminKey(GarminKeyRow("p1", "sealed2", 30, 6, "{}"))
            store.updateGarminKey("p1", 180, """{"failures":1}""")
            assertEquals(listOf(GarminKeyRow("p1", "sealed2", 180, 6, """{"failures":1}""")), store.loadGarminKeys())
            assertFalse("sealed2" in store.loadGarminKeys().single().toString())
            store.setGarminPhone("p2", "d-hash3", holds = true, atMs = 7)
            store.setGarminPhone("p1", "d-hash", holds = true, atMs = 7)
            store.setGarminPhone("p1", "d-hash2", holds = true, atMs = 7)
            store.setGarminPhone("p1", "d-hash", holds = false, atMs = 8)
            assertEquals(setOf("d-hash2"), store.garminPhones("p1"))
            // A device signed out says nothing any more
            store.deleteToken("hash2")
            assertEquals(emptySet(), store.garminPhones("p1"))
            store.deleteTokens("p2")
            assertEquals(emptySet(), store.garminPhones("p2"))
            store.setGarminPhone("p1", "d-hash", holds = true, atMs = 9)
            store.deleteGarminOf("p1")
            assertEquals(emptyList(), store.loadGarminKeys())
            assertEquals(emptySet(), store.garminPhones("p1"))
        }
    }

    /** Back before version 10: tokens without id, label and last use; no pairing codes. */
    private fun dropDevices(store: Store) {
        store.execute("DROP TABLE pairings")
        store.execute("DROP INDEX tokens_id")
        store.execute("ALTER TABLE tokens DROP COLUMN id")
        store.execute("ALTER TABLE tokens DROP COLUMN label")
        store.execute("ALTER TABLE tokens DROP COLUMN last_seen_at")
    }

    @Test
    fun version9IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertToken(token("hash2"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("hash3", "p2"))
            dropPush(store)
            dropRejections(store)
            dropPolar(store)
            dropGarmin(store)
            dropDevices(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 9")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            val tokens = store.loadTokens()
            assertEquals(
                listOf(token("hash"), token("hash2"), token("hash3", "p2")).withoutIds(),
                tokens.withoutIds(),
            )
            // Every token got an id of its own, the default name and no last use
            assertEquals(3, tokens.map { it.id }.toSet().size)
            assertTrue(tokens.all { it.id.matches(Regex("[0-9a-f]{16}")) }, "$tokens")
            assertTrue(tokens.all { it.label == "Phone" && it.lastSeenAtMs == null })
            assertEquals(emptyList(), store.loadPairings())
            // Ids stay unique
            assertFailsWith<SQLException> { store.insertToken(token("hash4").copy(id = tokens[0].id)) }
            store.insertPairing(Pairing("c", "p1", tokens[0].id, 10))
            assertEquals(listOf(Pairing("c", "p1", tokens[0].id, 10)), store.loadPairings())
        }
        assertTrue(Store.migrationCopy(path, 9).isFile)
    }

    @Test
    fun devicesAndPairingCodesAreStored() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash").copy(label = "Pixel 8", lastSeenAtMs = 5))
            store.insertToken(token("hash2"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("hash3", "p2"))
            store.touchToken("hash2", 7)
            store.insertPairing(Pairing("c1", "p1", "d-hash", 100))
            store.insertPairing(Pairing("c2", "p1", "d-hash2", 100))
            store.insertPairing(Pairing("c3", "p2", "d-hash3", 100))
            // Unused only once; the token comes with it
            store.usePairing("c1", "pid", 50, token("hash4").copy(createdAtMs = 50))
            assertFailsWith<IllegalStateException> { store.usePairing("c1", "pid", 51, token("hash5")) }
            store.insertPairing(Pairing("c4", "p1", "d-hash", 100), drop = listOf("c2"))
        }
        Store.open(path).use { store ->
            assertEquals(
                listOf(
                    token("hash").copy(label = "Pixel 8", lastSeenAtMs = 5),
                    token("hash2").copy(lastSeenAtMs = 7),
                    token("hash3", "p2"),
                    token("hash4").copy(createdAtMs = 50),
                ),
                store.loadTokens(),
            )
            assertEquals(
                setOf(
                    Pairing("c1", "p1", "d-hash", 100, 50, "pid"),
                    Pairing("c3", "p2", "d-hash3", 100),
                    Pairing("c4", "p1", "d-hash", 100),
                ),
                store.loadPairings().toSet(),
            )
            // Signing one device out drops its open codes, not the used ones
            assertTrue(store.deleteToken("hash"))
            assertFalse(store.deleteToken("hash"))
            assertEquals(setOf("c1", "c3"), store.loadPairings().map { it.codeHash }.toSet())
            // Signing a player out drops all their codes
            assertEquals(2, store.deleteTokens("p1"))
            assertEquals(listOf("c3"), store.loadPairings().map { it.codeHash })
        }
    }

    /** Back before version 8: no landmarks. */
    private fun dropLandmarks(store: Store) {
        store.execute("DROP TABLE landmark_votes")
        store.execute("DROP TABLE landmarks")
    }

    @Test
    fun version7IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            dropLandmarks(store)
            dropPush(store)
            dropPolar(store)
            dropGarmin(store)
            dropDevices(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 7")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(emptyList(), store.loadLandmarks())
            store.insertLandmark(LandmarkDto("l1", "Mill", "windmill", 13.4, 52.5, "p1", 10))
            assertEquals(1, store.loadLandmarks().size)
        }
    }

    @Test
    fun version8IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("h2", "p2"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            store.insertRun(run("r2").copy(playerId = "p2"), ClaimInsert(6, "[]", 1, "together"))
            store.insertLinkEvent("void", 2, null, "p2", 7)
            store.insertJoinRequest(JoinRequestRow("q1", "p2", 2, "p1", 1, 8, "open"))
            // Back to version 8: one claim per run (an inline UNIQUE), no closing marker; the counter ran ahead
            store.execute("PRAGMA foreign_keys=OFF")
            store.execute(
                """
                CREATE TABLE claims_v8(seq INTEGER PRIMARY KEY AUTOINCREMENT,
                  player_id TEXT NOT NULL REFERENCES players(id), run_id TEXT NOT NULL UNIQUE REFERENCES runs(id),
                  accepted_at INTEGER NOT NULL, geometry_json TEXT NOT NULL, joint_with INTEGER REFERENCES claims(seq),
                  joint_kind TEXT)
                """.trimIndent(),
            )
            store.execute(
                "INSERT INTO claims_v8 SELECT seq, player_id, run_id, accepted_at, geometry_json, joint_with, " +
                    "joint_kind FROM claims",
            )
            store.execute("DROP TABLE claims")
            store.execute("ALTER TABLE claims_v8 RENAME TO claims")
            store.execute("UPDATE sqlite_sequence SET seq = 10 WHERE name = 'claims'")
            store.execute("PRAGMA foreign_keys=ON")
            dropPush(store)
            dropRejections(store)
            dropPolar(store)
            dropGarmin(store)
            dropDevices(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 8")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(
                listOf(
                    ClaimRow(1, "p1", "r1", 5, "[]", runEndedAtMs = 2),
                    ClaimRow(2, "p2", "r2", 6, "[]", 1, "together", runEndedAtMs = 2),
                ),
                store.loadClaims(),
            )
            assertEquals(listOf(LinkEventDto(1, "void", 2, null, "p2", 7)), store.loadLinkEvents())
            assertEquals(listOf(JoinRequestRow("q1", "p2", 2, "p1", 1, 8, "open")), store.loadJoinRequests())
            assertEquals("0", store.scalar("SELECT count(*) FROM pragma_foreign_key_check"))
            assertEquals("0", store.scalar("SELECT count(*) FROM sqlite_master WHERE name = 'claims_new'"))
            // References are live and point at the new table
            assertFailsWith<SQLException> { store.insertLinkEvent("void", 99, null, "p1", 9) }
            // The counter carried over: no seq is given twice
            assertEquals(11L, store.insertRun(run("r3"), ClaimInsert(9, "[]")))
            assertEquals(12L, store.insertClosingClaim("r1", "p1", 10, "[]"))
            // One closing claim and one own claim per run
            assertFailsWith<SQLException> { store.insertClosingClaim("r1", "p1", 11, "[]") }
            assertFailsWith<SQLException> {
                store.execute(
                    "INSERT INTO claims(player_id, run_id, accepted_at, geometry_json) VALUES ('p1', 'r1', 11, '[]')",
                )
            }
            assertEquals(
                ClaimRow(12, "p1", "r1", 10, "[]", closing = true, runEndedAtMs = 2),
                store.loadClaims().last(),
            )
            assertEquals(listOf("r1" to listOf(1L, 12L), "r3" to listOf(11L)), store.liveRunsOf("p1"))
            assertEquals(listOf(2L, 3L), store.deleteRun("r1", listOf(1, 12), "p1", 12))
            assertEquals(listOf("r3" to listOf(11L)), store.liveRunsOf("p1"))
        }
        assertTrue(Store.migrationCopy(path, 8).isFile)
    }

    @Test
    fun landmarksKeepTheirLatestVoteAndApproval() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("hash2", "p2"))
            store.insertPlayer(PlayerRow("p3", "Cat", 2, 3), token("hash3", "p3"))
            store.insertLandmark(LandmarkDto("l1", "Mill", "windmill", 13.4, 52.5, "p1", 10))
            store.putLandmarkVote("l1", LandmarkVoteDto("p2", false, 11), null)
            store.putLandmarkVote("l1", LandmarkVoteDto("p3", true, 12), null)
            store.putLandmarkVote("l1", LandmarkVoteDto("p2", true, 13), 13)
            // Approved once only
            assertFailsWith<IllegalStateException> {
                store.putLandmarkVote("l1", LandmarkVoteDto("p3", false, 14), 14)
            }
        }
        Store.open(path).use { store ->
            assertEquals(
                listOf(
                    LandmarkDto(
                        "l1",
                        "Mill",
                        "windmill",
                        13.4,
                        52.5,
                        "p1",
                        10,
                        listOf(LandmarkVoteDto("p2", true, 13), LandmarkVoteDto("p3", true, 12)),
                        approvedAtMs = 13,
                    ),
                ),
                store.loadLandmarks(),
            )
        }
    }

    @Test
    fun aRejectionIsStoredOnceAndOnlyOnAnUndecidedProposal() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertPlayer(PlayerRow("p2", "Bob", 1, 2), token("hash2", "p2"))
            store.insertPlayer(PlayerRow("p3", "Cat", 2, 3), token("hash3", "p3"))
            store.insertLandmark(LandmarkDto("l1", "Mill", "windmill", 13.4, 52.5, "p1", 10))
            store.putLandmarkVote("l1", LandmarkVoteDto("p2", false, 11), null)
            store.putLandmarkVote("l1", LandmarkVoteDto("p3", false, 12), null, rejectedAtMs = 12)
            // Decided: neither a second rejection nor an approval
            assertFailsWith<IllegalStateException> {
                store.putLandmarkVote("l1", LandmarkVoteDto("p3", false, 13), null, rejectedAtMs = 13)
            }
            assertFailsWith<IllegalStateException> {
                store.putLandmarkVote("l1", LandmarkVoteDto("p2", true, 14), 14)
            }
        }
        Store.open(path).use { store ->
            val l = store.loadLandmarks().single()
            assertEquals(12L, l.rejectedAtMs)
            assertNull(l.approvedAtMs)
            assertEquals(listOf(false, false), l.votes.map { it.yes })
            // A removed player's rejected proposals and votes on them stay
            store.transaction { assertEquals(0, store.removePendingLandmarksOf("p1", 0)) }
            store.transaction { store.removePendingLandmarksOf("p2", 0) }
            val votes = store.loadLandmarks().single().votes
            assertEquals(2, votes.size)
        }
    }

    @Test
    fun version5IsMigrated() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            store.insertRun(run("r2"), null)
            // Back to version 5: runs cannot be deleted yet
            store.execute("ALTER TABLE runs DROP COLUMN deleted_at")
            store.execute("DROP TABLE handovers")
            dropLandmarks(store)
            dropPush(store)
            dropPolar(store)
            dropGarmin(store)
            dropDevices(store)
            dropFeedbackAdmins(store)
            dropFollows(store)
            dropLandmarkPhotos(store)
            store.execute("PRAGMA user_version = 5")
        }
        Store.open(path).use { store ->
            assertEquals("${Store.SCHEMA_VERSION}", store.scalar("PRAGMA user_version"))
            assertEquals(RunRef("p1", 1, 3, null), store.findRunRef("r1"))
            assertEquals(listOf(1L), store.deleteRun("r1", listOf(1), "p1", 20))
            assertEquals(emptyList(), store.deleteRun("r2", emptyList(), "p1", 21))
        }
        Store.open(path).use { store ->
            assertEquals(RunRef("p1", 1, 3, 20), store.findRunRef("r1"))
            assertEquals(RunRef("p1", 1, 3, 21), store.findRunRef("r2"))
            assertEquals(listOf(LinkEventDto(1, "retract", 1, null, "p1", 20)), store.loadLinkEvents())
            // The claim row stays: the log is append-only
            assertEquals(1, store.loadClaims().size)
        }
    }

    @Test
    fun deletingARunIsOneTransaction() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            store.insertRun(run("r1"), ClaimInsert(5, "[]"))
            store.insertJoinRequest(JoinRequestRow("q1", "p1", 1, "p1", 1, 10, "open"))
            // A second delete finds no undeleted run and writes nothing
            store.deleteRun("r1", listOf(1), "p1", 20, listOf("q1"))
            assertFailsWith<IllegalStateException> { store.deleteRun("r1", listOf(1), "p1", 21) }
            assertEquals(1, store.loadLinkEvents().size)
            assertEquals("expired", store.loadJoinRequests().single().status)
            // An unknown request rolls the whole delete back
            store.insertRun(run("r2"), ClaimInsert(6, "[]"))
            assertFailsWith<IllegalStateException> { store.deleteRun("r2", listOf(2), "p1", 22, listOf("nope")) }
            assertNull(store.findRunRef("r2")?.deletedAtMs)
            assertEquals(1, store.loadLinkEvents().size)
        }
    }
}

/** The schema of version 1, as M4 shipped it. */
private val V1_SCHEMA =
    listOf(
        """
        CREATE TABLE players(id TEXT PRIMARY KEY, name TEXT NOT NULL, name_key TEXT NOT NULL UNIQUE,
          color INTEGER NOT NULL UNIQUE, created_at INTEGER NOT NULL, registration_hash TEXT UNIQUE)
        """.trimIndent(),
        """
        CREATE TABLE tokens(token_hash TEXT PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id),
          created_at INTEGER NOT NULL)
        """.trimIndent(),
        """
        CREATE TABLE runs(id TEXT PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id),
          started_at INTEGER NOT NULL, ended_at INTEGER NOT NULL, uploaded_at INTEGER NOT NULL,
          imported INTEGER NOT NULL, loops INTEGER NOT NULL, track_json TEXT NOT NULL)
        """.trimIndent(),
        """
        CREATE TABLE claims(seq INTEGER PRIMARY KEY AUTOINCREMENT, player_id TEXT NOT NULL REFERENCES players(id),
          run_id TEXT NOT NULL UNIQUE REFERENCES runs(id), accepted_at INTEGER NOT NULL,
          geometry_json TEXT NOT NULL)
        """.trimIndent(),
    )
