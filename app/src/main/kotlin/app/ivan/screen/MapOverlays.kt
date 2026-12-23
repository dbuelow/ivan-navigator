package app.ivan.screen

import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.ivan.core.nav.GpsSearch
import app.ivan.core.nav.GpsSearchView
import app.ivan.core.nav.NavState
import app.ivan.core.nav.SurfaceClass
import app.ivan.location.LocationHub
import app.ivan.location.NavService
import app.ivan.location.ReplayControl
import app.ivan.map.IvanMap
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanColors
import app.ivan.modules.Modules
import app.ivan.settings.Settings
import app.ivan.ui.CurveCard
import app.ivan.ui.ElevationCard
import app.ivan.ui.MapNumber
import app.ivan.ui.NavPanel
import app.ivan.ui.ModuleLine
import app.ivan.ui.StatusLine
import app.ivan.ui.mapCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Map buttons stay visible this long after a tap on the map or a button press. */
private const val CONTROLS_VISIBLE_MS = 10_000L

/** The menu bar (dock): hidden, a short tap on the map shows it for 10 s (every button press restarts the timer). */
@Stable
internal class DockState {
    internal var trigger by mutableLongStateOf(SystemClock.elapsedRealtime())
    var visible by mutableStateOf(true)
        internal set

    fun show() { trigger = SystemClock.elapsedRealtime() }
}

/**
 * The riding screen: the map with everything on it ([MapArea]) – or, with the split riding view while a track is
 * followed, the guide beside it ([RideGuide]: left in landscape, on top in portrait) and the map in the rest.
 * The map keeps its place in the layout in both cases (only its padding changes), so its view is never re-attached.
 */
@Composable
internal fun MapOverlays(
    map: IvanMap,
    nav: NavState?,
    gps: GpsStatus,
    settings: Settings,
    camera: MapCamera,
    tracks: TrackController,
    dock: DockState,
    moduleChips: List<StatusChip>,
    simulating: Boolean,
    onMenu: () -> Unit,
    onFollow: (key: String?, reversed: Boolean) -> Unit,
) {
    LaunchedEffect(dock.trigger) { dock.visible = true; delay(CONTROLS_VISIBLE_MS); dock.visible = false }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = splitLayout(maxWidth.value, maxHeight.value, settings.splitView, tracks.activeKey != null)
        val guideSize = split?.sizeDp?.dp ?: 0.dp
        val mapPadding = when (split?.side) {
            GuideSide.START -> PaddingValues(start = guideSize + GUIDE_LINE)
            GuideSide.TOP -> PaddingValues(top = guideSize + GUIDE_LINE)
            null -> PaddingValues(0.dp)
        }
        Box(Modifier.fillMaxSize().padding(mapPadding).consumeWindowInsets(mapPadding)) {
            MapArea(map, nav, gps, settings, camera, tracks, dock, moduleChips, simulating, guided = split != null, onMenu, onFollow)
        }
        if (split != null) {
            val start = split.side == GuideSide.START
            val line = MaterialTheme.colorScheme.outlineVariant
            // Its background also under the display cutout and the system bars at its edges
            Box(
                (if (start) Modifier.align(Alignment.TopStart).fillMaxHeight().width(guideSize + GUIDE_LINE)
                else Modifier.align(Alignment.TopStart).fillMaxWidth().height(guideSize + GUIDE_LINE))
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                RideGuide(
                    nav, gps, settings, tracks, moduleChips, { -camera.rotation.floatValue },
                    Modifier.fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(if (start) WindowInsetsSides.Start + WindowInsetsSides.Vertical else WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                        .padding(if (start) PaddingValues(end = GUIDE_LINE) else PaddingValues(bottom = GUIDE_LINE)),
                )
                Box(
                    if (start) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(GUIDE_LINE).background(line)
                    else Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(GUIDE_LINE).background(line),
                )
            }
        }
    }
}

/** The line between guide and map. */
private val GUIDE_LINE = 2.dp

