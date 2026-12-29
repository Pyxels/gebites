package de.gebites.app.sync

import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.account.Prefill
import de.gebites.app.feedback.FeedbackQueue
import de.gebites.app.feedback.report
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.Tagged
import de.gebites.app.notify.LandNotifier
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.run.squareResumedAway
import de.gebites.app.world.TestServer
import de.gebites.app.world.WorldStore
import de.gebites.app.world.replayed
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeleteRunResult
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackNoticeDto
import de.gebites.core.api.FeedbackNoticesDto
import de.gebites.core.api.FeedbackResult
import de.gebites.core.api.FeedbackUpload
import de.gebites.core.api.FollowedDto
import de.gebites.core.api.FollowsDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.MyRunDto
import de.gebites.core.api.MyUnclaimedRunDto
import de.gebites.core.api.MyViewDto
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RecapDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.RunUpload
import de.gebites.core.api.SyncDto
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import de.gebites.core.api.toUpload
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.Landmarks
import de.gebites.core.landmark.Reaction
import de.gebites.core.notify.AcceptedNotice
import de.gebites.core.notify.FollowNotice
import de.gebites.core.notify.JoinNotice
import de.gebites.core.notify.LandmarkNotice
import de.gebites.core.notify.ReactionNotice
import de.gebites.core.notify.SharedNotice
import de.gebites.core.score.Season
import de.gebites.core.sync.SyncParts
import de.gebites.core.version.AppVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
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

    val cancelledJoined = ArrayList<Long>()
    val followed = ArrayList<FollowNotice>()

    override fun cancelJoined(eventSeq: Long) {
        cancelledJoined += eventSeq
    }

    override fun showFollowed(
        notice: FollowNotice,
        players: List<PlayerDto>,
    ) {
        followed += notice
    }

    override fun cancelJoinRequest(id: String) {
        cancelledJoins += id
    }

    override fun cancelShared(claimSeq: Long) {
        cancelledShared += claimSeq
    }

    val landmarkProposals = ArrayList<LandmarkNotice>()
    val landmarkPlayers = ArrayList<List<PlayerDto>>()
    val cancelledLandmarks = ArrayList<String>()
    var landmarksCleared = 0

    override fun showLandmarkProposal(
        notice: LandmarkNotice,
        players: List<PlayerDto>,
    ) {
        landmarkProposals += notice
        landmarkPlayers += players
    }

    val landmarkRejections = ArrayList<LandmarkNotice>()

    override fun showLandmarkRejected(notice: LandmarkNotice) {
        landmarkRejections += notice
    }

    override fun cancelLandmark(id: String) {
        cancelledLandmarks += id
    }

    override fun clearLandmarks() {
        landmarksCleared++
    }

    val reactions = ArrayList<ReactionNotice>()
    var reactionsCleared = 0

    override fun showReaction(
        notice: ReactionNotice,
        players: List<PlayerDto>,
    ) {
        reactions += notice
    }

    override fun clearReactions() {
        reactionsCleared++
    }

    val feedback = ArrayList<List<FeedbackNoticeDto>>()
    var feedbackCleared = 0

    override fun showFeedback(told: List<FeedbackNoticeDto>) {
        feedback += told
    }

    override fun clearFeedback() {
        feedbackCleared++
    }

    override fun clear() {
        cleared++
    }
}

private class FakeApi(
    private val clock: () -> Long = { 0 },
) : GebitesApi {
    val uploaded = ArrayList<String>()
    val uploads = ArrayList<RunUpload>()
    var claims: List<ClaimDto> = emptyList()

    /** How often the world was asked for. */
    @Volatile
    var syncCalls = 0
    var players = listOf(PlayerDto("p1", "Ann", 0))
    var failUpload: (String) -> ApiError? = { null }

    /** Why the server does not say what the world is. */
    var failPull: () -> ApiError? = { null }
    var lastRegister: RegisterRequest? = null
    var register: (
        RegisterRequest,
    ) -> RegisterResponse = { RegisterResponse(PlayerDto("p1", it.name, it.colorIndex), "tok") }

    var lastPair: PairRequest? = null
    var pair: (PairRequest) -> RegisterResponse = { RegisterResponse(PlayerDto("p1", "Ann", 3), "tok2") }
    var devicesError: ApiError? = null

    override fun pair(r: PairRequest): RegisterResponse {
        lastPair = r
        return pair.invoke(r)
    }

    override fun devices(): List<DeviceDto> {
        devicesError?.let { throw it }
        return listOf(DeviceDto("d1", "Pixel 8", 1, current = true))
    }

    var feedbackError: ApiError? = null
    val feedbackSent = ArrayList<String>()

    /** The answer to [feedbackNotices]: notices, or an error (default 404). */
    var feedbackNotices: Result<FeedbackNoticesDto> = Result.failure(ApiError.Http(404, "not_found"))
    var feedbackNoticeCalls = 0

    override fun feedbackNotices(): FeedbackNoticesDto {
        feedbackNoticeCalls++
        return feedbackNotices.getOrThrow()
    }

    override fun sendFeedback(report: FeedbackUpload): FeedbackResult {
        feedbackError?.let { throw it }
        feedbackSent += report.id
        return FeedbackResult(report.id)
    }

    /** The answer to [version]: a version, or an error (default 404). */
    var version: Result<VersionDto> = Result.failure(ApiError.Http(404, "not_found"))
    var versionCalls = 0

    override fun version(): VersionDto {
        versionCalls++
        return version.getOrThrow()
    }

    var landmarks: List<LandmarkDto> = emptyList()

    var lostCalls = 0

    override fun sync(request: SyncRequest): SyncDto {
        syncCalls++
        if (request.lost) lostCalls++
        failPull()?.let { throw it }
        val server = TestServer(replayed(claims, links, landmarks), "p1", landmarks, requests, players, clock())
        val parts = server.parts(request.lost).toMutableMap()
        reactions?.let { parts[SyncParts.REACTIONS] = SyncParts.tagged(SyncPartDto(reactions = it)) }
        duringSync?.invoke()
        return SyncParts.answer(parts, request)
    }

    /** The reactions to landmark photos; null: a server older than them. */
    var reactions: List<PhotoReactionsDto>? = null

    /** Runs once the answer to a sync is worked out, before it arrives. */
    var duringSync: (() -> Unit)? = null
    var failReact: ApiError? = null

    /** Runs while the server works on a reaction, before its answer arrives. */
    var duringReact: (() -> Unit)? = null

    override fun react(
        pictureId: String,
        emoji: String?,
    ): PhotoReactionsDto {
        failReact?.let { throw it }
        duringReact?.invoke()
        val mine = listOfNotNull(emoji?.let { PhotoReactionDto(50, "p1", it) })
        val others =
            reactions
                .orEmpty()
                .firstOrNull { it.pictureId == pictureId }
                ?.reactions
                .orEmpty()
        val now = PhotoReactionsDto(pictureId, others.filter { it.playerId != "p1" } + mine)
        reactions = reactions.orEmpty().filter { it.pictureId != pictureId } + now
        return now
    }

    /** The error a vote answers with; null applies it to [landmarks] at [voteAtMs] as player p1, as the server does. */
    var failVote: ApiError? = null
    var voteAtMs = 20_000L
    val votes = ArrayList<Pair<String, Boolean>>()

    override fun voteLandmark(
        id: String,
        yes: Boolean,
    ): LandmarkDto {
        failVote?.let { throw it }
        votes += id to yes
        val l = landmarks.first { it.id == id }
        val next = Landmarks.withVote(l, "p1", yes, voteAtMs)
        landmarks = landmarks.map { if (it.id == id) next else it }
        return next
    }

    /** The error a proposal answers with; null stores it (once per id, as the server does). */
    var failPropose: ApiError? = null
    val proposals = ArrayList<LandmarkProposal>()

    override fun proposeLandmark(p: LandmarkProposal): LandmarkDto {
        failPropose?.let { throw it }
        proposals += p
        return LandmarkDto(p.id, p.name, p.icon, p.lon, p.lat, "p1", 5_000)
    }

    /** The answer to [myView]: my runs, or an error (default 404); its ETag follows the list. */
    var myRuns: Result<List<MyRunDto>> = Result.failure(ApiError.Http(404, "not_found"))
    var unclaimed: List<MyUnclaimedRunDto> = emptyList()
    val myViewCalls = ArrayList<String?>()

    override fun myView(etag: String?): Tagged<MyViewDto>? {
        myViewCalls += etag
        val runs = myRuns.getOrThrow()
        val tag = "\"${runs.hashCode()}${unclaimed.joinToString { it.runId }}\""
        return if (etag == tag) null else Tagged(tag, MyViewDto(runs, unclaimed))
    }

    val recapCalls = ArrayList<String>()

    override fun recap(
        seasonKey: String,
        etag: String?,
    ): Tagged<RecapDto>? {
        recapCalls += seasonKey
        return Tagged("\"v1\"", RecapDto(seasonKey, emptyList()))
    }

    override fun health() = Unit

    override fun colors(): ColorUsageDto = ColorUsageDto(emptyList())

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

    override fun claim(seq: Long): ClaimDto =
        claims.firstOrNull { it.seq == seq } ?: throw ApiError.Http(404, "no_claim")

    override fun setColor(colorIndex: Int): PlayerDto {
        colorCalls += colorIndex
        failSetColor?.let { throw it }
        players = players.map { if (it.id == "p1") it.copy(colorIndex = colorIndex) else it }
        return players.first { it.id == "p1" }
    }

    var links: List<LinkEventDto> = emptyList()

    /** Whom I follow; null: not found. */
    var follows: List<String>? = null
    var followsNew: Boolean? = null
    var failFollows: ApiError? = null

    /** Runs while the follows are on their way. */
    var duringFollows: (() -> Unit)? = null

    override fun follows(): FollowsDto {
        failFollows?.let { throw it }
        val ids = follows ?: throw ApiError.Http(404, "http_404")
        val answer = FollowsDto(ids.map { FollowedDto(it, 7) }, followsNew)
        duringFollows?.invoke()
        return answer
    }

    override fun setFollow(
        playerId: String,
        follow: Boolean,
    ): FollowsDto {
        follows =
            follows()
                .since()
                .keys
                .let { if (follow) it + playerId else it - playerId }
                .toList()
        return follows()
    }

    override fun followEveryone(follow: Boolean): FollowsDto {
        follows()
        follows = players.map { it.id }.filter { follow && it != "p1" }
        return follows()
    }

    override fun followNewPlayers(follow: Boolean): FollowsDto {
        follows()
        followsNew = follow
        return follows()
    }

    var failVoid: ApiError? = null
    val voided = ArrayList<Long>()

    override fun voidLink(claimSeq: Long): LinkEventDto {
        failVoid?.let { throw it }
        voided += claimSeq
        val event = LinkEventDto((links.lastOrNull()?.seq ?: 0) + 1, "void", claimSeq, null, "p1", 0)
        links = links + event
        return event
    }

    var requests: List<JoinRequestDto> = emptyList()

    var failJoin: ApiError? = null
    val proposed = ArrayList<Pair<Long, Long>>()
    val answered = ArrayList<String>()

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

    /** The tracks the server gives, by run id; asked for in [trackCalls]. */
    var track: (String) -> RunTrackDto = { throw ApiError.Http(404, "no_run") }
    val trackCalls = ArrayList<String>()

    override fun runTrack(runId: String): RunTrackDto {
        trackCalls += runId
        return track(runId)
    }

    /** Run id to the claim the server holds for it, for [deleteRun]. */
    var deleteFail: ApiError? = null
    val deleted = ArrayList<String>()

    override fun deleteRun(runId: String): DeleteRunResult {
        deleteFail?.let { throw it }
        deleted += runId
        val claim = claims.firstOrNull { it.runId == runId }
        if (claim != null && links.none { it.kind == "retract" && it.claimSeq == claim.seq }) {
            links = links + LinkEventDto((links.lastOrNull()?.seq ?: 0) + 1, "retract", claim.seq, null, "p1", 0)
        }
        return DeleteRunResult(runId, 0, claim?.seq)
    }

    /** The error closing answers with; null closes the run as the server does (once, a repeat answers the same). */
    var closeFail: ApiError? = null
    val closed = ArrayList<String>()

    override fun closeRun(runId: String): CloseRunResult {
        closeFail?.let { throw it }
        closed += runId
        val claim =
            claims.firstOrNull { it.runId == runId && it.closing }
                ?: claimOf(
                    (claims.maxOfOrNull { it.seq } ?: 0) + 1,
                    squareLoop(lat0 = 50.11),
                    runId = runId,
                    acceptedAtMs = 9_000,
                ).copy(closing = true).also { claims = claims + it }
        return CloseRunResult(runId, claim, 1, 91.0, 40_000.0, 40_000.0, acceptedAtMs = claim.acceptedAtMs)
    }

    companion object {
        const val DAY = 86_400_000L
    }
}

class SyncEngineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 10_000L
    private val api = FakeApi { now }
    private val me = Identity("http://server", "p1", "tok", "Ann", 0)
    private val identity = FakeIdentity(me)

    /** Run files (by name) that cannot be read: a disk error. */
    private val unreadable = HashSet<String>()

    /** The run files read, by name, in order. */
    private val filesRead = ArrayList<String>()
    private val runStore by lazy {
        RunStore(tmp.root, { file ->
            filesRead += file.name
            if (file.name in unreadable) throw IOException("unreadable")
            file.readText()
        })
    }

    private val world by lazy { WorldStore(tmp.root, "test-build") }

    private fun areaM2(playerId: String) =
        world.state.value.lands
            .areaM2(playerId)

    private val syncStore by lazy { SyncStore(tmp.root) { now } }
    private val tombstones by lazy { Tombstones(tmp.root) { now } }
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
            world,
            syncStore,
            tombstones,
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

    /** [engine] with old runs giving up their points ([OldRunPoints]); [recording] while a run records. */
    private fun engineWithOldRuns(recording: () -> Boolean = { false }) =
        SyncEngine(
            identity,
            { _, _ -> api },
            runStore,
            world,
            syncStore,
            tombstones,
            { now },
            CoroutineScope(Dispatchers.Unconfined),
            Dispatchers.Unconfined,
            notifier,
            oldRuns = OldRunPoints(runStore, tombstones, { now }, recording),
        )

    /** Run [id] saved, uploaded and taken by the server at [now], which then serves its track; 60 days pass. */
    private fun oldTakenRun(
        engine: SyncEngine,
        id: String,
    ): RecordedRun {
        val run = saveRun(id, now - 1_000)
        api.version = Result.success(VersionDto("0.9.0", "0.1.0"))
        api.track = { RunTrackDto(it, "p1", run.startedAtMs, run.endedAtMs, run.points, run.segmentStarts) }
        engine.syncOnce()
        assertEquals(listOf(id), api.uploaded)
        // The fake's answer has no time; the server's has
        syncStore.update { it.copy(results = it.results + (id to UploadResult(id, 1, acceptedAtMs = now))) }
        // Young still: kept
        assertTrue(runStore.hasPoints(id))
        assertEquals(emptyList(), api.trackCalls)
        now += 60 * FakeApi.DAY
        return run
    }

    @Test
    fun anOldRunGivesUpItsPointsAfterASyncAndIsNeverSentAgain() {
        val withOld = engineWithOldRuns()
        val run = oldTakenRun(withOld, "a")
        withOld.syncOnce()
        assertEquals(listOf("a"), api.trackCalls)
        assertTrue(runStore.pointsDropped("a"))
        assertNull(runStore.load("a"))
        assertEquals(listOf(run.id), runStore.runs.value.map { it.id })
        assertEquals(SyncStatus.Idle, withOld.status.value)
        // The sync data lost (a rejoin, a broken file): the run looks pending, but it has no points to send
        syncStore.update { SyncData(serverVersion = it.serverVersion) }
        withOld.syncOnce()
        withOld.syncOnce()
        assertEquals(listOf("a"), api.uploaded)
        assertEquals(SyncStatus.Idle, withOld.status.value)
        assertEquals(listOf(run.id), runStore.runs.value.map { it.id })
    }

    @Test
    fun aSyncBringsLastMonthsRecapOnceItIsFinal() {
        val recaps =
            Recaps(tmp.root, identity.identity, { _, _ -> api }, CoroutineScope(Dispatchers.Unconfined), "1.0.0")
        val withRecaps =
            SyncEngine(
                identity,
                { _, _ -> api },
                runStore,
                world,
                syncStore,
                tombstones,
                { now },
                CoroutineScope(Dispatchers.Unconfined),
                Dispatchers.Unconfined,
                notifier,
                recaps = recaps,
            )
        val nov = Season(2026, 11)
        now = nov.finalAtMs - 1
        withRecaps.syncOnce()
        assertEquals(emptyList(), api.recapCalls)
        now = nov.finalAtMs
        withRecaps.syncOnce()
        withRecaps.syncOnce()
        assertEquals(listOf("2026-11"), api.recapCalls)
        assertEquals(setOf("2026-11"), runBlocking { recaps.recaps.first() }.keys)
        assertEquals(SyncStatus.Idle, withRecaps.status.value)
    }

    @Test
    fun aTrackThatCannotBeFetchedNeverFailsTheSync() {
        val withOld = engineWithOldRuns()
        oldTakenRun(withOld, "a")
        api.track = { throw ApiError.Network(IOException("down")) }
        withOld.syncOnce()
        assertEquals(listOf("a"), api.trackCalls)
        assertTrue(runStore.hasPoints("a"))
        assertEquals(SyncStatus.Idle, withOld.status.value)
        assertEquals(now, withOld.lastOkMs.value)
        // Not asked again at the next sync
        withOld.syncOnce()
        assertEquals(listOf("a"), api.trackCalls)
    }

    @Test
    fun noTrackIsFetchedWhileARunRecords() {
        var recording = true
        val withOld = engineWithOldRuns { recording }
        oldTakenRun(withOld, "a")
        withOld.syncOnce()
        assertEquals(emptyList(), api.trackCalls)
        assertTrue(runStore.hasPoints("a"))
        recording = false
        withOld.syncOnce()
        assertTrue(runStore.pointsDropped("a"))
    }

    @Test
    fun deletingARunWithoutPointsDeletesItOnTheServerAndOnThePhone() {
        val withOld = engineWithOldRuns()
        oldTakenRun(withOld, "a")
        withOld.syncOnce()
        assertTrue(runStore.pointsDropped("a"))
        assertEquals(DeleteOutcome.Ok, runBlocking { withOld.deleteRun("a") })
        assertEquals(listOf("a"), api.deleted)
        assertFalse(runStore.has("a"))
        assertTrue(runStore.runs.value.isEmpty())
        assertTrue(tombstones.isDeleted("a"))
        assertTrue(File(tmp.root, "runs").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun aDeletedImportWithoutPointsKeepsItsSourceDeleted() {
        val withOld = engineWithOldRuns()
        val run = oldTakenRun(withOld, "a")
        // As an import: its source on the phone
        runStore.save(run.copy(imported = true, source = "gpx", sourceKey = "gpx:abc"))
        withOld.syncOnce()
        assertTrue(runStore.pointsDropped("a"))
        assertEquals(DeleteOutcome.Ok, runBlocking { withOld.deleteRun("a") })
        assertTrue(tombstones.isDeleted(null, "gpx:abc"))
    }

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
    fun feedbackGoesWithTheSyncAndNoAnswerKeepsIt() {
        val queue = FeedbackQueue(tmp.newFolder())
        val withFeedback =
            SyncEngine(
                identity,
                { _, _ -> api },
                runStore,
                world,
                syncStore,
                tombstones,
                { now },
                CoroutineScope(Dispatchers.Unconfined),
                Dispatchers.Unconfined,
                notifier,
                feedback = queue,
            )
        val waiting = report()
        queue.add(waiting)
        api.feedbackError = ApiError.Network(IOException("down"))
        withFeedback.syncOnce()
        // Runs and claims went through: no answer to the report alone is not offline
        assertEquals(SyncStatus.Idle, withFeedback.status.value)
        assertEquals(listOf(waiting.id), queue.ids())
        api.feedbackError = null
        withFeedback.syncOnce()
        assertEquals(listOf(waiting.id), api.feedbackSent)
        assertEquals(emptyList(), queue.ids())
    }

    @Test
    fun feedbackStillGoesWhileTheServerCannotTellTheWorld() {
        val queue = FeedbackQueue(tmp.newFolder())
        val withFeedback =
            SyncEngine(
                identity,
                { _, _ -> api },
                runStore,
                world,
                syncStore,
                tombstones,
                { now },
                CoroutineScope(Dispatchers.Unconfined),
                Dispatchers.Unconfined,
                notifier,
                feedback = queue,
            )
        api.failPull = { ApiError.Http(500, "internal") }
        val first = report()
        queue.add(first)
        withFeedback.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.Server, 10_000), withFeedback.status.value)
        assertEquals(listOf(first.id), api.feedbackSent)
        // An answer this app cannot read
        api.failPull = { ApiError.Network(IOException("bad json")) }
        val unread = report()
        queue.add(unread)
        withFeedback.syncOnce()
        assertEquals(listOf(first.id, unread.id), api.feedbackSent)
        api.failPull = { ApiError.Http(500, "internal") }
        withFeedback.syncOnce()
        // No answer to the next report changes nothing about the failure, and keeps the report
        val second = report()
        queue.add(second)
        api.feedbackError = ApiError.Network(IOException("down"))
        withFeedback.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.Server, 10_000), withFeedback.status.value)
        assertEquals(listOf(second.id), queue.ids())
    }

    @Test
    fun aClaimThatCameWithAnotherCallIsToldOnceByTheNextSync() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        myUploadedRun()
        // Bob takes my land; closing my run pulls the world with it, but tells nothing
        bobTakes(3)
        assertIs<CloseOutcome.Ok>(runBlocking { engine.closeRun("mine") })
        assertTrue(world.state.value.lastSeq > 3)
        assertTrue(notifier.shown.isEmpty())
        engine.syncOnce()
        engine.syncOnce()
        assertEquals(
            setOf("p2"),
            notifier.shown
                .single()
                .totals.keys,
        )
    }

    private fun engineAt(app: String) =
        SyncEngine(
            identity,
            { _, _ -> api },
            runStore,
            world,
            syncStore,
            tombstones,
            { now },
            CoroutineScope(Dispatchers.Unconfined),
            Dispatchers.Unconfined,
            notifier,
            appVersion = AppVersion.parse(app)!!,
        )

    @Test
    fun anOutdatedAppPausesTheSyncButKeepsChecking() {
        val engine = engineAt("0.2.0")
        saveRun("a", 1_000)
        api.version = Result.success(VersionDto("0.4.0", "0.3.0"))
        engine.syncOnce()
        assertEquals(1, api.versionCalls)
        assertEquals(VersionDto("0.4.0", "0.3.0"), syncStore.state.value.serverVersion)
        assertTrue(engine.updateRequired())
        assertEquals(emptyList(), api.uploaded)
        assertEquals(0, api.syncCalls)
        assertEquals(SyncStatus.Idle, engine.status.value)
        // Offline the last answer stays: still blocked, and still nothing else is tried
        api.version = Result.failure(ApiError.Network(IOException("down")))
        engine.syncOnce()
        assertEquals(2, api.versionCalls)
        assertTrue(engine.updateRequired())
        assertEquals(emptyList(), api.uploaded)
        // The server lowers its minimum: the next sync goes through, the waiting run included
        api.version = Result.success(VersionDto("0.4.0", "0.1.0"))
        engine.syncOnce()
        assertFalse(engine.updateRequired())
        assertEquals(listOf("a"), api.uploaded)
        assertEquals(1, api.syncCalls)
    }

    @Test
    fun aNewerServerOrNoVersionDoesNotBlock() {
        val engine = engineAt("0.2.0")
        api.version = Result.success(VersionDto("0.9.0", "0.2.0"))
        saveRun("a", 1_000)
        engine.syncOnce()
        assertFalse(engine.updateRequired())
        assertEquals(listOf("a"), api.uploaded)
        // A regular sync soon after does not ask again
        api.version = Result.success(VersionDto("0.9.0", "0.5.0"))
        engine.syncOnce()
        assertEquals(1, api.versionCalls)
        assertFalse(engine.updateRequired())
        // Coming on screen asks
        engine.wantFullSync()
        engine.syncOnce()
        assertTrue(engine.updateRequired())
        // A server without the route (404): the kept answer goes, nothing blocks
        api.version = Result.failure(ApiError.Http(404, "not_found"))
        saveRun("b", 2_000)
        engine.syncOnce()
        assertNull(syncStore.state.value.serverVersion)
        assertEquals(listOf("a", "b"), api.uploaded)
    }

    @Test
    fun aQuietSyncSkipsTheVersionWhileFresh() {
        val engine = engineAt("0.2.0")
        api.version = Result.success(VersionDto("0.2.0", "0.1.0"))
        engine.syncOnce()
        assertEquals(1, api.versionCalls)
        now += 60_000
        engine.syncOnce()
        assertEquals(1, api.versionCalls)
        // Due again after its time
        now += 15 * 60_000
        engine.syncOnce()
        assertEquals(2, api.versionCalls)
        // Sync now asks for everything
        now += 1_000
        engine.wantFullSync()
        engine.syncOnce()
        assertEquals(3, api.versionCalls)
    }

    @Test
    fun failuresAreClassedAndLastUntilASyncGoesThrough() {
        saveRun("a", 1_000)
        api.failUpload = { ApiError.Http(502, "http_502") }
        engine.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.Server, 10_000), engine.status.value)
        // Each try once the run's wait after the last error answer is over
        now += UploadFailure.delayMs(1)
        api.failUpload = { ApiError.Http(403, "forbidden") }
        engine.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.Refused, 10_000), engine.status.value)
        now += UploadFailure.delayMs(2)
        api.failUpload = { ApiError.Network(IOException("down")) }
        engine.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.Network, 10_000), engine.status.value)
        api.failUpload = { null }
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun networkErrorKeepsTheRestPending() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        saveRun("c", 3_000)
        api.failUpload = { if (it == "b") ApiError.Network(IOException("down")) else null }
        engine.syncOnce()
        assertEquals(listOf("a"), api.uploaded)
        assertEquals(SyncStatus.Failed(SyncFailure.Network, 10_000), engine.status.value)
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
        // Now the server's fault; still failing since the first one
        assertEquals(SyncStatus.Failed(SyncFailure.Server, 10_000), engine.status.value)
        now += UploadFailure.FIRST_DELAY_MS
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
        // A 4xx the server did not mean as "never": refused, the run waits for the next try
        assertEquals(SyncStatus.Failed(SyncFailure.Refused, 10_000), engine.status.value)
        // The pull still ran
        assertEquals(1, world.state.value.lastSeq)
        assertEquals(api.players, syncStore.state.value.players)
        now += UploadFailure.FIRST_DELAY_MS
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
        assertEquals(1, world.state.value.lastSeq)
        assertEquals(
            listOf("a"),
            syncStore.state.value
                .pending(runStore.runs.value)
                .map { it.id },
        )
    }

    private fun pendingIds() =
        syncStore.state.value
            .pending(runStore.runs.value)
            .map { it.id }

    /** Every upload fails with [error] from now on; counts the tries. */
    private class Tries(
        api: FakeApi,
        error: ApiError = ApiError.Http(500, "internal"),
    ) {
        var count = 0

        init {
            api.failUpload = {
                count++
                error
            }
        }
    }

    @Test
    fun aServerErrorIsNotUploadedAgainBeforeItsDelay() {
        saveRun("a", 1_000)
        val tries = Tries(api)
        engine.syncOnce()
        assertEquals(1, tries.count)
        assertEquals(mapOf("a" to UploadFailure(1, 10_000, 500)), syncStore.state.value.uploadFailures)
        // The regular syncs of the next minute leave it alone; the rest of the sync runs and it still counts as failed
        now = 10_000 + UploadFailure.FIRST_DELAY_MS - 1
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        assertEquals(1, tries.count)
        assertEquals(1, world.state.value.lastSeq)
        assertEquals(now, engine.lastOkMs.value)
        assertEquals(SyncStatus.Failed(SyncFailure.Server, 10_000), engine.status.value)
        assertEquals(listOf("a"), pendingIds())
        // A run saved meanwhile does not wait with it
        saveRun("b", 2_000)
        api.failUpload = { if (it == "a") ApiError.Http(500, "internal") else null }
        engine.syncOnce()
        assertEquals(listOf("b"), api.uploaded)
        assertEquals(SyncStatus.Failed(SyncFailure.Server, 10_000), engine.status.value)
        // A minute after the failure it is tried again
        val later = Tries(api)
        now = 10_000 + UploadFailure.FIRST_DELAY_MS
        engine.syncOnce()
        assertEquals(1, later.count)
        assertEquals(UploadFailure(2, now, 500), syncStore.state.value.uploadFailures["a"])
    }

    @Test
    fun aRunIsUploadedWholeFromItsFileAndOnlyTheRunsWaitingAreRead() {
        val (resumed, start) = squareResumedAway()
        val paused =
            RecordedRun("a", 0, 1_000, 600.0, resumed, 2, segmentStarts = listOf(start), pausedMs = 60_000)
                .also(runStore::save)
        val imported = RecordedRun("b", 1_000, 2_000, 600.0, squareLoop(), 2, imported = true).also(runStore::save)
        // The list has no points to send: they come from the files
        assertEquals(listOf("a", "b"), runStore.runs.value.map { it.id })
        engine.syncOnce()
        assertEquals(listOf(paused.toUpload(), imported.toUpload()), api.uploads)
        assertEquals(resumed, api.uploads[0].points)
        assertEquals(listOf(start), api.uploads[0].segmentStarts)
        assertEquals(listOf("a.json", "b.json"), filesRead)
        // Uploaded runs are not read again, sync after sync; one more waiting is the only file read
        saveRun("c", 3_000)
        engine.syncOnce()
        engine.syncOnce()
        assertEquals(listOf("a.json", "b.json", "c.json"), filesRead)
        assertEquals(listOf("a", "b", "c"), api.uploaded)
    }

    @Test
    fun aRunWhoseFileCannotBeReadIsNotUploadedAndWaitsForTheNextSync() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        unreadable += "a.json"
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        // Nothing of "a" went to the server, least of all a run without points; the rest of the sync went through
        assertEquals(listOf("b"), api.uploaded)
        assertTrue(api.uploads.all { it.points.isNotEmpty() })
        assertEquals(1, world.state.value.lastSeq)
        // It is no failed upload: nothing to wait for, nothing refused, the sync is fine and the run still waits
        assertEquals(emptyMap(), syncStore.state.value.uploadFailures)
        assertEquals(emptyMap(), syncStore.state.value.rejected)
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertEquals(now, engine.lastOkMs.value)
        assertEquals(listOf("a"), pendingIds())
        assertTrue(File(tmp.root, "runs/a.json").isFile)
        // Every sync tries the file again, with no wait in between
        now += 1_000
        engine.syncOnce()
        assertEquals(listOf("b"), api.uploaded)
        assertEquals(listOf("a"), pendingIds())
        // Readable again: it goes up whole
        unreadable.clear()
        now += 1_000
        engine.syncOnce()
        assertEquals(listOf("b", "a"), api.uploaded)
        assertEquals(squareLoop(), api.uploads.last().points)
        assertTrue(pendingIds().isEmpty())
    }

    @Test
    fun aReadThatFailsIsNoFailedUploadAndMakesNoWaitLonger() {
        saveRun("a", 1_000)
        val tries = Tries(api)
        engine.syncOnce()
        val waiting = mapOf("a" to UploadFailure(1, 10_000, 500))
        assertEquals(waiting, syncStore.state.value.uploadFailures)
        // Its wait is over, but the file cannot be read: the server is not asked, and the wait is not made longer
        unreadable += "a.json"
        now = 10_000 + UploadFailure.FIRST_DELAY_MS
        engine.syncOnce()
        assertEquals(1, tries.count)
        assertEquals(waiting, syncStore.state.value.uploadFailures)
        // By hand neither
        now += 1_000
        engine.requestSync(full = true)
        engine.syncOnce()
        assertEquals(1, tries.count)
        assertEquals(waiting, syncStore.state.value.uploadFailures)
        // Readable again: the next sync tries it at once, as the second failure it is
        unreadable.clear()
        now += 1_000
        engine.syncOnce()
        assertEquals(2, tries.count)
        assertEquals(UploadFailure(2, now, 500), syncStore.state.value.uploadFailures["a"])
    }

    @Test
    fun aRunWhoseFileIsGoneOrBrokenIsNeverUploadedAndLeavesTheRunsWaiting() {
        saveRun("gone", 1_000)
        saveRun("broken", 2_000)
        saveRun("fine", 3_000)
        assertTrue(File(tmp.root, "runs/gone.json").delete())
        File(tmp.root, "runs/broken.json").writeText("{\"id\":\"broken\",\"points\":[")
        assertEquals(listOf("gone", "broken", "fine"), pendingIds())
        engine.syncOnce()
        assertEquals(listOf("fine"), api.uploaded)
        assertEquals(SyncStatus.Idle, engine.status.value)
        // With no file to read there is no run: both are out of the list, the broken file set aside for a look
        assertTrue(pendingIds().isEmpty())
        assertEquals(listOf("fine"), runStore.runs.value.map { it.id })
        assertTrue(File(tmp.root, "runs").list().orEmpty().any { it.startsWith("broken.json.corrupt-") })
        assertEquals(emptyMap(), syncStore.state.value.uploadFailures)
        assertEquals(emptyMap(), syncStore.state.value.rejected)
    }

    @Test
    fun theDelayDoublesWithEachFailureUpToAnHour() {
        saveRun("a", 1_000)
        val tries = Tries(api, ApiError.Http(413, "http_413"))
        engine.syncOnce()
        var failedAt = now
        var failures = 1
        for (minutes in listOf(1, 2, 4, 8, 16, 32, 60, 60)) {
            now = failedAt + minutes * 60_000L - 1
            engine.syncOnce()
            assertEquals(failures, tries.count, "tried before $minutes min were over")
            now = failedAt + minutes * 60_000L
            engine.syncOnce()
            failures++
            assertEquals(failures, tries.count, "not tried after $minutes min")
            failedAt = now
        }
        assertEquals(UploadFailure(9, failedAt, 413), syncStore.state.value.uploadFailures["a"])
        assertEquals(SyncStatus.Failed(SyncFailure.Refused, 10_000), engine.status.value)
        assertEquals(UploadFailure.FIRST_DELAY_MS, UploadFailure.delayMs(0))
        assertEquals(UploadFailure.MAX_DELAY_MS, UploadFailure.delayMs(Int.MAX_VALUE))
        // A clock set back to before the failure does not make it wait for that time to come again
        now = failedAt - 1
        engine.syncOnce()
        assertEquals(failures + 1, tries.count)
    }

    @Test
    fun aSyncByHandTriesEveryWaitingRunAtOnce() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        val tries = Tries(api, ApiError.Http(503, "http_503"))
        engine.syncOnce()
        assertEquals(2, tries.count)
        now += 1_000
        // Coming on screen asks for the version and the players, not for the uploads
        engine.wantFullSync()
        engine.syncOnce()
        assertEquals(2, tries.count)
        // The chip or a pull on the leaderboard: both again, whatever their delay. A failure then does not count as
        // one more; the same wait starts again
        engine.requestSync(full = true)
        engine.syncOnce()
        assertEquals(4, tries.count)
        assertEquals(
            mapOf("a" to UploadFailure(1, now, 503), "b" to UploadFailure(1, now, 503)),
            syncStore.state.value.uploadFailures,
        )
        // Once: the regular sync after it waits again
        engine.syncOnce()
        assertEquals(4, tries.count)
        api.failUpload = { null }
        engine.requestSync(full = true)
        engine.syncOnce()
        assertEquals(listOf("a", "b"), api.uploaded)
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun aSyncByHandWithoutAnAnswerTriesAgainOnceTheServerAnswers() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        Tries(api)
        engine.syncOnce()
        val waiting = syncStore.state.value.uploadFailures
        assertEquals(setOf("a", "b"), waiting.keys)
        now += 1_000
        // No answer is not the server's error: nothing counts, and the sync ends as offline as before
        api.failUpload = { ApiError.Network(IOException("down")) }
        engine.requestSync(full = true)
        engine.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.Network, 10_000), engine.status.value)
        assertEquals(waiting, syncStore.state.value.uploadFailures)
        // "b" was never reached: the next sync still owes the player both
        api.failUpload = { null }
        engine.syncOnce()
        assertEquals(listOf("a", "b"), api.uploaded)
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun anUploadThatGoesThroughClearsItsFailures() {
        saveRun("a", 1_000)
        Tries(api)
        engine.syncOnce()
        now += UploadFailure.FIRST_DELAY_MS
        api.failUpload = { null }
        engine.syncOnce()
        assertEquals(listOf("a"), api.uploaded)
        assertEquals(SyncStatus.Idle, engine.status.value)
        val stored = SyncStore(tmp.root).also { it.load() }.state.value
        assertEquals(setOf("a"), stored.results.keys)
        assertTrue(stored.uploadFailures.isEmpty())
    }

    @Test
    fun aNewProcessWaitsToo() {
        saveRun("a", 1_000)
        val tries = Tries(api)
        engine.syncOnce()
        // The background job in a new process: nothing in memory, the sync data read from its file
        val store = SyncStore(tmp.root) { now }.also { it.load() }
        assertEquals(mapOf("a" to UploadFailure(1, 10_000, 500)), store.state.value.uploadFailures)
        val cold =
            SyncEngine(
                identity,
                { _, _ -> api },
                runStore,
                world,
                store,
                tombstones,
                { now },
                CoroutineScope(Dispatchers.Unconfined),
                Dispatchers.Unconfined,
                notifier,
            )
        now = 10_000 + UploadFailure.FIRST_DELAY_MS - 1
        cold.syncOnce()
        assertEquals(1, tries.count)
        assertEquals(SyncStatus.Failed(SyncFailure.Server, now), cold.status.value)
        now = 10_000 + UploadFailure.FIRST_DELAY_MS
        cold.syncOnce()
        assertEquals(2, tries.count)
        assertEquals(UploadFailure(2, now, 500), store.state.value.uploadFailures["a"])
    }

    @Test
    fun syncDataFromBeforeUploadFailuresStillReads() {
        File(tmp.root, "sync.json").writeText("""{"rejected":{"x":"bad_run"},"lastNotifiedSeq":7}""")
        val data = SyncStore(tmp.root).also { it.load() }.state.value
        assertEquals(mapOf("x" to "bad_run"), data.rejected)
        assertEquals(7, data.lastNotifiedSeq)
        assertTrue(data.uploadFailures.isEmpty())
    }

    @Test
    fun aFinalRefusalRejectsAtOnceAlsoAfterAServerError() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        // "b" is refused for good at its first try, "a" after a 500
        api.failUpload = { if (it == "a") ApiError.Http(500, "internal") else ApiError.Http(422, "bad_run") }
        engine.syncOnce()
        assertEquals(mapOf("b" to "bad_run"), syncStore.state.value.rejected)
        assertEquals(setOf("a"), syncStore.state.value.uploadFailures.keys)
        now += UploadFailure.FIRST_DELAY_MS
        api.failUpload = { ApiError.Http(413, "too_large") }
        engine.syncOnce()
        assertEquals(mapOf("b" to "bad_run", "a" to "too_large"), syncStore.state.value.rejected)
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        assertTrue(pendingIds().isEmpty())
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun deletingAWaitingRunForgetsItsFailures() {
        saveRun("a", 1_000)
        Tries(api)
        engine.syncOnce()
        assertEquals(setOf("a"), syncStore.state.value.uploadFailures.keys)
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("a") })
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        assertNull(runStore.load("a"))
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun aServerErrorWhileThePullsFailTooCountsAgainstNoRun() {
        saveRun("a", 1_000)
        // The whole server is down behind its proxy: a 502 to the upload and to the pulls
        val tries = Tries(api, ApiError.Http(502, "http_502"))
        api.failPull = { ApiError.Http(502, "http_502") }
        engine.syncOnce()
        assertEquals(1, tries.count)
        assertEquals(SyncStatus.Failed(SyncFailure.Server, 10_000), engine.status.value)
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        // So the next sync tries the run again, and once the server is back it uploads at once
        now += 1_000
        engine.syncOnce()
        assertEquals(2, tries.count)
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        now += 1_000
        api.failPull = { null }
        api.failUpload = { null }
        engine.syncOnce()
        assertEquals(listOf("a"), api.uploaded)
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun aServerErrorWhileThePullsGoThroughCountsAgainstTheRun() {
        saveRun("a", 1_000)
        saveRun("b", 2_000)
        val tries = Tries(api, ApiError.Http(502, "http_502"))
        api.failPull = { ApiError.Http(502, "http_502") }
        engine.syncOnce()
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        // The same answers, but the pulls work: the server is up, it is these runs it does not take
        now += 1_000
        api.failPull = { null }
        engine.syncOnce()
        assertEquals(4, tries.count)
        val kept = mapOf("a" to UploadFailure(1, now, 502), "b" to UploadFailure(1, now, 502))
        assertEquals(kept, syncStore.state.value.uploadFailures)
        assertEquals(
            kept,
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.uploadFailures,
        )
        now += 1_000
        engine.syncOnce()
        assertEquals(4, tries.count)
        // A wait that is over and a try that fails while the pulls fail too: not one more, it stays due
        now += UploadFailure.FIRST_DELAY_MS
        api.failPull = { ApiError.Http(502, "http_502") }
        engine.syncOnce()
        assertEquals(6, tries.count)
        assertEquals(kept, syncStore.state.value.uploadFailures)
        engine.syncOnce()
        assertEquals(8, tries.count)
    }

    @Test
    fun aRunTriedByHandIsNotSentAgainWhenALaterRunGetsNoAnswer() {
        saveRun("a", 1_000)
        Tries(api, ApiError.Http(413, "http_413"))
        engine.syncOnce()
        val waiting = mapOf("a" to UploadFailure(1, 10_000, 413))
        assertEquals(waiting, syncStore.state.value.uploadFailures)
        // One tap: "a" gets the proxy's 413 again, then "b" gets no answer, now and at every sync after it
        saveRun("b", 2_000)
        var triesOfA = 0
        api.failUpload = {
            if (it == "a") {
                triesOfA++
                ApiError.Http(413, "http_413")
            } else {
                ApiError.Network(IOException("timeout"))
            }
        }
        now += 1_000
        engine.requestSync(full = true)
        engine.syncOnce()
        assertEquals(1, triesOfA)
        assertEquals(SyncStatus.Failed(SyncFailure.Network, 10_000), engine.status.value)
        // "a" had its try by hand: the regular syncs after it leave its whole track alone again
        repeat(3) {
            now += 1_000
            engine.syncOnce()
        }
        assertEquals(1, triesOfA)
        assertEquals(waiting, syncStore.state.value.uploadFailures)
    }

    @Test
    fun aFailedTryByHandKeepsTheLengthOfTheWait() {
        saveRun("a", 1_000)
        val tries = Tries(api)
        engine.syncOnce()
        now += UploadFailure.delayMs(1)
        engine.syncOnce()
        assertEquals(UploadFailure(2, now, 500), syncStore.state.value.uploadFailures["a"])
        // Five impatient taps: each is a try, none makes the wait longer; it only starts again
        repeat(5) {
            now += 1_000
            engine.requestSync(full = true)
            engine.syncOnce()
        }
        assertEquals(7, tries.count)
        assertEquals(UploadFailure(2, now, 500), syncStore.state.value.uploadFailures["a"])
        val lastTap = now
        now = lastTap + UploadFailure.delayMs(2) - 1
        engine.syncOnce()
        assertEquals(7, tries.count)
        now = lastTap + UploadFailure.delayMs(2)
        engine.syncOnce()
        assertEquals(8, tries.count)
        assertEquals(UploadFailure(3, now, 500), syncStore.state.value.uploadFailures["a"])
    }

    @Test
    fun aTapWhileASyncRunsHoldsForTheSyncAfterIt() {
        saveRun("a", 1_000)
        Tries(api)
        engine.syncOnce()
        saveRun("b", 2_000)
        var triesOfA = 0
        api.failUpload = {
            if (it == "a") {
                triesOfA++
                ApiError.Http(500, "internal")
            } else {
                // The player taps the chip while "b" uploads: this sync is past "a", which it left waiting
                engine.requestSync(full = true)
                null
            }
        }
        now += 1_000
        engine.syncOnce()
        assertEquals(listOf("b"), api.uploaded)
        assertEquals(0, triesOfA)
        // The sync the tap asked for
        engine.syncOnce()
        assertEquals(1, triesOfA)
        engine.syncOnce()
        assertEquals(1, triesOfA)
    }

    @Test
    fun aHalfDoneDeleteOfAWaitingRunForgetsItsFailures() {
        saveRun("a", 1_000)
        val tries = Tries(api)
        engine.syncOnce()
        assertEquals(setOf("a"), syncStore.state.value.uploadFailures.keys)
        // The tombstone was written, then the app died before the sync data and the file followed
        tombstones.add("a", null)
        engine.syncOnce()
        assertEquals(1, tries.count)
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        assertNull(runStore.load("a"))
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun joiningAgainOrAnotherServerForgetsTheUploadFailures() {
        saveRun("a", 1_000)
        Tries(api)
        engine.syncOnce()
        assertEquals(setOf("a"), syncStore.state.value.uploadFailures.keys)
        runBlocking { engine.rejoin() }
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        // Registering resets the sync data as well: the new server gets the run at once
        syncStore.update { it.copy(uploadFailures = mapOf("a" to UploadFailure(5, now, 500))) }
        api.failUpload = { null }
        assertEquals(JoinResult.Joined(), runBlocking { engine.register("http://server", "Ann", 0, "code") })
        assertTrue(
            syncStore.state.value.uploadFailures
                .isEmpty(),
        )
        engine.syncOnce()
        assertEquals(listOf("a"), api.uploaded)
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
    fun unauthorizedOnThePullToo() {
        api.failPull = { ApiError.Http(401, "unauthorized") }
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
    fun registerForgetsTheOldServersWorld() {
        identity.clear()
        // Another server's world, and a run synced to nothing yet
        api.claims = listOf(claimOf(1, playerId = "p9"))
        world.pull(api, withLost = false)
        saveRun("a", 1_000)
        syncStore.update { it.copy(results = mapOf("old" to UploadResult("old", 0))) }
        val result = runBlocking { engine.register("http://server", "Ann", 0, "code", "reg-1") }
        assertEquals(JoinResult.Joined(), result)
        assertEquals("reg-1", api.lastRegister?.registrationId)
        assertFalse(world.state.value.known)
        assertNull(world.scores.value)
        assertTrue(
            world.state.value.claims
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
    fun registerSendsTheDeviceLabel() {
        identity.clear()
        runBlocking { engine.register("http://server", "Ann", 0, "code", "reg-1", "Pixel 8") }
        assertEquals("Pixel 8", api.lastRegister?.deviceLabel)
    }

    @Test
    fun pairingSwitchesOverAsRegisteringDoes() {
        identity.clear()
        api.claims = listOf(claimOf(1, playerId = "p9"))
        world.pull(api, withLost = false)
        saveRun("a", 1_000)
        // When the player joined comes along: another phone of a player who was in last month
        api.pair = { RegisterResponse(PlayerDto("p1", "Ann", 3), "tok2", 500) }
        val result = runBlocking { engine.pair("http://server", "abcd2345", "Pixel 8", "pair-1") }
        assertEquals(JoinResult.Joined(500), result)
        assertEquals(PairRequest("abcd2345", "Pixel 8", "pair-1"), api.lastPair)
        assertTrue(
            world.state.value.claims
                .isEmpty(),
        )
        assertEquals(
            listOf("a"),
            syncStore.state.value
                .pending(runStore.runs.value)
                .map { it.id },
        )
        assertEquals(Identity("http://server", "p1", "tok2", "Ann", 3), identity.identity.value)
        assertEquals("http://server" to null, apiArgs)
    }

    @Test
    fun aWrongPairingCodeLeavesEverything() {
        identity.clear()
        api.pair = { throw ApiError.Http(403, "bad_code") }
        val result = runBlocking { engine.pair("http://server", "abcd2345", "Pixel 8", "pair-1") }
        assertEquals("bad_code", assertIs<ApiError.Http>(assertIs<JoinResult.Failed>(result).error).code)
        assertNull(identity.identity.value)
    }

    @Test
    fun accountCallsUseTheTokenAndA401SignsOut() {
        assertEquals("d1", runBlocking { engine.withAccount { it.devices() } }.single().id)
        assertEquals(me.serverUrl to me.token, apiArgs)
        api.devicesError = ApiError.Http(401, "unauthorized")
        val error = runCatching { runBlocking { engine.withAccount { it.devices() } } }.exceptionOrNull()
        assertEquals(401, assertIs<ApiError.Http>(error).status)
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
    }

    @Test
    fun registerErrorLeavesEverything() {
        identity.clear()
        api.claims = listOf(claimOf(1, playerId = "p9"))
        world.pull(api, withLost = false)
        val before = world.state.value
        api.register = { throw ApiError.Http(403, "bad_invite") }
        val result = runBlocking { engine.register("http://server", "Ann", 0, "nope") }
        assertEquals(403, assertIs<ApiError.Http>(assertIs<JoinResult.Failed>(result).error).status)
        assertNull(identity.identity.value)
        assertSame(before, world.state.value)
        assertTrue(File(tmp.root, "world/index").isFile)
    }

    @Test
    fun rejoinClearsAllButTheRuns() {
        saveRun("a", 1_000)
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        runBlocking { engine.rejoin() }
        assertNull(identity.identity.value)
        assertTrue(
            world.state.value.claims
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
        val callsBefore = api.syncCalls
        assertTrue(runBlocking { engine.changeColor(1) })
        assertEquals(listOf(1), api.colorCalls)
        assertEquals(me.copy(colorIndex = 1), identity.identity.value)
        assertEquals(
            listOf(1, 1),
            syncStore.state.value.players
                .map { it.colorIndex },
        )
        // The requested sync ran
        assertTrue(api.syncCalls > callsBefore)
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

    /** `sync.json` and the claim log as the app before the server told the world left them, after [lastSeq]. */
    private fun oldAppsFiles(lastSeq: Long) {
        File(tmp.root, "claims.json").writeText("[]")
        File(tmp.root, "links.json").writeText("[]")
        File(tmp.root, "world.snapshot").writeText("old")
        syncStore.update {
            it.copy(
                players = listOf(PlayerDto("p1", "Ann", 0), bob),
                follows = mapOf("p2" to 7L),
                lastNotifiedSeq = lastSeq,
                followNotifiedSeq = lastSeq,
                lastNotifiedLinkSeq = 0,
                newsTakenSeq = lastSeq,
                newsSharedSeq = lastSeq,
                notifiedRequestIds = setOf("told"),
                notifiedLandmarkIds = setOf("told"),
                notifiedRejectedIds = emptySet(),
            )
        }
    }

    @Test
    fun theFirstSyncAfterTheUpdateTellsNothingAgain() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.follows = listOf("p2")
        api.claims = listOf(claimOf(1))
        bobTakes(2)
        api.landmarks = listOf(proposalInMySquare("told"))
        api.requests = listOf(bobAsks("told"))
        oldAppsFiles(lastSeq = 2)
        engine.syncOnce()
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertTrue(notifier.shown.isEmpty())
        assertTrue(notifier.followed.isEmpty())
        assertTrue(notifier.shared.isEmpty())
        assertTrue(notifier.joinRequests.isEmpty())
        assertTrue(notifier.landmarkProposals.isEmpty())
        assertFalse(File(tmp.root, "claims.json").exists())
    }

    @Test
    fun theFirstSyncAfterTheUpdateTellsWhatCameSinceTheLastOne() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.follows = listOf("p2")
        api.claims = listOf(claimOf(1), claimOf(2, squareLoop(50.2), playerId = "p2"))
        // Since the old app's last sync: Bob took my land, asks to join, and there is a proposal
        bobTakes(3)
        api.landmarks = listOf(proposalInMySquare("told"), proposalInMySquare("new"))
        api.requests = listOf(bobAsks("told"), bobAsks("new"))
        oldAppsFiles(lastSeq = 2)
        engine.syncOnce()
        engine.syncOnce()
        val totals = notifier.shown.single().totals
        assertEquals(setOf("p2"), totals.keys)
        assertEquals(40_000.0, totals.getValue("p2"), 400.0)
        assertEquals(listOf("new"), notifier.joinRequests.map { it.requestId })
        assertEquals(listOf("new"), notifier.landmarkProposals.map { it.landmarkId })
    }

    @Test
    fun aRunWaitingInTheOldAppIsUploadedByTheNewOne() {
        saveRun("waiting", 1_000)
        api.claims = listOf(claimOf(1))
        oldAppsFiles(lastSeq = 1)
        engine.syncOnce()
        assertEquals(listOf("waiting"), api.uploaded)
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
        assertEquals(JoinResult.Joined(), joined)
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
    fun theNewsMarksStartWithTheNotificationsAndStayWhenTheAppOpens() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        assertEquals(1L, syncStore.state.value.newsTakenSeq)
        assertEquals(1L, syncStore.state.value.newsSharedSeq)
        assertEquals(0L, syncStore.state.value.newsLinkSeq)
        bobTakes(2)
        engine.syncOnce()
        runBlocking { engine.appOpened() }
        assertEquals(1L, syncStore.state.value.newsTakenSeq)
        // Updated from an app without the cards: they start at what was notified, not at the end of the log
        syncStore.update { it.copy(newsTakenSeq = null, newsSharedSeq = null, newsLinkSeq = null) }
        engine.syncOnce()
        meRetakes(3)
        bobTakes(4)
        engine.syncOnce()
        assertEquals(2L, syncStore.state.value.newsTakenSeq)
        assertEquals(2L, syncStore.state.value.newsSharedSeq)
        assertEquals(0L, syncStore.state.value.newsLinkSeq)
    }

    @Test
    fun aFollowedPlayersRunIsToldOnceAlsoOnScreen() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob, PlayerDto("p3", "Cat", 2))
        api.follows = listOf("p2")
        engine.syncOnce()
        assertEquals(mapOf("p2" to 7L), syncStore.state.value.follows)
        foreground = true
        val away = squareLoop(50.2, 8.6)
        api.claims = listOf(claimOf(1, away, "p2", acceptedAtMs = now), claimOf(2, playerId = "p3", acceptedAtMs = now))
        engine.syncOnce()
        val told = notifier.followed.single()
        assertEquals("r1", told.runId)
        assertEquals("p2", told.playerId)
        engine.syncOnce()
        assertEquals(1, notifier.followed.size)
    }

    @Test
    fun aBellTurnedOnAnotherDeviceHoldsForTheNextRun() {
        api.follows = emptyList()
        engine.syncOnce()
        // The players are fresh, so this sync does not ask for them
        api.follows = listOf("p2")
        api.claims = listOf(claimOf(1, playerId = "p2", acceptedAtMs = now))
        engine.syncOnce()
        assertEquals("r1", notifier.followed.single().runId)
    }

    @Test
    fun aFollowedRunWaitsWhileTheFollowsCannotBeAskedFor() {
        api.follows = emptyList()
        engine.syncOnce()
        api.follows = listOf("p2")
        api.failFollows = ApiError.Http(500, "internal")
        api.claims = listOf(claimOf(1, playerId = "p2", acceptedAtMs = now))
        engine.syncOnce()
        assertEquals(emptyList(), notifier.followed)
        api.failFollows = null
        engine.syncOnce()
        engine.syncOnce()
        assertEquals("r1", notifier.followed.single().runId)
    }

    @Test
    fun aBellTurnedWhileASyncAsksForTheFollowsStays() {
        api.follows = emptyList()
        engine.syncOnce()
        engine.wantFullSync()
        // The sync's list is read on the server before the bell's change, and answered after it
        api.duringFollows = {
            api.duringFollows = null
            assertTrue(runBlocking { engine.setFollow("p1", "p2", true) })
        }
        engine.syncOnce()
        assertEquals(
            setOf("p2"),
            syncStore.state.value.follows
                ?.keys,
        )
    }

    @Test
    fun followsAreKeptWhenTheyCannotBeAskedFor() {
        api.follows = listOf("p2")
        engine.syncOnce()
        api.failFollows = ApiError.Http(500, "internal")
        engine.wantFullSync()
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertEquals(mapOf("p2" to 7L), syncStore.state.value.follows)
        assertFalse(runBlocking { engine.setFollow("p1", "p3", true) })
        api.failFollows = null
        assertTrue(runBlocking { engine.setFollow("p1", "p3", true) })
        assertEquals(mapOf("p2" to 7L, "p3" to 7L), syncStore.state.value.follows)
        assertTrue(runBlocking { engine.setFollow("p1", "p2", false) })
        assertEquals(mapOf("p3" to 7L), syncStore.state.value.follows)
    }

    @Test
    fun followingEveryoneAndNewPlayersIsTakenAsTheServerAnswers() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob, PlayerDto("p3", "Cleo", 2))
        api.follows = listOf("p2")
        engine.syncOnce()
        // An older server
        assertNull(syncStore.state.value.followsNew)
        api.followsNew = false
        assertTrue(runBlocking { engine.followEveryone("p1", true) })
        assertEquals(
            setOf("p2", "p3"),
            syncStore.state.value.follows
                ?.keys,
        )
        assertEquals(false, syncStore.state.value.followsNew)
        assertTrue(runBlocking { engine.followNewPlayers("p1", true) })
        assertTrue(runBlocking { engine.followEveryone("p1", false) })
        assertEquals(emptyMap(), syncStore.state.value.follows)
        assertEquals(true, syncStore.state.value.followsNew)
        // Asked for by the account before this one: not sent
        assertFalse(runBlocking { engine.followEveryone("p9", true) })
        assertEquals(emptyList(), api.follows)
        // Changed on another device
        api.follows = listOf("p3")
        api.followsNew = false
        runBlocking { engine.refreshFollows() }
        assertEquals(
            setOf("p3"),
            syncStore.state.value.follows
                ?.keys,
        )
        assertEquals(false, syncStore.state.value.followsNew)
    }

    @Test
    fun aNewPlayersBellShowsWithTheSyncThatBringsThem() {
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.follows = listOf("p2")
        api.followsNew = true
        engine.syncOnce()
        // Bob is unfollowed elsewhere and nobody joined: not asked for yet
        api.follows = emptyList()
        engine.syncOnce()
        assertEquals(
            setOf("p2"),
            syncStore.state.value.follows
                ?.keys,
        )
        // Cleo joins, the server follows her for me; no claim, and the first asking fails
        api.players += PlayerDto("p3", "Cleo", 2)
        api.follows = listOf("p2", "p3")
        api.failFollows = ApiError.Http(500, "internal")
        engine.syncOnce()
        assertEquals(
            setOf("p2"),
            syncStore.state.value.follows
                ?.keys,
        )
        api.failFollows = null
        engine.syncOnce()
        assertEquals(
            setOf("p2", "p3"),
            syncStore.state.value.follows
                ?.keys,
        )
    }

    @Test
    fun followsAskedForByTheAccountBeforeDoNotReachTheNextOne() {
        api.follows = listOf("p2")
        api.followsNew = true
        engine.syncOnce()
        // The phone joins anew while the answer for the old account is on its way
        api.duringFollows = {
            api.duringFollows = null
            assertEquals(JoinResult.Joined(), runBlocking { engine.register("http://server", "Ann", 0, "code") })
            syncStore.update { it.copy(follows = mapOf("p9" to 1L), followsNew = false) }
        }
        runBlocking { engine.refreshFollows() }
        assertNull(api.duringFollows)
        assertEquals(mapOf("p9" to 1L), syncStore.state.value.follows)
        assertEquals(false, syncStore.state.value.followsNew)
    }

    @Test
    fun aChangeOfFollowsThatFailedAsksForThemAtTheNextSync() {
        api.follows = emptyList()
        engine.syncOnce()
        api.failFollows = ApiError.Network(IOException("timeout"))
        assertFalse(runBlocking { engine.followEveryone("p1", true) })
        // It reached the server all the same
        api.failFollows = null
        api.follows = listOf("p2")
        engine.syncOnce()
        assertEquals(
            setOf("p2"),
            syncStore.state.value.follows
                ?.keys,
        )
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
    fun aNewPhoneShowsTheWorldAllAtOnceAndLoadsMeanwhile() {
        // A backlog: my square, then Bob's claims over it; a landmark approved in it; Bob on the list
        api.players = listOf(PlayerDto("p1", "Ann", 0), bob)
        api.landmarks = listOf(proposalInMySquare("l1").copy(approvedAtMs = 6_000))
        api.claims = listOf(claimOf(1))
        bobTakes(2, 3)
        val seen = ArrayList<Boolean>()
        api.failPull = {
            // Asked for part by part, but none of it shows before all of it is in
            assertFalse(world.state.value.known)
            seen += engine.loadingMap.value
            null
        }
        assertFalse(engine.loadingMap.value)
        engine.syncOnce()
        assertTrue(seen.isNotEmpty() && seen.all { it })
        assertFalse(engine.loadingMap.value)
        val state = world.state.value
        assertEquals(3, state.claims.size)
        assertEquals(api.players, state.players)
        assertEquals(setOf("l1"), state.landmarkHolders.keys)
        // With a world on the map, a sync does not say it is loading
        seen.clear()
        api.failPull = {
            seen += engine.loadingMap.value
            null
        }
        engine.syncOnce()
        assertTrue(seen.none { it })
    }

    @Test
    fun aServerWithoutTheSyncIsSaidToNeedAnUpdate() {
        api.version = Result.success(VersionDto("0.17.0", "0.1.0"))
        api.failPull = { ApiError.Http(404, "http_404") }
        engine.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.OldServer, now), engine.status.value)
        // From a server that has it, it is a proxy's
        api.version = Result.success(VersionDto("0.18.0", "0.1.0"))
        engine.wantFullSync()
        engine.syncOnce()
        assertEquals(SyncFailure.Refused, (engine.status.value as SyncStatus.Failed).reason)
    }

    @Test
    fun aPullThatFailsKeepsTheLastWorld() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        val held = world.state.value
        bobTakes(2)
        api.failPull = { ApiError.Http(500, "internal") }
        now += 60_000
        engine.syncOnce()
        assertEquals(SyncStatus.Failed(SyncFailure.Server, now), engine.status.value)
        assertSame(held, world.state.value)
        assertTrue(notifier.shown.isEmpty())
        // The next one brings and tells it, once
        api.failPull = { null }
        engine.syncOnce()
        engine.syncOnce()
        assertEquals(2L, world.state.value.lastSeq)
        assertEquals(1, notifier.shown.size)
    }

    /** Bob's run (seq 2) was matched as run together with my claim (seq 1). */
    private fun bobRunsWithMe() {
        api.claims = api.claims + claimOf(2, playerId = "p2").copy(jointWith = 1, jointKind = "together")
    }

    @Test
    fun aVoidLinkEventSplitsAJointRunHeldAlready() {
        api.claims = listOf(claimOf(1))
        bobRunsWithMe()
        engine.syncOnce()
        assertEquals(1, world.state.value.groups.size)
        api.links = listOf(LinkEventDto(1, "void", 2, null, "p2", 5))
        engine.syncOnce()
        assertTrue(
            world.state.value.groups
                .isEmpty(),
        )
        assertEquals(1L, world.state.value.lastLinkSeq)
        // Bob's later claim wins the overlap again
        assertTrue(
            areaM2("p1") < 1_000,
        )
        assertEquals(SyncStatus.Idle, engine.status.value)
    }

    @Test
    fun landmarksArePulledKeptAndScored() {
        val p = LocalProjection(50.1, 8.6)
        api.claims = listOf(claimOf(1))
        // None yet
        engine.syncOnce()
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertEquals(emptyList(), syncStore.state.value.landmarks)
        val pending = LandmarkDto("l2", "Fountain", "fountain", p.lon(1_000.0), p.lat(0.0), "p2", 1_500)
        val approved =
            LandmarkDto("l1", "Mill", "no-such-icon", p.lon(100.0), p.lat(100.0), "p2", 1_000, approvedAtMs = 2_000)
        api.landmarks = (listOf(approved, pending))
        engine.syncOnce()
        assertEquals(listOf(approved, pending), syncStore.state.value.landmarks)
        // The approved one in my square adds to my score
        assertEquals(
            listOf(listOf("p1")),
            world.state.value.landmarkHolders.values
                .map { it.owners.ids },
        )
        // Kept in sync.json, unknown icon and all
        assertEquals(
            listOf(approved, pending),
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.landmarks,
        )
        // Another error answer fails the sync, as for the links, and keeps the last list
        val okAt = engine.lastOkMs.value
        now += 60_000
        api.failPull = { ApiError.Http(500, "internal") }
        engine.syncOnce()
        assertEquals(SyncFailure.Server, assertIs<SyncStatus.Failed>(engine.status.value).reason)
        assertEquals(okAt, engine.lastOkMs.value)
        assertEquals(listOf(approved, pending), syncStore.state.value.landmarks)
    }

    @Test
    fun aProposalJoinsTheLandmarksAtOnceAndRefusalsMapToOutcomes() {
        api.claims = listOf(claimOf(1))
        val approved = LandmarkDto("l1", "Mill", "windmill", 8.6, 50.1, "p2", 1_000, approvedAtMs = 2_000)
        api.landmarks = (listOf(approved))
        engine.syncOnce()
        val proposal = LandmarkProposal("n1", "Tower", "tower", 8.7, 50.1)
        val ok = assertIs<ProposeOutcome.Ok>(runBlocking { engine.proposeLandmark(proposal) })
        assertEquals("n1", ok.landmark.id)
        assertEquals(listOf(proposal), api.proposals)
        // Pending right away, kept on the phone, before the next sync brings it
        assertEquals(
            listOf("l1", "n1"),
            syncStore.state.value.landmarks
                .map { it.id },
        )
        assertEquals(
            listOf("l1", "n1"),
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.landmarks
                .map { it.id },
        )
        // The same id again (a retry) replaces it, never twice
        runBlocking { engine.proposeLandmark(proposal) }
        assertEquals(
            listOf("l1", "n1"),
            syncStore.state.value.landmarks
                .map { it.id },
        )
        for (code in listOf(
            LandmarkRefusals.TOO_CLOSE,
            LandmarkRefusals.TOO_MANY_PENDING,
            LandmarkRefusals.BAD_NAME,
            LandmarkRefusals.BAD_ICON,
            LandmarkRefusals.BAD_POSITION,
            LandmarkRefusals.LANDMARK_CONFLICT,
        )) {
            api.failPropose = ApiError.Http(if (code == LandmarkRefusals.TOO_MANY_PENDING) 429 else 409, code)
            assertEquals(ProposeOutcome.Refused(code), runBlocking { engine.proposeLandmark(proposal) })
        }
        api.failPropose = ApiError.Network(IOException("gone"))
        assertEquals(ProposeOutcome.Offline, runBlocking { engine.proposeLandmark(proposal) })
        // An unknown route
        api.failPropose = ApiError.Http(404, "not_found")
        assertEquals(ProposeOutcome.Failed, runBlocking { engine.proposeLandmark(proposal) })
        api.failPropose = ApiError.Http(500, "internal")
        assertEquals(ProposeOutcome.Failed, runBlocking { engine.proposeLandmark(proposal) })
        // The account is gone
        api.failPropose = ApiError.Http(401, "unauthorized")
        assertEquals(ProposeOutcome.Failed, runBlocking { engine.proposeLandmark(proposal) })
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
        assertEquals(2, api.proposals.size)
    }

    @Test
    fun aProposalDoesNotWaitForARunningSync() {
        val inSync = CountDownLatch(1)
        val release = CountDownLatch(1)
        api.failPull = {
            inSync.countDown()
            release.await()
            null
        }
        val sync = thread { runBlocking { engine.syncNow() } }
        assertTrue(inSync.await(10, TimeUnit.SECONDS))
        val proposal = LandmarkProposal("n1", "Tower", "tower", 8.7, 50.1)
        // Answered while the sync still runs; the sync that follows brings it into the list
        assertIs<ProposeOutcome.Ok>(runBlocking { engine.proposeLandmark(proposal) })
        assertEquals(listOf(proposal), api.proposals)
        release.countDown()
        sync.join(10_000)
        assertFalse(sync.isAlive)
    }

    /** A proposal by [by] in my square (claimOf(1)), with [votes] so far. */
    private fun proposalInMySquare(
        id: String = "n1",
        by: String = "p2",
        votes: List<LandmarkVoteDto> = emptyList(),
    ): LandmarkDto {
        val p = LocalProjection(50.1, 8.6)
        return LandmarkDto(id, "Tower $id", "tower", p.lon(100.0), p.lat(100.0), by, 5_000, votes)
    }

    @Test
    fun aVoteJoinsTheLandmarksAtOnceAndAnApprovalCountsAtOnce() {
        api.claims = listOf(claimOf(1))
        api.landmarks = (listOf(proposalInMySquare(votes = listOf(LandmarkVoteDto("p3", true, 6_000)))))
        engine.syncOnce()
        // No first: kept here at once, not approved, its notification goes
        val no = assertIs<VoteOutcome.Ok>(runBlocking { engine.voteLandmark("n1", false) })
        assertFalse(no.approved)
        val stored =
            syncStore.state.value.landmarks
                .single()
        assertEquals(false, stored.votes.single { it.playerId == "p1" }.yes)
        assertNull(stored.approvedAtMs)
        assertEquals(listOf("n1"), notifier.cancelledLandmarks)
        assertTrue(
            world.state.value.landmarkIds
                .isEmpty(),
        )
        // Changed to yes: the second yes approves it, and the sync that follows at once counts it
        val yes = assertIs<VoteOutcome.Ok>(runBlocking { engine.voteLandmark("n1", true) })
        assertTrue(yes.approved)
        assertEquals(
            api.voteAtMs,
            syncStore.state.value.landmarks
                .single()
                .approvedAtMs,
        )
        engine.syncOnce()
        assertEquals(setOf("n1"), world.state.value.landmarkIds)
        assertEquals(
            listOf(listOf("p1")),
            world.state.value.landmarkHolders.values
                .map { it.owners.ids },
        )
        assertEquals(listOf("n1" to false, "n1" to true), api.votes)
        // Kept in sync.json
        assertEquals(
            api.voteAtMs,
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.landmarks
                .single()
                .approvedAtMs,
        )
    }

    @Test
    fun voteRefusalsMapToOutcomesAndChangeNothingHere() {
        api.claims = listOf(claimOf(1))
        api.landmarks = (listOf(proposalInMySquare()))
        engine.syncOnce()
        val before = syncStore.state.value
        for ((status, code) in listOf(
            409 to LandmarkRefusals.NOT_PENDING,
            403 to LandmarkRefusals.OWN_PROPOSAL,
            404 to LandmarkRefusals.NO_LANDMARK,
        )) {
            api.failVote = ApiError.Http(status, code)
            assertEquals(VoteOutcome.Refused(code), runBlocking { engine.voteLandmark("n1", true) })
        }
        api.failVote = ApiError.Network(IOException("gone"))
        assertEquals(VoteOutcome.Offline, runBlocking { engine.voteLandmark("n1", true) })
        // An unknown route, a server error
        api.failVote = ApiError.Http(404, "not_found")
        assertEquals(VoteOutcome.Failed, runBlocking { engine.voteLandmark("n1", true) })
        api.failVote = ApiError.Http(500, "internal")
        assertEquals(VoteOutcome.Failed, runBlocking { engine.voteLandmark("n1", true) })
        assertEquals(before, syncStore.state.value)
        assertTrue(api.votes.isEmpty())
        // The account is gone
        api.failVote = ApiError.Http(401, "unauthorized")
        assertEquals(VoteOutcome.Failed, runBlocking { engine.voteLandmark("n1", true) })
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
    }

    @Test
    fun aVoteDoesNotWaitForARunningSync() {
        api.landmarks = (listOf(proposalInMySquare()))
        val inSync = CountDownLatch(1)
        val release = CountDownLatch(1)
        api.failPull = {
            inSync.countDown()
            release.await()
            null
        }
        val sync = thread { runBlocking { engine.syncNow() } }
        assertTrue(inSync.await(10, TimeUnit.SECONDS))
        // Answered while the sync still runs; the sync that follows brings it into the list
        assertIs<VoteOutcome.Ok>(runBlocking { engine.voteLandmark("n1", true) })
        assertEquals(listOf("n1" to true), api.votes)
        release.countDown()
        sync.join(10_000)
        assertFalse(sync.isAlive)
    }

    @Test
    fun aNewProposalToVoteOnNotifiesOnceButNotOnTheFirstSync() {
        api.claims = listOf(claimOf(1))
        val old = proposalInMySquare("old")
        api.landmarks = (listOf(old))
        // The first sync after joining: what is there already shows in the badge only
        engine.syncOnce()
        assertTrue(notifier.landmarkProposals.isEmpty())
        assertEquals(setOf("old"), syncStore.state.value.notifiedLandmarkIds)
        // New ones: only the one that needs my vote (not my own, not one I voted on)
        val fresh = proposalInMySquare("fresh", by = "p3")
        val mine = proposalInMySquare("mine", by = "p1")
        val voted = proposalInMySquare("voted", votes = listOf(LandmarkVoteDto("p1", false, 6_000)))
        api.landmarks = (listOf(old, fresh, mine, voted))
        now += 60_000
        engine.syncOnce()
        assertEquals(listOf(LandmarkNotice("fresh", "Tower fresh", "p3")), notifier.landmarkProposals)
        // Once
        now += 60_000
        engine.syncOnce()
        assertEquals(1, notifier.landmarkProposals.size)
        // On screen the badge says it: no notification, and none later either
        foreground = true
        val seen = proposalInMySquare("seen")
        api.landmarks = (listOf(old, fresh, mine, voted, seen))
        now += 60_000
        engine.syncOnce()
        foreground = false
        now += 60_000
        engine.syncOnce()
        assertEquals(1, notifier.landmarkProposals.size)
        // Approved or expired ones are forgotten, so the set stays small
        now = old.proposedAtMs + Landmarks.EXPIRES_AFTER_MS
        engine.syncOnce()
        assertEquals(emptySet(), syncStore.state.value.notifiedLandmarkIds)
    }

    @Test
    fun anOwnProposalRejectedNotifiesOnceAlsoOnScreenButNotOnTheFirstSync() {
        api.claims = listOf(claimOf(1))
        val before = proposalInMySquare("before", by = "p1").copy(rejectedAtMs = now)
        api.landmarks = (listOf(before))
        // The first sync: a rejection from before only shows on the Landmarks screen
        engine.syncOnce()
        assertTrue(notifier.landmarkRejections.isEmpty())
        assertEquals(setOf("before"), syncStore.state.value.notifiedRejectedIds)
        // Mine rejected since: told once, not one of others
        val mine = proposalInMySquare("mine", by = "p1")
        val theirs = proposalInMySquare("theirs", by = "p3").copy(rejectedAtMs = now)
        api.landmarks = (listOf(before, mine, theirs))
        now += 60_000
        engine.syncOnce()
        assertTrue(notifier.landmarkRejections.isEmpty())
        api.landmarks = (listOf(before, mine.copy(rejectedAtMs = now), theirs))
        now += 60_000
        engine.syncOnce()
        assertEquals(listOf(LandmarkNotice("mine", "Tower mine", "p1")), notifier.landmarkRejections)
        now += 60_000
        engine.syncOnce()
        assertEquals(1, notifier.landmarkRejections.size)
        // On screen too: nothing on the map says it
        foreground = true
        val other = proposalInMySquare("other", by = "p1").copy(rejectedAtMs = now)
        api.landmarks = (listOf(before, mine.copy(rejectedAtMs = now), theirs, other))
        now += 60_000
        engine.syncOnce()
        assertEquals(listOf("mine", "other"), notifier.landmarkRejections.map { it.landmarkId })
        foreground = false
        // No longer listed by the server: forgotten
        api.landmarks = (emptyList())
        now += 60_000
        engine.syncOnce()
        assertEquals(emptySet(), syncStore.state.value.notifiedRejectedIds)
    }

    @Test
    fun aBackgroundSyncPostsANewProposalAndAForegroundSyncDoesNot() {
        api.claims = listOf(claimOf(1))
        api.landmarks = (emptyList())
        engine.syncOnce()
        // On screen: marked as told, nothing posted
        foreground = true
        api.landmarks = (listOf(proposalInMySquare("a")))
        now += 60_000
        engine.syncOnce()
        assertTrue(notifier.landmarkProposals.isEmpty())
        assertEquals(setOf("a"), syncStore.state.value.notifiedLandmarkIds)
        // In the background: posted
        foreground = false
        api.landmarks = (listOf(proposalInMySquare("a"), proposalInMySquare("b")))
        now += 60_000
        engine.syncOnce()
        assertEquals(listOf("b"), notifier.landmarkProposals.map { it.landmarkId })
    }

    @Test
    fun aProposalByANewPlayerNamesThem() {
        api.claims = listOf(claimOf(1))
        engine.syncOnce()
        // A player who joined since the last pull proposes
        val newcomer = PlayerDto("p9", "Lena", 1)
        api.players = api.players + newcomer
        api.landmarks = listOf(proposalInMySquare("a", by = "p9"))
        now += 60_000
        engine.syncOnce()
        assertEquals(listOf("p9"), notifier.landmarkProposals.map { it.proposerId })
        assertTrue(newcomer in notifier.landmarkPlayers.single())
    }

    @Test
    fun aProposalOthersDecidedLosesItsNotificationAndJoiningAgainClearsThemAll() {
        api.claims = listOf(claimOf(1))
        api.landmarks = (emptyList())
        engine.syncOnce()
        val a = proposalInMySquare("a")
        val b = proposalInMySquare("b")
        api.landmarks = (listOf(a, b))
        now += 60_000
        engine.syncOnce()
        assertEquals(listOf("a", "b"), notifier.landmarkProposals.map { it.landmarkId })
        // Approved by others, and gone (its proposer removed)
        api.landmarks = (listOf(a.copy(votes = listOf(yes("p2"), yes("p3")), approvedAtMs = now)))
        now += 60_000
        engine.syncOnce()
        assertEquals(setOf("a", "b"), notifier.cancelledLandmarks.toSet())
        assertEquals(emptySet(), syncStore.state.value.notifiedLandmarkIds)
        // Joining again (here: after the account was gone) clears every landmark notification
        runBlocking { engine.rejoin() }
        assertEquals(1, notifier.landmarksCleared)
        // Another account's feedback reports and reactions go too
        assertEquals(1, notifier.feedbackCleared)
        assertEquals(1, notifier.reactionsCleared)
    }

    /** A landmark with my photo "mine" and Bob's "bobs". */
    private fun withPhotos() =
        proposalInMySquare("l").copy(
            approvedAtMs = 6_000,
            photos =
                listOf(
                    LandmarkPhotoDto("mine", "p1", 7_000, "mine"),
                    LandmarkPhotoDto("bobs", "p2", 8_000, "bobs"),
                ),
        )

    private fun reacted(
        pictureId: String,
        vararg reactions: Pair<String, String?>,
        firstId: Long = 1,
    ) = PhotoReactionsDto(
        pictureId,
        reactions.mapIndexed { i, (by, emoji) -> PhotoReactionDto(firstId + i, by, emoji) },
    )

    @Test
    fun aReactionToMyPhotoNotifiesOncePerPlayerAlsoOnScreenAndNoneFromBefore() {
        api.claims = listOf(claimOf(1))
        api.landmarks = listOf(withPhotos())
        // A server older than reactions: no baseline yet
        engine.syncOnce()
        assertNull(syncStore.state.value.notifiedReactionIds)
        api.reactions = listOf(reacted("mine", "p2" to "heart"))
        engine.syncOnce()
        assertEquals(emptyList(), notifier.reactions)
        foreground = true
        api.reactions =
            listOf(reacted("mine", "p2" to "fire", "p3" to "wow"), reacted("bobs", "p3" to "clap", firstId = 7))
        engine.syncOnce()
        engine.syncOnce()
        val told = ReactionNotice(2, "mine", "l", "Tower l", "p3", Reaction.WOW)
        assertEquals(listOf(told), notifier.reactions)
        // Changed, taken back and set again: not told again
        for (emoji in listOf("fire", null, "clap")) {
            api.reactions = listOf(reacted("mine", "p2" to "fire", "p3" to emoji))
            engine.syncOnce()
        }
        assertEquals(listOf(told), notifier.reactions)
        assertEquals(setOf(1L, 2L), syncStore.state.value.notifiedReactionIds)
    }

    @Test
    fun myReactionShowsAtOnceAndASyncThatAskedBeforeItDoesNotTakeItBack() {
        api.claims = listOf(claimOf(1))
        api.landmarks = listOf(withPhotos())
        api.reactions = listOf(reacted("bobs", "p3" to "clap"))
        engine.syncOnce()

        fun shown() = world.reactions.value?.associate { of -> of.pictureId to of.reactions.map { it.emoji } }
        api.duringSync = {
            api.duringSync = null
            assertEquals(ReactOutcome.Ok, runBlocking { engine.react("p1", "bobs", Reaction.HEART) })
            assertEquals(mapOf("bobs" to listOf<String?>("clap", "heart")), shown())
        }
        engine.syncOnce()
        assertEquals(mapOf("bobs" to listOf<String?>("clap", "heart")), shown())
        // The next sync has it itself, and what came since
        api.reactions = listOf(reacted("bobs", "p1" to "heart"))
        engine.syncOnce()
        assertEquals(mapOf("bobs" to listOf<String?>("heart")), shown())
    }

    @Test
    fun aReactionAnsweredAfterJoiningAgainShowsNowhere() {
        api.claims = listOf(claimOf(1))
        api.landmarks = listOf(withPhotos())
        api.reactions = emptyList()
        engine.syncOnce()
        api.duringReact = {
            runBlocking {
                engine.rejoin()
                engine.register("http://server", "Ann", 0, "code")
            }
            engine.syncOnce()
            assertEquals(emptyList(), world.reactions.value)
        }
        assertEquals(ReactOutcome.Ok, runBlocking { engine.react("p1", "bobs", Reaction.HEART) })
        assertEquals(emptyList(), world.reactions.value)
    }

    @Test
    fun aReactionWithoutAnAnswerAsksWhatTheServerHas() {
        api.claims = listOf(claimOf(1))
        api.reactions = emptyList()
        engine.syncOnce()
        engine.start()
        // The server took it, only its answer was lost
        api.reactions = listOf(reacted("bobs", "p1" to "heart"))
        api.failReact = ApiError.Network(IOException("gone"))
        assertEquals(ReactOutcome.Offline, runBlocking { engine.react("p1", "bobs", Reaction.HEART) })
        assertEquals(api.reactions, world.reactions.value)
    }

    @Test
    fun aReactionTheServerDoesNotTakeSaysWhy() =
        runBlocking {
            api.claims = listOf(claimOf(1))
            api.reactions = emptyList()
            engine.syncOnce()
            api.failReact = ApiError.Network(IOException("gone"))
            assertEquals(ReactOutcome.Offline, engine.react("p1", "x", Reaction.HEART))
            api.failReact = ApiError.Http(502, "http_502")
            assertEquals(ReactOutcome.Offline, engine.react("p1", "x", Reaction.HEART))
            api.failReact = ApiError.Http(404, "no_photo")
            assertEquals(ReactOutcome.Refused("no_photo"), engine.react("p1", "x", Reaction.HEART))
            assertEquals(emptyList(), world.reactions.value)
            // A tap of an account this phone no longer has
            api.failReact = null
            assertEquals(ReactOutcome.Failed, engine.react("p9", "x", Reaction.HEART))
            api.failReact = ApiError.Http(401, "unauthorized")
            assertEquals(ReactOutcome.Failed, engine.react("p1", "x", Reaction.HEART))
            assertEquals(SyncStatus.Unauthorized, engine.status.value)
        }

    private fun yes(by: String) = LandmarkVoteDto(by, true, 6_000)

    private fun report(id: String) = FeedbackNoticeDto(id, "p2", "Lena", FeedbackKind.Bug, "Words of $id", now)

    private fun reports(vararg ids: String) =
        Result.success(FeedbackNoticesDto(admin = true, reports = ids.reversed().map(::report)))

    @Test
    fun aFeedbackAdminIsToldOfNewReportsOnceAlsoInTheForeground() {
        api.feedbackNotices = reports("old")
        engine.syncOnce()
        // The backlog never notifies
        assertEquals(emptyList(), notifier.feedback)
        assertEquals(true, syncStore.state.value.feedbackAdmin)
        foreground = true
        now += 1
        api.feedbackNotices = reports("old", "a", "b")
        engine.syncOnce()
        assertEquals(listOf(listOf("a", "b")), notifier.feedback.map { told -> told.map { it.id } })
        engine.syncOnce()
        assertEquals(1, notifier.feedback.size)
        // "old" left the server's window: forgotten, the rest stay told
        api.feedbackNotices = reports("a", "b")
        engine.syncOnce()
        assertEquals(setOf("a", "b"), syncStore.state.value.notifiedFeedbackIds)
        assertEquals(1, notifier.feedback.size)
    }

    @Test
    fun theFirstLookAsAnAdminTellsWhatCameSinceTheLastLookOnce() {
        api.feedbackNotices = Result.success(FeedbackNoticesDto(admin = false, atMs = 1_000))
        engine.syncOnce()
        // The host made this player an admin: of the reports since the last look as none, told once (a catch-up),
        // never those before it
        val before = report("before").copy(receivedAtMs = 900)
        val after = report("after").copy(receivedAtMs = 1_100)
        api.feedbackNotices =
            Result.success(FeedbackNoticesDto(admin = true, reports = listOf(after, before), atMs = 1_200))
        now += 10 * 60_000L
        engine.syncOnce()
        assertEquals(listOf(listOf("after")), notifier.feedback.map { told -> told.map { it.id } })
        assertEquals(setOf("before", "after"), syncStore.state.value.notifiedFeedbackIds)
        // The server's time is no longer kept while an admin: a quiet sync writes nothing
        assertEquals(1_000L, syncStore.state.value.feedbackAskedAtMs)
        // Only the first look: later ones tell only what is new
        engine.syncOnce()
        assertEquals(1, notifier.feedback.size)
    }

    @Test
    fun feedbackReportsAreAskedForRarelyUnlessAdminAndNeverFailTheSync() {
        // A server without feedback: no admin, asked again only after a while
        engine.syncOnce()
        engine.syncOnce()
        assertEquals(1, api.feedbackNoticeCalls)
        assertEquals(false, syncStore.state.value.feedbackAdmin)
        // The host makes this player an admin: seen within the players' period, the reports there only the baseline
        api.feedbackNotices = reports("x")
        now += 10 * 60_000L
        engine.syncOnce()
        assertEquals(2, api.feedbackNoticeCalls)
        assertEquals(setOf("x"), syncStore.state.value.notifiedFeedbackIds)
        // An admin asks with every sync; a failure is logged, the sync goes through
        api.feedbackNotices = Result.failure(ApiError.Http(500, "boom"))
        engine.syncOnce()
        assertEquals(3, api.feedbackNoticeCalls)
        assertEquals(SyncStatus.Idle, engine.status.value)
        // No longer an admin: the baseline goes, and a later admin starts a new one
        api.feedbackNotices = Result.success(FeedbackNoticesDto(admin = false))
        engine.syncOnce()
        assertNull(syncStore.state.value.notifiedFeedbackIds)
        engine.syncOnce()
        assertEquals(4, api.feedbackNoticeCalls)
        assertEquals(emptyList(), notifier.feedback)
    }

    @Test
    fun registeringForgetsTheOldServersLandmarks() {
        api.claims = listOf(claimOf(1))
        api.landmarks = listOf(proposalInMySquare("l1").copy(approvedAtMs = 6_000))
        engine.syncOnce()
        assertEquals(setOf("l1"), world.state.value.landmarkHolders.keys)
        assertEquals(JoinResult.Joined(), runBlocking { engine.register("http://other", "Ann", 0, "code") })
        api.landmarks = emptyList()
        engine.syncOnce()
        assertTrue(
            world.state.value.landmarkHolders
                .isEmpty(),
        )
        assertTrue(
            syncStore.state.value.landmarks
                .isEmpty(),
        )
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
            world.state.value.groups
                .isEmpty(),
        )
        api.failVoid = ApiError.Http(409, "dispute_closed")
        assertEquals(DisputeOutcome.Closed, runBlocking { engine.dispute(2) })
        api.failVoid = ApiError.Http(403, "not_member")
        assertEquals(DisputeOutcome.NotAllowed, runBlocking { engine.dispute(2) })
        // An unknown route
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
        assertEquals(5L, world.state.value.lastLinkSeq)
        // Others disputed meanwhile (6, 7); the server answers the void with 8
        api.links = api.links + other(6) + other(7)
        assertEquals(DisputeOutcome.Ok, runBlocking { engine.dispute(2, noticeSeq = 2) })
        assertEquals(
            (1L..8L).toList(),
            world.state.value.links
                .map { it.seq },
        )
        assertTrue(
            world.state.value.groups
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
    fun acceptingPullsTheEventsBeforeAndIncludingItsOwn() {
        api.claims = listOf(claimOf(1), claimOf(2, playerId = "p2"))
        val other = { seq: Long -> LinkEventDto(seq, "void", 99, null, "p3", seq) }
        api.links = (1L..3L).map(other)
        api.requests = listOf(bobAsks())
        engine.syncOnce()
        assertTrue(
            world.state.value.groups
                .isEmpty(),
        )
        // Others meanwhile (4); the server answers the accept with 5
        api.links = api.links + other(4)
        assertEquals(JoinOutcome.Ok, runBlocking { engine.acceptJoin("j1") })
        assertEquals(
            (1L..5L).toList(),
            world.state.value.links
                .map { it.seq },
        )
        assertEquals(mapOf(1L to listOf(2L)), world.state.value.groups)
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

    /** My run "mine" was uploaded and claimed as seq 2, after Bob's claim 1 it took land from. */
    private fun myUploadedRun(): RecordedRun {
        val run = saveRun("mine", 1_000)
        api.claims = listOf(claimOf(1, playerId = "p2"), claimOf(2, runId = "mine"))
        engine.syncOnce()
        assertEquals(setOf("mine"), syncStore.state.value.results.keys)
        assertEquals(
            0.0,
            areaM2("p2"),
        )
        return run
    }

    @Test
    fun deletingAnUploadedRunPullsTheEventsInOrder() {
        myUploadedRun()
        val other = { seq: Long -> LinkEventDto(seq, "void", 99, null, "p3", seq) }
        api.links = (1L..3L).map(other)
        engine.syncOnce()
        // Others disputed meanwhile (4, 5); the server answers the delete with the retract 6
        api.links = api.links + other(4) + other(5)
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("mine") })
        assertEquals(listOf("mine"), api.deleted)
        val state = world.state.value
        assertEquals((1L..6L).toList(), state.links.map { it.seq })
        assertEquals(setOf(2L), state.retracted)
        // Bob's land is his again, and my run is gone here too
        assertTrue(areaM2("p2") > 30_000, "${areaM2("p2")}")
        assertEquals(0.0, areaM2("p1"))
        assertNull(runStore.load("mine"))
        assertTrue(runStore.runs.value.isEmpty())
        assertTrue(tombstones.isDeleted("mine"))
        assertTrue(Tombstones(tmp.root).isDeleted("mine"))
        assertTrue(
            syncStore.state.value.results
                .getValue("mine")
                .deleted,
        )
        // Nothing to upload, nothing notified to Bob's land being back
        engine.syncOnce()
        assertEquals(listOf("mine"), api.uploaded)
        assertTrue(notifier.shown.isEmpty())
    }

    @Test
    fun aRunDeletedOnAnotherPhoneIsForgottenHereToo() {
        myUploadedRun()
        // Deleted elsewhere: this phone learns it from the retract of its claim
        api.links = listOf(LinkEventDto(1, "retract", 2, null, "p1", 5))
        engine.syncOnce()
        assertEquals(setOf(2L), world.state.value.retracted)
        assertNull(runStore.load("mine"))
        assertTrue(runStore.runs.value.isEmpty())
        assertTrue(tombstones.isDeleted("mine"))
        assertTrue(
            syncStore.state.value.results
                .getValue("mine")
                .deleted,
        )
        // As after a delete in the app: nothing sent, nothing uploaded again
        engine.syncOnce()
        assertTrue(api.deleted.isEmpty())
        assertEquals(listOf("mine"), api.uploaded)
    }

    @Test
    fun aRetractedSeqOfAnotherPlayerNeverForgetsMyRun() {
        myUploadedRun()
        // My result names seq 1 (a log reissued by the server, say), but seq 1 is Bob's claim, which he deleted
        syncStore.update { d ->
            d.copy(
                results =
                    d.results + ("mine" to d.results.getValue("mine").copy(claim = claimOf(1, playerId = "p1"))),
            )
        }
        api.links = listOf(LinkEventDto(1, "retract", 1, null, "p2", 5))
        engine.syncOnce()
        assertEquals(setOf(1L), world.state.value.retracted)
        assertTrue(runStore.has("mine"))
        assertFalse(tombstones.isDeleted("mine"))
    }

    @Test
    fun closingARunKeepsTheAnswerAndPullsTheClosingClaim() {
        myUploadedRun()
        val outcome = runBlocking { engine.closeRun("mine") }
        assertIs<CloseOutcome.Ok>(outcome)
        assertEquals(listOf("mine"), api.closed)
        val answer =
            syncStore.state.value.closes
                .getValue("mine")
        assertEquals(outcome.result, answer)
        assertEquals(3L, answer.claim.seq)
        // Pulled at once, marked as closing
        val logged =
            world.state.value.closingByRun
                .getValue("mine")
        assertEquals(3L, logged.seq)
        assertTrue(logged.closing)
        assertTrue(
            areaM2("p1") > 70_000,
        )
        // Asked again: the same claim, nothing new
        assertEquals(outcome, runBlocking { engine.closeRun("mine") })
        assertEquals(3, world.state.value.claims.size)
    }

    @Test
    fun theWorldAfterClosingARunIsPublishedOnce() {
        myUploadedRun()
        val seen = ArrayList<Long>()
        val watching = CoroutineScope(Dispatchers.Unconfined).launch { world.state.collect { seen += it.lastSeq } }
        assertIs<CloseOutcome.Ok>(runBlocking { engine.closeRun("mine") })
        watching.cancel()
        assertEquals(listOf(2L, 3L), seen)
    }

    @Test
    fun closingARunIsRefusedOfflineOrFails() {
        myUploadedRun()
        val close = { error: ApiError ->
            api.closeFail = error
            runBlocking { engine.closeRun("mine") }
        }
        for (code in listOf("close_closed", "run_deleted")) {
            assertEquals(CloseOutcome.Refused(code), close(ApiError.Http(409, code)))
        }
        assertEquals(CloseOutcome.Refused("nothing_to_close"), close(ApiError.Http(422, "nothing_to_close")))
        assertEquals(CloseOutcome.Refused("no_run"), close(ApiError.Http(404, "no_run")))
        assertEquals(CloseOutcome.Refused("bad_run"), close(ApiError.Http(400, "bad_run")))
        assertEquals(CloseOutcome.Offline, close(ApiError.Network(IOException("gone"))))
        assertEquals(CloseOutcome.Offline, close(ApiError.Http(503, "http_503")))
        assertEquals(CloseOutcome.Failed, close(ApiError.Http(503, "claim_failed")))
        // An unknown route
        assertEquals(CloseOutcome.Failed, close(ApiError.Http(404, "not_found")))
        // Nothing kept, nothing queued
        assertTrue(
            syncStore.state.value.closes
                .isEmpty(),
        )
        assertTrue(
            world.state.value.closingByRun
                .isEmpty(),
        )
        assertEquals(SyncStatus.Idle, engine.status.value)
        assertEquals(CloseOutcome.Failed, close(ApiError.Http(401, "unauthorized")))
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
    }

    @Test
    fun aClosedRunKeepsTheAnswerWhenTheClaimPullFails() {
        myUploadedRun()
        api.failPull = { ApiError.Network(IOException("gone")) }
        val outcome = runBlocking { engine.closeRun("mine") }
        assertIs<CloseOutcome.Ok>(outcome)
        assertEquals(outcome.result, syncStore.state.value.closes["mine"])
        assertTrue(
            world.state.value.closingByRun
                .isEmpty(),
        )
        // The next sync brings the closing claim
        api.failPull = { null }
        engine.syncOnce()
        assertEquals(
            3L,
            world.state.value.closingByRun["mine"]
                ?.seq,
        )
    }

    @Test
    fun aClosedRunWithoutItsOwnClaimDeletedElsewhereIsForgotten() {
        // Uploaded without a loop, then closed: its only claim is the closing claim
        saveRun("open", 1_000)
        engine.syncOnce()
        assertNull(
            syncStore.state.value.results
                .getValue("open")
                .claim,
        )
        assertIs<CloseOutcome.Ok>(runBlocking { engine.closeRun("open") })
        assertEquals(
            1L,
            world.state.value.closingByRun["open"]
                ?.seq,
        )
        // Deleted on another phone: the closing claim is retracted
        api.links = listOf(LinkEventDto(1, "retract", 1, null, "p1", 5))
        engine.syncOnce()
        assertNull(runStore.load("open"))
        assertTrue(tombstones.isDeleted("open"))
        assertTrue(
            syncStore.state.value.results
                .getValue("open")
                .deleted,
        )
        assertFalse("open" in syncStore.state.value.closes)
    }

    @Test
    fun aRefusalForADeletedOrUnknownRunAsksForASync() {
        myUploadedRun()
        engine.start()
        val syncs = { api.syncCalls }
        val before = syncs()
        api.closeFail = ApiError.Http(409, "close_closed")
        assertEquals(CloseOutcome.Refused("close_closed"), runBlocking { engine.closeRun("mine") })
        assertEquals(before, syncs())
        api.closeFail = ApiError.Http(409, "run_deleted")
        assertEquals(CloseOutcome.Refused("run_deleted"), runBlocking { engine.closeRun("mine") })
        assertEquals(before + 1, syncs())
        api.closeFail = ApiError.Http(404, "no_run")
        assertEquals(CloseOutcome.Refused("no_run"), runBlocking { engine.closeRun("mine") })
        assertEquals(before + 2, syncs())
    }

    @Test
    fun deletingAClosedRunForgetsTheAnswer() {
        myUploadedRun()
        assertIs<CloseOutcome.Ok>(runBlocking { engine.closeRun("mine") })
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("mine") })
        assertFalse("mine" in syncStore.state.value.closes)
    }

    @Test
    fun deletingNeedsTheServerForAnUploadedRun() {
        myUploadedRun()
        api.deleteFail = ApiError.Network(IOException("gone"))
        assertEquals(DeleteOutcome.Offline, runBlocking { engine.deleteRun("mine") })
        api.deleteFail = ApiError.Http(503, "http_503")
        assertEquals(DeleteOutcome.Offline, runBlocking { engine.deleteRun("mine") })
        api.deleteFail = ApiError.Http(409, "delete_closed")
        assertEquals(DeleteOutcome.Closed, runBlocking { engine.deleteRun("mine") })
        // An unknown route
        api.deleteFail = ApiError.Http(404, "http_404")
        assertEquals(DeleteOutcome.Failed, runBlocking { engine.deleteRun("mine") })
        // Nothing deleted, nothing queued
        assertTrue(runStore.has("mine"))
        assertTrue(!tombstones.isDeleted("mine"))
        assertTrue(api.deleted.isEmpty())
        assertTrue(
            world.state.value.retracted
                .isEmpty(),
        )
        api.deleteFail = ApiError.Http(401, "unauthorized")
        assertEquals(DeleteOutcome.Failed, runBlocking { engine.deleteRun("mine") })
        assertEquals(SyncStatus.Unauthorized, engine.status.value)
    }

    @Test
    fun aPendingRunIsDeletedHereOnly() {
        api.failUpload = { ApiError.Network(IOException("offline")) }
        val run =
            RecordedRun(
                "gpx-run",
                0,
                1_000,
                600.0,
                squareLoop(),
                imported = true,
                source = "gpx",
                sourceKey = "gpx:abc",
            ).also(runStore::save)
        saveRun("other", 2_000)
        engine.syncOnce()
        assertEquals(
            2,
            syncStore.state.value
                .pending(runStore.runs.value)
                .size,
        )
        api.failUpload = { null }
        // Offline does not matter: it never reached the server
        api.deleteFail = ApiError.Network(IOException("offline"))
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun(run.id) })
        assertTrue(api.deleted.isEmpty())
        assertNull(runStore.load(run.id))
        assertEquals(
            listOf("other"),
            syncStore.state.value
                .pending(runStore.runs.value)
                .map { it.id },
        )
        assertTrue(tombstones.isDeleted(null, "gpx:abc"))
        engine.syncOnce()
        assertEquals(listOf("other"), api.uploaded)
    }

    @Test
    fun aDeletedAnswerToAnUploadIsDone() {
        val run = saveRun("again", 1_000)
        val uploads = api.uploaded
        api.failUpload = { null }
        val deletedApi =
            object : GebitesApi by api {
                override fun uploadRun(u: RunUpload): UploadResult {
                    uploads += u.id
                    return UploadResult(u.id, 1, acceptedAtMs = 0, deleted = true)
                }
            }
        val engine2 =
            SyncEngine(
                identity,
                { _, _ -> deletedApi },
                runStore,
                world,
                syncStore,
                tombstones,
                { now },
                CoroutineScope(Dispatchers.Unconfined),
                Dispatchers.Unconfined,
                notifier,
            )
        engine2.syncOnce()
        assertTrue(
            syncStore.state.value.results
                .getValue(run.id)
                .deleted,
        )
        assertTrue(tombstones.isDeleted(run.id))
        assertNull(runStore.load(run.id))
        engine2.syncOnce()
        assertEquals(listOf(run.id), uploads)
    }

    @Test
    fun aRetractNotifiesNobody() {
        // Bob's claim 1, mine 2 took part of it, Cat's 3 took from me: told once
        val shifted = squareLoop(50.1, 8.6015)
        api.players = listOf(PlayerDto("p1", "Ann", 0), PlayerDto("p2", "Bob", 1), PlayerDto("p3", "Cat", 2))
        api.claims = listOf(claimOf(1, playerId = "p2"), claimOf(2, shifted))
        engine.syncOnce()
        api.claims = api.claims + claimOf(3, playerId = "p3")
        engine.syncOnce()
        assertEquals(
            setOf("p3"),
            notifier.shown
                .single()
                .totals.keys,
        )
        // Bob deletes his run: replay changes the past, but no claim is new, so nothing is told
        api.links = listOf(LinkEventDto(1, "retract", 1, null, "p2", 5))
        engine.syncOnce()
        assertEquals(setOf(1L), world.state.value.retracted)
        assertEquals(1, notifier.shown.size)
        assertTrue(notifier.shared.isEmpty())
        assertTrue(notifier.joinAccepted.isEmpty())
    }

    @Test
    fun aRunTheServerNeverHadIsDeletedHere() {
        myUploadedRun()
        api.deleteFail = ApiError.Http(404, "no_run")
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("mine") })
        assertNull(runStore.load("mine"))
        assertTrue(tombstones.isDeleted("mine"))
        assertTrue(tombstones.unconfirmed().isEmpty())
    }

    @Test
    fun aLostUploadAnswerStillDeletesOnTheServer() {
        // The upload reached the server (claim 1) but its answer got lost: the run looks pending here
        saveRun("lost", 1_000)
        api.failUpload = { ApiError.Network(IOException("lost")) }
        api.claims = listOf(claimOf(1, runId = "lost"))
        engine.syncOnce()
        assertTrue(
            syncStore.state.value.results
                .isEmpty(),
        )
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("lost") })
        assertEquals(listOf("lost"), api.deleted)
        assertEquals(setOf(1L), world.state.value.retracted)
        assertNull(runStore.load("lost"))
        assertTrue(tombstones.unconfirmed().isEmpty())
    }

    @Test
    fun aPendingRunDeletedOfflineIsDeletedOnTheServerLater() {
        saveRun("lost", 1_000)
        api.failUpload = { ApiError.Network(IOException("lost")) }
        api.claims = listOf(claimOf(1, runId = "lost"))
        engine.syncOnce()
        api.deleteFail = ApiError.Network(IOException("offline"))
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("lost") })
        assertNull(runStore.load("lost"))
        assertEquals(listOf("lost"), tombstones.unconfirmed())
        // Still offline: kept for the next sync
        engine.syncOnce()
        assertEquals(listOf("lost"), Tombstones(tmp.root).unconfirmed())
        // Back online: deleted there before any upload, confirmed, and the retract replays here
        api.deleteFail = null
        api.failUpload = { null }
        engine.syncOnce()
        assertEquals(listOf("lost"), api.deleted)
        assertTrue(tombstones.unconfirmed().isEmpty())
        assertEquals(setOf(1L), world.state.value.retracted)
        assertTrue(api.uploaded.isEmpty())
        // Too late or unknown there: confirmed as well
        tombstones.add("late", null, serverConfirmed = false)
        tombstones.add("never", null, serverConfirmed = false)
        api.deleteFail = ApiError.Http(409, "delete_closed")
        engine.syncOnce()
        assertTrue(tombstones.unconfirmed().isEmpty())
        tombstones.add("gone", null, serverConfirmed = false)
        api.deleteFail = ApiError.Http(404, "no_run")
        engine.syncOnce()
        assertTrue(tombstones.unconfirmed().isEmpty())
    }

    @Test
    fun aHalfDoneDeleteIsFinishedNotUploaded() {
        // The tombstone was written, then the app died before the file went
        val run = saveRun("half", 1_000)
        tombstones.add(run.id, null)
        engine.syncOnce()
        assertTrue(api.uploaded.isEmpty())
        assertNull(runStore.load(run.id))
    }

    @Test
    fun acceptsOfADeletedRunAreNoNews() {
        api.claims = listOf(claimOf(1), claimOf(2, playerId = "p2"))
        engine.syncOnce()
        // Bob accepted my request, then deleted his run: by the time this phone looks, it is no news
        api.links =
            listOf(
                LinkEventDto(1, "join", 2, 1, "p2", 5),
                LinkEventDto(2, "retract", 2, null, "p2", 6),
            )
        engine.syncOnce()
        assertTrue(notifier.joinAccepted.isEmpty())
    }

    @Test
    fun aRetractedClaimGivesTheLandBack() {
        api.claims = listOf(claimOf(1, playerId = "p2"), claimOf(2).copy(coordinates = emptyList(), retracted = true))
        engine.syncOnce()
        assertTrue(areaM2("p2") > 30_000)
        assertEquals(0.0, areaM2("p1"))
        assertFalse(world.state.value.let { s -> s.counts(s.claimsBySeq.getValue(2)) })
        api.claims = api.claims + claimOf(3, playerId = "p3")
        engine.syncOnce()
        assertTrue(areaM2("p3") > 30_000)
        api.links = listOf(LinkEventDto(1, "retract", 3, null, "p3", 7))
        engine.syncOnce()
        assertEquals(0.0, areaM2("p3"))
        assertTrue(areaM2("p2") > 30_000)
    }

    private fun myRun(runId: String) =
        MyRunDto(runId, 1, 1_000, 2_000, 3_000, false, 9.0, 9.0, emptyMap(), emptyList(), 0.0)

    private fun serverRuns() = syncStore.state.value.serverRuns

    private fun serverRunIds() = serverRuns()?.runs?.map { it.runId }

    @Test
    fun myRunsOnTheServerThisPhoneLacksAreListed() {
        saveRun("here", 5_000)
        api.claims = listOf(claimOf(1, runId = "here"))
        api.myRuns = Result.success(listOf(myRun("here")))
        engine.syncOnce()
        // Every run of mine is on this phone: nothing kept but the tag
        assertEquals(listOf<String?>(null), api.myViewCalls)
        assertEquals(emptyList(), serverRunIds())
        val first = serverRuns()?.etag

        api.claims = api.claims + claimOf(2, squareLoop(lat0 = 50.12), runId = "web")
        api.myRuns = Result.success(listOf(myRun("web"), myRun("here")))
        engine.syncOnce()
        val tag = "\"${api.myRuns.getOrThrow().hashCode()}\""
        assertEquals(listOf(null, first), api.myViewCalls)
        assertEquals(listOf("web"), serverRunIds())
        assertEquals(tag, serverRuns()?.etag)

        // The log did not move: not asked again; "My runs" opened: asked with the ETag, a 304 keeps the list
        engine.syncOnce()
        assertEquals(2, api.myViewCalls.size)
        engine.refreshServerRuns()
        engine.syncOnce()
        assertEquals(listOf(null, first, tag), api.myViewCalls)
        assertEquals(listOf("web"), serverRunIds())

        // A run without land moves no log: found within ten minutes
        api.unclaimed = listOf(MyUnclaimedRunDto("open", 1_000, 2_000, 3_000, true, "polar"))
        now += 10 * 60_000L - 1
        engine.syncOnce()
        assertEquals(3, api.myViewCalls.size)
        now += 1
        engine.syncOnce()
        assertEquals(listOf("open"), serverRuns()?.unclaimed?.map { it.runId })

        // Deleted on the web: the log moves
        api.links = listOf(LinkEventDto(1, "retract", 2, null, "p1", 0))
        api.myRuns = Result.success(listOf(myRun("here")))
        engine.syncOnce()
        assertEquals(5, api.myViewCalls.size)
        assertEquals(emptyList(), serverRunIds())
        // The one without land is deleted there too, and leaves the list
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("open") })
        assertEquals(emptyList(), serverRuns()?.unclaimed)
    }

    @Test
    fun aListKeptWithoutTheRunsWithoutLandIsAskedForWhole() {
        syncStore.update { it.copy(serverRuns = ServerRuns(etag = "\"old\"", logSeqs = "0:0")) }
        now += 10 * 60_000L
        api.myRuns = Result.success(emptyList())
        engine.syncOnce()
        assertEquals(listOf<String?>(null), api.myViewCalls)
    }

    @Test
    fun myRunsAreAskedForOncePerLogChangeAndAFailureKeepsTheList() {
        api.claims = listOf(claimOf(1, runId = "web"))
        api.myRuns = Result.success(listOf(myRun("web")))
        engine.syncOnce()
        assertEquals(1, api.myViewCalls.size)
        assertEquals(listOf("web"), serverRunIds())
        assertTrue(engine.status.value !is SyncStatus.Failed)
        engine.syncOnce()
        assertEquals(1, api.myViewCalls.size)

        // A failure keeps the last list and never fails the sync
        api.claims = api.claims + claimOf(2, squareLoop(lat0 = 50.12), runId = "web2")
        api.myRuns = Result.failure(ApiError.Http(500, "http_500"))
        engine.syncOnce()
        assertEquals(2, api.myViewCalls.size)
        assertEquals(listOf("web"), serverRunIds())
        assertTrue(engine.status.value !is SyncStatus.Failed)
    }

    @Test
    fun myRunOnlyOnTheServerIsDeletedThereAndLeavesTheList() {
        saveRun("here", 5_000)
        api.claims = listOf(claimOf(1, runId = "here"), claimOf(2, squareLoop(lat0 = 50.12), runId = "web"))
        api.myRuns = Result.success(listOf(myRun("web"), myRun("here")))
        engine.syncOnce()
        assertEquals(listOf("web"), serverRunIds())

        // Too late, or no answer: nothing changes
        api.deleteFail = ApiError.Http(409, "delete_closed")
        assertEquals(DeleteOutcome.Closed, runBlocking { engine.deleteRun("web") })
        api.deleteFail = ApiError.Network(IOException("down"))
        assertEquals(DeleteOutcome.Offline, runBlocking { engine.deleteRun("web") })
        api.deleteFail = ApiError.Http(404, "not_found")
        assertEquals(DeleteOutcome.Failed, runBlocking { engine.deleteRun("web") })
        assertEquals(listOf("web"), serverRunIds())
        assertTrue(world.state.value.let { s -> s.counts(s.claimsBySeq.getValue(2)) })

        api.deleteFail = null
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("web") })
        assertEquals(listOf("web"), api.deleted)
        // The retract is in: its claim no longer counts; the list lost it; no tombstone, the phone never had it
        assertFalse(world.state.value.let { s -> s.counts(s.claimsBySeq.getValue(2)) })
        assertEquals(emptyList(), serverRunIds())
        assertFalse(tombstones.isDeleted("web"))
        // The run on the phone is untouched
        assertNotNull(runStore.meta("here"))
    }

    @Test
    fun myRunOnlyOnTheServerThatIsGoneThereLeavesTheList() {
        api.claims = listOf(claimOf(2, runId = "web"))
        api.myRuns = Result.success(listOf(myRun("web")))
        engine.syncOnce()
        api.deleteFail = ApiError.Http(404, "no_run")
        assertEquals(DeleteOutcome.Ok, runBlocking { engine.deleteRun("web") })
        assertEquals(emptyList(), serverRunIds())
    }
}
