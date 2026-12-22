package app.ivan.module

import app.ivan.core.Mercator
import app.ivan.module.ui.km
import kotlin.test.Test
import kotlin.test.assertEquals

class MapFrameTest {
    @Test
    fun `mercator coordinates and screen pixels`() {
        assertEquals(0.5, Mercator.x(0.0)); assertEquals(0.5, Mercator.y(0.0), 1e-12)
        assertEquals(0.0, Mercator.x(-180.0)); assertEquals(0.0, Mercator.y(90.0), 1e-3)
    }

    @Test
    fun `visible area and pixels`() {
        val f = MapFrame(java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(org.mapsforge.core.graphics.GraphicFactory::class.java)) { _, _, _ -> null } as org.mapsforge.core.graphics.GraphicFactory, 2f)
        f.set(zoom = 10, worldSize = 1000.0, originX = 400.0, originY = 300.0, width = 100f, height = 50f)
        assertEquals(10f, f.x(0.41)); assertEquals(0f, f.y(0.3))
        assertEquals(0.39, f.minX(10f), 1e-12); assertEquals(0.51, f.maxX(10f), 1e-12)
        assertEquals(0.29, f.minY(10f), 1e-12); assertEquals(0.36, f.maxY(10f), 1e-12)
    }

    @Test
    fun `km texts`() {
        assertEquals("0.5 km", km(500.0)); assertEquals("9.9 km", km(9_940.0)); assertEquals("12 km", km(12_400.0))
    }
}
