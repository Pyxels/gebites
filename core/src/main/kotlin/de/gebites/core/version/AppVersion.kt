package de.gebites.core.version

import de.gebites.core.api.VersionDto

/** A release version, "major.minor.patch" as in version.txt; ordered by its numbers. */
data class AppVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val FORMAT = Regex("""(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})""")

        /** [text] (trimmed) as a version; null unless it is exactly three dot-separated numbers without leading zeros. */
        fun parse(text: String): AppVersion? =
            FORMAT.matchEntire(text.trim())?.destructured?.let { (major, minor, patch) ->
                AppVersion(major.toInt(), minor.toInt(), patch.toInt())
            }
    }
}

/** What the app should tell its player about its version, against the server's (see [versionVerdict]). */
sealed interface Verdict {
    /** Nothing to say. */
    data object Ok : Verdict

    /** The server runs a newer release, [latest]; this app still works with it. */
    data class UpdateAvailable(
        val latest: AppVersion,
    ) : Verdict

    /** The server no longer serves this app: it needs at least [min]; the server runs [latest]. */
    data class UpdateRequired(
        val min: AppVersion,
        val latest: AppVersion,
    ) : Verdict
}

/**
 * The verdict for [app] against the [server]'s answer. No answer (unreachable, or an older server without the route)
 * is [Verdict.Ok], and so is a server that is older or as old. Below the server's minimum is
 * [Verdict.UpdateRequired]; else a newer server is [Verdict.UpdateAvailable]. A version that does not parse counts
 * as missing.
 */
fun versionVerdict(
    app: AppVersion,
    server: VersionDto?,
): Verdict {
    if (server == null) return Verdict.Ok
    val latest = AppVersion.parse(server.version)
    val min = AppVersion.parse(server.minAppVersion)
    return when {
        min != null && app < min -> Verdict.UpdateRequired(min, maxOf(min, latest ?: min))
        latest != null && app < latest -> Verdict.UpdateAvailable(latest)
        else -> Verdict.Ok
    }
}
