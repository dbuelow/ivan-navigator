package app.ivan.ui

import app.ivan.core.nav.ObstacleKind
import app.ivan.settings.NightMode

/** The menu's small decisions and texts, kept out of the Compose code (unit-tested). */

/** Back on a sub-page goes up one level: the download page belongs to "Maps", a module page to "Modules". */
internal fun menuParent(page: MenuPage): MenuPage = when (page) {
    MenuPage.DOWNLOAD -> MenuPage.MAPS
    MenuPage.MODULE -> MenuPage.MODULES
    else -> MenuPage.ROOT
}

/** Night map quick switch: off → on → auto (sunset/sunrise) → off. */
internal fun nextNightMode(m: NightMode): NightMode = when (m) {
    NightMode.OFF -> NightMode.ON
    NightMode.ON -> NightMode.AUTO
    NightMode.AUTO -> NightMode.OFF
}

/** "Tracks" tile: what there is, or what to do without any file. */
internal fun tracksSubtitle(files: Int, tracks: Int): String =
    if (files == 0) "Import GPX or ZIP" else "${plural(files, "file")} · ${plural(tracks, "track")}"

/** "Maps" tile: number of maps, and whether an own terrain folder is used. */
internal fun mapsSubtitle(maps: Int, ownTerrain: Boolean): String = plural(maps, "map") + if (ownTerrain) " · terrain" else ""

/** "Map style" tile: map size and night mode. */
internal fun mapStyleSubtitle(mapScale: Float, night: NightMode): String = "${percent(mapScale)} · night ${nightLabel(night).lowercase()}"

/** "On the track" tile: the first kind that occurs as the large number, the other kinds as the note. Null = none at all. */
internal fun obstacleFigures(counts: Map<ObstacleKind, Int>): Triple<Int, String, String>? {
    fun name(k: ObstacleKind, n: Int) = when (k) {
        ObstacleKind.GATE -> if (n == 1) "gate" else "gates"
        ObstacleKind.BARRIER -> if (n == 1) "barrier" else "barriers"
        ObstacleKind.FORD -> if (n == 1) "ford" else "fords"
    }
    val main = ObstacleKind.entries.firstOrNull { (counts[it] ?: 0) > 0 } ?: return null
    val n = counts[main] ?: 0
    val rest = ObstacleKind.entries.filter { it != main }.joinToString(" · ") { "${counts[it] ?: 0} ${name(it, counts[it] ?: 0)}" }
    return Triple(n, name(main, n), rest)
}

/** Track list: does a file show for this search and filter? [keys]: its tracks' keys. */
internal fun fileMatches(
    title: String, trackNames: List<String>, keys: List<String>, hidden: Set<String>, query: String, filter: TrackFilter,
): Boolean {
    val q = query.trim()
    val matches = q.isEmpty() || title.contains(q, ignoreCase = true) || trackNames.any { it.contains(q, ignoreCase = true) }
    return matches && when (filter) {
        TrackFilter.ALL -> true
        TrackFilter.SHOWN -> keys.any { it !in hidden }
        TrackFilter.HIDDEN -> keys.any { it in hidden }
    }
}

/** Modules page: tiles side by side for the content width – full-width rows below 480 dp (phone portrait). */
internal fun moduleColumns(widthDp: Float): Int = when {
    widthDp >= 840f -> 3
    widthDp >= 480f -> 2
    else -> 1
}

/** State line on a module tile: "Off", "On" or "On · <the module's status>". */
internal fun moduleStatus(on: Boolean, status: String?): String = when {
    !on -> "Off"
    status.isNullOrBlank() -> "On"
    else -> "On · ${status.trim()}"
}
