package app.ivan.screen

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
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
import app.ivan.settings.Settings
import app.ivan.ui.IvanColors
import app.ivan.ui.IvanIcons
import kotlinx.coroutines.delay

/** Portrait: a bar at the bottom. Landscape: a rail on the right edge, so the bottom of the map (the arrow in track-up) stays free. */
internal fun dockAsRail(widthDp: Float, heightDp: Float): Boolean = widthDp > heightDp

/** Share of the visible time left, in steps of [step] ms (few redraws instead of an animation every frame). */
internal fun dockTimeLeft(elapsedMs: Long, visibleMs: Long, step: Long = 500L): Float {
    if (elapsedMs <= 0) return 1f
    val stepped = (elapsedMs / step) * step
    return (1f - stepped.toFloat() / visibleMs).coerceIn(0f, 1f)
}

/** Width of the landscape rail (the navigation card moves left by this much while the rail is shown). */
internal fun dockRailWidth(compact: Boolean): Dp = if (compact) 80.dp else 92.dp

/** Height the bottom bar takes while visible (banners and bottom cards move up by this much). */
internal fun dockBarHeight(compact: Boolean): Dp = dockButtonHeight(compact) + 59.dp

private fun dockButtonHeight(compact: Boolean): Dp = if (compact) 64.dp else 76.dp

private val DockShape = RoundedCornerShape(32.dp)
private val ButtonShape = RoundedCornerShape(22.dp)
private val LabelGrey = Color(0xFFA9BEC6)

/**
 * The map buttons: menu, track-up/north-up, back to the position, zoom with the zoom level. Shown for
 * [visibleMs] after a short tap on the map (every press restarts it); a thin line shows the time left.
 */
@Composable
internal fun Dock(
    dock: DockState, camera: MapCamera, map: IvanMap, settings: Settings,
    rail: Boolean, compact: Boolean, visibleMs: Long, onMenu: () -> Unit, modifier: Modifier,
) {
    val enter = if (rail) slideInHorizontally(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(tween(200))
    else slideInVertically(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(tween(200))
    val exit = if (rail) slideOutHorizontally(tween(240)) { it } + fadeOut(tween(200)) else slideOutVertically(tween(240)) { it } + fadeOut(tween(200))
    AnimatedVisibility(visible = dock.visible, enter = enter, exit = exit, modifier = modifier) {
        val context = LocalContext.current
        // Zoom level and time left, only while the dock is shown (both update a few times per second at most)
        val zoom = remember { mutableIntStateOf(map.zoomLevel) }
        val left = remember { mutableFloatStateOf(1f) }
        LaunchedEffect(dock.trigger) {
            while (true) {
                zoom.intValue = map.zoomLevel
                left.floatValue = dockTimeLeft(SystemClock.elapsedRealtime() - dock.trigger, visibleMs)
                delay(250)
            }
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
        if (rail) Rail(buttons, compact) else Bar(buttons, compact)
    }
}

private class DockButtons(
    val menu: () -> Unit, val turn: () -> Unit, val center: () -> Unit, val zoomOut: () -> Unit, val zoomIn: () -> Unit,
    val trackUp: Boolean,
    /** Map rotation for the north needle – read in the draw phase only, so a turning map doesn't recompose. */
    val rotation: (() -> Float)?,
    val following: Boolean,
    val zoom: () -> Int,
    val timeLeft: () -> Float,
)

@Composable
private fun DockSurface(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier, shape = DockShape, color = IvanColors.Night.copy(alpha = 0.94f), shadowElevation = 12.dp,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)), content = content,
    )
}

/** Thin line along the bottom edge: how long the dock stays. */
@Composable
private fun TimeLeft(timeLeft: () -> Float, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier.height(3.dp).drawBehind {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Color.White.copy(alpha = 0.12f), cornerRadius = r)
            drawRoundRect(accent.copy(alpha = 0.7f), size = Size(size.width * timeLeft(), size.height), cornerRadius = r)
        },
    )
}

