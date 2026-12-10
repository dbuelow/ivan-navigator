package app.ivan.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.ivan.core.nav.NavState
import app.ivan.core.nav.SurfaceClass
import app.ivan.location.LocationHub
import app.ivan.location.NavService
import app.ivan.location.ReplayControl
import app.ivan.map.IvanMap
import app.ivan.map.OverviewMap
import app.ivan.module.StatusChip
import app.ivan.settings.Settings
import app.ivan.ui.CurveCard
import app.ivan.ui.ElevationCard
import app.ivan.ui.IvanColors
import app.ivan.ui.IvanIcons
import app.ivan.ui.MapNumber
import app.ivan.ui.NavPanel
import app.ivan.ui.mapCard
import app.ivan.ui.StatusLine
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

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
 * Everything on top of the map. Cards sit close to the screen edges, all with one width: speed, curve,
 * elevation and overview on the left (top group / bottom group in one column, so they never overlap),
 * navigation data on the right, status line top center, dock and banners at the bottom. The map's
 * scale bar is in the bottom right corner.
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
    overview: OverviewMap?,
    moduleChips: List<StatusChip>,
    simulating: Boolean,
    onMenu: () -> Unit,
    onFollow: (key: String?, reversed: Boolean) -> Unit,
) {
    LaunchedEffect(dock.trigger) { dock.visible = true; delay(CONTROLS_VISIBLE_MS); dock.visible = false }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Landscape/small screens: slightly smaller buttons so all five fit
        val compact = maxHeight < 520.dp || maxWidth < 440.dp
        val buttonSize = if (compact) 60.dp else 72.dp
        // Height of the menu bar while it is visible (other bottom elements move up by this much)
        val barLift by animateDpAsState(if (dock.visible) buttonSize + 44.dp else 0.dp, label = "barLift")

        AndroidView(factory = { map.view }, modifier = Modifier.fillMaxSize())

        val edge = 8.dp
        val cardWidth = if (maxWidth < 400.dp) 156.dp else 180.dp
        // Top center: clock, battery, altitude (status bar is hidden). On narrow screens the corner
        // cards start below it, on wide screens there is room for it between them.
        val wide = maxWidth >= 720.dp
        // Module markers (e.g. a red "● REC") are always shown there – alone if the status line is off
        val statusShown = settings.showStatusLine || moduleChips.isNotEmpty()
        if (statusShown) StatusLineHost(
            gps, nav, moduleChips, !settings.showStatusLine,
            Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 4.dp),
        )
        val topOffset = if (statusShown && !wide) 40.dp else edge
        // The dock only pushes the bottom cards up where it covers them (narrow screens)
        val dockWidth = minOf(560.dp, maxWidth - 32.dp)
        val density = LocalDensity.current
        val layoutDir = LocalLayoutDirection.current
        val sideInset = with(density) {
            val i = WindowInsets.safeDrawing
            maxOf(i.getLeft(this, layoutDir), i.getRight(this, layoutDir)).toDp()
        }
        // Only on tall screens: in landscape there is no height to spare, the dock briefly covers a corner instead
        val dockCoversSides = maxHeight > maxWidth && (maxWidth - dockWidth) / 2 < sideInset + cardWidth + edge
        // Banners above the dock (wrong direction, next stage) span the width on narrow screens: the
        // bottom cards move up above them
        var bannerHeight by remember { mutableStateOf(0.dp) }
        val sideLift = if (dockCoversSides) barLift + (if (bannerHeight > 0.dp) bannerHeight + 16.dp else 0.dp) else 0.dp

        Column(
            modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().fillMaxHeight().width(cardWidth + edge)
                .padding(start = edge, top = topOffset, bottom = edge + sideLift),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top: speed (optional) – GPS problems are always shown; below it the next curve
            if (settings.showSpeed || !gps.gpsOk) SpeedCard(nav, gps)
            if (gps.gpsOk) nav?.nextCurve?.takeIf { it.distanceM <= 1500 }?.let { CurveCard(it, Modifier.fillMaxWidth()) }

            Spacer(Modifier.weight(1f))

            // Bottom: elevation profile and overview map
            val prof = tracks.trackData?.elevation
            val match = nav?.match
            if (settings.elevationCard && prof != null && match != null && !compact) {
                ElevationCard(prof, match.alongM, tracks.activeReversed, Modifier.fillMaxWidth())
            }
            overview?.let { ov ->
                AndroidView(
                    factory = { ov.view },
                    modifier = Modifier.size(cardWidth, if (compact) 140.dp else cardWidth).clip(RoundedCornerShape(16.dp)).border(2.dp, IvanColors.MapCard, RoundedCornerShape(16.dp)),
                )
            }
        }

        // Top right: navigation data
        nav?.let { s ->
            if (tracks.activeKey != null && s.match != null) {
                NavPanel(s, { -camera.rotation.floatValue }, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(end = edge, top = topOffset), minWidth = cardWidth)
            }
        }

        Dock(dock, camera, map, settings, buttonSize, onMenu, Modifier.align(Alignment.BottomCenter))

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
            // End of a stage: offer the next track of the same file (ACT days, TET sections)
            val next = tracks.nextStage
            if (nav?.nearEnd == true && next != null) {
                Banner("Next: ${next.second.name}", "Follow", color = Color(0xF02E7D32)) { onFollow(next.first, tracks.activeReversed) }
            }
            if (simulating) {
                val context = LocalContext.current
                val replaying by LocationHub.replayingRide.collectAsState()
                val control by LocationHub.replayControl.collectAsState()
                val c = control
                if (replaying && c != null) ReplayBar(c) { NavService.stopSimulation(context) }
                else Button(onClick = { NavService.stopSimulation(context) }) { Text(if (replaying) "Stop replay" else "Stop simulation") }
            }
        }
    }
}

