package app.ivan.map

import android.util.Log
import androidx.compose.ui.graphics.toArgb
import app.ivan.ui.IvanColors
import app.ivan.module.MapFrame
import app.ivan.module.MapOverlay
import app.ivan.core.GeoPoint
import app.ivan.core.distanceMeters
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.Obstacle
import app.ivan.core.nav.ObstacleKind
import app.ivan.core.nav.SurfaceClass
import app.ivan.core.nav.SurfaceRun
import app.ivan.core.nav.poseAt
import app.ivan.core.nav.simplifyIndices
import org.mapsforge.core.graphics.Align
import org.mapsforge.core.graphics.Canvas
import org.mapsforge.core.graphics.Cap
import org.mapsforge.core.graphics.FontFamily
import org.mapsforge.core.graphics.FontStyle
import org.mapsforge.core.graphics.Join
import org.mapsforge.core.graphics.Paint
import org.mapsforge.core.graphics.Path
import org.mapsforge.core.graphics.Style
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Point
import org.mapsforge.core.model.Rotation
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.Layer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Draws all GPX content in one layer (below the map labels):
 * - visible tracks, simplified per zoom level and clipped to the screen
 * - the active track: ridden part dimmed, optionally colored by surface, direction arrows,
 *   km markers every 10 km, obstacle markers (gate/barrier/ford)
 * - waypoints with names at higher zoom (tap for details)
 * - while off track: red dashed line from the own position to the nearest track point
 * Texts are drawn upright even when the map is rotated (track-up).
 * Allocation-free per frame (paints and coordinate buffers are reused) – important on weak tablets.
 */
class TracksLayer(private val density: Float) : Layer() {

    class Item(val key: String, val track: Track, val color: Int)

    private class Prepared(val item: Item) {
        val n = item.track.points.size
        val mx = DoubleArray(n) { mercX(item.track.points[it].lon) }
        val my = DoubleArray(n) { mercY(item.track.points[it].lat) }
        // Bounding box in Mercator units – tracks completely off screen are skipped per frame
        val minX = mx.min(); val maxX = mx.max(); val minY = my.min(); val maxY = my.max()
        fun visible(size: Double, ox: Double, oy: Double, w: Float, h: Float) =
            maxX * size - ox >= -MARGIN && minX * size - ox <= w + MARGIN && maxY * size - oy >= -MARGIN && minY * size - oy <= h + MARGIN
        private val simplified = HashMap<Int, IntArray>()
        fun indices(zoom: Int): IntArray {
            val tol = when {
                zoom <= 8 -> 300.0
                zoom <= 10 -> 80.0
                zoom <= 12 -> 20.0
                zoom <= 14 -> 5.0
                else -> 0.0
            }
            return simplified.getOrPut(tol.toInt()) { simplifyIndices(item.track.points, tol) }
        }
    }

    private class Mark(val mx: Double, val my: Double, val label: String, val waypoint: Waypoint? = null, val kind: ObstacleKind? = null)

    @Volatile private var tracks: List<Prepared> = emptyList()
    @Volatile private var active: Prepared? = null
    @Volatile private var activeReversed = false
    @Volatile private var activeAlong: Double? = null
    @Volatile private var kmMarks: List<Mark> = emptyList()
    @Volatile private var waypoints: List<Mark> = emptyList()
    @Volatile private var obstacles: List<Mark> = emptyList()
    @Volatile private var surfaceRuns: List<SurfaceRun>? = null
    @Volatile private var offTrackLine: DoubleArray? = null // mx0, my0, mx1, my1
    /** Ends of the shown off-track line (lat0, lon0, lat1, lon1) – to skip redraws for tiny moves. */
    private var offTrackEnds: DoubleArray? = null
    @Volatile private var pin: DoubleArray? = null // long-press marker
    @Volatile private var overlays: List<MapOverlay> = emptyList() // drawn by modules

    /** Tap on a waypoint → details; other short taps → [onMapTap]; long press anywhere → location info. */
    var onWaypointTap: ((Waypoint) -> Unit)? = null
    var onLongPressAt: ((LatLong) -> Unit)? = null
    var onMapTap: (() -> Unit)? = null

