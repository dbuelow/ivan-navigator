package app.ivan.download

import app.ivan.core.download.DemTiles
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** The rider cancelled this download: its partial file is not needed any more. */
class Cancelled : IOException("cancelled")

/** Android stopped the download service (time limit): the partial file is kept for "Resume". */
class Stopped : IOException("stopped")

/**
 * The transfer part of [DownloadService], without Android: resumable map downloads, unpacking and elevation tiles.
 * Everything blocking checks [check] with every block, so a cancel or a stop takes effect at once.
 */
class Downloader(
    /** Opens an HTTP connection, continuing at the given byte (see [Http.open]). */
    private val open: (url: String, fromByte: Long) -> HttpURLConnection = Http::open,
    /** Throws [Cancelled] or [Stopped] when the transfer has to end. */
    private val check: () -> Unit = {},
    /** Pause before another attempt after a broken connection (ms). */
    private val sleep: (Long) -> Unit = Thread::sleep,
    /** Free bytes on the storage holding the file (Android: StatFs). */
    private val freeBytes: (File) -> Long,
) {
    /**
     * Downloads [url] into [file], continuing a partial file; checks the expected size ([expected] ≤ 0: unknown).
     * [progress] gets bytes done and total.
     */
    fun fetchResumable(url: String, file: File, expected: Long, progress: (done: Long, total: Long) -> Unit = { _, _ -> }) {
        // Exact version marker of the server file (ETag, else Last-Modified) next to the partial file
        val meta = File(file.path + ".version")
        var attempts = 0
        while (true) {
            check()
            val have = file.length().takeIf { file.exists() } ?: 0L
            if (expected > 0 && have == expected) return
            val c = open(url, have)
            // Continue only the same version: if the map changed on the server, it answers with the whole file
            val version = meta.takeIf { have > 0 && it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            if (version != null) c.setRequestProperty("If-Range", version)
            var received = 0L
            val failure: IOException = try {
                val code = c.responseCode
                val append = code == 206
                if (code != 200 && code != 206) throw IOException("HTTP $code")
                val total = if (append) have + c.contentLengthLong else c.contentLengthLong
                if (expected > 0 && total > 0) require(total == expected) { "the map changed on the server – open the download page again" }
                if (!append) (c.getHeaderField("ETag") ?: c.getHeaderField("Last-Modified"))?.let { meta.writeText(it) }
                c.inputStream.use { input ->
                    java.io.FileOutputStream(file, append).use { out ->
                        var done = if (append) have else 0L
                        copy(input, out) { n -> received += n; done += n; progress(done, total) }
                    }
                }
                if (expected <= 0 || file.length() == expected) { meta.delete(); return }
                IOException("connection ended early")
            } catch (e: IOException) {
                if (e is Cancelled || e is Stopped) throw e
                e
            } finally {
                c.disconnect()
            }
            // Broken off: try again from where it broke. Only attempts that brought nothing count – a weak
            // connection that breaks now and then still gets there, a dead one gives up.
            attempts = if (received > 0) 0 else attempts + 1
            if (attempts > MAX_ATTEMPTS) throw failure
            sleep(RETRY_PAUSE_MS * attempts.coerceAtLeast(1))
        }
    }

    /**
     * Unpacks the map files ([extension]: Mapsforge *.map or overview *.mbtiles) from a downloaded ZIP into [mapsDir].
     * Each one must pass [verify] (a readable map) before it replaces anything. Only the file name of an entry is
     * used, never its path. Returns the names.
     */
    /**
     * Checks the archive before unpacking: no duplicate entry names, at least one map entry, declared sizes
     * within the limits, and every entry readable to its end (ZipFile verifies the CRC while reading).
     */
    fun verifyArchive(zipFile: File, extension: String = ".map") {
        ZipFile(zipFile).use { zip ->
            val seen = HashSet<String>()
            var maps = 0
            var declared = 0L
            for (e in zip.entries()) {
                if (e.isDirectory) continue
                require(seen.add(e.name)) { "duplicate entry ${e.name} in the archive" }
                if (e.name.endsWith(extension, ignoreCase = true)) maps++
                require(e.size in 0..MAX_UNPACKED_BYTES) { "entry ${e.name} is too large" }
                declared += e.size
                require(declared <= MAX_UNPACKED_BYTES) { "archive unpacks to more than ${MAX_UNPACKED_BYTES / 1_000_000} MB" }
                val buf = ByteArray(BLOCK)
                var read = 0L
                zip.getInputStream(e).use { input ->
                    while (true) {
                        check()
                        val n = input.read(buf); if (n < 0) break
                        read += n
                        require(read <= MAX_UNPACKED_BYTES) { "entry ${e.name} unpacks to more than ${MAX_UNPACKED_BYTES / 1_000_000} MB" }
                    }
                }
                require(e.size <= 0 || read == e.size) { "entry ${e.name} unpacked to $read bytes, expected ${e.size}" }
            }
            require(maps > 0) { "no map in the archive" }
        }
    }

    fun unpackMaps(zipFile: File, mapsDir: File, extension: String = ".map", verify: (File) -> Unit): List<String> = ZipFile(zipFile).use { zip ->
        val entries = zip.entries().toList().filter { !it.isDirectory && it.name.endsWith(extension, ignoreCase = true) }
        require(entries.isNotEmpty()) { "no map in the archive" }
        var totalUnpacked = 0L
        entries.map { e ->
            check()
            val name = safeName(e.name.substringAfterLast('/'))
            // A ZIP entry can lie about its size (or declare 0): cap the real bytes copied too
            val cap = if (e.size > 0) minOf(e.size, MAX_UNPACKED_BYTES) else MAX_UNPACKED_BYTES
            require(freeBytes(mapsDir) > cap + UNPACK_RESERVE) { "not enough free storage to unpack" }
            val tmp = File(mapsDir, "$name.tmp")
            try {
                val copied = zip.getInputStream(e).use { input -> tmp.outputStream().use { copyLimited(input, it, cap, name) } }
                if (e.size > 0 && copied != e.size) throw IOException("$name unpacked to $copied bytes, expected ${e.size}")
                totalUnpacked += copied
                if (totalUnpacked > MAX_UNPACKED_BYTES) throw IOException("archive unpacks to more than ${MAX_UNPACKED_BYTES / 1_000_000} MB")
                try { verify(tmp) } catch (x: Exception) { throw IOException("downloaded map is not readable", x) }
                val target = File(mapsDir, name)
                if (!tmp.renameTo(target)) throw IOException("cannot store $name")
            } finally {
                tmp.delete()
            }
            name
        }
    }

    /**
     * A downloaded file that is the map itself (bare overview *.mbtiles): checked with [verify], then moved into
     * [mapsDir] as [name] (same storage – a rename, no copy). Returns the name.
     */
    fun installFile(file: File, mapsDir: File, name: String, verify: (File) -> Unit): String {
        check()
        val safe = safeName(name)
        try { verify(file) } catch (x: Exception) { throw IOException("downloaded map is not readable", x) }
        if (!file.renameTo(File(mapsDir, safe))) throw IOException("cannot store $safe")
        return safe
    }

    /**
     * One elevation tile: .hgt.gz from the server → checked → stored as `<tile>.zip` (Mapsforge reads zipped hgt).
     * Returns false if the server has no data for it (e.g. open sea).
     */
    fun fetchTile(tile: String, dir: File): Boolean {
        val c = open(DemTiles.url(tile), 0)
        try {
            val code = c.responseCode
            if (code == 404 || code == 403) return false
            require(code == 200) { "HTTP $code" }
            val tmp = File(dir, "$tile.zip.tmp")
            try {
                var size = 0L
                GZIPInputStream(c.inputStream.buffered()).use { input ->
                    ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
                        zip.putNextEntry(ZipEntry("$tile.hgt"))
                        copy(input, zip) { n ->
                            size += n
                            require(size <= DemTiles.HGT_SIZES.max()) { "tile $tile too large" }
                        }
                        zip.closeEntry()
                    }
                }
                if (size !in DemTiles.HGT_SIZES) throw IOException("tile $tile has an unexpected size")
                if (!tmp.renameTo(File(dir, "$tile.zip"))) throw IOException("cannot store $tile")
            } finally {
                tmp.delete()
            }
            return true
        } finally {
            c.disconnect()
        }
    }

    /** Copies block by block, checking [check] before each block. */
    private fun copy(input: InputStream, out: OutputStream, onBlock: (Int) -> Unit = {}) {
        val buf = ByteArray(BLOCK)
        while (true) {
            check()
            val n = input.read(buf); if (n < 0) break
            out.write(buf, 0, n)
            onBlock(n)
        }
    }

    /** Copies at most [max] bytes, throwing [IOException] when the input delivers more. */
    private fun copyLimited(input: InputStream, out: OutputStream, max: Long, name: String): Long {
        val buf = ByteArray(BLOCK)
        var done = 0L
        while (true) {
            check()
            val n = input.read(buf); if (n < 0) break
            done += n
            if (done > max) throw IOException("$name unpacks to more than ${max / 1_000_000} MB")
            out.write(buf, 0, n)
        }
        return done
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        const val RETRY_PAUSE_MS = 3_000L
        /** Most bytes unpacked from one entry and from all map entries of an archive together. */
        const val MAX_UNPACKED_BYTES = 300_000_000L
        private const val BLOCK = 256 * 1024
        /** Free space kept when unpacking. */
        const val UNPACK_RESERVE = 50_000_000L

        /** A file name from a URL or archive, reduced to safe characters. */
        fun safeName(name: String) = name.replace(Regex("[^A-Za-z0-9._()+-]"), "_")
    }
}
