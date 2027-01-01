package app.ivan.screen

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.core.nav.Ahead
import app.ivan.core.nav.ClimbAhead
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.GpsSearch
import app.ivan.core.nav.GpsSearchView
import app.ivan.core.nav.NavState
import app.ivan.core.nav.Obstacle
import app.ivan.core.nav.ObstacleKind
import app.ivan.core.nav.SurfaceClass
import app.ivan.core.nav.TrackMatch
import app.ivan.core.nav.WaypointAhead
import app.ivan.map.TracksLayer
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanColors
import app.ivan.module.ui.km
import app.ivan.settings.Settings
import app.ivan.ui.CurveShape
import app.ivan.ui.DirectionArrow
import app.ivan.ui.ElevationAhead
import app.ivan.ui.MapNumber
import app.ivan.ui.curveColor
import app.ivan.ui.curveDistance
import app.ivan.ui.curveText
import app.ivan.ui.distance
import app.ivan.ui.showsTrackAhead
import java.util.Date
import kotlin.math.roundToInt

// ---------------------------------------------------------------- layout (pure, unit-tested)

/**
 * The blocks of the panel in their fixed order; each has its switch in Menu → Display. In a band (panel at the top or
 * bottom) they stand side by side, [compactDp]/[extendedDp] wide at least; the status line has a row of its own.
 */
internal enum class PanelBlock(val compactDp: Int, val extendedDp: Int) {
    STATUS(0, 0), SPEED(130, 130), MODULES(150, 300), CURVE(220, 280), DISTANCE(140, 200), POINTS(150, 320), ELEVATION(170, 300);

    companion object {
        /** Side by side the curve and the distance come first, the thin rows after them. */
        val BAND = listOf(STATUS, SPEED, CURVE, DISTANCE, MODULES, POINTS, ELEVATION)
    }
}

/** Width of the panel at the left or right (dp): extended a third of the window, in any case room for the map. */
internal fun panelWidth(windowDp: Float, extended: Boolean, fontScale: Float): Float =
    if (extended) minOf(maxOf(windowDp / 3, 280f), windowDp / 2) else minOf(172f * fontScale.coerceIn(1f, 1.3f), windowDp * 0.45f)

/** Which blocks of [heights] fit into [max] below each other: the last ones go first, those to [keep] never. */
internal fun fitColumn(heights: List<Int>, keep: List<Boolean>, max: Int): List<Int> {
    val shown = heights.indices.toMutableList()
    while (shown.sumOf { heights[it] } > max) shown.remove(shown.lastOrNull { !keep[it] } ?: break)
    return shown
}

/**
 * Blocks side by side, in rows of [max] width: as many as fit in each, at most [maxRows] – the last ones go first,
 * those to [keep] never. A width of 0 takes a row of its own, which doesn't count.
 */
internal fun fitBand(widths: List<Int>, keep: List<Boolean>, max: Int, maxRows: Int): List<List<Int>> {
    val shown = widths.indices.toMutableList()
    while (true) {
        val rows = mutableListOf<MutableList<Int>>()
        for (i in shown) {
            val row = rows.lastOrNull()?.takeIf { r -> widths[i] > 0 && widths[r[0]] > 0 && r.sumOf { widths[it] } + widths[i] <= max }
            if (row != null) row += i else rows += mutableListOf(i)
        }
        if (rows.count { widths[it[0]] > 0 } <= maxRows) return rows
        shown.remove(shown.lastOrNull { !keep[it] && widths[it] > 0 } ?: return rows)
    }
}

/** How many rows a band may have on a window this high: in landscape one (extended two), else up to about half of it. */
internal fun bandRows(windowDp: Float, landscape: Boolean, extended: Boolean): Int =
    if (landscape) (if (extended && windowDp >= 480) 2 else 1) else (windowDp * 0.45f / 90).toInt().coerceIn(2, 4)

/** How a field is coloured: its kind, or empty (nothing of it ahead). */
internal enum class CellTone { NORMAL, GATE, BARRIER, FORD, EMPTY }

