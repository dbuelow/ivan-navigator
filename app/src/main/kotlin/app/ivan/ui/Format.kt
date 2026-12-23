package app.ivan.ui

import app.ivan.module.ui.km
import java.util.Locale
import kotlin.math.roundToInt

// How numbers are written on the map and in the menu ([km] comes from the module API).

/** "85 m", "1.2 km". */
internal fun distanceText(m: Double): String =
    if (m < 1000) "${(m / 5).roundToInt() * 5} m" else String.format(Locale.US, "%.1f km", m / 1000)

/** Kilometers as a large number: one decimal below 10 km. */
internal fun kmNumber(m: Double): String = String.format(Locale.US, if (m < 10_000) "%.1f" else "%.0f", m / 1000)

/** To the next curve: "now", "240 m", "1.2 km". */
internal fun curveDistance(m: Double) = when {
    m < 20 -> "now"
    m < 1000 -> "${(m / 10).roundToInt() * 10} m"
    else -> String.format(Locale.US, "%.1f km", m / 1000)
}

/** "240 m", "1.2 km", "12 km". */
fun distance(m: Double): String = if (m < 1000) "${(m / 10).roundToInt() * 10} m" else km(m)

/** File size: "28 MB", "1.2 GB". */
internal fun mb(bytes: Long) = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
    bytes >= 1_000_000 -> if (bytes % 1_000_000 == 0L) "${bytes / 1_000_000} MB" else String.format(Locale.US, "%.1f MB", bytes / 1e6)
    else -> "${bytes / 1_000} KB"
}

internal fun percent(f: Float): String = "${(f * 100).roundToInt()} %"

/** "1 track", "3 tracks". */
internal fun plural(n: Int, word: String): String = "$n $word" + if (n == 1) "" else "s"
