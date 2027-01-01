package app.ivan.ridelog

import android.content.Context
import android.content.ContextWrapper
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.nav.DisplayPose
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavState
import app.ivan.core.ridelog.JsonLine
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.module.FrameStats
import app.ivan.module.ModuleHost
import app.ivan.module.ReplayStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class Ctx(val root: File) : ContextWrapper(null) {
    override fun getFilesDir() = File(root, "files").apply { mkdirs() }
    override fun getExternalFilesDir(type: String?) = File(root, "external").apply { mkdirs() }
    override fun getApplicationContext(): Context = this
    override fun getPackageName() = "app.ivan"
    val prefs = MemPrefs()
    override fun getSharedPreferences(name: String?, mode: Int): android.content.SharedPreferences = prefs
}

private class ValuesHost(override val logValues: Flow<Pair<String, Map<String, Double>>>) : ModuleHost {
    override val context: Context get() = error("unused")
    override val debugBuild = false
    override fun startGps() = Unit
    override fun redrawMap() = Unit
    override fun addTrack(file: File) = ""
    override fun replay(steps: List<ReplayStep>, speed: Double) = Unit
    override fun stopReplay() = Unit
    override val replaying = MutableStateFlow(false)
}

class RideLogTest {
    @TempDir lateinit var tmp: File

    private val track = Track("TET", List(5) { TrackPoint(46.0 + it * 0.001, 14.0) })
    private val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun nav(timeMs: Long) = GpsFix(46.0, 14.0, 5.0, 0.0, 3.0, timeMs).let { f ->
        NavState(f, 5.0, DisplayPose(46.0, 14.0, null), DisplayPose(46.0, 14.0, null), false, 17, null, null, null, false, false)
    }

    private fun types(f: File) = f.readLines().map { JsonLine.parse(it)["type"] }

    // Android 11+ unless a test says otherwise (the JVM's android.jar reports 0)
    @org.junit.jupiter.api.BeforeEach fun sdk() { RideLog.sdkInt = 36 }

    @AfterEach fun stop() { RideLog.stop(); RideLog.awaitWritten(); RideLog.sdkInt = 36 }

    @Test
    fun `logs session, track with a copy, fixes and frames into today's file`() {
        val ctx = Ctx(tmp)
        RideLog.start(ctx)
        RideLog.onTrack(track, true)
        val now = System.currentTimeMillis()
        RideLog.onNavigation(nav(now))
        RideLog.onFrames(FrameStats(60_000, 2000, 10, 0, 16, 30, 120))
        RideLog.awaitWritten()
        val file = File(RideLog.dir(ctx), "ride-log_${day.format(Date(now))}.jsonl")
        assertEquals(listOf(file), RideLog.list(ctx))
        assertEquals(listOf("session", "track", "nav", "frames"), types(file))
        val t = JsonLine.parse(file.readLines()[1])
        assertEquals(RideLogFormat.fingerprint(track), t["fp"]); assertEquals(true, t["rev"])
        assertTrue(File(RideLog.dir(ctx), "tracks/${RideLogFormat.fingerprint(track)}.gpx").isFile, "track copy for replays")
    }

    @Test
    fun `engine data is logged on every change and once without values when the connection ends`() = runBlocking {
        val ctx = Ctx(tmp)
        RideLog.start(ctx)
        val none = "engine" to emptyMap<String, Double>()
        RideLogModule.logValues(ValuesHost(flowOf(none, "engine" to mapOf("speed" to 50.0), "engine" to mapOf("speed" to 51.0), none, none)))
        RideLog.awaitWritten()
        val lines = RideLog.list(ctx).single().readLines().map { JsonLine.parse(it) }.filter { it["type"] == "engine" }
        assertEquals(listOf(50.0, 51.0, null), lines.map { it["speed"] })
    }

