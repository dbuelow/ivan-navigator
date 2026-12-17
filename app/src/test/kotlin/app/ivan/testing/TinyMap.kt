package app.ivan.testing

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Writes the smallest valid Mapsforge map file (format version 3): a header with the bounding box and one zoom
 * interval whose tiles are all empty – enough for the map reader to open it and report its bounds.
 */
fun writeTinyMap(file: File, minLat: Double, minLon: Double, maxLat: Double, maxLon: Double): File {
    val baseZoom = 10
    fun tileX(lon: Double) = ((lon + 180) / 360 * (1 shl baseZoom)).toInt()
    fun tileY(lat: Double): Int {
        val r = Math.toRadians(lat)
        return ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 shl baseZoom)).toInt()
    }
    val tiles = (tileX(maxLon) - tileX(minLon) + 1) * (tileY(minLat) - tileY(maxLat) + 1)

    fun header(fileSize: Long, subfileStart: Long, subfileSize: Long): ByteArray {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).run {
            writeInt(3)                                   // file version
            writeLong(fileSize)
            writeLong(1_700_000_000_000L)                 // date of creation
            for (v in listOf(minLat, minLon, maxLat, maxLon)) writeInt((v * 1_000_000).toInt())
            writeShort(256)                               // tile size
            writeByte(8); writeBytes("Mercator")          // projection (VBE-U length + bytes)
            writeByte(0)                                  // flags: no optional fields
            writeShort(0); writeShort(0)                  // POI tags, way tags
            writeByte(1)                                  // zoom intervals
            writeByte(baseZoom); writeByte(0); writeByte(21)
            writeLong(subfileStart); writeLong(subfileSize)
        }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).run { writeBytes("mapsforge binary OSM"); writeInt(body.size()); write(body.toByteArray()) }
        return out.toByteArray()
    }

    // Tile index: 5 bytes per tile, all pointing at the end of the index (empty tiles); top bit = "only water"
    val indexSize = tiles * 5L
    val headerSize = header(0, 0, 0).size.toLong()
    val fileSize = headerSize + indexSize
    val bytes = ByteArrayOutputStream().apply {
        write(header(fileSize, headerSize, indexSize))
        repeat(tiles) { val v = indexSize; for (s in 32 downTo 0 step 8) write((v shr s).toInt() and 0xff) }
    }.toByteArray()
    file.parentFile?.mkdirs()
    file.writeBytes(bytes)
    return file
}

/** An SRTM tile (3 arc seconds, 1201 × 1201 big-endian shorts) named after its south-west corner, all at [metres]. */
fun writeHgt(dir: File, lat: Int, lon: Int, metres: (row: Int, col: Int) -> Int): File {
    val n = 1201
    val bytes = ByteArray(n * n * 2)
    for (r in 0 until n) for (c in 0 until n) {
        val v = metres(r, c); val i = (r * n + c) * 2
        bytes[i] = (v shr 8).toByte(); bytes[i + 1] = v.toByte()
    }
    val name = "%s%02d%s%03d.hgt".format(if (lat >= 0) "N" else "S", kotlin.math.abs(lat), if (lon >= 0) "E" else "W", kotlin.math.abs(lon))
    return File(dir, name).apply { parentFile?.mkdirs(); writeBytes(bytes) }
}
