package app.ivan.core.ridelog

import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.Track
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavigationEngine
import app.ivan.core.ridelog.RideLogFormat.results
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Replays ride logs: feeds the logged GPS fixes into the current [NavigationEngine], with the track that
 * was followed at that moment, and compares its results with what Ivan computed on the road.
 *
 * Differences mean the navigation now behaves differently on that ride (wanted or not). Fixes right after
 * a module restart without an app restart are not compared ([WARM_UP] fixes): the engine's state from
 * before is unknown. Surface and fuel are not replayed (they need the map files).
 */
class RideLogReplay(private val tracks: Map<String, Track>) {

    class FieldDiff(val field: String) {
        var count = 0
        var maxDelta = 0.0
        /** Runs of consecutive differing fixes: first/last time, along-track position. */
        val runs = mutableListOf<Run>()
    }

    data class Run(val fromMs: Long, var toMs: Long, var fixes: Int, val logged: String?, val replayed: String?, val alongM: Double?)

    class Report {
        var fixes = 0
        var compared = 0
        var warmUp = 0
        var withoutTrack = 0
        /** Unreadable lines (cut off by a crash or an empty battery) – skipped. */
        var broken = 0
        val missingTracks = linkedSetOf<String>()
        /** GPS altitudes held back by the altitude filter, and the range of the ones shown (not compared, for reading). */
        var altitudesHeld = 0
        var shownAltitudes: ClosedFloatingPointRange<Double>? = null
        val diffs = linkedMapOf<String, FieldDiff>()
        val differing get() = diffs.values.sumOf { it.count }
        val ok get() = differing == 0 && missingTracks.isEmpty()
    }

    fun replay(lines: Sequence<String>): Report {
        val report = Report()
        var engine = NavigationEngine()
        var warmUp = 0 // unknown engine state until a session line says otherwise
        var trackKnown = true
        val lastDiffFix = mutableMapOf<String, Int>()

        for (text in lines) {
            if (text.isBlank()) continue
            val rec = try { JsonLine.parse(text) } catch (e: IllegalArgumentException) { report.broken++; continue }
            when (rec["type"]) {
                "session" -> {
                    if (rec["cont"] != true) {
                        // Written at app start (new process, before any fix): fresh engine, compare from the first fix.
                        // Module switched on later: the engine's state is unknown – warm up first.
                        val fresh = (rec["up"] as? Number)?.toLong()?.let { it < FRESH_UP_MS } == true
                        engine = NavigationEngine()
                        warmUp = if (fresh) WARM_UP else 0
                    }
                }
                "track" -> {
                    val fp = rec["fp"] as? String
                    if (fp == null) { engine.setTrack(null, false, emptyList()); trackKnown = true }
                    else {
                        val t = tracks[fp]
                        if (t == null) { report.missingTracks += "${rec["name"]} ($fp)"; trackKnown = false }
                        else { engine.setTrack(t, rec["rev"] == true, emptyList()); trackKnown = true }
                    }
                }
                "nav" -> {
                    val lat = rec.num("lat"); val lon = rec.num("lon"); val t = rec.long("t")
                    if (lat == null || lon == null || t == null) { report.broken++; continue }
                    val fix = GpsFix(
                        lat = lat, lon = lon,
                        speedMps = rec.num("gpsSpd"), bearingDeg = rec.num("brg"), accuracyM = rec.num("acc"),
                        timeMillis = t, simulated = rec["sim"] == true,
                        altitudeM = rec.num("alt"), receivedAtMs = rec.long("rx") ?: t, verticalAccuracyM = rec.num("vacc"),
                    ).sanitized()
                    if (fix == null) { report.broken++; continue } // cleaned like GPS: an impossible position is dropped
                    report.fixes++
                    val state = engine.update(fix)
                    if (fix.altitudeM != null && state.altitudeM == null) report.altitudesHeld++
                    state.altitudeM?.let { a -> report.shownAltitudes = report.shownAltitudes?.let { minOf(it.start, a)..maxOf(it.endInclusive, a) } ?: a..a }
                    if (!trackKnown) { report.withoutTrack++; continue }
                    if (warmUp < WARM_UP) { warmUp++; report.warmUp++; continue }
                    report.compared++
                    val replayed = JsonLine.parse(JsonLine().apply { results(state) }.finish())
                    for (f in RideLogFormat.RESULT_FIELDS) {
                        val a = rec[f]; val b = replayed[f]
                        if (a == b) continue
                        val d = report.diffs.getOrPut(f) { FieldDiff(f) }
                        d.count++
                        if (a is Number && b is Number) d.maxDelta = maxOf(d.maxDelta, abs(a.toDouble() - b.toDouble()))
                        val run = d.runs.lastOrNull()
                        if (run != null && lastDiffFix[f] == report.fixes - 1) { run.toMs = fix.timeMillis; run.fixes++ }
                        else d.runs += Run(fix.timeMillis, fix.timeMillis, 1, a?.toString(), b?.toString(), (rec["along"] as? Number)?.toDouble())
                        lastDiffFix[f] = report.fixes
                    }
                }
            }
        }
        return report
    }

