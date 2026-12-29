package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.STALE_RUN_MS
import de.gebites.app.run.runOf
import de.gebites.app.run.thinLoop
import de.gebites.app.sync.SyncData
import de.gebites.app.world.ServerWorld
import de.gebites.core.TrackPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The "Run interrupted" question of the run session: when it shows, and what Continue and Finish run do. */
class RunSessionControllerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_000L

    // About 11 m and 1 s apart: what the track filter keeps
    private val a = TrackPoint(50.0, 8.0, 2_000, 5f)
    private val b = TrackPoint(50.0001, 8.0, 3_000)

    /** Past the limit, but under the hour after which a Stop ends a resumed run at its last fix anyway. */
    private val staleMs = 40 * 60_000L

    private class Hooks : RunSessionHooks {
        var syncs = 0

        override fun closeHistory() = Unit

        override fun closeLand() = Unit

        override fun closeJoinCandidates() = Unit

        override fun cancelClose() = Unit

        override fun requestSync() {
            syncs++
        }
    }

    private class Session(
        val session: RunSessionController,
        val recorder: RunRecorder,
        val store: RunStore,
        val messages: MessageController,
        val hooks: Hooks,
    )

    /**
     * A session whose recorder restored the run of [fixes] that an earlier process left in its log ([paused]: paused
     * after them), as after the process died during a run: recording, and no location service.
     */
    private fun restored(
        fixes: List<TrackPoint> = listOf(a, b),
        paused: Boolean = false,
        block: suspend Session.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val died = RunRecorder(tmp.root, RunStore(tmp.root), { now })
        died.start()
        fixes.forEach { died.onFix(it, it.tMs * 1_000_000) }
        if (paused) died.pause()
        val store = RunStore(tmp.root)
        val recorder = RunRecorder(tmp.root, store, { now })
        recorder.restore()
        assertIs<RecordingState.Recording>(recorder.state.value)
        val messages = MessageController(scope)
        val hooks = Hooks()
        val session =
            RunSessionController(
                scope,
                recorder,
                MutableStateFlow(ServerWorld.UNKNOWN),
                MutableStateFlow(SyncData()),
                MutableStateFlow(Owners(emptyList(), null)),
                MutableStateFlow<Identity?>(null),
                { now },
                RunClaimCache(),
                messages,
                hooks,
            )
        Session(session, recorder, store, messages, hooks).block()
        scope.cancel()
    }

    @Test
    fun aStaleRestoredRunAsksInsteadOfRecordingOn() =
        restored {
            // Opened the next morning: the service must not start, the question shows
            now = b.tMs + 14 * 60 * 60_000L
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertEquals(InterruptedRunUi(stoppedAtMs = b.tMs), session.interrupted.value)
            // Left undecided and opened again: still asked
            now += 60_000
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertEquals(InterruptedRunUi(stoppedAtMs = b.tMs), session.interrupted.value)
            // Nothing was recorded or stopped meanwhile
            assertEquals(listOf(a, b), assertIs<RecordingState.Recording>(recorder.state.value).points)
        }

    @Test
    fun aRunAtTheLimitRecordsOnUnasked() =
        restored {
            now = b.tMs + STALE_RUN_MS
            assertTrue(session.askOrRecordOn(serviceRunning = false))
            assertNull(session.interrupted.value)
        }

    @Test
    fun aRunJustPastTheLimitIsAskedAbout() =
        restored {
            now = b.tMs + STALE_RUN_MS + 1
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertEquals(InterruptedRunUi(b.tMs), session.interrupted.value)
        }

    @Test
    fun aRunWhoseServiceRunsIsNotAskedAbout() =
        restored {
            // No fix for long, but the service runs (GPS lost indoors): it is touched as before
            now = b.tMs + 14 * 60 * 60_000L
            assertTrue(session.askOrRecordOn(serviceRunning = true))
            assertNull(session.interrupted.value)
            // A question left open goes once the service runs
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertTrue(session.askOrRecordOn(serviceRunning = true))
            assertNull(session.interrupted.value)
        }

    @Test
    fun aRunRestoredPausedIsNotAskedAbout() =
        restored(paused = true) {
            // Paused when the process died: restored paused, it takes no fixes, so the service starts as before
            now = b.tMs + 14 * 60 * 60_000L
            assertTrue(assertIs<RecordingState.Recording>(recorder.state.value).paused)
            assertTrue(session.askOrRecordOn(serviceRunning = false))
            assertNull(session.interrupted.value)
            // Stopped on the Run screen: no run, so no service and no question
            session.stopRun()
            withTimeout(10_000) { session.summary.first { it != null } }
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertNull(session.interrupted.value)
        }

    @Test
    fun aRunWithoutAFixIsStaleByItsStart() =
        restored(fixes = emptyList()) {
            // Started at 1 s
            now = 1_000 + STALE_RUN_MS + 1
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertEquals(InterruptedRunUi(1_000), session.interrupted.value)
        }

    @Test
    fun continueClosesTheQuestionAndStartsTheService() =
        restored {
            now = b.tMs + 14 * 60 * 60_000L
            var started = 0
            // Not asked: nothing to continue
            session.continueInterrupted { started++ }
            assertEquals(0, started)
            session.askOrRecordOn(serviceRunning = false)
            session.continueInterrupted { started++ }
            assertEquals(1, started)
            assertNull(session.interrupted.value)
            // A second tap does nothing; the run still records, as it was
            session.continueInterrupted { started++ }
            assertEquals(1, started)
            assertEquals(listOf(a, b), assertIs<RecordingState.Recording>(recorder.state.value).points)
        }

    @Test
    fun aRunContinuedIsNotAskedAboutWhileItsServiceComesUp() =
        restored {
            now = b.tMs + 14 * 60 * 60_000L
            session.askOrRecordOn(serviceRunning = false)
            session.continueInterrupted {}
            // On screen again before the service says it runs: no question for a run that is starting to record
            now += 500
            assertTrue(session.askOrRecordOn(serviceRunning = false))
            assertNull(session.interrupted.value)
            // The service never came up: past the limit after Continue the question is back
            now = b.tMs + 14 * 60 * 60_000L + STALE_RUN_MS
            assertTrue(session.askOrRecordOn(serviceRunning = false))
            now += 1
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertEquals(InterruptedRunUi(b.tMs), session.interrupted.value)
        }

    @Test
    fun aRunRestartedUnaskedIsNotAskedAboutWhileItsServiceComesUp() =
        restored {
            // Fresh at the limit: the service starts unasked
            val restartedAt = b.tMs + STALE_RUN_MS
            now = restartedAt
            assertTrue(session.askOrRecordOn(serviceRunning = false))
            // On screen again a moment later, past the limit by the last fix, the service not up yet: not asked
            now += 500
            assertTrue(session.askOrRecordOn(serviceRunning = false))
            assertNull(session.interrupted.value)
            // The service never came up. Only the first start counts, so the starts since do not put the question off
            now = restartedAt + STALE_RUN_MS
            assertTrue(session.askOrRecordOn(serviceRunning = false))
            now += 1
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertEquals(InterruptedRunUi(b.tMs), session.interrupted.value)
        }

    @Test
    fun finishSavesTheRunAsItWasAtItsLastFix() =
        restored {
            // A Stop on the Run screen would end the run now
            now = b.tMs + staleMs
            var finished = 0
            // Not asked: nothing to finish
            session.finishInterrupted { finished++ }
            session.askOrRecordOn(serviceRunning = false)
            session.finishInterrupted { finished++ }
            assertNull(session.interrupted.value)
            val summary = withTimeout(10_000) { session.summary.first { it != null } }
            assertEquals(1, finished)
            assertEquals(RecordingState.Idle, recorder.state.value)
            val run = store.loadAll().single()
            assertEquals(summary?.runId, run.id)
            assertEquals(b.tMs, run.endedAtMs)
            assertEquals(listOf(a, b), run.points)
            // Saved as by Stop: it uploads
            assertEquals(1, hooks.syncs)
            assertNull(session.interrupted.value)
            assertFalse(session.askOrRecordOn(serviceRunning = false))
        }

    @Test
    fun finishingARunTooShortDropsItAndClosesTheQuestion() =
        restored(fixes = listOf(a)) {
            now = a.tMs + staleMs
            var finished = 0
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            session.finishInterrupted { finished++ }
            withTimeout(10_000) { messages.message.first { it == UiMessage.TooShort } }
            assertEquals(1, finished)
            assertEquals(RecordingState.Idle, recorder.state.value)
            assertNull(session.interrupted.value)
            assertTrue(store.loadAll().isEmpty())
        }

    @Test
    fun aFinishThatCannotSaveAsksAgain() =
        restored {
            now = b.tMs + staleMs
            var finished = 0
            session.askOrRecordOn(serviceRunning = false)
            val question = session.interrupted.value
            // A file where the runs directory should be
            File(tmp.root, "runs").writeText("")
            session.finishInterrupted { finished++ }
            withTimeout(10_000) { messages.message.first { it == UiMessage.SaveFailed } }
            // Still there, still not recording, and still to be decided
            assertEquals(0, finished)
            assertIs<RecordingState.Recording>(recorder.state.value)
            assertEquals(question, session.interrupted.value)
        }

    @Test
    fun aRunBeingSavedIsNeitherAskedAboutNorRecordedOn() =
        restored {
            now = b.tMs + staleMs
            // Stop is tapped; on screen again before the save has run
            session.stopRun()
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertNull(session.interrupted.value)
            assertFalse(session.askOrRecordOn(serviceRunning = true))
            withTimeout(10_000) { session.summary.first { it != null } }
            assertNull(session.interrupted.value)
        }

    @Test
    fun aRunBeingFinishedIsNotAskedAboutAgain() =
        restored {
            now = b.tMs + staleMs
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            session.finishInterrupted {}
            // On screen again before the save has run: the answer stands
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertNull(session.interrupted.value)
            withTimeout(10_000) { session.summary.first { it != null } }
            assertEquals(b.tMs, store.loadAll().single().endedAtMs)
        }

    @Test
    fun aRunWithOnlyAThinLoopSaysItClosedNone() =
        restored(fixes = thinLoop()) {
            // Stopped: from the live detection, which found it
            assertEquals(1, assertIs<RecordingState.Recording>(recorder.state.value).loopCount)
            now = thinLoop().last().tMs
            session.stopRun()
            val stopped = assertNotNull(withTimeout(10_000) { session.summary.first { it != null } })
            assertEquals(0, stopped.loops)
            assertFalse(stopped.loopsUnknown)
            // Imported: found again
            session.showImported(runOf("import", thinLoop()), SummaryKind.Imported)
            val imported =
                assertNotNull(withTimeout(10_000) { session.summary.first { it != null && it.runId == "import" } })
            assertEquals(0, imported.loops)
            assertFalse(imported.loopsUnknown)
        }

    @Test
    fun theQuestionGoesWithTheRun() =
        restored {
            now = b.tMs + staleMs
            assertFalse(session.askOrRecordOn(serviceRunning = false))
            assertEquals(InterruptedRunUi(b.tMs), session.interrupted.value)
            // The run ends by another way than the question's answers
            recorder.stop()
            withTimeout(10_000) { session.interrupted.first { it == null } }
            assertEquals(RecordingState.Idle, recorder.state.value)
        }
}
