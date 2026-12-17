package app.ivan.map

import app.ivan.testing.FakeContext
import org.junit.jupiter.api.io.TempDir
import org.mapsforge.map.layer.hills.DemFolderFS
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
