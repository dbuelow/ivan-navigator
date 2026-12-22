package app.ivan.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.core.nav.Ahead
import app.ivan.core.nav.ClimbAhead
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.NavState
import app.ivan.core.nav.Obstacle
import app.ivan.core.nav.ObstacleKind
import app.ivan.core.nav.TrackMatch
import app.ivan.core.nav.WaypointAhead
import app.ivan.map.TracksLayer
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanColors
import app.ivan.module.ui.km
import app.ivan.settings.Settings
import app.ivan.ui.CurveShape
import app.ivan.ui.DirectionArrow
import app.ivan.ui.ElevationCard
import app.ivan.ui.MapNumber
import app.ivan.ui.StatusLine
import app.ivan.ui.curveColor
import app.ivan.ui.curveDistance
import app.ivan.ui.curveText
import app.ivan.ui.distance
import app.ivan.ui.mapCard
import app.ivan.ui.showsTrackAhead
import kotlin.math.roundToInt

// ---------------------------------------------------------------- layout (pure, unit-tested)

/** Where the guide sits in the split riding view. */
internal enum class GuideSide { START, TOP }

/** The split: the guide's side and its share of the window ([sizeDp] = its width at the start, its height on top). */
internal data class SplitLayout(val side: GuideSide, val sizeDp: Float)

/** Share of the window the guide takes (the map keeps the rest). */
internal const val GUIDE_SHARE = 0.4f

/**
 * Split riding view: in landscape the guide on the left, in portrait above the map – only while a track is followed
 * (without one it would have nothing to show: then the map fills the screen). Null = full map.
 */
internal fun splitLayout(widthDp: Float, heightDp: Float, on: Boolean, following: Boolean): SplitLayout? = when {
    !on || !following || widthDp <= 0f || heightDp <= 0f -> null
    widthDp > heightDp -> SplitLayout(GuideSide.START, widthDp * GUIDE_SHARE)
    else -> SplitLayout(GuideSide.TOP, heightDp * GUIDE_SHARE)
}

/** How a guide field is coloured: its kind, or empty (nothing of it ahead). */
internal enum class CellTone { NORMAL, GATE, BARRIER, FORD, EMPTY }

/** One of the four fields of the guide: what (label) and how far (value). */
internal data class GuideCell(
    val label: String, val value: String, val tone: CellTone,
    /** Used where [label] doesn't fit. */
    val short: String = label,
)

/**
 * The four guide fields, always in the same places (found at a glance): next gate/barrier/ford, fuel, waypoint,
 * climb ahead. A field with nothing ahead shows "–".
 */
internal fun guideCells(obstacle: Ahead<Obstacle>?, fuel: Ahead<FuelStation>?, waypoint: WaypointAhead?, climb: ClimbAhead?): List<GuideCell> = listOf(
    obstacle?.let { o ->
        when (o.item.kind) {
            ObstacleKind.GATE -> GuideCell(o.item.label, distance(o.distanceM), CellTone.GATE)
            ObstacleKind.BARRIER -> GuideCell(o.item.label, distance(o.distanceM), CellTone.BARRIER)
            ObstacleKind.FORD -> GuideCell("Ford", distance(o.distanceM), CellTone.FORD)
        }
    } ?: GuideCell("Gate · barrier · ford", "–", CellTone.EMPTY, short = "Obstacle"),
    fuel?.let { f ->
        GuideCell(if (f.offsetM >= 100) "Fuel (+${km(f.offsetM)})" else "Fuel", km(f.distanceM), CellTone.NORMAL)
    } ?: GuideCell("Fuel", "–", CellTone.EMPTY),
    waypoint?.let { w -> GuideCell(TracksLayer.cleanName(w.waypoint.name).ifEmpty { "Waypoint" }, km(w.distanceM), CellTone.NORMAL) }
        ?: GuideCell("Waypoint", "–", CellTone.EMPTY),
    climb?.takeIf { it.upM >= 10 || it.downM >= 10 }?.let { c ->
        GuideCell("Climb ahead", "↑${c.upM.roundToInt()} ↓${c.downM.roundToInt()} m", CellTone.NORMAL, short = "Climb")
    } ?: GuideCell("Climb ahead", "–", CellTone.EMPTY, short = "Climb"),
)

