package app.ivan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.core.nav.NavState
import app.ivan.core.nav.ObstacleKind
import app.ivan.core.nav.TrackMatch
import app.ivan.map.TracksLayer
import kotlin.math.roundToInt

/**
 * Navigation data for the active track: remaining distance and offset, next waypoint, next fuel
 * station, next obstacle and remaining climb; when off track a red warning with an arrow to the track.
 * [screenUpDeg] is read in the draw phase only, so the arrow follows the map rotation without
 * recomposing the screen every frame.
 */
@Composable
fun NavPanel(nav: NavState, screenUpDeg: () -> Float, modifier: Modifier = Modifier, minWidth: Dp = 0.dp) {
    val match = nav.match ?: return
    val off = match.offTrack
    Column(
        modifier = modifier
            // Same width as the cards on the left; only the off-track warning may grow for its large arrow + distance
            .then(if (minWidth > 0.dp && !off) Modifier.width(minWidth) else Modifier.widthIn(min = minWidth, max = maxOf(minWidth, 230.dp)))
            .mapCard(if (off) Color(0xF0C62828) else IvanColors.MapCard)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.End,
    ) {
        val fg = Color.White
        val muted = if (off) fg else MaterialTheme.colorScheme.onSurfaceVariant
        if (off) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Arrow to the track, relative to the screen orientation (track-up = travel direction)
                DirectionArrow({ (match.bearingToTrackDeg - screenUpDeg()).toFloat() }, fg, Modifier.size(44.dp))
                Text(distance(match.distanceToTrackM), color = fg, fontSize = 34.sp, style = MapNumber)
            }
            Text("to track", color = fg, fontSize = 14.sp)
        } else {
            Text(km(match.remainingM), color = fg, fontSize = 34.sp, style = MapNumber)
            Text(
                if (match.distanceToTrackM >= 20) "left · ${distance(match.distanceToTrackM)} off" else "left",
                color = muted, fontSize = 14.sp,
            )
        }
        // Far off the track the rows below count along the track from its nearest point – they would read like
        // distances from the rider ("Petrol · 21 km" while the track is 685 km away)
        if (!showsTrackAhead(match)) return@Column
        nav.nextObstacle?.let { o ->
            val (label, color) = when (o.item.kind) {
                ObstacleKind.GATE -> o.item.label to IvanColors.Warn
                ObstacleKind.BARRIER -> o.item.label to IvanColors.Danger
                ObstacleKind.FORD -> "Ford" to Color(0xFF7FB8FF)
            }
            Row(Modifier.padding(top = 2.dp)) {
                Text("$label · ", color = if (off) fg else color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(distance(o.distanceM), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        nav.nextWaypoint?.let { w ->
            Row1("${TracksLayer.cleanName(w.waypoint.name).ifEmpty { "Waypoint" }} · ${km(w.distanceM)}", fg)
        }
        nav.nextFuel?.let { f ->
            val detour = if (f.offsetM >= 100) " (+${km(f.offsetM)})" else ""
            Row1("⛽ ${f.item.name ?: "Fuel"} · ${km(f.distanceM)}$detour", fg)
        }
        nav.climb?.takeIf { it.upM >= 10 || it.downM >= 10 }?.let { c ->
            Row1("↑ ${c.upM.roundToInt()} m  ↓ ${c.downM.roundToInt()} m", fg)
        }
    }
}

/** Beyond this distance off the track, the panel shows only the way back to it. */
internal const val FAR_OFF_TRACK_M = 2_000.0

/** Next obstacle, waypoint, fuel and climb are shown – unless the rider is far off the track (see [FAR_OFF_TRACK_M]). */
internal fun showsTrackAhead(match: TrackMatch): Boolean = !match.offTrack || match.distanceToTrackM <= FAR_OFF_TRACK_M

@Composable
private fun Row1(text: String, color: Color) {
    Text(text, color = color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
}

/** Arrow pointing up at 0°, rotated clockwise by [degrees] (read in the draw phase). */
@Composable
internal fun DirectionArrow(degrees: () -> Float, color: Color, modifier: Modifier) {
    Canvas(modifier.graphicsLayer { rotationZ = degrees() }) {
        val w = size.width; val h = size.height
        // Classic arrow (head + shaft) – unambiguous at a glance in any rotation
        val path = Path().apply {
            moveTo(w * 0.5f, 0f)
            lineTo(w * 0.95f, h * 0.48f)
            lineTo(w * 0.64f, h * 0.48f)
            lineTo(w * 0.64f, h)
            lineTo(w * 0.36f, h)
            lineTo(w * 0.36f, h * 0.48f)
            lineTo(w * 0.05f, h * 0.48f)
            close()
        }
        drawPath(path, color)
    }
}

fun distance(m: Double): String = if (m < 1000) "${(m / 10).roundToInt() * 10} m" else km(m)
