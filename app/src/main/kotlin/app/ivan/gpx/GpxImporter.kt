package app.ivan.gpx

import app.ivan.core.freeFile
import android.util.Log
import app.ivan.core.gpx.GpxFile
import app.ivan.core.gpx.GpxParser
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Takes GPX files into the track folder [dir]: a single GPX or a ZIP archive with GPX files (TET/ACT downloads often
 * come zipped). Each GPX is validated; the same content imported again is reused, not copied as "name (2)".
 * Untrusted input: sizes and counts are limited, archive paths are never used.
 */
class GpxImporter(private val dir: File, private val tempDir: File) {

    /** Imports what [input] delivers; [displayName] is the source's name (gives the file name). Throws if nothing valid. */
    fun import(input: InputStream, displayName: String): List<Pair<File, GpxFile>> {
        val tmp = File.createTempFile("import", ".bin", tempDir)
        try {
            tmp.outputStream().use { copyLimited(input, it, MAX_IMPORT_BYTES, "file") }
            val isZip = tmp.inputStream().use { val b = ByteArray(2); it.read(b) == 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() }
            if (!isZip) {
                require(tmp.length() <= MAX_GPX_BYTES) { "GPX larger than ${MAX_GPX_BYTES / 1_000_000} MB" }
                return listOf(importFile(tmp, displayName))
            }
            return importZip(tmp, displayName)
        } finally {
            tmp.delete()
        }
    }

    /**
     * The archive is read with random access: only GPX entries are unpacked – skipping others in a stream would
     * unpack them too (a small hostile archive can hold gigabytes of padding).
     */
    private fun importZip(zipFile: File, displayName: String): List<Pair<File, GpxFile>> {
        val out = mutableListOf<Pair<File, GpxFile>>()
        ZipFile(zipFile).use { zip ->
            // Stream the entries: an archive may hold millions of other files, only GPX ones count
            val gpx = mutableListOf<java.util.zip.ZipEntry>()
            val all = zip.entries()
            while (all.hasMoreElements()) {
                val e = all.nextElement()
                if (e.isDirectory || !e.name.endsWith(".gpx", ignoreCase = true)) continue
                gpx += e
                require(gpx.size <= MAX_ZIP_ENTRIES) { "archive has more than $MAX_ZIP_ENTRIES GPX files" }
            }
            var unpacked = 0L
            for (e in gpx) {
                val part = File.createTempFile("zip", ".gpx", tempDir)
                try {
                    // The declared size can be wrong – the copy counts the real bytes. An entry that can't be
                    // unpacked (damaged archive) is skipped like an invalid GPX; the limits still end the import.
                    val copied = try {
                        part.outputStream().use { out -> zip.getInputStream(e).use { copyLimited(it, out, MAX_GPX_BYTES, e.name) } }
                    } catch (x: IOException) {
                        if (x !is ZipException && x !is EOFException) throw x // e.g. storage full: not the archive's fault
                        unpacked += part.length()
                        require(unpacked <= MAX_ZIP_UNPACKED_BYTES) { "archive unpacks to more than ${MAX_ZIP_UNPACKED_BYTES / 1_000_000} MB" }
                        Log.w(TAG, "skipping unreadable ${e.name} in zip", x); continue
                    }
                    unpacked += copied
                    require(unpacked <= MAX_ZIP_UNPACKED_BYTES) { "archive unpacks to more than ${MAX_ZIP_UNPACKED_BYTES / 1_000_000} MB" }
                    runCatching { importFile(part, e.name.substringAfterLast('/')) }
                        .onSuccess { out += it }.onFailure { Log.w(TAG, "skipping ${e.name} in zip", it) }
                } finally {
                    part.delete()
                }
            }
        }
        require(out.isNotEmpty()) { "no valid GPX in $displayName" }
        return out
    }

    /** Validates one GPX file and copies it into [dir] under a name from [displayName] (or finds the same content there). */
    fun importFile(file: File, displayName: String): Pair<File, GpxFile> {
        require(file.length() <= MAX_GPX_BYTES) { "GPX larger than ${MAX_GPX_BYTES / 1_000_000} MB" }
        val base = baseName(displayName)
        val gpx = file.inputStream().buffered().use { GpxParser.parse(it, base) }
        val hash = sha256(file)
        // Lookup and write under one lock: two parallel imports of the same file must not both add a copy
        synchronized(LOCK) {
            dir.listFiles { f -> f.isFile && f.length() == file.length() }.orEmpty().firstOrNull { sha256(it) == hash }?.let { return it to gpx }
            // Under its name only when complete: a full storage or a killed app must not leave half a track in the list
            val target = freeFile(dir, base, "gpx")
            val part = File(dir, "import.part")
            try {
                file.copyTo(part, overwrite = true)
                if (!part.renameTo(target)) throw IOException("cannot save ${target.name}")
            } finally {
                part.delete()
            }
            return target to gpx
        }
    }

    companion object {
        private const val TAG = "GpxImporter"
        private val LOCK = Any()
        /** Largest single GPX (TET country files are a few MB, ACT ≈ 2.5 MB). */
        const val MAX_GPX_BYTES = 50_000_000L
        /** Largest file to import at all (GPX or ZIP). */
        const val MAX_IMPORT_BYTES = 200_000_000L
        const val MAX_ZIP_ENTRIES = 500
        const val MAX_ZIP_UNPACKED_BYTES = 300_000_000L

        /** File name base from a source name: safe characters only, without the extension. */
        fun baseName(displayName: String) =
            displayName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "import" }

        /** Copies at most [max] bytes; more means a broken or hostile file. Returns the bytes copied. */
        fun copyLimited(input: InputStream, out: OutputStream, max: Long, what: String): Long {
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

        fun sha256(f: File): String = f.inputStream().buffered().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            md.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
    }
}
