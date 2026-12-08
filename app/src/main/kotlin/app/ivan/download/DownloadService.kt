package app.ivan.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.ivan.MainActivity
import app.ivan.R
import app.ivan.core.download.DemTiles
import app.ivan.map.MapStorage
import app.ivan.map.Terrain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mapsforge.map.reader.MapFile
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Downloads maps (OpenAndroMaps ZIPs) and elevation tiles one after the other in the background,
 * with a progress notification (silent). Maps are resumed after interruptions (HTTP range requests),
 * unpacked into the maps folder and checked; elevation tiles are stored zipped (readable as they are).
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    @Volatile private var cancelId: String? = null
    private var lastNotify = 0L
    /** Id of the newest start request – stopping with it fails if another request arrived meanwhile. */
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Preparing download …", 0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) intent.getStringExtra(EXTRA_ID)?.let { cancel(it) }
        if (worker?.isActive != true) worker = scope.launch { drain() }
        return START_NOT_STICKY
    }

    private fun cancel(id: String) {
        queue.removeAll { it.id == id }.also { removed -> if (removed) DownloadHub.put(DownloadJob(requestFor(id) ?: return, Phase.FAILED, error = "cancelled")) }
        cancelId = id
    }

    private fun requestFor(id: String) = DownloadHub.jobs.value.firstOrNull { it.id == id }?.request

    private suspend fun drain() {
        cleanUpOldPartials(this)
        do {
            processQueue()
            // Stop only if nothing new arrived in the meantime (start requests and this check both run on
            // the main thread); otherwise keep working – a request must never stay "waiting" forever
            val stopped = withContext(Dispatchers.Main) {
                if (queue.isNotEmpty()) false
                else {
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelfResult(lastStartId)
                }
            }
        } while (!stopped)
    }

    private suspend fun processQueue() {
        while (true) {
            val req = queue.poll() ?: break
            cancelId = null
            try {
                when (req) {
                    is DownloadRequest.OamMap -> downloadMap(req)
                    is DownloadRequest.Terrain -> downloadTerrain(req)
                }
                DownloadHub.put(DownloadJob(req, Phase.DONE))
                DownloadHub.installedOne()
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                Log.w(TAG, "download failed: ${req.title}", e)
                DownloadHub.put(DownloadJob(req, Phase.FAILED, error = if (e is Cancelled) "cancelled" else app.ivan.ui.connectionError(e)))
            }
        }
    }

    /**
     * Android 15+ limits background data transfers (6 h per day). Stop cleanly: the partial file is kept,
     * the region offers "Resume".
     */
    override fun onTimeout(startId: Int, fgsType: Int) = pauseForTimeout()

    @Deprecated("Android 14 variant")
    override fun onTimeout(startId: Int) = pauseForTimeout()

    private fun pauseForTimeout() {
        val running = DownloadHub.jobs.value.filter { it.active }
        queue.clear()
        worker?.cancel()
        running.forEach { DownloadHub.put(DownloadJob(it.request, Phase.FAILED, error = "paused by Android's time limit – tap Resume")) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private class Cancelled : IOException("cancelled")

    private fun checkCancel(req: DownloadRequest) { if (cancelId == req.id) throw Cancelled() }

    // ---------------------------------------------------------------- maps

    private fun downloadMap(req: DownloadRequest.OamMap) {
        val m = req.map
        val dir = partialDir(this)
        val part = File(dir, m.url.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._()+-]"), "_") + ".part")
        val mapsDir = MapStorage(this).mapsDir
        // ZIP + unpacked map need space at the same time (the map is a bit larger than the ZIP)
        val need = (m.sizeBytes - part.length()) + (m.sizeBytes * 1.3).toLong()
        require(StatFs(dir.path).availableBytes > need) { "not enough free storage (needs ${need / 1_000_000} MB)" }

        try {
            fetchResumable(req, m.url, part, m.sizeBytes)
        } catch (e: Cancelled) {
            part.delete(); File(part.path + ".version").delete() // cancelled on purpose: don't keep hundreds of MB
            throw e
        }
        DownloadHub.put(DownloadJob(req, Phase.UNPACKING, m.sizeBytes, m.sizeBytes))
        notify("Unpacking ${m.name} …", 0, 0)
        try {
            ZipFile(part).use { zip ->
                val entries = zip.entries().toList().filter { !it.isDirectory && it.name.endsWith(".map", ignoreCase = true) }
                require(entries.isNotEmpty()) { "no map in the archive" }
                for (e in entries) {
                    checkCancel(req)
                    // Only the file name – never a path from the archive
                    val name = e.name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._()+-]"), "_")
                    require(e.size < 0 || StatFs(mapsDir.path).availableBytes > e.size + 50_000_000) { "not enough free storage to unpack" }
                    val tmp = File(mapsDir, "$name.tmp")
                    zip.getInputStream(e).use { input -> tmp.outputStream().use { input.copyTo(it, 256 * 1024) } }
                    // Must be a readable Mapsforge map before it replaces anything
                    runCatching { MapFile(tmp, null).close() }.onFailure { tmp.delete(); throw IOException("downloaded map is not readable", it) }
                    val target = File(mapsDir, name)
                    if (!tmp.renameTo(target)) { tmp.delete(); throw IOException("cannot store $name") }
                    MapDownloads(this).record(name, m)
                }
            }
        } finally {
            part.delete(); File(part.path + ".version").delete()
        }
    }

    /** Downloads [url] into [file], continuing a partial file; checks the expected size. */
    private fun fetchResumable(req: DownloadRequest, url: String, file: File, expected: Long) {
        // Exact version marker of the server file (ETag, else Last-Modified) next to the partial file
        val meta = File(file.path + ".version")
        var attempts = 0
        while (true) {
            checkCancel(req)
            val have = file.length().takeIf { file.exists() } ?: 0L
            if (expected > 0 && have == expected) return
            val c = Http.open(url, fromByte = have)
            // Continue only the same version: if the map changed on the server, it answers with the whole file
            val version = meta.takeIf { have > 0 && it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            if (version != null) c.setRequestProperty("If-Range", version)
            try {
                val code = c.responseCode
                val append = code == 206
                require(code == 200 || code == 206) { "HTTP $code" }
                val total = if (append) have + c.contentLengthLong else c.contentLengthLong
                if (expected > 0 && total > 0) require(total == expected) { "the map changed on the server – open the download page again" }
                if (!append) (c.getHeaderField("ETag") ?: c.getHeaderField("Last-Modified"))?.let { meta.writeText(it) }
                c.inputStream.use { input ->
                    java.io.FileOutputStream(file, append).use { out ->
                        val buf = ByteArray(256 * 1024)
                        var done = if (append) have else 0L
                        while (true) {
                            checkCancel(req)
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            progress(req, done, total)
                        }
                    }
                }
                if (expected <= 0 || file.length() == expected) { meta.delete(); return }
            } catch (e: IOException) {
                if (e is Cancelled || ++attempts > 5) throw e
                Log.w(TAG, "download interrupted, resuming: ${e.message}")
                SystemClock.sleep(3_000L * attempts)
            } finally {
                c.disconnect()
            }
        }
    }

    private fun progress(req: DownloadRequest, done: Long, total: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotify < 1000 && done != total) return
        lastNotify = now
        DownloadHub.put(DownloadJob(req, Phase.DOWNLOADING, done, total))
        val pct = if (total > 0) (done * 100 / total).toInt() else 0
        notify("${req.title}: ${done / 1_000_000} / ${total / 1_000_000} MB", pct, 100)
    }

    // ---------------------------------------------------------------- elevation

    private fun downloadTerrain(req: DownloadRequest.Terrain) {
        val dir = Terrain.downloadDir(this)
        val have = Terrain.downloaded(this).keys
        val todo = req.tiles.filter { it !in have }
        require(StatFs(dir.path).availableBytes > todo.size * 20_000_000L) { "not enough free storage" }
        req.tiles.forEachIndexed { i, tile ->
            checkCancel(req)
            DownloadHub.put(DownloadJob(req, Phase.DOWNLOADING, i.toLong(), req.tiles.size.toLong()))
            notify("${req.title}: tile ${i + 1} / ${req.tiles.size}", i * 100 / req.tiles.size, 100)
            if (tile !in have) fetchTile(tile, dir)
        }
    }

    /** One tile: .hgt.gz from the server → checked → stored as $tile.zip (Mapsforge reads zipped hgt). */
    private fun fetchTile(tile: String, dir: File) {
        val c = Http.open(DemTiles.url(tile))
        try {
            val code = c.responseCode
            if (code == 404 || code == 403) return // no data for this tile (e.g. open sea far out)
            require(code == 200) { "HTTP $code" }
            val tmp = File(dir, "$tile.zip.tmp")
            var size = 0L
            GZIPInputStream(c.inputStream.buffered()).use { input ->
                ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
                    zip.putNextEntry(ZipEntry("$tile.hgt"))
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        size += n
                        require(size <= DemTiles.HGT_SIZES.max()) { "tile $tile too large" }
                        zip.write(buf, 0, n)
                    }
                    zip.closeEntry()
                }
            }
            if (size !in DemTiles.HGT_SIZES) { tmp.delete(); throw IOException("tile $tile has an unexpected size") }
            if (!tmp.renameTo(File(dir, "$tile.zip"))) { tmp.delete(); throw IOException("cannot store $tile") }
        } finally {
            c.disconnect()
        }
    }

    // ---------------------------------------------------------------- notification

    private fun notify(text: String, progress: Int, max: Int) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text, progress, max))

    private fun notification(text: String, progress: Int, max: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav)
            .setContentTitle("Ivan – download")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(true)
            .setProgress(max, progress, max == 0)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "DownloadService"
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_CANCEL = "app.ivan.download.CANCEL"
        private const val EXTRA_ID = "id"

        /** Folder of partial map downloads ("<Region>.zip.part"). */
        fun partialDir(context: Context) = File(requireNotNull(context.getExternalFilesDir(null)), "downloads").apply { mkdirs() }

        /** Partial downloads by catalog key (e.g. "Austria") → bytes already loaded. */
        fun partials(context: Context): Map<String, Long> =
            partialDir(context).listFiles { f -> f.name.endsWith(".zip.part") }.orEmpty()
                .associate { it.name.removeSuffix(".zip.part") to it.length() }

        fun deletePartial(context: Context, key: String) {
            File(partialDir(context), "$key.zip.part").delete()
            File(partialDir(context), "$key.zip.part.version").delete()
        }

        /** Partial files untouched for two weeks are given up (nobody resumed them). */
        fun cleanUpOldPartials(context: Context) {
            val limit = System.currentTimeMillis() - 14L * 86_400_000L
            partialDir(context).listFiles { f -> f.name.endsWith(".part") && f.lastModified() < limit }?.forEach {
                it.delete(); File(it.path + ".version").delete()
            }
        }

        /** Hand-over within the process (requests are plain objects). */
        private val queue = ConcurrentLinkedQueue<DownloadRequest>()

        fun enqueue(context: Context, request: DownloadRequest) {
            if (DownloadHub.jobs.value.any { it.id == request.id && it.active }) return
            queue += request
            DownloadHub.put(DownloadJob(request, Phase.QUEUED))
            context.startForegroundService(Intent(context, DownloadService::class.java))
        }

        fun cancel(context: Context, id: String) {
            context.startForegroundService(Intent(context, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id))
        }
    }
}
