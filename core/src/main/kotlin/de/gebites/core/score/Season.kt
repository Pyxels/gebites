package de.gebites.core.score

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** Calendar months in German time (CET/CEST); phone and server must agree, so nothing else may pick a zone. */
val SEASON_ZONE: ZoneId = ZoneId.of("Europe/Berlin")

const val MS_PER_MINUTE = 60_000L

/**
 * How long a season stays open after its end: 48 hours. Until then disputes, joins and deletions of its runs still
 * change its standings (they are provisional); from then on it is final and nothing may change it.
 */
const val SEASON_GRACE_MS = 48 * 60 * 60 * 1000L

/** A scoring season: one calendar month in [SEASON_ZONE], from [startMs] (inclusive) to [endMs] (exclusive). */
data class Season(
    val year: Int,
    val month: Int,
) : Comparable<Season> {
    init {
        require(month in 1..12) { "month $month not in 1..12" }
    }

    val startMs: Long
        get() =
            YearMonth
                .of(year, month)
                .atDay(1)
                .atStartOfDay(SEASON_ZONE)
                .toInstant()
                .toEpochMilli()

    val endMs: Long get() = next().startMs

    /** When the season becomes final: [SEASON_GRACE_MS] after its end. */
    val finalAtMs: Long get() = endMs + SEASON_GRACE_MS

    /** Whether the season is final at [atMs]: its standings can no longer change. */
    fun isFinal(atMs: Long): Boolean = atMs >= finalAtMs

    /** Whether the season has ended at [atMs] but is not final yet: its standings are provisional. */
    fun isProvisional(atMs: Long): Boolean = atMs >= endMs && !isFinal(atMs)

    /** "2026-12": the season's id on the wire and in saved UI state. */
    val key: String get() = String.format(Locale.ROOT, "%04d-%02d", year, month)

    fun next(): Season = if (month == 12) Season(year + 1, 1) else Season(year, month + 1)

    fun previous(): Season = if (month == 1) Season(year - 1, 12) else Season(year, month - 1)

    override fun compareTo(other: Season): Int = compareValuesBy(this, other, Season::year, Season::month)

    companion object {
        /** The season [ms] falls in. */
        fun of(ms: Long): Season {
            val ym = YearMonth.from(Instant.ofEpochMilli(ms).atZone(SEASON_ZONE))
            return Season(ym.year, ym.monthValue)
        }

        /**
         * Whether a claim accepted at [claimAtMs] may still be changed at [nowMs] (disputed, joined or deleted): until
         * its season is final. The one rule the phone (what it offers) and the server (what it accepts) share, so a
         * final season never changes: the server stores no event after it, and replay only applies stored events.
         */
        fun isOpenFor(
            claimAtMs: Long,
            nowMs: Long,
        ): Boolean = !of(claimAtMs).isFinal(nowMs)

        private val KEY = Regex("""(\d{4})-(\d{2})""")

        /** The season of a [key] like "2026-12"; null when it is not one. */
        fun parse(key: String): Season? {
            val m = KEY.matchEntire(key) ?: return null
            val month = m.groupValues[2].toInt()
            if (month !in 1..12) return null
            return Season(m.groupValues[1].toInt(), month)
        }
    }
}
