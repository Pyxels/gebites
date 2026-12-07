package de.gebites.server

import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption

/**
 * An exclusive lock on `<db>.lock` beside the database, held by the server for its lifetime and by an admin command
 * while it runs: the server reads the database only at start, so a change made beside a running server would be lost
 * or overwritten. Released by the operating system when the process ends.
 */
class DbLock private constructor(
    private val channel: FileChannel,
    private val lock: FileLock,
) : AutoCloseable {
    override fun close() {
        lock.release()
        channel.close()
    }

    companion object {
        /** The lock for database [db], or null while another process holds it. */
        fun tryAcquire(db: String): DbLock? {
            val file = File("$db.lock").toPath()
            val channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val lock =
                try {
                    channel.tryLock()
                } catch (e: java.nio.channels.OverlappingFileLockException) {
                    // Held by this process already
                    channel.close()
                    throw IllegalStateException("$file is locked by this process", e)
                }
            if (lock == null) {
                channel.close()
                return null
            }
            return DbLock(channel, lock)
        }
    }
}
