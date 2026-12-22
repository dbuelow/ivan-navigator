package app.ivan.ui

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ivan.core.gpx.BoundingBox
import app.ivan.core.gpx.Track
import app.ivan.gpx.GpxRepository
import app.ivan.map.MapStorage
import app.ivan.module.ui.IconSquare
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.Tile
import app.ivan.module.ui.contrast
import app.ivan.settings.Settings

/**
 * Pages of the ☰ menu: the start page ([ROOT], "Ride"), the sections, and the pages below them ([DOWNLOAD] below
 * Maps, [MODULE] – a module's own list page – below Modules). An enum is saveable, so a map reload (activity
 * recreate) keeps the page open.
 */
enum class MenuPage { ROOT, TRACKS, MAPS, DOWNLOAD, DISPLAY, MODULES, MODULE, ABOUT }

/**
 * How far along the track ridden on the rider is, and the next fuel station ahead (from the navigation).
 * [offTrackM]: off the track by this much (the way back), null while on it.
 */
class TrackProgress(
    val doneM: Double, val remainingM: Double, val nextFuelM: Double? = null, val nextFuelName: String? = null,
    val offTrackM: Double? = null,
)

/** What the track page can do. */
class TrackActions(
    val onImport: () -> Unit,
    /** Show/hide tracks on the map (one track or all tracks of a file). */
    val onToggle: (keys: List<String>, visible: Boolean) -> Unit,
    val onZoomTo: (BoundingBox) -> Unit,
    val onDelete: (GpxRepository.Entry) -> Unit,
    /** Ride the active track the other way. */
    val onReverse: () -> Unit,
    /** Debug builds only: replay a track as a simulated ride. */
    val onSimulate: ((Track) -> Unit)?,
    /** Names of the tracks on the map that go on at the end of this one (Info); called in the background. */
    val continuing: (key: String) -> List<String> = { emptyList() },
)

/**
 * The ☰ menu: a start page ("Ride": the track ridden on, its figures, four shortcuts, the modules' cards) and four
 * sections – Tracks, Maps & terrain, Display, Modules; "About" behind ⓘ. "Ivan Night" look: large numbers, large
 * touch targets (gloves: rows 72–76 dp, the whole row is the target).
 * It fills the whole screen. From 840 dp wide (the bike tablet in landscape) it is list-detail: the sections on the
 * left, the open one on the right – no back navigation between sections. Narrower, the sections are rows on the start
 * page and open full screen with ←. ✕ or Back on the start page closes it; Back elsewhere goes up one page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuSheet(
    page: MenuPage,
    onPage: (MenuPage) -> Unit,
    onDismiss: () -> Unit,
    entries: List<GpxRepository.Entry>,
    hidden: Set<String>,
    activeKey: String?,
    activeReversed: Boolean,
    /** Names of the shown tracks that continue at the end of the active one; null while unknown. */
    continuing: List<String>?,
    tracks: TrackActions,
    summary: TrackSummary?,
    progress: TrackProgress?,
    maps: List<MapStorage.MapEntry>,
    onAddMaps: () -> Unit,
    onRemoveMap: (MapStorage.MapEntry) -> Unit,
    settings: Settings,
    onReload: () -> Unit,
    onPickDem: () -> Unit,
    downloads: DownloadUi,
    modules: ModulesUi,
) {
    val context = LocalContext.current
    val hasCompass = remember { context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null }

    val window = LocalWindowInfo.current.containerSize
    val widthDp = with(LocalDensity.current) { window.width.toDp() }
    val twoPane = widthDp >= TWO_PANE_FROM
    // A phone in landscape: the start page in two columns
    val wide = window.width > window.height && widthDp >= 600.dp

    val pages: @Composable () -> Unit = {
        // Beside the section list, a section has no back button
        val back: (() -> Unit)? = if (twoPane) null else ({ onPage(MenuPage.ROOT) })
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val dir = if (targetState != MenuPage.ROOT) 1 else -1
                (slideInHorizontally(tween(240)) { dir * it / 4 } + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(tween(200)) { -dir * it / 4 } + fadeOut(tween(160)))
            },
            label = "menuPage",
        ) { p ->
            Column(Modifier.fillMaxWidth()) {
                when (p) {
                    MenuPage.ROOT -> RootPage(
                        entries, activeKey, activeReversed, continuing, tracks, summary, progress, maps, settings, hasCompass, modules, onPage,
                        layout = when { twoPane -> RootLayout.PANE; wide -> RootLayout.TWO_COLUMNS; else -> RootLayout.COLUMN },
                        onClose = onDismiss,
                    )
                    MenuPage.TRACKS -> TracksPage(entries, hidden, activeKey, tracks, back)
                    MenuPage.MAPS -> MapsPage(maps, onAddMaps, onRemoveMap, settings, onReload, onPickDem, downloads, { onPage(MenuPage.DOWNLOAD) }, back)
                    MenuPage.DOWNLOAD -> DownloadPage(downloads) { onPage(MenuPage.MAPS) }
                    MenuPage.DISPLAY -> DisplayPage(settings, hasCompass, onReload, back)
                    MenuPage.MODULES -> ModulesPage(modules, back) { modules.onOpen(it); onPage(MenuPage.MODULE) }
                    MenuPage.MODULE -> ModulePage(modules) { onPage(MenuPage.MODULES) }
                    MenuPage.ABOUT -> AboutPage(back)
                }
            }
        }
    }

    // Colors: the "Ivan Night" theme around it (NavigationScreen: accent color, high contrast)
    BackHandler { if (page == MenuPage.ROOT) onDismiss() else onPage(menuParent(page)) }
    FullScreenMenu {
        if (twoPane) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SectionList(
                    entries, activeKey, progress, maps, settings, modules, selected = menuSection(page), onPage, onClose = onDismiss,
                    modifier = Modifier.width(SECTION_LIST_WIDTH),
                )
                Column(Modifier.weight(1f)) { pages() }
            }
        } else pages()
    }
}

/** From this window width the menu shows the section list beside the open section (Material 3: two panes ≥ 840 dp). */
internal val TWO_PANE_FROM = 840.dp
private val SECTION_LIST_WIDTH = 280.dp

/** The menu over the whole screen (no map beside or behind it), content width capped on large tablets. */
@Composable
private fun FullScreenMenu(content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
    AnimatedVisibility(shown, enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { it / 12 }) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 1100.dp).fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp)) { content() }
            }
        }
    }
}

/** Name of a track as shown: a file with one track goes by the file's title, otherwise by the track's own name. */
internal fun displayName(entry: GpxRepository.Entry, index: Int) =
    if (entry.gpx.tracks.size == 1) entry.title else entry.gpx.tracks[index].name

/** A menu entry as a row (e.g. "Download maps"). */
@Composable
internal fun MenuItem(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Tile(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconSquare(icon)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(IvanIcons.Open, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- maps & terrain

// ---------------------------------------------------------------- display

// ---------------------------------------------------------------- about

// ---------------------------------------------------------------- modules

// ---------------------------------------------------------------- building blocks
