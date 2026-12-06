package de.gebites.app.sync

import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.account.Prefill
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.notify.AcceptedNotice
import de.gebites.app.notify.JoinNotice
import de.gebites.app.notify.LandNotifier
import de.gebites.app.notify.SharedNotice
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.RunStore
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.RecordedRun
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunUpload
import de.gebites.core.api.UploadResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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

/** Records each [show] with the baseline persisted at that moment ([persistedSeq] reads the file). */
private class FakeNotifier(
    private val persistedSeq: () -> Long?,
) : LandNotifier {
    class Shown(
        val totals: Map<String, Double>,
        val fresh: Set<String>,
        val players: List<PlayerDto>,
        val persistedSeq: Long?,
    )

    val shown = ArrayList<Shown>()
    val shared = ArrayList<SharedNotice>()
    var cleared = 0

    override fun showShared(
        notice: SharedNotice,
        players: List<PlayerDto>,
    ) {
        shared += notice
    }

    override fun show(
        totals: Map<String, Double>,
        fresh: Set<String>,
        players: List<PlayerDto>,
    ) {
        shown += Shown(totals, fresh, players, persistedSeq())
    }

    val cancelledShared = ArrayList<Long>()
    val joinRequests = ArrayList<JoinNotice>()
    val joinAccepted = ArrayList<AcceptedNotice>()
    val cancelledJoins = ArrayList<String>()

    override fun showJoinRequest(
        notice: JoinNotice,
        players: List<PlayerDto>,
    ) {
        joinRequests += notice
    }

    override fun showJoinAccepted(
        notice: AcceptedNotice,
        players: List<PlayerDto>,
    ) {
        joinAccepted += notice
    }

    override fun cancelJoinRequest(id: String) {
        cancelledJoins += id
    }

    override fun cancelShared(claimSeq: Long) {
        cancelledShared += claimSeq
    }

    override fun clear() {
        cleared++
    }
}

private class FakeApi : GebitesApi {
    val uploaded = ArrayList<String>()
    val uploads = ArrayList<RunUpload>()
    var claims: List<ClaimDto> = emptyList()
    val claimCalls = ArrayList<Long>()
    var players = listOf(PlayerDto("p1", "Ann", 0))
    var failUpload: (String) -> ApiError? = { null }
    var failPlayers: ApiError? = null
    var failClaims: (Long) -> ApiError? = { null }
    var lastRegister: RegisterRequest? = null
    var register: (
        RegisterRequest,
    ) -> RegisterResponse = { RegisterResponse(PlayerDto("p1", it.name, it.colorIndex), "tok") }

    override fun health() = Unit

    override fun colors(): ColorUsageDto = ColorUsageDto(emptyList())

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

    var failSetColor: ApiError? = null
    val colorCalls = ArrayList<Int>()

    override fun setColor(colorIndex: Int): PlayerDto {
        colorCalls += colorIndex
        failSetColor?.let { throw it }
        players = players.map { if (it.id == "p1") it.copy(colorIndex = colorIndex) else it }
        return players.first { it.id == "p1" }
    }

    override fun claims(
        after: Long,
        limit: Int,
    ): List<ClaimDto> {
        claimCalls += after
        failClaims(after)?.let { throw it }
        return claims.filter { it.seq > after }.take(limit)
    }

    var links: List<LinkEventDto> = emptyList()
    val linkCalls = ArrayList<Long>()

    /** An older server has no link events. */
    var linksMissing = false
    var failVoid: ApiError? = null
    val voided = ArrayList<Long>()

    override fun links(
        after: Long,
        limit: Int,
    ): List<LinkEventDto> {
        linkCalls += after
        if (linksMissing) throw ApiError.Http(404, "http_404")
        return links.filter { it.seq > after }.take(limit)
    }

    override fun voidLink(claimSeq: Long): LinkEventDto {
        failVoid?.let { throw it }
        voided += claimSeq
        val event = LinkEventDto((links.lastOrNull()?.seq ?: 0) + 1, "void", claimSeq, null, "p1", 0)
        links = links + event
        return event
    }

    var requests: List<JoinRequestDto> = emptyList()

    /** An older server has no join requests. */
    var requestsMissing = false
    var failRequests: ApiError? = null
    var failJoin: ApiError? = null
    val proposed = ArrayList<Pair<Long, Long>>()
    val answered = ArrayList<String>()

    override fun joinRequests(): List<JoinRequestDto> {
        if (requestsMissing) throw ApiError.Http(404, "http_404")
        failRequests?.let { throw it }
        return requests
    }

