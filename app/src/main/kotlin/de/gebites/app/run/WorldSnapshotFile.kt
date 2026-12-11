package de.gebites.app.run

import de.gebites.app.logWarn
import de.gebites.core.territory.ReplayInputs
import de.gebites.core.territory.World
import de.gebites.core.territory.WorldSnapshot
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

private const val TAG = "WorldSnapshot"

/**
 * The replayed world of the claim log in [file], so a start need not replay the whole log (see [WorldSnapshot]).
 * [build] is the app's own part of what a snapshot is bound to (core binds it to its replay version, see
 * [WorldSnapshot.REPLAY]): a snapshot made under another one is not taken.
 *
 * The file only saves time. So nothing here throws: a snapshot that cannot be read, saved or deleted is logged, and
 * the log is replayed in full as it would be without one. A file that is not the snapshot of what is asked for is
 * deleted, whatever is wrong with it. Open, so a test can watch what the claim log does with it.
 */
open class WorldSnapshotFile(
    private val file: File,
    private val build: String,
) {
    private val tmp = File(file.parentFile, "${file.name}.tmp")

    /** The world of the first claims of [inputs] and the claims after it (see [WorldSnapshot.Hit]); null without. */
    open fun restore(inputs: ReplayInputs): WorldSnapshot.Hit? {
        if (!file.isFile) return null
        val restored =
            try {
                WorldSnapshot.restore(file.readBytes(), inputs, build)
            } catch (e: IOException) {
                logWarn(TAG, "The world snapshot cannot be read", e)
                null
            } catch (e: RuntimeException) {
                logWarn(TAG, "The world snapshot cannot be read", e)
                null
            }
        if (restored is WorldSnapshot.Hit) return restored
        if (restored is WorldSnapshot.Miss) logWarn(TAG, "The world snapshot is not taken: ${restored.reason}")
        delete()
        return null
    }

    /**
     * Saves [world], the replay of [inputs]: to a temporary file that then takes the place of [file], so a save cut
     * short leaves the last snapshot. False when it could not be saved.
     */
    open fun save(
        world: World,
        inputs: ReplayInputs,
    ): Boolean =
        try {
            val bytes = WorldSnapshot.encode(world, inputs, build)
            file.parentFile?.mkdirs()
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) throw IOException("cannot rename $tmp")
            true
        } catch (e: IOException) {
            failed(e)
        } catch (e: RuntimeException) {
            // A world core refuses to write
            failed(e)
        }

    private fun failed(e: Exception): Boolean {
        logWarn(TAG, "The world snapshot cannot be saved", e)
        discard(tmp)
        return false
    }

    /** Deletes the snapshot, and what a save cut short left. */
    open fun delete() {
        discard(tmp)
        discard(file)
    }

    private fun discard(target: File) {
        try {
            if (!target.delete() && target.exists()) logWarn(TAG, "Cannot delete $target")
        } catch (e: SecurityException) {
            logWarn(TAG, "Cannot delete $target", e)
        }
    }
}