/** One of the points ahead: what (label) and how far (value). */
internal data class PointCell(
    val label: String, val value: String, val tone: CellTone,
    /** Used where [label] doesn't fit. */
    val short: String = label,
)

private fun cell(o: Ahead<Obstacle>) = when (o.item.kind) {
    ObstacleKind.GATE -> PointCell(o.item.label, distance(o.distanceM), CellTone.GATE)
    ObstacleKind.BARRIER -> PointCell(o.item.label, distance(o.distanceM), CellTone.BARRIER)
    ObstacleKind.FORD -> PointCell("Ford", distance(o.distanceM), CellTone.FORD)
}

private fun fuelCell(f: Ahead<FuelStation>) = PointCell(if (f.offsetM >= 100) "Fuel (+${km(f.offsetM)})" else "Fuel", km(f.distanceM), CellTone.NORMAL, short = "Fuel")
private fun cell(w: WaypointAhead) = PointCell(TracksLayer.cleanName(w.waypoint.name).ifEmpty { "Waypoint" }, km(w.distanceM), CellTone.NORMAL)
private fun cell(c: ClimbAhead) = PointCell("Climb ahead", "↑${c.upM.roundToInt()} ↓${c.downM.roundToInt()} m", CellTone.NORMAL, short = "Climb")
private fun ClimbAhead?.worthShowing() = this?.takeIf { it.upM >= 10 || it.downM >= 10 }

/**
 * The four fields of the extended panel, always in the same places (found at a glance): next gate/barrier/ford, fuel,
 * waypoint, climb ahead. A field with nothing ahead shows "–".
 */
internal fun pointCells(obstacle: Ahead<Obstacle>?, fuel: Ahead<FuelStation>?, waypoint: WaypointAhead?, climb: ClimbAhead?): List<PointCell> = listOf(
    obstacle?.let(::cell) ?: PointCell("Gate · barrier · ford", "–", CellTone.EMPTY, short = "Obstacle"),
    fuel?.let(::fuelCell) ?: PointCell("Fuel", "–", CellTone.EMPTY),
    waypoint?.let(::cell) ?: PointCell("Waypoint", "–", CellTone.EMPTY, short = "Point"),
    climb.worthShowing()?.let(::cell) ?: PointCell("Climb ahead", "–", CellTone.EMPTY, short = "Climb"),
)

/** The one field of the compact panel: whatever comes first; with nothing ahead the climb. */
internal fun nextPoint(obstacle: Ahead<Obstacle>?, fuel: Ahead<FuelStation>?, waypoint: WaypointAhead?, climb: ClimbAhead?): PointCell =
    listOfNotNull(
        obstacle?.let { it.distanceM to cell(it) }, fuel?.let { it.distanceM to fuelCell(it) }, waypoint?.let { it.distanceM to cell(it) },
    ).minByOrNull { it.first }?.second ?: climb.worthShowing()?.let(::cell) ?: PointCell("No points ahead", "", CellTone.EMPTY)

/** Distance left, and done with its share ("74 km done · 19 %"). */
internal fun trackProgress(match: TrackMatch): Pair<String, String> =
    km(match.remainingM) to "${km(match.doneM)} done · ${(shareDone(match) * 100).roundToInt()} %"

private fun shareDone(match: TrackMatch): Float {
    val total = match.doneM + match.remainingM
    return if (total > 0) (match.doneM / total).toFloat().coerceIn(0f, 1f) else 0f
}

// ---------------------------------------------------------------- the panel

/** A block on the panel now: [color] behind it for a warning, [keep]: never left out for lack of room. */
internal class PanelItem(val block: PanelBlock, val keep: Boolean = false, val color: Color? = null, val content: @Composable () -> Unit)

/** How the panel is drawn: one below the other or side by side, and with how much detail. */
internal data class PanelForm(val column: Boolean, val extended: Boolean)

