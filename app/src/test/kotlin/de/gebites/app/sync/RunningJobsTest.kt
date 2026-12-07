package de.gebites.app.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RunningJobsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun stoppingOneJobLeavesTheOther() {
        val jobs = RunningJobs()
        val gate = CompletableDeferred<Unit>()
        val sync = scope.launch(start = CoroutineStart.LAZY) { gate.await() }
        val watch = scope.launch(start = CoroutineStart.LAZY) { gate.await() }
        jobs.start(SyncJob.ID, sync)
        jobs.start(RunWatchJob.ID, watch)
        assertEquals(setOf(SyncJob.ID, RunWatchJob.ID), jobs.ids())
        jobs.stop(RunWatchJob.ID)
        assertTrue(watch.isCancelled)
        assertTrue(sync.isActive)
        assertEquals(setOf(SyncJob.ID), jobs.ids())
        // Finishing removes it
        gate.complete(Unit)
        assertTrue(sync.isCompleted)
        assertEquals(emptySet(), jobs.ids())
    }

    @Test
    fun aJobThatEndsAtOnceIsNotKept() {
        val jobs = RunningJobs()
        jobs.start(SyncJob.ID, scope.launch(start = CoroutineStart.LAZY) { })
        assertEquals(emptySet(), jobs.ids())
        // Stopping an id that runs nothing is fine
        jobs.stop(SyncJob.ID)
    }
}