    companion object {
        const val WARM_UP = 30
        /** A session line written this soon after the process start comes from the app start. */
        const val FRESH_UP_MS = 15_000L

        /**
         * Ride logs under [root], by folder – each folder is one continuous history (a ride can cross midnight),
         * in date order. Subfolders count too: `adb pull …/ridelog testdata/ridelogs` puts them in `ridelog/`.
         */
        fun logFolders(root: File): List<Pair<File, List<File>>> =
            root.walkTopDown().filter { it.isFile && it.name.endsWith(".jsonl") }
                .groupBy { it.parentFile }.toSortedMap().map { (dir, files) -> dir to files.sortedBy { it.name } }

        /** Tracks by fingerprint from GPX files in the given folders (recursively). */
        fun loadTracks(dirs: List<File>): Map<String, Track> = buildMap {
            for (dir in dirs) dir.walkTopDown().filter { it.isFile && it.extension.equals("gpx", true) }.forEach { f ->
                runCatching { f.inputStream().buffered().use { GpxParser.parse(it, f.nameWithoutExtension) } }
                    .onSuccess { gpx -> gpx.tracks.forEach { put(RideLogFormat.fingerprint(it), it) } }
            }
        }

        fun format(report: Report, title: String): String = buildString {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            appendLine("== $title")
            appendLine("fixes ${report.fixes} · compared ${report.compared} · warm-up ${report.warmUp} · without track ${report.withoutTrack}")
            report.shownAltitudes?.let { appendLine("altitude shown %.0f…%.0f m · held back %d".format(Locale.US, it.start, it.endInclusive, report.altitudesHeld)) }
            if (report.broken > 0) appendLine("skipped ${report.broken} unreadable lines (cut off by a crash or an empty battery?)")
            for (m in report.missingTracks) appendLine("MISSING TRACK $m – put its GPX next to the log (tracks/) or into testdata/gpx")
            if (report.diffs.isEmpty()) { appendLine(if (report.compared > 0) "no differences" else "nothing compared"); return@buildString }
            for (d in report.diffs.values) {
                append("DIFF ${d.field}: ${d.count} fixes in ${d.runs.size} runs")
                if (d.maxDelta > 0) append(", max Δ ${"%.1f".format(Locale.US, d.maxDelta)}")
                appendLine()
                for (r in d.runs.take(10)) {
                    append("   ${time.format(Date(r.fromMs))} ")
                    append("(${r.fixes} fixes) logged ${r.logged ?: "-"} → now ${r.replayed ?: "-"}")
                    r.alongM?.let { append(" at km ${"%.2f".format(Locale.US, it / 1000)}") }
                    appendLine()
                }
                if (d.runs.size > 10) appendLine("   … ${d.runs.size - 10} more")
            }
        }

        private fun Map<String, Any?>.num(k: String) = (this[k] as? Number)?.toDouble()
        private fun Map<String, Any?>.long(k: String) = (this[k] as? Number)?.toLong()
    }
}

/**
 * Command line: `./gradlew :core:replay --args="<log files or folders> [--gpx <folder>]…"`.
 * Default: testdata/ridelogs (with subfolders, each replayed on its own). Tracks are found next to the logs (tracks/), in testdata/gpx and in --gpx folders.
 * Exit code 1 if anything differs or a track is missing.
 */
fun main(args: Array<String>) {
    val inputs = mutableListOf<File>()
    val gpxDirs = mutableListOf(File("testdata/gpx"))
    var i = 0
    while (i < args.size) {
        if (args[i] == "--gpx") { gpxDirs += File(args[i + 1]); i += 2 } else { inputs += File(args[i]); i++ }
    }
    if (inputs.isEmpty()) inputs += File("testdata/ridelogs")

    // Logs in a folder are one continuous history (a ride can cross midnight) – replayed together in date order
    val groups = inputs.flatMap { f ->
        if (f.isDirectory) RideLogReplay.logFolders(f).ifEmpty { listOf(f to emptyList()) }
        else listOf(f.absoluteFile.parentFile to listOf(f))
    }
    gpxDirs += groups.map { it.first }
    val replay = RideLogReplay(RideLogReplay.loadTracks(gpxDirs.filter { it.isDirectory }))

    var ok = true
    for ((dir, files) in groups) {
        if (files.isEmpty()) { println("no ride logs (*.jsonl) in $dir"); ok = false; continue }
        val lines = files.asSequence().flatMap { it.bufferedReader().lineSequence() }
        val report = replay.replay(lines)
        println(RideLogReplay.format(report, files.joinToString { it.name }))
        ok = ok && report.ok
    }
    if (!ok) kotlin.system.exitProcess(1)
}
