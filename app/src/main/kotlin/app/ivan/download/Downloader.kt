package app.ivan.download

import app.ivan.core.download.DemTiles
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** The rider cancelled this download: its partial file is not needed any more. */
class Cancelled : IOException("cancelled")

/** Not enough free storage to unpack: the complete download is kept, "Resume" unpacks it once there is space. */
class NoStorage : IOException("not enough free storage to unpack – free some, then tap Resume")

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
     * Downloads [url] into [file], continuing a partial file of the same version ("[file].version" stays until the
     * caller deletes both); checks the expected size ([expected] ≤ 0: unknown).
     * [progress] gets bytes done and total.
     */
    fun fetchResumable(url: String, file: File, expected: Long, progress: (done: Long, total: Long) -> Unit = { _, _ -> }) {
        // Exact version marker of the server file (ETag, else Last-Modified; empty: the server names none) next to the
        // partial file. It stays with the complete file too: that one can wait for free storage while the map changes
        val meta = File(file.path + ".version")
        var attempts = 0
        while (true) {
            check()
            if (expected > 0 && file.length() == expected) return
            // Bytes of an unknown version, or more than the map has now: nothing to continue
            if (file.exists() && (!meta.exists() || expected > 0 && file.length() > expected)) file.delete()
            val have = file.length()
            val c = open(url, have)
            // Continue only the same version: if the map changed on the server, it answers with the whole file
            val version = meta.takeIf { have > 0 && it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            if (version != null) c.setRequestProperty("If-Range", version)
            var received = 0L
            val failure: IOException = try {
                val code = c.responseCode
                val append = code == 206
                // The server is busy or has a hiccup: worth another attempt, unlike "not found"
                if (busy(code)) throw IOException("HTTP $code")
                // Nothing left behind the bytes we have: they are not this map
                if (code == 416 && have > 0) { file.delete(); throw IOException("HTTP $code") }
                require(code == 200 || code == 206) { "HTTP $code" }
                val total = if (append) have + c.contentLengthLong else c.contentLengthLong
                if (expected > 0 && total > 0) require(total == expected) { "the map changed on the server – open the download page again" }
                if (!append) meta.writeText((c.getHeaderField("ETag") ?: c.getHeaderField("Last-Modified")).orEmpty())
                c.inputStream.use { input ->
                    java.io.FileOutputStream(file, append).use { out ->
                        var done = if (append) have else 0L
                        copy(input, out) { n -> received += n; done += n; progress(done, total) }
                    }
                }
                if (expected <= 0 || file.length() == expected) return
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
     * used, never its path. An archive can lie about its sizes: what it really unpacks to is limited ([MAX_RATIO]) and
     * never fills the storage; damaged entries are found by their checksum (ZipFile doesn't compare it). Returns the names.
     */
    fun unpackMaps(zipFile: File, mapsDir: File, extension: String = ".map", verify: (File) -> Unit): List<String> = ZipFile(zipFile).use { zip ->
        val entries = zip.entries().toList().filter { !it.isDirectory && it.name.endsWith(extension, ignoreCase = true) }
        require(entries.isNotEmpty()) { "no map in the archive" }
        var left = maxOf(zipFile.length() * MAX_RATIO, MIN_UNPACK_LIMIT)
        entries.map { e ->
            check()
            val name = safeName(e.name.substringAfterLast('/'))
            if (e.size >= 0 && freeBytes(mapsDir) <= e.size + UNPACK_RESERVE) throw NoStorage()
            val tmp = File(mapsDir, "$name.tmp")
            try {
                val crc = CRC32()
                var size = 0L
                var sinceFreeCheck = 0L
                zip.getInputStream(e).use { input ->
                    CheckedOutputStream(tmp.outputStream(), crc).use { out ->
                        copy(input, out) { n ->
                            size += n; left -= n; sinceFreeCheck += n
                            if (left < 0) throw IOException("the archive unpacks to far more than a map")
                            if (sinceFreeCheck >= FREE_CHECK_BYTES) {
                                sinceFreeCheck = 0
                                if (freeBytes(mapsDir) < UNPACK_RESERVE) throw NoStorage()
                            }
                        }
                    }
                }
                if (e.size >= 0 && size != e.size || e.crc >= 0 && crc.value != e.crc) throw IOException("the download is damaged")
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
     * Returns false if the server has no data for it. A busy server or a broken connection is tried again.
     */
    fun fetchTile(tile: String, dir: File): Boolean {
        var attempts = 0
        while (true) {
            check()
            try {
                return fetchTileOnce(tile, dir)
            } catch (e: IOException) {
                if (e is Cancelled || e is Stopped || ++attempts > MAX_ATTEMPTS) throw e
                sleep(RETRY_PAUSE_MS * attempts)
            }
        }
    }

    private fun fetchTileOnce(tile: String, dir: File): Boolean {
        val c = open(DemTiles.url(tile), 0)
        try {
            val code = c.responseCode
            if (code == 404 || code == 403) return false
            if (busy(code)) throw IOException("HTTP $code")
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

    private fun busy(code: Int) = code >= 500 || code == 408 || code == 429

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

    companion object {
        /**
         * Whether the complete download stays after unpacking failed with [e]: yes if it is fine and only the storage or
         * the time was missing ("Resume" unpacks it without loading it again), no if it is damaged or was cancelled.
         */
        fun keepsDownload(e: Exception): Boolean = e is NoStorage || e is Stopped

        /**
         * Free bytes needed to load the rest of a ZIP of [size] bytes ([loaded] are there) and unpack it: both are there
         * at the same time. A map is up to 1.41× its ZIP (Finland), an overview up to 1.7×; a [bare] file is only moved.
         */
        fun neededBytes(size: Long, loaded: Long, overview: Boolean, bare: Boolean): Long =
            (size - loaded) + if (bare) 0L else (size * (if (overview) 1.7 else 1.5)).toLong()

        const val MAX_ATTEMPTS = 5
        const val RETRY_PAUSE_MS = 3_000L
        private const val BLOCK = 256 * 1024
        /** Free space kept when unpacking. */
        const val UNPACK_RESERVE = 50_000_000L
        /** Unpacked size at most this many times the archive's: maps have about 1.3, overviews up to 1.7. */
        const val MAX_RATIO = 5L
        /** Small archives may always unpack to this much. */
        const val MIN_UNPACK_LIMIT = 20_000_000L
        /** Free storage is looked at again each time this much was written. */
        private const val FREE_CHECK_BYTES = 16_000_000L

        /** A file name from a URL or archive, reduced to safe characters. */
        fun safeName(name: String) = name.replace(Regex("[^A-Za-z0-9._()+-]"), "_")
    }
}
