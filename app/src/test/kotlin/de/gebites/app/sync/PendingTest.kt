package de.gebites.app.sync

import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.UploadResult
import kotlin.test.Test
import kotlin.test.assertEquals

class PendingTest {
    @Test
    fun pendingIsRunsMinusResultsMinusRejected() {
        val runs = listOf("a", "b", "c", "d").map { runOf(it, squareLoop()) }
        val data = SyncData(results = mapOf("a" to UploadResult("a", 1)), rejected = mapOf("c" to "bad_run"))
        assertEquals(listOf("b", "d"), data.pending(runs).map { it.id })
        assertEquals(runs, SyncData().pending(runs))
    }
}