    private val gf = AndroidGraphicFactory.INSTANCE
    private val frame = MapFrame(gf, density)

    // Reused paints (draw runs on one thread)
    private val casing = stroke(CASING, 9f)
    private val line = stroke(0, 5f)
    private val casingActive = stroke(CASING, 12f)
    private val lineActive = stroke(0, 8f)
    private val done = stroke(DONE, 6f)
    private val arrowOutline = stroke(0xFF4A0072.toInt(), 5.5f)
    private val arrow = stroke(CASING, 3f)
    private val offTrack = stroke(OFF_TRACK, 4f).apply { setDashPathEffect(floatArrayOf(dp(10f), dp(7f))) }
    private val dotFill = fill(WAYPOINT)
    private val dotStroke = stroke(CASING, 1.5f)
    private val markFill = fill(CASING)
    private val markStroke = stroke(0, 2.5f)
    private val halo = textPaint(CASING, 12f, halo = true, align = Align.LEFT)
    private val label = textPaint(TEXT, 12f, halo = false, align = Align.LEFT)
    private val kmText = textPaint(TEXT, 11f, halo = false, align = Align.CENTER)
    private val obsText = textPaint(CASING, 11f, halo = false, align = Align.CENTER)
    private val gateFill = fill(0xFFEF6C00.toInt())
    private val fordFill = fill(0xFF1565C0.toInt())
    private val barrierFill = fill(OFF_TRACK)

    // Reused coordinate buffers (screen space) for the active track
    private var bx = FloatArray(1024)
    private var by = FloatArray(1024)
    private var bn = 0
    // Reused paths: drawn one after the other on a software canvas, so one object per purpose suffices
    private val trackPath = gf.createPath()
    private val surfacePath = gf.createPath()
    private val shapePath = gf.createPath()

    private var currentRotation: Rotation = Rotation.NULL_ROTATION
    @Volatile private var lastZoom = 12

    // ---------- updates from the UI ----------

    fun setTracks(items: List<Item>, activeKey: String?, reversed: Boolean, waypoints: List<Waypoint>) {
        val old = tracks.associateBy { it.item.key }
        tracks = items.map { i -> old[i.key]?.takeIf { it.item.track === i.track && it.item.color == i.color } ?: Prepared(i) }
        val newActive = tracks.firstOrNull { it.item.key == activeKey }
        // Surface and obstacles belong to the track, not to its direction or color: keep them unless it changed
        if (!keepsTrackData(active?.item?.track, newActive?.item?.track)) { surfaceRuns = null; obstacles = emptyList() }
        active = newActive
        activeReversed = reversed
        activeAlong = null
        kmMarks = active?.let { buildKmMarks(it.item.track, reversed) }.orEmpty()
        this.waypoints = waypoints.map { Mark(mercX(it.lon), mercY(it.lat), cleanName(it.name), waypoint = it) }
        requestRedraw()
    }

    /** Surface runs (null = don't color) and obstacles of the active track. */
    fun setTrackData(runs: List<SurfaceRun>?, obs: List<Obstacle>) {
        surfaceRuns = runs
        obstacles = obs.map { o ->
            Mark(mercX(o.lon), mercY(o.lat), when (o.kind) { ObstacleKind.GATE -> "G"; ObstacleKind.BARRIER -> "B"; ObstacleKind.FORD -> "F" }, kind = o.kind)
        }
        requestRedraw()
    }

    /** Position along the active track (for dimming the ridden part); redraws only on noticeable change. */
    fun setProgress(alongM: Double?) {
        val old = activeAlong
        if (old == null && alongM == null) return
        if (old != null && alongM != null && kotlin.math.abs(old - alongM) < 15.0) return
        activeAlong = alongM
        requestRedraw()
    }

    /**
     * Line from the shown position to the nearest track point. Redraws the map only if an end moved noticeably:
     * standing off the track at 5–10 Hz, every fix would otherwise redraw the whole map.
     */
    fun setOffTrackLine(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) {
        val ends = doubleArrayOf(fromLat, fromLon, toLat, toLon)
        if (!offTrackLineMoved(offTrackEnds, ends)) return
        offTrackEnds = ends
        offTrackLine = doubleArrayOf(mercX(fromLon), mercY(fromLat), mercX(toLon), mercY(toLat))
        requestRedraw()
    }