/** Status line in its own scope: the clock ticks every second without recomposing the other overlays. */
@Composable
private fun StatusLineHost(gps: GpsStatus, nav: NavState?, chips: List<StatusChip>, chipsOnly: Boolean, modifier: Modifier) {
    StatusLine(
        gps.nowMs, gps.battery.first, gps.battery.second, if (gps.gpsOk) nav?.fix?.altitudeM else null,
        modifier, chips = chips, chipsOnly = chipsOnly,
    )
}

/** Speed (option) – or the GPS problem, always: no permission / location off (tap opens the settings), searching, lost. */
@Composable
private fun SpeedCard(nav: NavState?, gps: GpsStatus) {
    val context = LocalContext.current
    val fixAction: ((Context) -> Unit)? = when {
        !gps.hasPermission -> { c -> c.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))) }
        !gps.locationOn -> { c -> c.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().mapCard(if (gps.gpsOk) IvanColors.MapCard else IvanColors.Attention)
            .then(if (fixAction != null) Modifier.clickable { runCatching { fixAction(context) } } else Modifier)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        if (gps.gpsOk && nav != null) {
            Text("${(nav.speedMps * 3.6).roundToInt()}", color = Color.White, fontSize = 40.sp, style = MapNumber)
            val surface = nav.surface?.takeIf { it != SurfaceClass.UNKNOWN }?.name?.lowercase()
            Text(
                listOfNotNull("km/h", if (nav.fix.simulated) "SIM" else null, surface).joinToString(" · "),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, maxLines = 1,
            )
        } else {
            Text("GPS", color = IvanColors.Night, fontSize = 32.sp, style = MapNumber)
            Text(
                when {
                    !gps.hasPermission -> "no permission – tap"
                    !gps.locationOn -> "location off – tap"
                    nav == null -> "searching …"
                    else -> "lost"
                },
                color = IvanColors.Night, fontSize = 14.sp,
            )
        }
    }
}