/** Progress line of the guide: distance left, and done with its share ("74 km done · 19 %"). */
internal fun guideProgress(match: TrackMatch): Pair<String, String> {
    val total = match.doneM + match.remainingM
    val pct = if (total > 0) (match.doneM / total * 100).roundToInt().coerceIn(0, 100) else 0
    return km(match.remainingM) to "${km(match.doneM)} done · $pct %"
}

/** How much of the progress card is shown: with its bar (and elevation profile), only the line, or not at all. */
internal enum class ProgressFit { FULL, LINE, NONE }

/** What the one-column guide shows below the main card: [cellRows] rows of fields and the progress card. */
internal data class GuideFit(val cellRows: Int, val progress: ProgressFit)

/**
 * Fits the one-column guide into [heightPx]: the main card (curve, way back to the track) keeps at least
 * [mainMinPx]. Where the guide is too low for everything, first the progress bar goes, then the second row of
 * fields, then the progress card. Heights as measured on the device ([headerPx] 0 = no header, [rowPx] empty = no
 * fields, [progressFullPx] 0 = no progress card) – so text size and screen do not matter.
 */
internal fun guideFit(
    heightPx: Int, gapPx: Int, mainMinPx: Int, headerPx: Int, rowPx: List<Int>, progressFullPx: Int, progressLinePx: Int,
): GuideFit {
    val rows = rowPx.size
    val hasProgress = progressFullPx > 0
    val options = buildList {
        add(GuideFit(rows, ProgressFit.FULL))
        add(GuideFit(rows, ProgressFit.LINE))
        if (rows > 1) add(GuideFit(1, ProgressFit.LINE))
        add(GuideFit(minOf(rows, 1), ProgressFit.NONE))
    }.map { if (hasProgress) it else it.copy(progress = ProgressFit.NONE) }.distinct()
    fun used(f: GuideFit): Int {
        val progress = when (f.progress) { ProgressFit.FULL -> progressFullPx; ProgressFit.LINE -> progressLinePx; ProgressFit.NONE -> 0 }
        val items = listOf(headerPx, progress).count { it > 0 } + f.cellRows
        return headerPx + rowPx.take(f.cellRows).sum() + progress + items * gapPx
    }
    return options.firstOrNull { heightPx - used(it) >= mainMinPx } ?: options.last()
}

/** The main card never gets less than this in the one-column guide. */
private val GUIDE_MAIN_MIN = 72.dp

// ---------------------------------------------------------------- the guide

/**
 * The guide of the split riding view: speed and status line on top, the next curve (or the way back to the track)
 * large, the four fields ahead, distance left with the elevation profile. Tall (landscape, on the left): one column;
 * wide (portrait, above the map): two columns.
 */
@Composable
internal fun RideGuide(
    nav: NavState?, gps: GpsStatus, settings: Settings, tracks: TrackController, chips: List<StatusChip>,
    screenUpDeg: () -> Float, modifier: Modifier,
) {
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surface).padding(10.dp)) {
        // Two columns only where each still holds the curve and the fields (X72 portrait: 540 dp)
        val wide = maxWidth >= 500.dp && maxWidth > maxHeight * 1.15f
        // Low guides (phones in portrait): smaller curve and numbers so all rows fit
        val low = !wide && maxHeight < 400.dp
        val big = if (low || (if (wide) maxWidth / 2 else maxWidth) < 300.dp) 34.sp else 46.sp
        // Short guides (phones in landscape): no room for the elevation profile
        val tall = maxHeight >= if (wide) 340.dp else 480.dp
        val match = nav?.match
        val headerShown = guideHeaderShown(gps, settings, chips)
        val header = @Composable { GuideHeader(nav, gps, settings, chips, stacked = wide) }
        val main = @Composable { m: Modifier -> GuideMain(nav, gps, screenUpDeg, big, headings = !low, m) }
        val cellRows = if (nav != null && match != null && showsTrackAhead(match)) {
            guideCells(nav.nextObstacle, nav.nextFuel, nav.nextWaypoint, nav.climb).chunked(2)
        } else emptyList()
        val progress: (@Composable (Boolean) -> Unit)? = match?.let { m ->
            { bar ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GuideProgress(m, bar)
                    val prof = tracks.trackData?.elevation
                    if (bar && settings.elevationCard && prof != null && tall) {
                        ElevationCard(prof, m.alongM, tracks.activeReversed, Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val gap = Arrangement.spacedBy(8.dp)
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) { if (headerShown) header(); main(Modifier.weight(1f)) }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) {
                    for (row in cellRows) GuideCellRow(row)
                    Spacer(Modifier.weight(1f))
                    progress?.invoke(true)
                }
            }
        } else {
            FittedGuide(
                header = if (headerShown) header else null,
                main = { main(Modifier.fillMaxSize()) },
                rows = cellRows.map { row -> @Composable { GuideCellRow(row) } },
                progress = progress,
            )
        }
    }
}

