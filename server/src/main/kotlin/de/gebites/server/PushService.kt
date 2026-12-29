package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackNoticeDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.PushErrors
import de.gebites.core.api.PushKeyDto
import de.gebites.core.api.PushMessageDto
import de.gebites.core.api.PushOpenDto
import de.gebites.core.api.PushScreens
import de.gebites.core.api.PushSubscriptionDto
import de.gebites.core.api.PushUnsubscribeDto
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.Imports
import de.gebites.core.notify.AcceptedNotice
import de.gebites.core.notify.FeedbackNotices
import de.gebites.core.notify.FollowNotice
import de.gebites.core.notify.FollowNotices
import de.gebites.core.notify.ImportNotices
import de.gebites.core.notify.JoinNotice
import de.gebites.core.notify.JoinNotices
import de.gebites.core.notify.LandmarkNotice
import de.gebites.core.notify.LandmarkNotices
import de.gebites.core.notify.OpenLoop
import de.gebites.core.notify.ReactionNotice
import de.gebites.core.notify.ReactionNotices
import de.gebites.core.notify.SeasonNotice
import de.gebites.core.notify.SeasonResult
import de.gebites.core.notify.SharedNotice
import de.gebites.core.notify.SharedNotices
import de.gebites.core.notify.TakenNotices
import de.gebites.core.notify.advanceSeen
import de.gebites.core.notify.seasonNotice
import de.gebites.core.notify.wrapUpSeason
import de.gebites.core.push.WebPush
import de.gebites.core.score.DECIMAL_POINTS_BELOW
import de.gebites.core.story.ClaimState
import de.gebites.core.territory.OwnerSet
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.security.KeyPair
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

private val log = LoggerFactory.getLogger(PushService::class.java)

/** One push to a push service: [body] POSTed to [endpoint] with [headers]. */
class PushRequest(
    val endpoint: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    override fun toString(): String = "PushRequest(endpoint=${redactEndpoint(endpoint)}, ${body.size} bytes)"
}

/** Hands pushes to push services: the HTTP status of the answer; [IOException] when there is none. */
fun interface PushSender {
    fun send(request: PushRequest): Int
}

/** [PushSender] over HTTPS: no redirects, [timeoutMs] to connect and to read, the answer's body not read beyond a bit. */
class HttpPushSender(
    private val timeoutMs: Int = TIMEOUT_MS,
) : PushSender {
    override fun send(request: PushRequest): Int {
        val connection = URI(request.endpoint).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.useCaches = false
            request.headers.forEach(connection::setRequestProperty)
            connection.setFixedLengthStreamingMode(request.body.size)
            connection.outputStream.use { it.write(request.body) }
            val status = connection.responseCode
            // Only so the connection can be kept; what the push service says is not needed
            try {
                (if (status >= HTTP_ERROR) connection.errorStream else connection.inputStream)?.use {
                    it.readNBytes(MAX_ANSWER_BYTES)
                }
            } catch (_: IOException) {
                // The status is all that counts
            }
            return status
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val HTTP_ERROR = 400
        const val MAX_ANSWER_BYTES = 4 * 1024
    }
}

/** The host of [endpoint] only, for logs: the rest of an endpoint is a capability to push to the browser. */
fun redactEndpoint(endpoint: String): String =
    try {
        URI(endpoint).host ?: "?"
    } catch (_: URISyntaxException) {
        "?"
    }

/** A push to a player's devices; [offScreenOnly]: what the map says, not to a device with it on screen. */
private class Outgoing(
    val message: PushMessageDto,
    val offScreenOnly: Boolean,
)

/**
 * What was pushed to a player already, kept as JSON (the push state): the last claim seq ([lastSeq]) and link event
 * seq ([lastLinkSeq]) looked at, the join requests told ([requestIds]), the landmark proposals told ([landmarkIds];
 * null: no baseline yet), the player's own rejected proposals told ([rejectedIds]; null: no baseline yet, as in a
 * state from before rejections), the newest season told or passed over ([seasonKey]), the land taken since the
 * map was last on screen, per taker key ([unseenTaken], m²), for a feedback admin the reports of others told
 * ([feedbackIds]; null: none yet, as for every other player), and the reactions to the player's photos told
 * ([reactionIds]; null: a state from before there were any).
 */
@Serializable
data class PushState(
    val lastSeq: Long,
    val lastLinkSeq: Long,
    val requestIds: Set<String> = emptySet(),
    val landmarkIds: Set<String>? = null,
    val seasonKey: String? = null,
    val unseenTaken: Map<String, Double> = emptyMap(),
    val rejectedIds: Set<String>? = null,
    val feedbackIds: Set<String>? = null,
    val reactionIds: Set<Long>? = null,
)

