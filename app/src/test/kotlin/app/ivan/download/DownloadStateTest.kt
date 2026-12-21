package app.ivan.download

import app.ivan.core.download.CatalogMap
import app.ivan.testing.FakeContext
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadStateTest {
    @TempDir lateinit var tmp: File
    private val map = CatalogMap("europe", "Slovenia", "https://x/europe/Slovenia.zip", 600, 1234)

    @Test
    fun `jobs are replaced by id and finished ones cleared`() {
        DownloadHub.clearFinished()
        val a = DownloadRequest.OamMap(map)
        val t = DownloadRequest.Terrain("Slovenia", listOf("N46E013"))
        assertEquals("map:https://x/europe/Slovenia.zip", a.id); assertEquals("dem:Slovenia", t.id)
        assertEquals("Elevation data Slovenia", t.title)
        DownloadHub.put(DownloadJob(a, Phase.QUEUED))
        DownloadHub.put(DownloadJob(t, Phase.DOWNLOADING, 1, 3))
        DownloadHub.put(DownloadJob(a, Phase.DONE))
        assertEquals(listOf(t.id, a.id), DownloadHub.jobs.value.map { it.id })
        assertTrue(DownloadHub.jobs.value.first().active); assertFalse(DownloadHub.jobs.value.last().active)
        DownloadHub.clearFinished()
        assertEquals(listOf(t.id), DownloadHub.jobs.value.map { it.id })
        DownloadHub.put(DownloadJob(t, Phase.FAILED, error = "x")); DownloadHub.clearFinished()
        assertTrue(DownloadHub.jobs.value.isEmpty())
        val before = DownloadHub.installed.value
        DownloadHub.installedOne()
        assertEquals(before + 1, DownloadHub.installed.value)
    }

    @Test
    fun `installed maps are recorded with source and date`() {
        val ctx = FakeContext(tmp)
        val d = MapDownloads(ctx)
        d.record("Slovenia_oam.osm.map", map)
        ctx.getSharedPreferences("downloads", 0).edit().putString("junk", "no-separator").putInt("other", 1).putString("old.map", "https://x/old.zip|bad").apply()
        assertEquals(setOf(MapDownloads.Installed("Slovenia_oam.osm.map", map.url, 1234), MapDownloads.Installed("old.map", "https://x/old.zip", 0)), d.installed().toSet())
        d.forget("old.map")
        d.forget("Slovenia_oam.osm.map")
        assertTrue(d.installed().isEmpty())
    }

    @Test
    fun `partial downloads are listed, deleted and given up after two weeks`() {
        val ctx = FakeContext(tmp)
        val dir = DownloadService.partialDir(ctx)
        File(dir, "Austria.zip.part").writeBytes(ByteArray(10)); File(dir, "Austria.zip.part.version").writeText("v")
        File(dir, "Italy.zip.part").apply { writeBytes(ByteArray(5)); setLastModified(System.currentTimeMillis() - 15 * 86_400_000L) }
        assertEquals(mapOf("Austria" to 10L, "Italy" to 5L), DownloadService.partials(ctx))
        DownloadService.cleanUpOldPartials(ctx)
        assertEquals(mapOf("Austria" to 10L), DownloadService.partials(ctx))
        DownloadService.deletePartial(ctx, "Austria")
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun `a bare overview download counts as partial too`() {
        val ctx = FakeContext(tmp)
        val dir = DownloadService.partialDir(ctx)
        File(dir, "OAM-W1-7-EP8-12-J80.mbtiles.part").writeBytes(ByteArray(7))
        File(dir, "OAM-W1-7-EP8-12-J80.mbtiles.part.version").writeText("v")
        File(dir, "stray.tmp").writeText("x")
        assertEquals(mapOf("OAM-W1-7-EP8-12-J80" to 7L), DownloadService.partials(ctx))
        DownloadService.deletePartial(ctx, "OAM-W1-7-EP8-12-J80")
        assertEquals(listOf("stray.tmp"), dir.list()!!.toList())
    }
}
