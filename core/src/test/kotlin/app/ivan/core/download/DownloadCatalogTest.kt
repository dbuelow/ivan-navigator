package app.ivan.core.download

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class DownloadCatalogTest {

    @Test
    fun `parses the OAM directory listing`() {
        val html = """
            <tr><td><a href="../">Parent Directory</a></td></tr>
            <a href="Andorra.zip">Andorra.zip</a>                                        04-Nov-2026 11:21             9318261
            <a href="Slovenia.zip">Slovenia.zip</a>                                       04-Nov-2026 14:04           516542629
            <a href="readme.txt">readme.txt</a>                                         01-Jan-2026 10:00                1234
            <a href="Alps-East.zip">Alps-East.zip</a>                                      02-Nov-2026 09:15          3912345678
        """.trimIndent()
        val maps = OamCatalog.parseListing(html, "europe")
        assertEquals(listOf("Andorra", "Slovenia", "Alps-East"), maps.map { it.name })
        val s = maps[1]
        assertEquals(516_542_629L, s.sizeBytes)
        assertEquals(OamCatalog.BASE_URL + "europe/Slovenia.zip", s.url)
        assertEquals(Instant.parse("2026-11-04T14:04:00Z").toEpochMilli(), s.modifiedMs)
        assertEquals(3_912_345_678L, maps[2].sizeBytes) // > 2 GB
    }

    @Test
    fun `an entry with an impossible size is skipped, not the whole listing`() {
        val html = """
            <a href="Andorra.zip">Andorra.zip</a>        04-Nov-2026 13:58          5300000
            <a href="Broken.zip">Broken.zip</a>          04-Nov-2026 13:58          99999999999999999999
        """.trimIndent()
        assertEquals(listOf("Andorra"), OamCatalog.parseListing(html, "europe").map { it.name })
    }

    @Test
    fun `parses the real europe listing`() {
        val html = javaClass.getResource("/oam-europe.html")!!.readText()
        val maps = OamCatalog.parseListing(html, "europe")
        assertEquals(63, maps.size)
        assertEquals(516_542_629L, maps.first { it.name == "Slovenia" }.sizeBytes)
    }

    @Test
    fun `elevation tile names use ASCII digits whatever the device language`() {
        val old = java.util.Locale.getDefault()
        try {
            for (tag in listOf("ar-EG", "fa", "mr", "bn", "ne")) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag))
                assertEquals("N46E013", DemTiles.nameFor(46.3055, 13.4171), tag)
                assertEquals("${DemTiles.BASE_URL}N46/N46E013.hgt.gz", DemTiles.url(DemTiles.tilesFor(46.1, 13.1, 46.2, 13.2).single()), tag)
            }
        } finally {
            java.util.Locale.setDefault(old)
        }
    }

    @Test
    fun `elevation tile names and coverage`() {
        assertEquals("N46E013", DemTiles.nameFor(46.3055, 13.4171))
        assertEquals("S34W071", DemTiles.nameFor(-33.45, -70.66))
        assertEquals("N00W001", DemTiles.nameFor(0.5, -0.5))
        // Slovenia map box 44.52..47.31 × 13.04..17.01 → 4 × 5 tiles
        val t = DemTiles.tilesFor(44.52, 13.04, 47.31, 17.01)
        assertEquals(20, t.size)
        assertEquals("N44E013", t.first()); assertEquals("N47E017", t.last())
        assertEquals(DemTiles.BASE_URL + "N46/N46E013.hgt.gz", DemTiles.url("N46E013"))
        assertEquals(0, DemTiles.tilesFor(70.0, 10.0, 72.0, 12.0).size) // beyond SRTM
    }
}
