package app.ivan.core.gpx

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpxParserTest {

    private fun parse(xml: String) = GpxParser.parse(xml.trimIndent().byteInputStream(), "Test")

    @Test
    fun `parses tracks, segments, waypoints and metadata name`() {
        val gpx = parse(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="t" xmlns="http://www.topografix.com/GPX/1/1">
              <metadata><name>TET Test</name></metadata>
              <wpt lat="46.0" lon="14.0"><name>CAMPING_A</name><desc>nice</desc></wpt>
              <trk><name>Day 1</name>
                <trkseg>
                  <trkpt lat="46.0" lon="14.0"><ele>300.5</ele><time>2026-01-01T00:00:00Z</time></trkpt>
                  <trkpt lat="46.01" lon="14.0"/>
                </trkseg>
                <trkseg>
                  <trkpt lat="46.0105" lon="14.0"/>
                </trkseg>
              </trk>
              <trk><name>Day 1 Hard</name>
                <trkseg><trkpt lat="46.0" lon="14.1"/><trkpt lat="46.1" lon="14.1"/></trkseg>
              </trk>
            </gpx>
            """,
        )
        assertEquals("TET Test", gpx.name)
        assertEquals(listOf("Day 1", "Day 1 Hard"), gpx.tracks.map { it.name })
        // segments of a track are concatenated, tracks are not
        assertEquals(3, gpx.tracks[0].points.size)
        assertEquals(300.5, gpx.tracks[0].points[0].ele)
        assertNull(gpx.tracks[0].points[1].ele)
        assertEquals(1, gpx.waypoints.size)
        assertEquals("CAMPING_A", gpx.waypoints[0].name)
        assertEquals("nice", gpx.waypoints[0].description)
    }

    @Test
    fun `descriptions of the file and its tracks are read`() {
        val gpx = parse(
            """
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <metadata><name>F</name><desc>Whole file</desc></metadata>
              <trk><name>A</name><cmt>a comment</cmt><desc>Day one</desc><trkseg><trkpt lat="46" lon="14"/><trkpt lat="46.01" lon="14"/></trkseg></trk>
              <trk><name>B</name><cmt>only a comment</cmt><trkseg><trkpt lat="46" lon="14"/><trkpt lat="46.01" lon="14"/></trkseg></trk>
              <trk><name>C</name><desc></desc><trkseg><trkpt lat="46" lon="14"/><trkpt lat="46.01" lon="14"/></trkseg></trk>
              <trk><name>D</name><desc>desc first</desc><cmt>then a comment</cmt><trkseg><trkpt lat="46" lon="14"/><trkpt lat="46.01" lon="14"/></trkseg></trk>
            </gpx>
            """,
        )
        assertEquals("Whole file", gpx.description)
        assertEquals(listOf("Day one", "only a comment", null, "desc first"), gpx.tracks.map { it.description })
        // A comment is no file description; an empty one is none; the first one counts
        assertNull(parse("""<gpx><metadata><cmt>c</cmt><desc></desc></metadata><wpt lat="1" lon="2"/></gpx>""").description)
        assertEquals("first", parse("""<gpx><metadata><desc>first</desc></metadata><desc>second</desc><wpt lat="1" lon="2"/></gpx>""").description)
        // GPX 1.0: on the root element
        assertEquals("Old", parse("""<gpx version="1.0"><desc>Old</desc><wpt lat="1" lon="2"/></gpx>""").description)
        assertNull(parse("""<gpx><wpt lat="1" lon="2"><desc>wp</desc></wpt></gpx>""").description)
    }

    @Test
    fun `track length uses cumulative distance`() {
        val gpx = parse(
            """
            <gpx xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>
              <trkpt lat="46.0" lon="14.0"/><trkpt lat="46.01" lon="14.0"/><trkpt lat="46.02" lon="14.0"/>
            </trkseg></trk></gpx>
            """,
        )
        val t = gpx.tracks.single()
        assertEquals(2 * 1112.0, t.lengthMeters, 5.0) // 0.01° latitude ≈ 1112 m
        assertEquals(0.0, t.cumulativeMeters[0])
        assertEquals("Test 1", t.name) // fallback name
    }

    @Test
    fun `routes are read as tracks and GPX 1_0 without namespace works`() {
        val gpx = parse(
            """
            <gpx version="1.0"><name>Old</name>
              <rte><name>R</name><rtept lat="1" lon="2"/><rtept lat="1.1" lon="2"/></rte>
            </gpx>
            """,
        )
        assertEquals("Old", gpx.name)
        assertEquals("R", gpx.tracks.single().name)
    }

    @Test
    fun `tracks with fewer than two points are skipped`() {
        val gpx = parse("""<gpx><trk><trkseg><trkpt lat="1" lon="2"/></trkseg></trk><wpt lat="1" lon="2"/></gpx>""")
        assertTrue(gpx.tracks.isEmpty())
        assertEquals(1, gpx.waypoints.size)
    }

    @Test
    fun `implausible elevations count as unknown, 0-0 points are dropped`() {
        val gpx = parse(
            """
            <gpx><trk><trkseg>
              <trkpt lat="46.0" lon="14.0"><ele>500</ele></trkpt>
              <trkpt lat="0" lon="0"><ele>0</ele></trkpt>
              <trkpt lat="46.001" lon="14.0"><ele>Infinity</ele></trkpt>
              <trkpt lat="46.002" lon="14.0"><ele>1e309</ele></trkpt>
              <trkpt lat="46.003" lon="14.0"><ele>NaN</ele></trkpt>
              <trkpt lat="46.004" lon="14.0"><ele>12000</ele></trkpt>
              <trkpt lat="46.005" lon="14.0"><ele>-420</ele></trkpt>
            </trkseg></trk><wpt lat="0" lon="0"/><wpt lat="0" lon="14"/></gpx>
            """,
        )
        assertEquals(listOf(500.0, null, null, null, null, -420.0), gpx.tracks.single().points.map { it.ele })
        assertEquals(listOf(14.0), gpx.waypoints.map { it.lon }) // only exactly 0/0 is dropped
    }

    @Test
    fun `invalid input is rejected`() {
        assertFailsWith<GpxParseException> { parse("not xml") }
        assertFailsWith<GpxParseException> { parse("<gpx></gpx>") }
        assertFailsWith<GpxParseException> { parse("""<gpx><wpt lat="95" lon="2"/></gpx>""") }
        assertFailsWith<GpxParseException> { parse("""<gpx><wpt lon="2"/></gpx>""") }
    }

    /** Real files from testdata/gpx (not in the repo) – skipped if missing. */
    @Test
    fun `real TET and ACT files`() {
        val dir = File(System.getProperty("ivan.testdata") ?: return, "gpx")
        File(dir, "TETSLO.gpx").takeIf { it.exists() }?.let { f ->
            val gpx = f.inputStream().buffered().use { GpxParser.parse(it) }
            assertEquals(1, gpx.tracks.size)
            assertEquals(9712, gpx.tracks[0].points.size)
            assertEquals(386.4, gpx.tracks[0].lengthMeters / 1000, 0.5)
            assertEquals(43, gpx.waypoints.size)
        }
        File(dir, "ACTHR.gpx").takeIf { it.exists() }?.let { f ->
            val gpx = f.inputStream().buffered().use { GpxParser.parse(it) }
            assertEquals(10, gpx.tracks.size)
            assertEquals(1005.5, gpx.tracks.sumOf { it.lengthMeters } / 1000, 1.0) // sum of the stages without the gaps between them
        }
    }

    @Test
    fun `unnamed tracks get a made-up name that is marked as such`() {
        val gpx = parse(
            """
            <gpx version="1.1" creator="t">
              <trk><trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.01" lon="14.0"/></trkseg></trk>
              <trk><name>  </name><trkseg><trkpt lat="46.0" lon="14.1"/><trkpt lat="46.01" lon="14.1"/></trkseg></trk>
              <trk><name>Day 3</name><trkseg><trkpt lat="46.0" lon="14.2"/><trkpt lat="46.01" lon="14.2"/></trkseg></trk>
            </gpx>
            """,
        )
        assertEquals(listOf("Test 1", "Test 2", "Day 3"), gpx.tracks.map { it.name })
        assertEquals(listOf(false, false, true), gpx.tracks.map { it.hasOwnName })
    }

    @Test
    fun `the first description of a waypoint counts, empty ones are left out`() {
        val gpx = parse(
            """
            <gpx version="1.1"><wpt lat="46.0" lon="14.0"><cmt>first</cmt><desc>second</desc></wpt>
            <wpt lat="46.1" lon="14.0"><cmt></cmt><desc>only</desc></wpt>
            <trk><trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.1" lon="14.0"/></trkseg></trk></gpx>
            """,
        )
        assertEquals(listOf<String?>("first", "only"), gpx.waypoints.map { it.description })
    }
}