/**
 * What the panel shows now: the blocks switched on – and always, whatever is switched off, GPS problems (in place of
 * the speed), the way back to the track (in place of the curve), markers of modules (● REC). These and warnings of
 * modules (coolant too hot) are never left out for lack of room. Blocks of a track keep their
 * place while nothing is ahead, so the others don't jump.
 */
@Composable
internal fun panelItems(
    nav: NavState?, gps: GpsStatus, settings: Settings, tracks: TrackController, chips: List<StatusChip>, values: List<StatusChip>,
    screenUpDeg: () -> Float, form: PanelForm,
): List<PanelItem> = buildList {
    if (settings.showStatusLine || chips.isNotEmpty()) {
        add(PanelItem(PanelBlock.STATUS) { StatusBlock(gps, nav, chips, settings.showStatusLine, altitude = form.extended || !form.column) })
    }
    if (!gps.gpsOk || gps.justFound) {
        add(PanelItem(PanelBlock.SPEED, keep = true, color = if (gps.justFound) IvanColors.Good else IvanColors.Attention) { GpsBlock(gps) })
    } else if (settings.showSpeed && nav != null) add(PanelItem(PanelBlock.SPEED, keep = true) { SpeedBlock(nav) })
    if (values.isNotEmpty()) add(PanelItem(PanelBlock.MODULES, keep = values.any { it.warning }) { ValuesBlock(values, form.extended) })
    val match = nav?.match
    if (nav != null && match != null && tracks.activeKey != null) {
        if (match.offTrack && gps.gpsOk) {
            add(PanelItem(PanelBlock.CURVE, keep = true, color = OFF_TRACK) { OffTrackBlock(match, screenUpDeg, form) })
        } else if (settings.showCurve) add(PanelItem(PanelBlock.CURVE) { CurveBlock(nav, gps.gpsOk, form) })
        if (settings.showDistance) add(PanelItem(PanelBlock.DISTANCE) { DistanceBlock(match, form.extended) })
        // Far off the track they would read like distances from the rider
        if (settings.showPoints && showsTrackAhead(match)) add(PanelItem(PanelBlock.POINTS) { PointsBlock(nav, form.extended) })
        val profile = tracks.trackData?.elevation
        if (settings.elevationCard && profile != null) {
            add(PanelItem(PanelBlock.ELEVATION) { Box(PAD) { ElevationAhead(profile, match.alongM, tracks.activeReversed, Modifier.fillMaxWidth()) } })
        }
    }
}

private val OFF_TRACK = Color(0xFFC62828)
private val PAD = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)

/**
 * The blocks as one calm surface with thin lines between them. A column [fill]s the height it gets or ends with its last
 * block; a band takes the height of its rows, at most [maxBandRows]. What doesn't fit is left out from the end.
 */
