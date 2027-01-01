package app.ivan.screen

import android.os.SystemClock
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.ivan.core.nav.NavState
import app.ivan.location.LocationHub
import app.ivan.location.NavService
import app.ivan.location.ReplayControl
import app.ivan.map.IvanMap
import app.ivan.module.StatusChip
import app.ivan.modules.Modules
import app.ivan.settings.PanelSide
import app.ivan.settings.Settings
import app.ivan.ui.MapNumber
import app.ivan.ui.mapCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
 * The riding screen: the map, one panel at its edge ([RidePanel]) and the controls on the map. The panel sits at the
 * side chosen in the menu. Compact at the left or right it lies on the map; extended, or as a band at the top or bottom,
 * the map moves beside it, so the own position stays in the middle of what is left.
 * The map keeps its place in the layout in all cases (only its padding changes), so its view is never re-attached.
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
        val density = LocalDensity.current
        val layoutDir = LocalLayoutDirection.current
        val windowHeight = maxHeight
        val landscape = maxWidth > maxHeight
        val side = settings.panelSide(landscape)
        val form = PanelForm(side.isColumn, settings.panelExtended)
        val moduleValues by Modules.mapLine.collectAsState(emptyList())
        val items = panelItems(nav, gps, settings, tracks, moduleChips, moduleValues, { -camera.rotation.floatValue }, form)

        // Its background also lies under the display cutout and the system bars at its edges
        val insets = WindowInsets.safeDrawing
        val sideInset = with(density) { (if (side == PanelSide.LEFT) insets.getLeft(this, layoutDir) else insets.getRight(this, layoutDir)).toDp() }
        val columnWidth = panelWidth(maxWidth.value, form.extended, density.fontScale).dp + sideInset
        var bandHeight by remember { mutableStateOf(0.dp) }
        val beside = when {
            items.isEmpty() -> PaddingValues(0.dp)
            form.column -> if (!form.extended) PaddingValues(0.dp) else if (side == PanelSide.LEFT) PaddingValues.Absolute(left = columnWidth) else PaddingValues.Absolute(right = columnWidth)
            side == PanelSide.TOP -> PaddingValues(top = bandHeight)
            else -> PaddingValues(bottom = bandHeight)
        }
        // Scale bar, compass needle and zoom level are on the side away from the panel
        val scaleLeft = side == PanelSide.RIGHT && items.isNotEmpty()
        LaunchedEffect(map, scaleLeft) { map.setScaleBarLeft(scaleLeft) }

        // Clipped: Mapsforge draws its frame buffer larger than the view – beside the panel that would show
        AndroidView(factory = { map.view }, modifier = Modifier.fillMaxSize().padding(beside).clipToBounds())

        if (items.isNotEmpty()) {
            val line = MaterialTheme.colorScheme.outlineVariant
            val corner = 20.dp
            val shape = if (!form.column || form.extended) RectangleShape
            else if (side == PanelSide.LEFT) AbsoluteRoundedCornerShape(bottomRight = corner) else AbsoluteRoundedCornerShape(bottomLeft = corner)
            val sides = when (side) {
                PanelSide.LEFT -> WindowInsetsSides.Left + WindowInsetsSides.Top
                PanelSide.RIGHT -> WindowInsetsSides.Right + WindowInsetsSides.Top
                PanelSide.TOP -> WindowInsetsSides.Horizontal + WindowInsetsSides.Top
                PanelSide.BOTTOM -> WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
            }
            val bottomInset = with(density) { insets.getBottom(this).toDp() }
            Box(
                Modifier.align(if (side == PanelSide.RIGHT) AbsoluteAlignment.TopRight else if (side == PanelSide.BOTTOM) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.TopLeft)
                    .then(if (form.column) Modifier.heightIn(max = windowHeight) else Modifier.fillMaxWidth())
                    .clip(shape).background(MaterialTheme.colorScheme.surface).border(1.dp, line, shape)
                    .clickable(onClickLabel = if (form.extended) "Make the panel compact" else "Extend the panel") { settings.panelExtended = !form.extended }
                    .animateContentSize()
                    // Inside the animation: the map moves once, not with every frame
                    .onSizeChanged { if (!form.column) bandHeight = with(density) { it.height.toDp() } }
                    .then(if (form.column) Modifier.width(columnWidth).padding(bottom = bottomInset) else Modifier)
                    .windowInsetsPadding(insets.only(sides)),
            ) { RidePanel(items, form, fill = form.extended, maxBandRows = bandRows(windowHeight.value, landscape, form.extended)) }
        }

        // Where the map beside the panel is too narrow for the dock, dock and banners use the whole width
        val wideEnough = !form.column || maxWidth - columnWidth >= 360.dp
        val controls = if (wideEnough) beside else PaddingValues(0.dp)
        val onPanel = form.column && !form.extended && items.isNotEmpty() && landscape
        Box(Modifier.fillMaxSize().padding(controls).consumeWindowInsets(controls)) {
            MapControls(
                map, nav, settings, camera, tracks, dock, simulating, landscape, atLeft = scaleLeft,
                bannerSide = if (onPanel) columnWidth + 8.dp else 16.dp, onMenu, onFollow,
            )
        }
    }
}

