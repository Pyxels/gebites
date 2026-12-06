package de.gebites.app

import de.gebites.app.run.ClaimLog
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import java.io.File

/** The app's long-lived objects, wired by hand. */
class AppGraph(
    filesDir: File,
) {
    val runStore = RunStore(filesDir)
    val claimLog = ClaimLog(filesDir)
    val recorder = RunRecorder(filesDir, runStore, claimLog)

    /** Wall clock for the live score. */
    val clock: () -> Long = System::currentTimeMillis
}
