package app.ivan.recording

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import app.ivan.core.GeoPoint
import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.GpxRecording
import app.ivan.core.nav.GpsFix
import app.ivan.module.MapFrame
import app.ivan.module.PositionFiles
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Preferences in memory (strings, longs, doubles as strings – what the recorder uses). */
private class Prefs : SharedPreferences {
    val v = HashMap<String, Any?>()
    override fun getAll(): Map<String, *> = HashMap(v)
    override fun getString(k: String, d: String?) = v[k] as String? ?: d
    override fun getStringSet(k: String, d: Set<String>?) = d
    override fun getInt(k: String, d: Int) = v[k] as Int? ?: d
    override fun getLong(k: String, d: Long) = v[k] as Long? ?: d
    override fun getFloat(k: String, d: Float) = v[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean) = v[k] as Boolean? ?: d
    override fun contains(k: String) = k in v
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit() = object : SharedPreferences.Editor {
        val ops = mutableListOf<() -> Unit>()
        override fun putString(k: String, x: String?) = apply { ops += { v[k] = x } }
        override fun putStringSet(k: String, x: Set<String>?) = apply { ops += { v[k] = x } }
        override fun putInt(k: String, x: Int) = apply { ops += { v[k] = x } }
        override fun putLong(k: String, x: Long) = apply { ops += { v[k] = x } }
        override fun putFloat(k: String, x: Float) = apply { ops += { v[k] = x } }
        override fun putBoolean(k: String, x: Boolean) = apply { ops += { v[k] = x } }
        override fun remove(k: String) = apply { ops += { v.remove(k) } }
        override fun clear() = apply { ops += { v.clear() } }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() = ops.forEach { it() }
    }
}

private class Ctx(val root: File) : ContextWrapper(null) {
    val prefs = HashMap<String, Prefs>()
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs.getOrPut(name) { Prefs() }
    override fun getFilesDir() = File(root, "files").apply { mkdirs() }
    override fun getExternalFilesDir(type: String?) = File(root, "external").apply { mkdirs() }
    override fun getApplicationContext(): Context = this
}

class RecordingTest {
    @TempDir lateinit var tmp: File

    @BeforeEach fun sdk() { PositionFiles.sdkInt = 36 }
    @AfterEach fun reset() { TrackRecorder.openWriter = ::FileRecordingWriter; TrackRecorder.stop(); PositionFiles.sdkInt = 36 }

    private fun fix(i: Int, accuracy: Double = 5.0) = GpsFix(46.0 + i * 0.0002, 14.0, 10.0, 0.0, accuracy, 1_000_000L + i * 2000L, altitudeM = 300.0 + i)

    /** The GPS started 20 s before [fix] number [i] – the fixes of its first 20 s are not recorded (R5). */
    private fun gpsRunning(i: Int = 0) {
        val t = 1_000_000L + i * 2000L
        TrackRecorder.onFix(fix(i).copy(timeMillis = 0, receivedAtMs = 0)) // whatever ran before: a new start follows
        for (s in t - 20_000 until t step 1000) TrackRecorder.onFix(fix(i).copy(timeMillis = s, receivedAtMs = s))
    }

    private fun waitResumed() {
        val t0 = System.currentTimeMillis()
        while (TrackRecorder.stats.value?.resuming == true && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10)
    }

    @Test
    fun `a ride is recorded as valid GPX, bad fixes left out`() {
        val ctx = Ctx(tmp)
        TrackRecorder.init(ctx)
        assertFalse(TrackRecorder.recording.value)
        TrackRecorder.start()
        assertTrue(TrackRecorder.recording.value)
        gpsRunning()
        for (i in 0 until 5) TrackRecorder.onFix(fix(i))
        TrackRecorder.onFix(fix(5, accuracy = 80.0))
        TrackRecorder.onFix(fix(6).copy(simulated = true))
        val s = assertNotNull(TrackRecorder.stats.value)
        assertEquals(5, s.points)
        assertEquals(4 * 22.2, s.distanceM, 1.0)
        assertEquals(5, TrackRecorder.path.size)

        val file = assertNotNull(TrackRecorder.stop())
        assertFalse(TrackRecorder.recording.value)
        val gpx = file.inputStream().use { GpxParser.parse(it, "x") }
        assertEquals(5, gpx.tracks.single().points.size)
        assertEquals(listOf(file), TrackRecorder.list(ctx))
        assertEquals(88.9, TrackRecorder.lengthM(ctx, file), 1.0)
        assertEquals(88.9, TrackRecorder.lengthM(ctx, file), 1.0) // from the cache
        TrackRecorder.delete(ctx, file)
        assertTrue(TrackRecorder.list(ctx).isEmpty())
    }

