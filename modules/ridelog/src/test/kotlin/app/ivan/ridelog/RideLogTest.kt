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
}

class RideLogTest {
    @TempDir lateinit var tmp: File

    private val track = Track("TET", List(5) { TrackPoint(46.0 + it * 0.001, 14.0) })
    private val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun nav(timeMs: Long) = GpsFix(46.0, 14.0, 5.0, 0.0, 3.0, timeMs).let { f ->
        NavState(f, 5.0, DisplayPose(46.0, 14.0, null), DisplayPose(46.0, 14.0, null), false, 17, null, null, null, false, false)
    }

    private fun types(f: File) = f.readLines().map { JsonLine.parse(it)["type"] }

    @AfterEach fun stop() { RideLog.stop(); RideLog.awaitWritten() }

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
}
