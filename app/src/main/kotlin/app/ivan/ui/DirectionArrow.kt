package app.ivan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import app.ivan.core.nav.TrackMatch

/** Beyond this distance off the track, the panel leaves out what comes next on it. */
internal const val FAR_OFF_TRACK_M = 2_000.0

/** Next obstacle, waypoint, fuel and climb are shown – unless the rider is far off the track (see [FAR_OFF_TRACK_M]). */
internal fun showsTrackAhead(match: TrackMatch): Boolean = !match.offTrack || match.distanceToTrackM <= FAR_OFF_TRACK_M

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