/**
 * Everything on top of the map. Cards sit close to the screen edges, all with one width: speed, curve,
 * elevation on the left (top group / bottom group in one column, so they never overlap),
 * navigation data on the right, status line top left above the cards, compass needle and zoom level on the right, dock and banners at the bottom. The map's
 * scale bar is in the bottom right corner. [guided]: the guide beside the map shows speed, status line, curve,
 * elevation and the navigation data – the map keeps only the dock, banners and the replay bar.
 */
@Composable
private fun MapArea(
    map: IvanMap,
    nav: NavState?,
    gps: GpsStatus,
    settings: Settings,
    camera: MapCamera,
    tracks: TrackController,
    dock: DockState,
    moduleChips: List<StatusChip>,
    simulating: Boolean,
    guided: Boolean,
    onMenu: () -> Unit,
    onFollow: (key: String?, reversed: Boolean) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Small screens: slightly smaller buttons so all of them fit
        val compact = maxHeight < 520.dp || maxWidth < 440.dp
        val highEnough = maxHeight >= 520.dp
        val density = LocalDensity.current
        val layoutDir = LocalLayoutDirection.current
        val insets = WindowInsets.safeDrawing
        val landscape = maxWidth > maxHeight
        // The dock is a bar at the bottom center of the map in every view (beside the split guide: of the map part).
        // Height of the bar while it is visible (other bottom elements move up by this much)
        val barLift by animateDpAsState(if (dock.visible) dockBarHeight(compact) else 0.dp, label = "barLift")

        // Clipped: Mapsforge draws its frame buffer larger than the view – beside the guide that would show
        AndroidView(factory = { map.view }, modifier = Modifier.fillMaxSize().clipToBounds())

        val edge = 8.dp
        val cardWidth = if (maxWidth < 400.dp) 156.dp else 180.dp
        // Top left: clock, battery, altitude (status bar is hidden) – not in the center, where the track ahead lies.
        // The cards on the left start below it; those on the right only where there is no room beside them.
        val wide = statusBesideCards(maxWidth.value)
        // Module markers (e.g. a red "● REC") are always shown there – alone if the status line is off
        val statusShown = !guided && (settings.showStatusLine || moduleChips.isNotEmpty())
        // Values of modules (engine data) below it – also beside the guide, where the map has this corner free
        val moduleLine by Modules.mapLine.collectAsState(emptyList())
        val topLines = statusShown || moduleLine.isNotEmpty()
        // Its height as measured: it grows with the font size of the device
        var statusHeight by remember { mutableStateOf(28.dp) }
        if (topLines) Column(
            Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(start = edge, top = edge, end = edge)
                // Beside the navigation card – or, in the split view, beside the compass needle
                .widthIn(max = when { guided -> maxWidth - 56.dp - edge * 3; wide -> maxWidth - cardWidth - edge * 3; else -> maxWidth })
                .onSizeChanged { statusHeight = with(density) { it.height.toDp() } },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (statusShown) StatusLineHost(gps, nav, moduleChips, !settings.showStatusLine, Modifier)
            if (moduleLine.isNotEmpty()) ModuleLine(moduleLine)
        }
        val topLeft = if (topLines) edge + statusHeight + edge else edge
        val topRight = if (wide || guided) edge else topLeft
        // The dock only pushes the bottom cards up where it covers them (narrow screens)
        val dockWidth = minOf(560.dp, maxWidth - 32.dp)
        val sideInset = with(density) { maxOf(insets.getLeft(this, layoutDir), insets.getRight(this, layoutDir)).toDp() }
        // Only where there is height to spare (not a phone in landscape): otherwise the dock briefly covers a corner
        val dockCoversSides = (!landscape || maxHeight >= 480.dp) && (maxWidth - dockWidth) / 2 < sideInset + cardWidth + edge
        // Banners above the dock (wrong direction, next stage) span the width on narrow screens: the
        // bottom cards move up above them
        var bannerHeight by remember { mutableStateOf(0.dp) }
        val sideLift = if (dockCoversSides) barLift + (if (bannerHeight > 0.dp) bannerHeight + 16.dp else 0.dp) else 0.dp

        Column(
            modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().fillMaxHeight().width(cardWidth + edge)
                .padding(start = edge, top = topLeft, bottom = edge + sideLift),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top: speed (optional) – GPS problems are always shown; below it the next curve
            if (!guided && (settings.showSpeed || !gps.gpsOk || gps.justFound)) SpeedCard(nav, gps)
            if (!guided && gps.gpsOk) nav?.nextCurve?.takeIf { it.distanceM <= 1500 }?.let { CurveCard(it, Modifier.fillMaxWidth()) }

            Spacer(Modifier.weight(1f))

            // Bottom: elevation profile, wherever the map is high enough (not on a phone in landscape)
            val prof = tracks.trackData?.elevation
            val match = nav?.match
            if (!guided && settings.elevationCard && prof != null && match != null && highEnough) {
                ElevationCard(prof, match.alongM, tracks.activeReversed, Modifier.fillMaxWidth())
            }
        }

        val low = landscape && maxHeight < 480.dp
        // Right edge, from the top: navigation data, compass needle, zoom level – the middle of the map stays free
        Column(
            Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(end = edge, top = topRight),
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            nav?.let { s ->
                if (!guided && tracks.activeKey != null && s.match != null) NavPanel(s, { -camera.rotation.floatValue }, Modifier, minWidth = cardWidth)
            }
            val needle = @Composable { if (settings.showCompass && camera.compassTurns) CompassNeedle { camera.rotation.floatValue } }
            val zoom = @Composable { if (settings.showZoomLevel) camera.keyZoom?.let { ZoomBadge(it, Modifier) { camera.keyZoom = null } } }
            // Low maps: side by side, so the zoom level stays clear of the scale bar in the corner below
            if (low) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { zoom(); needle() }
            else { needle(); zoom() }
        }

        Dock(dock, camera, map, settings, compact, CONTROLS_VISIBLE_MS, onMenu, Modifier.align(Alignment.BottomCenter))

        // Banners and the replay bar: above the bottom bar – kept centered on the screen, so they stay
        // clear of the scale bar in the bottom right corner
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + barLift)
                .onSizeChanged { bannerHeight = with(density) { it.height.toDp() } },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val activeKey = tracks.activeKey
            if (nav?.wrongDirection == true && activeKey != null) {
                Banner("Wrong direction", "Reverse track") { onFollow(activeKey, !tracks.activeReversed) }
            }
            TrackNotice(tracks)
            if (simulating) {
                val context = LocalContext.current
                val replaying by LocationHub.replayingRide.collectAsState()
                val control by LocationHub.replayControl.collectAsState()
                val c = control
                // With the guide the map half is short: one row also in portrait, so the own arrow stays free
                if (replaying && c != null) ReplayBar(c, oneRow = landscape || guided) { NavService.stopSimulation(context) }
                else Button(onClick = { NavService.stopSimulation(context) }) { Text(if (replaying) "Stop replay" else "Stop simulation") }
            }
        }
    }
}