    /** Map overlays of the switched-on modules. */
    fun setOverlays(list: List<MapOverlay>) {
        overlays = list
        requestRedraw()
    }

    fun clearOffTrackLine() {
        offTrackEnds = null
        if (offTrackLine != null) { offTrackLine = null; requestRedraw() }
    }

    fun setPin(at: LatLong?) {
        pin = at?.let { doubleArrayOf(mercX(it.longitude), mercY(it.latitude)) }
        requestRedraw()
    }

    // ---------- input ----------

    // Mapsforge may pass null for the points (e.g. layerXY on long press)
    override fun onTap(tapLatLong: LatLong?, layerXY: Point?, tapXY: Point?): Boolean {
        if (tapLatLong == null) return false
        if (lastZoom >= 11) {
            val tol = dp(24f) * metersPerPixel(tapLatLong.latitude, lastZoom)
            val hit = waypoints.minByOrNull { distM(tapLatLong, it) }?.takeIf { distM(tapLatLong, it) <= tol }?.waypoint
            if (hit != null) { onWaypointTap?.invoke(hit); return true }
        }
        onMapTap?.invoke() // short tap anywhere else (e.g. shows the map buttons)
        return false
    }

    override fun onLongPress(tapLatLong: LatLong?, layerXY: Point?, tapXY: Point?): Boolean {
        if (tapLatLong == null) return false
        val cb = onLongPressAt ?: return false
        cb(tapLatLong)
        return true
    }

    // ---------- drawing ----------

    override fun draw(boundingBox: BoundingBox, zoomLevel: Byte, canvas: Canvas, topLeftPoint: Point, rotation: Rotation) {
        currentRotation = rotation
        val zoom = zoomLevel.toInt()
        lastZoom = zoom
        val size = MercatorProjection.getMapSize(zoomLevel, displayModel.tileSize).toDouble()
        val ox = topLeftPoint.x; val oy = topLeftPoint.y
        val w = canvas.width.toFloat(); val h = canvas.height.toFloat()

        val act = active
        for (t in tracks) {
            if (t === act || !t.visible(size, ox, oy, w, h)) continue
            val idx = t.indices(zoom)
            bn = 0
            for (i in idx) push((t.mx[i] * size - ox).toFloat(), (t.my[i] * size - oy).toFloat())
            val path = clippedPath(w, h) ?: continue
            line.setColor(t.item.color)
            canvas.drawPath(path, casing)
            canvas.drawPath(path, line)
        }

        // Module overlays (e.g. the recorded ride): above the other tracks, below the active one
        val ovl = overlays
        if (ovl.isNotEmpty()) {
            frame.set(zoom, size, ox, oy, w, h)
            for (o in ovl) runCatching { o.draw(canvas, frame) }.onFailure { Log.e("TracksLayer", "overlay failed", it) }
        }

        if (act != null) drawActive(act, zoom, canvas, size, ox, oy, w, h)

        if (zoom >= 11) for (m in waypoints) {
            val x = (m.mx * size - ox).toFloat(); val y = (m.my * size - oy).toFloat()
            if (!onScreen(x, y, w, h)) continue
            canvas.drawCircle(x.toInt(), y.toInt(), dp(5f).toInt(), dotFill)
            canvas.drawCircle(x.toInt(), y.toInt(), dp(5f).toInt(), dotStroke)
            if (zoom >= 13 && m.label.isNotEmpty()) upright(canvas, x, y) {
                canvas.drawText(m.label, (x + dp(8f)).toInt(), (y + dp(4f)).toInt(), halo)
                canvas.drawText(m.label, (x + dp(8f)).toInt(), (y + dp(4f)).toInt(), label)
            }
        }

        offTrackLine?.let { l ->
            val path = shapePath
            path.clear()
            path.moveTo((l[0] * size - ox).toFloat(), (l[1] * size - oy).toFloat())
            path.lineTo((l[2] * size - ox).toFloat(), (l[3] * size - oy).toFloat())
            canvas.drawPath(path, offTrack)
        }

        pin?.let { p ->
            val x = (p[0] * size - ox).toInt(); val y = (p[1] * size - oy).toInt()
            markStroke.setColor(OFF_TRACK)
            canvas.drawCircle(x, y, dp(9f).toInt(), markStroke)
            canvas.drawCircle(x, y, dp(2.5f).toInt(), barrierFill)
        }
    }

