package app.ivan.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.mapsforge.core.graphics.GraphicFactory
import org.mapsforge.core.graphics.TileBitmap
import org.mapsforge.map.android.graphics.AndroidBitmap
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import java.io.IOException
import java.io.InputStream

/**
 * Mapsforge's graphics with own bitmaps for the tiles of the [WorldOverview]. Mapsforge keeps every tile bitmap it is
 * done with for reuse, sorted by size. The overview's tiles are 256 px in the file and drawn larger, so their originals
 * were never asked for again: zooming across the overview took about 77 MB more each time, until Android ended Ivan.
 */
internal object OverviewGraphics : GraphicFactory by AndroidGraphicFactory.INSTANCE {
    override fun createTileBitmap(inputStream: InputStream, tileSize: Int, isTransparent: Boolean): TileBitmap {
        val options = BitmapFactory.Options().apply { inPreferredConfig = AndroidGraphicFactory.INSTANCE.nonTransparentBitmapConfig }
        val original = inputStream.use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("unreadable overview tile")
        val scaled = Bitmap.createScaledBitmap(original, tileSize, tileSize, true)
        if (scaled !== original) original.recycle()
        return OverviewTile(scaled)
    }
}

/** One overview tile in its final size. The memory goes once the cache and the map are done with it. */
internal class OverviewTile(bitmap: Bitmap) : AndroidBitmap(bitmap), TileBitmap {
    private var timestamp = System.currentTimeMillis()

    /** Never into Mapsforge's reuse pool. Not recycled at once: a frame being drawn may still hold it. */
    override fun destroyBitmap() { bitmap = null }

    override fun getTimestamp() = timestamp
    override fun setTimestamp(timestamp: Long) { this.timestamp = timestamp }
    override fun isExpired() = false
    override fun setExpiration(expiration: Long) = Unit
}