    @Test
    fun `a wrong device clock does not tear the log apart`() {
        val ctx = Ctx(tmp)
        RideLog.start(ctx)
        RideLog.onTrack(track, false)
        val gps = System.currentTimeMillis() + 3 * 86_400_000L
        repeat(20) { RideLog.onNavigation(nav(gps + it * 1000)); RideLog.onFrames(FrameStats(60_000, 2000, 10, 0, 16, 30, 120)) }
        RideLog.awaitWritten()
        // What came before the first position is in the clock's file, all the rest in the file of the GPS day
        val ride = File(RideLog.dir(ctx), "ride-log_${day.format(Date(gps))}.jsonl")
        assertEquals(listOf("session", "track", "nav", "frames"), types(ride).filter { it != "device" }.take(4))
        assertEquals(2, RideLog.list(ctx).size)
        assertEquals(2, RideLog.list(ctx).sumOf { f -> types(f).count { it == "session" } })
        assertEquals(20, types(ride).count { it == "frames" })
    }

    @Test
    fun `a track copy that cannot be written does not stop the log`() {
        val ctx = Ctx(tmp)
        File(RideLog.dir(ctx), "tracks").writeText("a file where the folder should be")
        RideLog.start(ctx)
        RideLog.onTrack(track, false)
        val now = System.currentTimeMillis()
        RideLog.onNavigation(nav(now))
        RideLog.awaitWritten()
        assertEquals(listOf("session", "track", "nav"), types(File(RideLog.dir(ctx), "ride-log_${day.format(Date(now))}.jsonl")))
    }

    @Test
    fun `a new day's file and a file deleted meanwhile start with session and track again`() {
        val ctx = Ctx(tmp)
        RideLog.start(ctx)
        RideLog.onTrack(track, false)
        val now = System.currentTimeMillis()
        RideLog.onNavigation(nav(now + 86_400_000L))
        RideLog.awaitWritten()
        val tomorrow = File(RideLog.dir(ctx), "ride-log_${day.format(Date(now + 86_400_000L))}.jsonl")
        assertEquals(listOf("session", "track", "nav"), types(tomorrow))
        assertEquals(true, JsonLine.parse(tomorrow.readLines()[0])["cont"])
        assertEquals(RideLogFormat.fingerprint(track), JsonLine.parse(tomorrow.readLines()[1])["fp"])
        tomorrow.delete()
        RideLog.onNavigation(nav(now + 86_400_000L))
        RideLog.awaitWritten()
        assertEquals(listOf("session", "track", "nav"), types(tomorrow))
    }

    @Test
    fun `a log file that cannot be written does not stop the log`() {
        val ctx = Ctx(tmp)
        val now = System.currentTimeMillis()
        val today = File(RideLog.dir(ctx), "ride-log_${day.format(Date(now))}.jsonl").apply { mkdirs() } // a folder in its way
        RideLog.start(ctx)
        RideLog.onNavigation(nav(now))
        RideLog.awaitWritten()
        assertTrue(today.isDirectory)
        today.delete()
        RideLog.onNavigation(nav(now))
        RideLog.awaitWritten()
        assertEquals(listOf("session", "track", "nav"), types(today))
    }

    @Test
    fun `with full storage it says that nothing is logged and goes on when there is space`() {
        val ctx = Ctx(tmp)
        val today = File(RideLog.dir(ctx), "ride-log_${day.format(Date())}.jsonl")
        // Every write to /dev/full fails with "no space left on device"
        java.nio.file.Files.createSymbolicLink(today.toPath(), File("/dev/full").toPath())
        RideLogModule.setRecording(ctx, true)
        RideLogModule.onNavigation(nav(System.currentTimeMillis()))
        RideLog.awaitWritten()
        assertTrue(RideLogModule.failed.value); assertEquals("NOT LOGGING", RideLogModule.statusChip.value?.text)
        today.delete()
        RideLogModule.onNavigation(nav(System.currentTimeMillis()))
        RideLog.awaitWritten()
        assertFalse(RideLogModule.failed.value); assertEquals("LOG", RideLogModule.statusChip.value?.text)
        assertEquals(listOf("session", "track", "nav"), types(today))
        RideLogModule.setRecording(ctx, false)
        assertEquals(null, RideLogModule.statusChip.value)
    }

