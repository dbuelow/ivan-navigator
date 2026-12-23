package app.ivan.core

import app.ivan.core.download.OamCatalog
import app.ivan.core.gpx.GpxParseException
import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.GpxRecording
import app.ivan.core.gpx.RecordingFilter
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.nav.AltitudeFilter
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.GpsSearch
import app.ivan.core.nav.SatelliteReport
import app.ivan.core.nav.TrackMatcher
import app.ivan.core.ridelog.JsonLine
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for the findings of the December 2026 review (REVIEW.md). */
class ReviewRegressionTest {
    private fun gpx(body: String) = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">$body</gpx>"""
    private fun parse(body: String) = GpxParser.parse(ByteArrayInputStream(gpx(body).toByteArray()))

    @Test
    fun `point, track and waypoint counts are limited`() {
        val points = StringBuilder("""<gpx><trk><trkseg>""")
        repeat(GpxParser.MAX_POINTS + 1) { points.append("""<trkpt lat="47" lon="11"/>""") }
        points.append("</trkseg></trk></gpx>")
        assertFailsWith<GpxParseException> { parse(points.toString()) }

        val tracks = StringBuilder("<gpx>")
        repeat(GpxParser.MAX_TRACKS + 1) { tracks.append("""<trk><trkseg><trkpt lat="47" lon="11"/><trkpt lat="47.001" lon="11"/></trkseg></trk>""") }
        tracks.append("</gpx>")
        assertFailsWith<GpxParseException> { parse(tracks.toString()) }

        val wpts = StringBuilder("<gpx>")
        repeat(GpxParser.MAX_WAYPOINTS + 1) { wpts.append("""<wpt lat="47" lon="11"/>""") }
        wpts.append("</gpx>")
        assertFailsWith<GpxParseException> { parse(wpts.toString()) }
    }

    @Test
    fun `nested markup keeps the text of the enclosing name element`() {
        val g = parse("""<trk><name>A<b/>B</name><trkseg><trkpt lat="1" lon="2"/><trkpt lat="1.1" lon="2.1"/></trkseg></trk>""")
        assertEquals("AB", g.tracks.single().name)
        val withText = parse("""<trk><name>A<b>X</b>B</name><trkseg><trkpt lat="1" lon="2"/><trkpt lat="1.1" lon="2.1"/></trkseg></trk>""")
        assertEquals("AXB", withText.tracks.single().name)
    }

    @Test
    fun `points are only read in their own parent elements`() {
        val stray = parse("""<trk><trkpt lat="47" lon="11"/><trkseg><trkpt lat="47" lon="11"/><trkpt lat="47.001" lon="11"/></trkseg></trk>""")
        assertEquals(2, stray.tracks.single().points.size)
        val strayWpt = parse("""<metadata><wpt lat="47" lon="11"/></metadata><trk><trkseg><trkpt lat="47" lon="11"/><trkpt lat="47.001" lon="11"/></trkseg></trk>""")
        assertEquals(0, strayWpt.waypoints.size)
        val strayRtept = parse("""<rte><trkseg><rtept lat="47" lon="11"/></trkseg><rtept lat="47" lon="11"/><rtept lat="47.001" lon="11"/></rte>""")
        assertEquals(2, strayRtept.tracks.single().points.size)
    }

    @Test
    fun `catalog skips absurd sizes and keeps the first duplicate row`() {
        val html = """<a href="big.zip">big.zip</a> 01-Jan-2024 10:00 9223372036854775807
<a href="zero.zip">zero.zip</a> 01-Jan-2024 10:00 0
<a href="dup.zip">dup.zip</a> 01-Jan-2024 10:00 1000
<a href="dup.zip">dup.zip</a> 02-Jan-2024 10:00 2000"""
        val maps = OamCatalog.parseListing(html, "europe")
        assertEquals(listOf("dup"), maps.map { it.name })
        assertEquals(1000L, maps.single().sizeBytes)
    }