@Composable
internal fun RidePanel(items: List<PanelItem>, form: PanelForm, fill: Boolean, maxBandRows: Int, modifier: Modifier = Modifier) {
    val ordered = if (form.column) items else items.sortedBy { PanelBlock.BAND.indexOf(it.block) }
    val line = MaterialTheme.colorScheme.outlineVariant
    // Where the blocks landed (index → place): warnings fill theirs, lines run between them
    var places by remember { mutableStateOf(emptyMap<Int, IntRect>()) }
    Layout(
        content = { for (item in ordered) key(item.block) { Box { item.content() } } },
        modifier = modifier.drawBehind {
            val stroke = 1.dp.toPx()
            for ((i, r) in places) {
                ordered.getOrNull(i)?.color?.let { drawRect(it, Offset(r.left.toFloat(), r.top.toFloat()), Size(r.width.toFloat(), r.height.toFloat())) }
                if (r.top > 0) drawLine(line, Offset(r.left.toFloat(), r.top.toFloat()), Offset(r.right.toFloat(), r.top.toFloat()), stroke)
                if (r.left > 0) drawLine(line, Offset(r.left.toFloat(), r.top.toFloat()), Offset(r.left.toFloat(), r.bottom.toFloat()), stroke)
            }
        },
    ) { measurables, c ->
        val width = c.maxWidth
        val keep = ordered.map { it.keep }
        val at = LinkedHashMap<Int, IntRect>()
        val boxes = HashMap<Int, Placeable>()
        var y = 0
        if (form.column) {
            val all = measurables.map { it.measure(Constraints.fixedWidth(width)) }
            for (i in fitColumn(all.map { it.height }, keep, c.maxHeight)) {
                boxes[i] = all[i]; at[i] = IntRect(0, y, width, y + all[i].height); y += all[i].height
            }
        } else {
            val widths = ordered.map { (if (form.extended) it.block.extendedDp else it.block.compactDp).dp.roundToPx() }
            for (row in fitBand(widths, keep, width, maxBandRows)) {
                val total = row.sumOf { widths[it] }
                var used = 0
                val edges = row.map { i -> (if (total == 0) width else { used += widths[i]; (used.toLong() * width / total).toInt() }) }
                var x = 0
                row.forEachIndexed { n, i -> boxes[i] = measurables[i].measure(Constraints.fixedWidth(edges[n] - x)); x = edges[n] }
                val height = row.maxOf { boxes.getValue(it).height }
                x = 0
                row.forEachIndexed { n, i -> at[i] = IntRect(x, y, edges[n], y + height); x = edges[n] }
                y += height
            }
        }
        layout(width, if (form.column && fill) c.maxHeight else minOf(y, c.maxHeight)) {
            for ((i, r) in at) boxes.getValue(i).let { it.place(r.left, r.top + (r.height - it.height) / 2) }
            if (places != at) places = at
        }
    }
}

// ---------------------------------------------------------------- the blocks

@Composable
private fun muted() = MaterialTheme.colorScheme.onSurfaceVariant

/** One line that shrinks where it doesn't fit. */
@Composable
private fun Shrinking(text: String, color: Color, max: TextUnit, min: TextUnit, modifier: Modifier = Modifier, style: TextStyle = TextStyle(fontWeight = FontWeight.Bold)) =
    Text(text, color = color, style = style, maxLines = 1, softWrap = false, modifier = modifier, autoSize = TextAutoSize.StepBased(minFontSize = min, maxFontSize = max))

/** Clock, battery, GPS altitude (the system's status bar is hidden) and the markers of modules; breaks between them. */
@Composable
private fun StatusBlock(gps: GpsStatus, nav: NavState?, chips: List<StatusChip>, line: Boolean, altitude: Boolean) {
    val style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
    // One height: the symbols come from another font and would make the line (and with it a band) higher
    val oneHeight = Modifier.height(with(LocalDensity.current) { 19.sp.toDp() }).wrapContentHeight(unbounded = true)
    FlowRow(Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (line) {
            Text(DateFormat.getTimeFormat(LocalContext.current).format(Date(gps.nowMs)), color = Color.White, style = style, modifier = oneHeight)
            val (battery, charging) = gps.battery
            battery?.let {
                Text("${if (charging) "⚡" else "🔋"}\u00A0$it\u00A0%", color = if (it <= 15 && !charging) IvanColors.Danger else Color.White, style = style, modifier = oneHeight)
            }
            if (altitude && gps.gpsOk) nav?.altitudeM?.let { Text("⛰\u00A0${it.roundToInt()}\u00A0m", color = Color.White, style = style, modifier = oneHeight) }
        }
        for (c in chips) Text(c.text, color = c.color, style = style, modifier = oneHeight)
    }
}

@Composable
private fun SpeedBlock(nav: NavState) {
    Row(PAD, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${(nav.speedMps * 3.6).roundToInt()}", color = Color.White, fontSize = 46.sp, lineHeight = 48.sp, style = MapNumber)
        Column(Modifier.padding(bottom = 6.dp)) {
            nav.surface?.takeIf { it != SurfaceClass.UNKNOWN }?.let { Shrinking(it.name.lowercase(), muted(), 13.sp, 7.sp, style = TextStyle()) }
            Shrinking(if (nav.fix.simulated) "km/h · SIM" else "km/h", muted(), 14.sp, 10.sp, style = TextStyle())
        }
    }
}

