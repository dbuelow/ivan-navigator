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
import app.ivan.core.download.OamCatalog
import app.ivan.map.MapStorage
import app.ivan.map.Terrain
import app.ivan.map.WorldOverview
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mapsforge.map.reader.MapFile

/**
 * Downloads maps (OpenAndroMaps ZIPs) and elevation tiles one after the other in the background,
 * with a progress notification (silent). Maps are resumed after interruptions (HTTP range requests),
 * unpacked into the maps folder and checked; elevation tiles are stored zipped (readable as they are).
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    /**
     * Android stopped the service (time limit) or it is being destroyed. The transfer runs blocking on its own
     * thread – cancelling the coroutine doesn't end it – so it checks this with every block.
     */
    @Volatile private var stopping = false
    @Volatile private var stopReason = "stopped – tap Resume"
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
        if (worker?.isActive != true) worker = scope.launch { drain() }.apply {
            // A transfer still running when Android stopped the service may have posted progress meanwhile
            invokeOnCompletion { if (stopping) getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }
        }
        return START_NOT_STICKY
    }

    private fun cancel(id: String) {
        val waiting = queue.cancel(id) ?: return
        DownloadHub.put(DownloadJob(waiting, Phase.FAILED, error = "cancelled"))
    }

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
            val req = queue.next() ?: break
            try {
                when (req) {
                    is DownloadRequest.OamMap -> downloadMap(req)
                    is DownloadRequest.Terrain -> downloadTerrain(req)
                }
                DownloadHub.put(DownloadJob(req, Phase.DONE))
                DownloadHub.installedOne()
            } catch (e: Exception) {
                // Marked again here: progress may have been published after the stop marked the job
                if (e is Stopped) { DownloadHub.put(DownloadJob(req, Phase.FAILED, error = stopReason)); return }
                coroutineContext.ensureActive()
                Log.w(TAG, "download failed: ${req.title}", e)
                DownloadHub.put(DownloadJob(req, Phase.FAILED, error = if (e is Cancelled) "cancelled" else connectionError(e)))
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
        stopReason = "paused by Android's time limit – tap Resume"
        stopping = true
        queue.clear()
        worker?.cancel()
        running.forEach { DownloadHub.put(DownloadJob(it.request, Phase.FAILED, error = stopReason)) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Ends the transfer: Android stopped the service ([Stopped], partial kept) or the rider cancelled ([Cancelled]). */
    private fun checkCancel(req: DownloadRequest) {
        if (stopping) throw Stopped()
        if (queue.isCancelled(req.id)) throw Cancelled()
    }

    // ---------------------------------------------------------------- maps

    private fun downloader(req: DownloadRequest) = Downloader(
        check = { checkCancel(req) },
        sleep = SystemClock::sleep,
        freeBytes = { StatFs(it.path).availableBytes },
    )

    private fun downloadMap(req: DownloadRequest.OamMap) {
        val m = req.map
        val dir = partialDir(this)
        val fileName = m.url.substringAfterLast('/')
        val part = File(dir, Downloader.safeName(fileName) + ".part")
        val mapsDir = MapStorage(this).mapsDir
        val overview = OamCatalog.isOverview(m)
        val bare = fileName.endsWith(WorldOverview.EXTENSION)
        // ZIP + unpacked map need space at the same time (a map is a bit larger than its ZIP, an overview up to 1.7×);
        // a bare overview file is only moved
        val unpacked = when {
            bare -> 0L
            overview -> Math.multiplyExact(m.sizeBytes, 17L) / 10
            else -> Math.multiplyExact(m.sizeBytes, 13L) / 10
        }
        val need = Math.addExact(m.sizeBytes - part.length(), unpacked)
        require(StatFs(dir.path).availableBytes > need) { "not enough free storage (needs ${need / 1_000_000} MB)" }
        val d = downloader(req)
        try {
            d.fetchResumable(m.url, part, m.sizeBytes) { done, total -> progress(req, done, total) }
        } catch (e: Cancelled) {
            deletePartial(part) // cancelled on purpose: don't keep hundreds of MB
            throw e
        }
        DownloadHub.put(DownloadJob(req, Phase.UNPACKING, m.sizeBytes, m.sizeBytes))
        notify("Unpacking ${m.name} …", 0, 0)
        try {
            val names = when {
                bare -> listOf(d.installFile(part, mapsDir, fileName) { WorldOverview.verify(it) })
                overview -> {
                    d.verifyArchive(part, WorldOverview.EXTENSION)
                    d.unpackMaps(part, mapsDir, WorldOverview.EXTENSION) { WorldOverview.verify(it) }
                }
                else -> {
                    d.verifyArchive(part)
                    d.unpackMaps(part, mapsDir) { MapFile(it, null).close() }
                }
            }
            for (name in names) MapDownloads(this).record(name, m)
        } catch (e: Stopped) {
            throw e // the complete ZIP stays: "Resume" unpacks it without loading it again
        } catch (e: Exception) {
            deletePartial(part); throw e
        }
        deletePartial(part)
    }

    private fun deletePartial(part: File) { part.delete(); File(part.path + ".version").delete() }

    private fun progress(req: DownloadRequest, done: Long, total: Long) {
        if (stopping) return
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
        val d = downloader(req)
        req.tiles.forEachIndexed { i, tile ->
            checkCancel(req)
            DownloadHub.put(DownloadJob(req, Phase.DOWNLOADING, i.toLong(), req.tiles.size.toLong()))
            notify("${req.title}: tile ${i + 1} / ${req.tiles.size}", i * 100 / req.tiles.size, 100)
            if (tile !in have) d.fetchTile(tile, dir)
        }
    }

    // ---------------------------------------------------------------- notification

    private fun notify(text: String, progress: Int, max: Int) {
        // Never after the stop: the notification would stay without a service (ongoing, can't be swiped away)
        if (stopping) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text, progress, max))
    }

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
        stopping = true
        // Stopped by the system in the middle of a transfer: that job must not stay "running" (it couldn't be
        // started again). Queued ones stay in the queue for the next start.
        if (worker?.isActive == true) {
            DownloadHub.jobs.value.filter { it.phase == Phase.DOWNLOADING || it.phase == Phase.UNPACKING }
                .forEach { DownloadHub.put(DownloadJob(it.request, Phase.FAILED, error = stopReason)) }
        }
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

        /** Folder of partial map downloads ("<Region>.zip.part", bare overviews "<name>.mbtiles.part"). */
        fun partialDir(context: Context) = File(requireNotNull(context.getExternalFilesDir(null)), "downloads").apply { mkdirs() }

        private val PARTIAL_SUFFIXES = listOf(".zip.part", WorldOverview.EXTENSION + ".part")

        /** Partial downloads by catalog key (e.g. "Austria") → bytes already loaded. */
        fun partials(context: Context): Map<String, Long> =
            partialDir(context).listFiles().orEmpty().mapNotNull { f ->
                PARTIAL_SUFFIXES.firstOrNull { f.name.endsWith(it) }?.let { f.name.removeSuffix(it) to f.length() }
            }.toMap()

        fun deletePartial(context: Context, key: String) {
            for (suffix in PARTIAL_SUFFIXES) {
                File(partialDir(context), "$key$suffix").delete()
                File(partialDir(context), "$key$suffix.version").delete()
            }
        }

        /** Partial files untouched for two weeks are given up (nobody resumed them). */
        fun cleanUpOldPartials(context: Context) {
            val limit = System.currentTimeMillis() - 14L * 86_400_000L
            partialDir(context).listFiles { f -> f.name.endsWith(".part") && f.lastModified() < limit }?.forEach {
                it.delete(); File(it.path + ".version").delete()
            }
        }

        /** Hand-over within the process (requests are plain objects). */
        private val queue = DownloadQueue()

        fun enqueue(context: Context, request: DownloadRequest) {
            if (DownloadHub.jobs.value.any { it.id == request.id && it.active }) return
            // Shown first: the running worker may take it from the queue at once
            DownloadHub.put(DownloadJob(request, Phase.QUEUED))
            queue.add(request)
            context.startForegroundService(Intent(context, DownloadService::class.java))
        }

        fun cancel(context: Context, id: String) {
            context.startForegroundService(Intent(context, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id))
        }
    }
}
