package app.ivan.map

import android.app.Application
import android.graphics.Bitmap
import org.junit.Test
import org.junit.runner.RunWith
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Review 23, A1: the overview's tiles must not pile up in Mapsforge's static pool of bitmaps for reuse. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class OverviewGraphicsTest {
    private fun tile(size: Int) = ByteArrayOutputStream().also {
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private fun pooled(): Int {
        val f = Class.forName("org.mapsforge.map.android.graphics.AndroidTileBitmap").getDeclaredField("reusableTileBitmaps")
        f.isAccessible = true
        return (f.get(null) as Map<*, *>).values.sumOf { (it as Set<*>).size }
    }

    @Test
    fun `tiles come in the drawn size and leave nothing in the pool`() {
        AndroidGraphicFactory.createInstance(RuntimeEnvironment.getApplication())
        val before = pooled()
        for (size in listOf(256, 512)) repeat(5) {
            val t = OverviewGraphics.createTileBitmap(ByteArrayInputStream(tile(size)), 512, false)
            t.scaleTo(512, 512) // what Mapsforge's renderer does next
            assertEquals(512 to 512, t.width to t.height)
            t.timestamp = 7; t.setExpiration(1)
            assertEquals(7, t.timestamp); assertFalse(t.isExpired)
            t.incrementRefCount(); t.decrementRefCount(); assertFalse(t.isDestroyed, "still in use")
            t.decrementRefCount(); assertTrue(t.isDestroyed)
        }
        assertEquals(before, pooled())
    }

    @Test
    fun `an unreadable tile is an error the renderer handles`() {
        AndroidGraphicFactory.createInstance(RuntimeEnvironment.getApplication())
        assertFailsWith<IOException> { OverviewGraphics.createTileBitmap(ByteArrayInputStream(ByteArray(0)), 512, false) }
    }
}
