package app.ivan.recording

import app.ivan.core.GeoPoint
import app.ivan.module.MapFrame
import kotlin.math.abs

/**
 * Recorded positions for the map (breadcrumb) in normalized Mercator coordinates (0..1).
 *
 * A long ride has tens of thousands of points – drawing them all every frame is too slow. So per zoom
 * level only points at least about a pixel apart are kept (extended as points come in), and the kept
 * points are grouped into chunks with a bounding box, so chunks off screen are skipped. Segment starts
 * (first point after a restart) are never connected to the point before.
 *
 * Points are added on the main thread and drawn on the map's render thread – both under this object's lock.
 */
class RecordedPath {
    private var mx = DoubleArray(1024)
    private var my = DoubleArray(1024)
    private var newSegment = BooleanArray(1024)
    private var n = 0
    private val levels = Array(MAX_ZOOM - MIN_ZOOM + 1) { Level(MIN_ZOOM + it) }

    val size: Int @Synchronized get() = n

    @Synchronized
    fun add(lat: Double, lon: Double, startsSegment: Boolean) {
        if (n == mx.size) {
            mx = mx.copyOf(n * 2); my = my.copyOf(n * 2); newSegment = newSegment.copyOf(n * 2)
        }
        val x = MapFrame.mercatorX(lon); val y = MapFrame.mercatorY(lat)
        mx[n] = x; my[n] = y; newSegment[n] = startsSegment || n == 0
        for (l in levels) l.add(n, x, y, newSegment[n])
        n++
    }

    @Synchronized
    fun reset(segments: List<List<GeoPoint>>) {
        n = 0
        for (l in levels) l.clear()
        for (s in segments) s.forEachIndexed { i, p -> add(p.lat, p.lon, i == 0) }
    }

    /**
     * Visits the line at [zoom] inside the box (Mercator coordinates incl. margin): [moveTo] starts a new
     * piece, [lineTo] continues it. The newest point is included whenever the end of the line is visible.
     */
    @Synchronized
    fun visit(
        zoom: Int, minX: Double, minY: Double, maxX: Double, maxY: Double,
        moveTo: (Double, Double) -> Unit, lineTo: (Double, Double) -> Unit,
    ) {
        if (n == 0) return
        val l = levels[zoom.coerceIn(MIN_ZOOM, MAX_ZOOM) - MIN_ZOOM]
        val chunks = (l.count + CHUNK - 1) / CHUNK
        var lastDrawn = -1
        for (k in 0 until chunks) {
            if (l.maxX[k] < minX || l.minX[k] > maxX || l.maxY[k] < minY || l.minY[k] > maxY) continue
            val from = if (k == 0) 0 else k * CHUNK - 1 // include the point before: the joining segment
            val to = minOf(l.count, (k + 1) * CHUNK) - 1
            for (p in from..to) {
                val i = l.idx[p]
                if (p == from || newSegment[i]) moveTo(mx[i], my[i]) else lineTo(mx[i], my[i])
                lastDrawn = i
            }
        }
        // The newest point may have been left out at this level (closer than a pixel) – connect it, but only to the
        // last kept point: if that chunk was off screen, a line from an earlier part would cut across the map
        val last = n - 1
        if (lastDrawn != -1 && lastDrawn == l.idx[l.count - 1] && lastDrawn != last && !newSegment[last]) lineTo(mx[last], my[last])
    }

    /** Points kept at one zoom level, in chunks of [CHUNK] with bounding boxes. */
    private class Level(zoom: Int) {
        /** About one pixel at this zoom (256 px tiles) in Mercator units. */
        private val tolerance = 1.0 / (256.0 * (1L shl zoom))
        var idx = IntArray(256); var count = 0
        var minX = DoubleArray(16); var minY = DoubleArray(16); var maxX = DoubleArray(16); var maxY = DoubleArray(16)
        private var lastX = 0.0; private var lastY = 0.0

        fun clear() { count = 0 }

        fun add(i: Int, x: Double, y: Double, segmentStart: Boolean) {
            if (count > 0 && !segmentStart && abs(x - lastX) + abs(y - lastY) < tolerance) return
            if (count == idx.size) idx = idx.copyOf(count * 2)
            val k = count / CHUNK
            if (k == minX.size) {
                minX = minX.copyOf(k * 2); minY = minY.copyOf(k * 2); maxX = maxX.copyOf(k * 2); maxY = maxY.copyOf(k * 2)
            }
            if (count % CHUNK == 0) {
                // New chunk: its box also holds the previous point, so the joining segment is inside it
                val (px, py) = if (count > 0) lastX to lastY else x to y
                minX[k] = minOf(px, x); maxX[k] = maxOf(px, x); minY[k] = minOf(py, y); maxY[k] = maxOf(py, y)
            } else {
                minX[k] = minOf(minX[k], x); maxX[k] = maxOf(maxX[k], x); minY[k] = minOf(minY[k], y); maxY[k] = maxOf(maxY[k], y)
            }
            idx[count++] = i
            lastX = x; lastY = y
        }
    }

    companion object {
        const val CHUNK = 128
        private const val MIN_ZOOM = 5
        private const val MAX_ZOOM = 17
    }
}