    override fun proposeJoin(
        fromClaimSeq: Long,
        toClaimSeq: Long,
    ): JoinRequestDto {
        failJoin?.let { throw it }
        proposed += fromClaimSeq to toClaimSeq
        val r = JoinRequestDto("r${requests.size + 1}", "p1", fromClaimSeq, "p2", toClaimSeq, 0, DAY, JoinStatus.OPEN)
        requests = requests + r
        return r
    }

    override fun acceptJoin(id: String): LinkEventDto {
        failJoin?.let { throw it }
        answered += "accept:$id"
        val r = requests.first { it.id == id }
        requests = requests.map { if (it.id == id) it.copy(status = JoinStatus.ACCEPTED) else it }
        val later = maxOf(r.fromClaimSeq, r.toClaimSeq)
        val event =
            LinkEventDto(
                (links.lastOrNull()?.seq ?: 0) + 1,
                "join",
                later,
                minOf(r.fromClaimSeq, r.toClaimSeq),
                "p1",
                0,
            )
        links = links + event
        return event
    }

    override fun declineJoin(id: String): JoinRequestDto {
        failJoin?.let { throw it }
        answered += "decline:$id"
        requests = requests.map { if (it.id == id) it.copy(status = JoinStatus.DECLINED) else it }
        return requests.first { it.id == id }
    }

    companion object {
        const val DAY = 86_400_000L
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
    private val notifier =
        FakeNotifier {
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.lastNotifiedSeq
        }
    private var foreground = false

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
            Dispatchers.Unconfined,
            notifier,
        ) { foreground }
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

