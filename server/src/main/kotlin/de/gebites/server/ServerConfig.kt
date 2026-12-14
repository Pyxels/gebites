package de.gebites.server

import de.gebites.core.version.AppVersion
import java.io.File
import java.io.IOException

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
    /** The oldest app version served, "major.minor.patch"; an older app asks its player to update. */
    val minAppVersion: String = OLDEST_SUPPORTED_APP,
    /** The built web app, served at `/` when set; null serves the API only. */
    val webDir: String? = null,
    /** The secret Garmin keys are sealed with (concept rule 29); null: the server does not fetch Garmin runs. */
    val garminSecret: String? = null,
) {
    // The invite code and the Garmin secret never show up in logs
    override fun toString(): String =
        "ServerConfig(host=$host, port=$port, db=$db, inviteCode=<set>, trustedProxies=$trustedProxies, " +
            "feedbackDir=$feedbackDir, minAppVersion=$minAppVersion, webDir=$webDir, " +
            "garmin=${if (garminSecret == null) "off" else "on"})"

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 8473
        const val DEFAULT_DB = "./gebites.db"

        /** The shortest invite code accepted; wrong codes are rate limited, but a short one could still be guessed. */
        const val MIN_INVITE_CODE_LENGTH = 8

        /**
         * The oldest app version this server code still serves, the default of [minAppVersion]. Raise it to the first
         * app release that speaks the new wire format whenever a change breaks older apps (a request or response
         * they cannot handle); additive changes that older apps ignore leave it as it is. 0.12.0: land ages, the group
         * and steal bonuses count (rules 30 to 32) and thin GPS strips go to the claim beside them (rule 33), and older
         * apps would replay the land and the standings without them.
         */
        const val OLDEST_SUPPORTED_APP = "0.12.0"

        /** The shortest Garmin secret accepted: it guards every player's key. */
        const val MIN_GARMIN_SECRET_LENGTH = 32

        /** The trimmed text of the secret [file]; [IllegalStateException] (a refused setting) when it cannot be read. */
        private fun readSecret(file: File): String =
            try {
                file.readText().trim()
            } catch (_: IOException) {
                error("The Garmin secret ${file.path} cannot be read")
            }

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
         * required: without one, or with one shorter than [MIN_INVITE_CODE_LENGTH] characters (after trimming), this
         * throws [IllegalStateException].
         *
         * GEBITES_TRUSTED_PROXIES lists IP addresses separated by commas or whitespace; empty trusts nobody, unset
         * means [DEFAULT_TRUSTED_PROXIES]. An entry that is no IP address throws [IllegalStateException].
         *
         * GEBITES_FEEDBACK_DIR sets where feedback reports go; unset means [defaultFeedbackDir].
         *
         * GEBITES_MIN_APP_VERSION raises (or lowers) the oldest app version served; unset or blank means
         * [OLDEST_SUPPORTED_APP]. A value that is no "major.minor.patch" throws [IllegalStateException].
         *
         * GEBITES_WEB_DIR is the directory of the built web app (its `index.html` and `assets`), served at `/`; unset
         * or blank serves the API only. One that is no directory throws [IllegalStateException].
         *
         * The Garmin secret (concept rules 26 to 29) comes from GEBITES_GARMIN_SECRET_FILE, else
         * $CREDENTIALS_DIRECTORY/garmin-secret (systemd LoadCredential); without one the server does not fetch Garmin
         * runs. One shorter than [MIN_GARMIN_SECRET_LENGTH] characters (after trimming), or a file that cannot be read,
         * throws [IllegalStateException].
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
            val minAppVersion =
                env["GEBITES_MIN_APP_VERSION"]?.takeIf { it.isNotBlank() }?.let {
                    AppVersion.parse(it)?.toString()
                        ?: error("GEBITES_MIN_APP_VERSION is no major.minor.patch version: $it")
                } ?: OLDEST_SUPPORTED_APP
            val webDir =
                env["GEBITES_WEB_DIR"]?.takeIf { it.isNotBlank() }?.also {
                    check(File(it).isDirectory) { "GEBITES_WEB_DIR is no directory: $it" }
                }
            val code =
                inviteCode?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalStateException(
                        "No invite code: set GEBITES_INVITE_CODE_FILE, LoadCredential invite-code or " +
                            "GEBITES_INVITE_CODE",
                    )
            val length = code.codePointCount(0, code.length)
            check(length >= MIN_INVITE_CODE_LENGTH) {
                "The invite code has $length characters, at least $MIN_INVITE_CODE_LENGTH are needed so it cannot " +
                    "be guessed; pick a long random one, e.g. `openssl rand -base64 24`"
            }
            val garminSecret =
                env["GEBITES_GARMIN_SECRET_FILE"]?.takeIf { it.isNotBlank() }?.let { path ->
                    File(path).takeIf { it.isFile }?.let(::readSecret)
                        ?: error("GEBITES_GARMIN_SECRET_FILE is no readable file: $path")
                } ?: env["CREDENTIALS_DIRECTORY"]
                    ?.let { File(it, "garmin-secret") }
                    ?.takeIf { it.isFile }
                    ?.let(::readSecret)
            garminSecret?.let {
                check(it.length >= MIN_GARMIN_SECRET_LENGTH) {
                    "The Garmin secret has ${it.length} characters, at least $MIN_GARMIN_SECRET_LENGTH are needed; " +
                        "make one with `openssl rand -base64 32`"
                }
            }
            return ServerConfig(
                host = env["GEBITES_HOST"] ?: DEFAULT_HOST,
                port = port ?: DEFAULT_PORT,
                db = db,
                inviteCode = code,
                trustedProxies = trustedProxies,
                feedbackDir = env["GEBITES_FEEDBACK_DIR"]?.takeIf { it.isNotBlank() } ?: defaultFeedbackDir(db),
                minAppVersion = minAppVersion,
                webDir = webDir,
                garminSecret = garminSecret,
            )
        }
    }
}
