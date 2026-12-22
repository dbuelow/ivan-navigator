package app.ivan.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeoHelpersTest {
    @Test
    fun `the fast distance agrees with the great circle for near points`() {
        for (lat in listOf(0.0, 46.0, 65.0)) for ((dLat, dLon) in listOf(0.01 to 0.0, 0.0 to 0.01, -0.01 to 0.01)) {
            val exact = distanceMeters(GeoPoint(lat, 14.0), GeoPoint(lat + dLat, 14.0 + dLon))
            assertEquals(exact, approxMeters(lat, 14.0, lat + dLat, 14.0 + dLon), exact * 0.003)
        }
    }

    @Test
    fun `mercator goes from the north-west corner to the south-east and back`() {
        assertEquals(0.0, Mercator.x(-180.0)); assertEquals(1.0, Mercator.x(180.0))
        assertEquals(0.5, Mercator.y(0.0), 1e-12)
        assertTrue(Mercator.y(46.0) < 0.5)
        assertEquals(Mercator.y(90.0), Mercator.y(86.0), "the square map ends at 85°")
        assertEquals(0.0, Mercator.y(85.0511), 1e-6)
        assertEquals(46.123, Mercator.lat(Mercator.y(46.123)), 1e-9)
        assertEquals(14.123, Mercator.lon(Mercator.x(14.123)), 1e-9)
    }

    @Test
    fun `a free file name is counted up`() {
        val dir = kotlin.io.path.createTempDirectory("free").toFile()
        try {
            repeat(3) { freeFile(dir, "Ride", "gpx").writeText("") }
            assertEquals(setOf("Ride.gpx", "Ride (2).gpx", "Ride (3).gpx"), dir.list()!!.toSet())
            assertEquals(File(dir, "Other.gpx"), freeFile(dir, "Other", "gpx"))
        } finally { dir.deleteRecursively() }
    }
}
