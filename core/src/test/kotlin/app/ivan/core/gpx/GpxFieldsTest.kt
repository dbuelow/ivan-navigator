package app.ivan.core.gpx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which GPX element feeds which field, the text limit, and the bounding box (Review 18 mutation survivors). */
class GpxFieldsTest {

    private fun parse(xml: String) = GpxParser.parse(xml.trimIndent().byteInputStream(), "F")

    private fun gpx(body: String, ns: String = """ xmlns="http://www.topografix.com/GPX/1/1"""") =
        """<?xml version="1.0"?><gpx version="1.1" creator="t"$ns>$body</gpx>"""

    @Test
    fun `names, descriptions and elevations come only from their own parent`() {
        val f = parse(
            gpx(
                """
                <metadata><name>File</name></metadata>
                <wpt lat="46.0" lon="14.0"><name>W</name><ele>400</ele><cmt>first</cmt><desc>second</desc></wpt>
                <wpt lat="46.1" lon="14.0"><desc>only desc</desc></wpt>
                <wpt lat="46.2" lon="14.0"><name></name></wpt>
                <trk><name>T</name><desc>track desc</desc><ele>999</ele>
                  <trkseg><trkpt lat="46.0" lon="14.0"><name>point name</name><desc>pd</desc><ele>310</ele></trkpt>
                  <trkpt lat="46.01" lon="14.0"/></trkseg></trk>
                <rte><name>R</name><rtept lat="46.0" lon="14.2"><ele>320</ele></rtept><rtept lat="46.01" lon="14.2"/></rte>
                <extensions><wpt lat="47.0" lon="15.0"><name>nested</name></wpt></extensions>
                """,
            ),
        )
        assertEquals("File", f.name)
        assertEquals(listOf("W", null, null), f.waypoints.map { it.name }, "an empty name is no name; a nested wpt is not a waypoint")
        assertEquals(listOf("first", "only desc", null), f.waypoints.map { it.description }, "the first of cmt/desc wins")
        assertEquals(listOf("T", "R"), f.tracks.map { it.name }, "names of points or descs don't rename tracks")
        assertEquals(listOf(310.0, null), f.tracks[0].points.map { it.ele }, "a track's own <ele> is no point elevation")
        assertEquals(320.0, f.tracks[1].points[0].ele)
    }

    @Test
    fun `GPX 1_0 file name at the root, metadata wins and an empty one counts as none`() {
        assertEquals("Root", parse(gpx("""<name>Root</name><wpt lat="1" lon="1"/>""", ns = "")).name)
        assertEquals("Meta", parse(gpx("""<metadata><name>Meta</name></metadata><name>Root</name><wpt lat="1" lon="1"/>""")).name)
        assertNull(parse(gpx("""<metadata><name> </name></metadata><wpt lat="1" lon="1"/>""")).name)
        assertNull(parse(gpx("""<name></name><wpt lat="1" lon="1"/>""", ns = "")).name)
        // a track's name never becomes the file's
        assertNull(parse(gpx("""<trk><name>T</name><trkseg><trkpt lat="1" lon="1"/><trkpt lat="1.1" lon="1"/></trkseg></trk>""")).name)
    }

    @Test
    fun `a track inside another element is not a track, empty segments do not split`() {
        val f = parse(
            gpx(
                """
                <trk><name>A</name><trkseg/><trkseg><trkpt lat="46.0" lon="14.0"/></trkseg><trkseg/>
                  <trkseg><trkpt lat="46.0001" lon="14.0"/><trkpt lat="46.0002" lon="14.0"/></trkseg></trk>
                <trk><name>Empty</name></trk>
                <extensions><trk><name>X</name><trkseg><trkpt lat="1" lon="1"/><trkpt lat="1.1" lon="1"/></trkseg></trk></extensions>
                """,
            ),
        )
        assertEquals(listOf("A"), f.tracks.map { it.name }, "a track without points is no track")
        assertEquals(3, f.tracks[0].points.size)
    }

    @Test
    fun `segment gaps up to 200 m join, larger ones start a new part`() {
        // 0.0018° latitude ≈ 200.2 m, 0.0017° ≈ 189 m
        fun two(gapDeg: Double) = parse(
            gpx(
                """<trk><name>G</name><trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.001" lon="14.0"/></trkseg>
                <trkseg><trkpt lat="${46.001 + gapDeg}" lon="14.0"/><trkpt lat="${46.002 + gapDeg}" lon="14.0"/></trkseg></trk>""",
            ),
        ).tracks
        assertEquals(listOf("G"), two(0.0017).map { it.name })
        assertEquals(listOf("G", "G (2)"), two(0.0019).map { it.name })
    }

    @Test
    fun `element text is limited to 64 k characters`() {
        val ok = "a".repeat(GpxParser.MAX_TEXT_CHARS)
        assertEquals(ok, parse(gpx("""<wpt lat="1" lon="1"><name>$ok</name></wpt>""")).waypoints[0].name)
        val e = assertFailsWith<GpxParseException> { parse(gpx("""<wpt lat="1" lon="1"><name>${ok}b</name></wpt>""")) }
        assertTrue("too long" in e.message.orEmpty(), e.message)
        // The limit is per element, not per file
        val many = (1..4).joinToString("") { """<wpt lat="1" lon="1"><desc>$ok</desc></wpt>""" }
        assertEquals(4, parse(gpx(many)).waypoints.size)
    }

    @Test
    fun `markup inside a text is kept as its text`() {
        fun name(xml: String) = parse(gpx("""<wpt lat="1" lon="1"><ele>5</ele><name>$xml</name><desc>d</desc></wpt>""")).waypoints[0].also {
            assertEquals("d", it.description)
        }.name
        assertEquals("AB", name("A<b/>B"))
        assertEquals("AXB", name("A<b>X</b>B"))
        assertEquals("AXB", name("A<name>X</name>B"))
    }

    @Test
    fun `bounding box of tracks and waypoints`() {
        val f = parse(
            gpx(
                """<wpt lat="45.5" lon="13.0"/>
                <trk><trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.5" lon="14.8"/></trkseg></trk>""",
            ),
        )
        val b = f.boundingBox!!
        assertEquals(BoundingBox(45.5, 13.0, 46.5, 14.8), b)
        assertEquals(46.0, b.centerLat); assertEquals(13.9, b.centerLon, 1e-9)
        assertEquals(BoundingBox(-10.0, -20.0, -1.0, -2.0), BoundingBox.of(listOf(TrackPoint(-1.0, -20.0), TrackPoint(-10.0, -2.0))))
        assertNull(BoundingBox.of(emptyList()))
        assertEquals(BoundingBox(0.0, 0.0, 3.0, 4.0), BoundingBox(1.0, 0.0, 3.0, 2.0).union(BoundingBox(0.0, 1.0, 2.0, 4.0)))
    }
}