/**
 * Web Push to the web app (see `PushDto`): the server tells subscribed web apps what the Android app's background sync
 * notifies, in the same words, worked out with the same core rules (`core.notify`) from the server's state: land
 * taken (one push per taker, the totals adding up until the map is on screen again), runs shared, runs of followed
 * players that claimed land, join requests and
 * accepted joins, landmark proposals that need the player's vote and the player's own rejected ones, reactions to the
 * player's landmark photos, the season's final standings, the runs the server's Garmin and Polar checks imported or skipped by themselves, and to a feedback
 * admin ([PlayerRow.feedbackAdmin]) the reports of others in [feedback].
 *
 * Push is on only with the server's public address ([publicUrl], the VAPID contact); the VAPID key pair is made once
 * and kept in the database, so subscriptions survive restarts. A browser's subscription belongs to the device that
 * handed it over: signing the device out, or removing the player, removes it.
 *
 * A pass ([runPass]) looks at every player with a subscription, a few seconds after a change of the game
 * ([GameService.onChange]) or a fetched run, and every [PERIOD_MS] besides (a season becoming final, requests
 * expiring), on one thread of its own. What was told is written before it is sent (at most once). The first
 * subscription of a player sets the watermarks to now ([baseline]), so the past never pushes. A device whose map is
 * on screen (its `GET /view/map` within [ON_SCREEN_MS]: the web app polls it only while visible) gets no pushes of
 * land taken, landmark proposals and fetched runs (the map says it); the player's other subscribed devices do, and
 * these count as told all the same. With every subscribed device on screen none is sent (as Android in the
 * foreground). Rejections of the player's own proposals, reactions to their photos, the season's final standings and feedback reports go to every
 * device, one push per report. A player who became a feedback admin (the admin command, with the server stopped) is
 * told of the reports received since the server started. A map
 * fetch on any device starts the totals of land taken again.
 *
 * Pushes go out through [sender] ([HttpPushSender]; tests pass a fake): a subscription the push service no longer
 * knows (404, 410), or one refused [MAX_FAILURES] times in a row (another 4xx but 429), is removed; other failures
 * are logged and the push is dropped (no retries). Endpoints are logged by host only, keys never. Dates in texts are
 * in [zone] (the server does not know the browser's).
 */
