package app.ivan.screen

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.map.IvanMap
import app.ivan.module.ui.IvanColors
import app.ivan.module.ui.IvanIcons
import app.ivan.settings.Settings
import kotlinx.coroutines.delay

/** Share of the visible time left. */
internal fun dockTimeLeft(elapsedMs: Long, visibleMs: Long): Float = (1f - elapsedMs.toFloat() / visibleMs).coerceIn(0f, 1f)

/** Length of the line in the next frame, [frameMs] later: it falls with the time [left], and after a press it runs back up within [REFILL_MS] instead of jumping. */
internal fun dockLine(shown: Float, left: Float, frameMs: Long): Float = minOf(left, shown + frameMs.toFloat() / REFILL_MS)

private const val REFILL_MS = 250L

/** Moves the line from [start] frame by frame until the time is up. */
internal suspend fun runDockLine(start: Float, visibleMs: Long, elapsedMs: () -> Long, nextFrame: suspend () -> Unit, show: (Float) -> Unit) {
    var line = start
    var last = elapsedMs()
    while (line > 0f) {
        nextFrame()
        val now = elapsedMs()
        line = dockLine(line, dockTimeLeft(now, visibleMs), now - last)
        last = now
        show(line)
    }
}

/** Height the bottom bar takes while visible (banners move up by this much). */
internal fun dockBarHeight(compact: Boolean): Dp = dockButtonHeight(compact) + TIME_LEFT

private fun dockButtonHeight(compact: Boolean): Dp = if (compact) 64.dp else 76.dp

/** Height of the line that shows the time left. */
private val TIME_LEFT = 3.dp

/** Like the panel: flush with its edge, only the corners towards the map rounded. */
private val DockShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

/**
 * The map buttons: menu, track-up/north-up, back to the position, zoom with the zoom level – a bar at the bottom
 * center of the map in every view, sliding up from the bottom edge (or from the panel there), in the look of the panel. Shown for [visibleMs] after a short tap on the
 * map (every press restarts it); a thin line shows the time left.
 */
@Composable
internal fun Dock(
    dock: DockState, camera: MapCamera, map: IvanMap, settings: Settings,
    compact: Boolean, visibleMs: Long, onMenu: () -> Unit, modifier: Modifier,
) {
    val enter = slideInVertically(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(tween(200))
    val exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(200))
    AnimatedVisibility(visible = dock.visible, enter = enter, exit = exit, modifier = modifier) {
        val context = LocalContext.current
        // Zoom level (a few times per second) and time left, only while the dock is shown
        val zoom = remember { mutableIntStateOf(map.zoomLevel) }
        val left = remember { mutableFloatStateOf(1f) }
        LaunchedEffect(dock.trigger) {
            while (true) { zoom.intValue = map.zoomLevel; delay(250) }
        }
        // Every frame, so the line glides; it is read in the draw phase only: nothing recomposes, the map isn't drawn again
        LaunchedEffect(dock.trigger) {
            runDockLine(
                left.floatValue, visibleMs, { SystemClock.elapsedRealtime() - dock.trigger }, { withInfiniteAnimationFrameNanos { } },
            ) { left.floatValue = it }
        }
        val trackUp = camera.trackUp
        val buttons = DockButtons(
            menu = onMenu,
            turn = {
                dock.show()
                if (camera.toggleTrackUp(settings.compassWhenStanding)) {
                    Toast.makeText(context, "Track-up turns the map once you ride (GPS course)", Toast.LENGTH_SHORT).show()
                }
            },
            center = { dock.show(); camera.resumeFollow(); map.tracks.setPin(null) },
            zoomOut = { dock.show(); camera.manualZoom(-1) },
            zoomIn = { dock.show(); camera.manualZoom(+1) },
            trackUp = trackUp,
            rotation = if (trackUp) null else ({ camera.rotation.floatValue }),
            following = camera.follow,
            zoom = { zoom.intValue },
            timeLeft = { left.floatValue },
        )
        Bar(buttons, compact)
    }
}

internal class DockButtons(
    val menu: () -> Unit, val turn: () -> Unit, val center: () -> Unit, val zoomOut: () -> Unit, val zoomIn: () -> Unit,
    val trackUp: Boolean,
    /** Map rotation for the north needle – read in the draw phase only, so a turning map doesn't recompose. */
    val rotation: (() -> Float)?,
    val following: Boolean,
    val zoom: () -> Int,
    val timeLeft: () -> Float,
)

