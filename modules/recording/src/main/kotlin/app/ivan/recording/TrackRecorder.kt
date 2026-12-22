package app.ivan.recording

import android.content.Context
import android.util.Log
import app.ivan.core.distanceMeters
import app.ivan.core.gpx.GpxRecording
import app.ivan.core.gpx.RecordingFilter
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.GpsStart
import app.ivan.module.PositionFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import androidx.core.content.edit

/**
 * Records the ridden track as GPX into the `recordings` folder ([PositionFiles]: reachable over USB from Android 11
 * on, closed to other apps). Runs with every fix of the GPS service,
 * so it continues with the screen off and in the background. Every point is written and flushed at
 * once; a recording interrupted by a crash or an empty battery continues in the same file (new
 * segment) at the next start, until the rider stops it.
 *
 * Threads: fixes, start and stop come from the main thread; continuing a recording at app start reads
 * the file in the background. The UI never waits for that: the recording shows as running ("continuing")
 * at once, and the lock is only held for short file writes.
 */
object TrackRecorder {
    private const val TAG = "TrackRecorder"
    private const val PREFS = "recording"
    private const val KEY_FILE = "file"
    private const val KEY_STARTED = "startedAt"
    private const val LENGTHS = "recording_lengths"
    private const val DIR = "recordings"

    /**
     * [resuming]: an interrupted recording is being read back – distance not known yet. [failed]: points can't be
     * written at the moment (storage full); every new point tries again.
     */
    data class Stats(
        val file: File, val startedAtMs: Long, val distanceM: Double, val points: Int,
        val resuming: Boolean = false, val failed: Boolean = false,
    )

    private val _stats = MutableStateFlow<Stats?>(null)
    /** Current recording (null = not recording). Changes with every recorded point. */
    val stats: StateFlow<Stats?> = _stats.asStateFlow()
    private val _recording = MutableStateFlow(false)
    /** Only on/off – for screens that don't need the numbers (no recomposition per point). */
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    /** Recorded positions for the map (breadcrumb). */
    val path = RecordedPath()

    /** Record simulated rides too (debug builds, for testing). */
    var recordSimulated = false
    private lateinit var appContext: Context
    private var writer: RecordingWriter? = null
    /** The next point starts a new segment in the file (after an interruption). */
    private var segmentBreak = false
    /** Replaced in tests (full storage). */
    internal var openWriter: (File) -> RecordingWriter = ::FileRecordingWriter
    private var filter = RecordingFilter()
    private val lock = Any()
    private val gpsStart = GpsStart()

    fun dir(context: Context): File = PositionFiles.dir(context, DIR)

    /**
     * Module switched on (also at every app start): recordings of earlier versions (internal storage) move to [dir],
     * and a recording that was not stopped (crash, battery, Quit) continues. Both in the background.
     */
    fun init(context: Context) {
        appContext = context.applicationContext
        if (_recording.value) return
        val move = PositionFiles.leftover(appContext, DIR) != null
        val name = prefs().getString(KEY_FILE, null)
        if (name == null) {
            if (move) thread(name = "recording-move") { synchronized(lock) { PositionFiles.moveIn(appContext, DIR) } }
            return
        }
        val file = File(dir(appContext), name)
        if (!move && !file.exists()) { prefs().edit { clear() }; return }
        val started = prefs().getLong(KEY_STARTED, System.currentTimeMillis())
        // Shown as running right away; reading a long recording back takes a moment – in the background
        _stats.value = Stats(file, started, 0.0, 0, resuming = true)
        _recording.value = true
        thread(name = "recording-resume") {
            // Moved first, under the lock: a stop meanwhile waits and then finishes the file in its new place
            if (move) synchronized(lock) { PositionFiles.moveIn(appContext, DIR) }
            if (!file.exists()) {
                synchronized(lock) {
                    if (_stats.value?.file == file) { prefs().edit { clear() }; _stats.value = null; _recording.value = false }
                }
                return@thread
            }
            val segments = runCatching {
                GpxRecording.repairTail(file)
                file.bufferedReader().useLines { GpxRecording.readSegments(it) }
            }.onFailure { Log.e(TAG, "cannot read recording $file", it) }.getOrDefault(emptyList())
            synchronized(lock) {
                // Stopped while it was being read? Then stop() has finished the file already
                if (_stats.value?.file != file) return@thread
                filter = RecordingFilter().apply { resume(segments) }
                path.reset(segments)
                segmentBreak = segments.isNotEmpty()
                writer = open(file)
                _stats.value = Stats(file, started, filter.distanceM, segments.sumOf { it.size }, failed = writer == null)
            }
        }
    }

