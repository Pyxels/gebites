package de.gebites.server

import java.net.InetAddress
import java.net.UnknownHostException

private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
private val IPV6 = Regex("""[0-9A-Fa-f:.]+""")

/**
 * The canonical form of an IP literal, so differently written addresses compare equal ("::1" and
 * "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1" and "127.0.0.1"); brackets are dropped. Null when [s] is no IP literal. Never
 * resolves a name: only strings that look like an IPv4 or IPv6 literal reach [InetAddress].
 */
internal fun canonicalIp(s: String): String? {
    val text = s.trim().removeSurrounding("[", "]")
    val literal =
        when {
            IPV4.matches(text) -> text.split('.').all { it.toInt() <= MAX_OCTET }
            ':' in text -> IPV6.matches(text)
            else -> false
        }
    if (!literal) return null
    return try {
        InetAddress.getByName(text).hostAddress
    } catch (_: UnknownHostException) {
        null
    }
}

private const val MAX_OCTET = 255

/**
 * The client of a request, as a rate limit key: the TCP [peer] unless it is one of the [trusted] proxies (canonical
 * forms). Behind a trusted proxy it is the rightmost X-Forwarded-For hop that is not a trusted proxy itself; hops
 * further left were written by the client and are never believed. All hops trusted: the leftmost. A hop that is no IP
 * literal counts as untrusted and is returned as it is.
 */
internal fun clientAddress(
    peer: String,
    forwardedFor: List<String>?,
    trusted: Set<String>,
): String {
    val peerIp = canonicalIp(peer) ?: return peer
    if (peerIp !in trusted) return peerIp
    val hops =
        forwardedFor
            .orEmpty()
            .flatMap { it.split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    if (hops.isEmpty()) return peerIp
    for (hop in hops.asReversed()) {
        val ip = canonicalIp(hop) ?: return hop
        if (ip !in trusted) return ip
    }
    return canonicalIp(hops.first()) ?: hops.first()
}
