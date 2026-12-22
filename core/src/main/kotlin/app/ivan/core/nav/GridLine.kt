package app.ivan.core.nav

import kotlin.math.abs
import kotlin.math.floor

/**
 * Calls [cell] for every grid cell (unit cells, coordinates in cell units) the line from (x0, y0) to
 * (x1, y1) passes through, in order (Amanatides & Woo). Where the line passes exactly through a corner,
 * both neighbouring cells are visited, so no touched cell is skipped.
 */
internal inline fun forEachCellOnLine(x0: Double, y0: Double, x1: Double, y1: Double, cell: (Long, Long) -> Unit) {
    var gx = floor(x0).toLong(); var gy = floor(y0).toLong()
    val ex = floor(x1).toLong(); val ey = floor(y1).toLong()
    val dx = x1 - x0; val dy = y1 - y0
    val sx = if (dx > 0) 1L else -1L; val sy = if (dy > 0) 1L else -1L
    val tdx = if (dx != 0.0) 1.0 / abs(dx) else Double.POSITIVE_INFINITY
    val tdy = if (dy != 0.0) 1.0 / abs(dy) else Double.POSITIVE_INFINITY
    var tx = if (dx > 0) (gx + 1 - x0) * tdx else if (dx < 0) (x0 - gx) * tdx else Double.POSITIVE_INFINITY
    var ty = if (dy > 0) (gy + 1 - y0) * tdy else if (dy < 0) (y0 - gy) * tdy else Double.POSITIVE_INFINITY
    // Bounded by the cells between start and end, whatever rounding does
    var steps = abs(ex - gx) + abs(ey - gy)
    cell(gx, gy)
    while (steps > 0 && (gx != ex || gy != ey)) {
        when {
            tx < ty -> { gx += sx; tx += tdx }
            ty < tx -> { gy += sy; ty += tdy }
            else -> { cell(gx + sx, gy); gx += sx; gy += sy; tx += tdx; ty += tdy; steps-- } // corner
        }
        steps--
        cell(gx, gy)
    }
    if (gx != ex || gy != ey) cell(ex, ey)
}

/** One number for a grid cell – key of the hash maps that hold the cells. */
internal fun cellKey(gx: Long, gy: Long): Long = (gx shl 32) xor (gy and 0xffffffffL)
