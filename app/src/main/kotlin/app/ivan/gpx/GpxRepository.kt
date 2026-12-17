package app.ivan.gpx

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import app.ivan.core.gpx.GpxFile
import app.ivan.core.gpx.GpxParser
import java.io.File
import androidx.core.content.edit

/**
 * Imported GPX files are stored as copies in internal app storage (files/gpx).
 * Visibility of individual tracks is kept in SharedPreferences.
 */
class GpxRepository(private val context: Context) {

    data class Entry(val file: File, val gpx: GpxFile) {
        /** The file's own name; without one the name of its only track; else the file name. */
        val title: String get() = gpx.name ?: gpx.tracks.singleOrNull()?.takeIf { it.hasOwnName }?.name ?: file.nameWithoutExtension
        fun trackKey(index: Int) = "${file.name}#$index"
        /** Size and modification time when it was read – an unchanged file is not read again. */
        internal val stamp = file.length() to file.lastModified()
    }

    private val dir = File(context.filesDir, "gpx").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("tracks", Context.MODE_PRIVATE)

    /**
     * All GPX files. Entries of [known] whose file is unchanged are kept as they are – the same track objects, so
     * a followed track isn't analysed again when another file is imported (and big files aren't parsed again).
     */
    fun loadAll(known: List<Entry> = emptyList()): List<Entry> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".gpx", ignoreCase = true) }
            .orEmpty()
            .sortedBy { it.name.lowercase() }
            .mapNotNull { f ->
                known.firstOrNull { it.file == f && it.stamp == (f.length() to f.lastModified()) } ?: runCatching { Entry(f, f.inputStream().buffered().use { GpxParser.parse(it, f.nameWithoutExtension) }) }
                    .onFailure { Log.w(TAG, "skipping unreadable ${f.name}", it) }
                    .getOrNull()
            }

    private val importer get() = GpxImporter(dir, context.cacheDir)

    /**
     * Imports a GPX file – or a ZIP archive containing GPX files (TET/ACT downloads often come zipped).
     * Each GPX is validated and copied into app storage. Throws if nothing valid was found.
     */
    fun import(uri: Uri): List<Entry> {
        val displayName = queryDisplayName(uri) ?: "import.gpx"
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "cannot open $uri" }
        return input.use { importer.import(it, displayName) }.map { (f, gpx) -> Entry(f, gpx) }
    }

    /** Takes one of Ivan's own GPX files (a ride recording) into the track list. */
    fun importFile(file: File): Entry = importer.importFile(file, file.name).let { (f, gpx) -> Entry(f, gpx) }

    fun delete(entry: Entry) {
        val hidden = hiddenKeys().filterNot { it.startsWith("${entry.file.name}#") }.toSet()
        prefs.edit { putStringSet(KEY_HIDDEN, hidden) }
        if (activeKey?.startsWith("${entry.file.name}#") == true) activeKey = null
        entry.file.delete()
    }

    /** Track being followed ("file.gpx#index") and travel direction. */
    var activeKey: String?
        get() = prefs.getString(KEY_ACTIVE, null)
        set(value) { prefs.edit { putString(KEY_ACTIVE, value) } }

    var activeReversed: Boolean
        get() = prefs.getBoolean(KEY_REVERSED, false)
        set(value) { prefs.edit { putBoolean(KEY_REVERSED, value) } }

    /**
     * Track followed (key, reversed) before a ride-log replay changed it – null when no replay changed it. Kept in the
     * prefs so it comes back even when Ivan dies during the replay (Review 18 A1).
     */
    var beforeReplay: Pair<String?, Boolean>?
        get() = if (!prefs.getBoolean(KEY_BEFORE_REPLAY, false)) null
            else prefs.getString(KEY_BEFORE_REPLAY_TRACK, null) to prefs.getBoolean(KEY_BEFORE_REPLAY_REVERSED, false)
        set(value) {
            prefs.edit {
                putBoolean(KEY_BEFORE_REPLAY, value != null)
                if (value == null) { remove(KEY_BEFORE_REPLAY_TRACK); remove(KEY_BEFORE_REPLAY_REVERSED) }
                else { putString(KEY_BEFORE_REPLAY_TRACK, value.first); putBoolean(KEY_BEFORE_REPLAY_REVERSED, value.second) }
            }
        }

    fun hiddenKeys(): Set<String> = prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty().toSet()

    fun setHidden(keys: Set<String>) {
        prefs.edit { putStringSet(KEY_HIDDEN, keys) }
    }

    private fun queryDisplayName(uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private companion object {
        const val TAG = "GpxRepository"
        const val KEY_HIDDEN = "hidden"
        const val KEY_ACTIVE = "active"
        const val KEY_REVERSED = "reversed"
        const val KEY_BEFORE_REPLAY = "before_replay"
        const val KEY_BEFORE_REPLAY_TRACK = "before_replay_track"
        const val KEY_BEFORE_REPLAY_REVERSED = "before_replay_reversed"
    }
}
