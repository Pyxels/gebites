package de.gebites.server

import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private val log = LoggerFactory.getLogger(CheckLoop::class.java)

/** Thrown instead of a call to an outside service once the [CheckLoop] is closing. */
class Stopping : RuntimeException()

/**
 * The background checks of a service that fetches players' runs from outside (Garmin, Polar): a daemon thread named
 * [name] that runs one round at a time, [gapMs] apart after a round that checked somebody, else every [idleMs], and at
 * once when a request asks for a check ([request]). Every player's checks and changes are serialised by a lock of
 * their own ([tryLocked], [serving]), taken before [GameService]'s (never the other way round); a request waits for it
 * at most [lockWaitMs], the background skips a busy player. Closing stops every call made through [running] before it
 * starts.
 */
class CheckLoop(
    private val name: String,
    private val clock: () -> Long,
    private val idleMs: Long,
    private val gapMs: Long,
    /** The error of a request whose player stays busy. */
    private val busy: () -> ApiException,
    private val lockWaitMs: Long = LOCK_WAIT_MS,
) : AutoCloseable {
    /** Checks asked for by a request, by player: due from then on. */
    val requested = ConcurrentHashMap<String, Long>()

    /** The players being checked now. */
    val checking: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    private val wakeLock = ReentrantLock()
    private val wake = wakeLock.newCondition()
    private var woken = false

    @Volatile
    var stopping = false
        private set
    private var thread: Thread? = null

    /** Starts the thread; [round] checks the next due player, if any, and says whether it did. Once only. */
    fun start(round: () -> Boolean) {
        if (thread != null) return
        thread =
            Thread({ loop(round) }, name).apply {
                isDaemon = true
                start()
            }
    }

    private fun loop(round: () -> Boolean) {
        // A first wait, so a restart does not hit the service at once (unless a request asks)
        var pause = idleMs
        while (true) {
            wakeLock.withLock {
                if (!woken && !stopping) wake.await(pause, TimeUnit.MILLISECONDS)
                woken = false
            }
            if (stopping) return
            val checked =
                try {
                    round()
                } catch (t: Throwable) {
                    // Never a secret: the services' errors name the call and the status only
                    log.error("{} checks failed: {}", name, t.javaClass.name, t)
                    false
                }
            pause = if (checked) gapMs else idleMs
        }
    }

    /** Wakes the background checks: a check was asked for. */
    fun wakeUp() {
        wakeLock.withLock {
            woken = true
            wake.signalAll()
        }
    }

    /** Asks for a check of player [playerId] at [atMs] (now or later) and wakes the background checks. */
    fun request(
        playerId: String,
        atMs: Long,
    ) {
        requested[playerId] = atMs
        wakeUp()
    }

    /** Throws [Stopping] once closing: call before every call to the outside service. */
    fun running() {
        if (stopping) throw Stopping()
    }

    /**
     * Checks the most overdue of [ids] whose check is due by [dueAt] (null: never), one after the other until [check]
     * says it checked one; whether one was checked. [check] takes the player's lock itself and looks again.
     */
    fun runDue(
        ids: Collection<String>,
        dueAt: (String) -> Long?,
        check: (String) -> Boolean,
    ): Boolean {
        if (stopping) return false
        val now = clock()
        val due =
            ids
                .mapNotNull { id -> dueAt(id)?.takeIf { it <= now }?.let { id to it } }
                .sortedBy { it.second }
                .map { it.first }
        for (id in due) {
            if (stopping) return false
            if (check(id)) return true
        }
        return false
    }

    /** [block] with player [playerId] marked as being checked. */
    fun <T> marking(
        playerId: String,
        block: () -> T,
    ): T {
        checking += playerId
        try {
            return block()
        } finally {
            checking -= playerId
        }
    }

    /** [block] under player [playerId]'s lock, waiting for it at most [waitMs]; null when it stays busy. */
    fun <T> tryLocked(
        playerId: String,
        waitMs: Long = lockWaitMs,
        block: () -> T,
    ): T? {
        val lock = locks.computeIfAbsent(playerId) { ReentrantLock() }
        if (!lock.tryLock(waitMs, TimeUnit.MILLISECONDS)) return null
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    /**
     * A request's [block] under player [playerId]'s lock: [busy] when it stays busy (a check or another request under
     * way), 503 once the server is stopping.
     */
    fun <T> serving(
        playerId: String,
        block: () -> T,
    ): T {
        if (stopping) throw stoppingError()
        try {
            // Wrapped, so a block answering null is not taken for a busy player
            val done = tryLocked(playerId) { Result(block()) } ?: throw busy()
            return done.value
        } catch (_: Stopping) {
            throw stoppingError()
        } catch (_: ClosedException) {
            throw stoppingError()
        }
    }

    /** Stops the checks: no call made through [running] starts any more, and the check under way ends with its next. */
    override fun close() {
        stopping = true
        wakeUp()
        thread?.join(JOIN_MS)
    }

    /** A block's result, null included. */
    private class Result<T>(
        val value: T,
    )

    private fun stoppingError() = ApiException(503, "unavailable", "The server is stopping")

    companion object {
        /** How long a request waits for its player's lock. */
        const val LOCK_WAIT_MS = 2_000L

        /** How long closing waits for a check under way. */
        const val JOIN_MS = 30_000L
    }
}