    private fun drawActive(t: Prepared, zoom: Int, canvas: Canvas, size: Double, ox: Double, oy: Double, w: Float, h: Float) {
        val track = t.item.track
        val cum = track.cumulativeMeters
        val idx = t.indices(zoom)
        val along = activeAlong
        fun sx(i: Int) = (t.mx[i] * size - ox).toFloat()
        fun sy(i: Int) = (t.my[i] * size - oy).toFloat()

        // Split point at the current position
        var k = -1; var splitX = 0f; var splitY = 0f
        if (along != null) {
            k = segmentAt(cum, along)
            val f = if (cum[k + 1] > cum[k]) (along - cum[k]) / (cum[k + 1] - cum[k]) else 0.0
            splitX = ((t.mx[k] + (t.mx[k + 1] - t.mx[k]) * f) * size - ox).toFloat()
            splitY = ((t.my[k] + (t.my[k + 1] - t.my[k]) * f) * size - oy).toFloat()
        }
        val splitPos = if (k < 0) -1 else lastIndexAtMost(idx, k)
        val rev = activeReversed

        // Ridden part (dimmed)
        if (splitPos >= 0) {
            bn = 0
            if (!rev) { for (j in 0..splitPos) push(sx(idx[j]), sy(idx[j])); push(splitX, splitY) }
            else { push(splitX, splitY); for (j in splitPos + 1 until idx.size) push(sx(idx[j]), sy(idx[j])) }
            clippedPath(w, h)?.let { canvas.drawPath(it, done) }
        }

        // Remaining part in travel direction (buffer kept for the arrows)
        bn = 0
        if (splitPos < 0) {
            if (!rev) for (j in idx.indices) push(sx(idx[j]), sy(idx[j])) else for (j in idx.indices.reversed()) push(sx(idx[j]), sy(idx[j]))
        } else {
            push(splitX, splitY)
            if (!rev) for (j in splitPos + 1 until idx.size) push(sx(idx[j]), sy(idx[j])) else for (j in splitPos downTo 0) push(sx(idx[j]), sy(idx[j]))
        }
        clippedPath(w, h)?.let { path ->
            lineActive.setColor(t.item.color)
            canvas.drawPath(path, casingActive)
            canvas.drawPath(path, lineActive)
        }
        val aheadN = bn

        // Surface colors on the remaining part: only runs on screen, with the simplified points of this
        // zoom level (a long track has thousands of runs – drawing them all every frame is too slow)
        surfaceRuns?.let { runs ->
            val from = if (along == null) 0.0 else if (!rev) along else 0.0
            val to = if (along == null) track.lengthMeters else if (!rev) track.lengthMeters else along
            for (r in runs) {
                if (r.surface == SurfaceClass.UNKNOWN || r.endM < from || r.startM > to) continue
                val a = max(r.startM, from); val b = min(r.endM, to)
                val ia = segmentAt(cum, a); val ib = segmentAt(cum, b)
                val x0 = interpX(t, cum, ia, a, size, ox); val y0 = interpY(t, cum, ia, a, size, oy)
                val x1 = interpX(t, cum, ib, b, size, ox); val y1 = interpY(t, cum, ib, b, size, oy)
                val pathOrNull = surfaceRunPath(t, idx, ia, ib, x0, y0, x1, y1, size, ox, oy, w, h) ?: continue
                lineActive.setColor(SURFACE_COLORS[r.surface.ordinal])
                canvas.drawPath(pathOrNull, lineActive)
            }
        }

        if (zoom >= 11) drawArrows(canvas, aheadN, w, h)

        if (zoom >= 13) for (m in obstacles) {
            val x = (m.mx * size - ox).toFloat(); val y = (m.my * size - oy).toFloat()
            if (!onScreen(x, y, w, h)) continue
            val f = when (m.kind) { ObstacleKind.GATE -> gateFill; ObstacleKind.FORD -> fordFill; else -> barrierFill }
            canvas.drawCircle(x.toInt(), y.toInt(), dp(9f).toInt(), f)
            markStroke.setColor(CASING)
            canvas.drawCircle(x.toInt(), y.toInt(), dp(9f).toInt(), markStroke)
            upright(canvas, x, y) { canvas.drawText(m.label, x.toInt(), (y + dp(4f)).toInt(), obsText) }
        }

        if (zoom >= 10) for (m in kmMarks) {
            val x = (m.mx * size - ox).toFloat(); val y = (m.my * size - oy).toFloat()
            if (!onScreen(x, y, w, h)) continue
            canvas.drawCircle(x.toInt(), y.toInt(), dp(12f).toInt(), markFill)
            markStroke.setColor(t.item.color)
            canvas.drawCircle(x.toInt(), y.toInt(), dp(12f).toInt(), markStroke)
            upright(canvas, x, y) { canvas.drawText(m.label, x.toInt(), (y + dp(4f)).toInt(), kmText) }
        }
    }