/** Status line in its own scope: the clock ticks every second without recomposing the other overlays. */
@Composable
private fun StatusLineHost(gps: GpsStatus, nav: NavState?, chips: List<StatusChip>, chipsOnly: Boolean, modifier: Modifier) {
    StatusLine(
        gps.nowMs, gps.battery.first, gps.battery.second, if (gps.gpsOk) nav?.altitudeM else null,
        modifier, chips = chips, chipsOnly = chipsOnly, oneLine = true,
    )
}

/** Where north is while the device compass turns the map; [rotation] of the map is read in the draw phase only. */
@Composable
internal fun CompassNeedle(rotation: () -> Float) {
    Box(
        Modifier.size(56.dp).mapCard(radius = 28.dp).semantics { contentDescription = "Compass turns the map" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(40.dp).graphicsLayer { rotationZ = rotation() }) {
            val c = size.width / 2
            val half = size.width * 0.2f
            for ((tip, color) in listOf(0f to NORTH_RED, size.height to Color.White)) {
                drawPath(Path().apply { moveTo(c, tip); lineTo(c + half, size.height / 2); lineTo(c - half, size.height / 2); close() }, color)
            }
        }
    }
}

private val NORTH_RED = Color(0xFFFF5252)

/** The zoom level for [ZOOM_BADGE_MS] after the last key press. */
@Composable
internal fun ZoomBadge(zoom: KeyZoom, modifier: Modifier, onDone: () -> Unit) {
    LaunchedEffect(zoom) { delay(ZOOM_BADGE_MS); onDone() }
    Column(modifier.mapCard().padding(horizontal = 22.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${zoom.level}", color = Color.White, fontSize = 40.sp, style = MapNumber)
        Text("Zoom", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

internal const val ZOOM_BADGE_MS = 1_500L

/** True if [text] fits on one line of [widthPx] in [style]. */
@Composable
internal fun fitsOneLine(text: String, style: TextStyle, widthPx: Int): Boolean {
    val measurer = rememberTextMeasurer()
    return remember(text, style, widthPx) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width <= widthPx }
}

/** "searching …", "searching · 2 of 4 ready", "searching · 11 found", "searching · weak signal", "lost · 3 found". */
internal fun gpsSearchLine(lost: Boolean, v: GpsSearchView): String {
    val detail = when {
        v.found == 0 -> null
        v.weak -> "weak signal"
        !lost && v.ready != null -> "${v.ready} of ${GpsSearch.NEEDED} ready"
        else -> "${v.found} found"
    }
    val head = if (lost) "lost" else "searching"
    return if (detail == null) (if (lost) "lost" else "searching …") else "$head · $detail"
}

/**
 * Speed (option) – or the GPS problem, always: no permission / location off (tap opens the settings), searching, lost;
 * after a search "position found" for a few seconds.
 */
@Composable
internal fun SpeedCard(nav: NavState?, gps: GpsStatus) {
    val context = LocalContext.current
    val fixAction = gpsFixAction(gps)
    Column(
        Modifier.fillMaxWidth().mapCard(if (gps.gpsOk) IvanColors.MapCard else IvanColors.Attention)
            .then(if (fixAction != null) Modifier.clickable { runCatching { fixAction(context) } } else Modifier)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        if (gps.justFound) {
            // The search ends with good news, not with the card just vanishing
            Text("GPS", color = IvanColors.Good, fontSize = 32.sp, style = MapNumber)
            Text("position found", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        } else if (gps.gpsOk && nav != null) {
            Text("${(nav.speedMps * 3.6).roundToInt()}", color = Color.White, fontSize = 40.sp, style = MapNumber)
            val surface = nav.surface?.takeIf { it != SurfaceClass.UNKNOWN }?.name?.lowercase()
            Text(
                listOfNotNull("km/h", if (nav.fix.simulated) "SIM" else null, surface).joinToString(" · "),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp),
            )
        } else {
            Text("GPS", color = IvanColors.Night, fontSize = 32.sp, style = MapNumber)
            if (fixAction != null || !gps.hasReceiver) {
                Text(gpsProblem(gps), color = IvanColors.Night, fontSize = 14.sp)
            } else {
                Text(if (gps.lost) "lost" else "searching …", color = IvanColors.Night, fontSize = 14.sp)
                SearchProgress(gps.search, lost = gps.lost)
            }
        }
    }
}

/**
 * Below "searching …"/"lost", once satellites are found: "x of 4 ready" where the device reports orbit data,
 * else signal bars and how many satellites are found; the weak-signal hint only when it is weak.
 */
@Composable
private fun SearchProgress(v: GpsSearchView, lost: Boolean) {
    if (v.found == 0) return
    val on = IvanColors.Night
    val off = IvanColors.Night.copy(alpha = 0.22f)
    Column(Modifier.padding(top = 4.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val ready = v.ready
        if (!lost && ready != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(GpsSearch.NEEDED) { i ->
                    Box(Modifier.weight(1f).height(7.dp).background(if (i < ready) on else off, RoundedCornerShape(4.dp)))
                }
            }
            Text("$ready of ${GpsSearch.NEEDED} ready", color = on, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.semantics { contentDescription = "Signal ${v.bars} of 4" },
                ) {
                    repeat(4) { i -> Box(Modifier.width(5.dp).height((6 + i * 4).dp).background(if (i < v.bars) on else off, RoundedCornerShape(1.dp))) }
                }
                // One line: the short form on narrow cards
                BoxWithConstraints(Modifier.weight(1f)) {
                    val style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    val full = satellitesFound(v.found, short = false)
                    val fits = fitsOneLine(full, style, constraints.maxWidth)
                    Text(if (fits) full else satellitesFound(v.found, short = true), color = on, style = style, maxLines = 1, softWrap = false)
                }
            }
        }
        if (v.weak) Text("weak signal – clear view of the sky?", color = on, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** "Now on: …" after Ivan picked another shown track by itself – for [NOTICE_MS], then gone. */
@Composable
internal fun TrackNotice(tracks: TrackController) {
    val notice = tracks.notice ?: return
    LaunchedEffect(notice) { delay(NOTICE_MS); tracks.notice = null }
    Notice(notice)
}

/** How long "Now on: …" shows. */
internal const val NOTICE_MS = 6_000L

@Composable
private fun Notice(text: String) {
    Text(
        text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.background(Color(0xF02E7D32), RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun Banner(text: String, action: String, color: Color = Color(0xF0D50000), onClick: () -> Unit) {
    Row(
        Modifier.background(color, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
        Button(onClick = onClick) { Text(action, maxLines = 1, softWrap = false) }
    }
}

/**
 * A ride replay: time of the ride, slider to jump to another point, speed, stop. [oneRow] (landscape): all in one
 * low row – in track-up the own arrow sits low on the screen and a two-row bar would cover it.
 */
@Composable
internal fun ReplayBar(control: ReplayControl, oneRow: Boolean, onStop: () -> Unit) {
    val position by control.positionMs.collectAsState()
    val duration = control.durationMs.coerceAtLeast(1L)
    // While the thumb is dragged it shows the dragged point; the jump happens when it is let go
    var dragged by remember(control) { mutableStateOf<Float?>(null) }
    var speed by remember(control) { mutableDoubleStateOf(control.speed) }
    val shownMs = dragged?.let { (it * duration).toLong() } ?: position
    val clock = @Composable { m: Modifier ->
        Text(
            REPLAY_CLOCK.format(Instant.ofEpochMilli(control.clockAt(shownMs))),
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, softWrap = false, modifier = m,
        )
    }
    val buttons = @Composable {
        OutlinedButton(
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
            onClick = {
                speed = REPLAY_SPEEDS.firstOrNull { it > speed } ?: REPLAY_SPEEDS.first()
                control.speed = speed
            },
        ) { Text("${speed.toInt()}×", maxLines = 1, softWrap = false) }
        Button(onClick = onStop) { Text("Stop replay", maxLines = 1, softWrap = false) }
    }
    val slider = @Composable { m: Modifier ->
        Slider(
            value = dragged ?: (position.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { dragged = it },
            onValueChangeFinished = { dragged?.let { control.seek((it * duration).toLong()) }; dragged = null },
            modifier = m,
        )
    }
    Surface(
        // Portrait: kept above the map's scale bar in the bottom right corner (in landscape the bar is kept centered, clear of it)
        Modifier.padding(bottom = if (oneRow) 0.dp else SCALE_BAR_CLEARANCE).widthIn(max = if (oneRow) 640.dp else 520.dp).fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = IvanColors.Night.copy(alpha = 0.94f),
    ) {
        if (oneRow) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                clock(Modifier)
                slider(Modifier.weight(1f))
                buttons()
            }
        } else {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    clock(Modifier.weight(1f))
                    buttons()
                }
                slider(Modifier.padding(end = 8.dp))
            }
        }
    }
}

private val REPLAY_SPEEDS = listOf(1.0, 5.0, 20.0)
private val SCALE_BAR_CLEARANCE = 28.dp
private val REPLAY_CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
