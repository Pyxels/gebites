package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.PlayerPalette
import de.gebites.core.RunDeletion
import de.gebites.core.RunInfo
import de.gebites.core.TrackPoint
import de.gebites.core.api.AgedDto
import de.gebites.core.api.AgedLandDto
import de.gebites.core.api.AgingStepDto
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.AskJoinDto
import de.gebites.core.api.AwardPlaceDto
import de.gebites.core.api.BadgeDto
import de.gebites.core.api.BreakdownDto
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.ClaimedLandDto
import de.gebites.core.api.ClaimedSinceDto
import de.gebites.core.api.CloseOfferDto
import de.gebites.core.api.CloseRefusals
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeleteRunResult
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.DeviceErrors
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.DisputeDto
import de.gebites.core.api.FollowChange
import de.gebites.core.api.FollowErrors
import de.gebites.core.api.FollowsDto
import de.gebites.core.api.FreshDto
import de.gebites.core.api.FreshLandDto
import de.gebites.core.api.GpxPreviewDto
import de.gebites.core.api.GpxRefusals
import de.gebites.core.api.HistoryDto
import de.gebites.core.api.JoinCandidateDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.JointKind
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkHolderDto
import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.LandmarkPhotoLimits
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.LandmarkState
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.LostDto
import de.gebites.core.api.MapViewDto
import de.gebites.core.api.MonthStartDto
import de.gebites.core.api.MyRunDto
import de.gebites.core.api.MyUnclaimedRunDto
import de.gebites.core.api.MyViewDto
import de.gebites.core.api.NewsDto
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PairingCodeDto
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.PlaybackLoopDto
import de.gebites.core.api.PlayerAreaDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.PlayerViewDto
import de.gebites.core.api.ReactionRefusals
import de.gebites.core.api.RecapDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunDetailDto
import de.gebites.core.api.RunPlaybackDto
import de.gebites.core.api.RunRefusals
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.RunUpload
import de.gebites.core.api.ScoresDto
import de.gebites.core.api.SeasonOpeningDto
import de.gebites.core.api.SpecialAwardDto
import de.gebites.core.api.StandingDto
import de.gebites.core.api.StandingsDto
import de.gebites.core.api.StandingsGraphDto
import de.gebites.core.api.StoryTrackDto
import de.gebites.core.api.SyncDto
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.api.TakenDto
import de.gebites.core.api.TakerDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VisitDto
import de.gebites.core.api.nameKey
import de.gebites.core.api.normalizeName
import de.gebites.core.api.toUpload
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.gpx.Gpx
import de.gebites.core.gpx.GpxException
import de.gebites.core.imports.ImportOutcome
import de.gebites.core.imports.Imports
import de.gebites.core.imports.RunChecks
import de.gebites.core.joint.DisputeWindow
import de.gebites.core.joint.JoinCandidates
import de.gebites.core.joint.JointMatcher
import de.gebites.core.joint.LinkEvents
import de.gebites.core.joint.MatchTrack
import de.gebites.core.landmark.LandmarkPhotos
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.landmark.Landmarks
import de.gebites.core.landmark.Reaction
import de.gebites.core.loop.LoopClosing
import de.gebites.core.loop.LoopCount
import de.gebites.core.loop.LoopDetector
import de.gebites.core.loop.LoopTracker
import de.gebites.core.loop.RunClosing
import de.gebites.core.notify.TakenNotices
import de.gebites.core.pathLengthM
import de.gebites.core.score.Aging
import de.gebites.core.score.GraphKind
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.Standing
import de.gebites.core.score.Standings
import de.gebites.core.score.StealBonus
import de.gebites.core.score.seasonGraph
import de.gebites.core.story.AGING_TOLD_MS
import de.gebites.core.story.AgingStep
import de.gebites.core.story.ClaimState
import de.gebites.core.story.MonthStart
import de.gebites.core.story.PlaybackLand
import de.gebites.core.story.RunLength
import de.gebites.core.story.RunStory
import de.gebites.core.story.VISIT_GAP_MS
import de.gebites.core.story.VisitChange
import de.gebites.core.story.agingLand
import de.gebites.core.story.agingStepsSoon
import de.gebites.core.story.boundsOf
import de.gebites.core.story.countedClaimsOf
import de.gebites.core.story.disputeClosesAt
import de.gebites.core.story.disputedPartners
import de.gebites.core.story.historyStandings
import de.gebites.core.story.landStoryOf
import de.gebites.core.story.monthStart
import de.gebites.core.story.nextAgingStep
import de.gebites.core.story.playbackLandsOf
import de.gebites.core.story.playerStoryOf
import de.gebites.core.story.runLandOf
import de.gebites.core.story.runStoryOf
import de.gebites.core.story.seasonRecap
import de.gebites.core.story.takenLandOf
import de.gebites.core.story.visitChange
import de.gebites.core.sync.SyncParts
import de.gebites.core.territory.AGED_BACK_MS
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.LandmarkTrace
import de.gebites.core.territory.MAX_STAMPS
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.ReplayedLog
import de.gebites.core.territory.Territory
import de.gebites.core.territory.World
import de.gebites.core.territory.agedLandOf
import de.gebites.core.territory.agedSinceOf
import de.gebites.core.territory.freshBefore
import de.gebites.core.territory.freshLandOf
import de.gebites.core.validSegmentStarts
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.locationtech.jts.geom.Envelope
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.SQLException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** A call after [GameService.close]: the server is stopping. */
class ClosedException : IllegalStateException("The game is closed")

/** See [GameService.importSlot]. */
data class ImportSlot(
    val id: String,
    val deletedBefore: Boolean,
    val live: Boolean,
)

/** An error the API answers with: HTTP [status] and a stable [code]. */
class ApiException(
    val status: Int,
    val code: String,
    message: String,
) : Exception(message)

private val log = LoggerFactory.getLogger(GameService::class.java)

private const val PICTURES_DECODED_AT_ONCE = 2

/** New landmark pictures one player may send at once; a device sends one after the other. */
private const val UPLOADS_AT_ONCE = 2

/** How long an upload waits for its turn to be decoded before it is answered 503 `busy`. */
private const val DECODE_WAIT_MS = 30_000L

private const val DAY_MS = 24 * 60 * 60 * 1000L

private val pointsSerializer = ListSerializer(TrackPoint.serializer())
internal val coordsSerializer =
    ListSerializer(ListSerializer(ListSerializer(ListSerializer(Double.serializer()))))

/**
 * The truth of the shared world, in memory: players, the claim log, the link events and the [World] replayed from
 * them at start (and again after each link event). The database is written first, then memory. Every method holds one
 * lock, except the loop detection of an upload.
 *
 * Joint runs: an upload's claim is matched under the lock against other players' claims of the last
 * [JointMatcher.CLAIM_WINDOW_MS] (see [findJoint]), so two partners uploading at once always see each other.
 *
 * A claim, a link event and an approval are worked out before they are committed, on another world than the one in
 * use, so what cannot be applied is never stored: memory and database stay the same, and a restart replays all of it.
 *
 * Closing a run by hand (rule 21, [closeRun]) adds a second claim to a run, marked [ClaimDto.closing]: [claimByRun]
 * holds the runs' own claims, [closeByRun] their closing claims.
 *
 * Landmarks: players propose them and vote on the proposals ([proposeLandmark], [voteLandmark]); an approval
 * changes the scores, but no land. Who held the landmark is worked out from the proposal on, away from the lock
 * ([LandmarkTrace]), and [approve] puts it into the world (null: only a replay can).
 *
 * With a [snapshotFile] the world as it was some claims ago is kept there ([ReplayedLog.snapshot]), so a start only
 * replays the claims since. It can go any time: without it, or when it is of another log, all of it is replayed.
 *
 * [replay] builds the world from claims, link events and approved landmarks, given the log replayed before them if any
 * ([ReplayedLog.replayed], so a link event replays only from the claim it is about; tests inject failures).
 *
 * Devices (concept rules 22 to 25): every token is a device ([TokenRow]); a signed-in device makes a pairing code
 * ([createPairing]) another device joins with ([pair]), and any device signs any other of its player out
 * ([revokeDevice]).
 *
 * Neither the app nor the web app replays the log: [mapView] and [myView] hand it the world worked out here, tagged with an ETag
 * from [viewVersion] (bumped by every change those answers show), so an unchanged answer is not computed again. The
 * stories ([landStoryView], [playerView], [runView], [historyView], [historyFrame], [standingsGraph]) come from core's
 * `story` package, outside the lock, over a copy of the same world with its history ([storyState]).
 */