    /**
     * Path of one surface run from (x0,y0) via the simplified track points between segments [ia] and [ib]
     * to (x1,y1); parts off screen are skipped. Null if nothing of it is visible.
     */
    private fun surfaceRunPath(
        t: Prepared, idx: IntArray, ia: Int, ib: Int, x0: Float, y0: Float, x1: Float, y1: Float,
        size: Double, ox: Double, oy: Double, w: Float, h: Float,
    ): Path? {
        val path = surfacePath
        path.clear()
        var px = x0; var py = y0; var pen = false; var any = false
        fun seg(x: Float, y: Float) {
            if (segmentVisible(px, py, x, y, w, h)) {
                if (!pen) { path.moveTo(px, py); pen = true }
                path.lineTo(x, y); any = true
            } else pen = false
            px = x; py = y
        }
        var j = lastIndexAtMost(idx, ia) + 1
        while (j < idx.size && idx[j] <= ib) {
            val i = idx[j]
            seg((t.mx[i] * size - ox).toFloat(), (t.my[i] * size - oy).toFloat())
            j++
        }
        seg(x1, y1)
        return if (any) path else null
    }

    /** Chevrons every ~80 dp along the first [n] buffered points, pointing in travel direction. */
    private fun drawArrows(canvas: Canvas, n: Int, w: Float, h: Float) {
        val spacing = dp(80f); val s = dp(7f)
        var next = spacing / 2
        var walked = 0f
        val half = PI.toFloat() / 2
        for (i in 1 until n) {
            val x0 = bx[i - 1]; val y0 = by[i - 1]; val x1 = bx[i]; val y1 = by[i]
            val len = hypot(x1 - x0, y1 - y0)
            if (len == 0f) continue
            // Skip segments far outside the screen quickly
            if (!segmentVisible(x0, y0, x1, y1, w, h)) { walked += len; while (next <= walked) next += spacing; continue }
            while (next <= walked + len) {
                val f = (next - walked) / len
                val x = x0 + (x1 - x0) * f; val y = y0 + (y1 - y0) * f
                if (onScreen(x, y, w, h)) {
                    val a = atan2(y1 - y0, x1 - x0)
                    val path = shapePath
                    path.clear()
                    path.moveTo(x - s * cos(a) + s * cos(a + half), y - s * sin(a) + s * sin(a + half))
                    path.lineTo(x + s * cos(a), y + s * sin(a))
                    path.lineTo(x - s * cos(a) - s * cos(a + half), y - s * sin(a) - s * sin(a + half))
                    canvas.drawPath(path, arrowOutline)
                    canvas.drawPath(path, arrow)
                }
                next += spacing
            }
            walked += len
        }
    }

    // ---------- helpers ----------

