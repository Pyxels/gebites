package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.PlayerPalette
import de.gebites.core.RunDeletion
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeleteRunResult
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.JointKind
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunUpload
import de.gebites.core.api.StandingDto
import de.gebites.core.api.StandingsDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.nameKey
import de.gebites.core.api.normalizeName
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.imports.Imports
import de.gebites.core.joint.JoinCandidates
import de.gebites.core.joint.JointMatcher
import de.gebites.core.joint.LinkEvents
import de.gebites.core.joint.MatchTrack
import de.gebites.core.loop.LoopDetector
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.World
import de.gebites.core.validSegmentStarts
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.SQLException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** An error the API answers with: HTTP [status] and a stable [code]. */
class ApiException(
    val status: Int,
    val code: String,
    message: String,
) : Exception(message)

private val log = LoggerFactory.getLogger(GameService::class.java)

private val pointsSerializer = ListSerializer(TrackPoint.serializer())
private val coordsSerializer =
    ListSerializer(ListSerializer(ListSerializer(ListSerializer(Double.serializer()))))

/** Exit status when memory can no longer follow the database; systemd restarts the server, which replays. */
const val EXIT_DIVERGED = 70

/**
 * The truth of the shared world, in memory: players, the claim log, the link events and the [World] replayed from
 * them at start (and again after each link event). The database is written first, then memory. Every method holds one
 * lock, except the loop detection of an upload.
 *
 * Joint runs: an upload's claim is matched under the lock against other players' claims of the last
 * [JointMatcher.CLAIM_WINDOW_MS] (see [findJoint]), so two partners uploading at once always see each other.
 *
 * When applying a claim fails after it was committed, memory and database would diverge: [onDiverged] is called
 * (in production it halts the process, so the restart replays the database; tests inject their own).
 */