/**
 * The one-column guide: header, the main card, the rows of fields and the progress card – measured first, then
 * fitted by [guideFit] so the main card always keeps its room.
 */
@Composable
private fun FittedGuide(
    header: (@Composable () -> Unit)?, main: @Composable () -> Unit,
    rows: List<@Composable () -> Unit>, progress: (@Composable (Boolean) -> Unit)?,
) {
    SubcomposeLayout(Modifier.fillMaxSize()) { c ->
        val width = c.maxWidth
        val loose = Constraints(minWidth = width, maxWidth = width)
        fun measure(id: String, content: @Composable () -> Unit) = subcompose(id, content).map { it.measure(loose) }
        fun List<Placeable>.height() = sumOf { it.height }
        val head = header?.let { measure("header", it) }.orEmpty()
        val rowItems = rows.mapIndexed { i, r -> measure("row$i", r) }
        val full = progress?.let { p -> measure("progressFull") { p(true) } }.orEmpty()
        val line = progress?.let { p -> measure("progressLine") { p(false) } }.orEmpty()
        val gap = 8.dp.roundToPx()
        val fit = guideFit(
            c.maxHeight, gap, GUIDE_MAIN_MIN.roundToPx(), head.height(), rowItems.map { it.height() }, full.height(), line.height(),
        )
        val below = buildList {
            addAll(rowItems.take(fit.cellRows))
            when (fit.progress) { ProgressFit.FULL -> add(full); ProgressFit.LINE -> add(line); ProgressFit.NONE -> Unit }
        }
        val headH = if (head.isEmpty()) 0 else head.height() + gap
        val belowH = below.sumOf { it.height() + gap }
        val mainH = (c.maxHeight - headH - belowH).coerceAtLeast(0)
        val mainItems = subcompose("main", main).map { it.measure(Constraints.fixed(width, mainH)) }
        layout(width, c.maxHeight) {
            var y = 0
            if (head.isNotEmpty()) { head.forEach { it.placeRelative(0, y) }; y += headH }
            mainItems.forEach { it.placeRelative(0, y) }
            y += mainH + gap
            for (item in below) { item.forEach { it.placeRelative(0, y) }; y += item.height() + gap }
        }
    }
}

private fun guideHeaderShown(gps: GpsStatus, settings: Settings, chips: List<StatusChip>) =
    settings.showSpeed || !gps.gpsOk || gps.justFound || settings.showStatusLine || chips.isNotEmpty()

/**
 * Speed (option) or the GPS pill (always while there is a problem, and "position found"), status line (option)
 * and module markers – one row, or two when [stacked] (half as wide, room below).
 * In one row the status line stays on one line (its text shrinks) and leaves the pill at least [PILL_SHARE] of the row; the pill shrinks its text, then takes its short form.
 */
