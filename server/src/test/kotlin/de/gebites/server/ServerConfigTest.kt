package de.gebites.server

import de.gebites.core.score.Season
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerConfigTest {
    @Test
    fun defaults() {
        val config = ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to "dev-invite"))
        assertEquals(
            ServerConfig("127.0.0.1", 8473, "./gebites.db", "dev-invite", setOf("127.0.0.1", canonicalIp("::1")!!)),
            config,
        )
    }

    @Test
    fun trustedProxies() {
        fun proxies(value: String) =
            ServerConfig
                .fromEnv(
                    mapOf("GEBITES_INVITE_CODE" to "dev-invite", "GEBITES_TRUSTED_PROXIES" to value),
                ).trustedProxies
        assertEquals(setOf("10.0.0.2", canonicalIp("fd00::2")), proxies("10.0.0.2, fd00::2"))
        assertEquals(setOf("10.0.0.2", "10.0.0.3"), proxies(" 10.0.0.2\n10.0.0.3 "))
        assertEquals(emptySet(), proxies(""))
        assertFailsWith<IllegalStateException> { proxies("10.0.0.2, proxy.lan") }
        assertTrue("trustedProxies=" in ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to "dev-invite")).toString())
    }

    @Test
    fun feedbackDir() {
        val beside =
            ServerConfig.fromEnv(
                mapOf("GEBITES_INVITE_CODE" to "dev-invite", "GEBITES_DB" to "/var/lib/g/g.db"),
            )
        assertEquals("/var/lib/g/feedback", beside.feedbackDir)
        assertTrue("feedbackDir=/var/lib/g/feedback" in beside.toString())
        val set =
            ServerConfig.fromEnv(
                mapOf(
                    "GEBITES_INVITE_CODE" to "dev-invite",
                    "GEBITES_DB" to "/var/lib/g/g.db",
                    "GEBITES_FEEDBACK_DIR" to "/srv/f",
                ),
            )
        assertEquals("/srv/f", set.feedbackDir)
    }

    @Test
    fun minAppVersion() {
        fun min(value: String?) =
            ServerConfig
                .fromEnv(
                    listOfNotNull(
                        "GEBITES_INVITE_CODE" to "dev-invite",
                        value?.let { "GEBITES_MIN_APP_VERSION" to it },
                    ).toMap(),
                ).minAppVersion
        assertEquals(ServerConfig.OLDEST_SUPPORTED_APP, min(null))
        assertEquals(ServerConfig.OLDEST_SUPPORTED_APP, min(" "))
        assertEquals("0.4.2", min(" 0.4.2\n"))
        assertFailsWith<IllegalStateException> { min("0.4") }
        assertFailsWith<IllegalStateException> { min("v0.4.2") }
        assertTrue(
            "minAppVersion=${ServerConfig.OLDEST_SUPPORTED_APP}" in
                ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to "dev-invite")).toString(),
        )
    }

    @Test
    fun inviteCodeFileWinsAndIsNeverPrinted() {
        val file = Files.createTempFile("invite", "").toFile().apply { writeText("secret-code\n") }
        val config =
            ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE_FILE" to file.path, "GEBITES_INVITE_CODE" to "dev-invite"))
        assertEquals("secret-code", config.inviteCode)
        assertFalse("secret" in config.toString())
        file.delete()
    }

    @Test
    fun missingInviteCodeThrows() {
        assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(emptyMap()) }
        assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to " ")) }
    }

    @Test
    fun shortInviteCodeThrows() {
        val e = assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to " dev ")) }
        assertTrue("3 characters" in e.message.orEmpty(), e.message)
        assertEquals("12345678", ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to "12345678\n")).inviteCode)
    }

    @Test
    fun webDir() {
        fun web(value: String?) =
            ServerConfig
                .fromEnv(
                    listOfNotNull(
                        "GEBITES_INVITE_CODE" to "dev-invite",
                        value?.let { "GEBITES_WEB_DIR" to it },
                    ).toMap(),
                ).webDir
        val dir = Files.createTempDirectory("web").toString()
        assertEquals(null, web(null))
        assertEquals(null, web(" "))
        assertEquals(dir, web(dir))
        assertFailsWith<IllegalStateException> { web("$dir/missing") }
        val config = ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to "dev-invite", "GEBITES_WEB_DIR" to dir))
        assertTrue("webDir=$dir" in config.toString())
    }

    @Test
    fun garminSecret() {
        val dir = Files.createTempDirectory("credentials").toFile()
        val secret = "s3cr3t".repeat(6)
        dir.resolve("garmin-secret").writeText("$secret\n")
        val file = Files.createTempFile("garmin", "").toFile().apply { writeText("f1le".repeat(8)) }
        val base = mapOf("GEBITES_INVITE_CODE" to "dev-invite")
        assertNull(ServerConfig.fromEnv(base).garminSecret)
        assertTrue("garmin=off" in ServerConfig.fromEnv(base).toString())
        val credentials = ServerConfig.fromEnv(base + ("CREDENTIALS_DIRECTORY" to dir.path))
        assertEquals(secret, credentials.garminSecret)
        assertFalse("s3cr3t" in credentials.toString())
        assertTrue("garmin=on" in credentials.toString())
        val fromFile =
            ServerConfig.fromEnv(
                base + ("CREDENTIALS_DIRECTORY" to dir.path) + ("GEBITES_GARMIN_SECRET_FILE" to file.path),
            )
        assertEquals("f1le".repeat(8), fromFile.garminSecret)
        file.writeText("short\n")
        assertFailsWith<IllegalStateException> {
            ServerConfig.fromEnv(
                base + ("GEBITES_GARMIN_SECRET_FILE" to file.path),
            )
        }
        assertFailsWith<IllegalStateException> {
            ServerConfig.fromEnv(base + ("GEBITES_GARMIN_SECRET_FILE" to "${dir.path}/missing"))
        }
        // There, but not readable: a refused setting too
        file.writeText("f1le".repeat(8))
        file.setReadable(false, false)
        if (!file.canRead()) {
            assertFailsWith<IllegalStateException> {
                ServerConfig.fromEnv(base + ("GEBITES_GARMIN_SECRET_FILE" to file.path))
            }
        }
        file.delete()
        dir.deleteRecursively()
    }

    @Test
    fun pushIsOnWithAnHttpsPublicUrl() {
        val base = mapOf("GEBITES_INVITE_CODE" to "dev-invite")
        assertNull(ServerConfig.fromEnv(base).publicUrl)
        assertTrue("push=off" in ServerConfig.fromEnv(base).toString())
        val on = ServerConfig.fromEnv(base + ("GEBITES_PUBLIC_URL" to "https://g.example/"))
        assertEquals("https://g.example", on.publicUrl)
        assertEquals("https://g.example", on.pushContact)
        assertTrue("push=on" in on.toString())
        // http (local only): the address is taken, but Apple wants an https VAPID contact, so no pushes
        val local = ServerConfig.fromEnv(base + ("GEBITES_PUBLIC_URL" to "http://127.0.0.1:8080"))
        assertEquals("http://127.0.0.1:8080", local.publicUrl)
        assertNull(local.pushContact)
        assertTrue("push=off" in local.toString())
        assertFailsWith<IllegalStateException> {
            ServerConfig.fromEnv(base + ("GEBITES_PUBLIC_URL" to "http://g.example"))
        }
    }

    @Test
    fun polar() {
        val dir = Files.createTempDirectory("credentials").toFile()
        val seal = "p0lar".repeat(8)
        dir.resolve("polar-client-secret").writeText("client-s3cret\n")
        dir.resolve("polar-secret").writeText("$seal\n")
        val base = mapOf("GEBITES_INVITE_CODE" to "dev-invite")
        assertNull(ServerConfig.fromEnv(base).polar)
        assertTrue("polar=off" in ServerConfig.fromEnv(base).toString())
        // A public address alone switches nothing on
        assertNull(ServerConfig.fromEnv(base + ("GEBITES_PUBLIC_URL" to "https://g.example")).polar)
        val full =
            base +
                mapOf(
                    "CREDENTIALS_DIRECTORY" to dir.path,
                    "GEBITES_POLAR_CLIENT_ID" to "client-1",
                    "GEBITES_PUBLIC_URL" to "https://g.example/",
                )
        val on = ServerConfig.fromEnv(full)
        assertEquals(PolarConfig("client-1", "client-s3cret", seal, "https://g.example", webhook = true), on.polar)
        assertFalse("s3cret" in on.toString())
        assertFalse("p0lar" in on.toString())
        assertTrue("polar=on, publicUrl=https://g.example, webhook=true" in on.toString())
        assertEquals(false, ServerConfig.fromEnv(full + ("GEBITES_POLAR_WEBHOOK" to "false")).polar?.webhook)
        assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(full + ("GEBITES_POLAR_WEBHOOK" to "maybe")) }
        // From files named in the environment
        val clientFile = Files.createTempFile("polar", "").toFile().apply { writeText("other-secret") }
        val fromFile = ServerConfig.fromEnv(full + ("GEBITES_POLAR_CLIENT_SECRET_FILE" to clientFile.path))
        assertEquals("other-secret", fromFile.polar?.clientSecret)
        // In part: refused
        for (missing in listOf("GEBITES_POLAR_CLIENT_ID", "GEBITES_PUBLIC_URL")) {
            assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(full - missing) }
        }
        assertFailsWith<IllegalStateException> {
            ServerConfig.fromEnv(base + ("GEBITES_POLAR_CLIENT_ID" to "client-1"))
        }
        dir.resolve("polar-secret").writeText("short")
        assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(full) }
        dir.resolve("polar-secret").delete()
        assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(full) }
        clientFile.delete()
        dir.deleteRecursively()
    }

    @Test
    fun publicUrl() {
        assertEquals("https://g.example/sub", ServerConfig.publicUrl(" https://g.example/sub// "))
        assertEquals("http://127.0.0.1:8473", ServerConfig.publicUrl("http://127.0.0.1:8473"))
        assertEquals("http://localhost:8473", ServerConfig.publicUrl("http://localhost:8473/"))
        for (bad in listOf(
            "http://g.example",
            "https://g.example/?a=1",
            "https://g.example/#x",
            "g.example",
            "ftp://g.example",
        )) {
            assertFailsWith<IllegalStateException>(bad) { ServerConfig.publicUrl(bad) }
        }
    }

    @Test
    fun specialAwards() {
        fun awards(json: String) =
            ServerConfig
                .fromEnv(
                    mapOf(
                        "GEBITES_INVITE_CODE" to "dev-invite",
                        "GEBITES_SPECIAL_AWARDS_FILE" to
                            File
                                .createTempFile("awards", ".json")
                                .apply {
                                    deleteOnExit()
                                    writeText(json)
                                }.path,
                    ),
                )
        val config =
            awards(
                """{"2026-12":{"title":"Mud king","text":"Rain.","winner":"Lena","runnersUp":["Tom"]},
                    "2027-01":{"title":"Owl","text":"Night.","winner":"Tom"}}""",
            )
        assertEquals(
            mapOf(
                Season(2026, 12) to SpecialAward("Mud king", "Rain.", "Lena", listOf("Tom")),
                Season(2027, 1) to SpecialAward("Owl", "Night.", "Tom"),
            ),
            config.specialAwards,
        )
        // A surprise: the log only counts them
        assertTrue("specialAwards=2" in config.toString() && "Mud king" !in config.toString())
        assertFailsWith<IllegalStateException> { awards("""{"2026-13":{"title":"a","text":"b","winner":"c"}}""") }
        assertFailsWith<IllegalStateException> { awards("""{"2026-12":{"title":" ","text":"b","winner":"c"}}""") }
        assertFailsWith<IllegalStateException> { awards("""{"2026-12":{"title":"a"}}""") }
        assertFailsWith<IllegalStateException> {
            ServerConfig.fromEnv(
                mapOf("GEBITES_INVITE_CODE" to "dev-invite", "GEBITES_SPECIAL_AWARDS_FILE" to "/nowhere.json"),
            )
        }
    }
}
