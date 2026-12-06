package de.gebites.server

import io.ktor.server.application.Application
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("de.gebites.server")

fun main() {
    val config = ServerConfig.fromEnv()
    log.info("Starting with {}", config)
    if (config.inviteCode == null) log.warn("No invite code configured")
    embeddedServer(CIO, host = config.host, port = config.port) { module() }.start(wait = true)
}

fun Application.module() {
    routing {
        get("/health") { call.respondText("ok") }
    }
}
