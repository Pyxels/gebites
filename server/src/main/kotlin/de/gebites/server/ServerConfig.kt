package de.gebites.server

import java.io.File

/** Server settings, read from the environment (no HOCON). */
data class ServerConfig(
    val host: String,
    val port: Int,
    val db: String,
    val inviteCode: String,
    /** Reverse proxies (canonical IP literals) whose X-Forwarded-For is believed; see [clientAddress]. */
    val trustedProxies: Set<String> = DEFAULT_TRUSTED_PROXIES,
    /** Where feedback reports are written (see [FeedbackStore]): beside the database unless set. */
    val feedbackDir: String = defaultFeedbackDir(db),
) {
    // The invite code never shows up in logs
    override fun toString(): String =
        "ServerConfig(host=$host, port=$port, db=$db, inviteCode=<set>, trustedProxies=$trustedProxies, " +
            "feedbackDir=$feedbackDir)"

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 8473
        const val DEFAULT_DB = "./gebites.db"

        /** A proxy on the same host. */
        val DEFAULT_TRUSTED_PROXIES: Set<String> = setOf("127.0.0.1", "::1").mapNotNull(::canonicalIp).toSet()

        /** The directory `feedback` beside the database file [db]. */
        fun defaultFeedbackDir(db: String): String =
            File(db)
                .absoluteFile.parentFile
                .resolve("feedback")
                .path

        /**
         * The invite code comes from the first source present: GEBITES_INVITE_CODE_FILE, then
         * $CREDENTIALS_DIRECTORY/invite-code (systemd LoadCredential), then GEBITES_INVITE_CODE (for dev). It is
         * required: without one (or with a blank one) this throws [IllegalStateException].
         *
         * GEBITES_TRUSTED_PROXIES lists IP addresses separated by commas or whitespace; empty trusts nobody, unset
         * means [DEFAULT_TRUSTED_PROXIES]. An entry that is no IP address throws [IllegalStateException].
         *
         * GEBITES_FEEDBACK_DIR sets where feedback reports go; unset means [defaultFeedbackDir].
         */
        fun fromEnv(env: Map<String, String> = System.getenv()): ServerConfig {
            val port = env["GEBITES_PORT"]?.let { it.toIntOrNull() ?: error("GEBITES_PORT is no number: $it") }
            val inviteCode =
                env["GEBITES_INVITE_CODE_FILE"]?.let { File(it).readText() }
                    ?: env["CREDENTIALS_DIRECTORY"]?.let { File(it, "invite-code") }?.takeIf { it.isFile }?.readText()
                    ?: env["GEBITES_INVITE_CODE"]
            val trustedProxies =
                env["GEBITES_TRUSTED_PROXIES"]?.let { list ->
                    list
                        .split(',', ' ', '\t', '\n')
                        .filter { it.isNotBlank() }
                        .map { canonicalIp(it) ?: error("GEBITES_TRUSTED_PROXIES: $it is no IP address") }
                        .toSet()
                } ?: DEFAULT_TRUSTED_PROXIES
            val db = env["GEBITES_DB"] ?: DEFAULT_DB
            return ServerConfig(
                host = env["GEBITES_HOST"] ?: DEFAULT_HOST,
                port = port ?: DEFAULT_PORT,
                db = db,
                inviteCode =
                    inviteCode?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw IllegalStateException(
                            "No invite code: set GEBITES_INVITE_CODE_FILE, LoadCredential invite-code or " +
                                "GEBITES_INVITE_CODE",
                        ),
                trustedProxies = trustedProxies,
                feedbackDir = env["GEBITES_FEEDBACK_DIR"]?.takeIf { it.isNotBlank() } ?: defaultFeedbackDir(db),
            )
        }
    }
}
