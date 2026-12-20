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
    @AfterEach fun reset() { TrackRecorder.stop(); PositionFiles.sdkInt = 36 }

    private fun fix(i: Int, accuracy: Double = 5.0) = GpsFix(46.0 + i * 0.0002, 14.0, 10.0, 0.0, accuracy, 1_000_000L + i * 2000L, altitudeM = 300.0 + i)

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
        for (i in 0 until 3) TrackRecorder.onFix(fix(i))
        val first = assertNotNull(TrackRecorder.stop())

        TrackRecorder.recordSimulated = true
        try {
            TrackRecorder.start()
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
}
