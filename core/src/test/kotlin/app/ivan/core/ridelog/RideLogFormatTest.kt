package app.ivan.core.ridelog

import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.nav.NavigationEngine
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.buildTrack
import app.ivan.core.nav.poseAt
import app.ivan.core.ridelog.RideLogFormat.results
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Every field of the ride log lines – a replay and the report read them (Review 18 mutation survivors). */
class RideLogFormatTest {

    private val track = buildTrack(0.0 to 2_000.0)

    @Test
    fun `a nav line holds the GPS inputs at full precision and the rounded results`() {
        val e = NavigationEngine().apply { setTrack(track, false, emptyList()) }
        val p = track.poseAt(1_000.0)
        val fix = GpsFix(p.lat, p.lon, 12.345678, 1.5, 4.25, 1_800_000_000_123L, simulated = true, altitudeM = 512.75, receivedAtMs = 98_765L, verticalAccuracyM = 24.5)
        val s = e.update(fix)
        val m = JsonLine.parse(RideLogFormat.nav(s))
        assertEquals("nav", m["type"]); assertEquals(1_800_000_000_123L, m["t"]); assertEquals(98_765L, m["rx"])
        assertEquals(p.lat, m["lat"]); assertEquals(p.lon, m["lon"]); assertEquals(512.75, m["alt"]); assertEquals(24.5, m["vacc"]); assertEquals(4.25, m["acc"])
        assertEquals(12.345678, m["gpsSpd"]); assertEquals(1.5, m["brg"]); assertEquals(true, m["sim"])
        assertEquals(12.35, m["spd"]); assertEquals(s.snapped, m["snap"]); assertEquals(s.autoZoom.toLong(), m["zoom"])
        val match = s.match!!
        assertEquals("%.1f".format(java.util.Locale.US, match.alongM).toDouble(), m["along"])
        assertEquals("%.1f".format(java.util.Locale.US, match.distanceToTrackM).toDouble(), m["dTrack"])
        assertEquals(Math.round(match.remainingM), m["left"])
        assertEquals(false, m["off"]); assertEquals(false, m["wrong"]); assertEquals(false, m["rev"]); assertEquals(false, m["end"])
        assertFalse("surface" in m, "no surface data loaded")
        assertEquals("gravel", JsonLine.parse(RideLogFormat.nav(s.copy(surface = app.ivan.core.nav.SurfaceClass.GRAVEL)))["surface"])
        RideLogFormat.endLastLine(java.io.File("/nonexistent/ride-log.jsonl")) // nothing to end, no error
        assertTrue(RideLogFormat.RESULT_FIELDS.filter { it != "curveIn" }.all { it in m }, "${m.keys}")
    }

    @Test
    fun `without a track or GPS values those fields are left out`() {
        val s = NavigationEngine().update(GpsFix(46.0, 14.0, null, null, null, 5L))
        val m = JsonLine.parse(RideLogFormat.nav(s))
        for (k in listOf("alt", "vacc", "acc", "gpsSpd", "brg", "dTrack", "along", "left", "off", "curveIn")) assertFalse(k in m, k)
        assertEquals(0.0, m["spd"]); assertEquals(false, m["sim"])
        val r = JsonLine().apply { results(s) }.finish()
        assertTrue(r.startsWith("{\"spd\":\"".dropLast(1)), r)
    }

    @Test
    fun `a track line names the track, its fingerprint, size and direction`() {
        val t = Track("TET \"SI\"", track.points)
        val m = JsonLine.parse(RideLogFormat.track(t, reversed = true, timeMs = 77L))
        assertEquals(mapOf<String, Any?>("type" to "track", "t" to 77L, "name" to "TET \"SI\"", "fp" to RideLogFormat.fingerprint(t), "points" to t.points.size.toLong(), "rev" to true), m)
        assertEquals(mapOf<String, Any?>("type" to "track", "t" to 78L, "cont" to true), JsonLine.parse(RideLogFormat.track(null, false, 78L, continued = true)))
    }