class GameService(
    private val store: Store,
    private val inviteCode: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onDiverged: (Throwable) -> Unit = { Runtime.getRuntime().halt(EXIT_DIVERGED) },
) : AutoCloseable {
    private val lock = ReentrantLock()
    private val inviteFailures = FailureLimiter(clock)
    private val random = SecureRandom()
    private val players = LinkedHashMap<String, PlayerRow>()

    /** Token hash to player id; a player can hold several tokens. */
    private val byTokenHash = HashMap<String, String>()
    private val claims = ArrayList<ClaimDto>()
    private val claimByRun = HashMap<String, ClaimDto>()
    private val links = ArrayList<LinkEventDto>()

    /** Join requests by id, oldest first. */
    private val requests = LinkedHashMap<String, JoinRequestRow>()
    private var world: World

    /** Match tracks of recent claims by run id, so matching rarely reads tracks from the database. */
    private val tracks =
        object : LinkedHashMap<String, MatchTrack?>(TRACK_CACHE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MatchTrack?>) = size > TRACK_CACHE
        }

    init {
        val started = System.nanoTime()
        store.loadPlayers().forEach { players[it.id] = it }
        store.loadTokens().forEach { byTokenHash[it.tokenHash] = it.playerId }
        store.loadClaims().forEach { row ->
            val dto =
                ClaimDto(
                    row.seq,
                    row.playerId,
                    row.runId,
                    row.acceptedAtMs,
                    GebitesJson.decodeFromString(coordsSerializer, row.geometryJson),
                    row.jointWith,
                    row.jointKind,
                    row.retracted,
                )
            claims += dto
            claimByRun[dto.runId] = dto
        }
        links += store.loadLinkEvents()
        store.loadJoinRequests().forEach { requests[it.id] = it }
        world = World.replay(claims, links)
        log.info(
            "Replayed {} claims and {} link events of {} players in {} ms",
            claims.size,
            links.size,
            players.size,
            (System.nanoTime() - started) / 1_000_000,
        )
    }

    /**
     * Registers a player. [remote] (the client address) counts wrong invite codes: too many in a minute are 429
     * `rate_limited`. A repeat with the same registration id (a canonical UUID), name and colour within
     * [REGISTRATION_REPEAT_MS] of the first returns that player with an additional token; earlier tokens stay valid.
     */
    fun register(
        req: RegisterRequest,
        remote: String = "",
    ): RegisterResponse {
        val wrongCode = !MessageDigest.isEqual(req.inviteCode.toByteArray(), inviteCode.toByteArray())
        if (!inviteFailures.attempt(remote, failed = wrongCode)) {
            throw ApiException(429, "rate_limited", "Too many wrong invite codes, wait a minute")
        }
        if (wrongCode) throw ApiException(403, "bad_invite", "Wrong invite code")
        val name = normalizeName(req.name) ?: throw ApiException(400, "bad_name", "Name must be 1 to 16 characters")
        if (req.colorIndex !in PlayerPalette.colors.indices) throw ApiException(400, "bad_color", "No such colour")
        val registrationHash =
            req.registrationId?.let { id ->
                val canonical =
                    try {
                        UUID.fromString(id).toString() == id
                    } catch (_: IllegalArgumentException) {
                        false
                    }
                if (!canonical) throw ApiException(400, "bad_json", "The registration id is no UUID")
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
                    return@withLock addToken(earlier, token, now)
                }
                // Too late: an ordinary registration, which then meets its name
                if (!same) {
                    throw ApiException(409, "registration_conflict", "This registration id is used already")
                }
            }
            if (players.values.any { nameKey(it.name) == key }) throw nameTaken()
            val row = PlayerRow(UUID.randomUUID().toString(), name, req.colorIndex, now, registrationHash)
            val tokenRow = TokenRow(sha256(token), row.id, now)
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
            byTokenHash[tokenRow.tokenHash] = row.id
            log.info("Registered {} with colour {}", row.name, row.colorIndex)
            RegisterResponse(row.toDto(), token)
        }
    }

    /**
     * A retried registration (the response got lost, or requests arrived out of order): the same player gets another
     * token. Earlier tokens stay valid, so a late original cannot lock out the token the phone saved.
     */
    private fun addToken(
        player: PlayerRow,
        token: String,
        now: Long,
    ): RegisterResponse {
        val row = TokenRow(sha256(token), player.id, now)
        store.insertToken(row)
        byTokenHash[row.tokenHash] = player.id
        log.info("Registration of {} repeated, another token issued", player.name)
        return RegisterResponse(player.toDto(), token)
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
                log.info("{} changed colour to {}", current.name, colorIndex)
            }
            players.getValue(current.id).toDto()
        }
    }

    /** How many players use each palette colour, by palette index. */
    fun colorUsage(): ColorUsageDto =
        lock.withLock {
            val counts = players.values.groupingBy { it.colorIndex }.eachCount()
            ColorUsageDto(PlayerPalette.colors.indices.map { counts[it] ?: 0 })
        }

    /** Every player, oldest first. */
    fun players(): List<PlayerDto> = lock.withLock { players.values.map { it.toDto() } }

    /** The player holding [token], or null. No database access. */
    fun authenticate(token: String): PlayerRow? = lock.withLock { byTokenHash[sha256(token)]?.let(players::get) }

    /**
     * Stores [req] as [player]'s run and claims the land of its loops. Idempotent on the run id: a repeated upload
     * returns the stored result (marked `deleted` once the player deleted it); another player's run with that id is a
     * conflict. An imported run must have ended less than 24 hours before, by the server's clock (rule 8), else 422
     * `stale_import`; this is checked after the idempotency branch, so a retry of an import accepted earlier still gets
     * its stored result.
     */
    fun upload(
        player: PlayerRow,
        req: RunUpload,
    ): UploadResult {
        validate(req)
        lock.withLock { existing(player, req.id)?.let { return it } }
        checkFresh(req)
        // CPU only, outside the lock
        val started = System.nanoTime()
        val loops = LoopDetector.detect(req.points, req.segmentStarts)
        val geometry = LoopDetector.claimGeometry(loops).takeUnless { it.isEmpty }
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
                    loops.size,
                    trackJson,
                    req.segmentStarts,
                )
            val claimInsert = coords?.let { ClaimInsert(now, encode(it), joint?.root, joint?.kind) }
            val seq = store.insertRun(run, claimInsert)
            if (seq != null) tracks[req.id] = track
            val result =
                if (seq == null || coords == null) {
                    UploadResult(req.id, loops.size, acceptedAtMs = now)
                } else {
                    val dto = ClaimDto(seq, player.id, req.id, now, coords, joint?.root, joint?.kind)
                    val effect =
                        try {
                            (world.apply(dto) ?: error("new claim $seq is retracted")).also {
                                claims += dto
                                claimByRun[dto.runId] = dto
                            }
                        } catch (t: Throwable) {
                            // Committed but not in memory: only a restart (replay) brings the two together again
                            log.error("Claim {} is stored but could not be applied; stopping", seq, t)
                            onDiverged(t)
                            throw t
                        }
                    result(req.id, loops.size, dto, effect)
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

    /** Claims with a seq above [after], oldest first, at most [limit] (clamped to 1..[ApiLimits.CLAIMS_PAGE]). */
    fun claimsAfter(
        after: Long,
        limit: Int = ApiLimits.CLAIMS_PAGE,
    ): List<ClaimDto> =
        lock.withLock {
            val n = limit.coerceIn(1, ApiLimits.CLAIMS_PAGE)
            // Insertion point of the first seq above [after]
            var lo = 0
            var hi = claims.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (claims[mid].seq <= after) lo = mid + 1 else hi = mid
            }
            claims.subList(lo, minOf(claims.size, lo + n)).toList()
        }

    /** Link events with a seq above [after], oldest first, at most [limit] (clamped to 1..[ApiLimits.LINKS_PAGE]). */
    fun linksAfter(
        after: Long,
        limit: Int = ApiLimits.LINKS_PAGE,
    ): List<LinkEventDto> =
        lock.withLock {
            val n = limit.coerceIn(1, ApiLimits.LINKS_PAGE)
            var lo = 0
            var hi = links.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (links[mid].seq <= after) lo = mid + 1 else hi = mid
            }
            links.subList(lo, minOf(links.size, lo + n)).toList()
        }

    /**
     * "We didn't run together": voids the link of the joint claim [claimSeq], so it counts as solo from the start
     * (the later claim wins the overlap again) and the world is replayed. Any player of the claim's group may void
     * it within [ApiLimits.DISPUTE_WINDOW_MS] of the link. Idempotent: a claim voided already returns its event.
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
            val linkedAt = world.linkedAt(claim.seq) ?: claim.acceptedAtMs
            if (now - linkedAt > ApiLimits.DISPUTE_WINDOW_MS) {
                throw ApiException(409, "dispute_closed", "Shared land can only be disputed for 24 hours")
            }
            val seq = store.insertLinkEvent(LinkEvents.VOID, claim.seq, null, player.id, now)
            val event = LinkEventDto(seq, LinkEvents.VOID, claim.seq, null, player.id, now)
            try {
                links += event
                world = World.replay(claims, links)
            } catch (t: Throwable) {
                log.error("Link event {} is stored but could not be applied; stopping", seq, t)
                onDiverged(t)
                throw t
            }
            log.info("{} voided the link of claim {} (group {})", player.name, claim.seq, root)
            event
        }

    /**
     * Deletes [player]'s run [runId] for good (rule 15): the run is marked deleted, so uploading it again returns
     * `deleted`, and its claim, if it had one, is retracted by a `retract` link event. Its track and its claim's land
     * are blanked: `/claims` serves the claim marked [ClaimDto.retracted] without coordinates. Replay then skips the claim from
     * the start: the land goes back to whoever held it, points are recomputed, and a group it was the root of falls
     * apart (its members count as solo). Open join requests for the claim are closed. Allowed within
     * [ApiLimits.DELETE_WINDOW_MS] of the upload and while its season is current ([RunDeletion]). Idempotent: a run
     * deleted already returns the same answer. 404 `no_run` (unknown, or another player's), 409 `delete_closed`.
     */
    fun deleteRun(
        player: PlayerRow,
        runId: String,
    ): DeleteRunResult =
        lock.withLock {
            val run = store.findRunRef(runId)
            if (run == null || run.playerId != player.id) throw ApiException(404, "no_run", "No such run of yours")
            val claim = claimByRun[runId]
            run.deletedAtMs?.let { return@withLock DeleteRunResult(runId, it, claim?.seq) }
            val now = clock()
            if (!RunDeletion.isOpen(run.uploadedAtMs, now)) {
                throw ApiException(409, "delete_closed", "Runs can only be deleted for 7 days, within their month")
            }
            expireRequests(now)
            val close =
                if (claim == null) {
                    emptyList()
                } else {
                    requests.values
                        .filter {
                            it.status == JoinStatus.OPEN && (it.fromClaim == claim.seq || it.toClaim == claim.seq)
                        }.map { it.id }
                }
            val seq = store.deleteRun(runId, claim?.seq, player.id, now, close)
            close.forEach { id ->
                requests[id] =
                    requests.getValue(id).copy(status = JoinStatus.EXPIRED, decidedAtMs = now)
            }
            tracks.remove(runId)
            if (claim != null && seq != null) {
                try {
                    // Nobody gets its land any more: served blank and marked, as after a restart
                    val blank = claim.copy(coordinates = emptyList(), retracted = true)
                    claims[claims.indexOfFirst { it.seq == claim.seq }] = blank
                    claimByRun[runId] = blank
                    links += LinkEventDto(seq, LinkEvents.RETRACT, claim.seq, null, player.id, now)
                    world = World.replay(claims, links)
                } catch (t: Throwable) {
                    log.error("Link event {} is stored but could not be applied; stopping", seq, t)
                    onDiverged(t)
                    throw t
                }
            }
            log.info("{} deleted run {} (claim {})", player.name, runId, claim?.seq)
            DeleteRunResult(runId, now, claim?.seq)
        }

    /** The claims deleted by their owners. */
    private fun retracted(): Set<Long> = LinkEvents.retracted(links)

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
            log.info("{} proposed to join claims {} and {}", player.name, fromSeq, toSeq)
            row.toDto()
        }

    /**
     * The recipient accepts join request [id]: a `join` link event links the later claim to the earlier one, and the
     * world is replayed (co-ownership counts from the later claim's acceptance). 404 `no_request`, 403
     * `not_recipient`, 409 `request_closed` (not open or expired), 409 `not_candidate` (the pair no longer qualifies;
     * the request is declined).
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
            val seq = store.acceptJoinRequest(row.id, later, earlier, player.id, now)
            requests[row.id] = row.copy(status = JoinStatus.ACCEPTED, decidedAtMs = now)
            val event = LinkEventDto(seq, LinkEvents.JOIN, later, earlier, player.id, now)
            try {
                links += event
                world = World.replay(claims, links)
            } catch (t: Throwable) {
                log.error("Link event {} is stored but could not be applied; stopping", seq, t)
                onDiverged(t)
                throw t
            }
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

    /** Marks open requests older than [JoinCandidates.WINDOW_MS] as expired. Call under the lock. */
    private fun expireRequests(now: Long) {
        for (row in requests.values.toList()) {
            if (row.status == JoinStatus.OPEN && now - row.createdAtMs >= JoinCandidates.WINDOW_MS) {
                store.setJoinRequestStatus(row.id, JoinStatus.EXPIRED, now)
                requests[row.id] = row.copy(status = JoinStatus.EXPIRED, decidedAtMs = now)
            }
        }
    }

    /** The standings of [season] (default: the current one), every player included. */
    fun standings(season: Season? = null): StandingsDto =
        lock.withLock {
            val now = clock()
            val s = Scoring.standings(world.timeline, season ?: Season.of(now), now, players.keys)
            StandingsDto(
                s.season.key,
                s.final,
                s.rows.map { row ->
                    val p = players[row.playerId]
                    StandingDto(row.rank, row.playerId, p?.name ?: "?", p?.colorIndex ?: -1, row.points, row.areaM2)
                },
            )
        }

    /** Closes the store once no call is running. */
    override fun close() {
        lock.withLock { store.close() }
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
     * [JointMatcher.CLAIM_WINDOW_MS] (newest first, at most [MAX_CANDIDATES]; deleted runs are skipped) are matched,
     * groups that hold the player already are skipped. Of the groups with a match, the one with the most matched claims wins, then one
     * with a "together" match, then the oldest. Call under the lock.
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
            if (c.playerId == player.id || world.isRetracted(c.seq)) continue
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
            throw ApiException(422, "stale_import", "Imported runs must have ended in the last 24 hours")
        }
    }

    private fun validate(req: RunUpload) {
        fun bad(why: String): Nothing = throw ApiException(400, "bad_run", why)
        val canonical =
            try {
                UUID.fromString(req.id).toString() == req.id
            } catch (_: IllegalArgumentException) {
                false
            }
        if (!canonical) bad("The run id is no UUID")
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

        /** How many match tracks stay in memory. */
        private const val TRACK_CACHE = 64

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

private fun PlayerRow.toDto() = PlayerDto(id, name, colorIndex)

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
 * Counts failures per key in a sliding window: at [max] failures the key is refused until the oldest leaves the
 * window. Small and in memory: wrong invite codes per client address. Keys without a failure in the window are
 * swept, so rotating addresses cannot grow it without bound.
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
        val now = clock()
        val times = failures[key]
        if (times != null) {
            while (times.isNotEmpty() && times.first() <= now - windowMs) times.removeFirst()
            if (times.isEmpty()) failures.remove(key)
            if (times.size >= max) return false
        }
        if (failed) {
            if (failures.size >= sweepAbove) sweep(now)
            failures.getOrPut(key) { ArrayDeque() }.addLast(now)
        }
        return true
    }

    /** How many keys are tracked (for tests). */
    @get:Synchronized
    val size: Int get() = failures.size

    private fun sweep(now: Long) {
        failures.values.removeAll { it.last() <= now - windowMs }
    }
}