/**
 * On the map: the dock (a bar at the bottom center in every view), banners and the replay bar above it, and at the edge
 * compass needle and zoom level. [bannerSide]: kept free at the left and right of the banners, so they stay centered
 * beside the panel.
 */
@Composable
private fun MapControls(
    map: IvanMap, nav: NavState?, settings: Settings, camera: MapCamera, tracks: TrackController, dock: DockState, simulating: Boolean,
    landscape: Boolean, atLeft: Boolean, bannerSide: Dp, onMenu: () -> Unit, onFollow: (key: String?, reversed: Boolean) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Small screens: slightly smaller buttons so all of them fit
        val compact = maxHeight < 520.dp || maxWidth < 440.dp
        // Low maps: compass needle and zoom level side by side, so the zoom level stays clear of the scale bar below
        val sideBySide = landscape && maxHeight < 480.dp
        // Height of the dock while it is visible (banners move up by this much)
        val barLift by animateDpAsState(if (dock.visible) dockBarHeight(compact) else 0.dp, label = "barLift")

        Box(Modifier.align(if (atLeft) AbsoluteAlignment.TopLeft else AbsoluteAlignment.TopRight).safeDrawingPadding().padding(8.dp)) {
            val needle = @Composable { if (settings.showCompass && camera.compassTurns) CompassNeedle { camera.rotation.floatValue } }
            val zoom = @Composable { if (settings.showZoomLevel) camera.keyZoom?.let { ZoomBadge(it, Modifier) { camera.keyZoom = null } } }
            if (sideBySide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (atLeft) needle(); zoom(); if (!atLeft) needle() }
            else Column(horizontalAlignment = if (atLeft) AbsoluteAlignment.Left else AbsoluteAlignment.Right, verticalArrangement = Arrangement.spacedBy(8.dp)) { needle(); zoom() }
        }

        Dock(dock, camera, map, settings, compact, CONTROLS_VISIBLE_MS, onMenu, Modifier.align(Alignment.BottomCenter))

        // Banners and the replay bar: above the dock – kept centered, so they stay clear of the scale bar in the corner
        val low = maxHeight < 600.dp
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                .padding(start = bannerSide, top = 16.dp, end = bannerSide, bottom = 16.dp + barLift),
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
                // Low maps: one row also in portrait, so the own arrow stays free
                if (replaying && c != null) ReplayBar(c, oneRow = landscape || low) { NavService.stopSimulation(context) }
                else Button(onClick = { NavService.stopSimulation(context) }) { Text(if (replaying) "Stop replay" else "Stop simulation") }
            }
        }
    }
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
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
