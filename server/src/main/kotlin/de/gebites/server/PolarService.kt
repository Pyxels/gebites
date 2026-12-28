package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import de.gebites.core.api.PolarChecks
import de.gebites.core.api.PolarConnectDto
import de.gebites.core.api.PolarConnectRequest
import de.gebites.core.api.PolarErrors
import de.gebites.core.api.PolarExerciseDto
import de.gebites.core.api.PolarReturn
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.PolarStatus
import de.gebites.core.api.UploadResult
import de.gebites.core.fit.Fit
import de.gebites.core.fit.FitException
import de.gebites.core.gpx.Gpx
import de.gebites.core.gpx.GpxException
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.FetchRules
import de.gebites.core.imports.Imports
import de.gebites.core.polar.HttpPolarApi
import de.gebites.core.polar.PolarApi
import de.gebites.core.polar.PolarError
import de.gebites.core.polar.PolarExercise
import de.gebites.core.polar.PolarGrant
import de.gebites.core.polar.PolarListed
import de.gebites.core.polar.PolarRules
import de.gebites.core.polar.PolarToken
import de.gebites.core.polar.PolarWebhook
import de.gebites.core.polar.PolarWebhookCreated
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

private val log = LoggerFactory.getLogger(PolarService::class.java)

/** An exercise a check looked at, with what became of it (one of [FetchOutcomes]). */
@Serializable
data class PolarSeen(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val sport: String,
    val outcome: String,
    val runId: String? = null,
    val distanceM: Double? = null,
    val kmh: Int? = null,
    val overlapRunId: String? = null,
)

/** Downloads of one exercise that gave no file yet (or failed), and when it ended (for pruning). */
@Serializable
data class PolarFileTries(
    val tries: Int,
    val endMs: Long,
)

/**
 * The server's memory of one player's Polar checks: when the last check ran, how it went (one of [PolarStatus]), the
 * backoff, and every exercise seen in the last 7 days.
 */
@Serializable
data class PolarCheckState(
    val lastCheckedMs: Long? = null,
    val status: String = PolarStatus.NOT_CHECKED,
    /** No check before this (rate limit, or failures in a row). */
    val retryAtMs: Long? = null,
    val failures: Int = 0,
    val rateLimits: Int = 0,
    val activities: List<PolarSeen> = emptyList(),
    /** Exercises whose file Polar did not serve yet, by id, until given up as unreadable. */
    val fileFailures: Map<String, PolarFileTries> = emptyMap(),
) {
    fun seen(id: String): PolarSeen? = activities.firstOrNull { it.id == id }

    /** [seen] added, or put in place of the entry with its id. */
    fun with(seen: PolarSeen): PolarCheckState =
        copy(activities = activities.filter { it.id != seen.id } + seen, fileFailures = fileFailures - seen.id)

    /** Without exercises (and failed files) that ended before [beforeMs]. */
    fun pruned(beforeMs: Long): PolarCheckState =
        copy(
            activities = activities.filter { it.endMs >= beforeMs },
            fileFailures = fileFailures.filterValues { it.endMs >= beforeMs },
        )

    /** Whether Polar withdrew the access or its consents are missing: no checks until the player connects again. */
    val stopped: Boolean get() = status == PolarStatus.REVOKED || status == PolarStatus.CONSENTS
}

/** A player's link to Polar: the token sealed for the player, and the check state. */
private data class PolarLink(
    val playerId: String,
    val polarUserId: Long,
    val memberId: String,
    val sealedToken: String,
    val connectedAtMs: Long,
    val state: PolarCheckState,
) {
    fun toRow() =
        PolarLinkRow(
            playerId,
            polarUserId.toString(),
            memberId,
            sealedToken,
            connectedAtMs,
            GebitesJson.encodeToString(PolarCheckState.serializer(), state),
        )

    override fun toString(): String = "PolarLink(playerId=$playerId, polarUserId=$polarUserId, sealedToken=<sealed>)"
}

/** What a callback stored: the player's [old] link, if any. */
private class Stored(
    val old: PolarLink?,
)

/** A "Connect Polar" waiting for Polar to send player [playerId] back, until [untilMs]. */
private class PendingConnect(
    val playerId: String,
    val untilMs: Long,
)

/**
 * Polar on the server (concept rules 34 to 37): players connect their Polar account (OAuth with Polar AccessLink) and
 * the server fetches their runs, walks and hikes from then on, when the host configured Polar ([config]; else nothing
 * is offered, `polar_off`). The access token is kept sealed ([SecretVault] with the host's Polar secret, for its
 * player) in the database, never logged or sent back; nor are codes, states or the client secret.
 *
 * The checks import as for Garmin ([FetchedImport]): new exercises of the last 8 days with a route, FIT first and GPX
 * when there is no FIT track, under the run id `Imports.runId("polar", playerId, exerciseId)` with source `polar`;
 * rides and duplicates are skipped and listed with Import anyway, deleted runs come back only through Import again.
 * Polar's webhook asks for a check of its player; besides, every player is checked every [PolarChecks.POLL_MINUTES]
 * and on Check now. A 401 (the player disconnected in Polar Flow) or 403 (consents) stops the checks until they
 * connect again; a 429 holds every player's checks until Polar's reset. Disconnecting deletes the link and asks Polar
 * to withdraw it once; links an admin removed are withdrawn once the server runs ([drainRevocations]).
 *
 * The background ([CheckLoop]) also sets up the client's webhook ([setUpWebhook]) unless [PolarConfig.webhook] is off.
 * [api] is Polar ([HttpPolarApi]; tests pass a local server).
 */
