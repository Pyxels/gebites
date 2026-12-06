package de.gebites.server

import de.gebites.core.api.VersionDto
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.system.exitProcess

private val log = LoggerFactory.getLogger("de.gebites.server")

fun main() {
    val config =
        try {
            ServerConfig.fromEnv()
        } catch (e: IllegalStateException) {
            log.error("Cannot start: {}", e.message)
            exitProcess(2)
        }
    log.info("Starting with {}", config)
    val service = GameService(Store.open(config.db), config.inviteCode)
    val feedback = FeedbackStore(File(config.feedbackDir))
    val server =
        embeddedServer(CIO, host = config.host, port = config.port) {
            module(service, config.trustedProxies, feedback, VersionDto(SERVER_VERSION, config.minAppVersion))
        }
    // Stop serving first, then close the database (SQLite checkpoints the WAL on close)
    Runtime.getRuntime().addShutdownHook(
        Thread {
            server.stop(gracePeriodMillis = 1_000, timeoutMillis = 5_000)
            service.close()
        },
    )
    server.start(wait = true)
}
