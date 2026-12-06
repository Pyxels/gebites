package de.gebites.server

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class StoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val path get() = tmp.root.resolve("g.db").path

    private val player = PlayerRow("p1", "Ann", 0, 1)

    private fun token(
        hash: String,
        playerId: String = "p1",
    ) = TokenRow(hash, playerId, 1)

    private fun run(id: String) = RunRow(id, "p1", 1, 2, 3, false, 1, "[]")

    @Test
    fun walAndSchemaVersion() {
        Store.open(path).use { store ->
            assertEquals("wal", store.scalar("PRAGMA journal_mode"))
            assertEquals("1", store.scalar("PRAGMA user_version"))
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
            assertEquals(RunRef("p1", 1), store.findRunRef("r1"))
            assertNull(store.findRunRef("nope"))
            assertEquals(listOf(ClaimRow(1, "p1", "r1", 5, "[]")), store.loadClaims())
            assertEquals(2L, store.insertRun(run("r3"), ClaimInsert(6, "[]")))
        }
    }

    @Test
    fun newerDatabaseIsRefused() {
        Store.open(path).use { it.execute("PRAGMA user_version = 2") }
        assertFailsWith<IllegalStateException> { Store.open(path) }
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
    fun uniqueNameKeyAndColour() {
        Store.open(path).use { store ->
            store.insertPlayer(player, token("hash"))
            assertFailsWith<SQLException> { store.insertPlayer(PlayerRow("p2", "ann", 1, 2), token("h2", "p2")) }
            assertFailsWith<SQLException> { store.insertPlayer(PlayerRow("p3", "Bob", 0, 3), token("h3", "p3")) }
            assertEquals(1, store.loadPlayers().size)
        }
    }
}