class PushService(
    private val game: GameService,
    private val publicUrl: String?,
    private val sender: PushSender = HttpPushSender(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val debounceMs: Long = DEBOUNCE_MS,
    random: SecureRandom = SecureRandom(),
    private val feedback: FeedbackStore? = null,
) : AutoCloseable {
    /** Whether the server pushes. */
    val enabled: Boolean get() = publicUrl != null

    private val keys: KeyPair? = publicUrl?.let { vapidKeys(random) }
    private val states = ConcurrentHashMap<String, PushState>()

    /** When each device last fetched the map, by device id, in memory only. */
    private val mapSeen = ConcurrentHashMap<String, Long>()

    /** The 4xx answers (but 404, 410 and 429) in a row by endpoint, in memory only. */
    private val failures = ConcurrentHashMap<String, Int>()

    /** Runs fetched by the background checks, told with the next pass. */
    private val fetched = ConcurrentLinkedQueue<FetchNotice>()

    /** Serialises the changes of [states] and their writes. */
    private val stateLock = Any()

    /** One pass at a time. */
    private val passLock = Any()

    /** When the server started: a feedback admin made while it was stopped is told of the reports after it. */
    private val startedMs = clock()
    private val scheduled = AtomicBoolean(false)

    @Volatile
    private var executor: ScheduledExecutorService? = null

    init {
        if (enabled) {
            for ((playerId, json) in game.withStore { it.loadPushStates() }) {
                try {
                    states[playerId] = GebitesJson.decodeFromString(PushState.serializer(), json)
                } catch (_: SerializationException) {
                    log.warn("The push state of player {} does not read: it starts again", playerId)
                } catch (_: IllegalArgumentException) {
                    log.warn("The push state of player {} does not read: it starts again", playerId)
                }
            }
        }
    }

    /** The VAPID key pair from the database, made (from [random]) and stored when there is none yet. */
    private fun vapidKeys(random: SecureRandom): KeyPair {
        val row =
            game.withStore { store ->
                store.serverKey(VAPID_KEY) ?: run {
                    val made = WebPush.newKeyPair(random)
                    store.putServerKeyIfAbsent(
                        ServerKeyRow(
                            VAPID_KEY,
                            WebPush.encode(WebPush.privateBytes(made.private as ECPrivateKey)),
                            WebPush.encode(WebPush.publicBytes(made.public as ECPublicKey)),
                            clock(),
                        ),
                    )
                }
            }
        return WebPush.keyPair(
            checkNotNull(WebPush.decode(row.privateKey)),
            checkNotNull(WebPush.decode(row.publicKey)),
        )
    }

    /** `GET /push/key`: the VAPID public key; 404 `push_off` when the server does not push. */
    fun publicKey(): PushKeyDto {
        val keys = keys ?: throw off()
        return PushKeyDto(WebPush.encode(WebPush.publicBytes(keys.public as ECPublicKey)))
    }

    /**
     * `PUT /push/subscription`: [caller]'s device takes the subscription [req] (in place of the same browser's earlier
     * one, any player's); at most [MAX_SUBSCRIPTIONS] per player, the oldest go. The player's first subscription sets
     * the baseline. 404 `push_off`, 400 `bad_subscription`.
     */
    fun subscribe(
        caller: Caller,
        req: PushSubscriptionDto,
    ) {
        if (!enabled) throw off()
        val row =
            subscriptionRow(caller, req) ?: throw ApiException(400, PushErrors.BAD_SUBSCRIPTION, "Bad subscription")
        val player = caller.player
        synchronized(stateLock) {
            val first = game.withStore { store -> store.loadPushSubscriptions().none { it.playerId == player.id } }
            // Before the subscription is in, so no pass finds it without a baseline
            if (first || !states.containsKey(player.id)) save(player.id, baseline(player, clock()))
            game.withStore { it.putPushSubscription(row, MAX_SUBSCRIPTIONS) }
        }
        log.info("{} subscribed a device to pushes ({})", player.name, redactEndpoint(row.endpoint))
    }

    /** `DELETE /push/subscription`: [caller]'s player's subscription with [req]'s endpoint goes; idempotent. */
    fun unsubscribe(
        caller: Caller,
        req: PushUnsubscribeDto,
    ) {
        if (game.withStore { it.deletePushSubscription(req.endpoint, caller.player.id) }) {
            failures.remove(req.endpoint)
            log.info("{} unsubscribed a device from pushes", caller.player.name)
        }
    }

    /**
     * [caller]'s device fetched the map: it is on screen there now, and the land taken so far has been seen (by the
     * player: the totals start again for all their devices).
     */
    fun mapViewed(caller: Caller) {
        if (!enabled) return
        mapSeen[caller.deviceId] = clock()
        val playerId = caller.player.id
        val state = states[playerId] ?: return
        if (state.unseenTaken.isEmpty()) return
        synchronized(stateLock) {
            val now = states[playerId] ?: return
            if (now.unseenTaken.isNotEmpty()) save(playerId, now.copy(unseenTaken = emptyMap()))
        }
    }

    /** A background check fetched a run by itself: told with the next pass. */
    fun fetched(notice: FetchNotice) {
        if (!enabled) return
        fetched += notice
        changed()
    }

    /** The game changed: a pass in [debounceMs], unless one is due already. */
    fun changed() {
        val executor = executor ?: return
        if (!scheduled.compareAndSet(false, true)) return
        try {
            executor.schedule({
                scheduled.set(false)
                safePass()
            }, debounceMs, TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Closing
        }
    }

    /** Starts the passes (on changes of [game], fetched runs of [garmin] and [polar], and every [PERIOD_MS]). */
    fun start(
        garmin: GarminService? = null,
        polar: PolarService? = null,
    ) {
        log.info("Push is {}", if (enabled) "on" else "off")
        if (!enabled || executor != null) return
        val thread =
            Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "gebites-push").apply { isDaemon = true }
            }
        executor = thread
        game.onChange = ::changed
        garmin?.listener = FetchListener(::fetched)
        polar?.listener = FetchListener(::fetched)
        thread.scheduleWithFixedDelay(::safePass, PERIOD_MS, PERIOD_MS, TimeUnit.MILLISECONDS)
    }

    private fun safePass() {
        try {
            runPass()
        } catch (_: ClosedException) {
            // The server is stopping
        } catch (e: Exception) {
            log.error("A push pass failed", e)
        }
    }

    /**
     * One pass: every player with a subscription gets what is new since their push state, each push sent to each of
     * their subscriptions. The background runs it; tests call it directly.
     */
    fun runPass() {
        if (!enabled) return
        synchronized(passLock) {
            val news = generateSequence { fetched.poll() }.toList().groupBy { it.playerId }
            val subscriptions = game.withStore { it.loadPushSubscriptions() }.groupBy { it.playerId }
            if (subscriptions.isEmpty()) return
            val state = game.claimState()
            val names = game.players().associate { it.id to it.name }
            for ((playerId, subs) in subscriptions) {
                val player = game.player(playerId) ?: continue
                val now = clock()
                val onScreen = subs.mapTo(HashSet()) { it.deviceId }.filterTo(HashSet()) { onScreen(it, now) }
                val messages =
                    try {
                        messages(player, state, names, news[playerId].orEmpty(), subs.all { it.deviceId in onScreen })
                    } catch (e: ClosedException) {
                        throw e
                    } catch (e: RuntimeException) {
                        log.error("The pushes of {} failed", player.name, e)
                        continue
                    }
                if (messages.isNotEmpty()) send(player, subs, messages, onScreen)
            }
        }
    }

    /** Whether device [deviceId] fetched the map within [ON_SCREEN_MS] of [nowMs]. */
    private fun onScreen(
        deviceId: String,
        nowMs: Long,
    ): Boolean = mapSeen[deviceId]?.let { nowMs - it in 0 until ON_SCREEN_MS } == true

    /**
     * What is new for [player] in [state] since their push state, with the runs fetched for them ([news]); the push
     * state advanced and written before anything is sent. What the map says is left out when it is on screen on every
     * subscribed device ([allOnScreen]), else marked for the devices without it on screen ([Outgoing.offScreenOnly]).
     * A feedback admin is told of the reports of others.
     */
    private fun messages(
        player: PlayerRow,
        state: ClaimState,
        names: Map<String, String>,
        news: List<FetchNotice>,
        allOnScreen: Boolean,
    ): List<Outgoing> {
        val me = player.id
        val now = clock()
        val requests = game.joinRequests(player)
        val landmarks = game.landmarks(me)
        val follows = game.follows(player).since()
        val reactions = game.reactions(player).body.orEmpty()
        val out = ArrayList<Outgoing>()
        val toAll = { m: PushMessageDto -> out += Outgoing(m, offScreenOnly = false) }
        val offScreen = { m: PushMessageDto -> out += Outgoing(m, offScreenOnly = true) }
        synchronized(stateLock) {
            val before = states[me] ?: baseline(player, now).also { save(me, it) }
            var st = before
            // Land taken and runs shared (SyncEngine.notifyTaken)
            val seq = state.claims.maxOfOrNull { it.seq } ?: 0L
            if (seq > st.lastSeq) {
                val taken = TakenNotices.collect(state.effects.values, me, st.lastSeq)
                val shared = SharedNotices.collect(state, me, st.lastSeq, now)
                val followed = FollowNotices.collect(state, me, follows, st.lastSeq, now)
                st =
                    st.copy(
                        lastSeq = seq,
                        unseenTaken = if (allOnScreen) emptyMap() else TakenNotices.merge(st.unseenTaken, taken),
                    )
                shared.forEach { toAll(sharedMessage(it, state, me, names)) }
                // Runs of followed players: to every device, nothing on the map says it
                followed.forEach { toAll(followMessage(it, names)) }
                if (!allOnScreen) taken.keys.forEach { offScreen(takenMessage(it, st.unseenTaken.getValue(it), names)) }
            }
            // Join requests and accepted joins (SyncEngine.notifyJoins)
            val fresh = JoinNotices.toNotify(requests, me, st.requestIds, state, now)
            val accepted = JoinNotices.accepted(state, me, st.lastLinkSeq)
            val ids = requests.mapTo(HashSet()) { it.id }
            st =
                st.copy(
                    requestIds = (st.requestIds intersect ids) + fresh.map { it.requestId },
                    lastLinkSeq = maxOf(st.lastLinkSeq, state.links.maxOfOrNull { it.seq } ?: 0L),
                )
            fresh.forEach { toAll(joinMessage(it, requests, state, names)) }
            accepted.forEach { toAll(acceptedMessage(it, state, me, names)) }
            // Landmark proposals (SyncEngine.notifyLandmarks): told once, never the ones from before the baseline
            val proposals = LandmarkNotices.toNotify(landmarks, me, st.landmarkIds, now)
            st = st.copy(landmarkIds = LandmarkNotices.notifiedAfter(landmarks, me, st.landmarkIds, proposals, now))
            if (!allOnScreen) proposals.forEach { offScreen(landmarkMessage(it, names)) }
            // Own proposals rejected (SyncEngine.notifyLandmarks): told once, never the ones from before the baseline
            val rejected = LandmarkNotices.rejectedToNotify(landmarks, me, st.rejectedIds, now)
            st =
                st.copy(
                    rejectedIds = LandmarkNotices.rejectedNotifiedAfter(landmarks, me, st.rejectedIds, rejected, now),
                )
            // To every device, also with the map on screen: nothing on the map says it (as the season's push)
            rejected.forEach { toAll(rejectedMessage(it)) }
            // Reactions to my photos (SyncEngine.notifyReactions): to every device, nothing on the map says them. A state
            // from before there were any has told none, and none can be older than it
            val toldIds = st.reactionIds.orEmpty()
            val reacted = ReactionNotices.toNotify(reactions, landmarks, me, toldIds)
            st = st.copy(reactionIds = ReactionNotices.notifiedAfter(reactions, landmarks, me, toldIds, reacted))
            reacted.forEach { toAll(reactionMessage(it, names)) }
            // Last month's final standings (SeasonNotifier): the server's state is always current. Never as in the
            // foreground, also with the map on screen: the web app's recap opens once per device, the push tells
            // every device
            when (val notice = seasonNotice(state.timeline, me, now, now, st.seasonKey, null, false, true)) {
                SeasonNotice.Wait -> {
                    Unit
                }

                is SeasonNotice.MarkOnly -> {
                    st = st.copy(seasonKey = advanceSeen(st.seasonKey, notice.season.key))
                }

                is SeasonNotice.Post -> {
                    st = st.copy(seasonKey = advanceSeen(st.seasonKey, notice.result.season.key))
                    toAll(seasonMessage(notice.result))
                }
            }
            // Runs fetched by the server's checks (GarminNotifier): not to a device with the map on screen
            if (!allOnScreen) {
                news.forEach { notice -> fetchMessage(notice, state, names, now)?.let(offScreen) }
            }
            // Feedback reports of others to an admin (SyncEngine.notifyFeedback): to every device, nothing on the map
            // says it. The first pass as an admin starts at the server's start; one no longer an admin drops the set
            val reports = feedback?.takeIf { player.feedbackAdmin }?.notices(me, now, names)
            if (reports == null) {
                st = st.copy(feedbackIds = null)
            } else {
                val notified = st.feedbackIds ?: FeedbackNotices.baseline(reports, startedMs)
                val told = FeedbackNotices.toNotify(reports, notified)
                st = st.copy(feedbackIds = FeedbackNotices.notifiedAfter(reports, notified, told))
                told.forEach { toAll(feedbackMessage(it)) }
            }
            if (st != before) save(me, st)
        }
        return out
    }

    /**
     * The push state of [player]'s first subscription at [nowMs]: everything there is counts as told, so only what
     * comes later pushes (the open join requests and pending proposals included, a season final already, and for a
     * feedback admin the reports of others there are).
     */
    private fun baseline(
        player: PlayerRow,
        nowMs: Long,
    ): PushState {
        val (seq, linkSeq) = game.logMarks()
        val requests = JoinNotices.incoming(game.joinRequests(player), player.id, nowMs).mapTo(HashSet()) { it.id }
        val landmarks = game.landmarks(player.id)
        val reports = feedback?.takeIf { player.feedbackAdmin }?.notices(player.id, nowMs)
        return PushState(
            lastSeq = seq,
            lastLinkSeq = linkSeq,
            requestIds = requests,
            landmarkIds = LandmarkNotices.notifiedAfter(landmarks, player.id, null, emptyList(), nowMs),
            rejectedIds = LandmarkNotices.rejectedNotifiedAfter(landmarks, player.id, null, emptyList(), nowMs),
            seasonKey = wrapUpSeason(nowMs)?.key,
            feedbackIds = reports?.let { FeedbackNotices.baseline(it, null) },
            reactionIds =
                ReactionNotices.notifiedAfter(
                    game.reactions(player).body.orEmpty(),
                    landmarks,
                    player.id,
                    null,
                    emptyList(),
                ),
        )
    }

    /** Keeps [state] as [playerId]'s, in memory and in the database. Call under [stateLock]. */
    private fun save(
        playerId: String,
        state: PushState,
    ) {
        game.withStore { it.putPushState(playerId, GebitesJson.encodeToString(PushState.serializer(), state)) }
        states[playerId] = state
    }

    /**
     * Sends each of [messages] to each of [subscriptions], but what the map says to devices with it [onScreen]; one the
     * push service no longer knows, or refuses again and again, goes. A failure skips that message only.
     */
    private fun send(
        player: PlayerRow,
        subscriptions: List<PushSubscriptionRow>,
        messages: List<Outgoing>,
        onScreen: Set<String>,
    ) {
        val keys = keys ?: return
        val subject = checkNotNull(publicUrl)
        for (sub in subscriptions) {
            val uaPublic = WebPush.decode(sub.p256dh) ?: continue
            val auth = WebPush.decode(sub.auth) ?: continue
            val visible = sub.deviceId in onScreen
            for (out in messages) {
                if (out.offScreenOnly && visible) continue
                val gone =
                    try {
                        sendOne(player, sub, out.message, uaPublic, auth, keys, subject)
                    } catch (e: ClosedException) {
                        throw e
                    } catch (e: Exception) {
                        log.warn("A push to {} failed: {}", redactEndpoint(sub.endpoint), e.javaClass.simpleName)
                        false
                    }
                if (gone) break
            }
        }
    }

    /** Sends [message] to [sub]; whether the subscription was dropped (no further pushes to it). */
    @Suppress("LongParameterList")
    private fun sendOne(
        player: PlayerRow,
        sub: PushSubscriptionRow,
        message: PushMessageDto,
        uaPublic: ByteArray,
        auth: ByteArray,
        keys: KeyPair,
        subject: String,
    ): Boolean {
        val plaintext = GebitesJson.encodeToString(PushMessageDto.serializer(), message).toByteArray()
        val body = WebPush.encrypt(plaintext, uaPublic, auth)
        val expires = clock() / 1000 + JWT_SECONDS
        val headers =
            mapOf(
                "TTL" to TTL_SECONDS.toString(),
                "Content-Encoding" to "aes128gcm",
                "Content-Type" to "application/octet-stream",
                "Urgency" to "normal",
                "Authorization" to WebPush.vapidHeader(sub.endpoint, keys, subject, expires),
            )
        val status = sender.send(PushRequest(sub.endpoint, headers, body))
        val host = redactEndpoint(sub.endpoint)
        when {
            status in OK_STATUSES -> {
                failures.remove(sub.endpoint)
            }

            status == GONE || status == NOT_FOUND -> {
                drop(player, sub, "$status")
                return true
            }

            // Refused (but for too many): counted, as one refusal may be ours (a bad JWT would refuse them all)
            status in CLIENT_ERRORS && status != TOO_MANY -> {
                val n = failures.merge(sub.endpoint, 1, Int::plus) ?: 1
                if (n >= MAX_FAILURES) {
                    drop(player, sub, "$status, $n times in a row")
                    return true
                }
                log.warn("A push to {} answered {}", host, status)
            }

            else -> {
                failures.remove(sub.endpoint)
                log.warn("A push to {} answered {}", host, status)
            }
        }
        return false
    }

    /** Removes [sub], which the push service will not take ([why]). */
    private fun drop(
        player: PlayerRow,
        sub: PushSubscriptionRow,
        why: String,
    ) {
        failures.remove(sub.endpoint)
        game.withStore { it.deletePushSubscription(sub.endpoint) }
        log.info("Dropped a push subscription of {} ({}: {})", player.name, redactEndpoint(sub.endpoint), why)
    }

    override fun close() {
        executor?.shutdownNow()
        executor = null
    }

    private fun takenMessage(
        key: String,
        m2: Double,
        names: Map<String, String>,
    ) = PushMessageDto(
        title = "${namesOf(OwnerSet.parse(key).ids, names)} took ${formatHa(m2)} ha from you",
        body = "Run a loop around it to take it back",
        tag = "taken-$key",
        open = PushOpenDto(PushScreens.MAP),
    )

    private fun sharedMessage(
        notice: SharedNotice,
        state: ClaimState,
        me: String,
        names: Map<String, String>,
    ): PushMessageDto {
        // My run in the group the other run joined
        val root = state.effects[notice.claimSeq]?.jointWith
        val mine =
            root?.let {
                (listOf(it) + state.groups[it].orEmpty()).firstOrNull { s ->
                    state.claimsBySeq[s]?.playerId ==
                        me
                }
            }
        val names = namesOf(notice.partnerIds, names)
        return PushMessageDto(
            title = "Shared with $names",
            body = "${formatHa(notice.m2)} ha is yours together",
            tag = "shared-${notice.claimSeq}",
            open = runOrMap(mine?.let { state.claimsBySeq[it]?.runId }),
        )
    }

    /** "Lena ran" with the land it claimed (rule 45); a tap opens the run. */
    private fun followMessage(
        notice: FollowNotice,
        names: Map<String, String>,
    ) = PushMessageDto(
        title = "${namesOf(listOf(notice.playerId), names)} ran",
        body = "Claimed ${formatHa(notice.m2)} ha",
        tag = "follow-${notice.runId}",
        open = PushOpenDto(PushScreens.RUN, runId = notice.runId),
    )

    private fun joinMessage(
        notice: JoinNotice,
        requests: List<JoinRequestDto>,
        state: ClaimState,
        names: Map<String, String>,
    ): PushMessageDto {
        // My run the request is about: its detail answers it
        val request = requests.firstOrNull { it.id == notice.requestId }
        val runId = request?.let { state.claimsBySeq[it.toClaimSeq]?.runId }
        val name = namesOf(listOf(notice.fromPlayerId), names)
        return PushMessageDto(
            title = "$name says you ran together",
            body = "${formatHa(notice.overlapM2)} ha overlap",
            tag = "join-${notice.requestId}",
            open = runOrMap(runId),
        )
    }

    private fun acceptedMessage(
        notice: AcceptedNotice,
        state: ClaimState,
        me: String,
        names: Map<String, String>,
    ): PushMessageDto {
        val event = state.links.firstOrNull { it.seq == notice.eventSeq }
        val mine =
            event?.let { e ->
                listOfNotNull(e.claimSeq, e.withSeq).firstOrNull { state.claimsBySeq[it]?.playerId == me }
            }
        val name = namesOf(listOf(notice.partnerId), names)
        return PushMessageDto(
            title = "$name accepted",
            body = "Shared with $name",
            tag = "joined-${notice.eventSeq}",
            open = runOrMap(mine?.let { state.claimsBySeq[it]?.runId }),
        )
    }

    private fun landmarkMessage(
        notice: LandmarkNotice,
        names: Map<String, String>,
    ) = PushMessageDto(
        title = "${namesOf(listOf(notice.proposerId), names)} proposed ${notice.name}",
        body = "Approve it? Tap to vote.",
        tag = "landmark-${notice.landmarkId}",
        open = PushOpenDto(PushScreens.LANDMARKS),
    )

    /** "Westertoren was rejected": one of the player's own proposals got its second no vote. */
    private fun rejectedMessage(notice: LandmarkNotice) =
        PushMessageDto(
            title = "${notice.name} was rejected",
            body = "2 players voted no.",
            tag = "landmark-${notice.landmarkId}",
            open = PushOpenDto(PushScreens.LANDMARKS),
        )

    /** "Viola reacted ❤️" to a photo of the player's (rule 47); a tap opens the photo. */
    private fun reactionMessage(
        notice: ReactionNotice,
        names: Map<String, String>,
    ) = PushMessageDto(
        title = "${namesOf(listOf(notice.playerId), names)} reacted ${notice.reaction.emoji}",
        body = "To your photo of ${notice.landmarkName}",
        tag = "reaction-${notice.id}",
        open = PushOpenDto(PushScreens.LANDMARK, landmarkId = notice.landmarkId, pictureId = notice.pictureId),
    )

    private fun seasonMessage(result: SeasonResult) =
        PushMessageDto(
            title = "${Month.of(result.season.month).getDisplayName(TextStyle.FULL, Locale.ENGLISH)} is final",
            body = "Your rank: ${result.rank}. Your points: ${formatPoints(result.pointsTenths)}.",
            tag = "season-${result.season.key}",
            open = PushOpenDto(PushScreens.RECAP, season = result.season.key),
        )

    /** "Bug from Lena" with the preview of its words, the phone's words: one push per report, none replaces another. */
    private fun feedbackMessage(notice: FeedbackNoticeDto): PushMessageDto {
        val kind =
            when (notice.kind) {
                FeedbackKind.Bug -> "Bug"
                FeedbackKind.Idea -> "Idea"
                FeedbackKind.Other -> "Feedback"
            }
        return PushMessageDto(
            title = "$kind from ${notice.playerName}",
            body = notice.preview.ifEmpty { "No words, only the details" },
            tag = "feedback-${notice.id}",
            open = PushOpenDto(PushScreens.MAP),
        )
    }

    /**
     * "Polar run imported" with what the run did, "Close the loop of your Polar run?" for one that left its loop open,
     * or "Garmin run skipped" with why; null for a skip too old to import by hand now.
     */
    private fun fetchMessage(
        notice: FetchNotice,
        state: ClaimState,
        names: Map<String, String>,
        nowMs: Long,
    ): PushMessageDto? {
        val source = if (notice.source == Imports.SOURCE_POLAR) "Polar" else "Garmin"
        if (notice.skipped == null) {
            val runId = notice.runId ?: return null
            // Not once it is closed by hand already
            val closed = state.closingByRun[runId] != null
            val open = notice.openLoop?.takeUnless { closed }
            return PushMessageDto(
                title = if (open == null) "$source run imported" else "Close the loop of your $source run?",
                body = importedText(if (closed) notice.copy(noLoop = false) else notice, open, state, names, nowMs),
                tag = "import-$runId",
                open = PushOpenDto(PushScreens.RUN, runId = runId),
            )
        }
        val until = notice.untilMs?.takeIf { it > nowMs } ?: return null
        // The words of the web app's Import screen for the row
        val reason =
            if (notice.skipped == FetchOutcomes.SKIPPED_FAST) {
                notice.kmh?.let { "Looks like a ride ($it km/h)" } ?: "Looks like a ride"
            } else {
                "Covers one of your runs"
            }
        return PushMessageDto(
            title = "$source run skipped",
            body = "$reason. You can still import it until ${formatRunTime(until, nowMs)}.",
            tag = "skipped-${notice.source}-${notice.key}",
            open = PushOpenDto(PushScreens.IMPORT),
        )
    }

    /**
     * The words about an imported run, the phone's: its distance and land, then the loop it left [open]
     * ("You ended 91 m from your start. Closing it adds 9.00 ha."), else what its claim changed
     * ("· 5.00 ha from Bob. You're now 2nd and hold Westertoren.", see [ImportNotices.news]).
     */
    private fun importedText(
        notice: FetchNotice,
        open: OpenLoop?,
        state: ClaimState,
        names: Map<String, String>,
        nowMs: Long,
    ): String {
        val km = "${formatKm(notice.distanceM)} km"
        val run =
            when {
                notice.claimM2 != null -> "$km · +${formatHa(notice.claimM2)} ha"
                notice.noLoop -> "$km · no loop closed"
                else -> km
            }
        if (open != null) {
            val to = if (open.toRunStart) "your start" else "where the last part began"
            return "$run. You ended ${open.lineM.roundToInt()} m from $to. Closing it adds ${formatHa(
                open.addedM2,
            )} ha."
        }
        val claim = state.claims.lastOrNull { it.runId == notice.runId && !it.closing && state.counts(it) }
        val news = claim?.let { ImportNotices.news(state, it.seq, notice.playerId, nowMs) } ?: return run
        val taken = news.taken?.let { " · ${formatHa(it.m2)} ha from ${namesOf(listOf(it.playerId), names)}" }.orEmpty()
        val holds =
            when {
                news.landmarkIds.isEmpty() -> null
                news.landmarkIds.size > MAX_LANDMARK_NAMES -> "${news.landmarkIds.size} landmarks"
                else -> namesOf(news.landmarkIds, game.landmarks().associate { it.id to it.name })
            }
        val rank = news.rank?.let(::formatOrdinal)
        val now =
            when {
                rank != null && holds != null -> ". You're now $rank and hold $holds."
                rank != null -> ". You're now $rank."
                holds != null -> ". You now hold $holds."
                else -> ""
            }
        return run + taken + now
    }

    /** A moment as the apps write it: "Dec 5, 18:30", with the year outside the year of [nowMs]; in [zone]. */
    private fun formatRunTime(
        ms: Long,
        nowMs: Long,
    ): String {
        val at = Instant.ofEpochMilli(ms).atZone(zone)
        val sameYear = at.year == Instant.ofEpochMilli(nowMs).atZone(zone).year
        return (if (sameYear) RUN_TIME else RUN_TIME_YEAR).format(at)
    }

    private fun off() = ApiException(404, PushErrors.OFF, "This server does not push")

    /**
     * [req] as [caller]'s subscription, null when refused: an https endpoint of a known push service (no other host is
     * ever contacted), at most [MAX_ENDPOINT_CHARS] long, with a P-256 point and a 16 byte auth secret.
     */
    private fun subscriptionRow(
        caller: Caller,
        req: PushSubscriptionDto,
    ): PushSubscriptionRow? {
        if (!pushEndpointOk(req.endpoint)) return null
        if (req.p256dh.length > MAX_KEY_CHARS || req.auth.length > MAX_KEY_CHARS) return null
        val point = WebPush.decode(req.p256dh)?.takeIf { it.size == WebPush.PUBLIC_KEY_BYTES } ?: return null
        val auth = WebPush.decode(req.auth)?.takeIf { it.size == WebPush.AUTH_BYTES } ?: return null
        try {
            WebPush.publicKey(point)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return PushSubscriptionRow(
            endpoint = req.endpoint,
            playerId = caller.player.id,
            deviceId = caller.deviceId,
            p256dh = WebPush.encode(point),
            auth = WebPush.encode(auth),
            createdMs = clock(),
        )
    }

    companion object {
        /** A pass this long after a change, so a burst of changes makes one. */
        const val DEBOUNCE_MS = 3_000L

        /** A pass at least this often (a season becoming final, join requests expiring). */
        const val PERIOD_MS = 10 * 60_000L

        /** The map fetched within this long: the web app is on screen (it polls the map only while visible). */
        const val ON_SCREEN_MS = 90_000L

        /** Subscriptions kept per player (browsers and devices); the oldest go beyond. */
        const val MAX_SUBSCRIPTIONS = 10

        /** The longest endpoint taken. */
        const val MAX_ENDPOINT_CHARS = 1024

        /** How long a push service keeps a push for a browser that is offline. */
        const val TTL_SECONDS = 86_400L

        /** How long a VAPID JWT is valid (RFC 8292 allows a day at most). */
        const val JWT_SECONDS = 12 * 60 * 60L

        /** The name of the VAPID key pair among the server's keys. */
        const val VAPID_KEY = "vapid"

        /** A subscription refused this many times in a row (4xx but 404, 410, 429) is dropped. */
        const val MAX_FAILURES = 5

        private const val MAX_KEY_CHARS = 128
        private const val GONE = 410
        private const val NOT_FOUND = 404
        private const val TOO_MANY = 429
        private val OK_STATUSES = 200..299
        private val CLIENT_ERRORS = 400..499

        /** The push services' hosts: exactly these, or any host under these domains. */
        private val PUSH_HOSTS = setOf("fcm.googleapis.com")
        private val PUSH_DOMAINS = listOf(".push.apple.com", ".push.services.mozilla.com", ".notify.windows.com")

        private val RUN_TIME = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH)
        private val RUN_TIME_YEAR = DateTimeFormatter.ofPattern("MMM d, yyyy, HH:mm", Locale.ENGLISH)

        /**
         * Whether [endpoint] is an https URL of a known push service: Apple, Google (FCM), Mozilla, Microsoft (WNS),
         * without a port, user info or fragment.
         */
        fun pushEndpointOk(endpoint: String): Boolean {
            if (endpoint.length > MAX_ENDPOINT_CHARS) return false
            val uri =
                try {
                    URI(endpoint)
                } catch (_: URISyntaxException) {
                    return false
                }
            if (uri.scheme != "https" || uri.rawUserInfo != null || uri.rawFragment != null) return false
            if (uri.port != -1) return false
            val host = uri.host?.lowercase(Locale.ROOT) ?: return false
            return host in PUSH_HOSTS || PUSH_DOMAINS.any { host.endsWith(it) && host.length > it.length }
        }

        /** Land in hectares as the apps show it: 2 decimals below 10 ha, 1 below 100, else none. */
        fun formatHa(m2: Double): String {
            val ha = m2 / M2_PER_HA
            val pattern =
                when {
                    ha < 10 -> "%.2f"
                    ha < 100 -> "%.1f"
                    else -> "%.0f"
                }
            return String.format(Locale.ENGLISH, pattern, ha)
        }

        /** Kilometres with 2 decimals, as the apps show a distance in a notification. */
        fun formatKm(metres: Double): String = String.format(Locale.ENGLISH, "%.2f", metres / 1000.0)

        /** Points from tenths as the apps show them: one decimal below 10 points, else whole with separators. */
        fun formatPoints(tenths: Long): String =
            if (tenths < DECIMAL_POINTS_BELOW * 10L) {
                String.format(Locale.ENGLISH, "%d.%d", tenths / 10, tenths % 10)
            } else {
                String.format(Locale.ENGLISH, "%,d", tenths / 10)
            }

        private const val M2_PER_HA = 10_000.0

        /** More landmarks than this taken by one run are counted, not named. */
        private const val MAX_LANDMARK_NAMES = 2

        /** "1st", "2nd", "11th", as the apps show a rank. */
        fun formatOrdinal(n: Int): String {
            val suffix =
                when {
                    n % 100 in 11..13 -> "th"
                    n % 10 == 1 -> "st"
                    n % 10 == 2 -> "nd"
                    n % 10 == 3 -> "rd"
                    else -> "th"
                }
            return "$n$suffix"
        }

        /** "Ann", "Ann and Bob", "Ann, Bob and Cat" of [ids]; an unknown one is "Someone". */
        fun namesOf(
            ids: List<String>,
            names: Map<String, String>,
        ): String {
            val list = ids.map { names[it] ?: "Someone" }
            return when (list.size) {
                0 -> ""
                1 -> list.single()
                else -> "${list.dropLast(1).joinToString(", ")} and ${list.last()}"
            }
        }

        /** The run detail of [runId], the map without one. */
        private fun runOrMap(runId: String?) =
            if (runId == null) PushOpenDto(PushScreens.MAP) else PushOpenDto(PushScreens.RUN, runId = runId)
    }
}