/** Menu bar: floating dock at the bottom edge, slides up for 10 s after a short tap on the map. */
@Composable
private fun Dock(dock: DockState, camera: MapCamera, map: IvanMap, settings: Settings, buttonSize: Dp, onMenu: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    AnimatedVisibility(
        visible = dock.visible,
        enter = slideInVertically(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(tween(200)),
        exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(200)),
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp)
                .widthIn(max = 560.dp).fillMaxWidth(),
            shape = RoundedCornerShape(36.dp),
            color = IvanColors.Night.copy(alpha = 0.94f),
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        ) {
            val raised = MaterialTheme.colorScheme.surfaceContainerHighest
            Row(
                Modifier.fillMaxWidth().padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DockButton(IvanIcons.Menu, "Menu", buttonSize, MaterialTheme.colorScheme.primary, iconColor = MaterialTheme.colorScheme.onPrimary, onClick = onMenu)
                // Track-up ↔ north-up. The north needle shows where north is; if the map was turned
                // by hand, the first tap turns north back up.
                val trackUp = camera.trackUp
                DockButton(
                    if (trackUp) IvanIcons.TrackUp else IvanIcons.NorthUp, if (trackUp) "Track up" else "North up", buttonSize, raised,
                    iconRotation = if (trackUp) null else ({ camera.rotation.floatValue }),
                ) {
                    dock.show()
                    if (camera.toggleTrackUp(settings.compassWhenStanding)) {
                        Toast.makeText(context, "Track-up turns the map once you ride (GPS course)", Toast.LENGTH_SHORT).show()
                    }
                }
                DockButton(IvanIcons.MyLocation, "Follow position", buttonSize, raised, highlighted = !camera.follow) {
                    dock.show(); camera.resumeFollow(); map.tracks.setPin(null)
                }
                // Zoom out/in as one pill
                Row(Modifier.clip(RoundedCornerShape(50)).background(raised)) {
                    DockButton(IvanIcons.Remove, "Zoom out", buttonSize, Color.Transparent) { dock.show(); camera.manualZoom(-1) }
                    DockButton(IvanIcons.Add, "Zoom in", buttonSize, Color.Transparent) { dock.show(); camera.manualZoom(+1) }
                }
            }
        }
    }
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

/** A ride replay: time of the ride, slider to jump to another point, speed, stop. */
@Composable
private fun ReplayBar(control: ReplayControl, onStop: () -> Unit) {
    val position by control.positionMs.collectAsState()
    val duration = control.durationMs.coerceAtLeast(1L)
    // While the thumb is dragged it shows the dragged point; the jump happens when it is let go
    var dragged by remember(control) { mutableStateOf<Float?>(null) }
    var speed by remember(control) { mutableDoubleStateOf(control.speed) }
    val shownMs = dragged?.let { (it * duration).toLong() } ?: position
    Surface(
        // Wide: kept above the map's scale bar in the bottom right corner
        Modifier.padding(bottom = SCALE_BAR_CLEARANCE).widthIn(max = 520.dp).fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = IvanColors.Night.copy(alpha = 0.94f),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    REPLAY_CLOCK.format(Instant.ofEpochMilli(control.clockAt(shownMs))),
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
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
            Slider(
                value = dragged ?: (position.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = { dragged = it },
                onValueChangeFinished = { dragged?.let { control.seek((it * duration).toLong()) }; dragged = null },
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
}

private val REPLAY_SPEEDS = listOf(1.0, 5.0, 20.0)
private val SCALE_BAR_CLEARANCE = 28.dp
private val REPLAY_CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

/** Round button of the menu bar; [highlighted] marks a paused state (follow mode off). */
@Composable
private fun DockButton(
    icon: ImageVector,
    description: String,
    size: Dp,
    container: Color,
    highlighted: Boolean = false,
    iconColor: Color = Color.White,
    /** Read in the draw phase only, so a turning map doesn't recompose the screen. */
    iconRotation: (() -> Float)? = null,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (highlighted) IvanColors.Attention else container)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, description, tint = if (highlighted) IvanColors.Night else iconColor,
            modifier = Modifier.size(size * 0.45f).graphicsLayer { rotationZ = iconRotation?.invoke() ?: 0f },
        )
    }
}
