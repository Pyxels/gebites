package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.PlayerPalette
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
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
import de.gebites.core.loop.LoopDetector
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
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
 * The truth of the shared world, in memory: players, the claim log and the [World] replayed from it at start. The
 * database is written first, then memory. Every method holds one lock, except the loop detection of an upload.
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
    private val world: World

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
                )
            claims += dto
            claimByRun[dto.runId] = dto
        }
        world = World.replay(claims)
        log.info(
            "Replayed {} claims of {} players in {} ms",
            claims.size,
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

    /** Every player, oldest first. */
    fun players(): List<PlayerDto> = lock.withLock { players.values.map { it.toDto() } }

    /** The player holding [token], or null. No database access. */
    fun authenticate(token: String): PlayerRow? = lock.withLock { byTokenHash[sha256(token)]?.let(players::get) }

    /**
     * Stores [req] as [player]'s run and claims the land of its loops. Idempotent on the run id: a repeated upload
     * returns the stored result; another player's run with that id is a conflict. An imported run must have ended
     * less than 24 hours before, by the server's clock (rule 8), else 422 `stale_import`; this is checked after the
     * idempotency branch, so a retry of an import accepted earlier still gets its stored result.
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
        return lock.withLock {
            // The same id may have arrived meanwhile
            existing(player, req.id)?.let { return it }
            checkFresh(req)
            val now = clock()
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
            val seq = store.insertRun(run, coords?.let { ClaimInsert(now, encode(it)) })
            val result =
                if (seq == null || coords == null) {
                    UploadResult(req.id, loops.size)
                } else {
                    val dto = ClaimDto(seq, player.id, req.id, now, coords)
                    val effect =
                        try {
                            world.apply(dto).also {
                                claims += dto
                                claimByRun[dto.runId] = dto
                            }
                        } catch (t: Throwable) {
                            // Committed but not in memory: only a restart (replay) brings the two together again
                            log.error("Claim {} is stored but could not be applied; stopping", seq, t)
                            onDiverged(t)
                            throw t
                        }
                    UploadResult(req.id, loops.size, dto, effect.claimM2, effect.gainedM2, effect.takenFrom)
                }
            log.info(
                "Run from {}: {} loops, seq {}, {} ms",
                player.name,
                loops.size,
                seq,
                (System.nanoTime() - started) / 1_000_000,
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
        val claim = claimByRun[runId] ?: return UploadResult(runId, run.loops)
        val effect = world.effects.getValue(claim.seq)
        return UploadResult(runId, run.loops, claim, effect.claimM2, effect.gainedM2, effect.takenFrom)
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