    private fun push(x: Float, y: Float) {
        if (bn == bx.size) { bx = bx.copyOf(bn * 2); by = by.copyOf(bn * 2) }
        bx[bn] = x; by[bn] = y; bn++
    }

    /** Path of the buffered points, leaving out segments completely outside the screen; null if nothing visible. */
    private fun clippedPath(w: Float, h: Float): Path? {
        if (bn < 2) return null
        val path = trackPath
        path.clear()
        var pen = false; var any = false
        for (i in 1 until bn) {
            if (segmentVisible(bx[i - 1], by[i - 1], bx[i], by[i], w, h)) {
                if (!pen) { path.moveTo(bx[i - 1], by[i - 1]); pen = true }
                path.lineTo(bx[i], by[i]); any = true
            } else pen = false
        }
        return if (any) path else null
    }

    private fun segmentVisible(x0: Float, y0: Float, x1: Float, y1: Float, w: Float, h: Float): Boolean =
        !(max(x0, x1) < -MARGIN || min(x0, x1) > w + MARGIN || max(y0, y1) < -MARGIN || min(y0, y1) > h + MARGIN)

    private fun onScreen(x: Float, y: Float, w: Float, h: Float) = x > -MARGIN && y > -MARGIN && x < w + MARGIN && y < h + MARGIN

    /** Runs [block] with the canvas rotated back so text stays upright on a rotated map. */
    private inline fun upright(canvas: Canvas, x: Float, y: Float, block: () -> Unit) {
        val r = currentRotation
        if (Rotation.noRotation(r)) { block(); return }
        canvas.rotate(Rotation(-r.degrees, x, y))
        block()
        canvas.rotate(Rotation(r.degrees, x, y))
    }

    private fun interpX(t: Prepared, cum: DoubleArray, k: Int, d: Double, size: Double, ox: Double): Float {
        val f = if (cum[k + 1] > cum[k]) ((d - cum[k]) / (cum[k + 1] - cum[k])).coerceIn(0.0, 1.0) else 0.0
        return ((t.mx[k] + (t.mx[k + 1] - t.mx[k]) * f) * size - ox).toFloat()
    }

    private fun interpY(t: Prepared, cum: DoubleArray, k: Int, d: Double, size: Double, oy: Double): Float {
        val f = if (cum[k + 1] > cum[k]) ((d - cum[k]) / (cum[k + 1] - cum[k])).coerceIn(0.0, 1.0) else 0.0
        return ((t.my[k] + (t.my[k + 1] - t.my[k]) * f) * size - oy).toFloat()
    }

    private fun metersPerPixel(lat: Double, zoom: Int) =
        MercatorProjection.calculateGroundResolution(lat, MercatorProjection.getMapSize(zoom.toByte(), displayModel.tileSize))

    private fun distM(a: LatLong, m: Mark): Double {
        val lat = Math.toDegrees(2 * kotlin.math.atan(kotlin.math.exp((0.5 - m.my) * 2 * PI)) - PI / 2)
        val lon = m.mx * 360.0 - 180.0
        return hypot((lat - a.latitude) * 111_320.0, (lon - a.longitude) * 111_320.0 * cos(Math.toRadians(a.latitude)))
    }

    private fun dp(v: Float) = v * density

    private fun stroke(color: Int, widthDp: Float): Paint = gf.createPaint().apply {
        setColor(color); setStyle(Style.STROKE); setStrokeWidth(dp(widthDp))
        setStrokeCap(Cap.ROUND); setStrokeJoin(Join.ROUND)
    }

    private fun fill(color: Int): Paint = gf.createPaint().apply { setColor(color); setStyle(Style.FILL) }

    private fun textPaint(color: Int, sizeSp: Float, halo: Boolean, align: Align): Paint = gf.createPaint().apply {
        setColor(color); setStyle(if (halo) Style.STROKE else Style.FILL); if (halo) setStrokeWidth(dp(3f))
        setTextSize(dp(sizeSp)); setTypeface(FontFamily.SANS_SERIF, FontStyle.BOLD); setTextAlign(align)
    }