@Composable
private fun GuideHeader(nav: NavState?, gps: GpsStatus, settings: Settings, chips: List<StatusChip>, stacked: Boolean) {
    val showStatus = settings.showStatusLine || chips.isNotEmpty()
    val speed = settings.showSpeed && gps.gpsOk && !gps.justFound && nav != null
    val pill = !gps.gpsOk || gps.justFound
    val status = @Composable { m: Modifier ->
        StatusLine(
            gps.nowMs, gps.battery.first, gps.battery.second, if (gps.gpsOk) nav?.altitudeM else null,
            m, chips = chips, chipsOnly = !settings.showStatusLine, oneLine = true,
        )
    }
    val below = stacked && showStatus && (speed || pill)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val statusMax = if (pill) maxWidth * (1 - PILL_SHARE) else maxWidth
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    pill -> Box(Modifier.weight(1f)) { GpsPill(gps) }
                    speed -> {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("${(nav.speedMps * 3.6).roundToInt()}", color = Color.White, fontSize = 40.sp, style = MapNumber)
                            Text(
                                if (nav.fix.simulated) " km/h · SIM" else " km/h", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    else -> Spacer(Modifier.weight(1f))
                }
                if (showStatus && !below) status(Modifier.widthIn(max = statusMax))
            }
        }
        if (below) status(Modifier)
    }
}

/** Share of the header row kept for the GPS pill beside the status line. */
private const val PILL_SHARE = 0.4f

/** Yellow: the GPS problem (a tap opens the settings where that helps); green: "position found". One line. */
@Composable
private fun GpsPill(gps: GpsStatus) {
    val context = LocalContext.current
    val action = gpsFixAction(gps)
    val padH = 12.dp
    BoxWithConstraints {
        val style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val full = gpsPillText(gps)
        val room = constraints.maxWidth - with(LocalDensity.current) { (padH * 2).roundToPx() }
        val text = if (fitsOneLine(full, style, room)) full else gpsPillShort(gps)
        Text(
            text, color = IvanColors.Night, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 18.sp),
            modifier = Modifier.background(if (gps.justFound) IvanColors.Good else IvanColors.Attention, RoundedCornerShape(12.dp))
                .then(if (action != null) Modifier.clickable { runCatching { action(context) } } else Modifier)
                .padding(horizontal = padH, vertical = 8.dp),
        )
    }
}

/**
 * The large part: the way back to the track while off it, else the next curve. [headings]: room for the small title
 * line. Where the card is low (phones in portrait), the label goes beside the number and the shape shrinks to fit.
 */
