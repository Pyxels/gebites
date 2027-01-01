package de.gebites.server

import de.gebites.core.api.VersionDto
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.system.exitProcess

private val log = LoggerFactory.getLogger("de.gebites.server")

/**
 * Exit status for a configuration the server refuses (EX_CONFIG; systemd does not restart it: RestartPreventExitStatus).
 * Never 1 or 3: the JVM exits with 3 on -XX:+ExitOnOutOfMemoryError, which must restart.
 */
const val EXIT_CONFIG = 78

/** Exit status (EX_DATAERR) when the database holds a row the server cannot read or replay; restarting would not help. */
const val EXIT_UNREADABLE = 65

/** Exit status while another server or an admin command holds the database ([DbLock]). */
const val EXIT_LOCKED = 75

fun main(args: Array<String>) {
    if (args.firstOrNull() == "admin") exitProcess(admin(args.drop(1)))
    val config =
        try {
            ServerConfig.fromEnv()
        } catch (e: IllegalStateException) {
            log.error("Cannot start: {}", e.message)
            exitProcess(EXIT_CONFIG)
        }
    log.info("Starting with {}", config)
    val lock = DbLock.tryAcquire(config.db)
    if (lock == null) {
        log.error("Cannot start: {} is in use by another server or an admin command", config.db)
        exitProcess(EXIT_LOCKED)
    }
    val service =
        try {
            GameService(
                Store.open(config.db),
                config.inviteCode,
                snapshotFile = File(config.db + ".world"),
                specialAwards = config.specialAwards,
            )
        } catch (e: UnreadableDataException) {
            log.error(
                "Cannot start: {}. Fix or remove that row in {} (stop the server, copy the database first), or " +
                    "restore a backup.",
                e.message,
                config.db,
                e,
            )
            exitProcess(EXIT_UNREADABLE)
        }
    service.unknownSpecialPlayers().forEach {
        log.warn("The special award of {} is no player's id or name; left out (an award without its winner whole)", it)
    }
    val feedback = FeedbackStore(File(config.feedbackDir))
    val garmin = GarminService(service, config.garminSecret)
    val polar = PolarService(service, config.polar)
    val push = PushService(service, config.pushContact, feedback = feedback)
    val server =
        embeddedServer(CIO, host = config.host, port = config.port) {
            module(
                service,
                config.trustedProxies,
                feedback,
                VersionDto(SERVER_VERSION, config.minAppVersion),
                config.webDir?.let(::File),
                garmin,
                polar,
                push,
            )
        }
    // Stop serving first, then the Garmin and Polar checks and the pushes, then close the database (SQLite checkpoints
    // the WAL)
    Runtime.getRuntime().addShutdownHook(
        Thread {
            server.stop(gracePeriodMillis = 1_000, timeoutMillis = 5_000)
            garmin.close()
            polar.close()
            push.close()
            service.close()
            lock.close()
        },
    )
    garmin.start()
    polar.start()
    push.start(garmin, polar)
    server.start(wait = true)
}

/** `gebites-server admin ...` on `GEBITES_DB`; see [Admin]. */
private fun admin(args: List<String>): Int {
    val db = System.getenv("GEBITES_DB") ?: ServerConfig.DEFAULT_DB
    if (!File(db).isFile) {
        System.err.println("error: no database at $db (set GEBITES_DB)")
        return 1
    }
    val lock =
        DbLock.tryAcquire(db) ?: run {
            System.err.println("error: $db is in use; stop the server first")
            return EXIT_LOCKED
        }
    return lock.use { Store.open(db).use { store -> Admin(store, System.out).run(args) } }
}
