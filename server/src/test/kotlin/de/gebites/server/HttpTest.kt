package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeleteRunResult
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkState
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.VersionDto
import de.gebites.core.version.AppVersion
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The routes over a real (CIO) server on a free port. */
class HttpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code") }
    private var server: EmbeddedServer<*, *>? = null

    @After
    fun stop() {
        server?.stop(0, 0)
        service.close()
    }

    private fun start(version: VersionDto? = null): Int {
        val s =
            embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                if (version == null) module(service) else module(service, version = version)
            }.start(wait = false)
        server = s
        return runBlocking {
            s.engine
                .resolvedConnectors()
                .first()
                .port
        }
    }

    private fun get(
        port: Int,
        path: String,
        token: String? = null,
        method: String = "GET",
        body: String? = null,
    ): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/api/v1$path").toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            body?.let { json ->
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return status to stream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }

    @Test
    fun versionIsPublic() {
        val port = start()
        val (status, body) = get(port, "/version")
        assertEquals(200, status)
        assertEquals(
            VersionDto(SERVER_VERSION, ServerConfig.OLDEST_SUPPORTED_APP),
            GebitesJson.decodeFromString(VersionDto.serializer(), body),
        )
        assertNotNull(AppVersion.parse(SERVER_VERSION))
    }

    @Test
    fun versionAnswersTheConfiguredMinimum() {
        val port = start(VersionDto("1.2.3", "1.0.0"))
        val body = get(port, "/version").second
        assertEquals(VersionDto("1.2.3", "1.0.0"), GebitesJson.decodeFromString(VersionDto.serializer(), body))
    }

    @Test
    fun playersNeedATokenColorsDoNot() {
        val ann = service.register(RegisterRequest("Ann", 2, "code"))
        service.register(RegisterRequest("Bob", 2, "code"))
        val port = start()
        assertEquals(200 to "ok", get(port, "/health"))
        assertEquals(401, get(port, "/players").first)
        assertEquals(401, get(port, "/players", token = "wrong").first)
        val (status, body) = get(port, "/players", token = ann.token)
        assertEquals(200, status)
        assertEquals(listOf("Ann", "Bob"), GebitesJson.decodeFromString(ListPlayers, body).map { it.name })
        val (colorStatus, colors) = get(port, "/colors")
        assertEquals(200, colorStatus)
        val counts = GebitesJson.decodeFromString(ColorUsageDto.serializer(), colors).counts
        assertEquals(2, counts[2])
        assertEquals(2, counts.sum())
        assertFalse("Ann" in colors)
        assertFalse(ann.player.id in colors)
    }

    @Test
    fun deletingARunNeedsItsOwner() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val bob = service.register(RegisterRequest("Bob", 1, "code"))
        val run = upload(square())
        service.upload(assertNotNull(service.authenticate(ann.token)), run)
        val port = start()
        val path = "/runs/${run.id}/delete"
        assertEquals(401, get(port, path, method = "POST").first)
        val (otherStatus, other) = get(port, path, bob.token, "POST")
        assertEquals(404 to "no_run", otherStatus to GebitesJson.decodeFromString(ErrorDto.serializer(), other).code)
        val (status, body) = get(port, path, ann.token, "POST")
        assertEquals(200, status)
        val result = GebitesJson.decodeFromString(DeleteRunResult.serializer(), body)
        assertEquals(run.id to 1L, result.runId to result.claimSeq)
    }

    @Test
    fun closingARunNeedsItsOwner() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val run = upload(lateStart())
        service.upload(assertNotNull(service.authenticate(ann.token)), run)
        val port = start()
        val path = "/runs/${run.id}/close"
        assertEquals(401, get(port, path, method = "POST").first)
        val (badStatus, bad) = get(port, "/runs/nope/close", ann.token, "POST")
        assertEquals(404 to "no_run", badStatus to GebitesJson.decodeFromString(ErrorDto.serializer(), bad).code)
        val (status, body) = get(port, path, ann.token, "POST")
        assertEquals(200, status)
        val result = GebitesJson.decodeFromString(CloseRunResult.serializer(), body)
        assertEquals(run.id to true, result.runId to result.claim.closing)
        assertTrue("\"closing\":true" in body, body)
    }

    @Test
    fun anyPlayerGetsARunsTrack() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val bob = service.register(RegisterRequest("Bob", 1, "code"))
        val run = upload(square())
        service.upload(assertNotNull(service.authenticate(ann.token)), run)
        val port = start()
        val path = "/runs/${run.id}/track"
        assertEquals(401, get(port, path).first)
        val (badStatus, bad) = get(port, "/runs/nope/track", bob.token)
        assertEquals(404 to "no_run", badStatus to GebitesJson.decodeFromString(ErrorDto.serializer(), bad).code)
        val (status, body) = get(port, path, bob.token)
        assertEquals(200, status)
        val track = GebitesJson.decodeFromString(RunTrackDto.serializer(), body)
        assertEquals(ann.player.id to run.points, track.playerId to track.points)
    }

    @Test
    fun aHolderSetsALandmarkPhotoAndDevicesFetchIt() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val bob = service.register(RegisterRequest("Bob", 1, "code"))
        val cat = service.register(RegisterRequest("Cat", 2, "code"))
        val annRow = assertNotNull(service.authenticate(ann.token))
        service.upload(annRow, upload(square()))
        val proj =
            de.gebites.core.geo
                .LocalProjection(52.5, 13.4)
        val l =
            service.proposeLandmark(
                annRow,
                LandmarkProposal(
                    "6f1c2a52-8a5e-4d8c-9a57-0b8d5f6d2e11",
                    "Mill",
                    "windmill",
                    proj.lon(100.0),
                    proj.lat(100.0),
                ),
            )
        service.voteLandmark(assertNotNull(service.authenticate(bob.token)), l.id, true)
        service.voteLandmark(assertNotNull(service.authenticate(cat.token)), l.id, true)
        val port = start()
        val image = java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val bytes =
            java.io
                .ByteArrayOutputStream()
                .also {
                    javax.imageio.ImageIO.write(
                        image,
                        "jpeg",
                        it,
                    )
                }.toByteArray()
        val id = "9a1c2a52-8a5e-4d8c-9a57-0b8d5f6d2e11"
        val change = """{"id":"$id","jpeg":"${java.util.Base64.getEncoder().encodeToString(bytes)}"}"""
        val photo = "/landmarks/${l.id}/photo"
        assertEquals(401, get(port, photo, null, "POST", change).first)
        val (notStatus, notBody) = get(port, photo, bob.token, "POST", change)
        assertEquals(
            403 to "not_holder",
            notStatus to GebitesJson.decodeFromString(ErrorDto.serializer(), notBody).code,
        )
        val (status, body) = get(port, photo, ann.token, "POST", change)
        assertEquals(200, status, body)
        assertEquals(
            listOf(id),
            GebitesJson.decodeFromString(LandmarkDto.serializer(), body).photos.map { it.pictureId },
        )
        // The picture: for any player with a token, as a JPEG kept by the device
        assertEquals(401, get(port, "/landmark-photos/$id").first)
        val (missing, missingBody) = get(port, "/landmark-photos/nope", bob.token)
        assertEquals(
            404 to "no_photo",
            missing to GebitesJson.decodeFromString(ErrorDto.serializer(), missingBody).code,
        )
        val c = URI("http://127.0.0.1:$port/api/v1/landmark-photos/$id").toURL().openConnection() as HttpURLConnection
        try {
            c.setRequestProperty("Authorization", "Bearer ${bob.token}")
            assertEquals(200, c.responseCode)
            assertEquals("image/jpeg", c.contentType)
            assertTrue("immutable" in c.getHeaderField("Cache-Control"))
            assertNotNull(javax.imageio.ImageIO.read(c.inputStream))
        } finally {
            c.disconnect()
        }
        // Reactions to it (rule 47)
        val react = "/landmark-photos/$id/reaction"
        val fire = """{"emoji":"fire"}"""
        assertEquals(401, get(port, react, null, "POST", fire).first)
        assertEquals(401, get(port, "/landmark-photos/reactions").first)
        assertEquals(403, get(port, react, ann.token, "POST", fire).first)
        assertEquals(400, get(port, react, bob.token, "POST", """{"emoji":"rocket"}""").first)
        assertEquals(400, get(port, react, bob.token, "POST", "fire").first)
        assertEquals(413, get(port, react, bob.token, "POST", "{\"emoji\":\"${"x".repeat(100_000)}\"}").first)
        val mine = PhotoReactionsDto(id, listOf(PhotoReactionDto(1, bob.player.id, "fire")))
        val (reacted, answer) = get(port, react, bob.token, "POST", fire)
        assertEquals(200, reacted, answer)
        assertEquals(mine, GebitesJson.decodeFromString(PhotoReactionsDto.serializer(), answer))
        val (all, list) = get(port, "/landmark-photos/reactions", cat.token)
        assertEquals(200, all, list)
        assertEquals(
            listOf(mine),
            GebitesJson.decodeFromString(ListSerializer(PhotoReactionsDto.serializer()), list),
        )
        assertEquals(200, get(port, react, bob.token, "POST", "{}").first)
        assertEquals("[]", get(port, "/landmark-photos/reactions", cat.token).second)
    }

    @Test
    fun landmarksAreProposedVotedOnAndPulled() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val bob = service.register(RegisterRequest("Bob", 1, "code"))
        val cat = service.register(RegisterRequest("Cat", 2, "code"))
        val port = start()
        assertEquals(401, get(port, "/landmarks").first)
        assertEquals(200 to "[]", get(port, "/landmarks", ann.token))
        val proposal =
            GebitesJson.encodeToString(
                LandmarkProposal.serializer(),
                LandmarkProposal("6f1c2a52-8a5e-4d8c-9a57-0b8d5f6d2e11", "Old Mill", "windmill", 13.4, 52.5),
            )
        val (status, body) = get(port, "/landmarks", ann.token, "POST", proposal)
        assertEquals(200, status)
        val l = GebitesJson.decodeFromString(LandmarkDto.serializer(), body)
        assertEquals("Old Mill" to LandmarkState.PENDING, l.name to l.state)
        val bad = proposal.replace("windmill", "spaceport").replace("6f1c", "7f1c")
        val (badStatus, badBody) = get(port, "/landmarks", bob.token, "POST", bad)
        assertEquals(400 to "bad_icon", badStatus to GebitesJson.decodeFromString(ErrorDto.serializer(), badBody).code)
        val vote = "/landmarks/${l.id}/vote"
        val (ownStatus, own) = get(port, vote, ann.token, "POST", """{"yes":true}""")
        assertEquals(403 to "own_proposal", ownStatus to GebitesJson.decodeFromString(ErrorDto.serializer(), own).code)
        assertEquals(200, get(port, vote, bob.token, "POST", """{"yes":true}""").first)
        val (_, approved) = get(port, vote, cat.token, "POST", """{"yes":true}""")
        assertEquals(LandmarkState.APPROVED, GebitesJson.decodeFromString(LandmarkDto.serializer(), approved).state)
        val (_, list) = get(port, "/landmarks", cat.token)
        val pulled = GebitesJson.decodeFromString(ListLandmarks, list).single()
        assertEquals(l.id to 2, pulled.id to pulled.votes.size)
        assertNotNull(pulled.approvedAtMs)
        // Rejected: its proposer gets it only when the app asks for rejected ones (older apps do not)
        val second = proposal.replace("6f1c2a52", "8f1c2a52").replace("13.4", "13.5")
        val (_, secondBody) = get(port, "/landmarks", ann.token, "POST", second)
        val r = GebitesJson.decodeFromString(LandmarkDto.serializer(), secondBody)
        get(port, "/landmarks/${r.id}/vote", bob.token, "POST", """{"yes":false}""")
        val (_, rejected) = get(port, "/landmarks/${r.id}/vote", cat.token, "POST", """{"yes":false}""")
        assertEquals(LandmarkState.REJECTED, GebitesJson.decodeFromString(LandmarkDto.serializer(), rejected).state)
        val (_, old) = get(port, "/landmarks", ann.token)
        assertEquals(listOf(l.id), GebitesJson.decodeFromString(ListLandmarks, old).map { it.id })
        val (_, withRejected) = get(port, "/landmarks?rejected=1", ann.token)
        assertEquals(
            listOf(l.id to LandmarkState.APPROVED, r.id to LandmarkState.REJECTED),
            GebitesJson.decodeFromString(ListLandmarks, withRejected).map { it.id to it.state },
        )
        val (_, others) = get(port, "/landmarks?rejected=1", bob.token)
        assertEquals(listOf(l.id), GebitesJson.decodeFromString(ListLandmarks, others).map { it.id })
    }

    private companion object {
        val ListLandmarks = kotlinx.serialization.builtins.ListSerializer(LandmarkDto.serializer())

        val ListPlayers =
            kotlinx.serialization.builtins.ListSerializer(
                de.gebites.core.api.PlayerDto
                    .serializer(),
            )
    }
}
