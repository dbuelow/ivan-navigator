package app.ivan.ridelog

import app.ivan.core.nav.GpsFix
import app.ivan.core.ridelog.JsonLine
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.module.ReplayStep
import java.io.BufferedReader
import java.io.File

/** Reads a ride log as replay steps: its fixes (with the time since the previous one) and track changes. */
internal object RideLogSteps {

    const val MAX_LOG_BYTES = 100_000_000L

    fun read(log: File): List<ReplayStep> {
        val tracksDir = File(log.parentFile, "tracks")
        val out = ArrayList<ReplayStep>()
        var lastRx: Long? = null
        require(log.length() <= MAX_LOG_BYTES) { "ride log larger than ${MAX_LOG_BYTES / 1_000_000} MB" }
        log.bufferedReader().use { reader ->
            while (true) {
                val line = readLineLimited(reader) ?: break
                // A line cut off by a crash, a foreign line or an over-long line is skipped
                val r = runCatching { JsonLine.parse(line) }.getOrNull() ?: continue
                when (r["type"]) {
                    "track" -> {
                        val fp = r["fp"] as? String
                        // The copy of the track is named by its fingerprint; anything else names no file
                        val copy = fp?.takeIf(RideLogFormat::isFingerprint)?.let { File(tracksDir, "$it.gpx") }
                        out += ReplayStep.Follow(fp, copy, r["rev"] == true)
                    }
                    "session" -> lastRx = null // other process/boot: the receive clock may have jumped
                    "nav" -> {
                        val lat = r.num("lat") ?: continue
                        val lon = r.num("lon") ?: continue
                        val t = r.long("t") ?: continue
                        val rx = r.long("rx") ?: t
                        // An edited or foreign log can hold impossible values (1e309, latitude 95): cleaned like GPS
                        val fix = GpsFix(lat, lon, r.num("gpsSpd"), r.num("brg"), r.num("acc"), t, r["sim"] == true, r.num("alt"), rx, r.num("vacc"))
                            .sanitized() ?: continue
                        val wait = lastRx?.let { (rx - it).coerceAtLeast(0L) } ?: 0L
                        lastRx = rx
                        out += ReplayStep.Fix(fix, wait)
                    }
                }
            }
        }
        return out
    }

    /** Reads one line up to [JsonLine.MAX_LINE_CHARS]; an over-long line is consumed and returned empty (skipped). */
    private fun readLineLimited(reader: BufferedReader): String? {
        val sb = StringBuilder()
        var over = false
        while (true) {
            val c = reader.read()
            if (c < 0) return if (over) "" else if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return if (over) "" else sb.toString()
            if (c == '\r'.code) continue
            if (sb.length >= JsonLine.MAX_LINE_CHARS) over = true else sb.append(c.toChar())
        }
    }

    private fun Map<String, Any?>.num(k: String) = (this[k] as? Number)?.toDouble()
    private fun Map<String, Any?>.long(k: String) = (this[k] as? Number)?.toLong()
}
