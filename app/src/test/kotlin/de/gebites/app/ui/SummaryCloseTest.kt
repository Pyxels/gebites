package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.openSquare
import de.gebites.app.run.rectClaim
import de.gebites.app.run.squareWithSmallLoop
import de.gebites.app.sync.SyncData
import de.gebites.app.world.ServerWorld
import de.gebites.core.RecordedRun
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Closing by hand on the run summary (rule 21): offered once synced, the closing flag, and a closed run. */
class SummaryCloseTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val now = 10L * 24 * 60 * 60_000
    private val me = Identity("https://example.org", "p1", "t", "Me", 0)

    private object NoHooks : RunSessionHooks {
        override fun closeHistory() = Unit

        override fun closeLand() = Unit

        override fun closeJoinCandidates() = Unit

        override fun cancelClose() = Unit

        override fun requestSync() = Unit
    }

    @Test
    fun closeIsOfferedOnceSyncedAndAClosedRunCountsItsClosingClaim() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val claims = MutableStateFlow(ServerWorld.UNKNOWN)
            val syncData = MutableStateFlow(SyncData())
            val owners = MutableStateFlow(Owners(emptyList(), PlayerDto("p1", "Me", 0)))
            val closing = MutableStateFlow<Set<String>>(emptySet())
            val store = RunStore(tmp.root)
            val session =
                RunSessionController(
                    scope,
                    RunRecorder(tmp.root, store, { now }),
                    claims,
                    syncData,
                    owners,
                    MutableStateFlow(me),
                    { now },
                    RunClaimCache(),
                    MessageController(scope),
                    NoHooks,
                    closing,
                )
            val run =
                RecordedRun(
                    "open",
                    now - 3_600_000,
                    now - 60_000,
                    700.0,
                    openSquare(),
                    imported = true,
                    pausedMs = 600_000,
                )
            session.showImported(run, SummaryKind.Imported)

            suspend fun summary(check: (RunSummary) -> Boolean): RunSummary =
                withTimeout(10_000) { session.summary.first { it != null && check(it) }!! }
            // Pending: nothing to close yet (the server decides the window)
            val pending = summary { it.status == SummaryStatus.Pending }
            assertNull(pending.close)
            assertEquals(0, pending.loops)
            // The time moving, and the pause that makes it shorter than the run took
            assertEquals(3_540_000L - 600_000, pending.durationMs)
            assertEquals(600_000L, pending.pausedMs)
            // Synced, with a server that can close
            val result = UploadResult("open", 0, acceptedAtMs = now - 30_000)
            syncData.value = SyncData(results = mapOf("open" to result), serverVersion = VersionDto("0.7.0", "0.1.0"))
            val offered = summary { it.close != null }
            assertEquals(SummaryStatus.Synced, offered.status)
            assertEquals(91.0, offered.close!!.lineM, 1.0)
            assertEquals(40_000.0, offered.close!!.addedM2, 1_000.0)
            assertTrue(offered.closeLine.isEmpty())
            // While it closes
            closing.value = setOf("open")
            assertTrue(summary { it.closing }.closing)
            closing.value = emptySet()
            // Closed: the server's answer counts before the sync brings the closing claim; its loops are counted here,
            // as an older server counts small ones too
            val claim = rectClaim(1, 0.0, 0.0, 200.0, 200.0, runId = "open", acceptedAtMs = now, closing = true)
            val answer = CloseRunResult("open", claim, 3, 91.0, 40_000.0, 40_000.0, acceptedAtMs = now)
            syncData.value = syncData.value.copy(closes = mapOf("open" to answer))
            val closed = summary { it.closed != null }
            assertEquals(ClosedByHandUi(91.0, 40_000.0), closed.closed)
            assertNull(closed.close)
            assertEquals(1, closed.loops)
            assertEquals(40_000.0, closed.facts.claimM2)
            assertEquals(2, closed.closeLine.size)
            // A server from before small loops stopped counting: its number does not replace the summary's own
            val small = squareWithSmallLoop()
            session.showImported(
                RecordedRun("small", now - 3_600_000, now - 60_000, 1_000.0, small, imported = true),
                SummaryKind.Imported,
            )
            assertEquals(1, summary { it.runId == "small" }.loops)
            syncData.value = SyncData(results = mapOf("small" to UploadResult("small", 2, acceptedAtMs = now)))
            assertEquals(1, summary { it.runId == "small" && it.status == SummaryStatus.Synced }.loops)
            scope.cancel()
        }
}
