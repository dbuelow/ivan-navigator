package app.ivan.core.ridelog

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.Track
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavigationEngine
import app.ivan.core.nav.buildTrack
import app.ivan.core.nav.poseAt
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RideLogReplayTest {

    private val track = buildTrack(0.0 to 1500.0, 60.0 to 800.0, 150.0 to 1200.0, 90.0 to 2000.0, step = 25.0)

    /** A ride as the app logs it: forward, a detour off the track, back on, turning round, riding to the end. */
    private fun rideLog(t: Track, engine: NavigationEngine = NavigationEngine()): List<String> {
        val rnd = Random(7)
        val lines = mutableListOf(
            """{"type":"session","t":0,"app":"0.8.1","device":"test","android":37,"pid":4711,"up":900}""",
            RideLogFormat.track(t, false, 0),
        )
        engine.setTrack(t, false, emptyList())
        var time = 1_000_000L
        fun fix(p: GeoPoint, speed: Double, bearing: Double?) {
            val noisy = destination(p, rnd.nextDouble(0.0, 360.0), rnd.nextDouble(0.0, 4.0))
            // Android delivers accuracy/speed/bearing as floats
            val f = GpsFix(noisy.lat, noisy.lon, speed.toFloat().toDouble(), bearing?.toFloat()?.toDouble(),
                rnd.nextDouble(3.0, 12.0).toFloat().toDouble(), time, altitudeM = 300.0 + rnd.nextDouble(), receivedAtMs = time / 3)
            lines += RideLogFormat.nav(engine.update(f))
            time += 1000
        }
        var along = 0.0
        while (along < 2000) { val p = t.poseAt(along); fix(GeoPoint(p.lat, p.lon), 12.0, p.bearingDeg); along += 12 }
        // Detour: 300 m away from the track and back
        val base = t.poseAt(along)
        for (k in 0..25) fix(destination(GeoPoint(base.lat, base.lon), base.bearingDeg + 90, k * 12.0), 12.0, base.bearingDeg + 90)
        for (k in 25 downTo 0) fix(destination(GeoPoint(base.lat, base.lon), base.bearingDeg + 90, k * 12.0), 12.0, base.bearingDeg - 90)
        // Wrong way for a while, then turn round again
        repeat(30) { val p = t.poseAt(along); fix(GeoPoint(p.lat, p.lon), 8.0, p.bearingDeg + 180); along -= 8 }
        while (along < t.lengthMeters) { val p = t.poseAt(along); fix(GeoPoint(p.lat, p.lon), 12.0, p.bearingDeg); along += 12 }
        // Standing at the end with GPS jitter, no bearing
        repeat(20) { val p = t.poseAt(t.lengthMeters); fix(GeoPoint(p.lat, p.lon), 0.2, null) }
        lines += RideLogFormat.track(null, false, time)
        return lines
    }

    @Test
    fun `replaying a log gives exactly the logged results`() {
        val lines = rideLog(track)
        assertTrue(lines.any { "\"off\":true" in it } && lines.any { "\"wrong\":true" in it } && lines.any { "\"end\":true" in it },
            "the test ride should cover off-track, wrong direction and end")
        val report = RideLogReplay(mapOf(RideLogFormat.fingerprint(track) to track)).replay(lines.asSequence())
        println(RideLogReplay.format(report, "test ride"))
        assertEquals(0, report.warmUp)
        assertEquals(report.fixes, report.compared)
        assertTrue(report.ok)
    }

    @Test
    fun `changed behaviour shows up as differences`() {
        val lines = rideLog(track).map { it.replace("\"wrong\":true", "\"wrong\":false") }
        val report = RideLogReplay(mapOf(RideLogFormat.fingerprint(track) to track)).replay(lines.asSequence())
        val wrong = report.diffs["wrong"]
        assertTrue(wrong != null && wrong.count > 0 && wrong.runs.size >= 1, RideLogReplay.format(report, "tampered"))
        assertTrue(!report.ok)
    }

    @Test
    fun `missing track is reported, module switched on later warms up`() {
        val lines = rideLog(track).toMutableList()
        lines[0] = lines[0].replace("\"up\":900", "\"up\":3600000")
        val report = RideLogReplay(emptyMap()).replay(lines.asSequence())
        assertEquals(1, report.missingTracks.size)
        assertTrue(report.withoutTrack > 0)

        val known = RideLogReplay(mapOf(RideLogFormat.fingerprint(track) to track)).replay(lines.asSequence())
        assertEquals(RideLogReplay.WARM_UP, known.warmUp)
    }

    @Test
    fun `track copy reads back as the same track`() {
        val named = Track("Tr\"ack <1> & 2", track.points)
        val file = GpxParser.parse(RideLogFormat.gpx(named).byteInputStream(), "x")
        assertEquals(named.name, file.name)
        val parsed = file.tracks.single()
        assertEquals(RideLogFormat.fingerprint(named), RideLogFormat.fingerprint(parsed))
        assertEquals(named.name, parsed.name)
    }

    @Test
    fun `line format reads back`() {
        val line = JsonLine().apply { str("s", "a\"b\\c\nd"); num("i", 42); raw("d", 1.0E-7); raw("x", 46.123456789012345); bool("b", true) }.finish()
        val m = JsonLine.parse(line)
        assertEquals("a\"b\\c\nd", m["s"]); assertEquals(42L, m["i"]); assertEquals(1.0E-7, m["d"]); assertEquals(46.123456789012345, m["x"]); assertEquals(true, m["b"])
    }

    @Test
    fun `a line cut off by a crash is skipped, the rest is replayed`() {
        val lines = rideLog(track).toMutableList()
        val nav = lines.indexOfFirst { "\"type\":\"nav\"" in it } + 40
        // Every cut-off version of a line is reported as malformed (never another exception)
        val full = lines[nav]
        for (n in 1 until full.length) assertFailsWith<IllegalArgumentException> { JsonLine.parse(full.substring(0, n)) }
        // Cut off mid-line; after the restart the app ends that line before writing on
        lines[nav] = full.substring(0, full.length / 2)
        val report = RideLogReplay(mapOf(RideLogFormat.fingerprint(track) to track)).replay(lines.asSequence())
        println(RideLogReplay.format(report, "cut-off line"))
        assertEquals(1, report.broken)
        assertTrue(report.ok, "a cut-off line must not change the results of the others")
    }

    @Test
    fun `appending to a log whose last line was cut off starts a new line`() {
        val f = File.createTempFile("ride-log", ".jsonl")
        try {
            f.writeText("{\"type\":\"nav\",\"t\":12")
            RideLogFormat.endLastLine(f)
            f.appendText("{\"type\":\"session\",\"t\":13}\n")
            val lines = f.readLines()
            assertEquals(2, lines.size)
            assertEquals(13L, JsonLine.parse(lines[1])["t"])
            RideLogFormat.endLastLine(f) // complete file: unchanged
            assertEquals(2, f.readLines().size)
            f.writeText(""); RideLogFormat.endLastLine(f); assertEquals(0L, f.length())
        } finally { f.delete() }
    }

    @Test
    fun `fingerprint does not depend on the device language`() {
        val before = Locale.getDefault()
        val root = RideLogFormat.fingerprint(track)
        try {
            for (tag in listOf("fa-IR", "ar-EG", "hi-IN-u-nu-deva")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals(root, RideLogFormat.fingerprint(track), tag)
            }
        } finally { Locale.setDefault(before) }
        assertTrue(root.matches(Regex("[0-9a-f]{8}-[0-9]+")), root)
    }

    /** Replays [lines] on [engine] (already following the track) – number of fixes whose results differ from the log. */
    private fun differingFixes(lines: List<String>, engine: NavigationEngine): Int = lines.map { JsonLine.parse(it) }
        .filter { it["type"] == "nav" }
        .count { r ->
            fun d(k: String) = (r[k] as? Number)?.toDouble()
            val state = engine.update(GpsFix(d("lat")!!, d("lon")!!, d("gpsSpd"), d("brg"), d("acc"), (r["t"] as Number).toLong(),
                altitudeM = d("alt"), receivedAtMs = (r["rx"] as Number).toLong()))
            val now = JsonLine.parse(JsonLine().apply { with(RideLogFormat) { results(state) } }.finish())
            RideLogFormat.RESULT_FIELDS.any { r[it] != now[it] }
        }

    @Test
    fun `after a reset the engine navigates like a fresh one`() {
        val lines = rideLog(track)
        fun usedEngine() = NavigationEngine().apply {
            setTrack(track, false, emptyList())
            // Somewhere else before: riding the far end of the track backwards
            var along = track.lengthMeters
            repeat(40) { i ->
                val p = track.poseAt(along)
                update(GpsFix(p.lat, p.lon, 14.0, (p.bearingDeg + 180) % 360, 5.0, 500_000L + i * 1000L, receivedAtMs = 900_000_000L + i * 1000L))
                along -= 14
            }
        }
        assertTrue(differingFixes(lines, usedEngine()) > 0, "without a reset the earlier ride shows (test is meaningful)")
        assertEquals(0, differingFixes(lines, usedEngine().apply { reset() }))
    }

    /** Real logs in testdata/ridelogs (if any): prints the replay report – differences are information, not a failure. */
    @Test
    fun `report on recorded rides`() {
        val dir = File(System.getProperty("ivan.testdata") ?: "../testdata", "ridelogs")
        val folders = RideLogReplay.logFolders(dir)
        if (folders.isEmpty()) { println("no ride logs in $dir – skipped"); return }
        val tracks = RideLogReplay.loadTracks(listOf(dir, File(dir.parentFile, "gpx")))
        for ((folder, files) in folders) {
            val report = RideLogReplay(tracks).replay(files.asSequence().flatMap { it.readLines() })
            println(RideLogReplay.format(report, "${folder.relativeTo(dir).path.ifEmpty { "." }}: ${files.joinToString { it.name }}"))
        }
    }

    @Test
    fun `ride logs in subfolders are found, each folder on its own`() {
        val root = kotlin.io.path.createTempDirectory("ridelogs").toFile()
        try {
            File(root, "a.jsonl").writeText("")
            File(root, "ridelog").mkdirs(); File(root, "ridelog/ride-log_2026-12-06.jsonl").writeText("")
            File(root, "ridelog/ride-log_2026-12-05.jsonl").writeText("")
            File(root, "ridelog/tracks").mkdirs(); File(root, "ridelog/tracks/x.gpx").writeText("")
            val folders = RideLogReplay.logFolders(root).map { (dir, files) -> dir.relativeTo(root).path to files.map { it.name } }
            assertEquals(listOf("" to listOf("a.jsonl"), "ridelog" to listOf("ride-log_2026-12-05.jsonl", "ride-log_2026-12-06.jsonl")), folders)
        } finally {
            root.deleteRecursively()
        }
    }
}