/** Portrait: bar at the bottom edge, labelled buttons, zoom level between − and +. */
@Composable
private fun Bar(b: DockButtons, compact: Boolean) {
    val h = dockButtonHeight(compact)
    DockSurface(Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 14.dp).widthIn(max = 560.dp).fillMaxWidth()) {
        Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MenuButton(b.menu, inline = !compact, Modifier.weight(1.3f).height(h))
                TurnButton(b, Modifier.weight(1f).height(h))
                CenterButton(b, Modifier.weight(1f).height(h))
                Row(Modifier.weight(if (compact) 1.6f else 2f).height(h).clip(ButtonShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                    IconOnly(IvanIcons.Remove, "Zoom out", b.zoomOut, Modifier.weight(1f))
                    if (!compact) ZoomLevel(b.zoom, Modifier.width(40.dp).align(Alignment.CenterVertically))
                    IconOnly(IvanIcons.Add, "Zoom in", b.zoomIn, Modifier.weight(1f))
                }
            }
            TimeLeft(b.timeLeft, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp))
        }
    }
}

/** Landscape: rail on the right edge – zoom on top, center and track-up, the menu at the bottom (closest to the thumb). */
@Composable
private fun Rail(b: DockButtons, compact: Boolean) {
    val h = if (compact) 56.dp else 68.dp
    DockSurface(Modifier.safeDrawingPadding().padding(end = 8.dp, bottom = 12.dp, top = 12.dp).width(dockRailWidth(compact))) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().clip(ButtonShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                IconOnly(IvanIcons.Add, "Zoom in", b.zoomIn, Modifier.fillMaxWidth().height(if (compact) 46.dp else 54.dp))
                ZoomLevel(b.zoom, Modifier.fillMaxWidth())
                IconOnly(IvanIcons.Remove, "Zoom out", b.zoomOut, Modifier.fillMaxWidth().height(if (compact) 46.dp else 54.dp))
            }
            CenterButton(b, Modifier.fillMaxWidth().height(h))
            TurnButton(b, Modifier.fillMaxWidth().height(h))
            MenuButton(b.menu, inline = false, Modifier.fillMaxWidth().height(h))
            TimeLeft(b.timeLeft, Modifier.fillMaxWidth().padding(horizontal = 10.dp))
        }
    }
}

@Composable
private fun MenuButton(onClick: () -> Unit, inline: Boolean, modifier: Modifier) {
    val on = MaterialTheme.colorScheme.onPrimary
    DockTile("Menu", MaterialTheme.colorScheme.primary, onClick, modifier) {
        if (inline) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(IvanIcons.Menu, null, tint = on, modifier = Modifier.size(28.dp))
                Text("Menu", color = on, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        } else {
            Icon(IvanIcons.Menu, null, tint = on, modifier = Modifier.size(28.dp))
            Label("Menu", on, FontWeight.ExtraBold)
        }
    }
}

/** Track-up ↔ north-up. The north needle shows where north is; if the map was turned by hand, the first tap turns north back up. */
@Composable
private fun TurnButton(b: DockButtons, modifier: Modifier) {
    val label = if (b.trackUp) "Track up" else "North up"
    DockTile(label, MaterialTheme.colorScheme.surfaceContainerHighest, b.turn, modifier) {
        Icon(
            if (b.trackUp) IvanIcons.TrackUp else IvanIcons.NorthUp, null, tint = Color.White,
            modifier = Modifier.size(28.dp).graphicsLayer { rotationZ = b.rotation?.invoke() ?: 0f },
        )
        Label(label, IvanColors.Text)
    }
}

/** Back to the position; yellow while the map was moved by hand (following paused). */
@Composable
private fun CenterButton(b: DockButtons, modifier: Modifier) {
    val paused = !b.following
    val fg = if (paused) IvanColors.Night else Color.White
    DockTile("Center on position", if (paused) IvanColors.Attention else MaterialTheme.colorScheme.surfaceContainerHighest, b.center, modifier) {
        Icon(IvanIcons.MyLocation, null, tint = fg, modifier = Modifier.size(28.dp))
        Label("Center", if (paused) IvanColors.Night else IvanColors.Text, if (paused) FontWeight.Bold else FontWeight.SemiBold)
    }
}

@Composable
private fun DockTile(description: String, container: Color, onClick: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(ButtonShape).background(container).clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, content = content,
    )
}

@Composable
private fun Label(text: String, color: Color, weight: FontWeight = FontWeight.SemiBold) {
    Spacer(Modifier.height(3.dp))
    Text(text, color = color, fontSize = 12.sp, fontWeight = weight, maxLines = 1, softWrap = false)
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
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${zoom()}", color = IvanColors.Text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 22.sp)
        Text("zoom", color = LabelGrey, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, lineHeight = 12.sp)
    }
}
