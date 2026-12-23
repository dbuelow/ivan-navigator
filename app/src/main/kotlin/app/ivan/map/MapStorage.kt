package app.ivan.map

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.reader.MapFile
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import androidx.core.content.edit
import androidx.core.net.toUri

/**
 * Map file management (OpenAndroMaps, Mapsforge format *.map).
 * Maps are NOT copied (several GB) but referenced via the file picker
 * (persistable read permission). Files in the app folder .../files/maps are read as well.
 */
class MapStorage(private val context: Context) {

    /** [bounds] = minLat, minLon, maxLat, maxLon of the map (null if unreadable) – e.g. for elevation downloads. */
    data class MapEntry(val id: String, val name: String, val sizeBytes: Long, val uri: Uri?, val bounds: DoubleArray? = null)

    private val prefs = context.getSharedPreferences("maps", Context.MODE_PRIVATE)
    private val base: File = requireNotNull(context.getExternalFilesDir(null)) { "external storage unavailable" }
    val mapsDir: File = File(base, "maps").apply { mkdirs() }

    /** A raster overview file in the maps folder (*.mbtiles) with its zoom range. */
    data class OverviewEntry(val name: String, val sizeBytes: Long, val minZoom: Int, val maxZoom: Int)

    /**
     * The readable overview files, the one in use first: the one going furthest in, then the largest (several can
     * be there, e.g. after trying a bigger one). Reads the files – call off the main thread.
     */
    fun overviews(): List<OverviewEntry> =
        mapsDir.listFiles { f -> f.isFile && f.name.endsWith(WorldOverview.EXTENSION, ignoreCase = true) }.orEmpty()
            .mapNotNull { f ->
                runCatching { WorldOverview.open(f).use { OverviewEntry(f.name, f.length(), it.minZoom, it.maxZoom) } }
                    .onFailure { Log.w(TAG, "overview ${f.name} not readable", it) }.getOrNull()
            }
            .sortedWith(compareByDescending<OverviewEntry> { it.maxZoom }.thenByDescending { it.sizeBytes })

    fun removeOverview(entry: OverviewEntry) { File(mapsDir, entry.name).delete() }

    private fun uris(): Set<String> = prefs.getStringSet(KEY_URIS, emptySet()).orEmpty().toSet()

    /** All maps with their bounds (reads the map headers – call off the main thread). */
    fun entries(): List<MapEntry> {
        val local = mapsDir.listFiles { f -> f.isFile && f.name.endsWith(".map", ignoreCase = true) }.orEmpty()
            .map { f -> MapEntry("file:${f.name}", f.name, f.length(), null, runCatching { localBounds(f) }.getOrNull()) }
        val picked = uris().map { it.toUri() }.map { uri ->
            val (name, size) = queryNameAndSize(uri)
            MapEntry(uri.toString(), name ?: uri.lastPathSegment.orEmpty(), size ?: 0, uri, runCatching { open(uri).use { it.store.bounds() } }.getOrNull())
        }
        return (local + picked).sortedBy { it.name.lowercase() }
    }

    /** Adds maps from the file picker. Invalid or not permanently readable files are rejected (returns names: added to rejected). */
    fun add(picked: List<Uri>): Pair<List<String>, List<String>> {
        val ok = mutableListOf<String>(); val bad = mutableListOf<String>()
        val set = uris().toMutableSet()
        for (uri in picked) {
            val (name0, size) = queryNameAndSize(uri)
            val name = name0 ?: uri.toString()
            // Readable Mapsforge map with sane bounds and a plausible size (providers may report none)
            val valid = size == null || size in 1..MAX_MAP_BYTES
            val readable = valid && runCatching { open(uri).use { it.store.bounds() != null } }.getOrDefault(false)
            // Without lasting access the map would be gone after a restart (some pickers don't grant it)
            val kept = readable && runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
            if (!kept) { bad += name; continue }
            set += uri.toString(); ok += name
        }
        prefs.edit { putStringSet(KEY_URIS, set) }
        return ok to bad
    }

    fun remove(entry: MapEntry) {
        if (entry.uri != null) {
            prefs.edit { putStringSet(KEY_URIS, uris() - entry.id) }
            runCatching { context.contentResolver.releasePersistableUriPermission(entry.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        } else {
            File(mapsDir, entry.name).delete()
        }
    }

    /** Opens all maps, skipping unreadable ones. The result must be closed. */
    fun openAll(): OpenMaps {
        val stores = mutableListOf<MapDataStore>(); val handles = mutableListOf<Closeable>()
        for (e in entries().take(MAX_OPEN_MAPS)) {
            runCatching {
                if (e.uri != null) {
                    val m = open(e.uri); stores += m.store; handles += m
                } else {
                    stores += MapFile(File(mapsDir, e.name), null)
                }
            }.onFailure { Log.w(TAG, "map ${e.name} not readable", it) }
        }
        val overview = overviews().firstOrNull()?.let { o ->
            runCatching { WorldOverview.open(File(mapsDir, o.name)) }.onFailure { Log.w(TAG, "overview ${o.name} not readable", it) }.getOrNull()
        }
        return OpenMaps(stores, handles, overview)
    }

    /** The open vector maps and the overview in use (null: none installed). */
    class OpenMaps(val stores: List<MapDataStore>, private val handles: List<Closeable>, val overview: WorldOverview? = null) : Closeable {
        override fun close() {
            stores.forEach { runCatching { it.close() } }; handles.forEach { runCatching { it.close() } }
            overview?.close()
        }
    }

    private class OpenedUri(val store: MapFile, private val pfd: ParcelFileDescriptor) : Closeable {
        override fun close() { runCatching { store.close() }; pfd.close() }
    }

    private fun open(uri: Uri): OpenedUri {
        val pfd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")) { "cannot open $uri" }
        return try {
            // language = null → local names (as on the signs on site)
            OpenedUri(MapFile(FileInputStream(pfd.fileDescriptor), 0L, null), pfd)
        } catch (e: Exception) {
            pfd.close(); throw e
        }
    }

    private fun MapFile.bounds(): DoubleArray? = boundingBox().let { doubleArrayOf(it.minLatitude, it.minLongitude, it.maxLatitude, it.maxLongitude) }

    private fun localBounds(f: File): DoubleArray? {
        val m = MapFile(f, null)
        return try { m.bounds() } finally { m.close() }
    }

    private fun queryNameAndSize(uri: Uri): Pair<String?, Long?> = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) to (if (c.isNull(1)) null else c.getLong(1)) else null
        }
    }.getOrNull() ?: (null to null)

    private companion object {
        const val TAG = "MapStorage"
        const val KEY_URIS = "uris"
        /** Largest plausible map file (10 GB); protects bounds and storage arithmetic. */
        const val MAX_MAP_BYTES = 10_000_000_000L
        const val MAX_OPEN_MAPS = 200
    }
}