/** Thin line along the bottom edge: how long the dock stays. */
@Composable
private fun TimeLeft(timeLeft: () -> Float, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val track = IvanColors.Raised
    Box(
        modifier.height(TIME_LEFT).drawBehind {
            drawRect(track)
            drawRect(accent, size = Size(size.width * timeLeft(), size.height))
        },
    )
}

/** Bar at the bottom edge, labelled buttons with thin lines between them, zoom level between − and +. */
@Composable
internal fun Bar(b: DockButtons, compact: Boolean) {
    val h = dockButtonHeight(compact)
    val line = MaterialTheme.colorScheme.outlineVariant
    // Its background also lies under the system bar below
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().clip(DockShape).background(MaterialTheme.colorScheme.surface).border(1.dp, line, DockShape)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
    ) {
        Row(Modifier.fillMaxWidth().height(h), verticalAlignment = Alignment.CenterVertically) {
            val divider = @Composable { Box(Modifier.width(1.dp).fillMaxHeight().background(line)) }
            MenuButton(b.menu, Modifier.weight(1f).fillMaxHeight()); divider()
            TurnButton(b, Modifier.weight(1f).fillMaxHeight()); divider()
            CenterButton(b, Modifier.weight(1f).fillMaxHeight()); divider()
            IconOnly(IvanIcons.Remove, "Zoom out", b.zoomOut, Modifier.weight(0.8f))
            if (!compact) ZoomLevel(b.zoom, Modifier.width(40.dp))
            IconOnly(IvanIcons.Add, "Zoom in", b.zoomIn, Modifier.weight(0.8f))
        }
        TimeLeft(b.timeLeft, Modifier.fillMaxWidth())
    }
}

/** The way into everything else: in the accent color. */
@Composable
private fun MenuButton(onClick: () -> Unit, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    DockTile("Menu", Color.Transparent, onClick, modifier) {
        Icon(IvanIcons.Menu, null, tint = accent, modifier = Modifier.size(28.dp))
        Label("Menu", accent, FontWeight.Bold)
    }
}

/** Track-up ↔ north-up. The north needle shows where north is; if the map was turned by hand, the first tap turns north back up. */
@Composable
private fun TurnButton(b: DockButtons, modifier: Modifier) {
    val label = if (b.trackUp) "Track up" else "North up"
    DockTile(label, Color.Transparent, b.turn, modifier) {
        Icon(
            if (b.trackUp) IvanIcons.TrackUp else IvanIcons.NorthUp, null, tint = Color.White,
            modifier = Modifier.size(28.dp).graphicsLayer { rotationZ = b.rotation?.invoke() ?: 0f },
        )
        Label(label, IvanColors.Text)
    }
}

/** Back to the position; its whole field is yellow, like a warning in the panel, while the map was moved by hand (following paused). */
@Composable
private fun CenterButton(b: DockButtons, modifier: Modifier) {
    val paused = !b.following
    val fg = if (paused) IvanColors.Night else Color.White
    DockTile("Center on position", if (paused) IvanColors.Attention else Color.Transparent, b.center, modifier) {
        Icon(IvanIcons.MyLocation, null, tint = fg, modifier = Modifier.size(28.dp))
        Label("Center", if (paused) IvanColors.Night else IvanColors.Text, if (paused) FontWeight.Bold else FontWeight.SemiBold)
    }
}

@Composable
private fun DockTile(description: String, container: Color, onClick: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.background(container).clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, content = content,
    )
}

/** Smaller where 13 sp doesn't fit (a narrow phone with a large font: "Track u…" otherwise). */
@Composable
private fun Label(text: String, color: Color, weight: FontWeight = FontWeight.SemiBold) {
    Spacer(Modifier.height(3.dp))
    Text(
        text, color = color, fontWeight = weight, maxLines = 1, softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
    )
}

@Composable
private fun IconOnly(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier) {
    Box(
        modifier.fillMaxHeight().clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = Color.White, modifier = Modifier.size(30.dp)) }
}

/** Zoom level between − and +. */
@Composable
private fun ZoomLevel(zoom: () -> Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("${zoom()}", color = IvanColors.Text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 22.sp)
        Text(
            "zoom", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold, lineHeight = 12.sp, maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
        )
    }
}