    companion object {
        private const val CASING = 0xFFFFFFFF.toInt()
        private const val DONE = 0xA0808080.toInt()
        private const val WAYPOINT = 0xFFFF6D00.toInt()
        private const val OFF_TRACK = 0xFFD50000.toInt()
        private const val TEXT = 0xFF212121.toInt()
        private const val MARGIN = 60f

        /** Colors for "color track by surface": paved, gravel, unpaved, trail, unknown (unused) – as in the menu. */
        val SURFACE_COLORS = intArrayOf(
            IvanColors.Paved.toArgb(), IvanColors.Gravel.toArgb(), IvanColors.Unpaved.toArgb(), IvanColors.Trail.toArgb(), 0,
        )

        /**
         * Strong colors that stand out from the Elevate road network (yellow/orange/red).
         * Magenta first (common for TET). Stable per file/track position.
         */
        val COLORS = intArrayOf(
            0xFFD500F9.toInt(), 0xFF2962FF.toInt(), 0xFF00B8D4.toInt(),
            0xFF6200EA.toInt(), 0xFF00C853.toInt(), 0xFFC51162.toInt(),
        )

        /**
         * Whether the active track's surface runs and obstacles stay valid when the layer gets a new track list:
         * only while it is the same track – reversing it, a new color or other tracks changing keep them
         * (nothing would set them again: the map data is loaded once per track).
         */
        internal fun keepsTrackData(old: Track?, new: Track?): Boolean = old != null && old === new

        /** An end of the off-track line has to move at least this far (m) – or 2 % of the line – before it is redrawn. */
        private const val OFF_TRACK_MOVE_M = 5.0

        /**
         * Whether the off-track line moved enough to redraw it ([old] null: no line yet). Ends as lat0, lon0, lat1, lon1.
         * A long line tolerates more: a few metres at one end of a 10 km line are not visible.
         */
        internal fun offTrackLineMoved(old: DoubleArray?, new: DoubleArray): Boolean {
            if (old == null) return true
            val length = distanceMeters(GeoPoint(new[0], new[1]), GeoPoint(new[2], new[3]))
            val min = maxOf(OFF_TRACK_MOVE_M, length * 0.02)
            return distanceMeters(GeoPoint(old[0], old[1]), GeoPoint(new[0], new[1])) >= min ||
                distanceMeters(GeoPoint(old[2], old[3]), GeoPoint(new[2], new[3])) >= min
        }

        fun colorFor(fileIndex: Int, trackIndex: Int) = COLORS[(fileIndex * 2 + trackIndex) % COLORS.size]

        private fun mercX(lon: Double) = (lon + 180.0) / 360.0
        private fun mercY(lat: Double): Double {
            val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
            return 0.5 - ln(tan(PI / 4 + r / 2)) / (2 * PI)
        }

        private fun segmentAt(cum: DoubleArray, d: Double): Int {
            var lo = 0; var hi = cum.size - 1
            while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (cum[mid] <= d) lo = mid else hi = mid }
            return lo.coerceAtMost(cum.size - 2)
        }

        /** Last position j in the sorted index array with idx[j] <= k (−1 if none). */
        private fun lastIndexAtMost(idx: IntArray, k: Int): Int {
            var lo = 0; var hi = idx.size - 1; var res = -1
            while (lo <= hi) { val mid = (lo + hi) ushr 1; if (idx[mid] <= k) { res = mid; lo = mid + 1 } else hi = mid - 1 }
            return res
        }

        private fun buildKmMarks(track: Track, reversed: Boolean): List<Mark> {
            val len = track.lengthMeters
            return (1..(len / 10_000).toInt()).map { k ->
                val d = if (reversed) len - k * 10_000.0 else k * 10_000.0
                val p = track.poseAt(d)
                Mark(mercX(p.lon), mercY(p.lat), "${k * 10}")
            }
        }

        /** "CAMPING_Mirjam +386 40 262 040." → "CAMPING Mirjam" */
        fun cleanName(name: String?): String =
            name.orEmpty().replace('_', ' ').replace(Regex("""\s*[+(]?\d[\d\s/()-]{5,}.*$"""), "").trim().take(28)
    }
}
