package app.ivan.core.ridelog

import app.ivan.core.gpx.escapeXml
import app.ivan.core.gpx.Track
import app.ivan.core.nav.NavState
import app.ivan.core.nav.SatelliteReport
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.zip.CRC32

/**
 * Line format of the ride log (JSON Lines, one flat object per line), shared by the app module that
 * writes it and the replay tool that reads it.
 *
 * GPS inputs (position, accuracy, speed, bearing, times) are written at full precision, so a replay
 * feeds the navigation exactly the fixes it got on the road. Results are rounded for reading; a replay
 * formats its own results the same way and compares the text.
 */
object RideLogFormat {
    /** Fields of a `nav` line computed by the navigation (compared by a replay). */
    val RESULT_FIELDS = listOf("spd", "snap", "zoom", "dTrack", "along", "left", "off", "wrong", "rev", "end", "curveIn")

    fun nav(s: NavState): String {
        val f = s.fix
        return JsonLine().apply {
            str("type", "nav"); num("t", f.timeMillis); num("rx", f.receivedAtMs)
            raw("lat", f.lat); raw("lon", f.lon); raw("alt", f.altitudeM); raw("vacc", f.verticalAccuracyM); raw("acc", f.accuracyM)
            raw("gpsSpd", f.speedMps); raw("brg", f.bearingDeg); bool("sim", f.simulated)
            results(s)
            s.surface?.let { str("surface", it.name.lowercase()) }
        }.finish()
    }

    /** The result fields of [s] – what a replay compares. */
    fun JsonLine.results(s: NavState) {
        num("spd", s.speedMps, 2); bool("snap", s.snapped); num("zoom", s.autoZoom)
        s.match?.let { m ->
            num("dTrack", m.distanceToTrackM, 1); num("along", m.alongM, 1); num("left", m.remainingM, 0)
            bool("off", m.offTrack)
        }
        bool("wrong", s.wrongDirection); bool("rev", s.reversed); bool("end", s.nearEnd)
        s.nextCurve?.let { num("curveIn", it.distanceM, 0) }
    }

    /** Reception: satellites with a signal and used in the position, mean signal of the used and the strongest (dB-Hz). */
    fun satellites(r: SatelliteReport, timeMs: Long, rxMs: Long): String = JsonLine().apply {
        str("type", "sats"); num("t", timeMs); num("rx", rxMs)
        num("found", r.found); num("used", r.used); num("cn0", r.usedCn0, 1); num("best", r.bestCn0, 1)
    }.finish()

    /**
     * Values another module measured, [type] = its id (e.g. "engine"); none = they ended. [rxMs] runs on the same clock as
     * the fixes' receive time, so both can be compared to a fraction of a second.
     */
    fun values(type: String, values: Map<String, Double>, timeMs: Long, rxMs: Long): String = JsonLine().apply {
        str("type", type); num("t", timeMs); num("rx", rxMs)
        for ((k, v) in values) num(k, v, 2)
    }.finish()

    /** The followed track changed (null = none). [continued]: repeated at the top of a new day's file. */
    fun track(track: Track?, reversed: Boolean, timeMs: Long, continued: Boolean = false): String = JsonLine().apply {
        str("type", "track"); num("t", timeMs)
        if (track != null) {
            str("name", track.name); str("fp", fingerprint(track)); num("points", track.points.size); bool("rev", reversed)
        }
        if (continued) bool("cont", true)
    }.finish()

    /** Identifies a track by its coordinates (not its name): CRC32 over all points, hex. */
    fun fingerprint(track: Track): String {
        val crc = CRC32()
        val buf = java.nio.ByteBuffer.allocate(16)
        for (p in track.points) {
            buf.clear(); buf.putDouble(p.lat); buf.putDouble(p.lon)
            crc.update(buf.array(), 0, 16)
        }
        return String.format(Locale.ROOT, "%08x-%d", crc.value, track.points.size)
    }

    private val FINGERPRINT = Regex("[0-9a-f]{8}-[0-9]{1,10}")

    /** [s] has the form of a [fingerprint] – only then it may name a file (a log can be edited: no "../"). */
    fun isFingerprint(s: String): Boolean = FINGERPRINT.matches(s)

