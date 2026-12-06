package de.gebites.server

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ServerConfigTest {
    @Test
    fun defaults() {
        val config = ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to "dev"))
        assertEquals(ServerConfig("127.0.0.1", 8473, "./gebites.db", "dev"), config)
    }

    @Test
    fun inviteCodeFileWinsAndIsNeverPrinted() {
        val file = Files.createTempFile("invite", "").toFile().apply { writeText("secret\n") }
        val config =
            ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE_FILE" to file.path, "GEBITES_INVITE_CODE" to "dev"))
        assertEquals("secret", config.inviteCode)
        assertFalse("secret" in config.toString())
        file.delete()
    }

    @Test
    fun missingInviteCodeThrows() {
        assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(emptyMap()) }
        assertFailsWith<IllegalStateException> { ServerConfig.fromEnv(mapOf("GEBITES_INVITE_CODE" to " ")) }
    }
}
