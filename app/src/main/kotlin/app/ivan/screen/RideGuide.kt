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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import app.ivan.settings.Settings
import app.ivan.ui.CurveShape
import app.ivan.ui.DirectionArrow
import app.ivan.ui.ElevationCard
import app.ivan.ui.IvanColors
import app.ivan.ui.MapNumber
import app.ivan.ui.StatusLine
import app.ivan.ui.curveColor
import app.ivan.ui.curveDistance
import app.ivan.ui.curveText
import app.ivan.ui.distance
import app.ivan.ui.km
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
internal data class GuideCell(val label: String, val value: String, val tone: CellTone)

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
    } ?: GuideCell("Gate · barrier · ford", "–", CellTone.EMPTY),
    fuel?.let { f ->
        GuideCell(if (f.offsetM >= 100) "Fuel (+${km(f.offsetM)})" else "Fuel", km(f.distanceM), CellTone.NORMAL)
    } ?: GuideCell("Fuel", "–", CellTone.EMPTY),
    waypoint?.let { w -> GuideCell(TracksLayer.cleanName(w.waypoint.name).ifEmpty { "Waypoint" }, km(w.distanceM), CellTone.NORMAL) }
        ?: GuideCell("Waypoint", "–", CellTone.EMPTY),
    climb?.takeIf { it.upM >= 10 || it.downM >= 10 }?.let { c ->
        GuideCell("Climb ahead", "↑${c.upM.roundToInt()} ↓${c.downM.roundToInt()} m", CellTone.NORMAL)
    } ?: GuideCell("Climb ahead", "–", CellTone.EMPTY),
)

/** Progress line of the guide: distance left, and done with its share ("74 km done · 19 %"). */
internal fun guideProgress(match: TrackMatch): Pair<String, String> {
    val total = match.doneM + match.remainingM
    val pct = if (total > 0) (match.doneM / total * 100).roundToInt().coerceIn(0, 100) else 0
    return km(match.remainingM) to "${km(match.doneM)} done · $pct %"
}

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
        val header = @Composable { GuideHeader(nav, gps, settings, chips) }
        val main = @Composable { m: Modifier -> GuideMain(nav, gps, screenUpDeg, big, headings = !low, m) }
        val cells = @Composable { if (match != null && showsTrackAhead(match)) GuideCells(nav) }
        val progress = @Composable {
            if (match != null) {
                GuideProgress(match)
                val prof = tracks.trackData?.elevation
                if (settings.elevationCard && prof != null && tall) {
                    ElevationCard(prof, match.alongM, tracks.activeReversed, Modifier.fillMaxWidth())
                }
            }
        }
        val gap = Arrangement.spacedBy(8.dp)
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) { header(); main(Modifier.weight(1f)) }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) { cells(); Spacer(Modifier.weight(1f)); progress() }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = gap) { header(); main(Modifier.weight(1f)); cells(); progress() }
        }
    }
}

/** Speed (option) or the GPS problem (always), status line (option) and module markers. */
@Composable
private fun GuideHeader(nav: NavState?, gps: GpsStatus, settings: Settings, chips: List<StatusChip>) {
    val context = LocalContext.current
    val showSpeed = settings.showSpeed || !gps.gpsOk || gps.justFound
    val showStatus = settings.showStatusLine || chips.isNotEmpty()
    if (!showSpeed && !showStatus) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showSpeed) {
            if (gps.justFound) {
                Text(
                    "GPS position found", color = IvanColors.Night, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(IvanColors.Trail, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                )
            } else if (gps.gpsOk && nav != null) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${(nav.speedMps * 3.6).roundToInt()}", color = Color.White, fontSize = 40.sp, style = MapNumber)
                    Text(
                        if (nav.fix.simulated) " km/h · SIM" else " km/h", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            } else {
                val action = gpsFixAction(gps)
                Text(
                    "GPS ${gpsProblem(gps)}", color = IvanColors.Night, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(IvanColors.Attention, RoundedCornerShape(12.dp))
                        .then(if (action != null) Modifier.clickable { runCatching { action(context) } } else Modifier)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (showStatus) StatusLine(
            gps.nowMs, gps.battery.first, gps.battery.second, if (gps.gpsOk) nav?.fix?.altitudeM else null,
            chips = chips, chipsOnly = !settings.showStatusLine,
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
                box.mapCard(Color(0xF0C62828), radius = 20.dp).padding(horizontal = 16.dp, vertical = 8.dp),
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
                    box.mapCard(radius = 20.dp).padding(horizontal = 16.dp, vertical = 8.dp),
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
    if (oneLine) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
private fun GuideCells(nav: NavState) {
    val cells = guideCells(nav.nextObstacle, nav.nextFuel, nav.nextWaypoint, nav.climb)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in cells.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in row) GuideCellView(c, Modifier.weight(1f))
            }
        }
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
        Text(c.label, color = labelColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // Long values (climb up and down) shrink instead of being cut
        Text(
            c.value, color = if (c.tone == CellTone.EMPTY) muted else Color.White, style = MapNumber, maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 22.sp),
        )
    }
}

@Composable
private fun GuideProgress(match: TrackMatch) {
    val (left, done) = guideProgress(match)
    val total = match.doneM + match.remainingM
    val share = if (total > 0) (match.doneM / total).toFloat().coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().mapCard().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(left, color = Color.White, fontSize = 22.sp, style = MapNumber, maxLines = 1)
            Text(" left", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(bottom = 2.dp))
            // Takes the room that is left; shortened rather than pushing "left" out
            Text(
                done, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 8.dp, bottom = 2.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(5.dp).background(IvanColors.Raised, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(share).height(5.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)))
        }
    }
}