    /** The track as GPX with exact coordinates – parsing it gives a track with the same [fingerprint]. */
    fun gpx(track: Track): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Ivan ride log\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        // File name in the track list when a replay adds it
        append("<metadata><name>").append(escapeXml(track.name)).append("</name></metadata>\n")
        append("<trk><name>").append(escapeXml(track.name)).append("</name><trkseg>\n")
        for (p in track.points) {
            append("<trkpt lat=\"").append(p.lat).append("\" lon=\"").append(p.lon).append('"')
            if (p.ele != null) append("><ele>").append(p.ele).append("</ele></trkpt>\n") else append("/>\n")
        }
        append("</trkseg></trk>\n</gpx>\n")
    }

    /**
     * Before appending to an existing log: if its last line was cut off (crash, empty battery), end it, so the
     * next line starts on its own (the cut-off line is skipped by readers; the new one stays readable).
     */
    fun endLastLine(file: File) {
        if (!file.isFile || file.length() == 0L) return
        val last = RandomAccessFile(file, "r").use { it.seek(it.length() - 1); it.read() }
        if (last != '\n'.code) file.appendText("\n")
    }
}

/** One flat JSON object, built field by field (numbers, booleans, simple strings). Null values are left out. */
class JsonLine {
    private val sb = StringBuilder(320).append('{')
    private fun key(k: String) { if (sb.length > 1) sb.append(','); sb.append('"').append(k).append("\":") }

    fun str(k: String, v: String?) {
        v ?: return
        key(k); sb.append('"')
        for (c in v) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c < ' ' -> sb.append(String.format(Locale.ROOT, "\\u%04x", c.code))
            else -> sb.append(c)
        }
        sb.append('"')
    }
    fun num(k: String, v: Long) { key(k); sb.append(v) }
    fun num(k: String, v: Int) { key(k); sb.append(v) }
    /** Rounded to [decimals]. */
    fun num(k: String, v: Double?, decimals: Int) {
        if (v == null || !v.isFinite()) return
        key(k); sb.append(String.format(Locale.US, "%.${decimals}f", v))
    }
    /** Full precision (shortest text that reads back as exactly the same double). */
    fun raw(k: String, v: Double?) {
        if (v == null || !v.isFinite()) return
        key(k); sb.append(v)
    }
    fun bool(k: String, v: Boolean) { key(k); sb.append(v) }
    fun finish(): String = sb.append('}').toString()

    companion object {
        /**
         * Parses one flat JSON object (strings, numbers, booleans, null). Numbers: Long if integral text, else Double.
         * Anything malformed – e.g. a line cut off by a crash – throws [IllegalArgumentException].
         */
        fun parse(s: String): Map<String, Any?> = try {
            parseObject(s)
        } catch (e: IndexOutOfBoundsException) {
            throw IllegalArgumentException("line cut off", e)
        }

        private fun parseObject(s: String): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            var i = 0
            fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
            fun expect(c: Char) { ws(); require(i < s.length && s[i] == c) { "expected '$c' at $i" }; i++ }
            fun string(): String {
                expect('"')
                val sb = StringBuilder()
                while (true) {
                    require(i < s.length) { "unterminated string" }
                    val c = s[i++]
                    when (c) {
                        '"' -> return sb.toString()
                        '\\' -> when (val e = s[i++]) {
                            'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> sb.append(e)
                        }
                        else -> sb.append(c)
                    }
                }
            }
            fun value(): Any? {
                ws()
                return when {
                    s[i] == '"' -> string()
                    s.startsWith("true", i) -> { i += 4; true }
                    s.startsWith("false", i) -> { i += 5; false }
                    s.startsWith("null", i) -> { i += 4; null }
                    else -> {
                        val start = i
                        while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
                        val t = s.substring(start, i)
                        require(t.isNotEmpty()) { "bad value at $start" }
                        if (t.any { it in ".eE" }) t.toDouble() else t.toLong()
                    }
                }
            }
            expect('{'); ws()
            if (s[i] == '}') return out
            while (true) {
                val k = string(); expect(':'); out[k] = value(); ws()
                if (s[i] == ',') { i++; continue }
                expect('}'); return out
            }
        }
    }
}
