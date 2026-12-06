package de.gebites.app.ui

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

/** An ARGB colour as "#RRGGBB" for map styles. */
fun argbToHex(argb: Long): String = String.format(Locale.ENGLISH, "#%06X", argb and 0xFFFFFF)
