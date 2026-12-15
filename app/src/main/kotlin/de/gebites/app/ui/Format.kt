package de.gebites.app.ui

import de.gebites.core.score.DECIMAL_POINTS_BELOW
import de.gebites.core.score.Season
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Kilometres with two decimals, for example "3.27". */
fun formatKm(metres: Double): String = String.format(Locale.ENGLISH, "%.2f", metres / 1000.0)

/** A distance in whole metres below 1 km ("91 m"), else in kilometres ("1.25 km"). */
fun formatDistance(metres: Double): String {
    val m = metres.roundToInt()
    return if (m < 1_000) "$m m" else "${formatKm(metres)} km"
}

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

private const val MS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
private const val HOURS_PER_DAY = 24L

/**
 * How long ago something was, roughly, for a sentence like "14 h ago": whole minutes below an hour ("25 min"), whole
 * hours below two days ("14 h", "30 h"), whole days from then on ("3 d").
 */
fun formatAge(ms: Long): String {
    val minutes = ms.coerceAtLeast(0) / MS_PER_MINUTE
    val hours = minutes / MINUTES_PER_HOUR
    return when {
        hours < 1 -> "$minutes min"
        hours < 2 * HOURS_PER_DAY -> "$hours h"
        else -> "${hours / HOURS_PER_DAY} d"
    }
}

/** Square metres in a hectare. */
internal const val M2_PER_HA = 10_000.0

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

/**
 * Points from tenths ([de.gebites.core.score.shownTenths]): one decimal below 10 points ("0.3", "9.9"), else whole
 * with thousands separators ("1,284").
 */
fun formatPoints(tenths: Long): String =
    if (tenths < DECIMAL_POINTS_BELOW * 10L) {
        String.format(Locale.ENGLISH, "%d.%d", tenths / 10, tenths % 10)
    } else {
        String.format(Locale.ENGLISH, "%,d", tenths / 10)
    }

private const val COMPACT_FROM = 10_000L
private const val THOUSAND = 1_000L
private const val MILLION = 1_000_000L

/** Points from tenths for the narrow strip: as [formatPoints] below 10,000, else floored to 0.1k ("12.3k") or 0.1M. */
fun formatPointsCompact(tenths: Long): String {
    val points = tenths / 10
    val (unit, suffix) =
        when {
            points < COMPACT_FROM -> return formatPoints(tenths)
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

/*
 * Dates come in one family: short "Dec 6, 21:47" for moments in lists, cards and notices ([formatRunTime]), long
 * "Sun, Dec 6, 2026" for headers ([formatDay]), the time of day "21:47" ([formatClock]) and ranges built from the
 * short form ([formatHoldRange]). English like the rest of the app, with a 24-hour clock, in the phone's time zone.
 */
private val RunTimeFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH)
private val RunTimeYearFormat = DateTimeFormatter.ofPattern("MMM d, yyyy, HH:mm", Locale.ENGLISH)

/** A moment in local time, for example "Dec 5, 18:30"; outside the year of [nowMs] "Dec 5, 2025, 18:30". */
fun formatRunTime(
    ms: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    val format = if (at.year == Instant.ofEpochMilli(nowMs).atZone(zone).year) RunTimeFormat else RunTimeYearFormat
    return format.format(at)
}

/** A pace as minutes and seconds per kilometre, for example "5:32 /km" (rounded to the second). */
fun formatPace(msPerKm: Long): String {
    val total = (msPerKm.coerceAtLeast(0) + 500) / 1000
    return String.format(Locale.ENGLISH, "%d:%02d /km", total / 60, total % 60)
}

private val DayFormat = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.ENGLISH)

/** A day in local time for headers, for example "Fri, Dec 4, 2026". */
fun formatDay(ms: Long): String = DayFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private val ClockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** A time of day in local time, for example "18:42". */
fun formatClock(ms: Long): String = ClockFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private val ShortDayFormat = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
private val YearDayFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

/** A day in [zone], for example "Dec 6"; outside the year of [nowMs] "Dec 6, 2025". */
fun formatShortDay(
    ms: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    val format = if (at.year == Instant.ofEpochMilli(nowMs).atZone(zone).year) ShortDayFormat else YearDayFormat
    return format.format(at)
}

/** A day and time of day in [zone], for example "Dec 6, 20:47". */
fun formatDayClock(
    ms: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    return "${ShortDayFormat.format(at)}, ${ClockFormat.format(at)}"
}

private val WeekdayDayFormat = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)

/** A weekday, day and time of day in [zone], for example "Sun, Jan 3, 00:00". */
fun formatWeekdayClock(
    ms: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    return "${WeekdayDayFormat.format(at)}, ${ClockFormat.format(at)}"
}

/** "1st", "2nd", "3rd", "4th", "11th", "21st". */
fun formatOrdinal(n: Int): String {
    val suffix =
        when {
            n % 100 in 11..13 -> "th"
            n % 10 == 1 -> "st"
            n % 10 == 2 -> "nd"
            n % 10 == 3 -> "rd"
            else -> "th"
        }
    return "$n$suffix"
}

/** A hold that ended within this of its start shows times on both ends, even across midnight. */
private const val SHORT_HOLD_MS = 24 * 60 * 60_000L

/**
 * When an owner held land, in [zone]: "Nov 4 – Dec 4"; within a day "Dec 6, 20:32 – 20:47", or "Dec 6, 23:50 – Dec
 * 7, 00:10" across midnight; within one minute "Dec 6, 20:47"; still held ([untilMs] null) "since Dec 4". Days carry
 * their year when the two ends differ in year or one is not in the year of [nowMs].
 */
fun formatHoldRange(
    fromMs: Long,
    untilMs: Long?,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val from = Instant.ofEpochMilli(fromMs).atZone(zone)
    val until = untilMs?.let { Instant.ofEpochMilli(it).atZone(zone) }
    val year = Instant.ofEpochMilli(nowMs).atZone(zone).year
    val withYear = from.year != year || (until != null && until.year != from.year)
    val days = if (withYear) YearDayFormat else ShortDayFormat
    val fromDay = days.format(from)
    if (until == null) return "since $fromDay"
    val untilDay = days.format(until)
    val fromClock = ClockFormat.format(from)
    val untilClock = ClockFormat.format(until)
    return when {
        fromDay == untilDay && fromClock == untilClock -> "$fromDay, $fromClock"
        fromDay == untilDay -> "$fromDay, $fromClock – $untilClock"
        untilMs - fromMs < SHORT_HOLD_MS -> "$fromDay, $fromClock – $untilDay, $untilClock"
        else -> "$fromDay – $untilDay"
    }
}
