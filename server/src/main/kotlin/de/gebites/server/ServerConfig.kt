package de.gebites.server

import java.io.File

/** Server settings, read from the environment (no HOCON). */
data class ServerConfig(
    val host: String,
    val port: Int,
    val db: String,
    val inviteCode: String,
) {
    // The invite code never shows up in logs
    override fun toString(): String = "ServerConfig(host=$host, port=$port, db=$db, inviteCode=<set>)"

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 8473
        const val DEFAULT_DB = "./gebites.db"

        /**
         * The invite code comes from the first source present: GEBITES_INVITE_CODE_FILE, then
         * $CREDENTIALS_DIRECTORY/invite-code (systemd LoadCredential), then GEBITES_INVITE_CODE (for dev). It is
         * required: without one (or with a blank one) this throws [IllegalStateException].
         */
        fun fromEnv(env: Map<String, String> = System.getenv()): ServerConfig {
            val port = env["GEBITES_PORT"]?.let { it.toIntOrNull() ?: error("GEBITES_PORT is no number: $it") }
            val inviteCode =
                env["GEBITES_INVITE_CODE_FILE"]?.let { File(it).readText() }
                    ?: env["CREDENTIALS_DIRECTORY"]?.let { File(it, "invite-code") }?.takeIf { it.isFile }?.readText()
                    ?: env["GEBITES_INVITE_CODE"]
            return ServerConfig(
                host = env["GEBITES_HOST"] ?: DEFAULT_HOST,
                port = port ?: DEFAULT_PORT,
                db = env["GEBITES_DB"] ?: DEFAULT_DB,
                inviteCode =
                    inviteCode?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw IllegalStateException(
                            "No invite code: set GEBITES_INVITE_CODE_FILE, LoadCredential invite-code or " +
                                "GEBITES_INVITE_CODE",
                        ),
            )
        }
    }
}
