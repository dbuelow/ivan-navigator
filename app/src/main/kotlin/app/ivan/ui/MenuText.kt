package app.ivan.ui

import app.ivan.core.nav.ObstacleKind
import app.ivan.settings.NightMode
import kotlin.math.roundToInt

/** The menu's small decisions and texts, kept out of the Compose code (unit-tested). */

/** Back on a sub-page goes up one level: the download page belongs to "Maps", a module page to "Modules". */
internal fun menuParent(page: MenuPage): MenuPage = when (page) {
    MenuPage.DOWNLOAD -> MenuPage.MAPS
    MenuPage.MODULE -> MenuPage.MODULES
    else -> MenuPage.ROOT
}

/** The pages a sideways swipe goes through, left to right. */
private val SWIPE_ORDER = listOf(MenuPage.ROOT, MenuPage.TRACKS, MenuPage.MAPS, MenuPage.DISPLAY, MenuPage.MODULES)

/** Where a swipe leads: the page beside it; from a sub-page only back ([forward] = finger to the left). Null = nowhere. */
internal fun swipeTarget(page: MenuPage, forward: Boolean): MenuPage? {
    val i = SWIPE_ORDER.indexOf(page)
    return if (i < 0) menuParent(page).takeIf { !forward } else SWIPE_ORDER.getOrNull(if (forward) i + 1 else i - 1)
}

/** Day/night shortcut: day → night → auto (sunset/sunrise) → day. */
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

/** "Display" section: map size, day / night, split view. */
internal fun displaySubtitle(mapScale: Float, night: NightMode, split: Boolean): String =
    "${percent(mapScale)} · " + (if (night == NightMode.AUTO) "day/night auto" else nightLabel(night).lowercase()) +
        if (split) " · split view" else ""

/** "Ride" section (beside the section list): where the rider is on the track ridden on. */
internal fun rideSubtitle(onTrack: Boolean, progress: TrackProgress?): String = when {
    !onTrack -> "Not on a track"
    progress == null -> "Waiting for GPS"
    progress.offTrackM != null -> "Off track · ${distanceText(progress.offTrackM)} back"
    else -> "On track · ${(progress.doneM / (progress.doneM + progress.remainingM).coerceAtLeast(1.0) * 100).roundToInt()} %"
}

/** The section a page belongs to (highlighted in the section list); null = none (About). */
internal fun menuSection(page: MenuPage): MenuPage? = when (page) {
    MenuPage.DOWNLOAD -> MenuPage.MAPS
    MenuPage.MODULE -> MenuPage.MODULES
    MenuPage.ABOUT -> null
    else -> page
}

/** "Modules" section: how many are on. */
internal fun modulesSubtitle(on: Int, all: Int): String = if (on == 0) "Extra features – all off" else "$on of $all on"

/** Line under "Developer" in Menu → Modules. */
internal fun developerSubtitle(on: Int): String = "For field tests – not needed for riding" + if (on > 0) " · $on on" else ""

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
