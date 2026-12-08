package app.ivan.map

import org.mapsforge.core.graphics.Canvas
import org.mapsforge.core.graphics.Style
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Point
import org.mapsforge.core.model.Rotation
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.Layer
import kotlin.math.cos
import kotlin.math.sin

/**
 * Own position as an arrow in the travel direction (drawn in map coordinates, so in track-up it
 * automatically points up). Without a heading: a dot. Grey when GPS is lost; a translucent circle
 * shows poor GPS accuracy.
 */
class PositionLayer : Layer() {

    @Volatile private var position: LatLong? = null
    @Volatile private var heading: Double? = null
    @Volatile private var accuracyM: Double? = null
    @Volatile private var stale = false

    private val gf = AndroidGraphicFactory.INSTANCE
    private val fill = gf.createPaint().apply { setColor(ACTIVE); setStyle(Style.FILL) }
    private val stroke = gf.createPaint().apply { setColor(0xFFFFFFFF.toInt()); setStyle(Style.STROKE) }
    private val accFill = gf.createPaint().apply { setColor(0x261565C0); setStyle(Style.FILL) }
    private val accStroke = gf.createPaint().apply { setColor(0x801565C0.toInt()); setStyle(Style.STROKE) }
    private val path = gf.createPath() // reused every frame

    fun update(lat: Double, lon: Double, headingDeg: Double?) {
        position = LatLong(lat, lon)
        heading = headingDeg
        requestRedraw()
    }

    fun setGpsState(accuracy: Double?, lost: Boolean) {
        if (accuracy == accuracyM && lost == stale) return
        accuracyM = accuracy; stale = lost
        fill.setColor(if (lost) LOST else ACTIVE)
        requestRedraw()
    }

    override fun draw(boundingBox: BoundingBox, zoomLevel: Byte, canvas: Canvas, topLeftPoint: Point, rotation: Rotation) {
        val pos = position ?: return
        val scale = displayModel.scaleFactor
        val mapSize = MercatorProjection.getMapSize(zoomLevel, displayModel.tileSize)
        val cx = MercatorProjection.longitudeToPixelX(pos.longitude, mapSize) - topLeftPoint.x
        val cy = MercatorProjection.latitudeToPixelY(pos.latitude, mapSize) - topLeftPoint.y
        stroke.setStrokeWidth(3f * scale)

        // Accuracy circle when the fix is noticeably imprecise
        val acc = accuracyM
        if (acc != null && acc > 15 && !stale) {
            val r = acc / MercatorProjection.calculateGroundResolution(pos.latitude, mapSize)
            if (r > 20 * scale) {
                accStroke.setStrokeWidth(1.5f * scale)
                canvas.drawCircle(cx.toInt(), cy.toInt(), r.toInt(), accFill)
                canvas.drawCircle(cx.toInt(), cy.toInt(), r.toInt(), accStroke)
            }
        }

        val h = heading
        if (h == null) {
            canvas.drawCircle(cx.toInt(), cy.toInt(), (10 * scale).toInt(), fill)
            canvas.drawCircle(cx.toInt(), cy.toInt(), (10 * scale).toInt(), stroke)
            return
        }
        // Arrow: tip in front, two rear corners, notch at the back
        val size = 22.0 * scale
        val shape = listOf(0.0 to -1.0, 0.75 to 0.85, 0.0 to 0.45, -0.75 to 0.85)
        val rad = Math.toRadians(h)
        path.clear()
        shape.forEachIndexed { i, (x, y) ->
            val px = cx + size * (x * cos(rad) - y * sin(rad))
            val py = cy + size * (x * sin(rad) + y * cos(rad))
            if (i == 0) path.moveTo(px.toFloat(), py.toFloat()) else path.lineTo(px.toFloat(), py.toFloat())
        }
        path.close()
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
    }

    private companion object {
        const val ACTIVE = 0xFF1565C0.toInt()
        const val LOST = 0xFF9E9E9E.toInt()
    }
}