    @Test
    fun `the fingerprint depends on every coordinate and the point count`() {
        val pts = track.points
        val fp = RideLogFormat.fingerprint(Track("a", pts))
        assertEquals(fp, RideLogFormat.fingerprint(Track("other name", pts)), "the name does not count")
        assertTrue(fp.matches(Regex("[0-9a-f]{8}-${pts.size}")), fp)
        assertTrue(RideLogFormat.isFingerprint(fp))
        for (bad in listOf("", "abc", "../../x", "0123abcd-12/../../x", "0123ABCD-12", "0123abcd-", "0123abcd-1a", "0123abcd-12\n"))
            kotlin.test.assertFalse(RideLogFormat.isFingerprint(bad), bad)
        val moved = pts.toMutableList().apply { this[3] = TrackPoint(this[3].lat, this[3].lon + 1e-9) }
        assertNotEquals(fp, RideLogFormat.fingerprint(Track("a", moved)))
        val swapped = pts.toMutableList().apply { this[3] = TrackPoint(this[3].lon, this[3].lat) }
        assertNotEquals(fp, RideLogFormat.fingerprint(Track("a", swapped)))
    }

    @Test
    fun `the track copy keeps elevations and escapes the name`() {
        val t = Track("A & <B>", listOf(TrackPoint(46.0, 14.0, 512.5), TrackPoint(46.001, 14.0)))
        val gpx = RideLogFormat.gpx(t)
        assertTrue("A &amp; &lt;B&gt;" in gpx, gpx)
        val back = GpxParser.parse(gpx.byteInputStream(), "x").tracks.single()
        assertEquals(listOf(512.5, null), back.points.map { it.ele })
    }

    @Test
    fun `JSON lines with escapes, control characters, rounding, missing values and whitespace`() {
        val line = JsonLine().apply {
            str("s", "tab\tquote\"back\\u\u0001"); str("none", null); num("r", 2.345, 1); num("nan", Double.NaN, 1); num("nul", null, 1)
            raw("inf", Double.POSITIVE_INFINITY); raw("n", null); num("i", 7); num("l", -3L)
        }.finish()
        assertEquals("{\"s\":\"tab\\u0009quote\\\"back\\\\u\\u0001\",\"r\":2.3,\"i\":7,\"l\":-3}", line)
        assertEquals(mapOf<String, Any?>("s" to "tab\tquote\"back\\u\u0001", "r" to 2.3, "i" to 7L, "l" to -3L), JsonLine.parse(line))
        assertEquals(mapOf<String, Any?>(), JsonLine.parse(" { } "))
        assertEquals(mapOf<String, Any?>("t" to "a\tb A"), JsonLine.parse("{\"t\":\"a\\tb \\u0041\"}"))
        assertEquals(mapOf<String, Any?>("a" to null, "b" to false, "c" to "x\ny\r\u000c\b/", "d" to -1.5e3),
            JsonLine.parse("{ \"a\" : null , \"b\":false,\"c\":\"x\\ny\\r\\f\\b\\/\",\"d\":-1.5e3 }"))
        for (bad in listOf("", "{", "{\"a\"}", "{\"a\":}", "{\"a\":1,}", "{\"a\":1", "[1]", "{\"a\":\"x}")) {
            assertFailsWith<IllegalArgumentException>(bad) { JsonLine.parse(bad) }
        }
    }

    @Test
    fun `satellites and values of other modules`() {
        val r = app.ivan.core.nav.SatelliteReport.of(listOf(40.0, 30.0, 0.0, 20.0), listOf(true), listOf(true, true, true))
        assertEquals("""{"type":"sats","t":5,"rx":7,"found":3,"used":2,"cn0":35.0,"best":30.0}""", RideLogFormat.satellites(r, 5, 7))
        assertEquals("""{"type":"engine","t":5,"rx":7,"rpm":1586.25}""", RideLogFormat.values("engine", mapOf("rpm" to 1586.25), 5, 7))
        assertEquals("""{"type":"engine","t":5,"rx":7}""", RideLogFormat.values("engine", emptyMap(), 5, 7))
    }
}
