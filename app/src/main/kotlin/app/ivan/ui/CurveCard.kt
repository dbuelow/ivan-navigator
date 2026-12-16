package app.ivan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.core.nav.Curve
import app.ivan.core.nav.CurveAhead
import app.ivan.core.nav.CurveDetector
import app.ivan.core.nav.CurveSeverity
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Next curve from the track geometry (like DMD2's "Next Curve Geometry"): shape, severity, distance. */
@Composable
fun CurveCard(next: CurveAhead, modifier: Modifier = Modifier) {
    val c = next.curve
    val color = curveColor(c)
    Column(
        modifier = modifier.mapCard().padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CurveShape(c, color, Modifier.size(84.dp))
        Text(curveDistance(next.distanceM), color = Color.White, fontSize = 26.sp, style = MapNumber)
        Text(
            curveText(c),
            fontSize = 13.sp, color = color, fontWeight = FontWeight.Bold,
        )
    }
}

internal fun curveDistance(m: Double) = when {
    m < 20 -> "now"
    m < 1000 -> "${(m / 10).roundToInt() * 10} m"
    else -> String.format(java.util.Locale.US, "%.1f km", m / 1000)
}

/** Severity, side and angle of a curve, e.g. "hard left 140°". */
internal fun curveText(c: Curve): String = "${c.severity.name.lowercase()} ${if (c.isLeft) "left" else "right"} ${abs(c.angleDeg).roundToInt()}°"

/** Colour of a curve by its severity. */
internal fun curveColor(c: Curve): Color = when (c.severity) {
    CurveSeverity.EASY -> IvanColors.Trail
    CurveSeverity.MEDIUM -> IvanColors.Warn
    CurveSeverity.HARD -> IvanColors.Danger
}

/** The curve's shape seen from the rider: straight lead-in upwards, its turn, lead-out with an arrow head. */
@Composable
internal fun CurveShape(c: Curve, color: Color, modifier: Modifier, stroke: Dp = 7.dp) {
    Canvas(modifier) {
        // Build the curve: straight lead-in upwards, the curve's turn steps, straight lead-out
        val steps = List(4) { 0.0 } + c.shape + List(4) { 0.0 }
        val pts = ArrayList<Offset>()
        var x = 0.0; var y = 0.0; var h = 0.0
        pts += Offset(0f, 0f)
        for (t in steps) {
            h += Math.toRadians(t)
            x += sin(h) * CurveDetector.STEP_M; y -= cos(h) * CurveDetector.STEP_M
            pts += Offset(x.toFloat(), y.toFloat())
        }
        val minX = pts.minOf { it.x }; val maxX = pts.maxOf { it.x }
        val minY = pts.minOf { it.y }; val maxY = pts.maxOf { it.y }
        val pad = stroke.toPx() * 1.5f
        val scale = (size.minDimension - 2 * pad) / max(maxX - minX, maxY - minY).coerceAtLeast(1f)
        val ox = (size.width - (maxX - minX) * scale) / 2 - minX * scale
        val oy = (size.height - (maxY - minY) * scale) / 2 - minY * scale
        val path = Path().apply {
            pts.forEachIndexed { i, p -> if (i == 0) moveTo(ox + p.x * scale, oy + p.y * scale) else lineTo(ox + p.x * scale, oy + p.y * scale) }
        }
        drawPath(path, color, style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Arrow head at the end
        val end = pts.last(); val prev = pts[pts.size - 2]
        val a = kotlin.math.atan2((end.y - prev.y).toDouble(), (end.x - prev.x).toDouble())
        val tip = Offset(ox + end.x * scale, oy + end.y * scale)
        val s = stroke.toPx() * 1.3f
        val head = Path().apply {
            moveTo(tip.x + (s * cos(a)).toFloat(), tip.y + (s * sin(a)).toFloat())
            lineTo(tip.x + (s * cos(a + 2.4)).toFloat(), tip.y + (s * sin(a + 2.4)).toFloat())
            lineTo(tip.x + (s * cos(a - 2.4)).toFloat(), tip.y + (s * sin(a - 2.4)).toFloat())
            close()
        }
        drawPath(head, color)
    }
}
