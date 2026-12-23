package app.ivan.map

import app.ivan.testing.FakeContext
import org.junit.jupiter.api.io.TempDir
import org.mapsforge.map.layer.hills.DemFolderFS
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class TerrainTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `downloaded tiles are found by name, zipped or not, and used when no folder is chosen`() {
        val ctx = FakeContext(tmp)
        assertNull(Terrain.folder(ctx, null), "nothing downloaded, nothing chosen")
        val dir = Terrain.downloadDir(ctx)
        File(dir, "N46E013.hgt.zip").writeText("z"); File(dir, "N46E014.hgt").writeText("h"); File(dir, "N46E015.part").writeText("p")
        assertEquals(setOf("N46E013", "N46E014"), Terrain.downloaded(ctx).keys)
        assertIs<DemFolderFS>(Terrain.folder(ctx, null))
    }

    @Test
    fun `downloaded tiles are limited in number and total size`() {
        val ctx = FakeContext(tmp)
        val dir = Terrain.downloadDir(ctx)
        repeat(501) { File(dir, "N46E%03d.hgt".format(it)).writeText("x") }
        assertEquals(500, Terrain.downloaded(ctx).size)
        val ctx2 = FakeContext(File(tmp, "big").apply { mkdirs() })
        val dir2 = Terrain.downloadDir(ctx2)
        File(dir2, "A.hgt").writeText("x")
        RandomAccessFile(File(dir2, "B.hgt"), "rw").use { it.setLength(5_000_000_001L) }
        File(dir2, "C.hgt").writeText("y")
        assertEquals(setOf("A"), Terrain.downloaded(ctx2).keys)
        assertFalse(Terrain.downloaded(ctx2).containsKey("B"))
    }
}