class PolarService(
    private val game: GameService,
    private val config: PolarConfig?,
    api: PolarApi? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    idleMs: Long = IDLE_MS,
    gapMs: Long = GAP_MS,
) : AutoCloseable {
    private val vault = config?.let { SecretVault(it.sealSecret, SALT, INFO) }
    private val api: PolarApi? = api ?: config?.let { HttpPolarApi(it.clientId, it.clientSecret) }
    private val links = ConcurrentHashMap<String, PolarLink>()
    private val pending = ConcurrentHashMap<String, PendingConnect>()
    private val random = SecureRandom()
    private val fetched = FetchedImport(game)

    /** Told about the runs the background checks import or skip by themselves (the pushes); not on Check now. */
    @Volatile
    var listener: FetchListener? = null

    /**
     * Players who pressed Check now since their last check began: what the next check fetches is on their screen, not
     * pushed. Taken by that check as it begins, and dropped with a request that goes unchecked.
     */
    private val byHand: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val unknownSports: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Held while a callback looks for another player's link to the same Polar account and stores its own. */
    private val connecting = Any()
    private val loop =
        CheckLoop("gebites-polar", clock, idleMs, gapMs, {
            ApiException(409, PolarErrors.BUSY, "Polar is being checked for you: try again in a moment")
        })

    /** No call to Polar before this, for any player: Polar's rate limits are per client. */
    @Volatile
    private var globalRetryAtMs = 0L

    @Volatile
    private var revocationsDrained = false

    @Volatile
    private var webhookDueAtMs = 0L
    private var webhookFailures = 0

    /** Polar, refused once closing: no call starts after [close]. */
    private val polar: PolarApi
        get() {
            loop.running()
            return checkNotNull(api)
        }

    /** Whether the host offers it (Polar is configured). */
    val offered: Boolean get() = vault != null

    /** The server's public address (the web app), empty when Polar is off. */
    val publicUrl: String get() = config?.publicUrl.orEmpty()

    private val redirectUri: String get() = "$publicUrl/api/v1/polar/callback"

    init {
        if (vault != null) {
            for (row in game.withStore { it.loadPolarLinks() }) {
                val userId = row.polarUserId.toLongOrNull() ?: continue
                links[row.playerId] =
                    PolarLink(row.playerId, userId, row.memberId, row.sealedToken, row.connectedAtMs, stateOf(row))
            }
            val unreadable = links.values.count { vault.open(it.playerId, it.sealedToken) == null }
            if (unreadable > 0) {
                log.warn(
                    "{} of {} Polar links do not open with this secret (was it changed?): their players have to " +
                        "connect again",
                    unreadable,
                    links.size,
                )
            }
        }
    }

    private fun stateOf(row: PolarLinkRow): PolarCheckState =
        try {
            GebitesJson.decodeFromString(PolarCheckState.serializer(), row.stateJson)
        } catch (_: SerializationException) {
            // Starts over: the next check lists the exercises again, their runs are found by id
            PolarCheckState()
        } catch (_: IllegalArgumentException) {
            PolarCheckState()
        }

    /** `GET /me/polar`. */
    fun state(player: PlayerRow): PolarStateDto = stateOf(player.id, clock())

    /**
     * `POST /me/polar/connect`: a state for Polar's page, valid [PolarRules.STATE_TTL_MS] and once (a new one
     * replaces the player's earlier one), and the address of that page. Connected with a working status: 409; a
     * withdrawn access or missing consents can be connected again.
     */
    fun connect(
        player: PlayerRow,
        req: PolarConnectRequest,
    ): PolarConnectDto {
        val config = config ?: throw off()
        if (!req.acceptedConsent) throw ApiException(400, PolarErrors.CONSENT, "The notice has to be accepted first")
        val link = links[player.id]
        if (link != null && !link.state.stopped) {
            throw ApiException(409, PolarErrors.CONNECTED, "Your Polar account is connected already")
        }
        val now = clock()
        pending.entries.removeIf { it.value.playerId == player.id || it.value.untilMs < now }
        val bytes = ByteArray(STATE_BYTES).also(random::nextBytes)
        val state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        pending[hash(state)] = PendingConnect(player.id, now + PolarRules.STATE_TTL_MS)
        return PolarConnectDto(PolarRules.authorizeUrl(config.clientId, redirectUri, state))
    }

    /**
     * `GET /polar/callback`: Polar sends the player back with a [code] (or an [error]) and the [state] of [connect].
     * The state is used up first; the code is exchanged, the player registered with the client, and the token kept
     * sealed. Answers how it ended (one of [PolarReturn]); never throws.
     */
    fun callback(
        code: String?,
        state: String?,
        error: String?,
    ): String {
        if (vault == null) return PolarReturn.FAILED
        val now = clock()
        val waiting =
            state?.takeIf { it.isNotEmpty() && it.length <= MAX_STATE_CHARS }?.let {
                pending.remove(
                    hash(it),
                )
            }
        if (waiting == null || waiting.untilMs < now) return PolarReturn.EXPIRED
        if (error != null) return if (error == "access_denied") PolarReturn.DENIED else PolarReturn.FAILED
        if (code.isNullOrEmpty() || code.length > MAX_CODE_CHARS) return PolarReturn.FAILED
        val player = game.player(waiting.playerId) ?: return PolarReturn.FAILED
        return try {
            connected(player, code, now)
        } catch (e: PolarError) {
            log.warn("Connecting Polar for {} failed: {}", player.name, e.message)
            PolarReturn.FAILED
        } catch (_: Stopping) {
            PolarReturn.FAILED
        } catch (_: ClosedException) {
            PolarReturn.FAILED
        } catch (e: ApiException) {
            log.warn("Connecting Polar for {} failed: {}", player.name, e.code)
            PolarReturn.FAILED
        }
    }

    /** The rest of [callback] for [player] with [code]: PolarErrors other than of the registration go up. */
    private fun connected(
        player: PlayerRow,
        code: String,
        nowMs: Long,
    ): String {
        val vault = checkNotNull(vault)
        val grant: PolarGrant = polar.exchange(code, redirectUri)
        val memberId = memberId()
        val userId =
            try {
                polar.register(grant.token, memberId)
            } catch (_: PolarError.AlreadyRegistered) {
                grant.xUserId
            } catch (_: PolarError.Consents) {
                log.info("Polar consents of {} are not accepted", player.name)
                return PolarReturn.CONSENTS
            }
        val stored =
            loop.serving(player.id) {
                // One link per Polar account: looked at and stored at once, so two players cannot both take it
                synchronized(connecting) {
                    val taken = links.values.any { it.polarUserId == userId && it.playerId != player.id }
                    if (taken) {
                        null
                    } else {
                        Stored(
                            putLink(player, userId, memberId, vault.seal(player.id, grant.token.value), nowMs),
                        )
                    }
                }
            }
        if (stored == null) {
            log.warn("{} connected a Polar account another player has connected already", player.name)
            return PolarReturn.FAILED
        }
        val old = stored.old
        log.info("{} connected Polar", player.name)
        // Another Polar account before: its access is withdrawn once, failures ignored (the same account keeps it)
        if (old != null && old.polarUserId != userId) withdraw(old.playerId, old.polarUserId, old.sealedToken)
        return PolarReturn.CONNECTED
    }

    /** Stores [player]'s new link (in place of an earlier one) and asks for its first check; the earlier link. */
    private fun putLink(
        player: PlayerRow,
        userId: Long,
        memberId: String,
        sealedToken: String,
        nowMs: Long,
    ): PolarLink? {
        val old = links[player.id]
        val link = PolarLink(player.id, userId, memberId, sealedToken, nowMs, PolarCheckState())
        game.withStore { it.putPolarLink(link.toRow()) }
        links[player.id] = link
        loop.request(player.id, nowMs)
        return old
    }

    /**
     * `POST /me/polar/check` (Check now): asks the background for a check at once and answers the state; 429
     * `too_soon` within [PolarChecks.CHECK_NOW_MIN_GAP_MS] of the last check. A withdrawn access, a rate limit not over
     * yet, a check asked for already or one under way answer the state as it is.
     */
    fun checkNow(player: PlayerRow): PolarStateDto {
        if (vault == null) throw off()
        loop.tryLocked(player.id) {
            val link = links[player.id] ?: throw notConnected()
            val now = clock()
            val state = link.state
            val last = state.lastCheckedMs
            if (last != null && now - last in 0 until PolarChecks.CHECK_NOW_MIN_GAP_MS) {
                throw ApiException(429, PolarErrors.TOO_SOON, "Polar was checked a moment ago")
            }
            if (!state.stopped && !waiting(state, now)) {
                // Also onto a check asked for already: whatever asked for it, its result is on screen now
                byHand += player.id
                if (!loop.requested.containsKey(player.id)) loop.request(player.id, now)
            }
        }
        if (!links.containsKey(player.id)) throw notConnected()
        return stateOf(player.id, clock())
    }

    /**
     * `POST /me/polar/disconnect`: the link goes at once, then Polar is asked once to withdraw the access (failures
     * are logged and ignored). Answers the state; nothing to do without a link. Also when the host no longer offers it.
     */
    fun disconnect(player: PlayerRow): PolarStateDto {
        val link =
            loop.serving(player.id) {
                loop.requested.remove(player.id)
                byHand.remove(player.id)
                links.remove(player.id)?.also {
                    game.withStore { store -> store.deletePolarLink(player.id) }
                    log.info("{} disconnected Polar", player.name)
                }
            }
        if (link != null) withdraw(link.playerId, link.polarUserId, link.sealedToken)
        return stateOf(player.id, clock())
    }

    /** Asks Polar once to withdraw the access of [polarUserId] sealed for [playerId]; failures logged and ignored. */
    private fun withdraw(
        playerId: String,
        polarUserId: Long,
        sealedToken: String,
    ) {
        val token = vault?.open(playerId, sealedToken)?.let(::PolarToken) ?: return
        if (api == null || loop.stopping) return
        try {
            api.deregister(token, polarUserId)
        } catch (e: PolarError) {
            log.warn("Polar did not withdraw an access: {}", e.message)
        }
    }

    /**
     * `POST /me/polar/import/{exerciseId}`: Import anyway on a skipped exercise, or with [again] Import again on one
     * whose run the player deleted. Downloaded again and imported without the checks while it is less than 7 days
     * old; answers the upload's result. 404 `no_activity`, 409 `too_old`, 422 `not_importable`, 502 `polar_failed`.
     */
    fun importExercise(
        player: PlayerRow,
        exerciseId: String,
        again: Boolean,
    ): UploadResult {
        val vault = vault ?: throw off()
        return loop.serving(player.id) {
            val link = links[player.id] ?: throw notConnected()
            val now = clock()
            val state = link.state
            val seen = state.seen(exerciseId) ?: throw noActivity()
            val slot = game.importSlot(player.id, Imports.KIND_POLAR, exerciseId)
            val allowed =
                if (again) {
                    slot.deletedBefore
                } else {
                    seen.outcome in FetchOutcomes.SKIPPED &&
                        !slot.deletedBefore
                }
            if (!allowed) throw noActivity()
            if (!Imports.isFresh(seen.endMs, now)) throw tooOld()
            if (state.stopped) throw polarFailed("Polar withdrew the access")
            if (waiting(state, now)) throw polarFailed("Polar asked to wait")
            val token = vault.open(player.id, link.sealedToken)?.let(::PolarToken)
            if (token == null) {
                save(link.copy(state = state.copy(status = PolarStatus.REVOKED, retryAtMs = null)))
                throw polarFailed("Polar has to be connected again")
            }

            fun settle(outcome: String) = save(link.copy(state = state.with(seen.copy(outcome = outcome))))
            val track =
                try {
                    track(token, exerciseId)
                } catch (e: PolarError) {
                    log.warn("Polar import by hand for {} failed: {}", player.name, e.message)
                    save(link.copy(state = failed(state, e, now)))
                    throw polarFailed("Polar did not serve the file")
                }
            val segments =
                when (track) {
                    is Track.Ok -> {
                        track.segments
                    }

                    is Track.No -> {
                        settle(track.outcome)
                        throw notImportable()
                    }

                    Track.Missing -> {
                        settle(FetchOutcomes.UNREADABLE)
                        throw notImportable()
                    }
                }
            val done =
                fetched.importFetched(
                    player,
                    Imports.KIND_POLAR,
                    exerciseId,
                    Imports.SOURCE_POLAR,
                    segments,
                    slot.id,
                    now,
                    checks = false,
                )
            if (done !is FetchResult.Imported) {
                val outcome = (done as? FetchResult.No)?.outcome
                outcome?.let(::settle)
                throw if (outcome == FetchOutcomes.STALE) tooOld() else notImportable()
            }
            val outcome = if (done.result.deleted) FetchOutcomes.DELETED else FetchOutcomes.IMPORTED
            val imported =
                seen.copy(
                    startMs = done.run.startedAtMs,
                    endMs = done.run.endedAtMs,
                    outcome = outcome,
                    runId = done.result.runId,
                    distanceM = done.run.distanceM,
                )
            save(link.copy(state = state.with(imported)))
            log.info("{} imported a Polar exercise by hand{}", player.name, if (again) " again" else "")
            done.result
        }
    }

    /**
     * `POST /polar/webhook` with the raw [body] and its headers: a PING is answered 200 and does nothing; an exercise
     * notice with a valid [signature] asks for a check of its player (at most one a minute); a bad or missing signature
     * is 401. Answers the HTTP status.
     */
    fun webhook(
        event: String?,
        signature: String?,
        body: ByteArray,
    ): Int {
        if (vault == null) return 404
        val json =
            try {
                GebitesJson.parseToJsonElement(body.decodeToString()) as? JsonObject
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        val kind = json?.get("event")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        if (event.equals(PING, ignoreCase = true) || kind == PING) return 200
        val row = game.withStore { it.polarWebhook() }
        val secret = row?.let { vault.open(WEBHOOK_AAD, it.sealedSecret) }
        if (secret == null) {
            log.warn("A Polar notice came, but no webhook secret is kept: ignored")
            return 200
        }
        if (!PolarRules.signatureOk(secret, body, signature)) return 401
        if (kind != HttpPolarApi.EXERCISE) return 200
        val userId = json["user_id"]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() } ?: return 200
        val link = links.values.firstOrNull { it.polarUserId == userId } ?: return 200
        if (link.state.stopped) return 200
        val now = clock()
        val at = maxOf(now, (link.state.lastCheckedMs ?: 0L) + NOTICE_GAP_MS, failingUntil(link.state))
        // Coalesced: an earlier request stays
        val asked = loop.requested[link.playerId]
        if (asked == null || asked > at) loop.request(link.playerId, at)
        return 200
    }

    /** Starts the checks in the background; nothing when the host does not offer Polar. */
    fun start() {
        if (vault == null) return
        loop.start(::round)
        // The first round at once: withdrawals left from a removal, and the webhook
        loop.wakeUp()
    }

    /** One round of the background: withdrawals first (once), the webhook when due, then the next due player. */
    private fun round(): Boolean {
        if (!revocationsDrained) drainRevocations()
        if (config?.webhook == true && clock() >= webhookDueAtMs) {
            try {
                setUpWebhook()
                webhookFailures = 0
                webhookDueAtMs = clock() + WEBHOOK_RECHECK_MS
            } catch (_: Stopping) {
                return false
            } catch (e: Exception) {
                // Polar's errors name the call and the status only; anything else (the database) backs off too, so
                // the players' checks still run
                log.warn("Setting up the Polar webhook failed: {}", (e as? PolarError)?.message ?: e.javaClass.name)
                webhookDueAtMs = clock() + FetchRules.backoff(WEBHOOK_RETRY_MS, webhookFailures++)
                (e as? PolarError.RateLimited)?.let { limited(it, clock()) }
            }
        }
        return runDue()
    }

    /**
     * Asks Polar to withdraw every access an admin removal left (one try each, the row goes either way). The
     * background calls it once after the start; tests call it directly.
     */
    fun drainRevocations() {
        val vault = vault ?: return
        revocationsDrained = true
        for (row in game.withStore { it.polarRevocations() }) {
            val userId = row.polarUserId.toLongOrNull()
            // Connected again meanwhile (by another player): withdrawing would end that registration too
            val linked = userId != null && links.values.any { it.polarUserId == userId }
            if (userId != null && !linked) withdraw(row.playerId, userId, row.sealedToken)
            game.withStore { it.deletePolarRevocation(row.polarUserId) }
            if (vault.open(row.playerId, row.sealedToken) == null) log.warn("A removed Polar link did not open")
        }
    }

    /**
     * Makes sure Polar notifies the server of new exercises: the client's webhook at `<publicUrl>/api/v1/polar/webhook`
     * with its secret kept sealed. None, or none whose secret is kept: every other one deleted and ours created (one
     * per client). Ours at another address: deleted and created anew (`HttpURLConnection` cannot PATCH). Ours
     * deactivated (7 days without a delivery): activated. Polar errors go up. The background calls it; tests directly.
     */
    fun setUpWebhook() {
        val vault = vault ?: return
        val url = "${config?.publicUrl}/api/v1/polar/webhook"
        val stored = game.withStore { it.polarWebhook() }
        val keptSecret = stored?.let { vault.open(WEBHOOK_AAD, it.sealedSecret) }
        val hooks: List<PolarWebhook> = polar.webhooks()
        val ours = hooks.firstOrNull { it.id == stored?.webhookId }?.takeIf { keptSecret != null }
        when {
            ours == null -> {
                for (hook in hooks) polar.deleteWebhook(hook.id)
                createWebhook(url)
            }

            ours.url != url -> {
                polar.deleteWebhook(ours.id)
                createWebhook(url)
            }

            !ours.active -> {
                polar.activateWebhook()
                log.info("Activated the Polar webhook again")
            }
        }
    }

    private fun createWebhook(url: String) {
        val vault = checkNotNull(vault)
        // The secret comes only now: kept before anything else can fail
        val created: PolarWebhookCreated = polar.createWebhook(url)
        val row =
            PolarWebhookRow(created.id, created.url.ifEmpty { url }, vault.seal(WEBHOOK_AAD, created.secret), clock())
        game.withStore { it.putPolarWebhook(row) }
        log.info("Created the Polar webhook for {}", url)
    }

    /**
     * Checks the most overdue player whose check is due, if any; whether one was checked. The background loop calls
     * it; tests call it directly.
     */
    fun runDue(): Boolean {
        if (vault == null) return false
        return loop.runDue(links.keys.toList(), { id -> links[id]?.let(::dueAt) }) { id ->
            val player = game.player(id)
            if (player == null) {
                links.remove(id)
                loop.requested.remove(id)
                byHand.remove(id)
                log.warn("Dropped the Polar checks of unknown player {}", id)
                return@runDue false
            }
            val ran =
                loop.tryLocked(player.id, waitMs = 0) {
                    val link = links[player.id] ?: return@tryLocked false
                    val at = clock()
                    if ((dueAt(link) ?: return@tryLocked false) > at) return@tryLocked false
                    loop.marking(player.id) { check(player, link, at) }
                    true
                }
            ran == true
        }
    }

    /** Tells [listener] about [notice]; its failures never end a check. */
    private fun tellListener(notice: FetchNotice) {
        try {
            listener?.fetched(notice)
        } catch (e: RuntimeException) {
            log.error("Telling about a Polar import failed", e)
        }
    }

    /** Stops the checks: no call to Polar starts any more, and the check under way ends with its next one. */
    override fun close() {
        loop.close()
    }

    /** Whether [state] waits for a rate limit at [nowMs] (the player's own, or Polar's for the whole client). */
    private fun waiting(
        state: PolarCheckState,
        nowMs: Long,
    ) = globalRetryAtMs > nowMs || (state.status == PolarStatus.RATE_LIMITED && (state.retryAtMs ?: 0) > nowMs)

    /** Until when [state] waits after failures in a row: checks asked for by Polar keep to it (Check now does not). */
    private fun failingUntil(state: PolarCheckState): Long =
        state.retryAtMs.takeIf { state.status == PolarStatus.FAILING } ?: 0L

    /** When [link]'s next check is due: hourly, not before a backoff or Polar's rate limit; null: never. */
    private fun dueAt(link: PolarLink): Long? {
        val state = link.state
        if (state.stopped) return null
        val asked = loop.requested[link.playerId]
        val limitedUntil =
            maxOf(state.retryAtMs.takeIf { state.status == PolarStatus.RATE_LIMITED } ?: 0L, globalRetryAtMs)
        if (asked != null) return maxOf(asked, limitedUntil)
        val next = state.lastCheckedMs?.let { it + PolarChecks.POLL_MINUTES * MINUTE_MS } ?: 0L
        return maxOf(next, state.retryAtMs ?: 0L, globalRetryAtMs)
    }

    /** What becomes of a listed exercise in [look]. */
    private sealed interface Look {
        data class Seen(
            val seen: PolarSeen,
        ) : Look

        /** Its file is not there yet (or Polar failed to serve it): tried again in a few minutes. */
        data class Later(
            val tries: PolarFileTries,
        ) : Look

        /** Tried again at the next check (a clock that is off for now). */
        data object Skip : Look
    }

    /**
     * One check of [player]'s [link] at [nowMs]: the exercises of the last 8 days, each new one looked at, the state
     * saved after each and at the end. Call under the player's lock.
     */
    private fun check(
        player: PlayerRow,
        link: PolarLink,
        nowMs: Long,
    ) {
        val vault = vault ?: return
        loop.requested.remove(player.id)
        val tell = !byHand.remove(player.id)
        val token = vault.open(player.id, link.sealedToken)?.let(::PolarToken)
        if (token == null) {
            log.warn("The Polar link of {} does not open with this secret: it has to be connected again", player.name)
            save(
                link.copy(
                    state = link.state.copy(lastCheckedMs = nowMs, status = PolarStatus.REVOKED, retryAtMs = null),
                ),
            )
            return
        }
        var state = link.state.copy(lastCheckedMs = nowMs)
        var recheckAt: Long? = null
        try {
            for (exercise in polar.exercises(token)) {
                val listed = listed(exercise, nowMs) ?: continue
                if (state.seen(exercise.id) != null) continue
                if (exercise.offsetMissing) {
                    log.info(
                        "A Polar exercise of {} has no UTC offset: taken as UTC",
                        player.name,
                    )
                }
                when (val look = look(player, listed, state, token, nowMs, tell)) {
                    is Look.Seen -> {
                        state = state.with(look.seen)
                        save(link.copy(state = state))
                    }

                    is Look.Later -> {
                        state = state.copy(fileFailures = state.fileFailures + (exercise.id to look.tries))
                        recheckAt = nowMs + FILE_RETRY_MS
                    }

                    Look.Skip -> {}
                }
            }
            state = state.copy(status = PolarStatus.OK, retryAtMs = null, failures = 0, rateLimits = 0)
        } catch (_: Stopping) {
            log.info("Polar check for {} cut off by stopping", player.name)
        } catch (e: PolarError) {
            log.warn("Polar check for {} failed: {}", player.name, e.message)
            state = failed(state, e, nowMs)
        } catch (e: Exception) {
            // A bug, or the database: a failure with its backoff, not the end of the checks
            log.error("Polar check for {} failed", player.name, e)
            state = failed(state, PolarError.Local(e.javaClass.simpleName), nowMs)
        } finally {
            try {
                save(link.copy(state = state.pruned(nowMs - FetchRules.KEEP_MS)))
            } catch (_: ClosedException) {
                log.info("Polar check for {} not saved: the server is stopping", player.name)
            }
        }
        recheckAt?.let { at ->
            if (!state.stopped &&
                !loop.requested.containsKey(player.id)
            ) {
                loop.request(player.id, maxOf(at, failingUntil(state)))
            }
        }
    }

    /** [exercise] as listed at [nowMs], an unknown sport logged once. */
    private fun listed(
        exercise: PolarExercise,
        nowMs: Long,
    ): PolarListed? {
        if (PolarRules.unknownSport(exercise)) {
            val sport = exercise.detailedSportInfo.orEmpty().take(MAX_SPORT_CHARS)
            if (unknownSports.size < MAX_UNKNOWN_SPORTS && unknownSports.add(sport)) {
                log.info("Polar sport {} is not imported", sport)
            }
        }
        return PolarRules.listed(exercise, nowMs)
    }

    /**
     * What becomes of [listed]: what was seen (a run imported on the way), a file to try again, or nothing for now.
     * Polar errors other than a missing or failing file go up.
     */
    private fun look(
        player: PlayerRow,
        listed: PolarListed,
        state: PolarCheckState,
        token: PolarToken,
        nowMs: Long,
        tell: Boolean,
    ): Look {
        val exercise = listed.exercise
        val id = exercise.id

        fun seen(
            outcome: String,
            runId: String? = null,
            run: de.gebites.core.RecordedRun? = null,
            kmh: Int? = null,
            overlapRunId: String? = null,
        ) = Look.Seen(
            PolarSeen(
                id = id,
                startMs = run?.startedAtMs ?: listed.startMs,
                endMs = run?.endedAtMs ?: listed.endMs,
                sport = listed.type,
                outcome = outcome,
                runId = runId,
                distanceM = run?.distanceM ?: exercise.distance,
                kmh = kmh,
                overlapRunId = overlapRunId,
            ),
        )

        val slot = game.importSlot(player.id, Imports.KIND_POLAR, id)
        if (slot.deletedBefore) return seen(FetchOutcomes.DELETED)
        if (slot.live) return seen(FetchOutcomes.IMPORTED, slot.id)
        if (!listed.hasRoute) return seen(FetchOutcomes.NO_GPS)
        if (!Imports.isFresh(listed.endMs, nowMs)) return seen(FetchOutcomes.STALE)
        if (fetched.waits(slot.id, nowMs)) return Look.Skip
        val track =
            try {
                track(token, id)
            } catch (e: PolarError.Server) {
                log.info("Polar failed to serve a file of {}: {}", player.name, e.message)
                Track.Missing
            }
        val segments =
            when (track) {
                is Track.Ok -> {
                    track.segments
                }

                is Track.No -> {
                    return seen(track.outcome)
                }

                Track.Missing -> {
                    // Not there yet (Polar still processing it), or failing: a few more tries, then given up
                    val tries = (state.fileFailures[id]?.tries ?: 0) + 1
                    val upload = exercise.uploadMs
                    val young = upload == null || nowMs - upload < FILE_WAIT_MS
                    if (tries >= FetchRules.FILE_TRIES || !young) return seen(FetchOutcomes.UNREADABLE)
                    return Look.Later(PolarFileTries(tries, listed.endMs))
                }
            }
        val done =
            fetched.importFetched(
                player,
                Imports.KIND_POLAR,
                id,
                Imports.SOURCE_POLAR,
                segments,
                slot.id,
                nowMs,
                checks = true,
            )
        if (tell) fetchNotice(player.id, Imports.SOURCE_POLAR, id, done)?.let(::tellListener)
        return when (done) {
            is FetchResult.No -> {
                done.outcome?.let { seen(it) } ?: Look.Skip
            }

            is FetchResult.Skipped -> {
                val fast = done.outcome == FetchOutcomes.SKIPPED_FAST
                log.info("Skipped a Polar exercise of {} ({})", player.name, if (fast) "fast" else "duplicate")
                seen(done.outcome, run = done.run, kmh = done.kmh, overlapRunId = done.overlapRunId)
            }

            is FetchResult.Imported -> {
                if (done.result.deleted) {
                    seen(FetchOutcomes.DELETED)
                } else {
                    log.info("Imported a Polar run of {}", player.name)
                    seen(FetchOutcomes.IMPORTED, done.result.runId, done.run)
                }
            }
        }
    }

    /** The track of an exercise's file, or why there is none. */
    private sealed interface Track {
        data class Ok(
            val segments: List<List<TrackPoint>>,
        ) : Track

        data class No(
            val outcome: String,
        ) : Track

        /** Polar has no file (yet). */
        data object Missing : Track
    }

    /**
     * The track of exercise [id]: its FIT file, else (none, unreadable, without points) its GPX file. Polar errors
     * other than a missing or unreadable file go up.
     */
    private fun track(
        token: PolarToken,
        id: String,
    ): Track {
        var missing = false
        try {
            val fit = Fit.decode(polar.fit(token, id))
            if (fit.points.isNotEmpty()) return Track.Ok(fit.segments)
        } catch (_: PolarError.NotFound) {
            missing = true
        } catch (_: PolarError.Malformed) {
            // Tried as GPX
        } catch (_: FitException) {
            // Tried as GPX
        }
        return try {
            val gpx = Gpx.parse(polar.gpx(token, id).inputStream())
            if (gpx.segments.all { it.isEmpty() }) Track.No(FetchOutcomes.NO_GPS) else Track.Ok(gpx.segments)
        } catch (_: PolarError.NotFound) {
            if (missing) Track.Missing else Track.No(FetchOutcomes.UNREADABLE)
        } catch (_: PolarError.Malformed) {
            Track.No(FetchOutcomes.UNREADABLE)
        } catch (e: GpxException) {
            Track.No(if (e.reason == GpxException.Reason.NoTrack) FetchOutcomes.NO_GPS else FetchOutcomes.UNREADABLE)
        }
    }

    /** [state] after the error [e] at [nowMs]: the status, and when to try again. */
    private fun failed(
        state: PolarCheckState,
        e: PolarError,
        nowMs: Long,
    ): PolarCheckState =
        when (e) {
            is PolarError.Rejected -> {
                state.copy(status = PolarStatus.REVOKED, retryAtMs = null, failures = 0)
            }

            is PolarError.Consents -> {
                state.copy(status = PolarStatus.CONSENTS, retryAtMs = null, failures = 0)
            }

            is PolarError.RateLimited -> {
                val until = limited(e, nowMs, state.rateLimits)
                state.copy(status = PolarStatus.RATE_LIMITED, retryAtMs = until, rateLimits = state.rateLimits + 1)
            }

            else -> {
                val failures = state.failures + 1
                state.copy(
                    status = PolarStatus.FAILING,
                    failures = failures,
                    retryAtMs = FetchRules.failureWaitMs(failures)?.let { nowMs + it },
                )
            }
        }

    /** Holds every check until Polar's rate limit [e] is over; until when. */
    private fun limited(
        e: PolarError.RateLimited,
        nowMs: Long,
        rateLimits: Int = 0,
    ): Long {
        val until = nowMs + FetchRules.rateLimitWaitMs(e.retryAfterMs, rateLimits)
        globalRetryAtMs = maxOf(globalRetryAtMs, until)
        return until
    }

    /** Keeps [link] in memory and in the database. Call under its player's lock. */
    private fun save(link: PolarLink) {
        links[link.playerId] = link
        game.withStore { it.updatePolarState(link.playerId, link.toRow().stateJson) }
    }

    /** What `GET /me/polar` answers for player [playerId] at [nowMs]. */
    private fun stateOf(
        playerId: String,
        nowMs: Long,
    ): PolarStateDto {
        val link = links[playerId] ?: return PolarStateDto(offered = offered)
        val state = link.state
        return PolarStateDto(
            offered = offered,
            connected = true,
            connectedAtMs = link.connectedAtMs,
            status = state.status,
            lastCheckedMs = state.lastCheckedMs,
            nextCheckMs = if (offered) dueAt(link)?.coerceAtLeast(nowMs) else null,
            checking = loop.requested.containsKey(playerId) || playerId in loop.checking,
            activities =
                state.activities
                    .filter { it.endMs >= nowMs - FetchRules.LIST_WINDOW_MS }
                    .sortedByDescending { it.startMs }
                    .map { row(playerId, it, nowMs) },
        )
    }

    private fun row(
        playerId: String,
        seen: PolarSeen,
        nowMs: Long,
    ): PolarExerciseDto {
        val listed = fetched.listRow(playerId, Imports.KIND_POLAR, seen.id, seen.outcome, seen.endMs, nowMs)
        return PolarExerciseDto(
            id = seen.id,
            startMs = seen.startMs,
            endMs = seen.endMs,
            sport = seen.sport,
            outcome = listed.outcome,
            runId = seen.runId.takeIf { listed.outcome == FetchOutcomes.IMPORTED },
            distanceM = seen.distanceM,
            kmh = seen.kmh,
            overlapRunId = seen.overlapRunId,
            importUntilMs = listed.importUntilMs,
        )
    }

    /** A random member id for the registration: 16 hex characters, nothing of the player. */
    private fun memberId(): String =
        ByteArray(MEMBER_ID_BYTES).also(random::nextBytes).joinToString("") {
            "%02x".format(it)
        }

    private fun off() = ApiException(403, PolarErrors.OFF, "This server does not fetch Polar runs")

    private fun notConnected() = ApiException(409, PolarErrors.NOT_CONNECTED, "Polar is not connected")

    private fun noActivity() = ApiException(404, PolarErrors.NO_ACTIVITY, "No such exercise to import")

    private fun tooOld() = ApiException(409, PolarErrors.TOO_OLD, "Imported runs must have ended in the last 7 days")

    private fun notImportable() = ApiException(422, PolarErrors.NOT_IMPORTABLE, "The exercise gives no run")

    private fun polarFailed(why: String) = ApiException(502, PolarErrors.FAILED, why)

    companion object {
        /** Nobody due: looked at again this often. */
        const val IDLE_MS = 60_000L

        /** Between two checks in a row (several players due at once): spread out. */
        const val GAP_MS = 10_000L

        /** A notice of Polar asks for a check at most this soon after the last one. */
        const val NOTICE_GAP_MS = 60_000L

        /** A file not there yet is tried again after this. */
        const val FILE_RETRY_MS = 5 * 60_000L

        /** A file missing this long after the exercise reached Polar is given up. */
        const val FILE_WAIT_MS = 2 * 60 * 60_000L

        /** The webhook is looked at again this often (Polar deactivates it after 7 days without a delivery). */
        const val WEBHOOK_RECHECK_MS = 24 * 60 * 60_000L

        /** A failed webhook setup is tried again after this, doubling. */
        const val WEBHOOK_RETRY_MS = 60_000L

        /** The ids of exercises imported by hand: what AccessLink gives, nothing to escape. */
        val EXERCISE_ID = Regex("[A-Za-z0-9_-]{1,64}")

        const val PING = "PING"
        const val WEBHOOK_AAD = "webhook"
        const val SALT = "gebites polar vault"
        const val INFO = "polar-token aes-256-gcm v1"

        private const val MINUTE_MS = 60_000L
        private const val STATE_BYTES = 32
        private const val MEMBER_ID_BYTES = 8
        private const val MAX_STATE_CHARS = 256
        private const val MAX_CODE_CHARS = 2048
        private const val MAX_SPORT_CHARS = 64
        private const val MAX_UNKNOWN_SPORTS = 100

        /** SHA-256 of a state in hex: only that is kept. */
        private fun hash(state: String): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(state.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
