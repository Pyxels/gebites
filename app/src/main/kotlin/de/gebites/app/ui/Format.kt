package de.gebites.app.ui

import de.gebites.core.score.DECIMAL_POINTS_BELOW
import de.gebites.core.score.SEASON_ZONE
import de.gebites.core.score.Season
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import java.time.ZonedDateTime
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

/**
 * Hectares: two decimals below 10 ha ("0.42"), one below 100 ("12.4"), none above, with thousands separators ("186",
 * "1,003"); no land at all (less than 0.005 ha) is "0", not a rounded "0.00".
 */
fun formatHa(m2: Double): String {
    val ha = m2 / M2_PER_HA
    val pattern =
        when {
            ha < NO_HA -> return "0"
            ha < 10 -> "%.2f"
            ha < 100 -> "%.1f"
            else -> "%,.0f"
        }
    return String.format(Locale.ENGLISH, pattern, ha)
}

/** Hectares below this show as "0.00": as good as no land. */
private const val NO_HA = 0.005

/**
 * Points from tenths ([de.gebites.core.score.shownTenths]): one decimal below 10 points ("0.3", "9.9"), else whole
 * with thousands separators ("1,284"); no points at all are "0" (concept rule 5).
 */
fun formatPoints(tenths: Long): String =
    if (tenths == 0L) {
        "0"
    } else if (tenths < DECIMAL_POINTS_BELOW * 10L) {
        String.format(Locale.ENGLISH, "%d.%d", tenths / 10, tenths % 10)
    } else {
        String.format(Locale.ENGLISH, "%,d", tenths / 10)
    }

private const val COMPACT_FROM = 100_000L
private const val THOUSAND = 1_000L
private const val MILLION = 1_000_000L

/** Points from tenths for the narrow strip: as [formatPoints] below 100,000, else floored to 0.1k ("123.4k") or 0.1M. */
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

/** A moment in local time, for example "Dec 5, 18:30"; more than 11 months from [nowMs] "Dec 5, 2025, 18:30". */
fun formatRunTime(
    ms: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    return (if (nearNow(at, nowMs, zone)) RunTimeFormat else RunTimeYearFormat).format(at)
}

/** How far from now a day goes without its year: a date of the last (or next) 11 months is clear without one. */
private const val YEARLESS_MONTHS = 11L

/** Whether [at] lies within [YEARLESS_MONTHS] of [nowMs], so its year goes without saying. */
private fun nearNow(
    at: ZonedDateTime,
    nowMs: Long,
    zone: ZoneId,
): Boolean {
    val now = Instant.ofEpochMilli(nowMs).atZone(zone)
    return at.isAfter(now.minusMonths(YEARLESS_MONTHS)) && at.isBefore(now.plusMonths(YEARLESS_MONTHS))
}

/** A pace as minutes and seconds per kilometre, for example "5:32 /km" (rounded to the second). */
fun formatPace(msPerKm: Long): String {
    val total = (msPerKm.coerceAtLeast(0) + 500) / 1000
    return String.format(Locale.ENGLISH, "%d:%02d /km", total / 60, total % 60)
}

private val HeaderDayFormat = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)

/**
 * A run's day and times in one line for its detail, "Mon, Dec 7 · 13:36–13:47"; more than 11 months from [nowMs] with
 * the year, "Mon, Dec 7, 2025 · 13:36–13:47".
 */
fun formatRunHeader(
    startMs: Long,
    endMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val start = Instant.ofEpochMilli(startMs).atZone(zone)
    val end = Instant.ofEpochMilli(endMs).atZone(zone)
    val day = (if (nearNow(start, nowMs, zone)) HeaderDayFormat else DayFormat).format(start)
    return "$day · ${ClockFormat.format(start)}–${ClockFormat.format(end)}"
}

private val DayFormat = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.ENGLISH)

/** A day in local time for headers, for example "Fri, Dec 4, 2026". */
fun formatDay(ms: Long): String = DayFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private val ClockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** A time of day in local time, for example "18:42". */
fun formatClock(ms: Long): String = ClockFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private val ShortDayFormat = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
private val YearDayFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

/** A day in [zone], for example "Dec 6"; more than 11 months from [nowMs] "Dec 6, 2025". */
fun formatShortDay(
    ms: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    return (if (nearNow(at, nowMs, zone)) ShortDayFormat else YearDayFormat).format(at)
}

private val WeekdayFormat = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

/**
 * When a season is final (or a run of it can no longer change), in German time like the seasons: a midnight as the
 * night before it, "Sat night, midnight" (read as Sunday night otherwise), any other time "Sun, Jan 3, 00:30".
 */
fun formatFinalMoment(ms: Long): String {
    val at = Instant.ofEpochMilli(ms).atZone(SEASON_ZONE)
    if (at.hour == 0 && at.minute == 0) return "${WeekdayFormat.format(at.minusDays(1))} night, midnight"
    return formatWeekdayClock(ms, SEASON_ZONE)
}

/** A season's final day in German time, for "final since Jan 3". */
fun formatFinalDay(ms: Long): String = ShortDayFormat.format(Instant.ofEpochMilli(ms).atZone(SEASON_ZONE))

/** Time left as a count: [amount] whole [hours] (or minutes, below an hour). */
data class Countdown(
    val amount: Int,
    val hours: Boolean,
)

private const val MS_PER_HOUR = 60 * MS_PER_MINUTE

/**
 * [ms] left, as a count for "33 h" or "45 min": the nearest whole hour from one hour on (at least 1), else the
 * minutes rounded up (at least 1).
 */
fun countdown(ms: Long): Countdown {
    val left = ms.coerceAtLeast(0)
    if (left >= MS_PER_HOUR) return Countdown(((left + MS_PER_HOUR / 2) / MS_PER_HOUR).toInt(), hours = true)
    return Countdown(((left + MS_PER_MINUTE - 1) / MS_PER_MINUTE).toInt().coerceAtLeast(1), hours = false)
}

/** [left] in short, "33 h" or "45 min". */
fun formatCountdown(left: Countdown): String = if (left.hours) "${left.amount} h" else "${left.amount} min"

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
