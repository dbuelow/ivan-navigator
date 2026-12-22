package app.ivan.core.gpx

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GpxRecordingTest {

    private val start = GeoPoint(46.3055, 13.4171)

    @Test
    fun `written recording is valid GPX and can be read back unfinished`() {
        val pts = (0 until 10).map { destination(start, 90.0, it * 20.0) }
        val sb = StringBuilder(GpxRecording.header("Ride <3 & co"))
        pts.take(5).forEachIndexed { i, p -> sb.append(GpxRecording.point(p.lat, p.lon, 500.0 + i, 1_764_770_000_000L + i * 1000L)) }
        // Interrupted (crash) – continues in a new segment
        assertFalse(GpxRecording.isFinished(sb.toString()))
        assertEquals(5, GpxRecording.readPoints(sb.lineSequence()).size)
        sb.append(GpxRecording.SEGMENT_BREAK)
        pts.drop(5).forEach { p -> sb.append(GpxRecording.point(p.lat, p.lon, null, 1_764_770_100_000L)) }
        sb.append(GpxRecording.FOOTER)
        assertTrue(GpxRecording.isFinished(sb.toString()))

        val gpx = GpxParser.parse(sb.toString().byteInputStream())
        assertEquals("Ride <3 & co", gpx.tracks.single().name)
        assertEquals("Ride <3 & co", gpx.name)
        val t = gpx.tracks.single()
        assertEquals(10, t.points.size)
        assertEquals(pts[3].lat, t.points[3].lat, 1e-7)
        assertEquals(503.0, t.points[3].ele!!, 1e-9)
        assertEquals(180.0, t.lengthMeters, 0.5)
        val back = GpxRecording.readPoints(sb.lineSequence())
        assertEquals(10, back.size)
        back.forEachIndexed { i, p -> assertEquals(pts[i].lat, p.lat, 1e-7); assertEquals(pts[i].lon, p.lon, 1e-7) }
    }

    @Test
    fun `a damaged point line is skipped, the rest stays readable`() {
        val lines = sequenceOf(
            GpxRecording.header("Ride"),
            GpxRecording.point(46.0, 14.0, null, 0L),
            "<trkpt lat=\"46.1.2\" lon=\"14.0\"><time>x</time></trkpt>",
            "<trkpt lat=\"95.0\" lon=\"14.0\"><time>x</time></trkpt>",
            "<trkpt lat=\"46.0\" lon=\"-.\"><time>x</time></trkpt>",
            GpxRecording.point(46.001, 14.0, null, 1000L),
        ).flatMap { it.lineSequence() }
        assertEquals(listOf(GeoPoint(46.0, 14.0), GeoPoint(46.001, 14.0)), GpxRecording.readPoints(lines))
    }

    @Test
    fun `half written line is cut off before continuing`() {
        val f = java.io.File.createTempFile("rec", ".gpx")
        try {
            f.writeText(GpxRecording.header("R") + GpxRecording.point(46.0, 14.0, 1.0, 0) + GpxRecording.point(46.001, 14.0, 1.0, 1000) +
                "<trkpt lat=\"46.002\" lon=\"14.0\"><ele>1.0</el") // power loss mid-line
            GpxRecording.repairTail(f)
            f.appendText(GpxRecording.SEGMENT_BREAK + GpxRecording.point(46.0013, 14.0, 1.0, 2000) + GpxRecording.FOOTER)
            val gpx = f.inputStream().use { GpxParser.parse(it) }
            assertEquals(3, gpx.tracks.sumOf { it.points.size })
            val segs = f.bufferedReader().useLines { GpxRecording.readSegments(it) }
            assertEquals(listOf(2, 1), segs.map { it.size })
            GpxRecording.repairTail(f) // complete file: unchanged
            assertTrue(GpxRecording.isFinished(f.readText()))
        } finally { f.delete() }
    }

    @Test
    fun `geoid height from the built-in grid`() {
        // Android's AltitudeConverter at Bovec: GPS 300.0 m → 252.2 m above sea level (geoid 47.8 m)
        // Found by its absolute path from any class (the release build renames Geoid – review 6 tablet crash)
        assertTrue(Thread.currentThread().contextClassLoader.getResource(app.ivan.core.Geoid.RESOURCE.removePrefix("/")) != null)
        assertTrue(app.ivan.core.Geoid.available)
        assertEquals(47.8, app.ivan.core.Geoid.heightM(46.3055, 13.4171), 1.0)
        assertEquals(-104.4, app.ivan.core.Geoid.heightM(5.0, 78.0), 0.05)    // grid node south of India (Indian Ocean low)
        assertTrue(app.ivan.core.Geoid.heightM(89.99, 179.99).isFinite())
        assertTrue(app.ivan.core.Geoid.heightM(-90.0, -180.0).isFinite())
    }

    @Test
    fun `filter ignores jitter and inaccurate fixes`() {
        val f = RecordingFilter()
        assertTrue(f.accept(start.lat, start.lon, 5.0))
        // Standing: ±3 m jitter adds nothing
        repeat(20) { k ->
            val p = destination(start, k * 137.0 % 360, 3.0)
            assertFalse(f.accept(p.lat, p.lon, 6.0))
        }
        assertEquals(0.0, f.distanceM)
        // Inaccurate fix far away is dropped
        val far = destination(start, 0.0, 200.0)
        assertFalse(f.accept(far.lat, far.lon, 80.0))
        // Riding: every 10 m counted
        for (k in 1..10) {
            val p = destination(start, 90.0, k * 10.0)
            assertTrue(f.accept(p.lat, p.lon, 5.0))
        }
        assertEquals(100.0, f.distanceM, 0.5)

        // Resume after restart: distance within segments, no distance across the gap
        val g = RecordingFilter()
        g.resume(listOf(listOf(start, destination(start, 90.0, 50.0)), listOf(destination(start, 0.0, 1000.0), destination(start, 0.0, 1030.0))))
        assertEquals(80.0, g.distanceM, 0.5)
        val elsewhere = destination(start, 180.0, 20_000.0)
        assertTrue(g.accept(elsewhere.lat, elsewhere.lon, 5.0))
        assertEquals(80.0, g.distanceM, 0.5)
    }

    @Test
    fun `filter keeps about one point a second also from a 10 Hz receiver`() {
        fun points(stepMs: Long): Int {
            val f = RecordingFilter()
            var n = 0
            for (i in 0 until (60_000L / stepMs).toInt()) { // one minute at 50 km/h
                val p = destination(start, 90.0, 14.0 * i * stepMs / 1000.0)
                if (f.accept(p.lat, p.lon, 5.0, 1_000_000L + i * stepMs)) n++
            }
            return n
        }
        assertEquals(60, points(1000L)) // 1 Hz: every fix as before
        // 10 Hz: one point every 0.9–1 s (900 ms leave room for the jitter of 1 Hz receivers)
        assertTrue(points(100L) in 60..67, "10 Hz: ${points(100L)} points a minute")
    }

    @Test
    fun `points without or with impossible elevation, segment breaks and damaged lines are read safely`() {
        assertFalse("<ele>" in GpxRecording.point(46.0, 14.0, null, 0L))
        assertFalse("<ele>" in GpxRecording.point(46.0, 14.0, Double.NaN, 0L))
        assertTrue("<ele>512.3</ele>" in GpxRecording.point(46.0, 14.0, 512.34, 0L))
        val text = sequenceOf(
            GpxRecording.header("R"),
            "</trkseg><trkseg>",                                   // break before any point: no empty segment
            GpxRecording.point(46.0, 14.0, null, 0L),
            "<trkpt lat=\"95.0\" lon=\"14.0\">",                   // latitude out of range
            "<trkpt lat=\"-95.0\" lon=\"14.0\">",
            "<trkpt lat=\"46.0\" lon=\"-190.0\">",
            "<trkpt lat=\"46.0\" lon=\"190.0\">",                  // longitude out of range
            "<trkpt lat=\"46.1.2\" lon=\"14.0\">",                 // damaged number
            "<trkpt lat=\"46.0\" lon=\"14.1.1\">",
            "</trkseg><trkseg>",
            "</trkseg><trkseg>",                                   // two breaks in a row: one new segment
            GpxRecording.point(-46.5, -14.5, 3.0, 1_000L),
            "</trkseg><trkseg>",                                   // a break at the end: no empty segment
        ).flatMap { it.lineSequence() }
        val segs = GpxRecording.readSegments(text)
        assertEquals(listOf(listOf(GeoPoint(46.0, 14.0)), listOf(GeoPoint(-46.5, -14.5))), segs)
        assertEquals(2, GpxRecording.readPoints(text.asIterable().asSequence()).size)
        assertTrue(GpxRecording.isFinished("x</gpx>\n  "))
        assertFalse(GpxRecording.isFinished("x</trkpt>"))
    }

    @Test
    fun `repairing the tail of complete, empty, cut and newline-free files`() {
        val f = java.io.File.createTempFile("rec", ".gpx")
        try {
            f.writeText(""); GpxRecording.repairTail(f); assertEquals(0L, f.length())
            f.writeText("a\nb\n"); GpxRecording.repairTail(f); assertEquals("a\nb\n", f.readText())
            f.writeText("a\nb\n<trkpt la"); GpxRecording.repairTail(f); assertEquals("a\nb\n", f.readText())
            f.writeText("no newline at all"); GpxRecording.repairTail(f); assertEquals("", f.readText())
            // Only the last 8 kB are looked at: a cut line longer than that is shortened by 8 kB (19 001 → 10 809 bytes)
            f.writeText("x".repeat(10_000) + "\n" + "y".repeat(9_000)); GpxRecording.repairTail(f); assertEquals(10_809L, f.length())
        } finally { f.delete() }
    }

    @Test
    fun `the filter drops inaccurate, too early and too close fixes and resumes`() {
        val r = RecordingFilter()
        assertTrue(r.startsSegment)
        assertFalse(r.accept(46.0, 14.0, 30.0, 0L), "inaccurate")
        assertTrue(r.accept(46.0, 14.0, null, 0L))
        assertFalse(r.startsSegment)
        assertFalse(r.accept(46.001, 14.0, 5.0, 500L), "too soon after the last one")
        assertFalse(r.accept(46.00002, 14.0, 5.0, 2_000L), "2 m: no move")
        assertFalse(r.accept(46.00006, 14.0, 20.0, 3_000L), "7 m but the fix's noise is 10 m")
        assertTrue(r.accept(46.001, 14.0, 5.0, 4_000L))
        assertEquals(111.2, r.distanceM, 0.5)
        assertTrue(r.accept(46.002, 14.0, null, null), "no time: only the distance counts")
        assertTrue(r.accept(46.003, 14.0, null, 3_000L), "clock went back: not too soon")
        val untimed = RecordingFilter()
        assertTrue(untimed.accept(46.0, 14.0, null, null))
        assertTrue(untimed.accept(46.001, 14.0, null, 100L), "the first had no time: not too soon")
        r.resume(listOf(listOf(GeoPoint(46.0, 14.0), GeoPoint(46.001, 14.0)), listOf(GeoPoint(47.0, 14.0))))
        assertTrue(r.startsSegment)
        assertEquals(111.2, r.distanceM, 0.5)
    }

    @Test
    fun `the last point can make room for the footer`() {
        val f = File.createTempFile("ride", ".gpx")
        try {
            val head = GpxRecording.header("Ride") + GpxRecording.point(46.0, 14.0, 300.0, 0L)
            f.writeText(head + GpxRecording.point(46.1, 14.0, 300.0, 1000L))
            GpxRecording.dropLastPoint(f)
            assertEquals(head, f.readText())
            // Not a point: left alone
            f.writeText(head + GpxRecording.SEGMENT_BREAK)
            GpxRecording.dropLastPoint(f)
            assertEquals(head + GpxRecording.SEGMENT_BREAK, f.readText())
        } finally { f.delete() }
    }

    @Test
    fun `after a point that could not be written a new segment starts at the old distance`() {
        val f = RecordingFilter()
        f.accept(46.0, 14.0, 5.0, 0); f.accept(46.001, 14.0, 5.0, 10_000)
        val d = f.distanceM
        f.accept(46.002, 14.0, 5.0, 20_000)
        f.interrupt(d)
        assertEquals(d, f.distanceM); assertTrue(f.startsSegment)
        assertTrue(f.accept(46.01, 14.0, 5.0, 20_100))
        assertEquals(d, f.distanceM, "no distance across the gap")
    }
}
