package app.ivan.fuzz

import app.ivan.gpx.GpxImporter
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.fail

/**
 * What "Import GPX/ZIP" and "share with Ivan" receive is untrusted. A broken or hostile file may be rejected
 * (with an Exception the screen shows), but must not hang, run out of memory, or leave temporary files behind.
 */
class ImportFuzzTest {
    private val iterations = System.getProperty("fuzz.iterations")?.toIntOrNull() ?: 200
    private val pool = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }

    @Test
    fun `mutated GPX and ZIP imports are rejected or imported, never hang, crash or leave temp files`() {
        val root = Files.createTempDirectory("fuzz-import").toFile()
        val gpx = gpx(80)
        val seeds = listOf(gpx, zip("a.gpx" to gpx, "readme.txt" to "hello".toByteArray(), "sub/b.gpx" to gpx(20)))
        val failures = mutableListOf<String>()
        try {
            for (i in 0 until iterations) {
                val dir = File(root, "tracks$i").apply { mkdirs() }
                val tmp = File(root, "tmp$i").apply { mkdirs() }
                val input = Mutator(i.toLong()).mutate(seeds[i % seeds.size])
                val outcome = runCatching { withTimeout(10_000) { GpxImporter(dir, tmp).import(input.inputStream(), "fuzz.gpx") } }
                val e = outcome.exceptionOrNull()
                if (e != null && e !is Exception) failures += "iteration $i: ${e::class.simpleName}: ${e.message?.take(120)}"
                if (e is IllegalStateException && e.message?.startsWith("hangs") == true) failures += "iteration $i: ${e.message}"
                if (!tmp.list().isNullOrEmpty()) failures += "iteration $i: temp files left: ${tmp.list()!!.toList()}"
                if (e != null && !dir.list().isNullOrEmpty()) failures += "iteration $i: failed import left files: ${dir.list()!!.toList()}"
                dir.deleteRecursively(); tmp.deleteRecursively()
            }
        } finally {
            root.deleteRecursively()
        }
        if (failures.isNotEmpty()) fail("${failures.size} problems in $iterations inputs:\n" + failures.take(15).joinToString("\n"))
    }

    private fun <T> withTimeout(ms: Long, block: () -> T): T {
        val f = pool.submit<T> { block() }
        try { return f.get(ms, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) {
            f.cancel(true); throw IllegalStateException("hangs (> $ms ms)")
        } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
    }

    private fun gpx(n: Int) = buildString {
        append("<?xml version=\"1.0\"?><gpx version=\"1.1\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><name>Fuzz</name><trkseg>")
        for (k in 0 until n) append("<trkpt lat=\"%.5f\" lon=\"%.5f\"><ele>%d</ele></trkpt>".format(java.util.Locale.ROOT, 46 + k * 0.0004, 14 + k * 0.0003, 300 + k))
        append("</trkseg></trk></gpx>")
    }.toByteArray()

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bos ->
        ZipOutputStream(bos).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    }.toByteArray()
}
