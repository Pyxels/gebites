package de.gebites.app.net

import java.net.URI
import java.net.URISyntaxException

/** A server address as typed, checked. */
sealed interface ServerUrl {
    /** Usable: [url] with a scheme and without a trailing slash. */
    data class Ok(
        val url: String,
    ) : ServerUrl

    /** http where only https is allowed (release builds). */
    data object Insecure : ServerUrl

    data object Invalid : ServerUrl
}

/**
 * Trims [raw], adds `https://` when no scheme is given and drops trailing slashes. Plain http only with [allowHttp]
 * (the debug build, for LAN testing).
 */
fun normalizeServerUrl(
    raw: String,
    allowHttp: Boolean,
): ServerUrl {
    var url = raw.trim()
    if (url.isEmpty()) return ServerUrl.Invalid
    if (!url.contains("://")) url = "https://$url"
    url = url.trimEnd('/')
    val uri =
        try {
            URI(url)
        } catch (_: URISyntaxException) {
            return ServerUrl.Invalid
        }
    if (uri.host.isNullOrEmpty() || uri.query != null || uri.fragment != null) return ServerUrl.Invalid
    return when (uri.scheme?.lowercase()) {
        "https" -> ServerUrl.Ok(url)
        "http" -> if (allowHttp) ServerUrl.Ok(url) else ServerUrl.Insecure
        else -> ServerUrl.Invalid
    }
}
