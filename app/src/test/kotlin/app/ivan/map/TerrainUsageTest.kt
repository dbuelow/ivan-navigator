package app.ivan.map

import kotlin.test.Test
import kotlin.test.assertEquals

class TerrainUsageTest {
    private val tiles = mapOf("N46E013" to 10L, "N46E014" to 20L, "N51E007" to 5L, "N45E013" to 7L)

    @Test
    fun `tiles are counted per map, a border tile for both, the rest is unused`() {
        val u = TerrainUsage(
            listOf(
                "Slovenia" to listOf("N45E013", "N46E013", "N46E014", "N46E015"),
                "Italy north" to listOf("N46E013", "N46E012"),
                "Nowhere" to emptyList(),
            ),
            tiles,
        )
        assertEquals(listOf("Slovenia", "Italy north"), u.perMap.map { it.name }, "maps without an area are left out")
        val slo = u.perMap[0]
        assertEquals(3, slo.have); assertEquals(4, slo.needed); assertEquals(37L, slo.bytes)
        val ita = u.perMap[1]
        assertEquals(1, ita.have); assertEquals(2, ita.needed); assertEquals(10L, ita.bytes)
        assertEquals(mapOf("N51E007" to 5L), u.unused)
    }

    @Test
    fun `without maps every tile is unused`() {
        val u = TerrainUsage(emptyList(), tiles)
        assertEquals(tiles, u.unused)
        assertEquals(emptyList(), u.perMap)
    }
}
