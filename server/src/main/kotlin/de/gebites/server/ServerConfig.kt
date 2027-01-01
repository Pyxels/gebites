package de.gebites.server

import de.gebites.core.score.Season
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
    /** Polar AccessLink (concept rules 34 to 37); null: the server does not fetch Polar runs. */
    val polar: PolarConfig? = null,
    /**
     * The server's public address (GEBITES_PUBLIC_URL), the web app's; with an https one the server pushes to
     * subscribed web apps (Web Push, its VAPID contact). Null: no pushes.
     */
    val publicUrl: String? = null,
    /** The awards given by hand (concept rule 48), by season. */
    val specialAwards: Map<Season, SpecialAward> = emptyMap(),
) {
    /** The VAPID contact when the server pushes: [publicUrl] when https (Apple takes no other URL), else null. */
    val pushContact: String? get() = publicUrl?.takeIf { it.startsWith("https://") }

    // The invite code and the Garmin and Polar secrets never show up in logs
    override fun toString(): String =
        "ServerConfig(host=$host, port=$port, db=$db, inviteCode=<set>, trustedProxies=$trustedProxies, " +
            "feedbackDir=$feedbackDir, minAppVersion=$minAppVersion, webDir=$webDir, " +
            "garmin=${if (garminSecret == null) "off" else "on"}, polar=${polar ?: "off"}, " +
            "push=${if (pushContact == null) "off" else "on"}, specialAwards=${specialAwards.size})"

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 8473
        const val DEFAULT_DB = "./gebites.db"

        /** The shortest invite code accepted; wrong codes are rate limited, but a short one could still be guessed. */
        const val MIN_INVITE_CODE_LENGTH = 8

        /**
         * The oldest app version this server code still serves, the default of [minAppVersion]. Raise it to the first
         * app release that speaks the new wire format whenever a change breaks older apps (a request or response
         * they cannot handle); additive changes that older apps ignore leave it as it is. 0.18.0: the app gets the
         * world with `POST /sync` instead of replaying the claims, whose list (`GET /claims`, `/links`) is gone.
         */
        const val OLDEST_SUPPORTED_APP = "0.18.0"

        /** The shortest Garmin secret accepted: it guards every player's key. */
        const val MIN_GARMIN_SECRET_LENGTH = 32

        /** The shortest Polar secret accepted: it guards every player's Polar access. */
        const val MIN_POLAR_SECRET_LENGTH = 32

        /**
         * The trimmed text of the secret [file] ([what] names it); [IllegalStateException] (a refused setting) when it
         * cannot be read.
         */
        private fun readSecret(
            file: File,
            what: String,
        ): String =
            try {
                file.readText().trim()
            } catch (_: IOException) {
                error("The $what ${file.path} cannot be read")
            }

        /**
         * The secret [what] from the file named by [variable], else from [credential] in $CREDENTIALS_DIRECTORY; null
         * when neither is there. A [variable] naming no readable file throws [IllegalStateException].
         */
        private fun secretOf(
            env: Map<String, String>,
            variable: String,
            credential: String,
            what: String,
        ): String? =
            env[variable]?.takeIf { it.isNotBlank() }?.let { path ->
                File(path).takeIf { it.isFile }?.let { readSecret(it, what) }
                    ?: error("$variable is no readable file: $path")
            } ?: env["CREDENTIALS_DIRECTORY"]
                ?.let { File(it, credential) }
                ?.takeIf { it.isFile }
                ?.let { readSecret(it, what) }

        /**
         * [text] as the server's public address: https (http only for 127.0.0.1 or localhost), a host, no query or
         * fragment, without a trailing slash; [IllegalStateException] otherwise.
         */
        fun publicUrl(text: String): String {
            val trimmed = text.trim().trimEnd('/')
            val uri =
                try {
                    java.net.URI(trimmed)
                } catch (_: java.net.URISyntaxException) {
                    error("GEBITES_PUBLIC_URL is no URL: $text")
                }
            val host = uri.host ?: error("GEBITES_PUBLIC_URL has no host: $text")
            val local = host == "127.0.0.1" || host == "localhost"
            check(uri.scheme == "https" || (uri.scheme == "http" && local)) {
                "GEBITES_PUBLIC_URL must be https (http only for 127.0.0.1 or localhost): $text"
            }
            check(uri.rawQuery == null && uri.rawFragment == null && uri.rawUserInfo == null) {
                "GEBITES_PUBLIC_URL may have no query, fragment or user: $text"
            }
            return trimmed
        }

        /**
         * Polar from [env]: GEBITES_POLAR_CLIENT_ID, the client secret from GEBITES_POLAR_CLIENT_SECRET_FILE else
         * $CREDENTIALS_DIRECTORY/polar-client-secret, the seal secret from GEBITES_POLAR_SECRET_FILE else
         * $CREDENTIALS_DIRECTORY/polar-secret, GEBITES_PUBLIC_URL and GEBITES_POLAR_WEBHOOK (default true). None of
         * the first three: null (off). Some but not all, or bad values: [IllegalStateException].
         */
        private fun polarOf(env: Map<String, String>): PolarConfig? {
            val clientId = env["GEBITES_POLAR_CLIENT_ID"]?.trim()?.takeIf { it.isNotEmpty() }
            val clientSecret =
                secretOf(env, "GEBITES_POLAR_CLIENT_SECRET_FILE", "polar-client-secret", "Polar client secret")
                    ?.takeIf { it.isNotEmpty() }
            val sealSecret =
                secretOf(env, "GEBITES_POLAR_SECRET_FILE", "polar-secret", "Polar secret")?.takeIf { it.isNotEmpty() }
            if (clientId == null && clientSecret == null && sealSecret == null) return null
            val missing =
                listOfNotNull(
                    "GEBITES_POLAR_CLIENT_ID".takeIf { clientId == null },
                    "the Polar client secret".takeIf { clientSecret == null },
                    "the Polar secret".takeIf { sealSecret == null },
                    "GEBITES_PUBLIC_URL".takeIf { env["GEBITES_PUBLIC_URL"].isNullOrBlank() },
                )
            check(missing.isEmpty()) { "Polar is configured only in part: ${missing.joinToString()} missing" }
            checkNotNull(sealSecret)
            check(sealSecret.length >= MIN_POLAR_SECRET_LENGTH) {
                "The Polar secret has ${sealSecret.length} characters, at least $MIN_POLAR_SECRET_LENGTH are " +
                    "needed; make one with `openssl rand -base64 32`"
            }
            val webhook =
                when (env["GEBITES_POLAR_WEBHOOK"]?.trim()?.lowercase()) {
                    null, "", "true", "1" -> true
                    "false", "0" -> false
                    else -> error("GEBITES_POLAR_WEBHOOK is true or false")
                }
            return PolarConfig(
                clientId = checkNotNull(clientId),
                clientSecret = checkNotNull(clientSecret),
                sealSecret = sealSecret,
                publicUrl = publicUrl(env.getValue("GEBITES_PUBLIC_URL")),
                webhook = webhook,
            )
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
         *
         * Polar (concept rules 34 to 37) is on when its client id and secrets are set, see [polarOf].
         *
         * GEBITES_SPECIAL_AWARDS_FILE names the JSON file of the awards given by hand (concept rule 48), see
         * [readSpecialAwards]; unset or blank means none.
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
            val garminSecret = secretOf(env, "GEBITES_GARMIN_SECRET_FILE", "garmin-secret", "Garmin secret")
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
                polar = polarOf(env),
                publicUrl = env["GEBITES_PUBLIC_URL"]?.takeIf { it.isNotBlank() }?.let(::publicUrl),
                specialAwards =
                    env["GEBITES_SPECIAL_AWARDS_FILE"]
                        ?.takeIf { it.isNotBlank() }
                        ?.let { readSpecialAwards(File(it)) }
                        .orEmpty(),
            )
        }
    }
}

/**
 * Polar AccessLink: the server's client ([clientId], [clientSecret]) as registered with Polar, the secret the players'
 * access is sealed with ([sealSecret]), the server's [publicUrl] (Polar sends players back to its
 * `/api/v1/polar/callback` and its notices to `/api/v1/polar/webhook`), and whether the webhook is set up. Its
 * [toString] shows no secret.
 */
data class PolarConfig(
    val clientId: String,
    val clientSecret: String,
    val sealSecret: String,
    val publicUrl: String,
    val webhook: Boolean = true,
) {
    override fun toString(): String = "on, publicUrl=$publicUrl, webhook=$webhook"
}
