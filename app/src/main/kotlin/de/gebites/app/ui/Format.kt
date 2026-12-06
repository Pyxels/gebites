package de.gebites.app.ui

import de.gebites.core.score.Season
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Kilometres with two decimals, for example "3.27". */
fun formatKm(metres: Double): String = String.format(Locale.ENGLISH, "%.2f", metres / 1000.0)

/** Elapsed time as "m:ss" below an hour, else "h:mm:ss". */
fun formatDuration(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.ENGLISH, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.ENGLISH, "%d:%02d", m, s)
    }
}

private const val M2_PER_HA = 10_000.0

/** Hectares: two decimals below 10 ha ("0.42"), one below 100 ("12.4"), none above ("186"). */
fun formatHa(m2: Double): String {
    val ha = m2 / M2_PER_HA
    val pattern =
        when {
            ha < 10 -> "%.2f"
            ha < 100 -> "%.1f"
            else -> "%.0f"
        }
    return String.format(Locale.ENGLISH, pattern, ha)
}

/** Points with thousands separators, for example "1,284". */
fun formatPoints(points: Long): String = String.format(Locale.ENGLISH, "%,d", points)

private const val COMPACT_FROM = 10_000L
private const val THOUSAND = 1_000L
private const val MILLION = 1_000_000L

/** Points for the narrow strip: as [formatPoints] below 10,000, else floored to 0.1k ("12.3k") or 0.1M ("1.2M"). */
fun formatPointsCompact(points: Long): String {
    val (unit, suffix) =
        when {
            points < COMPACT_FROM -> return formatPoints(points)
            points < MILLION -> THOUSAND to "k"
            else -> MILLION to "M"
        }
    val tenths = points / (unit / 10)
    return String.format(Locale.ENGLISH, "%d.%d%s", tenths / 10, tenths % 10, suffix)
}

/** The season's month, for example "December". */
fun formatMonth(season: Season): String = Month.of(season.month).getDisplayName(TextStyle.FULL, Locale.ENGLISH)

/** The season's month and year, for example "December 2026". */
fun formatSeason(season: Season): String = "${formatMonth(season)} ${season.year}"

/** An ARGB colour as "#RRGGBB" for map styles. */
fun argbToHex(argb: Long): String = String.format(Locale.ENGLISH, "#%06X", argb and 0xFFFFFF)

/**
 * Names as a list: "Ann", "Ann and Bob", "Ann, Bob and Cat". [pair] joins the last two (from the `names_pair`
 * string), commas the rest.
 */
fun joinNames(
    names: List<String>,
    pair: (String, String) -> String,
): String =
    when (names.size) {
        0 -> ""
        1 -> names.single()
        else -> pair(names.dropLast(1).joinToString(", "), names.last())
    }

private val RunTimeFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH)

/** A moment in local time, for example "Dec 5, 18:30". */
fun formatRunTime(ms: Long): String = RunTimeFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