    @Test
    fun `before it is switched on the module writes nothing`() {
        RideLogModule.onTrack(track, false)
        RideLogModule.onNavigation(nav(System.currentTimeMillis()))
        RideLogModule.onFrames(FrameStats(60_000, 10, 0, 0, 16, 16, 16))
        RideLog.awaitWritten()
        assertFalse(RideLogModule.recording.value)
        assertEquals("Logs & replay", RideLogModule.detailTitle)
    }

    @Test
    fun `the Record switch starts and stops the log - switched on while riding, the log starts with the track`() {
        val ctx = Ctx(tmp)
        RideLogModule.onTrack(null, false) // nothing followed
        RideLogModule.setRecording(ctx, true)
        RideLogModule.setRecording(ctx, true) // already on
        assertTrue(RideLogModule.recording.value)
        RideLogModule.setRecording(ctx, false)
        assertFalse(RideLogModule.recording.value); assertFalse(RecordSetting(ctx.prefs).on)
        RideLogModule.onTrack(track, false)
        RideLog.awaitWritten()
        val file = File(RideLog.dir(ctx), "ride-log_${day.format(Date())}.jsonl")
        assertEquals(listOf("session"), types(file), "off: the track change is not logged")
        RideLogModule.setRecording(ctx, true)
        RideLog.awaitWritten()
        assertEquals(listOf("session", "session", "track"), types(file))
        RideLogModule.setRecording(ctx, false)
    }

    @Test
    fun `keeps the newest 30 days with their track copies and moves old internal logs`() {
        val ctx = Ctx(tmp)
        val dir = RideLog.dir(ctx)
        val old = File(ctx.filesDir, "ridelog").apply { mkdirs() }
        File(old, "ride-log_2020-01-01.jsonl").writeText("{\"type\":\"session\",\"t\":1}\n")
        val base = System.currentTimeMillis() - 40L * 86_400_000L
        // 31 old days + the moved one + today = 33 files: the 3 oldest go
        for (i in 1..31) File(dir, "ride-log_2026-10-%02d.jsonl".format(Locale.ROOT, i)).apply { writeText("{}\n"); setLastModified(base + i * 86_400_000L) }
        val tracks = File(dir, "tracks").apply { mkdirs() }
        val stale = File(tracks, "stale.gpx").apply { writeText("x"); setLastModified(base - 10L * 86_400_000L) }
        val used = File(tracks, "used.gpx").apply { writeText("x"); setLastModified(base + 20L * 86_400_000L) }
        RideLog.start(ctx)
        RideLog.awaitWritten()
        assertFalse(old.exists(), "internal folder moved")
        val names = RideLog.list(ctx).map { it.name }
        assertEquals(30, names.size)
        assertTrue(names.none { it.startsWith("ride-log_2020") || it == "ride-log_2026-10-01.jsonl" || it == "ride-log_2026-10-02.jsonl" }, "$names")
        assertFalse(stale.exists()); assertTrue(used.exists())
    }

    @Test
    fun `on Android 10 the logs stay internal and logs of earlier versions move in with their track copies`() {
        val ctx = Ctx(tmp)
        val ext = File(ctx.getExternalFilesDir(null), "ridelog").apply { mkdirs() }
        File(ext, "ride-log_2026-12-01.jsonl").writeText("{\"type\":\"session\",\"t\":1}\n")
        File(ext, "tracks").mkdirs(); File(ext, "tracks/abc.gpx").writeText("x")
        RideLog.sdkInt = 29
        assertEquals(File(ctx.filesDir, "ridelog"), RideLog.dir(ctx))
        assertTrue(RideLog.isInternal(ctx))
        RideLog.start(ctx)
        RideLog.awaitWritten()
        assertFalse(ext.exists(), "external folder emptied and removed")
        val names = RideLog.list(ctx).map { it.name }
        assertTrue("ride-log_2026-12-01.jsonl" in names, "$names")
        assertEquals("x", File(ctx.filesDir, "ridelog/tracks/abc.gpx").readText())

        RideLog.sdkInt = 30
        assertFalse(RideLog.isInternal(ctx))
        assertEquals(File(ctx.getExternalFilesDir(null), "ridelog"), RideLog.dir(ctx))
    }