    @Test
    fun changeColorSavesItAndRequestsASync() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), PlayerDto("p2", "Bob", 1))
        engine.syncOnce()
        engine.start()
        val callsBefore = api.claimCalls.size
        assertTrue(runBlocking { engine.changeColor(1) })
        assertEquals(listOf(1), api.colorCalls)
        assertEquals(me.copy(colorIndex = 1), identity.identity.value)
        assertEquals(
            listOf(1, 1),
            syncStore.state.value.players
                .map { it.colorIndex },
        )
        // The requested sync ran
        assertTrue(api.claimCalls.size > callsBefore)
    }

    @Test
    fun changeColorUnauthorized() {
        api.failSetColor = ApiError.Http(401, "unauthorized")
        assertEquals(false, runBlocking { engine.changeColor(3) })
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
        assertEquals(me, identity.identity.value)
    }

    @Test
    fun changeColorOfflineChangesNothing() {
        engine.syncOnce()
        api.failSetColor = ApiError.Network(IOException("down"))
        assertEquals(false, runBlocking { engine.changeColor(3) })
        assertEquals(me, identity.identity.value)
        assertEquals(
            listOf(0),
            syncStore.state.value.players
                .map { it.colorIndex },
        )
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun changeColorWithoutAccount() {
        identity.clear()
        assertEquals(false, runBlocking { engine.changeColor(3) })
        assertTrue(api.colorCalls.isEmpty())
    }

    @Test
    fun syncTakesMyColourFromTheServer() {
        // A colour change whose answer got lost: the server has 4, the phone still 0
        api.players = listOf(PlayerDto("p1", "Ann", 4))
        engine.syncOnce()
        assertEquals(me.copy(colorIndex = 4), identity.identity.value)
        api.players = listOf(PlayerDto("p2", "Bob", 1))
        engine.syncOnce()
        assertEquals(me.copy(colorIndex = 4), identity.identity.value)
    }

    private val bob = PlayerDto("p2", "Bob", 1)

    /** My square (seq 1), then Bob's claims over it from seq 2 on. */
    private fun bobTakes(vararg seqs: Long) {
        api.claims = api.claims + seqs.map { claimOf(it, playerId = "p2") }
    }

    private fun meRetakes(seq: Long) {
        api.claims = api.claims + claimOf(seq)
    }

    @Test
    fun firstSyncSetsTheBaselineWithoutNotifying() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        // The backlog: Bob already took my land before this phone ever synced
        api.claims = listOf(claimOf(1))
        bobTakes(2)
        engine.syncOnce()
        assertTrue(notifier.shown.isEmpty())
        assertEquals(2L, syncStore.state.value.lastNotifiedSeq)
        assertTrue(
            syncStore.state.value.unseenTaken
                .isEmpty(),
        )
    }

    @Test
    fun landTakenNotifiesOnceAndAccumulates() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        bobTakes(2)
        engine.syncOnce()
        assertEquals(1, notifier.shown.size)
        val first = notifier.shown.single()
        assertEquals(setOf("p2"), first.fresh)
        // At most once: the new baseline was on disk before anything showed
        assertEquals(2L, first.persistedSeq)
        assertEquals(40_000.0, first.totals.getValue("p2"), 400.0)
        assertEquals(api.players, first.players)
        assertEquals(2L, syncStore.state.value.lastNotifiedSeq)
        // Nothing new: nothing shown again
        engine.syncOnce()
        assertEquals(1, notifier.shown.size)
        // I take it back, Bob takes it again: the totals add up until the app is opened
        meRetakes(3)
        bobTakes(4)
        engine.syncOnce()
        assertEquals(2, notifier.shown.size)
        assertEquals(
            80_000.0,
            notifier.shown
                .last()
                .totals
                .getValue("p2"),
            800.0,
        )
        assertEquals(
            80_000.0,
            syncStore.state.value.unseenTaken
                .getValue("p2"),
            800.0,
        )
        // Persisted before showing (at most once): a fresh store reads the new baseline
        assertEquals(
            4L,
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.lastNotifiedSeq,
        )
    }

    @Test
    fun appOpenedClearsTheUnseenTotals() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        bobTakes(2)
        engine.syncOnce()
        assertTrue(
            syncStore.state.value.unseenTaken
                .isNotEmpty(),
        )
        runBlocking { engine.appOpened() }
        assertTrue(
            syncStore.state.value.unseenTaken
                .isEmpty(),
        )
        assertEquals(1, notifier.cleared)
        // The next notification counts only what was taken after
        meRetakes(3)
        bobTakes(4)
        engine.syncOnce()
        assertEquals(
            40_000.0,
            notifier.shown
                .last()
                .totals
                .getValue("p2"),
            400.0,
        )
    }

    @Test
    fun rejoinResetsTheBaseline() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        runBlocking { engine.rejoin() }
        assertNull(syncStore.state.value.lastNotifiedSeq)
        bobTakes(2)
        val joined = runBlocking { engine.register("http://server", "Ann", 0, "code") }
        assertEquals(JoinResult.Joined, joined)
        engine.syncOnce()
        // Bob's claim came before this registration's first sync: backlog, not news
        assertTrue(notifier.shown.isEmpty())
        assertEquals(2L, syncStore.state.value.lastNotifiedSeq)
    }

    @Test
    fun inTheForegroundTheAppIsToldInstead() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        foreground = true
        bobTakes(2)
        engine.syncOnce()
        assertTrue(notifier.shown.isEmpty())
        assertTrue(
            syncStore.state.value.unseenTaken
                .isEmpty(),
        )
        assertEquals(2L, syncStore.state.value.lastNotifiedSeq)
        val told = runBlocking { withTimeoutOrNull(1_000) { engine.takenWhileOpen.first() } }
        assertEquals(40_000.0, told?.get("p2") ?: 0.0, 400.0)
    }

    @Test
    fun myOwnClaimsNeverNotify() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        meRetakes(2)
        engine.syncOnce()
        assertTrue(notifier.shown.isEmpty())
        assertEquals(2L, syncStore.state.value.lastNotifiedSeq)
    }

    @Test
    fun claimsFromAFailedSyncNotifyOnceLater() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        // A full first page (Bob takes my land at seq 2), then the network fails on the second page
        bobTakes(*(2L..ApiLimits.CLAIMS_PAGE + 2L).toList().toLongArray())
        val pageTwo = 1L + ApiLimits.CLAIMS_PAGE
        api.failClaims = { after -> if (after == pageTwo) ApiError.Network(IOException("gone")) else null }
        engine.syncOnce()
        assertEquals(pageTwo, claimLog.lastSeq)
        assertTrue(notifier.shown.isEmpty())
        assertEquals(1L, syncStore.state.value.lastNotifiedSeq)
        // The next sync fetches the rest; the claims appended before the failure count once
        api.failClaims = { null }
        engine.syncOnce()
        assertEquals(1, notifier.shown.size)
        assertEquals(
            40_000.0,
            notifier.shown
                .single()
                .totals
                .getValue("p2"),
            400.0,
        )
        assertEquals(ApiLimits.CLAIMS_PAGE + 2L, syncStore.state.value.lastNotifiedSeq)
        engine.syncOnce()
        assertEquals(1, notifier.shown.size)
    }

    /** Bob's run (seq 2) was matched as run together with my claim (seq 1). */
    private fun bobRunsWithMe() {
        api.claims = api.claims + claimOf(2, playerId = "p2").copy(jointWith = 1, jointKind = "together")
    }

    @Test
    fun linkEventsArePulledAfterTheClaims() {
        api.claims = listOf(claimOf(1))
        bobRunsWithMe()
        engine.syncOnce()
        assertEquals(1, claimLog.state.value.groups.size)
        api.links = listOf(LinkEventDto(1, "void", 2, null, "p2", 5))
        engine.syncOnce()
        assertEquals(listOf(0L, 0L), api.linkCalls)
        assertTrue(
            claimLog.state.value.groups
                .isEmpty(),
        )
        assertEquals(1L, claimLog.lastLinkSeq)
        // Bob's later claim wins the overlap again
        assertTrue(
            claimLog.state.value.territory
                .areaM2("p1") < 1_000,
        )
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun anOlderServerWithoutLinksIsFine() {
        api.linksMissing = true
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertEquals(now, engine.lastOkMs.value)
        assertEquals(1L, claimLog.lastSeq)
    }

    @Test
    fun sharedLandIsNotifiedEvenInTheForeground() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        foreground = true
        bobRunsWithMe()
        engine.syncOnce()
        val notice = notifier.shared.single()
        assertEquals(2L, notice.claimSeq)
        assertEquals(listOf("p2"), notice.partnerIds)
        // My claim is the root: "we didn't run together" voids Bob's link
        assertEquals(2L, notice.disputeSeq)
        assertTrue(notice.disputable)
        assertEquals(40_000.0, notice.m2, 400.0)
        // Shared land taken from nobody: no land taken notice
        assertTrue(notifier.shown.isEmpty())
        engine.syncOnce()
        assertEquals(1, notifier.shared.size)
    }

    @Test
    fun aDisputeVoidsAndReplaysAtOnce() {
        api.claims = listOf(claimOf(1))
        bobRunsWithMe()
        engine.syncOnce()
        assertEquals(DisputeOutcome.Ok, runBlocking { engine.dispute(2) })
        assertEquals(listOf(2L), api.voided)
        assertTrue(
            claimLog.state.value.groups
                .isEmpty(),
        )
        api.failVoid = ApiError.Http(409, "dispute_closed")
        assertEquals(DisputeOutcome.Closed, runBlocking { engine.dispute(2) })
        api.failVoid = ApiError.Http(403, "not_member")
        assertEquals(DisputeOutcome.NotAllowed, runBlocking { engine.dispute(2) })
        // An older server
        api.failVoid = ApiError.Http(404, "http_404")
        assertEquals(DisputeOutcome.Failed, runBlocking { engine.dispute(2) })
        api.failVoid = ApiError.Network(IOException("gone"))
        assertEquals(DisputeOutcome.Failed, runBlocking { engine.dispute(2) })
    }

    @Test
    fun aDisputePullsTheEventsBeforeItsOwn() {
        api.claims = listOf(claimOf(1))
        bobRunsWithMe()
        val other = { seq: Long -> LinkEventDto(seq, "void", 99, null, "p3", seq) }
        api.links = (1L..5L).map(other)
        engine.syncOnce()
        assertEquals(5L, claimLog.lastLinkSeq)
        // Others disputed meanwhile (6, 7); the server answers the void with 8
        api.links = api.links + other(6) + other(7)
        assertEquals(DisputeOutcome.Ok, runBlocking { engine.dispute(2, noticeSeq = 2) })
        assertEquals(
            (1L..8L).toList(),
            claimLog.state.value.links
                .map { it.seq },
        )
        assertTrue(
            claimLog.state.value.groups
                .isEmpty(),
        )
        assertEquals(listOf(2L), notifier.cancelledShared)
    }

    /** Bob asks to join his claim 2 with my claim 1 (they overlap: the same square). */
    private fun bobAsks(id: String = "j1") =
        JoinRequestDto(id, "p2", 2, "p1", 1, now, now + FakeApi.DAY, JoinStatus.OPEN)

    @Test
    fun joinRequestsArePulledAndNotifiedOnce() {
        api.claims = listOf(claimOf(1), claimOf(2, playerId = "p2"))
        api.requests = listOf(bobAsks())
        engine.syncOnce()
        assertEquals(listOf(bobAsks()), syncStore.state.value.joinRequests)
        val notice = notifier.joinRequests.single()
        assertEquals("j1", notice.requestId)
        assertEquals("p2", notice.fromPlayerId)
        assertEquals(40_000.0, notice.overlapM2, 400.0)
        engine.syncOnce()
        assertEquals(1, notifier.joinRequests.size)
        // Gone from the server: forgotten, so the id is not kept forever
        api.requests = emptyList()
        engine.syncOnce()
        assertTrue(
            syncStore.state.value.notifiedRequestIds
                .isEmpty(),
        )
    }

    @Test
    fun aFailingJoinRequestsCallKeepsTheListAndTheSyncGoesOn() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.claims = listOf(claimOf(1))
        api.requests = listOf(bobAsks())
        engine.syncOnce()
        api.failRequests = ApiError.Http(500, "http_500")
        // Bob takes my land meanwhile: still told
        bobTakes(2)
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertEquals(now, engine.lastOkMs.value)
        assertEquals(listOf(bobAsks()), syncStore.state.value.joinRequests)
        assertEquals(1, notifier.shown.size)
        // No answer at all is offline, as before
        api.failRequests = ApiError.Network(IOException("gone"))
        engine.syncOnce()
        assertIs<SyncStatus.Offline>(engine.status.value)
    }

    @Test
    fun anOlderServerWithoutJoinRequestsIsFine() {
        api.requestsMissing = true
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertTrue(
            syncStore.state.value.joinRequests
                .isEmpty(),
        )
    }

    @Test
    fun acceptingPullsTheEventsBeforeAndIncludingItsOwn() {
        api.claims = listOf(claimOf(1), claimOf(2, playerId = "p2"))
        val other = { seq: Long -> LinkEventDto(seq, "void", 99, null, "p3", seq) }
        api.links = (1L..3L).map(other)
        api.requests = listOf(bobAsks())
        engine.syncOnce()
        assertTrue(
            claimLog.state.value.groups
                .isEmpty(),
        )
        // Others meanwhile (4); the server answers the accept with 5
        api.links = api.links + other(4)
        assertEquals(JoinOutcome.Ok, runBlocking { engine.acceptJoin("j1") })
        assertEquals(
            (1L..5L).toList(),
            claimLog.state.value.links
                .map { it.seq },
        )
        assertEquals(mapOf(1L to listOf(2L)), claimLog.state.value.groups)
        assertEquals(listOf("j1"), notifier.cancelledJoins)
        assertEquals(
            JoinStatus.ACCEPTED,
            syncStore.state.value.joinRequests
                .single()
                .status,
        )
    }

    @Test
    fun joinErrorsMapToOutcomes() {
        api.requests = listOf(bobAsks())
        engine.syncOnce()
        assertEquals(JoinOutcome.Ok, runBlocking { engine.declineJoin("j1") })
        assertEquals(listOf("decline:j1"), api.answered)
        assertEquals(JoinOutcome.Ok, runBlocking { engine.proposeJoin(1, 2) })
        assertEquals(listOf(1L to 2L), api.proposed)
        api.failJoin = ApiError.Http(409, "request_closed")
        assertEquals(JoinOutcome.Closed, runBlocking { engine.acceptJoin("j1") })
        api.failJoin = ApiError.Http(409, "not_candidate")
        assertEquals(JoinOutcome.Closed, runBlocking { engine.proposeJoin(1, 2) })
        api.failJoin = ApiError.Http(409, "request_declined")
        assertEquals(JoinOutcome.Closed, runBlocking { engine.proposeJoin(1, 2) })
        api.failJoin = ApiError.Http(429, "rate_limited")
        assertEquals(JoinOutcome.NotAllowed, runBlocking { engine.proposeJoin(1, 2) })
        api.failJoin = ApiError.Http(403, "not_recipient")
        assertEquals(JoinOutcome.NotAllowed, runBlocking { engine.acceptJoin("j1") })
        api.failJoin = ApiError.Http(404, "http_404")
        assertEquals(JoinOutcome.Failed, runBlocking { engine.acceptJoin("j1") })
        api.failJoin = ApiError.Network(IOException("gone"))
        assertEquals(JoinOutcome.Failed, runBlocking { engine.declineJoin("j1") })
        // Answered, or found closed: the notification goes
        assertEquals(listOf("j1", "j1"), notifier.cancelledJoins)
    }

    @Test
    fun anAcceptedRequestOfMineIsNotifiedAfterTheBaseline() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.claims = listOf(claimOf(1), claimOf(2, playerId = "p2"))
        engine.syncOnce()
        // Bob accepted my request: his claim 2 joins my 1
        api.links = listOf(LinkEventDto(1, "join", 2, 1, "p2", now))
        engine.syncOnce()
        assertEquals(listOf(AcceptedNotice(1, "p2")), notifier.joinAccepted)
        engine.syncOnce()
        assertEquals(1, notifier.joinAccepted.size)
    }
}
