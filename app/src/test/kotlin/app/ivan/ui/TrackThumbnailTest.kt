package app.ivan.ui

import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackThumbnailTest {
    private fun track(vararg p: Pair<Double, Double>) = Track("t", p.map { TrackPoint(it.first, it.second) })

    @Test
    fun `track shapes fit the unit square, north up, centred, with their last point`() {
        val long = Track("long", List(500) { TrackPoint(46.0 + it * 0.001, 14.0) }) // north–south line
        val lines = thumbLines(listOf(long, track(46.0 to 14.0, 46.0 to 14.1)))
        assertEquals(2, lines.size)
        val ns = lines[0]
        assertTrue(ns.size / 2 in 55..65, "at most ~60 points: ${ns.size / 2}")
        assertEquals(1f, ns[1], 1e-4f, "first point (south) at the bottom")
        assertEquals(0f, ns[ns.size - 1], 1e-4f, "last point (north) at the top – kept")
        assertTrue(lines.flatMap { it.toList() }.all { it in 0f..1f })
        // the east–west track lies at the bottom edge and is centred horizontally (aspect kept)
        val ew = lines[1]
        assertEquals(1f - ew[0], ew[2], 1e-4f)
    }

    @Test
    fun `a track without extent gives finite points, nothing gives nothing`() {
        val dot = thumbLines(listOf(track(46.0 to 14.0, 46.0 to 14.0)))
        assertTrue(dot.single().all { it.isFinite() }, dot.single().toList().toString())
        assertTrue(thumbLines(emptyList()).isEmpty())
    }
}