    @Test
    fun `the page says where the logs are and who can reach them`() {
        assertTrue(storageHint(internal = false, "app.ivan").startsWith("Folder: Android/data/app.ivan/files/ridelog – reachable over USB, not by other apps."))
        assertTrue(storageHint(internal = true, "app.ivan").startsWith("Kept in Ivan's internal storage – not reachable over USB or by other apps"))
        assertTrue(storageHint(internal = true, "app.ivan").endsWith("share them only with whom you trust."))
    }
}

class DemoRideTest {
    @TempDir lateinit var tmp: File

    private val assets = File("src/main/assets")
    private val open: (String) -> java.io.InputStream = { File(assets, it).inputStream() }

    @org.junit.jupiter.api.BeforeEach fun sdk() { RideLog.sdkInt = 36 }
    @AfterEach fun stop() { RideLog.stop(); RideLog.awaitWritten() }

    @Test
    fun `the shipped demo ride replays its own track copy`() {
        val gpx = app.ivan.core.gpx.GpxParser.parse(File(assets, "demo/tracks/${DemoRide.FINGERPRINT}.gpx").inputStream())
        val track = gpx.tracks.single()
        assertEquals(DemoRide.FINGERPRINT, RideLogFormat.fingerprint(track), "copy named after its fingerprint")
        val log = File(assets, "demo/${DemoRide.LOG}")
        val lines = log.readLines().map { JsonLine.parse(it) }
        assertEquals(listOf("session", "track"), lines.take(2).map { it["type"] })
        assertEquals(DemoRide.FINGERPRINT, lines[1]["fp"]); assertEquals(track.name, lines[1]["name"])
        assertTrue(lines.drop(2).all { it["type"] == "nav" && it["sim"] == false })

        val dir = RideLog.dir(Ctx(tmp))
        DemoRide.installOnce(MemPrefs(), dir, open)
        val steps = RideLogSteps.read(File(dir, DemoRide.LOG))
        val follow = steps.first() as app.ivan.module.ReplayStep.Follow
        assertEquals(DemoRide.FINGERPRINT, follow.fingerprint)
        assertTrue(follow.gpx!!.isFile)
        val fixes = steps.filterIsInstance<app.ivan.module.ReplayStep.Fix>()
        assertTrue(fixes.size > 3000, "about an hour at 1 Hz")
        assertTrue(fixes.drop(1).all { it.waitMs == 1000L })
    }

    @Test
    fun `replayed through the navigation the demo shows the wrong turn and reaches the end`() {
        val track = app.ivan.core.gpx.GpxParser.parse(File(assets, "demo/tracks/${DemoRide.FINGERPRINT}.gpx").inputStream()).tracks.single()
        val engine = app.ivan.core.nav.NavigationEngine().apply { setTrack(track, false, emptyList()) }
        val states = RideLogSteps.read(File(assets, "demo/${DemoRide.LOG}"))
            .filterIsInstance<app.ivan.module.ReplayStep.Fix>().map { engine.update(it.fix) }
        val off = states.map { it.match?.offTrack == true }
        val runs = off.indices.filter { off[it] && (it == 0 || !off[it - 1]) }
        assertEquals(1, runs.size, "one wrong turn")
        val offFor = off.count { it }
        assertTrue(offFor in 20..120, "off track for $offFor s")
        assertTrue(states.last().match!!.remainingM < 100)
        val halfway = states[states.size / 2].match!!
        assertTrue(halfway.doneM in 0.3 * track.lengthMeters..0.7 * track.lengthMeters, "progress follows the ride")
    }

    @Test
    fun `installed once - deleted it stays deleted, with its track copy`() {
        val ctx = Ctx(tmp)
        val dir = RideLog.dir(ctx)
        val prefs = MemPrefs()
        DemoRide.installOnce(prefs, dir, open)
        val demo = File(dir, DemoRide.LOG)
        assertTrue(demo.isFile); assertTrue(DemoRide.trackCopy(dir).isFile)
        assertEquals(File(assets, "demo/${DemoRide.LOG}").length(), demo.length())
        assertTrue(dir.walk().none { it.name.endsWith(".tmp") })

        RideLog.delete(ctx, demo)
        assertFalse(demo.exists()); assertFalse(DemoRide.trackCopy(dir).exists())
        DemoRide.installOnce(prefs, dir, open)
        assertFalse(demo.exists(), "not installed again")
    }

