package app.ivan.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanColors
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * Clock, battery and GPS altitude – the system status bar is hidden in full screen. Markers of modules
 * (e.g. a red "● REC") come first; with [chipsOnly] (status line switched off) only they are shown.
 * [oneLine]: never wraps – the text shrinks to fit; where that is not enough, altitude and then battery are left out
 * whole instead of being cut.
 */
@Composable
fun StatusLine(
    nowMs: Long, battery: Int?, charging: Boolean, altitudeM: Double?, modifier: Modifier = Modifier,
    chips: List<StatusChip> = emptyList(), chipsOnly: Boolean = false, oneLine: Boolean = false,
) {
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(nowMs))
    val parts = if (chipsOnly) emptyList() else buildList {
        add(time)
        battery?.let { add("${if (charging) "⚡" else "🔋"} $it %") }
        altitudeM?.let { add("⛰ ${it.roundToInt()} m") }
    }
    val dot = if (oneLine) " · " else "  ·  "
    fun line(parts: List<String>) = buildAnnotatedString {
        for (c in chips) {
            if (length > 0) append(dot)
            withStyle(SpanStyle(color = c.color)) { append(c.text) }
        }
        for (p in parts) {
            if (length > 0) append(dot)
            append(p)
        }
    }
    val color = if (battery != null && battery <= 15 && !charging && !chipsOnly) IvanColors.Danger else Color.White
    if (!oneLine) {
        Text(
            line(parts), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = color,
            modifier = modifier.mapCard(radius = 99.dp).padding(horizontal = PAD_H, vertical = 4.dp),
        )
        return
    }
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth - with(LocalDensity.current) { (PAD_H * 2).roundToPx() }
        val measurer = rememberTextMeasurer()
        val smallest = TextStyle(fontSize = MIN_SIZE, fontWeight = FontWeight.Bold)
        fun fits(t: AnnotatedString) = measurer.measure(t, smallest, maxLines = 1, softWrap = false).size.width <= room
        val shown = (parts.size downTo 1).map { line(parts.take(it)) }.firstOrNull(::fits) ?: line(parts.take(1))
        Text(
            shown, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = color,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = MIN_SIZE, maxFontSize = 15.sp),
            modifier = Modifier.mapCard(radius = 99.dp).padding(horizontal = PAD_H, vertical = 4.dp),
        )
    }
}

/** Values of modules on the map ("Coolant 82 °C · 14.1 V"): one line, two where it is narrow; a value never breaks. */
@Composable
fun ModuleLine(values: List<StatusChip>, modifier: Modifier = Modifier) {
    val text = buildAnnotatedString {
        for (v in values) {
            if (length > 0) append(" · ")
            withStyle(SpanStyle(color = v.color)) { append(v.text) }
        }
    }
    Text(
        text, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, style = TextStyle(fontFeatureSettings = "tnum"),
        modifier = modifier.mapCard(radius = 14.dp).padding(horizontal = PAD_H, vertical = 4.dp),
    )
}

private val PAD_H = 12.dp
private val MIN_SIZE = 11.sp

/** Battery level (%) and charging state from the sticky system broadcast. */
fun batteryState(context: Context): Pair<Int?, Boolean> {
    val i: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null to false
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else null
    return pct to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
}
