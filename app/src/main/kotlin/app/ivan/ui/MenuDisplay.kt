package app.ivan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import app.ivan.core.gpx.Track
import app.ivan.module.ui.Card
import app.ivan.module.ui.Divider
import app.ivan.module.ui.IvanAccent
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.PageHeader
import app.ivan.module.ui.SectionTitle
import app.ivan.module.ui.Segments
import app.ivan.module.ui.SettingRow
import app.ivan.module.ui.contrast
import app.ivan.settings.NightMode
import app.ivan.settings.PanelSide
import app.ivan.settings.Settings

/**
 * How the map and the riding screen look, what the rider changes on tour first: "View & light", "While riding",
 * "In the panel" (its blocks in their order, with those of switched-on modules), "On the map", then "Set up once" (sizes, POI, accent). Two columns when wide.
 */
@Composable
internal fun DisplayPage(s: Settings, hasCompass: Boolean, modules: ModulesUi, onReload: () -> Unit, onBack: (() -> Unit)?) {
    PageHeader("Display", onBack)
    val view = @Composable {
        SectionTitle("View & light")
        Card {
            Segments(
                "Panel", listOf(false, true), s.panelExtended, { if (it) "Extended" else "Compact" },
                note = if (s.panelExtended) "More detail, the map beside it – a tap on the panel makes it compact" else "A tap on the panel extends it",
            ) { s.panelExtended = it }
            val landscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
            Segments(
                "Panel position", PanelSide.entries, s.panelSide(landscape), { it.label },
                note = if (landscape) "For landscape – portrait keeps its own" else "For portrait – landscape keeps its own",
            ) { s.setPanelSide(landscape, it) }
        }
        Card {
            Segments("Day / night", NightMode.entries, s.nightMode, ::nightLabel, note = "Auto switches at sunset and sunrise") { s.nightMode = it }
            Divider()
            SettingRow("High contrast", "Stronger colors for bright sunlight", s.highContrast, IvanIcons.Contrast) { s.highContrast = it }
        }
    }
    val riding = @Composable {
        SectionTitle("While riding")
        Card {
            SettingRow("Auto-zoom", "Close when slow, wider when fast", s.autoZoom, IvanIcons.AutoZoom) { s.autoZoom = it }
            Divider()
            SettingRow(
                "Compass when standing", if (hasCompass) "Track-up also while stopped" else "This device has no compass",
                s.compassWhenStanding && hasCompass, IvanIcons.Compass, enabled = hasCompass,
            ) { s.compassWhenStanding = it }
            Divider()
            SettingRow(
                "Show compass", if (s.compassWhenStanding || !hasCompass) "Needle on the map while the compass turns it" else "Needs “Compass when standing”",
                s.showCompass && s.compassWhenStanding && hasCompass, IvanIcons.NorthUp, enabled = hasCompass && s.compassWhenStanding,
            ) { s.showCompass = it }
        }
    }
    val onMap = @Composable {
        SectionTitle("In the panel")
        Card {
            SettingRow("Clock and battery", "With the altitude where there is room", s.showStatusLine, IvanIcons.Clock) { s.showStatusLine = it }
            Divider()
            SettingRow("Speed", "GPS problems show in any case", s.showSpeed, IvanIcons.Speed) { s.showSpeed = it }
        }
        for (m in modules.enabled) m.displayTitle?.let { title ->
            SectionTitle(title)
            Card { m.DisplaySettings(modules.host) }
        }
        SectionTitle("In the panel on a track")
        Card {
            SettingRow("Next curve", "The way back shows in any case", s.showCurve, IvanIcons.Route) { s.showCurve = it }
            Divider()
            SettingRow("Distance left", "With the share done", s.showDistance, IvanIcons.TrackUp) { s.showDistance = it }
            Divider()
            SettingRow("Points ahead", "Gates, fords, fuel, waypoints, climb", s.showPoints, IvanIcons.Gate) { s.showPoints = it }
            Divider()
            SettingRow("Elevation", "Profile of the next 10 km", s.elevationCard, IvanIcons.Chart) { s.elevationCard = it }
        }
        SectionTitle("On the map")
        Card {
            SettingRow("Zoom level", "For a moment when zooming with the keys", s.showZoomLevel, IvanIcons.Search) { s.showZoomLevel = it }
            Divider()
            SettingRow("Track by surface", "Paved · gravel · unpaved · trail", s.colorBySurface, IvanIcons.Layers) { s.colorBySurface = it }
        }
    }
    val setup = @Composable {
        SectionTitle("Set up once")
        Card {
            Segments("Map size", listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f), s.mapScale, ::percent, note = "Roads, symbols, names and tracks – larger shows less area") { s.mapScale = it; onReload() }
            Segments("Text size", listOf(0.85f, 1.0f, 1.2f, 1.4f), s.labelScale, ::percent, note = "Only the names on the map, on top of the map size") { s.labelScale = it; onReload() }
        }
        Card {
            SettingRow("Hide POI symbols", "Fuel, parking, food … – roads, barriers and names stay", s.hidePois, IvanIcons.Hidden) {
                s.hidePois = it; onReload()
            }
        }
        Card {
            Segments("Accent color", IvanAccent.available, s.accent, { it.label }, note = "Menu, buttons and the panel") { s.accent = it }
        }
    }
    val gap = Arrangement.spacedBy(10.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 760.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) { view(); riding() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) { onMap(); setup() }
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = gap) { view(); riding(); onMap(); setup() }
        }
    }
}

/** Day map, night map, or switched by the sun. */
internal fun nightLabel(m: NightMode) = when (m) {
    NightMode.OFF -> "Day"
    NightMode.ON -> "Night"
    NightMode.AUTO -> "Auto"
}