class GameService(
    private val store: Store,
    private val inviteCode: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val replay: (List<ClaimDto>, List<LinkEventDto>, List<LandmarkPoint>, ReplayedLog?) -> ReplayedLog =
        { c, l, m, before -> before?.replayed(c, l, m) ?: ReplayedLog.of(c, l, m) },
    private val approve: (ReplayedLog, LandmarkPoint, LandmarkTrace) -> ReplayedLog? = ReplayedLog::approved,
    private val snapshotFile: File? = null,
    private val specialAwards: Map<Season, SpecialAward> = emptyMap(),
) : AutoCloseable {
    private val lock = ReentrantLock()
    private val inviteLimits = InviteLimits(clock)

    /** Wrong pairing codes, limited like wrong invite codes but counted apart, so guessing one blocks not the other. */
    private val pairingLimits = InviteLimits(clock)
    private val random = SecureRandom()
    private val players = LinkedHashMap<String, PlayerRow>()

    /** Tokens (devices) by their hash; a player can hold several. */
    private val byTokenHash = HashMap<String, TokenRow>()

    /** Pairing codes by their hash, used ones included until their retries can no longer come (see [pair]). */
    private val pairings = HashMap<String, Pairing>()

    /** Players allowed to register again on another phone, until when (see [handOver]). */
    private val handovers = HashMap<String, Handover>()
    private val claims = ArrayList<ClaimDto>()

    /** The run's own claim (the one its upload made) by run id. */
    private val claimByRun = HashMap<String, ClaimDto>()

    /** The closing claim (rule 21) by run id, for runs closed by hand. */
    private val closeByRun = HashMap<String, ClaimDto>()

    /** For tests: runs in [closeRun] between its two lock sections, where another call may come in. */
    internal var betweenCloseLocks: () -> Unit = {}

    private val links = ArrayList<LinkEventDto>()

    /** Join requests by id, oldest first. */
    private val requests = LinkedHashMap<String, JoinRequestRow>()

    /** Landmarks by id, oldest proposal first, expired ones included. */
    private val landmarks = LinkedHashMap<String, LandmarkDto>()

    /**
     * The reactions to landmark pictures (rule 47) by the picture's id, each list the oldest first, those taken back too;
     * under [lock].
     */
    private val reactions = HashMap<String, List<PhotoReactionDto>>()

    /**
     * Bumped by every change of [reactions], for the tag of [reactions]. Apart from [viewVersion]: no other answer shows
     * them, so a reaction does not make every device fetch the map again.
     */
    private var reactionVersion = 0L

    /** The landmark pictures decoded at once ([setLandmarkPhoto]), so many uploads together cannot fill the heap. */
    private val pictureDecoding = java.util.concurrent.Semaphore(PICTURES_DECODED_AT_ONCE)

    /** New landmark pictures each player is sending now (being decoded), by player id; under [lock]. */
    private val uploadsInFlight = HashMap<String, Int>()
    private var replayed: ReplayedLog

    /** Who held the pending landmarks ([LandmarkTrace]), by id; what is missing or old is made up for on approval. */
    private val traces = ConcurrentHashMap<String, LandmarkTrace>()

    /** One [trace] at a time, so a vote waits for the one under way instead of doing it again. Never under [lock]. */
    private val tracing = Any()
    private val tracer = background("landmarks")

    /** Writes [snapshotFile]. */
    private val saver = background("snapshot")

    /** The world last written to [snapshotFile], or read from it; only on [saver] once the server started. */
    private var saved: World? = null

    /** The world as it is now; under [lock]. */
    private val world: World get() = replayed.world

    /** How many claims the last replay applied (at the start, or for a link event or an approval), for tests. */
    internal val claimsReplayed: Int get() = lock.withLock { replayed.appliedClaims }

    /** Bumped by every change the web app's views show ([mapView], [myView]); part of their ETags. */
    private var viewVersion = 0L

    /**
     * Told after every change of the game (a run, a deletion, a link event, a join request, a landmark proposal or
     * vote, a reaction), under the lock: it must return at once (the pushes only schedule a look, see [PushService]).
     */
    @Volatile
    var onChange: () -> Unit = {}

    /** A change the web app's views show: their tags change, and [onChange] is told. Call under the lock. */
    private fun bumpView() {
        viewVersion++
        changed()
    }

    /** Tells [onChange], whose failures are logged and never undo a change. */
    private fun changed() {
        try {
            onChange()
        } catch (e: RuntimeException) {
            log.error("A change listener failed", e)
        }
    }

    /** Tells this start of the server from earlier ones, so an ETag from before a restart never matches. */
    private val bootId = newToken()

    /**
     * The simplified lines of stored runs by run id ([trackLines]), for [mapView], the [TRACK_LINES_CACHE] used last;
     * a run's track never changes.
     */
    private val trackLinesByRun =
        object : LinkedHashMap<String, List<List<List<Double>>>>(TRACK_LINES_CACHE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<List<List<Double>>>>) =
                size > TRACK_LINES_CACHE
        }

    /**
     * Serializes making the stories' state ([storyState]); guards [story], [frames] and [frameChars]. Never taken
     * under [lock] (the other way round is fine).
     */
    private val storyLock = Any()

    /** What [runLengths] worked out, by final season; guards itself, never taken under [lock]. */
    private val lengthsBySeason = HashMap<Season, List<RunLength>>()

    /** The world as the stories read it ([storyState]), by the key of the log it is of. */
    @Volatile
    private var story: Pair<String, ClaimState>? = null

    /** The land of history frames as JSON ([frameLand]) by claim count, of [story]: the [FRAME_CACHE] used last. */
    private val frames = LinkedHashMap<Int, String>(FRAME_CACHE, 0.75f, true)

    /** The characters [frames] hold, at most [FRAME_CHARS] (about as many bytes). */
    private var frameChars = 0L

    /** What stored runs and their tracks tell ([RunFacts]) by run id, the [RUN_FACTS_CACHE] used last. */
    private val runFacts =
        object : LinkedHashMap<String, RunFacts>(RUN_FACTS_CACHE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RunFacts>) = size > RUN_FACTS_CACHE
        }

    /**
     * The loops of runs' playback ([playbackLandsOf]), by run id, the log's newest claim and link event and the seqs of the run's
     * counted claims (a run's track never changes; a closing by hand, a claim that stops counting or any new claim
     * changes the key; a link event or an approval empties it), the [PLAYBACK_CACHE] used last.
     */
    private val playbackLands =
        object : LinkedHashMap<String, List<PlaybackLand>>(PLAYBACK_CACHE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<PlaybackLand>>) =
                size > PLAYBACK_CACHE
        }

    /** Match tracks of recent claims by run id, so matching rarely reads tracks from the database. */
    private val tracks =
        object : LinkedHashMap<String, MatchTrack?>(TRACK_CACHE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MatchTrack?>) = size > TRACK_CACHE
        }

    init {
        val started = System.nanoTime()
        store.loadPlayers().forEach { players[it.id] = it }
        store.loadTokens().forEach { byTokenHash[it.tokenHash] = it }
        store.loadHandovers().forEach { handovers[it.playerId] = it }
        store.loadPairings().forEach { pairings[it.codeHash] = it }
        store.loadClaims().map(::claimDto).forEach { dto ->
            claims += dto
            byRun(dto)[dto.runId] = dto
        }
        links += store.loadLinkEvents()
        store.loadJoinRequests().forEach { requests[it.id] = it }
        store.loadLandmarks().forEach { landmarks[it.id] = it }
        reactions += store.loadReactions()
        replayed =
            restored() ?: try {
                replay(claims, links, scored(), null)
            } catch (e: RuntimeException) {
                throw UnreadableDataException(replayFailure(e), e)
            }
        saveSoon()
        landmarks.keys.forEach(::traceSoon)
        log.info(
            "Replayed {} of {} claims and {} link events of {} players in {} ms",
            replayed.appliedClaims,
            claims.size,
            links.size,
            players.size,
            (System.nanoTime() - started) / 1_000_000,
        )
    }

    /** The log from [snapshotFile] and the claims since; null when there is none or it is of another log. */
    private fun restored(): ReplayedLog? {
        val file = snapshotFile?.takeIf { it.isFile } ?: return null
        return try {
            ReplayedLog
                .restored(file.readBytes(), claims, links, scored()) { log.info("{} is not used: {}", file.name, it) }
                ?.also {
                    // Still the oldest copy, or the claims since were enough to need another one written
                    if (it.copySizes.first() == claims.size - it.appliedClaims) saved = it.oldest
                }
        } catch (e: IOException) {
            log.warn("{} cannot be read; replaying all claims", file, e)
            null
        } catch (e: RuntimeException) {
            // The replay from the start says which claim it is
            log.warn("The claims after {} cannot be applied; replaying all of them", file.name, e)
            null
        }
    }

    /** Writes [snapshotFile] in the background when another world is the one to keep. After every change of the log. */
    private fun saveSoon() {
        if (snapshotFile != null) inBackground(saver) { save(snapshotFile) }
    }

    private fun save(file: File) {
        val (oldest, encode) =
            lock.withLock {
                val oldest = replayed.oldest ?: return
                if (oldest === saved) return
                oldest to (replayed.snapshot(links, scored()) ?: return)
            }
        val started = System.nanoTime()
        val bytes = encode()
        // Whole or not at all, and like the database for the server's user only
        val next = File(file.path + ".new")
        try {
            next.delete()
            val free = file.absoluteFile.parentFile.usableSpace
            if (free < 2L * bytes.size) throw IOException("Only ${free / 1024} KB free for ${bytes.size / 1024} KB")
            Files.createFile(next.toPath(), PosixFilePermissions.asFileAttribute(OWNER_ONLY))
            FileOutputStream(next).use {
                it.write(bytes)
                it.fd.sync()
            }
            Files.move(
                next.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            saved = oldest
            log.info(
                "Wrote {}: {} KB in {} ms",
                file.name,
                bytes.size / 1024,
                (System.nanoTime() - started) / 1_000_000,
            )
        } catch (e: IOException) {
            log.warn("{} cannot be written; the next start replays more", file, e)
        } finally {
            // On a full disk the part written would take the room the database needs
            next.delete()
        }
    }

    /** Works out in the background who held landmark [id], if it is pending: the approval then takes no time. */
    private fun traceSoon(id: String) {
        if (landmarks[id]?.let { it.stateAt(clock()).state == LandmarkState.PENDING } == true) {
            inBackground(tracer) { trace(id) }
        }
    }

    /** Brings the trace of landmark [id] up to the log as it is now. Not under [lock]. */
    private fun trace(id: String) {
        synchronized(tracing) {
            val (l, history) =
                lock.withLock {
                    val now = clock()
                    traces.keys.removeIf { landmarks[it]?.stateAt(now)?.state != LandmarkState.PENDING }
                    val l = landmarks[id] ?: return
                    if (l.stateAt(now).state != LandmarkState.PENDING) return
                    l to world.history()
                }
            traces[id] = LandmarkTrace.of(history, l.lon, l.lat, traces[id])
        }
    }

    private fun background(name: String): ExecutorService =
        Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }

    /** Runs [work] on [executor]; a failure is logged, as nothing waits for it. Ignored once closed. */
    private fun inBackground(
        executor: ExecutorService,
        work: () -> Unit,
    ) {
        try {
            executor.execute {
                try {
                    work()
                } catch (e: RuntimeException) {
                    log.warn("Background work failed", e)
                }
            }
        } catch (_: RejectedExecutionException) {
            // Closing
        }
    }

    /**
     * Stores a claim with [insert], which returns its seq (null: the run claims nothing), and applies it as [claim]
     * makes it of the seq: both or neither. A claim that cannot be worked out is answered 503 `claim_failed`: nothing is
     * wrong with the run, only with its land beside the land there is now, so the phone keeps it and sends it again
     * later (waiting longer each time). Call under the lock; the caller adds the claim to [claims].
     */
    private fun <T : Long?> claiming(
        insert: () -> T,
        claim: (Long) -> ClaimDto,
    ): Triple<T, ClaimDto?, ClaimEffect?> {
        val (seq, dto, next) =
            store.transaction {
                val seq = insert()
                val dto = seq?.let(claim)
                val next =
                    try {
                        dto?.let(replayed::with)
                    } catch (e: RuntimeException) {
                        log.error("The claim of run {} cannot be applied; not stored", dto?.runId, e)
                        throw ApiException(
                            503,
                            RunRefusals.CLAIM_FAILED,
                            "The land of this run cannot be worked out now",
                        )
                    }
                Triple(seq, dto, next)
            }
        if (dto == null || next == null) return Triple(seq, null, null)
        replayed = next.first
        claims += dto
        saveSoon()
        return Triple(seq, dto, checkNotNull(next.second) { "new claim $seq is retracted" })
    }

    /**
     * Where the start's replay failed: the claim ending the shortest prefix of the log whose replay fails (replay
     * applies claims in seq order, so every longer prefix fails too). Only called when the start fails.
     */
    private fun replayFailure(e: RuntimeException): String {
        // A prefix of length lo replays, one of length hi does not
        var lo = 0
        var hi = claims.size
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            val fails =
                try {
                    replay(claims.subList(0, mid), links, scored(), null)
                    false
                } catch (_: RuntimeException) {
                    true
                }
            if (fails) hi = mid else lo = mid
        }
        val claim =
            claims.getOrNull(hi - 1)
                ?: return "Replaying ${links.size} link events without claims fails: ${e.message}"
        val what = if (claim.closing) "closing claim" else "claim"
        return "Replay fails at $what seq ${claim.seq} (run ${claim.runId}, player ${claim.playerId}): ${e.message}"
    }

    /** Where [claim] is kept by its run: [closeByRun] for a closing claim, else [claimByRun]. */
    private fun byRun(claim: ClaimDto): HashMap<String, ClaimDto> = if (claim.closing) closeByRun else claimByRun

    /**
     * Registers a player. [remote] (the client address) counts wrong invite codes ([InviteLimits]): too many are 429
     * `rate_limited`. A repeat with the same registration id (a canonical UUID), name and colour within
     * [REGISTRATION_REPEAT_MS] of the first returns that player with an additional token; earlier tokens stay valid.
     *
     * Instead of the invite code, a handover code (`admin handover`) with its player's name gets that existing player
     * with a new token, once ([handOver]). A handover code with another name counts as a wrong code.
     */
    fun register(
        req: RegisterRequest,
        remote: String = "",
    ): RegisterResponse {
        val isInvite = MessageDigest.isEqual(req.inviteCode.toByteArray(), inviteCode.toByteArray())
        val handover = if (isInvite) null else lock.withLock { handoverFor(req, clock()) }
        val wrongCode = !isInvite && handover == null
        if (!inviteLimits.attempt(remote, failed = wrongCode)) {
            throw ApiException(429, "rate_limited", "Too many wrong invite codes, try again later")
        }
        if (wrongCode) throw ApiException(403, "bad_invite", "Wrong invite code")
        val label = deviceLabel(req.deviceLabel)
        if (handover != null) {
            val token = newToken()
            return lock.withLock {
                val now = clock()
                val player = players[handover.playerId]
                // Used or replaced meanwhile
                if (player == null || handovers[player.id] != handover || now > handover.untilMs) {
                    throw ApiException(403, "bad_invite", "Wrong invite code")
                }
                handOver(player, token, label, now)
            }
        }
        val name = normalizeName(req.name) ?: throw ApiException(400, "bad_name", "Name must be 1 to 16 characters")
        if (req.colorIndex !in PlayerPalette.colors.indices) throw ApiException(400, "bad_color", "No such colour")
        val registrationHash =
            req.registrationId?.let { id ->
                if (!isCanonicalUuid(id)) throw ApiException(400, "bad_json", "The registration id is no UUID")
                sha256(id)
            }
        val token = newToken()
        return lock.withLock {
            val now = clock()
            val key = nameKey(name)
            val earlier = registrationHash?.let { h -> players.values.firstOrNull { it.registrationHash == h } }
            if (earlier != null) {
                val same = nameKey(earlier.name) == key && earlier.colorIndex == req.colorIndex
                if (same && now - earlier.createdAtMs <= REGISTRATION_REPEAT_MS) {
                    return@withLock addToken(earlier, token, label, now)
                }
                // Too late: an ordinary registration, which then meets its name
                if (!same) {
                    throw ApiException(409, "registration_conflict", "This registration id is used already")
                }
            }
            if (players.values.any { nameKey(it.name) == key }) throw nameTaken()
            val row = PlayerRow(UUID.randomUUID().toString(), name, req.colorIndex, now, registrationHash)
            val tokenRow = newTokenRow(token, row.id, label, now)
            try {
                store.insertPlayer(row, tokenRow)
            } catch (e: SQLException) {
                // The in-memory checks above make this a backstop only
                val message = e.message.orEmpty()
                when {
                    "UNIQUE" !in message -> throw e
                    "registration_hash" in message -> throw ApiException(409, "registration_conflict", "Used id")
                    else -> throw nameTaken()
                }
            }
            players[row.id] = row
            byTokenHash[tokenRow.tokenHash] = tokenRow
            bumpView()
            log.info("Registered {} with colour {}", row.name, row.colorIndex)
            RegisterResponse(row.toDto(), token, row.createdAtMs)
        }
    }

    /**
     * A retried registration (the response got lost, or requests arrived out of order): the same player gets another
     * token. Earlier tokens stay valid, so a late original cannot lock out the token the phone saved.
     */
    private fun addToken(
        player: PlayerRow,
        token: String,
        label: String,
        now: Long,
    ): RegisterResponse {
        val row = newTokenRow(token, player.id, label, now)
        store.insertToken(row)
        byTokenHash[row.tokenHash] = row
        log.info("Registration of {} repeated, another token issued", player.name)
        return RegisterResponse(player.toDto(), token, player.createdAtMs)
    }

    /**
     * The open handover whose code is [req]'s invite code (trimmed) and whose player has [req]'s name, or null. Call
     * under the lock.
     */
    private fun handoverFor(
        req: RegisterRequest,
        now: Long,
    ): Handover? {
        if (handovers.isEmpty()) return null
        val key = normalizeName(req.name)?.let(::nameKey) ?: return null
        val hash = sha256(req.inviteCode.trim()).toByteArray()
        return handovers.values.firstOrNull { h ->
            MessageDigest.isEqual(h.codeHash.toByteArray(), hash) &&
                now <= h.untilMs &&
                players[h.playerId]?.let { nameKey(it.name) == key } == true
        }
    }

    /**
     * The admin allowed [player] onto another phone (`admin handover`): this registration with the player's name and
     * the handover code gets the player with a new token, once. Earlier tokens stay valid (`admin revoke-tokens` ends
     * them).
     */
    private fun handOver(
        player: PlayerRow,
        token: String,
        label: String,
        now: Long,
    ): RegisterResponse {
        val row = newTokenRow(token, player.id, label, now)
        store.completeHandover(row)
        handovers.remove(player.id)
        byTokenHash[row.tokenHash] = row
        log.info("{} registered on another phone (handover), another token issued", player.name)
        return RegisterResponse(player.toDto(), token, player.createdAtMs)
    }

    /** Sets [player]'s colour; colours may repeat. The same colour again changes nothing. */
    fun changeColor(
        player: PlayerRow,
        colorIndex: Int,
    ): PlayerDto {
        if (colorIndex !in PlayerPalette.colors.indices) throw ApiException(400, "bad_color", "No such colour")
        return lock.withLock {
            val current = players[player.id] ?: throw ApiException(401, "unauthorized", "Unknown player")
            if (current.colorIndex != colorIndex) {
                store.updateColor(current.id, colorIndex)
                players[current.id] = current.copy(colorIndex = colorIndex)
                bumpView()
                log.info("{} changed colour to {}", current.name, colorIndex)
            }
            players.getValue(current.id).toDto()
        }
    }

    /** The players [player] follows (rule 45). */
    fun follows(player: PlayerRow): FollowsDto = withStore { it.followsOf(player.id) }

    private fun Store.followsOf(playerId: String) = FollowsDto(loadFollows(playerId), followsNewPlayers(playerId))

    /** [player] follows another player, or no longer (rule 45); the answer is everyone they follow then. */
    fun setFollow(
        player: PlayerRow,
        change: FollowChange,
    ): FollowsDto =
        lock.withLock {
            ensureOpen()
            if (change.playerId == player.id) throw ApiException(400, FollowErrors.OWN_PLAYER, "That is you")
            if (change.playerId !in players) throw ApiException(404, FollowErrors.NO_PLAYER, "No such player")
            if (change.follow) {
                store.insertFollow(player.id, change.playerId, clock())
            } else {
                store.deleteFollow(player.id, change.playerId)
            }
            store.followsOf(player.id)
        }

    /** [player] follows all other players there are now, or none of them (rule 45). */
    fun followEveryone(
        player: PlayerRow,
        follow: Boolean,
    ): FollowsDto =
        lock.withLock {
            ensureOpen()
            if (follow) store.followEveryone(player.id, clock()) else store.followNobody(player.id)
            store.followsOf(player.id)
        }

    /** [player] follows whoever joins from now on, or no longer (rule 45); whom they follow already stays. */
    fun followNewPlayers(
        player: PlayerRow,
        follow: Boolean,
    ): FollowsDto =
        lock.withLock {
            ensureOpen()
            store.setFollowsNewPlayers(player.id, follow)
            store.followsOf(player.id)
        }

    /** How many players use each palette colour, by palette index. */
    fun colorUsage(): ColorUsageDto =
        lock.withLock {
            val counts = players.values.groupingBy { it.colorIndex }.eachCount()
            ColorUsageDto(PlayerPalette.colors.indices.map { counts[it] ?: 0 })
        }

    /** Every player, oldest first. */
    fun players(): List<PlayerDto> = lock.withLock { players.values.map { it.toDto() } }

    /** The player holding [token], or null; see [authenticateDevice]. */
    fun authenticate(token: String): PlayerRow? = authenticateDevice(token)?.player

    /**
     * The player and device holding [token], or null. Notes when the device was last used, written at most every
     * [LAST_SEEN_EVERY_MS] per device, so nearly every call stays without database access.
     */
    fun authenticateDevice(token: String): Caller? =
        lock.withLock {
            val row = byTokenHash[sha256(token)] ?: return@withLock null
            val player = players[row.playerId] ?: return@withLock null
            val now = clock()
            val seen = row.lastSeenAtMs
            if (seen == null || now - seen >= LAST_SEEN_EVERY_MS) {
                // Memory first: a failed write is not tried again with every request, only after the next interval
                byTokenHash[row.tokenHash] = row.copy(lastSeenAtMs = now)
                try {
                    store.touchToken(row.tokenHash, now)
                } catch (e: SQLException) {
                    log.warn("Could not note when device {} was last seen", row.id, e)
                }
            }
            Caller(player, row.id)
        }

    /**
     * A new one-time pairing code for another device to join as [caller]'s player (concept rule 23), valid
     * [DeviceLimits.PAIRING_VALID_MS], once. Only its SHA-256 is kept. A player has at most [MAX_OPEN_PAIRINGS] open
     * codes: a new one beyond that drops the oldest. Stale codes are dropped on the way.
     */
    fun createPairing(caller: Caller): PairingCodeDto =
        lock.withLock {
            val now = clock()
            val player = players[caller.player.id] ?: throw ApiException(401, "unauthorized", "Unknown player")
            // Signed out since it was authenticated
            if (byTokenHash.values.none { it.id == caller.deviceId }) {
                throw ApiException(401, "unauthorized", "Unknown token")
            }
            val stale = pairings.values.filter { now > retryUntil(it) }.map { it.codeHash }
            val open =
                pairings.values
                    .filter { it.playerId == player.id && it.usedAtMs == null && now <= it.untilMs }
                    .sortedBy { it.untilMs }
            val drop = stale + open.take(maxOf(0, open.size - MAX_OPEN_PAIRINGS + 1)).map { it.codeHash }
            var code: String
            do {
                code = oneTimeCode(random, DeviceLimits.PAIRING_CODE_LENGTH)
            } while (sha256(code) in pairings)
            val pairing = Pairing(sha256(code), player.id, caller.deviceId, now + DeviceLimits.PAIRING_VALID_MS)
            store.insertPairing(pairing, drop)
            drop.forEach(pairings::remove)
            pairings[pairing.codeHash] = pairing
            log.info("{} asked for a pairing code", player.name)
            PairingCodeDto(code, pairing.untilMs)
        }

    /**
     * Another device joins as the player of the pairing code in [req] (concept rule 23), with a token of its own. A
     * wrong, used or expired code is 403 `bad_code` and counts as a wrong invite code from [remote] ([InviteLimits]):
     * too many are 429 `rate_limited`. A repeat with the pairing id that used the code, within
     * [DeviceLimits.PAIRING_VALID_MS] of its use, gets the same player with another token.
     */
    fun pair(
        req: PairRequest,
        remote: String = "",
    ): RegisterResponse {
        val pairingHash =
            req.pairingId?.let { id ->
                if (!isCanonicalUuid(id)) throw ApiException(400, "bad_json", "The pairing id is no UUID")
                sha256(id)
            }
        val codeHash = normalizePairingCode(req.code)?.let(::sha256)
        val label = deviceLabel(req.label)
        val token = newToken()
        return lock.withLock {
            val now = clock()
            val pairing = codeHash?.let(pairings::get)
            val player = pairing?.let { players[it.playerId] }
            val usedAt = pairing?.usedAtMs
            val fresh = pairing != null && usedAt == null && now <= pairing.untilMs
            val retry =
                usedAt != null &&
                    pairingHash != null &&
                    pairing?.pairingHash == pairingHash &&
                    now - usedAt <= DeviceLimits.PAIRING_VALID_MS
            val valid = pairing != null && player != null && (fresh || retry)
            if (!pairingLimits.attempt(remote, failed = !valid)) {
                throw ApiException(429, "rate_limited", "Too many wrong codes, try again later")
            }
            if (pairing == null || player == null || !valid) {
                throw ApiException(403, DeviceErrors.BAD_CODE, "Wrong or expired code")
            }
            val row = newTokenRow(token, player.id, label, now)
            if (fresh) {
                store.usePairing(pairing.codeHash, pairingHash, now, row)
                pairings[pairing.codeHash] = pairing.copy(usedAtMs = now, pairingHash = pairingHash)
                log.info("{} added a device with a pairing code", player.name)
            } else {
                store.insertToken(row)
                log.info("Pairing of {} repeated, another token issued", player.name)
            }
            byTokenHash[row.tokenHash] = row
            RegisterResponse(player.toDto(), token, player.createdAtMs)
        }
    }

    /**
     * [caller]'s devices: the asking one first (marked current), then the others by when they were last used (or
     * joined, if never seen), newest first.
     */
    fun devices(caller: Caller): List<DeviceDto> = lock.withLock { devicesOf(caller) }

    /**
     * Signs [caller]'s device [id] out: its token stops working at once, and its open pairing codes are dropped. The
     * caller's own device works too (sign out). The answer is the remaining devices; 404 `no_device` for an id that is
     * not one of the caller's.
     */
    fun revokeDevice(
        caller: Caller,
        id: String,
    ): List<DeviceDto> =
        lock.withLock {
            // Signed out since it was authenticated: it may not sign others out any more
            if (byTokenHash.values.none { it.id == caller.deviceId }) {
                throw ApiException(401, "unauthorized", "Unknown token")
            }
            val row =
                byTokenHash.values.firstOrNull { it.id == id && it.playerId == caller.player.id }
                    ?: throw ApiException(404, DeviceErrors.NO_DEVICE, "No such device")
            store.transaction {
                store.deleteToken(row.tokenHash)
                // A device that joined with a code and is signed out must not come back through the retry rule
                store.endPairingRetries(caller.player.id)
            }
            byTokenHash.remove(row.tokenHash)
            pairings.values.removeAll { it.deviceId == row.id && it.usedAtMs == null }
            pairings.replaceAll { _, p ->
                if (p.playerId == caller.player.id && p.usedAtMs != null) p.copy(pairingHash = null) else p
            }
            log.info("{} signed a device out", caller.player.name)
            devicesOf(caller)
        }

    private fun devicesOf(caller: Caller): List<DeviceDto> =
        byTokenHash.values
            .filter { it.playerId == caller.player.id }
            .sortedWith(
                compareByDescending<TokenRow> { it.id == caller.deviceId }
                    .thenByDescending { it.lastSeenAtMs ?: it.createdAtMs }
                    .thenByDescending { it.createdAtMs }
                    .thenBy { it.id },
            ).map { DeviceDto(it.id, it.label, it.createdAtMs, it.lastSeenAtMs, it.id == caller.deviceId) }

    /** Until when [p] matters: an open code until it expires, a used one while its device may retry. */
    private fun retryUntil(p: Pairing): Long = maxOf(p.untilMs, (p.usedAtMs ?: 0L) + DeviceLimits.PAIRING_VALID_MS)

    /** A new device's token row, seen now. */
    private fun newTokenRow(
        token: String,
        playerId: String,
        label: String,
        now: Long,
    ): TokenRow = TokenRow(sha256(token), playerId, now, newDeviceId(), label, now)

    /** A device id unlike every other: [Store.DEVICE_ID_BYTES] random bytes as hex. */
    private fun newDeviceId(): String {
        while (true) {
            val bytes = ByteArray(Store.DEVICE_ID_BYTES).also(random::nextBytes)
            val id = bytes.joinToString("") { "%02x".format(it) }
            if (byTokenHash.values.none { it.id == id }) return id
        }
    }

    /**
     * Stores [req] as [player]'s run and claims the land of its loops. Idempotent on the run id: a repeated upload
     * returns the stored result (marked `deleted` once the player deleted it); another player's run with that id is a
     * conflict. An imported run must have ended less than 7 days before, by the server's clock (rule 8), else 422
     * `stale_import`; this is checked after the idempotency branch, so a retry of an import accepted earlier still gets
     * its stored result. [source] is kept with the run when the server fetched it itself (`garmin`, `polar`), never
     * taken from the wire.
     */
    fun upload(
        player: PlayerRow,
        req: RunUpload,
        source: String? = null,
    ): UploadResult {
        validate(req)
        lock.withLock { existing(player, req.id)?.let { return it } }
        checkFresh(req)
        // CPU only, outside the lock
        val started = System.nanoTime()
        val loops = LoopDetector.detect(req.points, req.segmentStarts)
        val land = LoopDetector.claimGeometry(loops)
        val loopCount = LoopCount.of(loops, land)
        // Without land wide enough to claim (rule 2) the run closed no loop
        val geometry = land.takeUnless { it.isEmpty }
        val coords = geometry?.let(GeoCodec::toCoords)
        // The same parse the world and the phones run: a claim they would refuse is refused here, before it is stored
        coords?.let {
            try {
                GeoCodec.fromCoords(it)
            } catch (e: IllegalArgumentException) {
                throw ApiException(400, "bad_run", "The run's land is too complex: ${e.message}")
            }
        }
        val trackJson = GebitesJson.encodeToString(pointsSerializer, req.points)
        val track = coords?.let { MatchTrack.of(req.points, req.segmentStarts) }
        return lock.withLock {
            ensureOpen()
            // The same id may have arrived meanwhile
            existing(player, req.id)?.let { return it }
            checkFresh(req)
            val now = clock()
            val matchStarted = System.nanoTime()
            val joint = if (coords != null && track != null) findJoint(player, track, now) else null
            val matchMs = (System.nanoTime() - matchStarted) / 1_000_000
            val run =
                RunRow(
                    req.id,
                    player.id,
                    req.startedAtMs,
                    req.endedAtMs,
                    now,
                    req.imported,
                    loopCount,
                    trackJson,
                    req.segmentStarts,
                    source,
                )
            val claimInsert = coords?.let { ClaimInsert(now, encode(it), joint?.root, joint?.kind) }
            val (seq, dto, effect) =
                claiming({ store.insertRun(run, claimInsert) }) {
                    ClaimDto(
                        it,
                        player.id,
                        req.id,
                        now,
                        checkNotNull(coords),
                        joint?.root,
                        joint?.kind,
                        runEndedAtMs = req.endedAtMs,
                    )
                }
            bumpView()
            if (seq != null) tracks[req.id] = track
            val result =
                if (dto == null || effect == null) {
                    UploadResult(req.id, loopCount, acceptedAtMs = now)
                } else {
                    claimByRun[dto.runId] = dto
                    result(req.id, loopCount, dto, effect)
                }
            log.info(
                "Run from {}: {} loops, seq {}, joint with {} ({}), {} ms, matching {} ms",
                player.name,
                loops.size,
                seq,
                joint?.root,
                joint?.kind,
                (System.nanoTime() - started) / 1_000_000,
                matchMs,
            )
            result
        }
    }

    /** Claim [seq] with its land, for the outline of a run; 404 `no_claim` when there is none or its run was deleted. */
    fun claim(seq: Long): ClaimDto =
        lock.withLock {
            val i = claims.binarySearchBy(seq) { it.seq }
            claims.getOrNull(i)?.takeIf { !it.retracted && !world.isRetracted(seq) }
                ?: throw ApiException(404, "no_claim", "No such claim")
        }

    /**
     * "We didn't run together": voids the link of the joint claim [claimSeq], so it counts as solo from the start
     * (the later claim wins the overlap again) and the world is replayed. Any player of the claim's group may void
     * it within [ApiLimits.DISPUTE_WINDOW_MS] of the link and until the claim's season is final ([DisputeWindow]).
     * Idempotent: a claim voided already returns its event.
     * 404 `no_claim`, 409 `not_joint` (the claim is solo), 403 `not_member`, 409 `dispute_closed`.
     */
    fun voidLink(
        player: PlayerRow,
        claimSeq: Long,
    ): LinkEventDto =
        lock.withLock {
            val claim = world.claim(claimSeq) ?: throw ApiException(404, "no_claim", "No such claim")
            if (!world.isJoint(claim.seq)) {
                val last = links.lastOrNull { it.claimSeq == claim.seq }
                if (last?.kind == LinkEvents.VOID) return@withLock last
                throw ApiException(409, "not_joint", "This run is not shared")
            }
            val root = world.rootOf(claim.seq)
            if (player.id !in world.groupPlayers(root)) {
                throw ApiException(403, "not_member", "Only the runners who share this land can say so")
            }
            val now = clock()
            if (!Season.isOpenFor(claim.acceptedAtMs, now)) {
                throw ApiException(409, "dispute_closed", "The season of this run is final")
            }
            val linkedAt = world.linkedAt(claim.seq) ?: claim.acceptedAtMs
            if (!DisputeWindow.isOpen(linkedAt, claim.acceptedAtMs, now)) {
                throw ApiException(409, "dispute_closed", "Shared land can only be disputed for 24 hours")
            }
            val event =
                appendLink {
                    val seq = store.insertLinkEvent(LinkEvents.VOID, claim.seq, null, player.id, now)
                    LinkEventDto(seq, LinkEvents.VOID, claim.seq, null, player.id, now)
                }
            log.info("{} voided the link of claim {} (group {})", player.name, claim.seq, root)
            event
        }

    /**
     * Deletes [player]'s run [runId] for good (rule 15): the run is marked deleted, so uploading it again returns
     * `deleted`, and its claim, if it had one, and its closing claim (rule 21), if it was closed by hand, are retracted
     * by `retract` link events, in one transaction. Its track and its claims' land are blanked: `/claims` serves them
     * marked [ClaimDto.retracted] without coordinates. Replay then skips them from the start: the land goes back to
     * whoever held it, points are recomputed, and a group its claim was the root of falls apart (its members count as
     * solo). Open join requests for its claim are closed (a closing claim has none). Allowed within
     * [ApiLimits.DELETE_WINDOW_MS] of the upload and until its season is final ([RunDeletion]). Idempotent: a run
     * deleted already returns the same answer. 404 `no_run` (unknown, or another player's), 409 `delete_closed`.
     */
    fun deleteRun(
        player: PlayerRow,
        runId: String,
    ): DeleteRunResult =
        lock.withLock {
            val run = store.findRunRef(runId)
            if (run == null || run.playerId != player.id) throw ApiException(404, "no_run", "No such run of yours")
            val own = claimByRun[runId]
            val closing = closeByRun[runId]
            run.deletedAtMs?.let { return@withLock DeleteRunResult(runId, it, own?.seq, closing?.seq) }
            val now = clock()
            if (!RunDeletion.isOpen(run.uploadedAtMs, now)) {
                throw ApiException(
                    409,
                    "delete_closed",
                    "Runs can only be deleted for 7 days, until their season is final",
                )
            }
            expireRequests(now)
            val close =
                if (own == null) {
                    emptyList()
                } else {
                    requests.values
                        .filter {
                            it.status == JoinStatus.OPEN && (it.fromClaim == own.seq || it.toClaim == own.seq)
                        }.map { it.id }
                }
            val retract = listOfNotNull(own, closing)
            if (retract.isEmpty()) {
                store.deleteRun(runId, emptyList(), player.id, now, close)
            } else {
                // Nobody gets their land any more: served blank and marked, as after a restart
                val blanks = retract.map { it.copy(coordinates = emptyList(), retracted = true) }
                val indices = retract.map { c -> claims.indexOfFirst { it.seq == c.seq } }
                val next = ArrayList(claims).also { list -> indices.zip(blanks).forEach { (i, b) -> list[i] = b } }
                appendLinks(next) {
                    val seqs = store.deleteRun(runId, retract.map { it.seq }, player.id, now, close)
                    retract.zip(seqs).map { (c, seq) ->
                        LinkEventDto(seq, LinkEvents.RETRACT, c.seq, null, player.id, now)
                    }
                }
                indices.zip(blanks).forEach { (i, b) ->
                    claims[i] = b
                    byRun(b)[runId] = b
                }
            }
            close.forEach { id ->
                requests[id] =
                    requests.getValue(id).copy(status = JoinStatus.EXPIRED, decidedAtMs = now)
            }
            tracks.remove(runId)
            trackLinesByRun.remove(runId)
            bumpView()
            log.info("{} deleted run {} (claim {}, closing claim {})", player.name, runId, own?.seq, closing?.seq)
            DeleteRunResult(runId, now, own?.seq, closing?.seq)
        }

    /**
     * Closes the loop of [player]'s run [runId] by hand (rule 21): as if the run went on in a straight line from its
     * last point back to the first point of its last part ([LoopClosing]). The land that line adds beyond the run's
     * own stored claim becomes a new claim accepted now, marked [ClaimDto.closing] and never joint; the run's own claim
     * stays as it was. Allowed in the window of deleting it ([RunDeletion]). Idempotent: a run closed already returns
     * its closing claim again, also after the window; the rest of the answer is worked out anew (the loop count and the
     * line from the stored track, the numbers from the claim's current effect), so it can differ from the first.
     * 404 [CloseRefusals.NO_RUN] (unknown, or another player's), 409 [CloseRefusals.RUN_DELETED], 409
     * [CloseRefusals.CLOSE_CLOSED] (window over), 422 [CloseRefusals.NOTHING_TO_CLOSE] (it ends at its start, or the
     * line adds under 0.1 ha), 400 [CloseRefusals.BAD_RUN] (the added land is too complex to store).
     *
     * The replay and the geometry run outside the lock (CPU); the checks are repeated under the lock before the insert,
     * so a deletion or another close meanwhile wins.
     */
    fun closeRun(
        player: PlayerRow,
        runId: String,
    ): CloseRunResult {
        val (run, ownCoords, closedAlready) =
            lock.withLock {
                val ref = closableRun(player, runId)
                val done = closeByRun[runId]
                if (done == null) checkCloseWindow(ref)
                Triple(checkNotNull(store.findRun(runId)), claimByRun[runId]?.coordinates, done != null)
            }
        // CPU only, outside the lock
        val points = GebitesJson.decodeFromString(pointsSerializer, run.trackJson)
        val closing = LoopClosing.of(points, run.segmentStarts)
        val coords =
            if (closedAlready) {
                null
            } else {
                val own = ownCoords?.let(GeoCodec::fromCoords) ?: Geo.EMPTY
                // No line (it ends at its start): no closing loops, nothing added
                val added = LoopClosing.addedLand(closing, own)
                if (added.isEmpty) {
                    throw ApiException(422, CloseRefusals.NOTHING_TO_CLOSE, "The line back adds no land")
                }
                GeoCodec.toCoords(added).also {
                    // The same parse the world and the phones run, as for an upload
                    try {
                        GeoCodec.fromCoords(it)
                    } catch (e: IllegalArgumentException) {
                        throw ApiException(400, CloseRefusals.BAD_RUN, "The added land is too complex: ${e.message}")
                    }
                }
            }
        betweenCloseLocks()
        return lock.withLock {
            // Deleted or closed meanwhile
            val ref = closableRun(player, runId)
            closeByRun[runId]?.let { return@withLock closeResult(it, closing) }
            checkCloseWindow(ref)
            val geometry = checkNotNull(coords) { "run $runId lost its closing claim" }
            val now = clock()
            val (seq, dto) =
                claiming({ store.insertClosingClaim(runId, player.id, now, encode(geometry)) }) {
                    ClaimDto(it, player.id, runId, now, geometry, closing = true, runEndedAtMs = run.endedAtMs)
                }
            checkNotNull(dto)
            closeByRun[runId] = dto
            bumpView()
            val result = closeResult(dto, closing)
            log.info(
                "{} closed run {} by hand: seq {}, line {} m, {} m²",
                player.name,
                runId,
                seq,
                result.lineM.toLong(),
                result.claimM2.toLong(),
            )
            result
        }
    }

    /** [player]'s run [runId], not deleted; else 404 `no_run` or 409 `run_deleted`. Call under the lock. */
    private fun closableRun(
        player: PlayerRow,
        runId: String,
    ): RunRef {
        val run = store.findRunRef(runId)
        if (run == null || run.playerId != player.id) {
            throw ApiException(404, CloseRefusals.NO_RUN, "No such run of yours")
        }
        if (run.deletedAtMs != null) throw ApiException(409, CloseRefusals.RUN_DELETED, "The run was deleted")
        return run
    }

    /** 409 `close_closed` once [run] can no longer be closed (the window of deleting it). */
    private fun checkCloseWindow(run: RunRef) {
        if (!RunDeletion.isOpen(run.uploadedAtMs, clock())) {
            throw ApiException(
                409,
                CloseRefusals.CLOSE_CLOSED,
                "Runs can only be closed for 7 days, until their season is final",
            )
        }
    }

    /** The answer for the closing claim [claim], with the loops and the line of [closing]. Call under the lock. */
    private fun closeResult(
        claim: ClaimDto,
        closing: RunClosing,
    ): CloseRunResult {
        val effect = world.effects.getValue(claim.seq)
        return CloseRunResult(
            runId = claim.runId,
            claim = claim,
            loops = closing.closingLoopCount,
            lineM = closing.line?.lengthM ?: 0.0,
            claimM2 = effect.claimM2,
            gainedM2 = effect.gainedM2,
            takenFrom = effect.takenFrom,
            acceptedAtMs = claim.acceptedAtMs,
        )
    }

    /**
     * The track of run [runId], any player's (everybody sees everything), with the line back when it was closed by
     * hand (rule 21). 404 `no_run` for an unknown run and a deleted one: its track is blanked, as if never run. The
     * line comes from a replay of the track ([LoopClosing], as when it was closed), outside the lock.
     */
    fun runTrack(runId: String): RunTrackDto {
        val (run, closed) =
            lock.withLock {
                val ref = store.findRunRef(runId)
                if (ref == null || ref.deletedAtMs != null) throw ApiException(404, "no_run", "No such run")
                checkNotNull(store.findRun(runId)) to (closeByRun[runId]?.retracted == false)
            }
        val points = GebitesJson.decodeFromString(pointsSerializer, run.trackJson)
        val line = if (closed) LoopClosing.of(points, run.segmentStarts).line else null
        return RunTrackDto(
            runId = run.id,
            playerId = run.playerId,
            startedAtMs = run.startedAtMs,
            endedAtMs = run.endedAtMs,
            points = points,
            segmentStarts = run.segmentStarts,
            closingLine = line?.let { listOf(it.from, it.to) }.orEmpty(),
        )
    }

    /** The claims deleted by their owners. */
    private fun retracted(): Set<Long> = LinkEvents.retracted(links)

    /** Appends the one link event [write] stores, as [appendLinks]. Call under the lock. */
    private fun appendLink(write: () -> LinkEventDto): LinkEventDto = appendLinks { listOf(write()) }.single()

    /**
     * Appends link events: [write] stores them (with whatever belongs to them) and returns them in seq order, in one
     * transaction, and before the commit the world is replayed from [nextClaims] and the links with the new events (from
     * the first claim they change).
     * Events the replay refuses are rolled back and the call fails (500), so the database never holds an event that a
     * restart would only refuse again. Memory (links and world) is swapped after the commit; the caller swaps its own
     * state (claims, requests) after this returns. Call under the lock.
     */
    private fun appendLinks(
        nextClaims: List<ClaimDto> = claims,
        write: () -> List<LinkEventDto>,
    ): List<LinkEventDto> {
        // Out of date in a moment: a replay from the start needs its memory
        story = null
        val (events, next) =
            store.transaction {
                val events = write()
                val next =
                    try {
                        replay(nextClaims, links + events, scored(), replayed)
                    } catch (e: RuntimeException) {
                        log.error(
                            "Link events {} ({}) cannot be applied; not stored",
                            events.map { it.seq },
                            events.joinToString { "${it.kind} of claim ${it.claimSeq}" },
                            e,
                        )
                        throw e
                    }
                events to next
            }
        links += events
        replayed = next
        saveSoon()
        log.info("Replayed {} of {} claims for link events", next.appliedClaims, claims.size)
        forgetPlaybacks()
        bumpView()
        return events
    }

    /**
     * "We ran together": [player] proposes to join their claim [fromSeq] with another player's claim [toSeq]; the
     * other player accepts or declines within [JoinCandidates.WINDOW_MS]. 404 `no_claim`, 403 `not_owner` (the
     * first claim is not the player's), 409 `not_candidate` (see [JoinCandidates]), 409 `request_open` (one open
     * request per pair, either direction), 429 `rate_limited` (at most [MAX_OPEN_REQUESTS] open per proposer).
     */
    fun proposeJoin(
        player: PlayerRow,
        fromSeq: Long,
        toSeq: Long,
    ): JoinRequestDto =
        lock.withLock {
            val now = clock()
            expireRequests(now)
            val from = world.claim(fromSeq) ?: throw ApiException(404, "no_claim", "No such claim")
            val to = world.claim(toSeq) ?: throw ApiException(404, "no_claim", "No such claim")
            if (from.playerId != player.id) throw ApiException(403, "not_owner", "That run is not yours")
            if (!JoinCandidates.isCandidate(claims, world::rootOf, fromSeq, toSeq, now, retracted())) {
                throw ApiException(409, "not_candidate", "These runs cannot be joined")
            }
            val pair = minOf(fromSeq, toSeq) to maxOf(fromSeq, toSeq)
            if (requests.values.any { it.status == JoinStatus.OPEN && it.pair() == pair }) {
                throw ApiException(409, "request_open", "There is a request for these runs already")
            }
            // Asking again after a "no" would only nag; the other may still ask (a mis-tapped decline)
            if (requests.values.any {
                    it.status == JoinStatus.DECLINED && it.fromPlayer == player.id && it.pair() == pair
                }
            ) {
                throw ApiException(409, "request_declined", "These runs were declined already")
            }
            if (requests.values.count { it.status == JoinStatus.OPEN && it.fromPlayer == player.id } >=
                MAX_OPEN_REQUESTS
            ) {
                throw ApiException(429, "rate_limited", "Too many open requests")
            }
            val row =
                JoinRequestRow(
                    UUID.randomUUID().toString(),
                    player.id,
                    fromSeq,
                    to.playerId,
                    toSeq,
                    now,
                    JoinStatus.OPEN,
                )
            store.insertJoinRequest(row)
            requests[row.id] = row
            changed()
            log.info("{} proposed to join claims {} and {}", player.name, fromSeq, toSeq)
            row.toDto()
        }

    /**
     * The recipient accepts join request [id]: a `join` link event links the later claim to the earlier one, and the
     * world is replayed (co-ownership counts from the later claim's acceptance). 404 `no_request`, 403
     * `not_recipient`, 409 `request_closed` (not open or expired), 409 `not_candidate` (the pair no longer qualifies,
     * the later claim's season final included, see [JoinCandidates]; the request is declined).
     */
    fun acceptJoin(
        player: PlayerRow,
        id: String,
    ): LinkEventDto =
        lock.withLock {
            val now = clock()
            expireRequests(now)
            val row = recipientRequest(player, id)
            if (row.status != JoinStatus.OPEN) throw ApiException(409, "request_closed", "The request is closed")
            if (!JoinCandidates.isCandidate(claims, world::rootOf, row.fromClaim, row.toClaim, now, retracted())) {
                store.setJoinRequestStatus(row.id, JoinStatus.DECLINED, now)
                requests[row.id] = row.copy(status = JoinStatus.DECLINED, decidedAtMs = now)
                throw ApiException(409, "not_candidate", "These runs cannot be joined any more")
            }
            val (earlier, later) = row.pair()
            val event =
                appendLink {
                    val seq = store.acceptJoinRequest(row.id, later, earlier, player.id, now)
                    LinkEventDto(seq, LinkEvents.JOIN, later, earlier, player.id, now)
                }
            requests[row.id] = row.copy(status = JoinStatus.ACCEPTED, decidedAtMs = now)
            log.info("{} accepted joining claims {} and {}", player.name, earlier, later)
            event
        }

    /** The recipient declines join request [id]; idempotent (a closed request is returned as it is). */
    fun declineJoin(
        player: PlayerRow,
        id: String,
    ): JoinRequestDto =
        lock.withLock {
            val now = clock()
            expireRequests(now)
            val row = recipientRequest(player, id)
            if (row.status != JoinStatus.OPEN) return@withLock row.toDto()
            store.setJoinRequestStatus(row.id, JoinStatus.DECLINED, now)
            val declined = row.copy(status = JoinStatus.DECLINED, decidedAtMs = now)
            requests[row.id] = declined
            declined.toDto()
        }

    /**
     * [player]'s join requests, incoming and outgoing: the open ones, and those decided (accepted, declined, expired)
     * in the last [JoinCandidates.WINDOW_MS], so the proposer sees how it ended.
     */
    fun joinRequests(player: PlayerRow): List<JoinRequestDto> =
        lock.withLock {
            val now = clock()
            expireRequests(now)
            requests.values
                .filter { it.fromPlayer == player.id || it.toPlayer == player.id }
                .filter { it.status == JoinStatus.OPEN || now - (it.decidedAtMs ?: now) <= JoinCandidates.WINDOW_MS }
                .map { it.toDto() }
        }

    private fun recipientRequest(
        player: PlayerRow,
        id: String,
    ): JoinRequestRow {
        val row = requests[id] ?: throw ApiException(404, "no_request", "No such request")
        if (row.toPlayer != player.id) throw ApiException(403, "not_recipient", "Only the other runner can answer")
        return row
    }

    /**
     * Marks open requests older than [JoinCandidates.WINDOW_MS] as expired. Never fails, as reads call it too: one that
     * cannot be stored (a full disk) is expired all the same, and again at the next start. Call under the lock.
     */
    private fun expireRequests(now: Long) {
        for (row in requests.values.toList()) {
            if (row.status == JoinStatus.OPEN && now - row.createdAtMs >= JoinCandidates.WINDOW_MS) {
                requests[row.id] = row.copy(status = JoinStatus.EXPIRED, decidedAtMs = now)
                try {
                    store.setJoinRequestStatus(row.id, JoinStatus.EXPIRED, now)
                } catch (e: SQLException) {
                    log.warn("Join request {} cannot be stored as expired", row.id, e)
                }
            }
        }
    }

    /** The approved landmarks, as the world scores them. */
    private fun scored(): List<LandmarkPoint> = Landmarks.scored(landmarks.values)

    /**
     * [player] proposes a landmark (see [Landmarks]). Idempotent on the id (a UUID the phone chose): a repeat returns
     * the stored proposal; another player's proposal with that id is 409 `landmark_conflict`. The name is stored
     * normalised. 400 `bad_name`, `bad_icon` (only known icon names), `bad_position`; 409 `too_close` (within
     * [Landmarks.MIN_DISTANCE_M] of an approved landmark or a pending proposal); 429 `too_many_pending` (at most
     * [Landmarks.MAX_PENDING] pending proposals per player).
     */
    fun proposeLandmark(
        player: PlayerRow,
        req: LandmarkProposal,
    ): LandmarkDto {
        if (!isCanonicalUuid(req.id)) throw ApiException(400, "bad_json", "The landmark id is no UUID")
        return lock.withLock {
            val now = clock()
            landmarks[req.id]?.let { earlier ->
                if (earlier.proposedBy != player.id) {
                    throw ApiException(409, LandmarkRefusals.LANDMARK_CONFLICT, "Another player proposed this id")
                }
                return@withLock earlier.stateAt(now)
            }
            when (
                Landmarks.proposalRefusal(req.name, req.icon, req.lon, req.lat, player.id, landmarks.values, now)
            ) {
                null -> {}

                LandmarkRefusals.BAD_NAME -> {
                    throw ApiException(400, LandmarkRefusals.BAD_NAME, "Name must be 1 to 40 characters")
                }

                LandmarkRefusals.BAD_ICON -> {
                    throw ApiException(400, LandmarkRefusals.BAD_ICON, "No such icon")
                }

                LandmarkRefusals.BAD_POSITION -> {
                    throw ApiException(400, LandmarkRefusals.BAD_POSITION, "No such position")
                }

                LandmarkRefusals.TOO_MANY_PENDING -> {
                    throw ApiException(429, LandmarkRefusals.TOO_MANY_PENDING, "Too many pending proposals")
                }

                else -> {
                    throw ApiException(409, LandmarkRefusals.TOO_CLOSE, "Too close to another landmark")
                }
            }
            val name = checkNotNull(Landmarks.normalizeName(req.name))
            val row = LandmarkDto(req.id, name, req.icon, req.lon, req.lat, player.id, now)
            store.insertLandmark(row)
            landmarks[row.id] = row
            bumpView()
            traceSoon(row.id)
            log.info("{} proposed landmark {} ({})", player.name, row.id, row.icon)
            row.stateAt(now)
        }
    }

    /**
     * [player] votes [yes] or no on the pending landmark [id], replacing an earlier vote of theirs. The vote that makes
     * [Landmarks.YES_VOTES] yes votes approves it as of now (or of the last claim, should the clock have stepped back
     * before it): it is put into the world before the commit, so an approval that cannot be is not stored. The vote that makes [Landmarks.NO_VOTES] no votes rejects it as
     * of now; the scores stay as they are. Votes are taken one at a time, so of two that race the later finds the
     * proposal decided: 404 `no_landmark`, 403 `own_proposal`, 409 `not_pending` (approved, expired or rejected).
     */
    fun voteLandmark(
        player: PlayerRow,
        id: String,
        yes: Boolean,
    ): LandmarkDto {
        // What the approval needs, before the lock: at once when it was worked out since the proposal
        if (yes && lock.withLock { decides(player, id) }) trace(id)
        return lock.withLock {
            val now = clock()
            val l = landmarks[id] ?: throw ApiException(404, LandmarkRefusals.NO_LANDMARK, "No such landmark")
            when (Landmarks.voteRefusal(l, player.id, now)) {
                null -> {}

                LandmarkRefusals.OWN_PROPOSAL -> {
                    throw ApiException(403, LandmarkRefusals.OWN_PROPOSAL, "You cannot vote on your own proposal")
                }

                else -> {
                    throw ApiException(409, LandmarkRefusals.NOT_PENDING, "The proposal is no longer pending")
                }
            }
            // Never before the last claim: a server clock that stepped back must not approve into the past
            val approveAt = maxOf(now, claims.lastOrNull()?.acceptedAtMs ?: now)
            val next = Landmarks.withVote(l, player.id, yes, now, approveAt)
            val vote = next.votes.first { it.playerId == player.id }
            if (next.approvedAtMs == null) {
                store.putLandmarkVote(id, vote, null, next.rejectedAtMs)
                if (next.rejectedAtMs != null) log.info("Landmark {} rejected by {}'s vote", id, player.name)
            } else {
                val point = LandmarkPoint(id, next.lon, next.lat, approveAt)
                // Only the claims since the trace above, mostly none
                val trace = LandmarkTrace.of(world.history(), point.lon, point.lat, traces.remove(id))
                replayed =
                    store.transaction {
                        store.putLandmarkVote(id, vote, next.approvedAtMs)
                        try {
                            approve(replayed, point, trace) ?: run {
                                // As in [appendLinks]
                                story = null
                                replay(claims, links, scored() + point, replayed)
                            }
                        } catch (e: RuntimeException) {
                            log.error("Landmark {} cannot be approved; not stored", id, e)
                            throw e
                        }
                    }
                forgetPlaybacks()
                log.info("Landmark {} approved by {}'s vote", id, player.name)
            }
            landmarks[id] = next
            if (next.approvedAtMs != null) saveSoon()
            bumpView()
            next.stateAt(now)
        }
    }

    /** Whether a yes of [player] approves landmark [id] now. Call under the lock. */
    private fun decides(
        player: PlayerRow,
        id: String,
    ): Boolean {
        val now = clock()
        val l = landmarks[id]?.takeIf { Landmarks.voteRefusal(it, player.id, now) == null } ?: return false
        return Landmarks.withVote(l, player.id, true, now).approvedAtMs != null
    }

    /**
     * [player] changes the photo of their holding of landmark [id] (rules 38 to 41): a new picture ([req] `jpeg`,
     * checked and stripped by [LandmarkPictures] outside the lock), one of theirs used again (`reuse`), or neither,
     * which removes the holding's photo and deletes its picture everywhere. Only a holder now may: 403 `not_holder`.
     * Idempotent on the change's id (a UUID the device chose): a repeat of a stored change of [player] on [id] returns
     * the landmark; the id taken otherwise is 409 `photo_conflict`. 404 `no_landmark`; 404 `no_photo` (no such picture
     * of [player] on [id] to use again); 429 `too_many_photos` ([LandmarkPhotoLimits.PER_DAY] new pictures in 24
     * hours, removed ones too, and those being sent); 503 `busy` (more than [UPLOADS_AT_ONCE] of the player's at
     * once, or no turn to decode it within [DECODE_WAIT_MS]); 400 `bad_photo`. The change is stamped never before the last claim nor the holding's start, so a clock
     * that stepped back never puts it into an earlier holding.
     */
    fun setLandmarkPhoto(
        player: PlayerRow,
        id: String,
        req: LandmarkPhotoChange,
    ): LandmarkDto {
        if (!isCanonicalUuid(req.id)) throw ApiException(400, "bad_json", "The photo id is no UUID")
        if (req.jpeg != null && req.reuse != null) throw ApiException(400, "bad_json", "Either jpeg or reuse")
        if (req.removes != null && (req.jpeg != null || req.reuse != null)) {
            throw ApiException(400, "bad_json", "Only a removal names what it removes")
        }
        val base64 = req.jpeg ?: return storePhotoChange(player, id, req, null)
        // Everything that refuses cheaply first, so no refused picture is ever decoded; checked again once it is. A
        // new picture holds one of the player's uploads in flight meanwhile, so a burst cannot pass the daily limit
        // before any is stored
        lock.withLock {
            checkPhotoChange(player, id, req, clock(), uploadsInFlight[player.id] ?: 0)?.let { return it }
            uploadsInFlight.merge(player.id, 1, Int::plus)
        }
        try {
            // A decoded picture takes tens of MB: a few at a time, whatever comes at once
            if (!pictureDecoding.tryAcquire(DECODE_WAIT_MS, TimeUnit.MILLISECONDS)) {
                throw ApiException(503, "busy", "Too many photos at once, try again")
            }
            val jpeg =
                try {
                    LandmarkPictures.clean(base64)
                } finally {
                    pictureDecoding.release()
                }
            return storePhotoChange(player, id, req, jpeg)
        } finally {
            lock.withLock { uploadsInFlight.computeIfPresent(player.id) { _, n -> (n - 1).takeIf { it > 0 } } }
        }
    }

    /** [setLandmarkPhoto] once a new picture ([jpeg]) is decoded: checks again under the lock and stores. */
    private fun storePhotoChange(
        player: PlayerRow,
        id: String,
        req: LandmarkPhotoChange,
        jpeg: ByteArray?,
    ): LandmarkDto =
        lock.withLock {
            val now = clock()
            checkPhotoChange(player, id, req, now)?.let { return@withLock it }
            val l = landmarks.getValue(id)
            val holder = world.landmarkHolders().getValue(id)
            val at = maxOf(now, claims.lastOrNull()?.acceptedAtMs ?: now, holder.sinceMs)
            val change = LandmarkPhotoDto(req.id, player.id, at, if (jpeg != null) req.id else req.reuse)
            // A removal deletes the holding's picture everywhere: the one it was asked for, while that still shows. One
            // asked for a picture since replaced (a removal that waited on a phone) changes nothing
            val shown = LandmarkPhotos.shown(l, holder)
            if (change.pictureId == null && req.removes != null && req.removes != shown) return@withLock l.stateAt(now)
            val deleted = if (change.pictureId == null) shown else null
            store.transaction {
                deleted?.let { store.deleteLandmarkPictures(listOf(it)) }
                store.insertLandmarkPhoto(id, change, jpeg)
            }
            // The changes that showed a deleted picture become removals, as in the store
            val kept =
                l.photos.map {
                    if (deleted != null &&
                        it.pictureId == deleted
                    ) {
                        it.copy(pictureId = null)
                    } else {
                        it
                    }
                }
            val next = l.copy(photos = kept + change)
            landmarks[id] = next
            if (deleted != null && reactions.remove(deleted) != null) reactionVersion++
            log.info(
                "{} {} the photo of landmark {}",
                player.name,
                if (change.pictureId == null) "removed" else "set",
                id,
            )
            bumpView()
            next.stateAt(now)
        }

    /**
     * Checks [player]'s change [req] of landmark [id]'s photo at [now], under the lock: the landmark as it is when
     * [req] repeats a stored change (to answer it again), else null when it may go ahead; throws the refusals of
     * [setLandmarkPhoto].
     */
    private fun checkPhotoChange(
        player: PlayerRow,
        id: String,
        req: LandmarkPhotoChange,
        now: Long,
        inFlight: Int = 0,
    ): LandmarkDto? {
        val l = landmarks[id] ?: throw ApiException(404, LandmarkRefusals.NO_LANDMARK, "No such landmark")
        val taken =
            landmarks.values.firstNotNullOfOrNull { m ->
                m.photos.firstOrNull { it.id == req.id }?.let { m to it }
            }
        if (taken != null) {
            if (taken.first.id == id && taken.second.playerId == player.id) return l.stateAt(now)
            throw ApiException(409, LandmarkRefusals.PHOTO_CONFLICT, "Another change has this id")
        }
        if (!LandmarkPhotos.mayChange(player.id, world.landmarkHolders()[id])) {
            throw ApiException(403, LandmarkRefusals.NOT_HOLDER, "You do not hold this landmark")
        }
        if (req.jpeg != null && inFlight >= UPLOADS_AT_ONCE) {
            throw ApiException(503, "busy", "Too many photos at once, try again")
        }
        val sent = if (req.jpeg != null) store.countLandmarkUploads(player.id, now - DAY_MS) + inFlight else 0
        if (sent >= LandmarkPhotoLimits.PER_DAY) {
            throw ApiException(
                429,
                LandmarkRefusals.TOO_MANY_PHOTOS,
                "At most ${LandmarkPhotoLimits.PER_DAY} photos a day",
            )
        }
        if (req.reuse != null &&
            l.photos.none { it.id == req.reuse && it.pictureId == req.reuse && it.playerId == player.id }
        ) {
            throw ApiException(404, LandmarkRefusals.NO_PHOTO, "No such photo of yours")
        }
        return null
    }

    /** The JPEG of landmark picture [pictureId]; 404 `no_photo` when there is none (any more). */
    fun landmarkPicture(pictureId: String): ByteArray =
        lock.withLock { store.loadLandmarkPicture(pictureId) }
            ?: throw ApiException(404, LandmarkRefusals.NO_PHOTO, "No such photo")

    /**
     * [player]'s reaction to landmark picture [pictureId] is [emoji] now (a [Reaction] key), null takes it back (rule
     * 47); the answer is the picture's reactions. As every player gets every picture ([landmarkPicture]), any there is
     * takes reactions: the one that shows, one replaced, one of an earlier holding. 400 `bad_reaction`; 404 `no_photo`
     * (no such picture, or removed meanwhile); 403 `own_photo` for the player who added it.
     */
    fun react(
        player: PlayerRow,
        pictureId: String,
        emoji: String?,
    ): PhotoReactionsDto {
        if (emoji != null && Reaction.of(emoji) == null) {
            throw ApiException(400, ReactionRefusals.BAD_REACTION, "No such reaction")
        }
        return lock.withLock {
            ensureOpen()
            val (_, adder) =
                LandmarkPhotos.added(landmarks.values, pictureId)
                    ?: throw ApiException(404, LandmarkRefusals.NO_PHOTO, "No such photo")
            if (adder == player.id) throw ApiException(403, ReactionRefusals.OWN_PHOTO, "That is your photo")
            val before = reactions[pictureId].orEmpty()
            val mine = before.firstOrNull { it.playerId == player.id }
            if (mine?.emoji != emoji) {
                val id = store.putReaction(pictureId, player.id, emoji, clock())
                val now = PhotoReactionDto(id, player.id, emoji)
                reactions[pictureId] = if (mine == null) before + now else before.map { if (it == mine) now else it }
                reactionVersion++
                changed()
            }
            PhotoReactionsDto(pictureId, reactions[pictureId].orEmpty().filter { it.emoji != null })
        }
    }

    /** The reactions to all landmark pictures as [player] gets them (see [reactionsFor]), with their ETag. */
    fun reactions(
        player: PlayerRow,
        known: Set<String> = emptySet(),
    ): TaggedView<List<PhotoReactionsDto>> =
        lock.withLock {
            val tag = "\"" + sha256("reactions:$bootId:$reactionVersion:${player.id}").take(ETAG_CHARS) + "\""
            if (tag in known) TaggedView.notModified(tag) else TaggedView(tag, reactionsFor(player))
        }

    /**
     * The reactions to all landmark pictures, the picture reacted to first first. One taken back comes only to the
     * player who added the photo, so their devices know it when it is set again ([PhotoReactionDto.id]). Call under the
     * lock.
     */
    private fun reactionsFor(player: PlayerRow): List<PhotoReactionsDto> =
        reactions
            .mapNotNull { (pictureId, all) ->
                val mine = LandmarkPhotos.added(landmarks.values, pictureId)?.second == player.id
                val told = if (mine) all else all.filter { it.emoji != null }
                told.takeIf { it.isNotEmpty() }?.let { PhotoReactionsDto(pictureId, it) }
            }.sortedBy { it.reactions.first().id }

    /**
     * The approved landmarks and the pending proposals with their votes, oldest proposal first. For [forPlayer] also
     * their own proposals that ended in the last [Landmarks.ENDED_SHOWN_MS]: the expired ones (those still keep their
     * new ones away, so the app can tell before it sends one), and with [withRejected] the rejected ones. An app older
     * than rejections asks without: it would take a rejected proposal for a pending one (its state comes from the
     * times, and it knows no rejection time), so it gets none and a rejected one is gone for it.
     */
    fun landmarks(
        forPlayer: String? = null,
        withRejected: Boolean = true,
    ): List<LandmarkDto> =
        lock.withLock {
            val now = clock()
            landmarks.values.map { it.stateAt(now) }.filter {
                val ownEnded = forPlayer != null && Landmarks.endedLatelyOf(it, forPlayer, now)
                when (it.state) {
                    LandmarkState.APPROVED, LandmarkState.PENDING -> true
                    LandmarkState.REJECTED -> withRejected && ownEnded
                    else -> ownEnded
                }
            }
        }

    /** [row] as the standings answer it, with [player]'s name and colour ("?" and -1 for none). */
    private fun standingDto(
        row: Standing,
        player: PlayerRow?,
    ): StandingDto {
        val b = row.breakdown
        val shown = b.shown(row.shownTenths)
        return StandingDto(
            row.rank,
            row.playerId,
            player?.name ?: "?",
            player?.colorIndex ?: -1,
            row.points,
            row.areaM2,
            shownTenths = row.shownTenths,
            bonusM2 = row.bonusM2,
            breakdown =
                BreakdownDto(
                    land = b.land,
                    agingCost = b.agingCost,
                    groupBonus = b.groupBonus,
                    stealBonus = b.stealBonus,
                    landmarks = b.landmarks,
                    landTenths = shown.land,
                    agingCostTenths = shown.agingCost,
                    groupBonusTenths = shown.groupBonus,
                    stealBonusTenths = shown.stealBonus,
                    landmarksTenths = shown.landmarks,
                ),
        )
    }

    /** The standings of [season] (default: the current one), every player included. */
    fun standings(season: Season? = null): StandingsDto = lock.withLock { standingsAt(season, clock()) }

    /** Call under the lock. */
    private fun standingsAt(
        season: Season?,
        now: Long,
    ): StandingsDto {
        val s = Scoring.standings(world.timeline, season ?: Season.of(now), now, players.keys)
        return StandingsDto(
            s.season.key,
            s.final,
            s.rows.map { row -> standingDto(row, players[row.playerId]) },
            ended = s.ended,
        )
    }

    /**
     * `GET /view/map` for [player]: the world as a phone draws it after a sync, with the players, the landmarks as
     * [landmarks] answers them for [player], and [player]'s own runs as simplified lines. Returns the answer's ETag
     * and the answer, or null instead of it when the tag is one of [known] (the request's `If-None-Match`): then
     * nothing is computed. The land is made outside
     * the lock, and tracks not simplified yet are read under it and simplified outside it.
     */
    fun mapView(
        player: PlayerRow,
        known: Set<String> = emptySet(),
    ): Pair<String, MapViewDto?> {
        val territory: Territory
        val (tag, view, missing) =
            lock.withLock {
                val marks = landmarks(player.id)
                val now = clock()
                // Landmark states change with the clock (a proposal expires) without any call, and so does land's age
                val tag =
                    viewTag(
                        "map",
                        player,
                        marks.hashCode() * 31 + agingOf(world.territory, now),
                    )
                if (tag in known) return tag to null
                val runIds = store.liveRunInfosOf(player.id).map { it.id }
                val cached = runIds.associateWith { trackLinesByRun[it] }
                val view = mapWithoutLand(marks, now)
                territory = world.territory.snapshot()
                val missing = cached.filterValues { it == null }.keys.mapNotNull { store.findRun(it) }
                Triple(tag, view to cached, missing)
            }
        // CPU only, outside the lock
        val simplified =
            missing.associate { run ->
                run.id to trackLines(GebitesJson.decodeFromString(pointsSerializer, run.trackJson), run.segmentStarts)
            }
        if (simplified.isNotEmpty()) lock.withLock { trackLinesByRun.putAll(simplified) }
        val (dto, cached) = view
        val tracks = cached.mapValues { (id, lines) -> lines ?: simplified[id].orEmpty() }
        return tag to
            dto.copy(tracks = tracks, lands = landsOf(territory, dto.atMs), badges = badgesOf(territory))
    }

    /**
     * `GET /view/me` for [player]: one row per run of theirs that claimed land (its own claim, its closing by hand or
     * both), newest first; deleted runs are left out. The numbers are those of the run's own claim, [MyRunDto.closedM2]
     * the land its closing by hand added. The sharing is that of the replayed group, as the phone shows it: the root
     * run lists every other player of its group with the land of its own claim that they ran around too; a member lists
     * every other player of the group (those who joined later included) with the shared part of its own claim; a run
     * whose link was voided counts as solo. [MyViewDto.unclaimed]: the other live runs of theirs, newest first. ETag and
     * [known] as for [mapView] (every upload and deletion changes the tag).
     */
    fun myView(
        player: PlayerRow,
        known: Set<String> = emptySet(),
    ): Pair<String, MyViewDto?> =
        lock.withLock {
            val tag = viewTag("me", player, 0)
            if (tag in known) return@withLock tag to null
            val infos = store.liveRunInfosOf(player.id)
            val runs =
                infos.mapNotNull { info ->
                    val own = claimByRun[info.id]?.takeUnless { world.isRetracted(it.seq) }
                    val closing = closeByRun[info.id]?.takeUnless { world.isRetracted(it.seq) }
                    val first = own ?: closing ?: return@mapNotNull null
                    val effect = own?.let { world.effects[it.seq] }
                    val group = if (own != null && effect != null) world.group(world.rootOf(own.seq)) else emptyList()
                    val joint = group.size > 1
                    MyRunDto(
                        runId = info.id,
                        seq = first.seq,
                        startedAtMs = info.startedAtMs,
                        endedAtMs = info.endedAtMs,
                        acceptedAtMs = first.acceptedAtMs,
                        imported = info.imported,
                        source = info.source,
                        claimM2 = effect?.claimM2 ?: 0.0,
                        gainedM2 = effect?.gainedM2 ?: 0.0,
                        takenFrom = effect?.takenFrom.orEmpty(),
                        sharedWith = if (joint) partnersIn(group, player.id) else emptyList(),
                        sharedM2 =
                            when {
                                !joint || effect == null -> 0.0
                                group.first() == own?.seq -> rootSharedM2(group)
                                else -> effect.sharedM2
                            },
                        closedM2 = closing?.let { world.effects[it.seq]?.claimM2 } ?: 0.0,
                        stealPoints =
                            listOfNotNull(own, closing).sumOf {
                                StealBonus.points(world.effects[it.seq]?.stolenM2 ?: 0.0)
                            },
                    )
                }
            val claimed = runs.mapTo(HashSet()) { it.runId }
            val unclaimed =
                infos
                    .filter { it.id !in claimed }
                    .sortedByDescending { it.startedAtMs }
                    .map {
                        MyUnclaimedRunDto(
                            it.id,
                            it.startedAtMs,
                            it.endedAtMs,
                            it.uploadedAtMs,
                            it.imported,
                            it.source,
                        )
                    }
            tag to MyViewDto(runs.sortedByDescending { it.seq }, unclaimed)
        }

    /** The players of the claims [group] other than [me], by name. Call under the lock. */
    private fun partnersIn(
        group: List<Long>,
        me: String,
    ): List<String> =
        group
            .mapNotNull { world.claim(it)?.playerId }
            .distinct()
            .filter { it != me }
            .sortedBy { players[it]?.name.orEmpty().lowercase() }

    /** The land of [group]'s root claim (its first) that its members ran around too. Call under the lock. */
    private fun rootSharedM2(group: List<Long>): Double {
        val root = world.claim(group.first()) ?: return 0.0
        val members = group.drop(1).mapNotNull { world.claim(it) }.map { GeoCodec.fromCoords(it.coordinates) }
        if (members.isEmpty()) return 0.0
        return Areas.m2(Geo.intersection(GeoCodec.fromCoords(root.coordinates), Geo.unionAll(members)))
    }

    /**
     * `GET /view/land-story` for [player]: the story of the land at ([lon], [lat]) as the phone tells it
     * ([landStoryOf]), or with [seq] as history tells it up to that claim (404 `no_claim` when the history does not
     * have it). No body when nobody holds the point. ETag and [known] as for [mapView]; the replay runs outside the
     * lock ([storyState]).
     */
    fun landStoryView(
        player: PlayerRow,
        lon: Double,
        lat: Double,
        seq: Long? = null,
        known: Set<String> = emptySet(),
    ): TaggedView<LandStoryDto> {
        val now = clock()
        val tag =
            lock.withLock {
                // Land ages with the clock: the live story changes when the tapped piece steps down
                val step =
                    if (seq == null) {
                        world.territory
                            .pieceAt(lon, lat)
                            ?.let { Aging.stateOf(it.fromMs, now).sinceMs }
                            ?.toString()
                    } else {
                        null
                    }
                viewTag("land-story:$lon:$lat:${seq ?: ""}:${step ?: ""}", player, 0)
            }
        if (tag in known) return TaggedView.notModified(tag)
        val state = storyState()
        val h = state.history
        val story =
            if (seq == null) {
                landStoryOf(h.pointHistory(lon, lat), state, state.territory, lon, lat, now)
            } else {
                val upTo = historyIndexAfter(state, seq)
                landStoryOf(h.pointHistory(lon, lat, upTo), state, h.territoryAt(upTo), lon, lat, h.shownFrom(upTo - 1))
            }
        return TaggedView(tag, story?.let(::landStoryDto))
    }

    /**
     * `GET /view/player/{id}` for [viewer]: the player view of [playerId] ([playerStoryOf]) with their place in this
     * season's standings, the row [selected] selected (a seq none of their rows has selects nothing). 404 `no_player`.
     * The tag changes every minute too: points count on.
     */
    fun playerView(
        viewer: PlayerRow,
        playerId: String,
        selected: Long? = null,
        known: Set<String> = emptySet(),
    ): TaggedView<PlayerViewDto> {
        val now = clock()
        val (tag, row, playerIds) =
            lock.withLock {
                val row = players[playerId] ?: throw ApiException(404, "no_player", "No such player")
                val tag = viewTag("player:$playerId:${selected ?: ""}:${minuteOf(now)}", viewer, 0)
                if (tag in known) return TaggedView.notModified(tag)
                Triple(tag, row, players.keys.toList())
            }
        val state = storyState()
        val story = playerStoryOf(playerId, state, selected)
        val standing =
            Scoring
                .standings(state.timeline, Season.of(now), now, playerIds)
                .rows
                .firstOrNull { it.playerId == playerId }
        val view =
            PlayerViewDto(
                playerId = playerId,
                name = row.name,
                colorIndex = row.colorIndex,
                rank = standing?.rank,
                points = standing?.points ?: 0,
                shownTenths = standing?.shownTenths ?: 0,
                heldM2 = story.heldM2,
                bonusM2 = standing?.bonusM2 ?: 0.0,
                land = story.land.map { it.ids },
                entries = story.entries.map { playerEntryDto(it, state) },
                selectedSeq = story.selected?.seq,
                selection = polygonsOf(story.selection),
                focus = polygonsOf(story.focus),
                frame = story.frame,
                track = story.selected?.let { storyTrackOf(it.seq, state) },
            )
        return TaggedView(tag, view)
    }

    /**
     * `GET /view/runs/{id}` for [viewer]: run [runId] as its detail shows it on the phone ([runStoryOf]), any player's;
     * for [viewer]'s own run also what they may do now: delete it, close its loop by hand (with the phone's preview of
     * the line back), dispute its links, ask "Ran with someone?" and their join requests about it. 404 `no_run` for an
     * unknown run, a deleted one, and another player's run without a claim that counts. The track's facts are worked
     * out outside the lock, once per run ([RunFacts]). The tag changes every minute too: the windows close with time.
     */
    fun runView(
        viewer: PlayerRow,
        runId: String,
        known: Set<String> = emptySet(),
    ): TaggedView<RunDetailDto> {
        val now = clock()
        val pre =
            lock.withLock {
                val ref = store.findRunRef(runId)
                if (ref == null || ref.deletedAtMs != null) throw ApiException(404, "no_run", "No such run")
                val mine = ref.playerId == viewer.id
                val own = claimByRun[runId]?.takeUnless { world.isRetracted(it.seq) }
                val asked =
                    if (mine && own != null) {
                        expireRequests(now)
                        // The requests I sent for this run, as the app lists them: accepted ones show as shared
                        requests.values
                            .filter {
                                it.fromClaim == own.seq && it.fromPlayer == viewer.id &&
                                    it.status != JoinStatus.ACCEPTED
                            }.map { it.toDto() }
                    } else {
                        emptyList()
                    }
                // Join requests change without a new view version
                val tag = viewTag("run:$runId:${minuteOf(now)}", viewer, asked.hashCode())
                if (tag in known) return TaggedView.notModified(tag)
                val facts = runFacts[runId]
                RunViewInputs(
                    tag = tag,
                    mine = mine,
                    owner = ref.playerId,
                    facts = facts,
                    stored = if (facts == null) store.findRun(runId) else null,
                    ownCoords = own?.coordinates,
                    requests = asked,
                    names = players.mapValues { it.value.name },
                    landmarks = landmarks.values.filter { it.approvedAtMs != null },
                )
            }
        // CPU only, outside the lock
        val facts =
            pre.facts ?: checkNotNull(pre.stored) { "run $runId without a row" }.let { run ->
                val points = GebitesJson.decodeFromString(pointsSerializer, run.trackJson)
                val own = pre.ownCoords?.let(GeoCodec::fromCoords) ?: Geo.EMPTY
                runFactsOf(run, points, own).also { lock.withLock { runFacts[runId] = it } }
            }
        val state = storyState()
        val story = runStoryOf(runId, state, viewer.id, now) { pre.names[it].orEmpty() }
        if (story == null && !pre.mine) throw ApiException(404, "no_run", "No such run")
        val land = story?.let { runLandOf(it.claims, state.history) } ?: Geo.EMPTY
        val closing = story?.closing
        val runner = story?.runner ?: pre.owner
        val seq = story?.seq
        val view =
            RunDetailDto(
                runId = runId,
                runner = runner,
                mine = pre.mine,
                startedAtMs = facts.startedAtMs,
                endedAtMs = facts.endedAtMs,
                uploadedAtMs = facts.uploadedAtMs,
                acceptedAtMs = story?.acceptedAtMs,
                imported = facts.imported,
                source = facts.source,
                distanceM = facts.distanceM,
                movingMs = facts.movingMs,
                pausedMs = facts.pausedMs,
                paceMsPerKm = facts.paceMsPerKm,
                loops = facts.loops + if (closing != null) facts.closingLoops else 0,
                claimSeq = seq,
                claimM2 = story?.claimM2 ?: 0.0,
                gainedM2 = story?.gainedM2 ?: 0.0,
                takenFrom =
                    story
                        ?.takenFrom
                        ?.entries
                        ?.sortedByDescending { it.value }
                        ?.map { PlayerAreaDto(it.key, it.value) }
                        .orEmpty(),
                sharedWith = story?.sharedWith.orEmpty(),
                sharedM2 = story?.sharedM2 ?: 0.0,
                disputedKeeper = story?.disputedKeeper,
                closed = closing?.let { closedDto(it.seq, it.claimM2, facts) },
                land = polygonsOf(land),
                heldNowM2 = heldM2(land, state.territory, runner),
                landmarks =
                    LandmarkPhotos.heldThrough(
                        land,
                        runner,
                        state.territory.byOwner,
                        state.landmarkHolders,
                        pre.landmarks,
                    ),
                deleteUntilMs =
                    if (pre.mine && RunDeletion.isOpen(facts.uploadedAtMs, now)) {
                        RunDeletion.closesAt(facts.uploadedAtMs)
                    } else {
                        null
                    },
                close = if (pre.mine && closing == null) closeOfferOf(facts, now) else null,
                disputes =
                    story?.disputes.orEmpty().map {
                        DisputeDto(it.seq, it.partners, it.keeper, it.disputable, disputeClosesAt(state, it.seq))
                    },
                askJoin = if (pre.mine && story != null) askJoinOf(story, state, viewer.id, now) else null,
                joinRequests = pre.requests,
                stealPoints = story?.stealPoints ?: 0.0,
            )
        return TaggedView(tag = pre.tag, body = view)
    }

    /** What [runView] reads under the lock. */
    private class RunViewInputs(
        val tag: String,
        val mine: Boolean,
        val owner: String,
        val facts: RunFacts?,
        val stored: RunRow?,
        val ownCoords: MultiPolygonCoords?,
        val requests: List<JoinRequestDto>,
        val names: Map<String, String>,
        val landmarks: List<LandmarkDto>,
    )

    /**
     * `GET /view/runs/{id}/playback` for [viewer]: what the playback of run [runId] stamps in, loop by loop
     * ([playbackLandsOf], Look > Motion), any player's run: each loop's land as one shape, which stamps in in the
     * runner's look ([PlaybackLoopDto.lands] stays empty). 404 `no_run` for an unknown run, a deleted one and one
     * without a claim that counts, `no_track` when its points are gone. The replay runs outside the lock.
     */
    fun playbackView(
        viewer: PlayerRow,
        runId: String,
        known: Set<String> = emptySet(),
    ): TaggedView<RunPlaybackDto> {
        val (tag, run) =
            lock.withLock {
                val ref = store.findRunRef(runId)
                if (ref == null || ref.deletedAtMs != null) throw ApiException(404, "no_run", "No such run")
                val tag = viewTag("playback:$runId", viewer, 0)
                if (tag in known) return TaggedView.notModified(tag)
                tag to checkNotNull(store.findRun(runId)) { "run $runId without a row" }
            }
        val state = storyState()
        val counted = countedClaimsOf(runId, state)
        // The loops depend on the run's track, its claims (a closing by hand adds one) and the land joint claims moved
        // beside it (rule 33), which a later claim can change: the log's newest claim is part of the key, and a link
        // event empties the cache
        val newest = state.claims.lastOrNull()?.seq ?: 0
        val event = state.links.lastOrNull()?.seq ?: 0
        val key = "$runId:$newest:$event:" + counted.joinToString(",") { "${it.seq}${if (it.closing) "c" else ""}" }
        val cached = synchronized(playbackLands) { playbackLands[key] }
        val points = if (cached == null) GebitesJson.decodeFromString(pointsSerializer, run.trackJson) else null
        if (counted.isEmpty()) throw ApiException(404, "no_run", "No such run")
        if (points != null && points.isEmpty()) throw ApiException(404, "no_track", "No playback for this run")
        val lands =
            cached ?: playbackLandsOf(
                points = checkNotNull(points),
                segmentStarts = run.segmentStarts,
                closed = counted.any { it.closing },
                runLand = runLandOf(counted, state.history),
            ).also { synchronized(playbackLands) { playbackLands[key] = it } }
        val loops = lands.map { PlaybackLoopDto(index = it.index, land = polygonsOf(it.land)) }
        return TaggedView(tag, RunPlaybackDto(loops))
    }

    /**
     * "Close the loop" on a run of [facts] at [nowMs], as the phone offers it and [closeRun] decides: within the window
     * of deleting the run, with a line back that adds at least [LoopTracker.MIN_AREA_M2].
     */
    private fun closeOfferOf(
        facts: RunFacts,
        nowMs: Long,
    ): CloseOfferDto {
        val until = RunDeletion.closesAt(facts.uploadedAtMs)
        val line = facts.line
        return when {
            !RunDeletion.isOpen(facts.uploadedAtMs, nowMs) -> {
                CloseOfferDto(possible = false, refusal = CloseRefusals.CLOSE_CLOSED, untilMs = until)
            }

            else -> {
                val possible = line != null && facts.addedM2 >= LoopTracker.MIN_AREA_M2
                CloseOfferDto(
                    possible = possible,
                    refusal = if (possible) null else CloseRefusals.NOTHING_TO_CLOSE,
                    lineM = line?.lengthM ?: 0.0,
                    addedM2 = facts.addedM2,
                    line = facts.lineCoords,
                    toRunStart = facts.toRunStart,
                    untilMs = until,
                )
            }
        }
    }

    /**
     * "Ran with someone?" for [meId]'s run [story] at [nowMs]: its claim synced, in no group and its season not final,
     * with the candidates of [JoinCandidates] but the players they said "we didn't run together" to about it. Null
     * when it is not offered.
     */
    private fun askJoinOf(
        story: RunStory,
        state: ClaimState,
        meId: String,
        nowMs: Long,
    ): AskJoinDto? {
        val seq = story.seq ?: return null
        val claim = state.claimsBySeq[seq] ?: return null
        if (story.group != null || state.effects[seq] == null || !Season.isOpenFor(claim.acceptedAtMs, nowMs)) {
            return null
        }
        val disputed = disputedPartners(state, seq, meId)
        val candidates =
            JoinCandidates
                .of(state.claims, state::rootOf, seq, nowMs, state.retracted)
                .filter { it.playerId !in disputed }
                .map { JoinCandidateDto(it.seq, it.playerId, it.acceptedAtMs, it.overlapM2) }
        return AskJoinDto(seq, candidates)
    }

    /**
     * The run of claim [seq] whose track a story draws, in its runner's colour; closed when a claim that counts closes
     * its loop by hand. Joint runs: that runner's own track.
     */
    private fun storyTrackOf(
        seq: Long,
        state: ClaimState,
    ): StoryTrackDto? {
        val claim = state.claimsBySeq[seq] ?: return null
        val closed = state.claims.any { it.closing && it.runId == claim.runId && state.counts(it) }
        return StoryTrackDto(claim.runId, claim.playerId, closed)
    }

    /** `GET /view/history` for [player]: the slider ([historyDto]). The tag changes with the season too. */
    fun historyView(
        player: PlayerRow,
        known: Set<String> = emptySet(),
    ): TaggedView<HistoryDto> {
        val now = clock()
        val tag = lock.withLock { viewTag("history:${Season.of(now).key}", player, 0) }
        if (tag in known) return TaggedView.notModified(tag)
        return TaggedView(tag, historyDto(storyState(), player.id, now))
    }

    /**
     * `GET /view/history/at` for [player]: the world right after claim [seq] (0: before the first; 404 `no_claim` when
     * the history does not have it), with the landmarks approved by [atMs] (default: the minute that claim shows from)
     * and their holders then, and the standings at [atMs]. As JSON ([frameJson]): the land of a frame is kept as text
     * in a small cache ([frameLand]); without it ([withLand] false) for who has it already and only moves the time.
     */
    fun historyFrame(
        player: PlayerRow,
        seq: Long,
        atMs: Long? = null,
        known: Set<String> = emptySet(),
        withLand: Boolean = true,
    ): TaggedView<String> {
        var photos: Map<String, List<LandmarkPhotoDto>> = emptyMap()
        val (tag, approved, rows) =
            lock.withLock {
                val tag = viewTag("history-at:$seq:${atMs ?: ""}:$withLand", player, 0)
                if (tag in known) return TaggedView.notModified(tag)
                val approved =
                    landmarks.values
                        .mapNotNull { l -> l.approvedAtMs?.let { l.id to it } }
                        .sortedWith(compareBy({ it.second }, { it.first }))
                photos = landmarks.values.associate { it.id to it.photos }
                Triple(tag, approved, players.values.toList())
            }
        val state = storyState()
        val h = state.history
        val index = if (seq == 0L) 0 else historyIndexAfter(state, seq)
        // Never later than now, as the phone's slider: points for minutes still to come are not counted
        val at =
            atMs?.coerceAtMost(clock()) ?: when {
                index > 0 -> h.shownFrom(index - 1)
                h.size > 0 -> Season.of(h.timeAt(0)).startMs
                else -> minuteOf(clock()) * MS_PER_MINUTE
            }
        val upToSeq = if (index > 0) h.seqAt(index - 1) else null
        val holders =
            approved
                .filter { (id, approvedAt) -> id in h.landmarkIds && minuteOf(approvedAt) * MS_PER_MINUTE <= at }
                .mapNotNull { (id, approvedAt) ->
                    LandmarkHolder.at(h.landmarkHoldings(id), upToSeq, approvedAt)?.let {
                        val photo =
                            LandmarkPhotos.deciding(photos[id].orEmpty(), it, at)?.takeIf { p ->
                                p.pictureId !=
                                    null
                            }
                        LandmarkHolderDto(id, it.owners.ids, it.sinceMs, photo?.pictureId, photo?.playerId)
                    }
                }
        val byId = rows.associateBy { it.id }
        val standings =
            historyStandings(state.timeline, at, player.id, byId.keys).map { s -> standingDto(s, byId[s.playerId]) }
        val land = if (withLand) frameLand(state, index) else frameLandJson(Territory.ofLands(emptyList()), 0)
        return TaggedView(tag, frameJson(seq, at, land, holders, standings))
    }

    /** The number of claims the history of [state] shows right after claim [seq]; 404 `no_claim` when it lacks it. */
    private fun historyIndexAfter(
        state: ClaimState,
        seq: Long,
    ): Int {
        val index = state.history.indexOf(seq)
        if (index < 0) throw ApiException(404, "no_claim", "No such claim in the history")
        return index + 1
    }

    /**
     * The lands and badges of [state]'s history after its first [index] claims as JSON ([frameLandJson]): from the
     * cache when there, else worked out outside both locks and kept, while [state] is still the stories' state.
     */
    private fun frameLand(
        state: ClaimState,
        index: Int,
    ): String {
        synchronized(storyLock) {
            if (story?.second === state) frames[index]?.let { return it }
        }
        val h = state.history
        val agedAt = if (index > 0) h.shownFrom(index - 1) else 0L
        val json = frameLandJson(h.territoryAt(index), agedAt)
        synchronized(storyLock) {
            if (story?.second === state) {
                frames.remove(index)?.let { frameChars -= it.length }
                frames[index] = json
                frameChars += json.length
                val eldest = frames.entries.iterator()
                while (frames.size > 1 && (frames.size > FRAME_CACHE || frameChars > FRAME_CHARS)) {
                    frameChars -= eldest.next().value.length
                    eldest.remove()
                }
            }
        }
        return json
    }

    /**
     * `GET /view/standings/graph` for [player]: the leaderboard's graph of [season] (default: the current one), points
     * and land, a line per player in standings order, [player]'s always ([seasonGraph]). The tag changes every minute
     * too.
     */
    fun standingsGraph(
        player: PlayerRow,
        season: Season? = null,
        known: Set<String> = emptySet(),
    ): TaggedView<StandingsGraphDto> {
        val now = clock()
        val s = season ?: Season.of(now)
        val (tag, timeline, playerIds) =
            lock.withLock {
                val tag = viewTag("graph:${s.key}:${minuteOf(now)}", player, 0)
                if (tag in known) return TaggedView.notModified(tag)
                Triple(tag, world.timeline.toList(), players.keys.toList())
            }
        // CPU only, outside the lock
        val order = Scoring.standings(timeline, s, now, playerIds + player.id).rows.map { it.playerId }
        val view =
            StandingsGraphDto(
                season = s.key,
                points = graphDto(seasonGraph(timeline, s, now, order, player.id)),
                land = graphDto(seasonGraph(timeline, s, now, order, player.id, GraphKind.LAND)),
            )
        return TaggedView(tag, view)
    }

    /** The players the special awards name that are not registered, as "2026-12: Lena". */
    fun unknownSpecialPlayers(): List<String> =
        lock.withLock {
            specialAwards.flatMap { (season, award) ->
                (listOf(award.winner) + award.runnersUp)
                    .filter { players.named(it) == null }
                    .map { "${season.key}: $it" }
            }
        }

    /**
     * The special award of [season] (rule 48) with its players among [rows]; null without one or when its winner is not
     * registered. Runners-up who are not, or who are named twice, are left out.
     */
    private fun specialAwardDto(
        season: Season,
        rows: Map<String, PlayerRow>,
    ): SpecialAwardDto? {
        val award = specialAwards[season] ?: return null
        val winner = rows.named(award.winner)?.id ?: return null
        val runnersUp = award.runnersUp.mapNotNull { rows.named(it)?.id }.distinct() - winner
        return SpecialAwardDto(oneLine(award.title), oneLine(award.text), winner, runnersUp)
    }

    /**
     * `GET /view/recap` for [player]: the recap of [season] (default: last month, [seasonRecap]);
     * 404 `not_final` while it is not final. The next aging step is worked out now, so the tag changes with it.
     */
    fun recapView(
        player: PlayerRow,
        season: Season? = null,
        known: Set<String> = emptySet(),
    ): TaggedView<RecapDto> {
        val now = clock()
        val s = season ?: Season.of(now).previous()
        if (!s.isFinal(now)) throw ApiException(404, "not_final", "That season is not final")
        val (tag, rows, agingDto) =
            lock.withLock {
                val aging = nextAgingStep(world.timeline, player.id, now)
                val tag = viewTag("recap:${s.key}", player, aging.hashCode())
                if (tag in known) return TaggedView.notModified(tag)
                Triple(tag, players.toMap(), aging?.let { agingStepDto(it, player.id) })
            }
        val recap = checkNotNull(seasonRecap(storyState(), s, player.id, now, runLengths(s)))
        val view =
            RecapDto(
                season = s.key,
                podium = recap.podium.map { standingDto(it, rows[it.playerId]) },
                mine = recap.mine?.let { standingDto(it, rows[it.playerId]) },
                runsClaimed = recap.runsClaimed,
                awards = recap.awards.awards.map(::awardDto),
                myBestAward =
                    recap.awards.myBest?.let { AwardPlaceDto(it.kind.key, it.rank, it.gap, it.winners) },
                // As of the lock above, with its land; the recap's own is the same step
                nextAging = agingDto,
                existed = (rows[player.id]?.createdAtMs ?: player.createdAtMs) < s.endMs,
                scorers = recap.scorers,
                opening =
                    recap.opening?.let {
                        SeasonOpeningDto(it.runs, it.players, it.claimedM2, sketchDto(it.sketch), it.elsewhere)
                    },
                special = specialAwardDto(s, rows),
            )
        return TaggedView(tag, view)
    }

    /**
     * The runs of the final [season] and how long each was, for the award Full circle. Read from their tracks, so kept:
     * no run of a final season is added, closed by hand or deleted any more. One track at a time, outside the lock.
     */
    private fun runLengths(season: Season): List<RunLength> =
        synchronized(lengthsBySeason) {
            lengthsBySeason.getOrPut(season) {
                lock
                    .withLock { store.runIdsUploaded(season.startMs, season.endMs) }
                    .mapNotNull { id ->
                        val (run, closed) =
                            lock.withLock { store.findRun(id) to (closeByRun[id]?.retracted == false) }
                        if (run == null) return@mapNotNull null
                        val points = GebitesJson.decodeFromString(pointsSerializer, run.trackJson)
                        val line = if (closed) LoopClosing.of(points, run.segmentStarts).line?.lengthM else null
                        RunLength(id, run.playerId, pathLengthM(points, run.segmentStarts) + (line ?: 0.0))
                    }
            }
        }

    /**
     * `GET /view/taken` for [player]: the land others took from them after claim [since], as the notification of land
     * taken counts it ([TakenNotices]), with the land itself of the newest [MAX_TAKEN_SHOWN] claims (what the claims
     * took from the player just before each), so the web app's map can say it and show it.
     */
    fun takenView(
        player: PlayerRow,
        since: Long,
        known: Set<String> = emptySet(),
    ): TaggedView<TakenDto> {
        val tag =
            lock.withLock {
                viewTag("taken:$since", player, 0).also { if (it in known) return TaggedView.notModified(it) }
            }
        val state = storyState()
        val effects = state.effects.values
        val totals = TakenNotices.collect(effects, player.id, since)
        val seqs = TakenNotices.claimSeqs(effects, player.id, since).takeLast(MAX_TAKEN_SHOWN)
        val land = if (seqs.isEmpty()) Geo.EMPTY else takenLandOf(player.id, seqs, state)
        val view =
            TakenDto(
                lastSeq = state.claims.maxOfOrNull { it.seq } ?: 0L,
                takers =
                    totals.entries
                        .sortedByDescending { it.value }
                        .map { TakerDto(OwnerSet.parse(it.key).ids, it.value) },
                polygons = polygonsOf(land),
                bounds = boundsOf(listOf(land)),
            )
        return TaggedView(tag, view)
    }

    /**
     * `GET /view/news` for [player]: land of theirs that ages soon ([agingStepsSoon]) and, with [atMs] and [claimSeq] of
     * their last look at the map, what changed since ([visitChange]), with the land of the newest [MAX_TAKEN_SHOWN]
     * claims it counts. The tag changes every minute with such a look, as rank and points do.
     */
    fun newsView(
        player: PlayerRow,
        atMs: Long?,
        claimSeq: Long?,
        known: Set<String> = emptySet(),
    ): TaggedView<NewsDto> {
        val now = clock()
        val back = atMs != null && claimSeq != null && now - atMs >= VISIT_GAP_MS
        val (tag, agingDtos, lastSeq) =
            lock.withLock {
                val aging = agingStepsSoon(world.timeline, player.id, now)
                val tag =
                    viewTag(if (back) "news:$atMs:$claimSeq:${minuteOf(now)}" else "news", player, aging.hashCode())
                if (tag in known) return TaggedView.notModified(tag)
                Triple(tag, aging.map { agingStepDto(it, player.id) }, claims.maxOfOrNull { it.seq } ?: 0L)
            }
        if (!back) return TaggedView(tag, NewsDto(lastSeq, agingDtos.firstOrNull(), agingDtos))
        val state = storyState()
        val visit = visitChange(state, player.id, atMs, claimSeq, now)?.let { visitDto(it, state) }
        val newest = state.claims.maxOfOrNull { it.seq } ?: 0L
        return TaggedView(tag, NewsDto(newest, agingDtos.firstOrNull(), agingDtos, visit))
    }

    private fun visitDto(
        change: VisitChange,
        state: ClaimState,
    ): VisitDto =
        VisitDto(
            pointsTenths = change.pointsTenths,
            rankFrom = change.rankFrom.takeIf { change.rankTo != null },
            rankTo = change.rankTo,
            claimed =
                change.claimed?.let { c ->
                    val lands =
                        c.seqs.takeLast(MAX_TAKEN_SHOWN).mapNotNull { state.claimsBySeq[it] }.map {
                            it.playerId to GeoCodec.fromCoords(it.coordinates)
                        }
                    ClaimedSinceDto(
                        top = c.top,
                        others = c.others,
                        m2 = c.m2,
                        lands = lands.map { (id, land) -> ClaimedLandDto(id, polygonsOf(land)) },
                        bounds = boundsOf(lands.map { it.second }),
                    )
                },
        )

    /**
     * `GET /view/fresh` for [player]: the land of the claims after [since] as it survives now ([freshLandOf]), of the
     * newest [MAX_STAMPS] claims, so the web app's map can stamp in what it has not shown yet or let it change hands
     * from the look it showed after [since] (Look > Motion). Read from the replayed log outside the lock, as
     * [takenView].
     */
    fun freshView(
        player: PlayerRow,
        since: Long,
        known: Set<String> = emptySet(),
    ): TaggedView<FreshDto> {
        val (now, tag) =
            lock.withLock {
                val now = clock()
                // Land's age changes with the clock, without any call
                val tag = viewTag("fresh:$since", player, agingOf(world.territory, now))
                if (tag in known) return TaggedView.notModified(tag)
                now to tag
            }
        val state = storyState()
        val before = freshBefore(state.history, state.territory, since)
        val lands =
            freshLandOf(state.territory, since, now, MAX_STAMPS, before).map {
                FreshLandDto(
                    seq = it.seq,
                    owners = it.owners.ids,
                    polygons = polygonsOf(it.land),
                    agingPercent = it.agingPercent,
                    bounds = boundsOf(listOf(it.land)).orEmpty(),
                    from = it.from?.ids.orEmpty(),
                    fromAgingPercent = it.fromAgingPercent,
                    fromBadges = it.fromBadges.map { b -> listOf(b.lon, b.lat, b.areaM2) },
                )
            }
        return TaggedView(tag, FreshDto(lastSeq = state.claims.lastOrNull()?.seq ?: 0, lands = lands))
    }

    /**
     * `GET /view/aged` for [player]: the land that reached another aging step (rule 30) after [sinceMs] as of [at]
     * (the time a map view was aged as of, [MapViewDto.atMs]; now without it, never later than now) ([agedLandOf]; a
     * mark older than [AGED_BACK_MS] fades as one that old), with the border to fresher land of the same owners that
     * draws in, so the web app's map can fade it to its lighter fill (Look > Motion). With [bounds] only the land
     * whose envelope meets them (the part of the map in view). The land is taken under the lock and faded outside it,
     * as [takenView].
     */
    fun agedView(
        player: PlayerRow,
        sinceMs: Long,
        known: Set<String> = emptySet(),
        at: Long? = null,
        bounds: Envelope? = null,
    ): TaggedView<AgedDto> {
        val (now, tag, pieces) =
            lock.withLock {
                val now = at?.coerceAtMost(clock()) ?: clock()
                val box = bounds?.let { "${it.minX},${it.minY},${it.maxX},${it.maxY}" }.orEmpty()
                // Land's age changes with the clock, without any call
                val tag = viewTag("aged:${agedSinceOf(sinceMs, now)}:$box", player, agingOf(world.territory, now))
                if (tag in known) return TaggedView.notModified(tag)
                Triple(now, tag, ArrayList(world.territory.pieces))
            }
        val lands =
            agedLandOf(pieces, sinceMs, now, bounds).map { aged ->
                AgedLandDto(
                    owners = aged.owners.ids,
                    polygons = polygonsOf(aged.land),
                    edge =
                        (0 until aged.edge.numGeometries).map { n ->
                            aged.edge
                                .getGeometryN(n)
                                .coordinates
                                .map { listOf(round6(it.x), round6(it.y)) }
                        },
                    fromPercent = aged.fromPercent,
                    toPercent = aged.toPercent,
                    bounds = boundsOf(listOf(aged.land)).orEmpty(),
                )
            }
        return TaggedView(tag, AgedDto(atMs = now, lands = lands))
    }

    /**
     * `GET /view/month-start` for [player]: the new month's card while last month is provisional ([monthStart]); 404
     * `not_provisional` otherwise. The tag changes every minute: last month's points may still change.
     */
    fun monthStartView(
        player: PlayerRow,
        known: Set<String> = emptySet(),
    ): TaggedView<MonthStartDto> {
        val now = clock()
        val (tag, start, row, agingDto) =
            lock.withLock {
                val tag = viewTag("month-start:${minuteOf(now)}", player, 0)
                if (tag in known) return TaggedView.notModified(tag)
                val start =
                    monthStart(world.timeline, player.id, now)
                        ?: throw ApiException(404, "not_provisional", "Last month is not provisional")
                MonthStartParts(
                    tag,
                    start,
                    players[player.id] ?: player,
                    start.nextAging?.let { agingStepDto(it, player.id) },
                )
            }
        val view =
            MonthStartDto(
                season = start.season.key,
                finalAtMs = start.finalAtMs,
                mine = start.mine?.let { standingDto(it, row) },
                nextAging = agingDto,
                existed = row.createdAtMs < start.season.endMs,
            )
        return TaggedView(tag, view)
    }

    /** The map with the landmarks [marks], but no land, badges and tracks. Call under the lock. */
    private fun mapWithoutLand(
        marks: List<LandmarkDto>,
        now: Long,
    ) = MapViewDto(
        lastSeq = claims.lastOrNull()?.seq ?: 0,
        atMs = now,
        lands = emptyList(),
        badges = emptyList(),
        holders = holdersOf(world, landmarks),
        players = players(),
        landmarks = marks,
        tracks = emptyMap(),
    )

    /** What every player gets the same of a sync, for the log and the aging of [key]; the land as of [atMs]. */
    private class SharedParts(
        val key: String,
        val atMs: Long,
        val badges: List<BadgeDto>,
        val parts: Map<String, SyncPartDto>,
    )

    /** The last [SharedParts]; under [partsLock], as [ownParts] (each with its key, by part and player). */
    private var sharedParts: SharedParts? = null
    private val ownParts =
        object : LinkedHashMap<String, Pair<String, SyncPartDto>>(OWN_PARTS_CACHE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, SyncPartDto>>) =
                size > OWN_PARTS_CACHE
        }

    /** Never taken under [lock], which is not taken under it either. */
    private val partsLock = Any()

    /**
     * `POST /sync` for [player]: the map without tracks, what every claim did, the standings and, when asked for, their
     * land lost in the last [LOST_MS], and the reactions to landmark photos, as of one moment; only the parts [request]
     * does not have yet ([SyncParts]).
     * What takes work is kept as long as the log and the clock leave it the same.
     */
    fun sync(
        player: PlayerRow,
        request: SyncRequest,
    ): SyncDto {
        val now: Long
        lateinit var state: ClaimState
        lateinit var log: String
        lateinit var mineKey: String
        lateinit var requests: List<JoinRequestDto>
        lateinit var map: MapViewDto
        lateinit var scores: ScoresDto
        lateinit var photoReactions: List<PhotoReactionsDto>
        synchronized(storyLock) {
            lock.withLock {
                // Not before: every claim there is was accepted by then
                now = clock()
                state = storyState()
                log = storyKey()
                requests = joinRequests(player)
                // What is still open or new changes with the clock: the news of a day, a season that becomes final
                val today = claims.count { it.playerId == player.id && now - it.acceptedAtMs <= NEWS_MS }
                val open = claims.count { it.playerId == player.id && Season.isOpenFor(it.acceptedAtMs, now) }
                // "Ran with someone?" is over a day after the later of the two claims, which can be the other player's
                val joinable = claims.count { now - it.acceptedAtMs <= JoinCandidates.WINDOW_MS }
                map = mapWithoutLand(landmarks(player.id), now)
                photoReactions = reactionsFor(player)
                scores = scoresOf(player, now)
                // The news tell the rank, which points growing with time change too
                val rank =
                    scores.current.rows
                        .firstOrNull { it.playerId == player.id }
                        ?.rank
                mineKey = "$log:$today:$open:$joinable:$rank:${Season.of(now).key}:${requests.hashCode()}"
            }
        }
        val parts = LinkedHashMap<String, SyncPartDto>()
        synchronized(partsLock) {
            val shared = sharedPartsOf(state, "$log:${agingOf(state.territory, now)}", now)
            parts += SyncParts.ofMap(map.copy(badges = shared.badges, atMs = shared.atMs))
            parts += shared.parts
            parts[SyncParts.MINE] =
                ownPart(SyncParts.MINE, player, mineKey) {
                    SyncParts.ofMine(personalFactsDto(state, requests, player.id, now, ::askJoinOf))
                }
            if (request.lost) {
                val since = now - LOST_MS
                // Without a call it changes only when a claim gets older than that
                val before = state.claims.count { minuteOf(it.acceptedAtMs) <= minuteOf(since) }
                parts[SyncParts.LOST] =
                    ownPart(SyncParts.LOST, player, "$log:$before") {
                        val land = state.history.lostLand(player.id, since, state.territory)
                        SyncParts.tagged(SyncPartDto(lost = LostDto(polygonsOf(land))))
                    }
            }
        }
        parts += SyncParts.ofScores(scores)
        parts[SyncParts.REACTIONS] = SyncParts.tagged(SyncPartDto(reactions = photoReactions))
        return SyncParts.answer(parts, request)
    }

    /** Call under [partsLock]. */
    private fun sharedPartsOf(
        state: ClaimState,
        key: String,
        now: Long,
    ): SharedParts {
        sharedParts?.takeIf { it.key == key }?.let { return it }
        val lands = SyncParts.ofLands(landsOf(state.territory, now))
        val claims = SyncParts.ofClaims(claimFactsDto(state))
        return SharedParts(key, now, badgesOf(state.territory), claims + lands).also { sharedParts = it }
    }

    /** Part [name] of [player] as worked out for [key], or by [make]. Call under [partsLock]. */
    private fun ownPart(
        name: String,
        player: PlayerRow,
        key: String,
        make: () -> SyncPartDto,
    ): SyncPartDto {
        val slot = "$name:${player.id}"
        ownParts[slot]?.takeIf { it.first == key }?.let { return it.second }
        return make().also { ownParts[slot] = key to it }
    }

    /** The standings now and those of every past season, and the next aging steps of [player]'s land. Under the lock. */
    private fun scoresOf(
        player: PlayerRow,
        now: Long,
    ): ScoresDto {
        val past =
            pastStandings(now).map { s ->
                StandingsDto(
                    s.season.key,
                    s.final,
                    s.rows.filter { it.shownTenths > 0 }.map { standingDto(it, players[it.playerId]) },
                    ended = s.ended,
                )
            }
        val step = nextAgingStep(world.timeline, player.id, now)
        val aging = step?.let { agingStepDto(it, player.id) }
        val soon =
            agingStepsSoon(world.timeline, player.id, now, AGING_TOLD_MS).map {
                if (it == step && aging != null) aging else agingStepDto(it, player.id)
            }
        return ScoresDto(now, standingsAt(null, now), past, aging, soon)
    }

    /**
     * The standings of the seasons over at [now], newest first. A season's points stop growing at its end, so they are
     * worked out again only when the log, the season or whether it is final changed. Call under the lock.
     */
    private fun pastStandings(now: Long): List<Standings> {
        val last = Season.of(now).previous()
        val key = "$viewVersion:${last.key}:${last.isFinal(now)}"
        past?.takeIf { it.first == key }?.let { return it.second }
        return Scoring.history(world.timeline, now).also { past = key to it }
    }

    private var past: Pair<String, List<Standings>>? = null

    /** [step] of [playerId]'s land with that land as it is now, so the web app can show it. Under the lock. */
    private fun agingStepDto(
        step: AgingStep,
        playerId: String,
    ): AgingStepDto {
        val land = agingLand(world.territory, playerId, step)
        return AgingStepDto(
            m2 = step.m2,
            percent = step.percent,
            atMs = step.atMs,
            polygons = polygonsOf(land),
            bounds = boundsOf(listOf(land)),
            fromMs = step.fromMinutes.minOrNull()?.let { it * MS_PER_MINUTE },
        )
    }

    private data class MonthStartParts(
        val tag: String,
        val start: MonthStart,
        val row: PlayerRow,
        val aging: AgingStepDto?,
    )

    /**
     * The world with its history as the stories read it: a copy made under the lock when first needed after the log
     * changed (cheap: the geometries are shared), then read outside it.
     */
    private fun storyState(): ClaimState =
        synchronized(storyLock) {
            val current = story
            val next =
                lock.withLock {
                    val key = storyKey()
                    if (current != null && current.first == key) return current.second
                    val marks = scored().mapTo(HashSet()) { it.id }
                    key to ClaimState.of(world, ArrayList(claims), ArrayList(links), marks, 0)
                }
            frames.clear()
            frameChars = 0
            story = next
            next.second
        }

    /** The playbacks worked out so far may be of claims that count no more; see [playbackLands]. */
    private fun forgetPlaybacks() = synchronized(playbackLands) { playbackLands.clear() }

    /** Replays the whole log from the start, for tests: the world must come out as it was. */
    internal fun replayFromStart() {
        synchronized(storyLock) {
            lock.withLock { replayed = replay(claims, links, scored(), null) }
            story = null
            frames.clear()
            frameChars = 0
            forgetPlaybacks()
        }
    }

    /**
     * Tells the log apart from every other: a claim or link event added, or an approval, changes it (a deletion adds
     * link events). Call under the lock.
     */
    private fun storyKey(): String =
        "${claims.size}:${claims.lastOrNull()?.seq}:${links.size}:${links.lastOrNull()?.seq}:${scored().hashCode()}"

    /**
     * The ETag of [view] for [player]: changes with [viewVersion], with this start of the server and with [extra]
     * (what changes without a call). Call under the lock.
     */
    private fun viewTag(
        view: String,
        player: PlayerRow,
        extra: Int,
    ): String = "\"" + sha256("$view:$bootId:$viewVersion:$extra:${player.id}").take(ETAG_CHARS) + "\""

    /**
     * `POST /import/gpx`: the GPX file [bytes] read and checked as the phone imports it ([Imports.buildRun]), for
     * [player], not saved. The run id is the one the app gives the file ([Imports.runId] of its hash, `#n` after the
     * n-th deletion), so the same file gives the same run: [GpxPreviewDto.alreadyImported] when that run is live on the
     * server (its upload answers what it did). When [player] deleted the run of the file, [GpxPreviewDto.deletedBefore]
     * is set and there is no run unless [again]: then the next id, a new run that claims as of its upload. A file that
     * gives no run is answered with its [GpxRefusals] reason. [GpxPreviewDto.overlapsRunId] is another run of
     * [player]'s on the server (not deleted) overlapping it by at least half of the shorter of the two
     * ([RunChecks.overlappingRun]), [GpxPreviewDto.sameRunId] one that is the same activity, imported another way
     * ([RunChecks.sameImport]).
     */
    fun gpxPreview(
        player: PlayerRow,
        bytes: ByteArray,
        again: Boolean = false,
    ): GpxPreviewDto {
        val hash = Imports.sha256Hex(bytes)
        val sourceKey = Imports.sourceKey(Imports.KIND_GPX, hash)
        val (id, deletedBefore, live) = importSlot(player.id, Imports.KIND_GPX, hash)
        if (deletedBefore && !again) return GpxPreviewDto(deletedBefore = true)

        fun refused(reason: String) = GpxPreviewDto(refusal = reason, deletedBefore = deletedBefore)
        // CPU only, outside the lock
        val track =
            try {
                Gpx.parse(bytes.inputStream())
            } catch (e: GpxException) {
                return refused(
                    when (e.reason) {
                        GpxException.Reason.NoTrack -> GpxRefusals.NO_TRACK
                        GpxException.Reason.NoTimes -> GpxRefusals.NO_TIMES
                        GpxException.Reason.Malformed -> GpxRefusals.UNREADABLE
                    },
                )
            } catch (_: IOException) {
                return refused(GpxRefusals.UNREADABLE)
            }
        val run =
            when (val outcome = Imports.buildRun(id, track.segments, Imports.SOURCE_GPX, clock(), sourceKey)) {
                is ImportOutcome.Ok -> outcome.run
                is ImportOutcome.Stale -> return refused(GpxRefusals.TOO_OLD)
                is ImportOutcome.FromFuture -> return refused(GpxRefusals.FROM_FUTURE)
                ImportOutcome.TooFewPoints -> return refused(GpxRefusals.TOO_FEW_POINTS)
                ImportOutcome.TooManyPoints -> return refused(GpxRefusals.TOO_MANY_POINTS)
                ImportOutcome.TooManySegments -> return refused(GpxRefusals.TOO_MANY_SEGMENTS)
                ImportOutcome.OutOfRange -> return refused(GpxRefusals.OUT_OF_RANGE)
                ImportOutcome.TooLong -> return refused(GpxRefusals.TOO_LONG)
            }
        val mine = lock.withLock { store.liveRunInfosOf(player.id) }.map(::StoredRunInfo)
        return GpxPreviewDto(
            run = run.toUpload(),
            distanceM = run.distanceM,
            durationMs = run.durationMs,
            rideKmh = RunChecks.fastKmh(run),
            overlapsRunId = RunChecks.overlappingRun(run, mine)?.id,
            alreadyImported = live,
            deletedBefore = deletedBefore,
            sameRunId = RunChecks.sameImport(run, mine)?.id,
        )
    }

    /**
     * The run id the next import of [source] (of [kind]: a GPX file's hash, a Garmin activity id) by player [playerId]
     * gets, as the app derives it ([Imports.runId], `#n` after the n-th deletion): the first import not deleted.
     * [ImportSlot.live] when that run is on the server and not deleted; [ImportSlot.deletedBefore] when an earlier
     * import was deleted and this one is not live (importing it is importing it again).
     */
    fun importSlot(
        playerId: String,
        kind: String,
        source: String,
    ): ImportSlot =
        lock.withLock {
            ensureOpen()
            var n = 0
            while (true) {
                val ref = store.findRunRef(importId(kind, playerId, source, n))
                if (ref == null || ref.playerId != playerId || ref.deletedAtMs == null) break
                n++
            }
            val id = importId(kind, playerId, source, n)
            val live = store.findRunRef(id)?.let { it.playerId == playerId && it.deletedAtMs == null } == true
            ImportSlot(id, n > 0 && !live, live)
        }

    /** The id of the [n]-th import again of [source] ([kind]) by [playerId] (0: the first), as the app derives it. */
    private fun importId(
        kind: String,
        playerId: String,
        source: String,
        n: Int,
    ): String = Imports.runId(kind, playerId, if (n == 0) source else "$source#$n")

    /** The player [id], null when unknown. */
    fun player(id: String): PlayerRow? = lock.withLock { players[id] }

    /** The seq of the last claim and of the last link event, 0 for none: where pushes start from ([PushService]). */
    fun logMarks(): Pair<Long, Long> =
        lock.withLock { (claims.lastOrNull()?.seq ?: 0L) to (links.lastOrNull()?.seq ?: 0L) }

    /** The world as the stories read it ([storyState]), for the pushes; read outside the lock, cached. */
    fun claimState(): ClaimState = storyState()

    /** Player [playerId]'s runs on the server, not deleted, without their tracks (for the duplicate check). */
    fun liveRuns(playerId: String): List<RunInfo> =
        lock
            .withLock {
                ensureOpen()
                store.liveRunInfosOf(playerId)
            }.map(::StoredRunInfo)

    /** [block] on the store, under the lock that serialises every call to it (for the Garmin tables). */
    fun <T> withStore(block: (Store) -> T): T =
        lock.withLock {
            ensureOpen()
            block(store)
        }

    /** Set by [close]: later calls on the store fail with [ClosedException], not with SQL errors. */
    @Volatile
    private var closed = false

    /** Throws [ClosedException] once [close]d. Call under the lock. */
    private fun ensureOpen() {
        if (closed) throw ClosedException()
    }

    /** Closes the store once no call is running. */
    override fun close() {
        tracer.shutdownNow()
        saver.shutdown()
        if (!saver.awaitTermination(SAVE_WAIT_S, TimeUnit.SECONDS)) log.warn("The snapshot is not written in time")
        lock.withLock {
            closed = true
            store.close()
        }
    }

    private fun existing(
        player: PlayerRow,
        runId: String,
    ): UploadResult? {
        val run = store.findRunRef(runId) ?: return null
        if (run.playerId != player.id) throw ApiException(409, "run_conflict", "Another player uploaded this run id")
        // Deleted for good: a re-upload (an automation, a phone that lost its sync state) never brings it back
        val acceptedAtMs = run.uploadedAtMs
        if (run.deletedAtMs != null) return UploadResult(runId, run.loops, acceptedAtMs = acceptedAtMs, deleted = true)
        val claim = claimByRun[runId] ?: return UploadResult(runId, run.loops, acceptedAtMs = acceptedAtMs)
        return result(runId, run.loops, claim, world.effects.getValue(claim.seq))
    }

    private fun result(
        runId: String,
        loops: Int,
        claim: ClaimDto,
        effect: ClaimEffect,
    ): UploadResult =
        UploadResult(
            runId,
            loops,
            claim,
            effect.claimM2,
            effect.gainedM2,
            effect.takenFrom,
            jointWith = effect.jointWith,
            sharedWith = if (effect.jointWith == null) emptyList() else effect.owners - claim.playerId,
            sharedM2 = effect.sharedM2,
            acceptedAtMs = claim.acceptedAtMs,
        )

    /** The group a new claim joins, and how it matched. */
    private data class Joint(
        val root: Long,
        val kind: String,
    )

    /**
     * The group [player]'s new claim with [track] joins, if any: other players' claims accepted in the last
     * [JointMatcher.CLAIM_WINDOW_MS] (newest first, at most [MAX_CANDIDATES]; deleted runs and closing claims are
     * skipped) are matched, groups that hold the player already are skipped. Of the groups with a match, the one with
     * the most matched claims wins, then one with a "together" match, then the oldest. Call under the lock.
     */
    private fun findJoint(
        player: PlayerRow,
        track: MatchTrack,
        now: Long,
    ): Joint? {
        val prepared = JointMatcher.Prepared(track)
        val matched = HashMap<Long, MutableList<String>>()
        var looked = 0
        for (k in claims.indices.reversed()) {
            val c = claims[k]
            if (now - c.acceptedAtMs > JointMatcher.CLAIM_WINDOW_MS) break
            // A closing claim (rule 21) is never matched; its run's own claim still is
            if (c.playerId == player.id || c.closing || world.isRetracted(c.seq)) continue
            if (++looked > MAX_CANDIDATES) break
            val root = world.rootOf(c.seq)
            if (player.id in world.groupPlayers(root)) continue
            val other = trackOf(c.runId) ?: continue
            val kind = prepared.match(other) ?: continue
            matched.getOrPut(root) { ArrayList() } += kind
        }
        val best =
            matched.entries.minWithOrNull(
                compareByDescending<Map.Entry<Long, List<String>>> { it.value.size }
                    .thenByDescending { JointKind.TOGETHER in it.value }
                    .thenBy { it.key },
            ) ?: return null
        val kind = if (JointKind.TOGETHER in best.value) JointKind.TOGETHER else JointKind.COURSE
        return Joint(best.key, kind)
    }

    /** The match track of the stored run [runId], from the cache or the database. */
    private fun trackOf(runId: String): MatchTrack? {
        if (runId in tracks) return tracks[runId]
        val run = store.findRun(runId) ?: return null
        val points = GebitesJson.decodeFromString(pointsSerializer, run.trackJson)
        return MatchTrack.of(points, run.segmentStarts).also { tracks[runId] = it }
    }

    private fun checkFresh(req: RunUpload) {
        if (req.imported && !Imports.isFresh(req.endedAtMs, clock())) {
            throw ApiException(422, "stale_import", "Imported runs must have ended in the last 7 days")
        }
    }

    private fun validate(req: RunUpload) {
        fun bad(why: String): Nothing = throw ApiException(400, "bad_run", why)
        if (!isCanonicalUuid(req.id)) bad("The run id is no UUID")
        if (req.points.size !in 2..ApiLimits.MAX_POINTS) bad("A run needs 2 to ${ApiLimits.MAX_POINTS} points")
        if (req.segmentStarts.size > ApiLimits.MAX_SEGMENTS) bad("A run may have ${ApiLimits.MAX_SEGMENTS} pauses")
        if (!validSegmentStarts(req.segmentStarts, req.points.size)) bad("The segment starts are out of order or range")
        if (req.endedAtMs < req.startedAtMs) bad("The run ends before it starts")
        // Plausible times only (no subtraction of client values, so nothing wraps)
        val now = clock()
        // Imports only: a recorded run's start and end come from the phone's wall clock (which may be off) and a run
        // resumed after process death may last days; bad_run is final on the phone, so those stay accepted
        if (req.imported) {
            val runTimes = ApiLimits.EARLIEST_RUN_MS..now + ApiLimits.MAX_RUN_AHEAD_MS
            if (req.startedAtMs !in runTimes || req.endedAtMs !in runTimes) {
                bad("The import's start or end time is implausible")
            }
            if (req.startedAtMs < req.endedAtMs - ApiLimits.MAX_RUN_DURATION_MS) bad("The import lasts over 7 days")
        }
        val pointTimes = ApiLimits.EARLIEST_POINT_MS..now + ApiLimits.MAX_POINT_AHEAD_MS
        if (req.points.any { it.tMs !in pointTimes }) bad("A point's time is implausible")
        val max = ApiLimits.MAX_RUN_LAT
        for (p in req.points) {
            if (!p.lat.isFinite() || !p.lon.isFinite() || p.lat !in -max..max || p.lon !in -180.0..180.0) {
                bad("A point is out of range")
            }
        }
        // On foot: a run spanning more than about 100 km (or the antimeridian) claims nonsense
        val span = ApiLimits.MAX_RUN_SPAN_DEG
        if (req.points.maxOf { it.lat } - req.points.minOf { it.lat } > span ||
            req.points.maxOf { it.lon } - req.points.minOf { it.lon } > span
        ) {
            bad("The run spans more than $span degrees")
        }
    }

    private fun newToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun encode(coords: MultiPolygonCoords): String = GebitesJson.encodeToString(coordsSerializer, coords)

    private fun nameTaken() = ApiException(409, "name_taken", "That name is taken")

    companion object {
        private const val TOKEN_BYTES = 32

        /** The most recent claims of others a new claim is matched against. */
        const val MAX_CANDIDATES = 50

        /** The most open join requests one player may have proposed. */
        const val MAX_OPEN_REQUESTS = 20

        /** Hex characters of a view's ETag (128 bits). */
        private const val ETAG_CHARS = 32

        /** The newest claims whose land taken `GET /view/taken` sends: enough to show where it happened. */
        private const val MAX_TAKEN_SHOWN = 20

        /** How many runs' simplified lines stay in memory. */
        private const val TRACK_LINES_CACHE = 2_000

        /** How many history frames' land ([frameLand]) stays in memory, and at most how many characters of it. */
        private const val FRAME_CACHE = 48
        private const val FRAME_CHARS = 24_000_000L

        /** How long closing waits for the snapshot being written; without it the next start replays more. */
        private const val SAVE_WAIT_S = 5L

        private val OWNER_ONLY = PosixFilePermissions.fromString("rw-------")

        /** How many parts of single players are kept ([ownPart]), two a player. */
        private const val OWN_PARTS_CACHE = 128

        /** How many runs' [RunFacts] stay in memory. */
        private const val RUN_FACTS_CACHE = 512

        /** How many runs' playback loops ([playbackLands]) stay in memory. */
        private const val PLAYBACK_CACHE = 32

        /** How many match tracks stay in memory. */
        private const val TRACK_CACHE = 64

        /** A device's last use is written at most this often. */
        const val LAST_SEEN_EVERY_MS = 60 * 60 * 1000L

        /** The most open pairing codes one player may hold; a new one beyond drops the oldest. */
        const val MAX_OPEN_PAIRINGS = 5

        /** How long after the first registration a repeat with the same registration id returns the player. */
        const val REGISTRATION_REPEAT_MS = 60 * 60 * 1000L
    }
}

