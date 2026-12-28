package de.gebites.server

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MainTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun exitCodesThatStopRestartsAreNotTheJvms() {
        // 1: an uncaught exception; 3: -XX:+ExitOnOutOfMemoryError. Both must restart
        val codes = listOf(EXIT_CONFIG, EXIT_UNREADABLE, EXIT_LOCKED, EXIT_DIVERGED, Admin.EXIT_USAGE)
        assertTrue(codes.none { it == 0 || it == 1 || it == 3 }, "$codes")
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun theDatabaseLockIsHeldUntilClosed() {
        val db = tmp.root.resolve("g.db").path
        val lock = assertNotNull(DbLock.tryAcquire(db))
        assertTrue(tmp.root.resolve("g.db.lock").isFile)
        // The same process asking again is a bug, not a wait
        assertFailsWith<IllegalStateException> { DbLock.tryAcquire(db) }
        lock.close()
        assertNotNull(DbLock.tryAcquire(db)).close()
    }

    @Test
    fun anotherProcessCannotTakeTheLock() {
        val db = tmp.root.resolve("g.db").path
        DbLock.tryAcquire(db)!!.use {
            val java =
                ProcessHandle
                    .current()
                    .info()
                    .command()
                    .get()
            val process =
                ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), LockProbe::class.java.name, db)
                    .redirectErrorStream(true)
                    // With these set the JVM prints "Picked up ..." before the answer
                    .apply { environment().keys.removeAll(setOf("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")) }
                    .start()
            val out =
                process.inputStream
                    .bufferedReader()
                    .readText()
                    .trim()
            assertEquals(0, process.waitFor(), out)
            assertEquals("held", out)
        }
    }
}

/** Run in another JVM by [MainTest]: prints whether the lock on the database in args[0] is held elsewhere. */
object LockProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val lock = DbLock.tryAcquire(args[0])
        println(if (lock == null) "held" else "free")
        lock?.close()
    }
}
