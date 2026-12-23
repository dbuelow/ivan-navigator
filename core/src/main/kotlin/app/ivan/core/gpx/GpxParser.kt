package app.ivan.core.gpx

import app.ivan.core.distanceMeters
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

class GpxParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Streaming GPX parser (SAX, available on Android and the JVM without extra libraries).
 * Reads GPX 1.0/1.1: <trk>/<trkseg>/<trkpt>, <rte>/<rtept>, <wpt>. Extensions are ignored.
 *
 * GPX files come from other apps (open/share), so the parser is hardened: no DTDs where the parser
 * supports refusing them, external entities never resolved, text per element capped (entity bombs).
 */
object GpxParser {

    /** Longest text of one element (names, descriptions, numbers) – larger means a broken or hostile file. */
    const val MAX_TEXT_CHARS = 64 * 1024

    private val HARDENING = listOf(
        "http://apache.org/xml/features/disallow-doctype-decl" to true,
        "http://xml.org/sax/features/external-general-entities" to false,
        "http://xml.org/sax/features/external-parameter-entities" to false,
        "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
    )

    fun parse(input: InputStream, fallbackName: String = "Track"): GpxFile {
        val handler = Handler(fallbackName)
        try {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                isValidating = false
                // Not every parser knows every feature (Android's Expat vs. the JVM's Xerces)
                HARDENING.forEach { (feature, on) -> runCatching { setFeature(feature, on) } }
            }
            factory.newSAXParser().parse(input, handler)
        } catch (e: GpxParseException) {
            throw e
        } catch (e: Exception) {
            throw GpxParseException("invalid GPX: ${e.message}", e)
        }
        if (handler.tracks.isEmpty() && handler.waypoints.isEmpty()) throw GpxParseException("GPX contains no tracks, routes or waypoints")
        return GpxFile(handler.fileName, handler.tracks, handler.waypoints, handler.fileDesc)
    }

    private class Handler(private val fallbackName: String) : DefaultHandler() {
        val tracks = mutableListOf<Track>()
        val waypoints = mutableListOf<Waypoint>()
        var fileName: String? = null
        var fileDesc: String? = null

        private val path = ArrayDeque<String>()
        /** Text of the element in [TEXT_ELEMENTS] being read, with that of markup inside it (`<name>A<b>B</b></name>`). */
        private val text = StringBuilder()
        /** Depth of that element in [path], -1 outside of one. */
        private var textDepth = -1

        private var trackName: String? = null
        private var trackDesc: String? = null
        private var trackPoints: MutableList<TrackPoint>? = null
        /** Segments of the current <trk>; joined unless the gap between them is larger than [MAX_JOIN_GAP_M]. */
        private var segments: MutableList<MutableList<TrackPoint>> = mutableListOf()

        private var ptLat = 0.0
        private var ptLon = 0.0
        private var ptEle: Double? = null
        private var ptName: String? = null
        private var ptDesc: String? = null

        override fun startElement(uri: String?, localName: String, qName: String?, attrs: Attributes) {
            val name = localName.ifEmpty { qName.orEmpty() }
            if (textDepth < 0 && name in TEXT_ELEMENTS) { textDepth = path.size; text.setLength(0) }
            when (name) {
                "trk", "rte" -> if (parent() == "gpx") { trackName = null; trackDesc = null; segments = mutableListOf(); trackPoints = mutableListOf<TrackPoint>().also { segments += it } }
                "trkseg" -> if (parent() == "trk" && trackPoints?.isNotEmpty() == true) trackPoints = mutableListOf<TrackPoint>().also { segments += it }
                "trkpt", "rtept", "wpt" -> {
                    ptLat = coord(attrs, "lat", -90.0..90.0)
                    ptLon = coord(attrs, "lon", -180.0..180.0)
                    ptEle = null; ptName = null; ptDesc = null
                }
            }
            path.addLast(name)
        }

        /** Never load external entities or DTDs – whatever the parser's defaults are. */
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = InputSource(StringReader(""))

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (textDepth < 0) return
            if (text.length + length > MAX_TEXT_CHARS) throw GpxParseException("element text too long")
            text.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String?, localName: String, qName: String?) {
            val name = path.removeLast()
            val value = if (path.size == textDepth) { textDepth = -1; text.toString().trim() } else ""
            val parent = parent()
            when (name) {
                "ele" -> if (parent in POINT_ELEMENTS) ptEle = TrackPoint.plausibleElevation(value.toDoubleOrNull())
                "name" -> when (parent) {
                    "trk", "rte" -> trackName = value.ifEmpty { null }
                    "wpt" -> ptName = value.ifEmpty { null }
                    "metadata" -> fileName = value.ifEmpty { null }
                    "gpx" -> if (fileName == null) fileName = value.ifEmpty { null } // GPX 1.0
                }
                "desc", "cmt" -> when (parent) {
                    "wpt" -> if (ptDesc == null) ptDesc = value.ifEmpty { null }
                    // <desc> wins over <cmt>
                    "trk", "rte" -> if (name == "desc" || trackDesc == null) value.ifEmpty { null }?.let { trackDesc = it }
                    "metadata", "gpx" -> if (name == "desc") fileDesc = fileDesc ?: value.ifEmpty { null }
                }
                // Exactly 0/0 is the "null island" of GPS glitches and broken exports, not a place on a ride
                "trkpt", "rtept" -> if (!nullIsland()) trackPoints?.add(TrackPoint(ptLat, ptLon, ptEle))
                "wpt" -> if (parent == "gpx" && !nullIsland()) waypoints += Waypoint(ptLat, ptLon, ptName, ptDesc)
                "trk", "rte" -> if (parent == "gpx") {
                    val name = trackName ?: "$fallbackName ${tracks.size + 1}"
                    val parts = joinSegments(segments).filter { it.size >= 2 }
                    parts.forEachIndexed { i, pts ->
                        tracks += Track(if (parts.size == 1 || i == 0) name else "$name (${i + 1})", pts, hasOwnName = trackName != null, description = trackDesc)
                    }
                    trackPoints = null; segments = mutableListOf()
                }
            }
        }

        private fun parent(): String? = path.lastOrNull()

        private fun nullIsland() = ptLat == 0.0 && ptLon == 0.0

        /** Joins consecutive segments of a track; a gap larger than [MAX_JOIN_GAP_M] starts a new track. */
        private fun joinSegments(segs: List<List<TrackPoint>>): List<List<TrackPoint>> {
            val out = mutableListOf<MutableList<TrackPoint>>()
            for (seg in segs.filter { it.isNotEmpty() }) {
                val last = out.lastOrNull()?.lastOrNull()
                if (last != null && distanceMeters(last.toGeoPoint(), seg.first().toGeoPoint()) <= MAX_JOIN_GAP_M) out.last() += seg
                else out += seg.toMutableList()
            }
            return out
        }

        private fun coord(attrs: Attributes, key: String, range: ClosedFloatingPointRange<Double>): Double {
            val v = attrs.getValue(key)?.toDoubleOrNull() ?: throw GpxParseException("point without valid $key attribute")
            if (v !in range) throw GpxParseException("$key out of range: $v")
            return v
        }

        companion object {
            val TEXT_ELEMENTS = setOf("name", "desc", "cmt", "ele")
            val POINT_ELEMENTS = setOf("trkpt", "rtept", "wpt")
            const val MAX_JOIN_GAP_M = 200.0
        }
    }
}