    /** Returns false if the file can't be written (storage full) – then nothing is recorded. */
    fun start(): Boolean {
        if (_recording.value) return true // also while an interrupted one is being continued
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date(now))
            val file = uniqueFile("Ride_$stamp")
            val title = "Ride " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now))
            val w = open(file)
            try {
                requireNotNull(w).write(GpxRecording.header(title))
            } catch (e: Exception) {
                Log.e(TAG, "cannot start recording", e)
                runCatching { w?.close() }; file.delete()
                return false
            }
            writer = w
            segmentBreak = false
            filter = RecordingFilter()
            path.reset(emptyList())
            prefs().edit { putString(KEY_FILE, file.name).putLong(KEY_STARTED, now) }
            _stats.value = Stats(file, now, 0.0, 0)
            _recording.value = true
            return true
        }
    }

    private fun open(file: File): RecordingWriter? =
        runCatching { openWriter(file) }.onFailure { Log.e(TAG, "cannot open recording $file", it) }.getOrNull()

    /** Finishes the file (valid GPX). Returns it, or null if nothing was recorded (then it is deleted). */
    fun stop(): File? = synchronized(lock) {
        val s = _stats.value ?: return null
        // Stopped right after the start, before the recording was moved from the old place
        if (s.resuming && !s.file.exists()) PositionFiles.moveIn(appContext, DIR)
        runCatching {
            runCatching { writer?.close() }
            finishRecording(s.file, makeRoom = true, openWriter)
        }.onFailure { Log.e(TAG, "closing recording", it) }
        writer = null
        prefs().edit { clear() }
        _stats.value = null
        _recording.value = false
        path.reset(emptyList())
        // Still being continued: count what the file holds (unreadable → keep the file rather than lose a ride)
        val points = if (s.resuming) runCatching { s.file.bufferedReader().useLines { GpxRecording.readPoints(it) }.size }.getOrDefault(2) else s.points
        if (points < 2) { s.file.delete(); null } else s.file
    }

    /**
     * Every fix of the GPS service (also while not recording: it tells when the GPS started). Simulated rides only
     * with [recordSimulated]. Not in the first seconds after a GPS start ([GpsStart.settling]): the receiver can be
     * kilometres off then (ride 2026-12-18, R5).
     */
    fun onFix(fix: GpsFix) {
        val settling = synchronized(gpsStart) { gpsStart.update(fix.receivedAtMs); gpsStart.settling }
        if (!_recording.value || (fix.simulated && !recordSimulated) || settling) return
        synchronized(lock) {
            val s = _stats.value ?: return
            if (s.resuming) return
            val newSegment = filter.startsSegment
            if (!filter.accept(fix.lat, fix.lon, fix.accuracyM, fix.timeMillis)) return
            val point = GpxRecording.point(fix.lat, fix.lon, fix.altitudeM, fix.timeMillis)
            try {
                val w = writer ?: openWriter(s.file).also { writer = it }
                w.write(if (segmentBreak) GpxRecording.SEGMENT_BREAK + point else point)
            } catch (e: Exception) {
                // Shown to the rider; the next point tries again, in a new segment (no line across the gap)
                if (!s.failed) Log.e(TAG, "writing point", e)
                filter.interrupt(s.distanceM)
                segmentBreak = s.points > 0
                _stats.value = s.copy(failed = true)
                return
            }
            segmentBreak = false
            path.add(fix.lat, fix.lon, newSegment)
            _stats.value = s.copy(distanceM = filter.distanceM, points = s.points + 1, failed = false)
        }
    }

    /** Finished recordings, newest first (the running one is not included). */
    fun list(context: Context): List<File> {
        finishLeftovers(context)
        val running = _stats.value?.file
        return dir(context).listFiles { f -> f.isFile && f.name.endsWith(".gpx") && f != running }.orEmpty()
            .sortedByDescending { it.lastModified() }
    }

    /** Recordings left without an end (not even that fitted on the full storage) – tried again whenever they are listed. */
    private fun finishLeftovers(context: Context) = synchronized(lock) {
        val running = _stats.value?.file?.name ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FILE, null)
        dir(context).listFiles { f -> f.length() > 0 && f.name.startsWith("Ride_") && f.name.endsWith(".gpx") && f.name != running }.orEmpty().forEach { f ->
            runCatching { if (!isFinished(f)) finishRecording(f, makeRoom = false, openWriter) }.onFailure { Log.w(TAG, "cannot finish ${f.name}", it) }
        }
    }

    /**
     * Length of a finished recording in meters (within segments). Remembered per file and modification
     * time – reading long recordings again each time the menu opens takes seconds.
     */
    fun lengthM(context: Context, file: File): Double {
        val cache = context.getSharedPreferences(LENGTHS, Context.MODE_PRIVATE)
        val stamp = "${file.lastModified()}:${file.length()}"
        cache.getString(file.name, null)?.split(';')?.takeIf { it.size == 2 && it[0] == stamp }?.let { return it[1].toDouble() }
        val segments = file.bufferedReader().useLines { GpxRecording.readSegments(it) }
        val m = segments.sumOf { s -> s.zipWithNext { a, b -> distanceMeters(a, b) }.sum() }
        cache.edit { putString(file.name, "$stamp;$m") }
        return m
    }

    fun delete(context: Context, file: File) {
        file.delete()
        context.getSharedPreferences(LENGTHS, Context.MODE_PRIVATE).edit { remove(file.name) }
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun uniqueFile(base: String): File {
        val d = dir(appContext)
        var f = File(d, "$base.gpx"); var n = 2
        while (f.exists()) f = File(d, "$base (${n++}).gpx")
        return f
    }
}