    @Test
    fun `json lines reject duplicate keys and numbers beyond long`() {
        val dup = assertFailsWith<IllegalArgumentException> { JsonLine.parse("""{"lat":47,"lat":95}""") }
        assertTrue("duplicate" in dup.message!!)
        val big = assertFailsWith<IllegalArgumentException> { JsonLine.parse("""{"a":99999999999999999999}""") }
        assertTrue("bad number" in big.message!!)
        val longLine = assertFailsWith<IllegalArgumentException> { JsonLine.parse("{\"a\":\"" + "x".repeat(JsonLine.MAX_LINE_CHARS) + "\"}") }
        assertTrue("line longer" in longLine.message!!)
    }

    @Test
    fun `gps search survives a clock jumping backwards`() {
        val g = GpsSearch()
        val report = SatelliteReport(10, 4, 30.0)
        for (i in 0 until 2_000) g.update(2_000L - i, report)
        val f = GpsSearch::class.java.getDeclaredField("samples")
        f.isAccessible = true
        assertTrue((f.get(g) as Collection<*>).size <= 5)
    }

    @Test
    fun `sun times handle invalid coordinates without throwing`() {
        val t = 1_700_000_000_000L
        val nan = sunTimes(Double.NaN, 11.0, t)
        assertNull(nan.sunriseMs); assertNull(nan.sunsetMs)
        assertFalse(nan.polarDay); assertFalse(nan.polarNight)
        val inf = sunTimes(47.0, Double.POSITIVE_INFINITY, t)
        assertNull(inf.sunriseMs); assertNull(inf.sunsetMs)
        val pole = sunTimes(90.0, 11.0, t)
        assertNull(pole.sunriseMs); assertNull(pole.sunsetMs)
        assertFalse(isNight(Double.NaN, 11.0, t))
    }

    @Test
    fun `track matcher keeps a usable frame at the pole`() {
        val track = Track("pole", listOf(TrackPoint(89.9999, 0.0), TrackPoint(89.9999, 10.0)))
        val r = TrackMatcher(track).nearest(89.9999, 5.0, 5000.0)
        assertNotNull(r)
        assertTrue(r.distM < 0.1)
        assertEquals(0.97, r.alongM, 0.05)
    }

    @Test
    fun `altitude filter drops fixes with impossible positions`() {
        val f = AltitudeFilter()
        assertNull(f.update(GpsFix(47.0, 11.0, null, null, null, 0, altitudeM = 300.0, receivedAtMs = 0)))
        assertNull(f.update(GpsFix(47.0, 11.0, null, null, null, 9_000, altitudeM = 300.0, receivedAtMs = 9_000)))
        assertNull(f.update(GpsFix(47.0, 11.0, null, null, null, 18_000, altitudeM = 300.0, receivedAtMs = 18_000)))
        assertEquals(300.0, f.update(GpsFix(47.0, 11.0, null, null, null, 27_000, altitudeM = 300.0, receivedAtMs = 27_000)))
        assertNull(f.update(GpsFix(95.0, 11.0, null, null, null, 28_000, altitudeM = 300.0, receivedAtMs = 28_000)))
        assertNull(f.update(GpsFix(Double.NaN, 11.0, null, null, null, 29_000, altitudeM = 300.0, receivedAtMs = 29_000)))
        assertEquals(300.0, f.update(GpsFix(47.0, 11.0, null, null, null, 30_000, altitudeM = 300.0, receivedAtMs = 30_000)))
    }

    @Test
    fun `recording filter and point writer tolerate extreme values`() {
        val r = RecordingFilter()
        assertFalse(r.accept(Double.NaN, 11.0, null, 0L))
        assertFalse(r.accept(95.0, 11.0, null, 0L))
        assertFalse(r.accept(47.0, 11.0, Double.NaN, 0L))
        assertTrue(r.accept(47.0, 11.0, null, Long.MAX_VALUE))
        assertTrue(r.accept(47.001, 11.0, null, Long.MIN_VALUE), "clock far back is not too soon")
        assertTrue(r.accept(47.002, 11.0, null, Long.MAX_VALUE), "huge forward jump does not overflow")
        assertEquals("", GpxRecording.point(Double.NaN, 11.0, null, 0L))
        val odd = GpxRecording.point(47.0, 11.0, 300.0, Long.MAX_VALUE)
        assertTrue(odd.startsWith("<trkpt"))
        assertTrue("<time>" in odd, "every epoch millisecond is inside the Instant range")
    }
}
