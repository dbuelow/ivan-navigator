package app.ivan.ui

import app.ivan.core.nav.ObstacleKind
import app.ivan.module.ui.km
import app.ivan.settings.NightMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MenuTextTest {

    @Test
    fun `back goes up one page - download to maps, module to modules, all others to the start page`() {
        assertEquals(MenuPage.MAPS, menuParent(MenuPage.DOWNLOAD))
        assertEquals(MenuPage.MODULES, menuParent(MenuPage.MODULE))
        for (p in listOf(MenuPage.TRACKS, MenuPage.MAPS, MenuPage.DISPLAY, MenuPage.MODULES, MenuPage.ABOUT, MenuPage.ROOT)) {
            assertEquals(MenuPage.ROOT, menuParent(p), "$p")
        }
    }

    @Test
    fun `a swipe goes to the page beside, from a sub-page only back`() {
        val order = listOf(MenuPage.ROOT, MenuPage.TRACKS, MenuPage.MAPS, MenuPage.DISPLAY, MenuPage.MODULES)
        order.zipWithNext { a, b ->
            assertEquals(b, swipeTarget(a, forward = true)); assertEquals(a, swipeTarget(b, forward = false))
        }
        assertNull(swipeTarget(MenuPage.ROOT, forward = false)); assertNull(swipeTarget(MenuPage.MODULES, forward = true))
        for ((sub, parent) in listOf(MenuPage.DOWNLOAD to MenuPage.MAPS, MenuPage.MODULE to MenuPage.MODULES, MenuPage.ABOUT to MenuPage.ROOT)) {
            assertEquals(parent, swipeTarget(sub, forward = false)); assertNull(swipeTarget(sub, forward = true))
        }
    }

    @Test
    fun `a swipe turns the page when long enough, or short and fast, not when flung back`() {
        fun turns(dx: Float, v: Float) = swipeTurns(dx, v, distance = 72f, flingDistance = 24f, flingSpeed = 500f)
        assertTrue(turns(72f, 0f)); assertTrue(turns(-72f, 0f)); assertFalse(turns(71f, 499f))
        assertTrue(turns(24f, 500f)); assertTrue(turns(-24f, -500f)); assertFalse(turns(23f, 5000f))
        assertFalse(turns(200f, -500f)); assertTrue(turns(200f, -499f))
    }

    @Test
    fun `info figures read right`() {
        val climb = app.ivan.core.nav.TrackStats(91_000.0, 1438, 1906.6, 1815.6, 791.2, 51_000.0)
        assertEquals("↑ 1907 m  ↓ 1816 m · top 791 m", climbText(climb))
        assertEquals("640 kB", sizeText(640_000)); assertEquals("1 kB", sizeText(10)); assertEquals("2.4 MB", sizeText(2_412_000))
        assertEquals(androidx.compose.ui.state.ToggleableState.Indeterminate, mapState(2, 3))
        val facts = trackFacts(climb, shown = true, continuing = listOf("D3.2 Hard", "D3.2")).associate { it.label to it.value }
        assertEquals("A → B · 51 km", facts["Start → end"])
        assertEquals("D3.2 Hard, D3.2", facts["At the end continues on"])
        val loop = app.ivan.core.nav.TrackStats(5_000.0, 50, null, null, null, 120.0)
        assertEquals("Loop", trackFacts(loop, shown = false, continuing = null).associate { it.label to it.value }["Start → end"])
    }

    @Test
    fun `show buttons, what continues at the end and the way back read right`() {
        assertEquals("On map", mapLabel(shown = 1, total = 1))
        assertEquals("On map", mapLabel(shown = 3, total = 3))
        assertEquals("Off map", mapLabel(shown = 0, total = 3))
        assertEquals("On map 2/3", mapLabel(shown = 2, total = 3))
        assertEquals("At the end, continues on D3.2 Hard, D3.2", continuingText(listOf("D3.2 Hard", "D3.2")))
        assertEquals("No shown track continues at its end", continuingText(emptyList()))
        assertEquals("85 m", distanceText(87.0))
        assertEquals("995 m", distanceText(996.0))
        assertEquals("1.2 km", distanceText(1_240.0))
    }

    @Test
    fun `the day-night switch cycles day, night, auto`() {
        assertEquals(NightMode.ON, nextNightMode(NightMode.OFF))
        assertEquals(NightMode.AUTO, nextNightMode(NightMode.ON))
        assertEquals(NightMode.OFF, nextNightMode(NightMode.AUTO))
    }

    @Test
    fun `tile subtitles`() {
        assertEquals("Import GPX or ZIP", tracksSubtitle(0, 0))
        assertEquals("1 file · 1 track", tracksSubtitle(1, 1))
        assertEquals("2 files · 11 tracks", tracksSubtitle(2, 11))
        assertEquals("1 map", mapsSubtitle(1, ownTerrain = false))
        assertEquals("2 maps · terrain", mapsSubtitle(2, ownTerrain = true))
        assertEquals("100 % · day", displaySubtitle(1.0f, NightMode.OFF, split = false))
        assertEquals("100 % · night", displaySubtitle(1.0f, NightMode.ON, split = false))
        assertEquals("125 % · day/night auto · split view", displaySubtitle(1.25f, NightMode.AUTO, split = true))
        assertEquals("Extra features – all off", modulesSubtitle(0, 3))
        assertEquals("2 of 3 on", modulesSubtitle(2, 3))
        assertEquals("For field tests – not needed for riding", developerSubtitle(0))
        assertEquals("For field tests – not needed for riding · 1 on", developerSubtitle(1))
    }

    @Test
    fun `ride section says where one is on the track`() {
        assertEquals("Not on a track", rideSubtitle(onTrack = false, TrackProgress(1.0, 1.0)))
        assertEquals("Waiting for GPS", rideSubtitle(onTrack = true, null))
        assertEquals("On track · 42 %", rideSubtitle(onTrack = true, TrackProgress(4200.0, 5800.0)))
        assertEquals("On track · 0 %", rideSubtitle(onTrack = true, TrackProgress(0.0, 0.0)))
        assertEquals("Off track · 85 m back", rideSubtitle(onTrack = true, TrackProgress(1000.0, 9000.0, offTrackM = 87.0)))
    }

    @Test
    fun `the section list highlights the section a page belongs to, none for About`() {
        assertEquals(MenuPage.MAPS, menuSection(MenuPage.DOWNLOAD))
        assertEquals(MenuPage.MODULES, menuSection(MenuPage.MODULE))
        assertNull(menuSection(MenuPage.ABOUT))
        for (p in listOf(MenuPage.ROOT, MenuPage.TRACKS, MenuPage.MAPS, MenuPage.DISPLAY, MenuPage.MODULES)) assertEquals(p, menuSection(p))
    }

    @Test
    fun `obstacles - the first kind found is the big number, the others the note`() {
        assertNull(obstacleFigures(emptyMap()))
        assertNull(obstacleFigures(mapOf(ObstacleKind.GATE to 0)))
        assertEquals(Triple(13, "gates", "3 barriers · 0 fords"), obstacleFigures(mapOf(ObstacleKind.GATE to 13, ObstacleKind.BARRIER to 3)))
        assertEquals(Triple(1, "barrier", "0 gates · 1 ford"), obstacleFigures(mapOf(ObstacleKind.BARRIER to 1, ObstacleKind.FORD to 1)))
    }

    @Test
    fun `track list search matches file title or track names, the filter by visibility`() {
        val keys = listOf("f#0", "f#1")
        fun m(q: String, f: TrackFilter = TrackFilter.ALL, hidden: Set<String> = emptySet()) =
            fileMatches("TET Slovenia", listOf("Section 1", "Section 2 Soča"), keys, hidden, q, f)
        assertTrue(m("")); assertTrue(m("  ")); assertTrue(m("slovenia")); assertTrue(m("SOČA")); assertTrue(m(" section 2 "))
        assertFalse(m("Croatia"))
        assertTrue(m("", TrackFilter.SHOWN)); assertFalse(m("", TrackFilter.HIDDEN))
        assertTrue(m("", TrackFilter.HIDDEN, setOf("f#1"))); assertTrue(m("", TrackFilter.SHOWN, setOf("f#1")))
        assertFalse(m("", TrackFilter.SHOWN, keys.toSet()))
        assertFalse(m("Croatia", TrackFilter.HIDDEN, keys.toSet()))
    }

    @Test
    fun `small number formats`() {
        assertEquals("1 tile", plural(1, "tile")); assertEquals("0 tiles", plural(0, "tile"))
        assertEquals("175 %", percent(1.75f))
        assertEquals(listOf("Day", "Night", "Auto"), NightMode.entries.map(::nightLabel))
    }
}

class MapCoverageHintTest {
    @Test
    fun `covered tracks need no hint, a border track neither, the rest says how much`() {
        kotlin.test.assertNull(mapCoverageHint(1.0))
        kotlin.test.assertNull(mapCoverageHint(0.985))
        kotlin.test.assertEquals("No map for this track", mapCoverageHint(0.0)?.first)
        kotlin.test.assertEquals("The maps cover 40 % of the track", mapCoverageHint(0.405)?.first)
        kotlin.test.assertEquals("The maps cover 1 % of the track", mapCoverageHint(0.001)?.first, "some map: never 0 %")
        kotlin.test.assertEquals("The maps cover 97 % of the track", mapCoverageHint(0.979)?.first)
    }
}
