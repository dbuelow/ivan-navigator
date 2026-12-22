package app.ivan.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
 * [oneLine]: never wraps – the text shrinks to fit (beside other things in a row, e.g. in the guide).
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
    val text = buildAnnotatedString {
        for (c in chips) {
            if (length > 0) append("  ·  ")
            withStyle(SpanStyle(color = c.color)) { append(c.text) }
        }
        for (p in parts) {
            if (length > 0) append("  ·  ")
            append(p)
        }
    }
    Text(
        text,
        fontSize = 15.sp, fontWeight = FontWeight.Bold,
        maxLines = if (oneLine) 1 else Int.MAX_VALUE, softWrap = !oneLine,
        overflow = if (oneLine) TextOverflow.Ellipsis else TextOverflow.Clip,
        autoSize = if (oneLine) TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 15.sp) else null,
        color = if (battery != null && battery <= 15 && !charging && !chipsOnly) IvanColors.Danger else Color.White,
        modifier = modifier.mapCard(radius = 99.dp).padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** Battery level (%) and charging state from the sticky system broadcast. */
fun batteryState(context: Context): Pair<Int?, Boolean> {
    val i: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null to false
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else null
    return pct to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
}
