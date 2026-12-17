package app.ivan.ridelog

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.ivan.core.gpx.Track
import app.ivan.core.nav.NavState
import app.ivan.core.ridelog.JsonLine
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.module.FrameStats
import java.io.File
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Writes the ride log: one JSON object per line (JSON Lines, format in [RideLogFormat]), one file per
 * day in `Android/data/app.ivan/files/ridelog/` – readable over USB/adb, other apps can't read it.
 *
 * - `session`: app start / module switched on – app version, device, Android version, process id
 * - `track`: the followed track changed – name, fingerprint, direction; a copy of the track is kept
 *   in `ridelog/tracks/<fingerprint>.gpx`, so every log can be replayed on its own
 * - `nav`: every GPS fix (full precision) with the navigation result
 * - `device`: once a minute – battery, charging, temperature, thermal state, memory
 * - `frames`: once a minute while Ivan is visible – how smoothly the screen was drawn
 *
 * A new day's file starts with the session and track lines again (`"cont":true`).
 * Lines are built and written on the log's own thread, in call order; every line is flushed.
 */
internal object RideLog {
    private const val TAG = "RideLog"
    private const val KEEP_FILES = 30
    private const val DEVICE_EVERY_MS = 60_000L

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "ride-log").apply { isDaemon = true } }
    private lateinit var appContext: Context
    @Volatile private var active = false
    private var lastDeviceAt = 0L

    // Only touched on the log thread
    private var writer: Writer? = null
    private var writerDay: String? = null
    private var writerFile: File? = null
    private var track: Track? = null
    private var trackReversed = false

    /**
     * Log folder. From Android 11 on: app-specific external storage – reachable over USB, closed to other apps (falls
     * back to internal storage if there is none). On Android 10 apps in legacy storage mode can read other apps'
     * external folders, and the logs hold positions, so there they stay in internal storage (Review 18 B1).
     */
    fun dir(context: Context): File = File(base(context), "ridelog").apply { mkdirs() }

    /** True when the logs are in internal storage – not reachable over USB, only by saving or sharing them. */
    fun isInternal(context: Context): Boolean = base(context) == context.filesDir

    /** Android version the folder is chosen for – tests set it. */
    internal var sdkInt: Int = Build.VERSION.SDK_INT

    private fun base(context: Context): File =
        if (sdkInt >= Build.VERSION_CODES.R) context.getExternalFilesDir(null) ?: context.filesDir else context.filesDir

    fun start(context: Context) {
        appContext = context.applicationContext
        if (active) return
        active = true
        lastDeviceAt = 0L
        io.execute { migrate(); writeLine(System.currentTimeMillis(), session(System.currentTimeMillis(), false)); cleanUp() }
    }

    /** Installs the [DemoRide] once (log thread: after a folder move of [start]). */
    fun installDemo(context: Context) {
        val app = context.applicationContext
        io.execute { DemoRide.installOnce(app.getSharedPreferences(RecordSetting.PREFS, Context.MODE_PRIVATE), dir(app)) { app.assets.open(it) } }
    }

    /** Deletes a log; the demo ride with its track copy (nothing else replays it). */
    fun delete(context: Context, f: File) {
        f.delete()
        if (DemoRide.isDemo(f)) DemoRide.trackCopy(dir(context)).delete()
    }

    fun stop() {
        if (!active) return
        active = false
        io.execute { runCatching { writer?.close() }; writer = null; writerDay = null; writerFile = null }
    }

    fun onTrack(t: Track?, reversed: Boolean) {
        if (!active) return
        val now = System.currentTimeMillis()
        io.execute {
            track = t; trackReversed = reversed
            t?.let(::keepCopy)
            writeLine(now, RideLogFormat.track(t, reversed, now))
        }
    }

    fun onNavigation(s: NavState) {
        if (!active) return
        io.execute { writeLine(s.fix.timeMillis, RideLogFormat.nav(s)) }
        val now = SystemClock.elapsedRealtime()
        if (now - lastDeviceAt >= DEVICE_EVERY_MS) { lastDeviceAt = now; device() }
    }

    fun onFrames(st: FrameStats) {
        if (!active) return
        line("frames", System.currentTimeMillis()) {
            num("period", st.periodMs); num("n", st.frames); num("slow", st.slow); num("frozen", st.frozen)
            num("p50", st.p50Ms); num("p90", st.p90Ms); num("max", st.maxMs)
        }
    }

    private fun device() {
        val battery = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val thermal = appContext.getSystemService(PowerManager::class.java)?.currentThermalStatus
        val rt = Runtime.getRuntime()
        val heap = (rt.totalMemory() - rt.freeMemory()) / 1_048_576
        line("device", System.currentTimeMillis()) {
            if (level >= 0 && scale > 0) num("battery", level * 100 / scale)
            bool("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
            if (temp != Int.MIN_VALUE) num("tempC", temp / 10.0, 1)
            thermal?.let { num("thermal", it) }
            num("heapMB", heap); num("heapMaxMB", rt.maxMemory() / 1_048_576)
        }
    }

    private fun session(timeMs: Long, continued: Boolean): String {
        val version = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName }.getOrNull()
        return JsonLine().apply {
            str("type", "session"); num("t", timeMs)
            str("app", version); str("device", "${Build.MANUFACTURER} ${Build.MODEL}"); num("android", Build.VERSION.SDK_INT)
            num("pid", Process.myPid())
            // Time since the app process started: small = written at app start, before any GPS fix
            // (fresh navigation state – a replay can compare from the first fix)
            num("up", SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
            if (continued) bool("cont", true)
        }.finish()
    }

    /** Builds and writes a line on the log thread. */
    private fun line(type: String, timeMs: Long, fields: JsonLine.() -> Unit) = io.execute {
        writeLine(timeMs, JsonLine().apply { str("type", type); num("t", timeMs); fields() }.finish())
    }

    /** Log thread only. */
    private fun writeLine(timeMs: Long, line: String) {
        try {
            val day = DAY.format(Date(timeMs))
            // New day – or today's file was deleted meanwhile (module page, USB): start a new file
            if (day != writerDay || writerFile?.exists() != true) {
                runCatching { writer?.close() }
                val file = File(dir(appContext), "ride-log_$day.jsonl")
                RideLogFormat.endLastLine(file)
                writerFile = file
                writer = java.io.FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8)
                writerDay = day
                // Each file must be replayable on its own: unless this starts a session, repeat who/what at its top
                if (!line.startsWith("{\"type\":\"session\"")) {
                    writer!!.write(session(timeMs, true)); writer!!.write("\n")
                    writer!!.write(RideLogFormat.track(track, trackReversed, timeMs, continued = true)); writer!!.write("\n")
                    track?.let(::keepCopy)
                }
            }
            writer!!.apply { write(line); write("\n"); flush() }
        } catch (e: Exception) {
            Log.e(TAG, "writing ride log", e)
        }
    }

    /** Copy of the followed track for replaying; touched on every use so the clean-up keeps it. */
    private fun keepCopy(t: Track) {
        try {
            val dir = File(dir(appContext), "tracks").apply { mkdirs() }
            val f = File(dir, "${RideLogFormat.fingerprint(t)}.gpx")
            if (f.exists()) f.setLastModified(System.currentTimeMillis())
            else File(dir, f.name + ".tmp").apply { writeText(RideLogFormat.gpx(t)); renameTo(f) }
        } catch (e: Exception) {
            Log.e(TAG, "keeping track copy", e)
        }
    }

    /** Keeps the newest [KEEP_FILES] days and the track copies used since the oldest of them; the demo ride while it is there. */
    private fun cleanUp() {
        val dir = dir(appContext)
        val logs = list(appContext).filterNot(DemoRide::isDemo)
        logs.drop(KEEP_FILES).forEach { it.delete() }
        val oldest = logs.take(KEEP_FILES).lastOrNull()?.lastModified() ?: return
        val demo = DemoRide.trackCopy(dir).takeIf { File(dir, DemoRide.LOG).exists() }
        File(dir, "tracks").listFiles()?.filter { it != demo && it.lastModified() < oldest - 86_400_000L }?.forEach { it.delete() }
    }

    /**
     * Logs in the other place move to [dir]: written by earlier versions to internal storage (Android 11+), or to
     * external storage on Android 10 (before Review 18) – with their track copies.
     */
    private fun migrate() {
        val new = dir(appContext)
        val other = listOfNotNull(appContext.filesDir, appContext.getExternalFilesDir(null))
            .map { File(it, "ridelog") }.firstOrNull { it != new && it.isDirectory } ?: return
        other.walkBottomUp().forEach { f ->
            runCatching {
                if (f.isFile) { val to = File(new, f.relativeTo(other).path); if (!to.exists()) f.copyTo(to); f.delete() }
                else f.delete()
            }
        }
    }

    /** Waits until everything handed to the log thread is written (tests). */
    internal fun awaitWritten() { io.submit {}.get() }

    /** Log files, newest first; the demo ride last. */
    fun list(context: Context): List<File> =
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }.orEmpty()
            .sortedWith(compareBy<File> { DemoRide.isDemo(it) }.thenByDescending { it.name })

    /** Log thread only. */
    private val DAY = SimpleDateFormat("yyyy-MM-dd", Locale.US)
}
