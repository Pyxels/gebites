package de.gebites.app.account

import de.gebites.core.api.DeviceLimits
import java.util.Locale

/**
 * This phone's name in the list of my devices, from Android's `Build.MANUFACTURER` and `Build.MODEL`: the model with
 * its maker in front ("Samsung SM-S911B"), unless the model names the maker already ("OnePlus 9") or is a Pixel
 * ("Pixel 8", not "Google Pixel 8"). At most [DeviceLimits.MAX_LABEL] characters; [DeviceLimits.DEFAULT_LABEL] without
 * either.
 */
fun deviceLabel(
    manufacturer: String?,
    model: String?,
): String {
    val maker = manufacturer.squeezed()
    val name = model.squeezed()
    val label =
        when {
            name.isEmpty() -> maker.capitalized()
            maker.isEmpty() -> name
            name.startsWith(maker, ignoreCase = true) -> name
            maker.equals("Google", ignoreCase = true) && name.startsWith("Pixel", ignoreCase = true) -> name
            else -> "${maker.capitalized()} $name"
        }
    return label.take(DeviceLimits.MAX_LABEL).trim().ifEmpty { DeviceLimits.DEFAULT_LABEL }
}

private fun String?.squeezed(): String = orEmpty().trim().replace(Regex("\\s+"), " ")

private fun String.capitalized(): String = replaceFirstChar { it.titlecase(Locale.ROOT) }

/**
 * A pairing code as typed: its letters and digits in lower case (the server ignores case and spaces; dashes and the
 * space of the grouped form go too), at most [DeviceLimits.PAIRING_CODE_LENGTH].
 */
fun normalizePairingCode(raw: String): String =
    raw
        .filter { it.isLetterOrDigit() }
        .lowercase(Locale.ROOT)
        .take(DeviceLimits.PAIRING_CODE_LENGTH)

/** A pairing code in two groups of four for reading out, "abcd efgh". */
fun groupPairingCode(code: String): String = code.chunked(PAIRING_GROUP).joinToString(" ")

/** Characters per group of a shown pairing code. */
const val PAIRING_GROUP = 4

/** What the link of "Add a device" holds: the server's address and the code. */
data class PairLink(
    val server: String,
    val code: String,
)

private const val PAIR_FRAGMENT = "#pair="

/** The link of "Add a device" for the server at [serverUrl] (no trailing slash): `https://host/#pair=CODE`. */
fun pairLink(
    serverUrl: String,
    code: String,
): String = "$serverUrl/$PAIR_FRAGMENT$code"

/**
 * The server and code of a pasted link of "Add a device" (`https://host/#pair=CODE`, any case, with or without the
 * slash before `#`); null for anything else, a plain code included. The server is as written, checked later like a
 * typed address.
 */
fun parsePairLink(raw: String): PairLink? {
    val text = raw.trim()
    val at = text.indexOf(PAIR_FRAGMENT, ignoreCase = true)
    if (at <= 0) return null
    // A link pasted after text already in the field: the server starts at its scheme
    val before = text.substring(0, at)
    val scheme = before.lastIndexOf("://").let { if (it < 0) -1 else before.lastIndexOf("http", it, ignoreCase = true) }
    val server = (if (scheme > 0) before.substring(scheme) else before).trimEnd('/')
    val code = normalizePairingCode(text.substring(at + PAIR_FRAGMENT.length).substringBefore('&'))
    if (server.isBlank() || code.isEmpty()) return null
    return PairLink(server, code)
}
