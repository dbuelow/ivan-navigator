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
    }

    private val dir = File(context.filesDir, "gpx").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("tracks", Context.MODE_PRIVATE)

    fun loadAll(): List<Entry> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".gpx", ignoreCase = true) }
            .orEmpty()
            .sortedBy { it.name.lowercase() }
            .mapNotNull { f ->
                runCatching { Entry(f, f.inputStream().buffered().use { GpxParser.parse(it, f.nameWithoutExtension) }) }
                    .onFailure { Log.w(TAG, "skipping unreadable ${f.name}", it) }
                    .getOrNull()
            }

    /**
     * Imports a GPX file – or a ZIP archive containing GPX files (TET/ACT downloads often come zipped).
     * Each GPX is validated and copied into app storage. Throws if nothing valid was found.
     */
    fun import(uri: Uri): List<Entry> {
        val displayName = queryDisplayName(uri) ?: "import.gpx"
        val tmp = File.createTempFile("import", ".bin", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "cannot open $uri" }
                tmp.outputStream().use { copyLimited(input, it, MAX_IMPORT_BYTES, "file") }
            }
            val isZip = tmp.inputStream().use { val b = ByteArray(2); it.read(b) == 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() }
            if (!isZip) {
                require(tmp.length() <= MAX_GPX_BYTES) { "GPX larger than ${MAX_GPX_BYTES / 1_000_000} MB" }
                return listOf(importOne(tmp, displayName))
            }
            val out = mutableListOf<Entry>()
            java.util.zip.ZipInputStream(tmp.inputStream().buffered()).use { zip ->
                var entries = 0; var unpacked = 0L
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory || !e.name.endsWith(".gpx", ignoreCase = true)) continue
                    // Zip bomb protection: limited number of GPX files and unpacked size
                    require(++entries <= MAX_ZIP_ENTRIES) { "archive has more than $MAX_ZIP_ENTRIES GPX files" }
                    val part = File.createTempFile("zip", ".gpx", context.cacheDir)
                    try {
                        part.outputStream().use { unpacked += copyLimited(zip, it, MAX_GPX_BYTES, e.name) }
                        require(unpacked <= MAX_ZIP_UNPACKED_BYTES) { "archive unpacks to more than ${MAX_ZIP_UNPACKED_BYTES / 1_000_000} MB" }
                        runCatching { importOne(part, e.name.substringAfterLast('/')) }
                            .onSuccess { out += it }.onFailure { Log.w(TAG, "skipping ${e.name} in zip", it) }
                    } finally { part.delete() }
                }
            }
            require(out.isNotEmpty()) { "no valid GPX in $displayName" }
            return out
        } finally {
            tmp.delete()
        }
    }

    /** Takes one of Ivan's own GPX files (a ride recording) into the track list. */
    fun importFile(file: File): Entry {
        require(file.length() <= MAX_GPX_BYTES) { "GPX larger than ${MAX_GPX_BYTES / 1_000_000} MB" }
        return importOne(file, file.name)
    }

    private fun importOne(file: File, displayName: String): Entry {
        val base = displayName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "import" }
        val gpx = file.inputStream().buffered().use { GpxParser.parse(it, base) }
        // Same content already imported → reuse it instead of creating "name (2)"
        val hash = sha256(file)
        dir.listFiles { f -> f.isFile && f.length() == file.length() }.orEmpty().firstOrNull { sha256(it) == hash }?.let { return Entry(it, gpx) }
        val target = uniqueFile(base)
        file.copyTo(target)
        return Entry(target, gpx)
    }

    /** Copies at most [max] bytes; more means a broken or hostile file. Returns the bytes copied. */
    private fun copyLimited(input: java.io.InputStream, out: java.io.OutputStream, max: Long, what: String): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf); if (n < 0) break
            total += n
            require(total <= max) { "$what larger than ${max / 1_000_000} MB" }
            out.write(buf, 0, n)
        }
        return total
    }

    private fun sha256(f: File): String = f.inputStream().buffered().use { input ->
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        md.digest().joinToString("") { "%02x".format(it) }
    }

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

    fun hiddenKeys(): Set<String> = prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty().toSet()

    fun setHidden(keys: Set<String>) {
        prefs.edit { putStringSet(KEY_HIDDEN, keys) }
    }

    private fun uniqueFile(base: String): File {
        var f = File(dir, "$base.gpx")
        var n = 2
        while (f.exists()) f = File(dir, "$base ($n).gpx").also { n++ }
        return f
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
        /** Largest single GPX (TET country files are a few MB, ACT ≈ 2.5 MB). */
        const val MAX_GPX_BYTES = 50_000_000L
        /** Largest file to import at all (GPX or ZIP). */
        const val MAX_IMPORT_BYTES = 200_000_000L
        const val MAX_ZIP_ENTRIES = 500
        const val MAX_ZIP_UNPACKED_BYTES = 300_000_000L
    }
}