    @Test
    fun `the first 20 s after a GPS start are not recorded - the receiver can be far off then (ride 2026-12-18, R5)`() {
        TrackRecorder.init(Ctx(tmp))
        TrackRecorder.start()
        // 16 s 2 km off with a good claimed accuracy, a minute without fixes, then the right place
        val off = 0.018
        TrackRecorder.onFix(fix(0).copy(timeMillis = 0, receivedAtMs = 0))
        for (s in 0 until 16) TrackRecorder.onFix(fix(s).copy(lat = 46.0 + off + s * 1e-5, timeMillis = 100_000L + s * 1000, receivedAtMs = 100_000L + s * 1000))
        assertEquals(0, TrackRecorder.stats.value!!.points)
        // Back after 60 s: a new start again – recorded from 20 s on
        val t = 176_000L
        for (s in 0 until 30) TrackRecorder.onFix(fix(s).copy(timeMillis = t + s * 1000, receivedAtMs = t + s * 1000))
        val gpx = assertNotNull(TrackRecorder.stop()).readText()
        val lats = Regex("""lat="([0-9.]+)"""").findAll(gpx).map { it.groupValues[1].toDouble() }.toList()
        assertTrue(lats.isNotEmpty() && lats.all { it < 46.0 + off / 2 }, "none of the wrong positions")
        assertEquals(10, lats.size, "20 s settling, then 10 fixes 1 s apart")

        // The GPS kept running while not recording: a recording started then records at once
        TrackRecorder.start()
        TrackRecorder.onFix(fix(29).copy(timeMillis = t + 30_000, receivedAtMs = t + 30_000))
        assertEquals(1, TrackRecorder.stats.value!!.points)
        TrackRecorder.stop()
    }

    @Test
    fun `a recording without points is not kept`() {
        TrackRecorder.init(Ctx(tmp))
        TrackRecorder.start()
        TrackRecorder.onFix(fix(0))
        assertNull(TrackRecorder.stop())
        assertTrue(TrackRecorder.dir(Ctx(tmp)).list()!!.isEmpty())
    }

    @Test
    fun `a damaged interrupted recording continues, and stopping it while it is read back does not throw`() {
        val ctx = Ctx(tmp)
        val dir = TrackRecorder.dir(ctx)
        val file = File(dir, "Ride_y.gpx").apply {
            writeText(GpxRecording.header("Ride") + GpxRecording.point(46.0, 14.0, null, 0L) +
                "<trkpt lat=\"46.1.2\" lon=\"14.0\"><time>x</time></trkpt>\n" + GpxRecording.point(46.001, 14.0, null, 1000L))
        }
        val prefs = ctx.getSharedPreferences("recording", 0)
        prefs.edit().putString("file", file.name).putLong("startedAt", 5L).apply()
        TrackRecorder.init(ctx)
        waitResumed()
        assertEquals(2, TrackRecorder.stats.value!!.points, "the damaged line is skipped")
        assertNotNull(TrackRecorder.stop())
        // Stopped right away, while the file is still being read back (a long ride: reading takes a while)
        file.writeText(buildString {
            append(GpxRecording.header("Ride"))
            for (i in 0 until 60_000) append(GpxRecording.point(46.0 + i * 1e-5, 14.0, null, i * 1000L))
            append("<trkpt lat=\"46.1.2\" lon=\"14.0\">\n")
        })
        prefs.edit().putString("file", file.name).putLong("startedAt", 5L).apply()
        TrackRecorder.init(ctx)
        assertEquals(file, TrackRecorder.stop(), "kept, finished with the footer")
        assertFalse(TrackRecorder.recording.value)
        // The reading finishes later and leaves the stopped recording alone
        Thread.sleep(1500)
        assertTrue(GpxRecording.isFinished(file.readText()))
        assertFalse(TrackRecorder.recording.value)
        assertNull(TrackRecorder.stats.value)
    }

    @Test
    fun `lengths of finished recordings are remembered per file version and forgotten on delete`() {
        val ctx = Ctx(tmp)
        val file = File(TrackRecorder.dir(ctx), "Ride_z.gpx").apply {
            writeText(GpxRecording.header("Ride") + (0 until 3).joinToString("") { GpxRecording.point(46.0 + it * 0.001, 14.0, null, 1000L * it) } + GpxRecording.FOOTER)
        }
        val m = TrackRecorder.lengthM(ctx, file)
        assertEquals(222.6, m, 1.0)
        val cache = ctx.getSharedPreferences("recording_lengths", 0)
        assertTrue(cache.getString(file.name, null)!!.endsWith(";$m"))
        // The cached value is used while the file is unchanged
        cache.edit().putString(file.name, "${file.lastModified()}:${file.length()};1234.0").apply()
        assertEquals(1234.0, TrackRecorder.lengthM(ctx, file))
        assertTrue(TrackRecorder.list(ctx).contains(file))
        TrackRecorder.delete(ctx, file)
        assertFalse(file.exists()); assertNull(cache.getString(file.name, null))
    }

    @Test
    fun `an interrupted recording continues in a new segment`() {
        val ctx = Ctx(tmp)
        // State after a crash: the file has a header and points, but no footer
        val dir = TrackRecorder.dir(ctx)
        val file = File(dir, "Ride_x.gpx").apply {
            writeText(GpxRecording.header("Ride") + (0 until 3).joinToString("") { GpxRecording.point(46.0 + it * 0.0002, 14.0, null, 1000L * it) })
        }
        ctx.getSharedPreferences("recording", 0).edit().putString("file", file.name).putLong("startedAt", 5L).apply()
        TrackRecorder.init(ctx)
        assertTrue(TrackRecorder.recording.value)
        waitResumed()
        assertEquals(3, TrackRecorder.stats.value!!.points)
        assertEquals(5L, TrackRecorder.stats.value!!.startedAtMs)
        gpsRunning(10)
        for (i in 10 until 13) TrackRecorder.onFix(fix(i))
        val done = assertNotNull(TrackRecorder.stop())
        val segments = done.bufferedReader().useLines { GpxRecording.readSegments(it) }
        assertEquals(listOf(3, 3), segments.map { it.size })
        assertEquals(6, done.inputStream().use { GpxParser.parse(it, "x") }.tracks.flatMap { it.points }.size, "valid GPX")
    }

    @Test
    fun `recordings are kept where USB reaches them from Android 11 on, internal on Android 10`() {
        val ctx = Ctx(tmp)
        assertEquals(File(tmp, "external/recordings"), TrackRecorder.dir(ctx))
        PositionFiles.sdkInt = 29
        assertEquals(File(tmp, "files/recordings"), TrackRecorder.dir(ctx))
        assertTrue(storageHint(internal = true, "app.ivan").startsWith("Kept in Ivan's internal storage"))
        assertEquals("Folder: Android/data/app.ivan/files/recordings – reachable over USB, not by other apps.", storageHint(internal = false, "app.ivan"))
    }

    private fun unfinished(f: File) = f.apply {
        parentFile.mkdirs()
        writeText(GpxRecording.header("Ride") + (0 until 3).joinToString("") { GpxRecording.point(46.0 + it * 0.0002, 14.0, null, 1000L * it) })
    }

    @Test
    fun `recordings of earlier versions move from internal storage, the running one continues there`() {
        val ctx = Ctx(tmp)
        val old = File(tmp, "files/recordings")
        val done = File(old, "Ride_a.gpx").apply { parentFile.mkdirs(); writeText(GpxRecording.header("A") + GpxRecording.FOOTER); setLastModified(1_700_000_000_000L) }
        val running = unfinished(File(old, "Ride_b.gpx"))
        ctx.getSharedPreferences("recording", 0).edit().putString("file", running.name).putLong("startedAt", 5L).apply()
        TrackRecorder.init(ctx)
        assertTrue(TrackRecorder.recording.value, "shown as running at once")
        waitResumed()
        val dir = TrackRecorder.dir(ctx)
        assertEquals(File(dir, "Ride_b.gpx"), TrackRecorder.stats.value!!.file)
        assertEquals(3, TrackRecorder.stats.value!!.points)
        assertEquals(listOf(File(dir, "Ride_a.gpx")), TrackRecorder.list(ctx))
        assertEquals(1_700_000_000_000L, File(dir, "Ride_a.gpx").lastModified(), "the list is sorted by it")
        assertFalse(old.exists(), "old folder emptied and removed")
        assertFalse(done.exists())
        gpsRunning(20)
        TrackRecorder.onFix(fix(20))
        val stopped = assertNotNull(TrackRecorder.stop())
        assertEquals(File(dir, "Ride_b.gpx"), stopped)
        assertTrue(GpxRecording.isFinished(stopped.readText()))
    }

    @Test
    fun `stopped at once after the start, the recording still ends finished in its new place`() {
        val ctx = Ctx(tmp)
        val running = unfinished(File(tmp, "files/recordings/Ride_c.gpx"))
        ctx.getSharedPreferences("recording", 0).edit().putString("file", running.name).putLong("startedAt", 5L).apply()
        TrackRecorder.init(ctx)
        val stopped = assertNotNull(TrackRecorder.stop())
        assertEquals(File(TrackRecorder.dir(ctx), "Ride_c.gpx"), stopped)
        Thread.sleep(300) // the background move/read finds it stopped
        assertTrue(GpxRecording.isFinished(stopped.readText()), stopped.readText().takeLast(60))
        assertFalse(TrackRecorder.recording.value)
    }

    @Test
    fun `a running recording that is in neither place is let go`() {
        val ctx = Ctx(tmp)
        File(tmp, "files/recordings/Ride_other.gpx").apply { parentFile.mkdirs(); writeText(GpxRecording.header("O") + GpxRecording.FOOTER) }
        ctx.getSharedPreferences("recording", 0).edit().putString("file", "Ride_gone.gpx").putLong("startedAt", 5L).apply()
        TrackRecorder.init(ctx)
        val t0 = System.currentTimeMillis()
        while (TrackRecorder.recording.value && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10)
        assertFalse(TrackRecorder.recording.value)
        assertNull(ctx.getSharedPreferences("recording", 0).getString("file", null))
        assertEquals(listOf("Ride_other.gpx"), TrackRecorder.list(ctx).map { it.name })
        // Nothing running and nothing left over: no move
        TrackRecorder.init(ctx)
        assertFalse(TrackRecorder.recording.value)
    }

    @Test
    fun `the breadcrumb thins points per zoom, skips chunks off screen and never joins segments`() {
        val p = RecordedPath()
        val pts = List(1000) { GeoPoint(46.0 + it * 0.0001, 14.0) }
        p.reset(listOf(pts.take(500), pts.drop(500)))
        assertEquals(1000, p.size)
        fun visit(zoom: Int, minX: Double = 0.0, minY: Double = 0.0, maxX: Double = 1.0, maxY: Double = 1.0): Pair<Int, Int> {
            var moves = 0; var lines = 0
            p.visit(zoom, minX, minY, maxX, maxY, { _, _ -> moves++ }, { _, _ -> lines++ })
            return moves to lines
        }
        val (movesFar, linesFar) = visit(5)
        val (movesNear, linesNear) = visit(17)
        assertTrue(linesFar < 20, "zoom 5: $linesFar lines")
        assertTrue(linesNear > 900, "zoom 17: $linesNear lines")
        assertTrue(movesNear >= 2, "two segments")
        assertTrue(movesFar >= 2)
        // A box far away: nothing
        assertEquals(0 to 0, visit(17, 0.9, 0.9, 1.0, 1.0))
        // Newest point always connected
        p.add(46.1, 14.0, false)
        var last: Pair<Double, Double>? = null
        p.visit(5, 0.0, 0.0, 1.0, 1.0, { x, y -> last = x to y }, { x, y -> last = x to y })
        assertEquals(MapFrame.mercatorX(14.0) to MapFrame.mercatorY(46.1), last)
        p.reset(emptyList())
        assertEquals(0 to 0, visit(10))
    }

    @Test
    fun `a long ride grows the breadcrumb beyond its first buffers and keeps every point at close zoom`() {
        val p = RecordedPath()
        repeat(3000) { p.add(46.0 + it * 0.0001, 14.0, false) } // > 1024 points, > 16 chunks at zoom 17
        assertEquals(3000, p.size)
        var lines = 0
        p.visit(17, 0.0, 0.0, 1.0, 1.0, { _, _ -> }, { _, _ -> lines++ })
        assertTrue(lines >= 2999 - 3000 / RecordedPath.CHUNK, "zoom 17: $lines lines")
        var last: Pair<Double, Double>? = null
        p.visit(17, 0.0, 0.0, 1.0, 1.0, { x, y -> last = x to y }, { x, y -> last = x to y })
        assertEquals(MapFrame.mercatorX(14.0) to MapFrame.mercatorY(46.0 + 2999 * 0.0001), last)
    }

    @Test
    fun `looking back at an earlier part of the ride draws no line to the current position`() {
        val p = RecordedPath()
        p.reset(listOf(List(1000) { GeoPoint(46.0 + it * 0.0001, 14.0) })) // 110 km northwards
        // Only the first ~10 km on screen
        val minX = MapFrame.mercatorX(13.99); val maxX = MapFrame.mercatorX(14.01)
        val minY = MapFrame.mercatorY(46.01); val maxY = MapFrame.mercatorY(45.999)
        var maxLat = 0.0
        p.visit(17, minX, minY, maxX, maxY, { _, y -> maxLat = maxOf(maxLat, lat(y)) }, { _, y -> maxLat = maxOf(maxLat, lat(y)) })
        assertTrue(maxLat < 46.02, "nothing drawn far outside the view: reached $maxLat")
        // The end of the ride on screen: its newest point is still connected
        val near = MapFrame.mercatorY(46.0999)
        var last: Double? = null
        p.visit(17, minX, near - 0.001, maxX, near + 0.001, { _, y -> last = y }, { _, y -> last = y })
        assertEquals(MapFrame.mercatorY(46.0 + 999 * 0.0001), last)
    }

    private fun lat(mercY: Double) = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(Math.PI * (1 - 2 * mercY))))

    @Test
    fun `two rides in the same minute get their own files, simulated rides only in debug builds`() {
        val ctx = Ctx(tmp)
        TrackRecorder.init(ctx)
        TrackRecorder.start()
        // Starting again while one runs changes nothing
        val running = TrackRecorder.stats.value!!.file
        TrackRecorder.start()
        assertEquals(running, TrackRecorder.stats.value!!.file)
        gpsRunning()
        for (i in 0 until 3) TrackRecorder.onFix(fix(i))
        val first = assertNotNull(TrackRecorder.stop())

        TrackRecorder.recordSimulated = true
        try {
            TrackRecorder.start()
            gpsRunning()
            for (i in 0 until 3) TrackRecorder.onFix(fix(i).copy(simulated = true))
            val second = assertNotNull(TrackRecorder.stop(), "debug build: a simulated ride is recorded")
            if (first.name.removeSuffix(".gpx") == second.name.removeSuffix(" (2).gpx")) assertTrue(second.name.endsWith(" (2).gpx"))
            assertTrue(first != second && first.exists() && second.exists())
        } finally {
            TrackRecorder.recordSimulated = false
        }
        // Not recording: fixes are ignored, stop returns nothing
        TrackRecorder.onFix(fix(9))
        assertNull(TrackRecorder.stop())
    }

    @Test
    fun `a running recording whose file is gone is not continued`() {
        // Ivan died during a ride and the file was deleted meanwhile (USB, file manager)
        val ctx = Ctx(tmp)
        val prefs = ctx.getSharedPreferences("recording", 0)
        prefs.edit().putString("file", "Ride_gone.gpx").putLong("startedAt", 5L).apply()
        TrackRecorder.init(ctx)
        assertFalse(TrackRecorder.recording.value)
        assertNull(prefs.getString("file", null), "and forgotten for good")
    }

    /** A storage with [free] bytes left; writes beyond that fail like a full disk. */
    private class Storage(var free: Int) {
        var broken = false
        fun open(f: File): RecordingWriter {
            if (broken) throw java.io.IOException("ENOSPC")
            val w = FileRecordingWriter(f)
            return object : RecordingWriter {
                override fun write(text: String) {
                    if (text.length > free) throw java.io.IOException("ENOSPC")
                    w.write(text); free -= text.length
                }
                override fun close() = w.close()
            }
        }
    }

    private fun points(f: File) = f.inputStream().use { GpxParser.parse(it, "x") }.tracks.flatMap { it.points }.size

    @Test
    fun `a full storage is shown, and the recording goes on in a new segment when there is space (Review 21 A1)`() {
        val ctx = Ctx(tmp)
        val storage = Storage(Int.MAX_VALUE)
        TrackRecorder.openWriter = storage::open
        TrackRecorder.init(ctx)
        assertTrue(TrackRecorder.start())
        gpsRunning()
        for (i in 0 until 5) TrackRecorder.onFix(fix(i))
        storage.free = 10
        for (i in 5 until 10) TrackRecorder.onFix(fix(i))
        val full = TrackRecorder.stats.value!!
        assertTrue(full.failed); assertTrue(TrackRecorder.recording.value, "still wanted")
        assertEquals(5, full.points); assertEquals(4 * 22.2, full.distanceM, 1.0)
        storage.free = Int.MAX_VALUE
        for (i in 10 until 13) TrackRecorder.onFix(fix(i))
        val s = TrackRecorder.stats.value!!
        assertFalse(s.failed); assertEquals(8, s.points)
        assertEquals(6 * 22.2, s.distanceM, 1.0, "nothing counted across the gap")
        val file = assertNotNull(TrackRecorder.stop())
        assertEquals(listOf(5, 3), file.bufferedReader().useLines { GpxRecording.readSegments(it) }.map { it.size })
        assertEquals(8, points(file), "valid GPX")
    }

    @Test
    fun `stopped on a full storage the file is still valid GPX, or is finished later`() {
        val ctx = Ctx(tmp)
        val storage = Storage(Int.MAX_VALUE)
        TrackRecorder.openWriter = storage::open
        TrackRecorder.init(ctx); TrackRecorder.start(); gpsRunning()
        for (i in 0 until 5) TrackRecorder.onFix(fix(i))
        var tries = 0
        TrackRecorder.openWriter = { if (tries++ == 0) throw java.io.IOException("ENOSPC") else FileRecordingWriter(it) }
        assertEquals(4, points(assertNotNull(TrackRecorder.stop())), "the last point made room for the footer")

        // Not even that fits: finished when the recordings are listed with space again
        TrackRecorder.openWriter = storage::open
        TrackRecorder.start()
        for (i in 5 until 10) TrackRecorder.onFix(fix(i))
        storage.broken = true
        val file = assertNotNull(TrackRecorder.stop())
        assertFalse(isFinished(file))
        assertTrue(file in TrackRecorder.list(ctx)); assertFalse(isFinished(file))
        storage.broken = false
        assertTrue(file in TrackRecorder.list(ctx)); assertTrue(isFinished(file))
        assertEquals(4, points(file))
    }

    @Test
    fun `listing the recordings leaves the running one alone`() {
        val ctx = Ctx(tmp)
        TrackRecorder.init(ctx); TrackRecorder.start(); gpsRunning()
        for (i in 0 until 3) TrackRecorder.onFix(fix(i))
        assertTrue(TrackRecorder.list(ctx).isEmpty())
        assertFalse(isFinished(TrackRecorder.stats.value!!.file))
        for (i in 3 until 5) TrackRecorder.onFix(fix(i))
        assertEquals(5, points(TrackRecorder.stop()!!))
    }

    @Test
    fun `without space a recording does not start`() {
        val ctx = Ctx(tmp)
        TrackRecorder.openWriter = Storage(10)::open
        TrackRecorder.init(ctx)
        assertFalse(TrackRecorder.start())
        assertFalse(TrackRecorder.recording.value)
        assertTrue(TrackRecorder.dir(ctx).list()!!.isEmpty(), "no empty file left")
    }

    @Test
    fun `an interrupted recording that can not be opened says so and goes on later (Review 21 B3)`() {
        val ctx = Ctx(tmp)
        val file = unfinished(File(TrackRecorder.dir(ctx), "Ride_x.gpx"))
        ctx.getSharedPreferences("recording", 0).edit().putString("file", file.name).putLong("startedAt", 5L).apply()
        val storage = Storage(Int.MAX_VALUE).apply { broken = true }
        TrackRecorder.openWriter = storage::open
        TrackRecorder.init(ctx); waitResumed()
        val s = TrackRecorder.stats.value!!
        assertTrue(s.failed); assertFalse(s.resuming); assertEquals(3, s.points)
        storage.broken = false
        gpsRunning(10)
        for (i in 10 until 13) TrackRecorder.onFix(fix(i))
        assertFalse(TrackRecorder.stats.value!!.failed)
        val done = TrackRecorder.stop()!!
        assertEquals(listOf(3, 3), done.bufferedReader().useLines { GpxRecording.readSegments(it) }.map { it.size })
        assertEquals(6, points(done))
    }

    @Test
    fun `a write that fails on the device leaves no half line`() {
        // /dev/full takes nothing, like a full disk
        val w = FileRecordingWriter(File("/dev/full"))
        kotlin.test.assertFailsWith<java.io.IOException> { w.write("x") }
        w.close()
    }
}
