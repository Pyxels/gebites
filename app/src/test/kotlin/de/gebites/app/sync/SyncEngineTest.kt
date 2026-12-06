package de.gebites.app.sync

import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.account.Prefill
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.RunStore
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunUpload
import de.gebites.core.api.UploadResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeIdentity(
    start: Identity?,
) : IdentityStore {
    private val flow = MutableStateFlow(start)
    override val identity: StateFlow<Identity?> = flow
    var prefill = Prefill(null, null, null)

    override fun save(identity: Identity) {
        flow.value = identity
    }

    override fun clear(keepPrefill: Boolean) {
        flow.value?.let { prefill = Prefill(it.serverUrl, it.name, it.colorIndex) }
        flow.value = null
    }

    override fun prefill(): Prefill = prefill
}

private class FakeApi : GebitesApi {
    val uploaded = ArrayList<String>()
    val uploads = ArrayList<RunUpload>()
    var claims: List<ClaimDto> = emptyList()
    val claimCalls = ArrayList<Long>()
    var players = listOf(PlayerDto("p1", "Ann", 0))
    var failUpload: (String) -> ApiError? = { null }
    var failPlayers: ApiError? = null
    var lastRegister: RegisterRequest? = null
    var register: (
        RegisterRequest,
    ) -> RegisterResponse = { RegisterResponse(PlayerDto("p1", it.name, it.colorIndex), "tok") }

    override fun players(): List<PlayerDto> {
        failPlayers?.let { throw it }
        return players
    }

    override fun register(r: RegisterRequest): RegisterResponse {
        lastRegister = r
        return register.invoke(r)
    }

    override fun uploadRun(u: RunUpload): UploadResult {
        failUpload(u.id)?.let { throw it }
        uploaded += u.id
        uploads += u
        return UploadResult(u.id, 1, claimM2 = 40_000.0, gainedM2 = 40_000.0)
    }

    override fun claims(
        after: Long,
        limit: Int,
    ): List<ClaimDto> {
        claimCalls += after
        return claims.filter { it.seq > after }.take(limit)
    }
}

class SyncEngineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 10_000L
    private val api = FakeApi()
    private val me = Identity("http://server", "p1", "tok", "Ann", 0)
    private val identity = FakeIdentity(me)
    private val runStore by lazy { RunStore(tmp.root) }
    private val claimLog by lazy { ClaimLog(tmp.root) { now } }
    private val syncStore by lazy { SyncStore(tmp.root) { now } }
    private var apiArgs: Pair<String, String?>? = null

    private val engine by lazy {
        SyncEngine(
            identity,
            { url, token ->
                apiArgs = url to token
                api
            },
            runStore,
            claimLog,
            syncStore,
            { now },
            CoroutineScope(Dispatchers.Unconfined),
        )
    }

    private fun saveRun(
        id: String,
        endedAtMs: Long,
    ) = RecordedRun(id, endedAtMs - 1_000, endedAtMs, 600.0, squareLoop()).also(runStore::save)

    @Test
    fun uploadsPendingInEndOrderAndPersists() {
        saveRun("c", 3_000)
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        engine.syncOnce()
        assertEquals(listOf("a", "b", "c"), api.uploaded)
        assertEquals("http://server" to "tok", apiArgs)
        assertEquals(
            setOf("a", "b", "c"),
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.results.keys,
        )
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertEquals(now, engine.lastOkMs.value)
        assertEquals(api.players, syncStore.state.value.players)
        // Nothing left to upload
        engine.syncOnce()
        assertEquals(3, api.uploaded.size)
    }

    @Test
    fun claimsArePaged() {
        val coords = claimOf(1).coordinates
        api.claims = (1L..503L).map { ClaimDto(it, "p1", "r$it", it, coords) }
        engine.syncOnce()
        assertEquals(listOf(0L, 500L), api.claimCalls)
        assertEquals(503, claimLog.lastSeq)
        api.claims += ClaimDto(504, "p2", "r504", 504, claimOf(1, squareLoop(50.2)).coordinates)
        engine.syncOnce()
        assertEquals(listOf(0L, 500L, 503L), api.claimCalls)
        assertEquals(504, claimLog.lastSeq)
        assertTrue(
            claimLog.state.value.territory
                .areaM2("p2") > 0,
        )
    }

    @Test
    fun networkErrorKeepsTheRestPending() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        saveRun("c", 3_000)
        api.failUpload = { if (it == "b") ApiError.Network(IOException("down")) else null }
        engine.syncOnce()
        assertEquals(listOf("a"), api.uploaded)
        assertEquals(SyncStatus.Offline(10_000), engine.status.value)
        assertEquals(
            listOf("b", "c"),
            syncStore.state.value
                .pending(runStore.runs.value)
                .map { it.id },
        )
        assertTrue("a" in syncStore.state.value.results)
        // Still offline later: the time it went offline stays
        now = 20_000
        api.failUpload = { ApiError.Http(503, "http_503") }
        engine.syncOnce()
        assertEquals(SyncStatus.Offline(10_000), engine.status.value)
        api.failUpload = { null }
        engine.syncOnce()
        assertEquals(listOf("a", "b", "c"), api.uploaded)
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun rejectedRunIsMarkedAndTheNextStillUploads() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        api.failUpload = { if (it == "a") ApiError.Http(409, "run_conflict") else null }
        engine.syncOnce()
        assertEquals(listOf("b"), api.uploaded)
        assertEquals(mapOf("a" to "run_conflict"), syncStore.state.value.rejected)
        assertTrue(
            syncStore.state.value
                .pending(runStore.runs.value)
                .isEmpty(),
        )
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun importedRunsUploadAsImportedAndStaleOnesAreRejected() {
        saveRun("a", 1_000)
        runStore.save(RecordedRun("b", 1_000, 2_000, 600.0, squareLoop(), imported = true, source = "gpx"))
        runStore.save(RecordedRun("c", 2_000, 3_000, 600.0, squareLoop(), imported = true, source = "gpx"))
        api.failUpload = { if (it == "c") ApiError.Http(422, "stale_import") else null }
        engine.syncOnce()
        assertEquals(mapOf("a" to false, "b" to true), api.uploads.associate { it.id to it.imported })
        assertEquals(mapOf("c" to "stale_import"), syncStore.state.value.rejected)
        assertTrue(
            syncStore.state.value
                .pending(runStore.runs.value)
                .isEmpty(),
        )
    }

    @Test
    fun proxyErrorKeepsTheRunPending() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        // nginx's own 413 page (body limit below 16 MiB): no server code, so not rejected for good
        api.failUpload = { if (it == "a") ApiError.Http(413, "http_413") else null }
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        assertEquals(listOf("b"), api.uploaded)
        assertTrue(
            syncStore.state.value.rejected
                .isEmpty(),
        )
        assertEquals(
            listOf("a"),
            syncStore.state.value
                .pending(runStore.runs.value)
                .map { it.id },
        )
        assertEquals(SyncStatus.Offline(10_000), engine.status.value)
        // The pull still ran
        assertEquals(1, claimLog.lastSeq)
        assertEquals(api.players, syncStore.state.value.players)
        api.failUpload = { null }
        engine.syncOnce()
        assertEquals(listOf("b", "a"), api.uploaded)
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun serverErrorOnOneRunDoesNotBlockTheOthers() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        api.failUpload = { if (it == "a") ApiError.Http(500, "internal") else null }
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        assertEquals(listOf("b"), api.uploaded)
        assertEquals(1, claimLog.lastSeq)
        assertEquals(
            listOf("a"),
            syncStore.state.value
                .pending(runStore.runs.value)
                .map { it.id },
        )
    }

    @Test
    fun unauthorizedStopsUntilRejoin() {
        saveRun("a", 1_000)
        api.failUpload = { ApiError.Http(401, "unauthorized") }
        engine.syncOnce()
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
        api.failUpload = { null }
        engine.syncOnce()
        assertTrue(api.uploaded.isEmpty())
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
        runBlocking { engine.rejoin() }
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertNull(identity.identity.value)
        assertEquals("http://server", identity.prefill.serverUrl)
        // Run files stay
        assertEquals(listOf("a"), RunStore(tmp.root).loadAll().map { it.id })
    }

    @Test
    fun unauthorizedOnPlayersToo() {
        api.failPlayers = ApiError.Http(401, "unauthorized")
        engine.syncOnce()
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
    }

    @Test
    fun noIdentityDoesNothing() {
        identity.clear()
        saveRun("a", 1_000)
        engine.syncOnce()
        assertTrue(api.uploaded.isEmpty())
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun registerMigratesTheSoloLog() {
        identity.clear()
        // A solo log (M2/M3) and its runs, synced to nothing yet
        claimLog.append(listOf(claimOf(1, playerId = "local")))
        saveRun("a", 1_000)
        syncStore.update { it.copy(results = mapOf("old" to UploadResult("old", 0))) }
        val result = runBlocking { engine.register("http://server", "Ann", 0, "code", "reg-1") }
        assertEquals(JoinResult.Joined, result)
        assertEquals("reg-1", api.lastRegister?.registrationId)
        assertTrue(
            tmp.root
                .list()
                .orEmpty()
                .any { it.startsWith("claims-solo-") },
        )
        assertTrue(
            claimLog.state.value.claims
                .isEmpty(),
        )
        assertEquals(
            listOf("a"),
            syncStore.state.value
                .pending(runStore.runs.value)
                .map { it.id },
        )
        assertEquals(Identity("http://server", "p1", "tok", "Ann", 0), identity.identity.value)
        assertEquals("http://server" to null, apiArgs)
    }

    @Test
    fun registerErrorLeavesEverything() {
        identity.clear()
        claimLog.append(listOf(claimOf(1, playerId = "local")))
        val before = File(tmp.root, "claims.json").readText()
        api.register = { throw ApiError.Http(403, "bad_invite") }
        val result = runBlocking { engine.register("http://server", "Ann", 0, "nope") }
        assertEquals(403, assertIs<ApiError.Http>(assertIs<JoinResult.Failed>(result).error).status)
        assertNull(identity.identity.value)
        assertEquals(before, File(tmp.root, "claims.json").readText())
        assertTrue(
            tmp.root
                .list()
                .orEmpty()
                .none { it.startsWith("claims-solo-") },
        )
    }

    @Test
    fun rejoinClearsAllButTheRuns() {
        saveRun("a", 1_000)
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        runBlocking { engine.rejoin() }
        assertNull(identity.identity.value)
        assertTrue(
            claimLog.state.value.claims
                .isEmpty(),
        )
        assertEquals(SyncData(), syncStore.state.value)
        val left =
            tmp.root
                .walk()
                .filter { it.isFile }
                .map { it.relativeTo(tmp.root).path }
                .toSet()
        assertEquals(setOf("runs/a.json"), left)
    }
}
