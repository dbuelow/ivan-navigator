package app.ivan.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GeoPointTest {
    @Test
    fun `distance Berlin to Munich is about 504 km`() {
        val berlin = GeoPoint(52.5200, 13.4050)
        val munich = GeoPoint(48.1351, 11.5820)
        assertEquals(504_000.0, distanceMeters(berlin, munich), 2_000.0)
    }

    @Test
    fun `distance to itself is zero`() {
        val p = GeoPoint(47.0, 11.0)
        assertEquals(0.0, distanceMeters(p, p), 1e-9)
    }

    @Test
    fun `invalid latitude is rejected`() {
        assertFailsWith<IllegalArgumentException> { GeoPoint(91.0, 0.0) }
    }
}
