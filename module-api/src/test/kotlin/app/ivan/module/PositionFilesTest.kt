package app.ivan.module

import android.content.Context
import android.content.ContextWrapper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PositionFilesTest {
    @TempDir lateinit var tmp: File

    private class Ctx(val root: File, val external: Boolean = true) : ContextWrapper(null) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getExternalFilesDir(type: String?) = if (external) File(root, "external").apply { mkdirs() } else null
        override fun getApplicationContext(): Context = this
    }

    @AfterEach fun reset() { PositionFiles.sdkInt = 36 }

    @Test
    fun `external from Android 11 on, internal on Android 10 or without external storage`() {
        val ctx = Ctx(tmp)
        PositionFiles.sdkInt = 30
        assertEquals(File(tmp, "external/logs"), PositionFiles.dir(ctx, "logs"))
        assertFalse(PositionFiles.isInternal(ctx))
        PositionFiles.sdkInt = 29
        assertEquals(File(tmp, "files/logs"), PositionFiles.dir(ctx, "logs"))
        assertTrue(PositionFiles.isInternal(ctx))
        PositionFiles.sdkInt = 36
        assertTrue(PositionFiles.isInternal(Ctx(tmp, external = false)))
        assertEquals(File(tmp, "files/logs"), PositionFiles.dir(Ctx(tmp, external = false), "logs"))
    }

    @Test
    fun `what is left in the other place moves in with subfolders and times, a file already there wins`() {
        val ctx = Ctx(tmp)
        PositionFiles.sdkInt = 36
        assertNull(PositionFiles.leftover(ctx, "logs"))
        PositionFiles.moveIn(ctx, "logs") // nothing to do
        val old = File(tmp, "files/logs")
        File(old, "a.txt").apply { parentFile!!.mkdirs(); writeText("a"); setLastModified(1_600_000_000_000L) }
        File(old, "sub/b.txt").apply { parentFile!!.mkdirs(); writeText("b") }
        File(old, "both.txt").writeText("old")
        val here = PositionFiles.dir(ctx, "logs")
        File(here, "both.txt").writeText("new")
        assertEquals(old, PositionFiles.leftover(ctx, "logs"))

        PositionFiles.moveIn(ctx, "logs")
        assertEquals("a", File(here, "a.txt").readText())
        assertEquals(1_600_000_000_000L, File(here, "a.txt").lastModified())
        assertEquals("b", File(here, "sub/b.txt").readText())
        assertEquals("new", File(here, "both.txt").readText())
        assertFalse(old.exists())
        assertNull(PositionFiles.leftover(ctx, "logs"))
        assertTrue(here.walk().none { it.name.endsWith(".part") })

        // Android 10: the other way round
        PositionFiles.sdkInt = 29
        assertEquals(here, PositionFiles.leftover(ctx, "logs"))
        PositionFiles.moveIn(ctx, "logs")
        assertEquals("b", File(tmp, "files/logs/sub/b.txt").readText())
        assertFalse(here.exists())
    }
}