    @Test
    fun `a newer demo replaces the one still there - not one the user deleted`() {
        val dir = RideLog.dir(Ctx(tmp))
        val old = File(dir, "tracks/0000aaaa-5.gpx").apply { parentFile!!.mkdirs(); writeText("old") }
        File(dir, DemoRide.LOG).writeText("old\n")
        val prefs = MemPrefs().apply { putString("demo", "0000aaaa-5") }
        DemoRide.installOnce(prefs, dir, open)
        assertEquals(File(assets, "demo/${DemoRide.LOG}").readText(), File(dir, DemoRide.LOG).readText())
        assertFalse(old.exists()); assertTrue(DemoRide.trackCopy(dir).isFile)

        File(dir, DemoRide.LOG).delete(); DemoRide.trackCopy(dir).delete()
        prefs.putString("demo", "0000aaaa-5")
        DemoRide.installOnce(prefs, dir, open)
        assertFalse(File(dir, DemoRide.LOG).exists(), "deleted stays deleted")
        assertEquals(DemoRide.FINGERPRINT, prefs.getString("demo", null))
    }

    @Test
    fun `an install that fails is tried again next time`() {
        val dir = RideLog.dir(Ctx(tmp))
        val prefs = MemPrefs()
        DemoRide.installOnce(prefs, dir) { throw java.io.IOException("no asset") }
        assertFalse(File(dir, DemoRide.LOG).exists())
        DemoRide.installOnce(prefs, dir, open)
        assertTrue(File(dir, DemoRide.LOG).isFile)
    }

    @Test
    fun `the demo ride is listed last, not counted as a day and keeps its track copy`() {
        val ctx = Ctx(tmp)
        val dir = RideLog.dir(ctx)
        DemoRide.installOnce(MemPrefs(), dir, open)
        val base = System.currentTimeMillis() - 40L * 86_400_000L
        DemoRide.trackCopy(dir).setLastModified(base - 10L * 86_400_000L)
        File(dir, DemoRide.LOG).setLastModified(base - 10L * 86_400_000L)
        for (i in 1..30) File(dir, "ride-log_2026-10-%02d.jsonl".format(Locale.ROOT, i)).apply { writeText("{}\n"); setLastModified(base + i * 86_400_000L) }
        RideLog.start(ctx)
        RideLog.awaitWritten()
        val names = RideLog.list(ctx).map { it.name }
        assertEquals(DemoRide.LOG, names.last())
        // 30 old days + today: the oldest day goes, the demo ride stays
        assertEquals(31, names.size)
        assertFalse("ride-log_2026-10-01.jsonl" in names)
        assertTrue(DemoRide.trackCopy(dir).isFile)
    }

    @Test
    fun `a demo that cannot be put in place is tried again next time`() {
        val dir = RideLog.dir(Ctx(tmp))
        val prefs = MemPrefs()
        File(dir, "${DemoRide.LOG}/x").apply { parentFile!!.mkdirs(); writeText("in the way") }
        DemoRide.installOnce(prefs, dir, open)
        assertTrue(File(dir, DemoRide.LOG).isDirectory)
        File(dir, DemoRide.LOG).deleteRecursively()
        DemoRide.installOnce(prefs, dir, open)
        assertTrue(File(dir, DemoRide.LOG).isFile)
    }

    @Test
    fun `log list figures`() {
        assertEquals("0 logs · 0 kB", ridesSummary(0, 0))
        assertEquals("1 log · 1 kB", ridesSummary(1, 500))
        assertEquals("2 logs · 1.6 MB", ridesSummary(2, 1_600_000))
    }

    @Test
    fun `the demo ride says what it is and what it needs`() {
        assertEquals("1 kB", logNote(File("ride-log_2026-12-01.jsonl"), 500))
        assertEquals(
            "566 kB · sample ride in the Netherlands, needs the Netherlands map · route © OpenStreetMap contributors",
            logNote(File(DemoRide.LOG), 566_100),
        )
    }
}
