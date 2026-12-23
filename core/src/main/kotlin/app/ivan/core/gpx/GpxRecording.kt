package app.ivan.core.gpx

import app.ivan.core.GeoPoint
import app.ivan.core.distanceMeters
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * GPX for a ride recording, written point by point: [header] once, then one [point] line per fix
 * (flushed right away, so a crash or empty battery loses nothing), [SEGMENT_BREAK] when a recording
 * continues after an interruption, [FOOTER] when it is stopped. Every line except the header is a
 * single line, so an unfinished file can be read back with [readPoints].
 */
object GpxRecording {
    const val SEGMENT_BREAK = "</trkseg><trkseg>\n"
    const val FOOTER = "</trkseg></trk></gpx>\n"

    fun header(name: String): String =
        """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Ivan – the navigator" xmlns="http://www.topografix.com/GPX/1/1">
<metadata><name>${escapeXml(name)}</name></metadata>
<trk><name>${escapeXml(name)}</name><trkseg>
"""

    fun point(lat: Double, lon: Double, eleM: Double?, timeMs: Long): String {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return ""
        val time = runCatching { Instant.ofEpochMilli(timeMs) }.getOrNull()
        return buildString {
            append("<trkpt lat=\"").append(fmt(lat, 7)).append("\" lon=\"").append(fmt(lon, 7)).append("\">")
            if (eleM != null && eleM.isFinite()) append("<ele>").append(fmt(eleM, 1)).append("</ele>")
            if (time != null) append("<time>").append(time.truncatedTo(ChronoUnit.SECONDS)).append("</time>")
            append("</trkpt>\n")
        }
    }

    /** True if the text is a finished recording (has the footer). */
    fun isFinished(text: String) = text.trimEnd().endsWith("</gpx>")

    private val POINT = Regex("""<trkpt lat="(-?[0-9.]+)" lon="(-?[0-9.]+)">""")

    /** Positions of a (possibly unfinished) recording written by this object, per segment. */
    fun readSegments(lines: Sequence<String>): List<List<GeoPoint>> {
        val segments = mutableListOf<MutableList<GeoPoint>>(mutableListOf())
        for (l in lines) {
            if (l.startsWith("</trkseg><trkseg>")) { if (segments.last().isNotEmpty()) segments.add(mutableListOf()); continue }
            // A damaged line ("46.1.2", out of range) is skipped – the rest of the recording stays readable
            val m = POINT.find(l) ?: continue
            val lat = m.groupValues[1].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: continue
            val lon = m.groupValues[2].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: continue
            segments.last() += GeoPoint(lat, lon)
        }
        return segments.filter { it.isNotEmpty() }
    }

    /** All positions of a recording (segments joined). */
    fun readPoints(lines: Sequence<String>): List<GeoPoint> = readSegments(lines).flatten()

    /**
     * Cuts an unfinished recording back to its last complete line – power loss while a point was being
     * written can leave half a line, which would make the finished GPX invalid.
     */
    fun repairTail(file: File) {
        RandomAccessFile(file, "rw").use { f ->
            val len = f.length()
            if (len == 0L) return
            val tail = ByteArray(minOf(len, 8192L).toInt())
            f.seek(len - tail.size); f.readFully(tail)
            if (tail.last() == '\n'.code.toByte()) return
            val lastNewline = tail.indexOfLast { it == '\n'.code.toByte() }
            f.setLength(if (lastNewline < 0) len - tail.size else len - tail.size + lastNewline + 1)
        }
    }

    /** Removes the last line if it is a point (the file must end with a complete line, see [repairTail]). */
    fun dropLastPoint(file: File) {
        RandomAccessFile(file, "rw").use { f ->
            val len = f.length()
            val tail = ByteArray(minOf(len, 1024L).toInt())
            f.seek(len - tail.size); f.readFully(tail)
            val text = String(tail, Charsets.ISO_8859_1) // one char per byte
            val start = text.lastIndexOf('\n', text.length - 2) + 1
            if (text.startsWith("<trkpt", start)) f.setLength(len - tail.size + start)
        }
    }

    private fun fmt(v: Double, decimals: Int) = String.format(java.util.Locale.US, "%.${decimals}f", v)
}

/**
 * Which fixes go into a recording: only reasonably accurate ones, and only after a real move –
 * GPS jitter while standing (breaks, traffic lights) doesn't add points or distance.
 */
class RecordingFilter(
    private val minMoveM: Double = 5.0,
    private val maxAccuracyM: Double = 25.0,
    /** At most about one point a second – also with 5–10 Hz receivers. */
    private val minIntervalMs: Long = 900L,
) {
    private var last: GeoPoint? = null
    private var lastTimeMs: Long? = null
    var distanceM = 0.0
        private set

    /** True if the next accepted point starts a new segment (first point, or first after a resume). */
    val startsSegment: Boolean get() = last == null

    /**
     * Continue after the [segments] already recorded (e.g. after a restart). The distance counts within
     * segments only, and the next point starts a new segment – no line or distance across the gap.
     */
    fun resume(segments: List<List<GeoPoint>>) {
        last = null
        lastTimeMs = null
        distanceM = segments.sumOf { s -> s.zipWithNext { a, b -> distanceMeters(a, b) }.sum() }
    }

    /** The last accepted point could not be written: back to [distanceM], and the next point starts a new segment. */
    fun interrupt(distanceM: Double) {
        last = null
        lastTimeMs = null
        this.distanceM = distanceM
    }

    fun accept(lat: Double, lon: Double, accuracyM: Double?, timeMs: Long? = null): Boolean {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        if (accuracyM != null && (!accuracyM.isFinite() || accuracyM < 0 || accuracyM > maxAccuracyM)) return false
        val p = GeoPoint(lat, lon)
        val prev = last
        if (prev != null) {
            val lt = lastTimeMs
            if (timeMs != null && lt != null) {
                // As doubles, so extreme timestamps cannot overflow the subtraction
                val dt = timeMs.toDouble() - lt.toDouble()
                if (dt >= 0.0 && dt < minIntervalMs) return false
            }
            val d = distanceMeters(prev, p)
            // A move must also be larger than the fix's own noise
            if (d < maxOf(minMoveM, (accuracyM ?: 0.0) / 2)) return false
            distanceM += d
        }
        last = p
        lastTimeMs = timeMs
        return true
    }
}