/**
 * The GPS problem in place of the speed: no permission / location off (tap opens the settings), searching, lost; after a
 * search "position found" for a few seconds.
 */
@Composable
internal fun GpsBlock(gps: GpsStatus) {
    val context = LocalContext.current
    val fixAction = gpsFixAction(gps)
    val problem = gpsProblem(gps)
    val on = IvanColors.Night
    Column(Modifier.fillMaxWidth().then(if (fixAction != null) Modifier.clickable { runCatching { fixAction(context) } } else Modifier).then(PAD)) {
        Text("GPS", color = on, fontSize = 28.sp, lineHeight = 30.sp, style = MapNumber)
        val text = when {
            gps.justFound -> "position found"
            problem != null -> problem
            gps.lost -> "lost"
            else -> "searching …"
        }
        Shrinking(text, on, 14.sp, 10.sp)
        if (!gps.justFound && problem == null) SearchProgress(gps.search, lost = gps.lost)
    }
}

/**
 * Below "searching …"/"lost", once satellites are found: "x of 4 ready" where the device reports orbit data,
 * else signal bars and how many satellites are found; the weak-signal hint only when it is weak.
 */
@Composable
private fun SearchProgress(v: GpsSearchView, lost: Boolean) {
    if (v.found == 0) return
    val on = IvanColors.Night
    val off = IvanColors.Night.copy(alpha = 0.22f)
    Column(Modifier.padding(top = 4.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val ready = v.ready
        if (!lost && ready != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(GpsSearch.NEEDED) { i ->
                    Box(Modifier.weight(1f).height(7.dp).background(if (i < ready) on else off, RoundedCornerShape(4.dp)))
                }
            }
            Text("$ready of ${GpsSearch.NEEDED} ready", color = on, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.semantics { contentDescription = "Signal ${v.bars} of 4" },
                ) {
                    repeat(4) { i -> Box(Modifier.width(5.dp).height((6 + i * 4).dp).background(if (i < v.bars) on else off, RoundedCornerShape(1.dp))) }
                }
                // One line: the short form on narrow panels
                BoxWithConstraints(Modifier.weight(1f)) {
                    val style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    val full = satellitesFound(v.found, short = false)
                    val fits = fitsOneLine(full, style, constraints.maxWidth)
                    Text(if (fits) full else satellitesFound(v.found, short = true), color = on, style = style, maxLines = 1, softWrap = false)
                }
            }
        }
        if (v.weak) Text("weak signal – clear view of the sky?", color = on, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Values of modules (engine data) – all that are switched on; extended with their names. A value never breaks. */
@Composable
private fun ValuesBlock(values: List<StatusChip>, extended: Boolean) {
    if (extended) {
        Column(PAD.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in values.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (v in row) Column(Modifier.weight(1f)) {
                    v.name?.let { Shrinking(it, muted(), 13.sp, 9.sp, style = TextStyle()) }
                    Shrinking(v.value ?: v.text, v.color, 18.sp, 11.sp, style = MapNumber)
                }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    } else Column(PAD.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val style = TextStyle(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
        for (row in values.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in row) Shrinking(v.text, v.color, 16.sp, 9.sp, Modifier.weight(1f), style)
        }
    }
}

/** A picture with a number and a label: below each other in the compact column, else beside each other. */
@Composable
private fun Figure(form: PanelForm, value: String, label: String, labelColor: Color, picture: @Composable (Modifier) -> Unit) {
    val text = @Composable { m: Modifier ->
        Column(m) {
            Shrinking(value, Color.White, if (form.extended && form.column) 40.sp else 30.sp, 12.sp, style = MapNumber)
            Shrinking(label, labelColor, if (form.extended) 17.sp else 15.sp, 10.sp)
        }
    }
    if (form.column && !form.extended) Column(PAD.fillMaxWidth()) { picture(Modifier.size(60.dp)); text(Modifier) }
    else Row(PAD.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        picture(Modifier.size(if (form.extended) 76.dp else 60.dp))
        text(Modifier.weight(1f))
    }
}

@Composable
private fun CurveBlock(nav: NavState, gpsOk: Boolean, form: PanelForm) {
    val next = nav.nextCurve.takeIf { gpsOk }
    if (next != null) {
        val color = curveColor(next.curve)
        Figure(form, curveDistance(next.distanceM), curveText(next.curve), color) { CurveShape(next.curve, color, it) }
    } else {
        // As high as with a curve, so the blocks below (and the map above or below a band) stay where they are
        val color = muted()
        Figure(form, "–", if (gpsOk) "no sharp curve" else "waiting for GPS", color) { DirectionArrow({ 0f }, color.copy(alpha = 0.5f), it.padding(12.dp)) }
    }
}

/** The way back: arrow to the track, relative to the screen (track-up = travel direction). */
@Composable
private fun OffTrackBlock(match: TrackMatch, screenUpDeg: () -> Float, form: PanelForm) =
    Figure(form, distance(match.distanceToTrackM), "off track", Color.White) {
        DirectionArrow({ (match.bearingToTrackDeg - screenUpDeg()).toFloat() }, Color.White, it)
    }

@Composable
private fun DistanceBlock(match: TrackMatch, extended: Boolean) {
    val (left, done) = trackProgress(match)
    Column(PAD.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(left, color = Color.White, fontSize = 27.sp, lineHeight = 30.sp, style = MapNumber, maxLines = 1, softWrap = false)
            // Compact has no room for it; the line to the track on the map shows it
            val beside = if (extended && !match.offTrack && match.distanceToTrackM >= 20) "left · ${distance(match.distanceToTrackM)} off" else "left"
            Shrinking(beside, muted(), 14.sp, 9.sp, Modifier.padding(bottom = 3.dp), TextStyle())
            // Takes the room that is left; only the share where both don't fit, or nothing
            if (extended) BoxWithConstraints(Modifier.weight(1f).padding(bottom = 3.dp)) {
                val style = TextStyle(fontSize = 13.sp)
                val share = done.substringAfter(" · ")
                val text = if (fitsOneLine(done, style, constraints.maxWidth)) done else if (fitsOneLine(share, style, constraints.maxWidth)) share else ""
                Text(
                    text, color = muted(), style = style,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(5.dp).background(IvanColors.Raised, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(shareDone(match)).height(5.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)))
        }
    }
}

/** What comes next on the track: the nearest in one line, extended all four kinds. */
@Composable
private fun PointsBlock(nav: NavState, extended: Boolean) {
    if (extended) Column(PAD.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in pointCells(nav.nextObstacle, nav.nextFuel, nav.nextWaypoint, nav.climb).chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (c in row) Column(Modifier.weight(1f)) {
                    PointLabel(c, Modifier)
                    Shrinking(c.value, if (c.tone == CellTone.EMPTY) muted() else Color.White, 20.sp, 8.sp, style = MapNumber)
                }
            }
        }
    } else {
        val c = nextPoint(nav.nextObstacle, nav.nextFuel, nav.nextWaypoint, nav.climb)
        BoxWithConstraints(PAD.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // The name is shortened, never the distance; only a long climb gets smaller
                PointLabel(c, Modifier.weight(1f))
                Shrinking(c.value, Color.White, 17.sp, 8.sp, Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * 0.62f), MapNumber)
            }
        }
    }
}

@Composable
private fun PointLabel(c: PointCell, modifier: Modifier) {
    val color = when (c.tone) {
        CellTone.GATE -> IvanColors.Warn
        CellTone.BARRIER -> IvanColors.Danger
        CellTone.FORD -> Color(0xFF7FB8FF)
        CellTone.NORMAL, CellTone.EMPTY -> muted()
    }
    BoxWithConstraints(modifier) {
        val style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val label = if (c.short == c.label || fitsOneLine(c.label, style, constraints.maxWidth)) c.label else c.short
        Text(label, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
