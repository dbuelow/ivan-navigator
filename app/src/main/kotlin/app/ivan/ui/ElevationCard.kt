package app.ivan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.core.nav.ElevationProfile
import app.ivan.module.ui.km
import kotlin.math.max
import kotlin.math.roundToInt

/** Elevation profile of the next [rangeM] meters in travel direction (like OsmAnd's elevation graph). */
@Composable
fun ElevationCard(profile: ElevationProfile, alongM: Double, reversed: Boolean, modifier: Modifier = Modifier, rangeM: Double = 10_000.0) {
    val pts = profile.ahead(alongM, reversed, rangeM)
    if (pts.size < 3 || pts.any { !it.second.isFinite() }) return
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val minE = pts.minOf { it.second }; val maxE = pts.maxOf { it.second }
    Column(modifier.widthIn(min = 172.dp).mapCard().padding(8.dp)) {
        Row {
            Text("${maxE.roundToInt()} m", color = muted, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text("next ${(rangeM / 1000).roundToInt()} km", color = muted, fontSize = 11.sp)
        }
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val span = max(maxE - minE, 50.0) // at least 50 m vertical range so flat stretches look flat
            val base = (minE + maxE) / 2 - span / 2
            fun x(d: Double) = (d / rangeM * size.width).toFloat()
            fun y(e: Double) = (size.height - (e - base) / span * size.height).toFloat()
            val fill = Path().apply {
                moveTo(x(0.0), size.height)
                pts.forEach { lineTo(x(it.first), y(it.second)) }
                lineTo(x(pts.last().first), size.height); close()
            }
            drawPath(fill, accent.copy(alpha = 0.22f))
            val line = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.first), y(p.second)) else lineTo(x(p.first), y(p.second)) } }
            drawPath(line, accent, style = Stroke(width = 2.dp.toPx()))
            drawCircle(Color.White, radius = 5.dp.toPx(), center = Offset(x(0.0), y(pts.first().second)))
        }
        Text("${minE.roundToInt()} m", color = muted, fontSize = 11.sp)
    }
}