/** SHA-256 of [token] as lower-case hex: what the database keeps instead of the token. */
fun sha256(token: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(token.toByteArray())
        .joinToString("") { "%02x".format(it) }

/** The claim of a stored [row]; [UnreadableDataException] naming the row when its geometry does not decode. */
internal fun claimDto(row: ClaimRow): ClaimDto {
    val coordinates =
        try {
            GebitesJson.decodeFromString(coordsSerializer, row.geometryJson)
        } catch (e: IllegalArgumentException) {
            // SerializationException is one too
            throw UnreadableDataException(
                "Claim seq ${row.seq} (run ${row.runId}, player ${row.playerId}) has geometry_json that does not " +
                    "decode: ${e.message}",
                e,
            )
        }
    return ClaimDto(
        row.seq,
        row.playerId,
        row.runId,
        row.acceptedAtMs,
        coordinates,
        row.jointWith,
        row.jointKind,
        row.retracted,
        row.closing,
        row.runEndedAtMs,
    )
}

/**
 * A view's answer: its ETag [tag] and its [body]; [notModified] when the tag was one the request knew (`304`, no
 * body). A null [body] otherwise is an answer without one (`204`).
 */
class TaggedView<out T : Any>(
    val tag: String,
    val body: T?,
    val notModified: Boolean = false,
) {
    companion object {
        fun notModified(tag: String): TaggedView<Nothing> = TaggedView(tag, null, true)
    }
}

/** The minute of [ms]. */
private fun minuteOf(ms: Long): Long = Math.floorDiv(ms, MS_PER_MINUTE)

/** The player and device (its token's [TokenRow.id]) of an authenticated request. */
data class Caller(
    val player: PlayerRow,
    val deviceId: String,
)

/**
 * A device's name as kept: trimmed, without control characters, cut to [DeviceLimits.MAX_LABEL]; blank becomes
 * [DeviceLimits.DEFAULT_LABEL].
 */
internal fun deviceLabel(raw: String?): String {
    val clean = raw.orEmpty().filterNot { it.isISOControl() }.trim()
    if (clean.isEmpty()) return DeviceLimits.DEFAULT_LABEL
    if (clean.length <= DeviceLimits.MAX_LABEL) return clean
    // Never half a surrogate pair
    val max = DeviceLimits.MAX_LABEL
    return clean.substring(0, if (clean[max - 1].isHighSurrogate()) max - 1 else max).trim()
}

/**
 * A pairing code as typed, in the form it was made: lower case, without spaces and dashes; null when that is no code
 * of [DeviceLimits.PAIRING_CODE_LENGTH] characters of [CODE_ALPHABET].
 */
internal fun normalizePairingCode(raw: String): String? {
    val code = raw.filterNot { it.isWhitespace() || it == '-' }.lowercase()
    return code.takeIf { it.length == DeviceLimits.PAIRING_CODE_LENGTH && it.all(CODE_ALPHABET::contains) }
}

/** Whether [s] is a UUID in its canonical form (lower case, with dashes): run, report and registration ids. */
internal fun isCanonicalUuid(s: String): Boolean =
    try {
        UUID.fromString(s).toString() == s
    } catch (_: IllegalArgumentException) {
        false
    }

/** The database holds a row the server cannot read or replay; the message names the row. Restarting does not help. */
class UnreadableDataException(
    message: String,
    cause: Throwable,
) : Exception(message, cause)

private fun PlayerRow.toDto() = PlayerDto(id, name, colorIndex, createdAtMs)

/** A stored run's times as a [RunInfo], for [RunChecks]. */
private class StoredRunInfo(
    row: RunInfoRow,
) : RunInfo {
    override val id = row.id
    override val startedAtMs = row.startedAtMs
    override val endedAtMs = row.endedAtMs
    override val distanceM = 0.0
    override val pausedMs = 0L
    override val imported = row.imported
    override val source: String? = row.source
    override val sourceKey: String? = null
}

/** This landmark with its [LandmarkDto.state] as of [nowMs]. */
private fun LandmarkDto.stateAt(nowMs: Long) = copy(state = Landmarks.stateAt(this, nowMs))

/** The pair's claim seqs, lower first. */
private fun JoinRequestRow.pair() = minOf(fromClaim, toClaim) to maxOf(fromClaim, toClaim)

private fun JoinRequestRow.toDto() =
    JoinRequestDto(
        id,
        fromPlayer,
        fromClaim,
        toPlayer,
        toClaim,
        createdAtMs,
        createdAtMs + JoinCandidates.WINDOW_MS,
        status,
    )

/**
 * Wrong invite codes, limited per client and overall. A client is its IPv4 address or its IPv6 /64 ([inviteKey]):
 * one phone or household usually holds a whole /64, so counting single IPv6 addresses would not limit anything. Per
 * client at most [perClient] failures in [clientWindowMs]; overall at most [overall] in [overallWindowMs], after which
 * nobody can register until the oldest failure leaves the window (registering is rare, and guessing gets no further).
 * Every failure is logged with its client, never with the code that was tried.
 */
internal class InviteLimits(
    clock: () -> Long,
    perClient: Int = 10,
    clientWindowMs: Long = 10 * 60_000L,
    overall: Int = 100,
    overallWindowMs: Long = 60 * 60_000L,
) {
    private val clients = FailureLimiter(clock, perClient, clientWindowMs)
    private val everyone = FailureLimiter(clock, overall, overallWindowMs)
    private var capped = false

    /** One attempt from [remote]: false when it is refused (too many failures); else a [failed] one is counted. */
    @Synchronized
    fun attempt(
        remote: String,
        failed: Boolean,
    ): Boolean {
        val key = inviteKey(remote)
        if (!everyone.allows(ALL)) {
            if (!capped) log.warn("Too many wrong invite codes overall: registering is refused for a while")
            capped = true
            return false
        }
        capped = false
        if (!clients.allows(key)) return false
        if (failed) {
            clients.fail(key)
            everyone.fail(ALL)
            log.warn("Wrong invite code from {}", key)
        }
        return true
    }

    private companion object {
        const val ALL = "*"
    }
}

/**
 * The rate limit key of a client address: an IPv4 address as it is, an IPv6 address as its /64 prefix
 * (`2001:db8:1:2::/64`). Anything that is no IP literal (a forwarded hop that is no address) stays as it is.
 */
internal fun inviteKey(remote: String): String {
    val ip = canonicalIp(remote) ?: return remote
    if (':' !in ip) return ip
    val bytes = InetAddress.getByName(ip).address
    val prefix =
        (0 until IPV6_PREFIX_BYTES step 2).joinToString(":") {
            Integer.toHexString(((bytes[it].toInt() and 0xff) shl 8) or (bytes[it + 1].toInt() and 0xff))
        }
    return "$prefix::/64"
}

private const val IPV6_PREFIX_BYTES = 8

/**
 * Counts failures per key in a sliding window: at [max] failures the key is refused until the oldest leaves the
 * window. Small and in memory. Keys without a failure in the window are swept, so rotating addresses cannot grow it
 * without bound.
 */
internal class FailureLimiter(
    private val clock: () -> Long,
    private val max: Int = 10,
    private val windowMs: Long = 60_000,
    private val sweepAbove: Int = 1_000,
) {
    private val failures = HashMap<String, ArrayDeque<Long>>()

    /** One attempt by [key]: false when it is refused (too many failures); else a [failed] one is counted. */
    @Synchronized
    fun attempt(
        key: String,
        failed: Boolean,
    ): Boolean {
        if (!allows(key)) return false
        if (failed) fail(key)
        return true
    }

    /** Whether [key] may try now (fewer than [max] failures in the window); counts nothing. */
    @Synchronized
    fun allows(key: String): Boolean {
        val now = clock()
        val times = failures[key] ?: return true
        while (times.isNotEmpty() && times.first() <= now - windowMs) times.removeFirst()
        if (times.isEmpty()) failures.remove(key)
        return times.size < max
    }

    /** Counts a failure of [key] now. */
    @Synchronized
    fun fail(key: String) {
        val now = clock()
        if (failures.size >= sweepAbove) sweep(now)
        failures.getOrPut(key) { ArrayDeque() }.addLast(now)
    }

    /** How many keys are tracked (for tests). */
    @get:Synchronized
    val size: Int get() = failures.size

    private fun sweep(now: Long) {
        failures.values.removeAll { it.last() <= now - windowMs }
    }
}