@Composable
private fun GuideMain(nav: NavState?, gps: GpsStatus, screenUpDeg: () -> Float, big: TextUnit, headings: Boolean, modifier: Modifier) {
    val match = nav?.match
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val box = Modifier.fillMaxSize()
        val oneLine = maxHeight < GUIDE_TWO_LINES
        val shape = minOf(guideShapeSize(big), maxHeight - 16.dp).coerceAtLeast(36.dp)
        when {
            match == null || !gps.gpsOk -> Box(box.mapCard(radius = 20.dp), contentAlignment = Alignment.Center) {
                Text(if (!gps.gpsOk) "Waiting for GPS" else "Waiting for the track", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 18.sp)
            }
            match.offTrack -> Row(
                box.mapCard(Color(0xF0C62828), radius = 20.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Arrow to the track, relative to the screen orientation (track-up = travel direction)
                DirectionArrow({ (match.bearingToTrackDeg - screenUpDeg()).toFloat() }, Color.White, Modifier.size(shape))
                GuideFigure(
                    if (headings && !oneLine) "OFF TRACK" else null, Color.White, distance(match.distanceToTrackM),
                    "to the track", Color.White, big, oneLine,
                )
            }
            else -> {
                val next = nav.nextCurve
                Row(
                    box.mapCard(radius = 20.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (next != null) {
                        val color = curveColor(next.curve)
                        CurveShape(next.curve, color, Modifier.size(shape), stroke = if (shape < 60.dp) 7.dp else 11.dp)
                        GuideFigure(
                            if (headings && !oneLine) "NEXT CURVE" else null, MaterialTheme.colorScheme.onSurfaceVariant,
                            curveDistance(next.distanceM), curveText(next.curve), color, big, oneLine,
                        )
                    } else {
                        Text("No sharp curve ahead", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 18.sp)
                    }
                }
            }
        }
    }
}

/** Below this card height the label sits beside the number instead of under it. */
private val GUIDE_TWO_LINES = 92.dp

/** Optional heading, the big number and its label – under the number, or beside it when [oneLine]. */
@Composable
private fun GuideFigure(heading: String?, headingColor: Color, value: String, label: String, labelColor: Color, big: TextUnit, oneLine: Boolean) {
    val number = @Composable { m: Modifier ->
        Text(
            value, color = Color.White, style = MapNumber, maxLines = 1, softWrap = false, modifier = m,
            autoSize = TextAutoSize.StepBased(minFontSize = 22.sp, maxFontSize = big),
        )
    }
    val text = @Composable { m: Modifier ->
        Text(
            label, color = labelColor, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = m,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 17.sp),
        )
    }
    if (oneLine) BoxWithConstraints {
        val room = constraints.maxWidth - with(LocalDensity.current) { 12.dp.roundToPx() }
        val measurer = rememberTextMeasurer()
        val beside = remember(value, label, room, big) {
            fun width(t: String, style: TextStyle) = measurer.measure(t, style, maxLines = 1, softWrap = false).size.width
            width(value, MapNumber.copy(fontSize = big)) + width(label, TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold)) <= room
        }
        // Narrow as well (phone in landscape): a small number with the label under it
        if (!beside) Column {
            Text(value, color = Color.White, style = MapNumber, fontSize = 22.sp, lineHeight = 24.sp, maxLines = 1, softWrap = false)
            Text(
                label, color = labelColor, fontWeight = FontWeight.Bold, lineHeight = 16.sp, maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 13.sp),
            )
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            number(Modifier)
            text(Modifier.weight(1f, fill = false))
        }
    } else {
        Column {
            if (heading != null) Text(heading, color = headingColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            number(Modifier)
            text(Modifier)
        }
    }
}

private fun guideShapeSize(big: TextUnit): Dp = if (big.value < 40f) 76.dp else 120.dp

@Composable
private fun GuideCellRow(row: List<GuideCell>) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in row) GuideCellView(c, Modifier.weight(1f))
    }
}

@Composable
private fun GuideCellView(c: GuideCell, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val labelColor = when (c.tone) {
        CellTone.GATE -> IvanColors.Warn
        CellTone.BARRIER -> IvanColors.Danger
        CellTone.FORD -> Color(0xFF7FB8FF)
        CellTone.NORMAL, CellTone.EMPTY -> muted
    }
    Column(modifier.mapCard().padding(horizontal = 12.dp, vertical = 6.dp)) {
        BoxWithConstraints {
            val style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold)
            val label = if (c.short == c.label || fitsOneLine(c.label, style, constraints.maxWidth)) c.label else c.short
            Text(label, color = labelColor, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // Long values (climb up and down) shrink instead of being cut
        Text(
            c.value, color = if (c.tone == CellTone.EMPTY) muted else Color.White, style = MapNumber, maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 22.sp),
        )
    }
}

/** Distance left and done; [bar]: with the progress bar (left out where the guide is low). */
@Composable
private fun GuideProgress(match: TrackMatch, bar: Boolean) {
    val (left, done) = guideProgress(match)
    val total = match.doneM + match.remainingM
    val share = if (total > 0) (match.doneM / total).toFloat().coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().mapCard().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(left, color = Color.White, fontSize = 22.sp, style = MapNumber, maxLines = 1)
            Text(" left", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(bottom = 2.dp))
            // Takes the room that is left; only the share where both don't fit
            BoxWithConstraints(Modifier.weight(1f).padding(start = 8.dp, bottom = 2.dp)) {
                val style = TextStyle(fontSize = 13.sp)
                Text(
                    if (fitsOneLine(done, style, constraints.maxWidth)) done else done.substringAfter(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (bar) Box(Modifier.fillMaxWidth().height(5.dp).background(IvanColors.Raised, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(share).height(5.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)))
        }
    }
}
