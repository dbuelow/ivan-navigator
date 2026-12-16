package app.ivan.screen

import app.ivan.core.download.CatalogMap
import app.ivan.download.DownloadJob
import app.ivan.download.DownloadRequest
import app.ivan.download.Phase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WelcomeScreenTest {
    @Test
    fun `two columns on the X72 in landscape and on tablets`() {
        assertTrue(welcomeIsWide(960f, 540f)) // X72
        assertTrue(welcomeIsWide(1280f, 800f)) // 10" tablet landscape
    }

    @Test
    fun `one column in portrait and on phones in landscape`() {
        assertFalse(welcomeIsWide(540f, 960f)) // X72 portrait
        assertFalse(welcomeIsWide(800f, 1280f)) // tablet portrait
        assertFalse(welcomeIsWide(360f, 800f)) // phone
        assertFalse(welcomeIsWide(740f, 360f)) // phone landscape: too narrow for both columns
    }

    private fun map(name: String, phase: Phase, done: Long = 0, total: Long = 0) =
        DownloadJob(DownloadRequest.OamMap(CatalogMap("europe", name, "https://example.org/$name.zip", total, 0)), phase, done, total)

    @Test
    fun `no download, nothing shown`() {
        assertNull(welcomeDownload(emptyList()))
        assertNull(welcomeDownload(listOf(map("Slovenia", Phase.DONE))))
        // Elevation data is no map: not on the welcome screen
        assertNull(welcomeDownload(listOf(DownloadJob(DownloadRequest.Terrain("Slovenia", listOf("N46E014")), Phase.DOWNLOADING, 1, 4))))
    }

    @Test
    fun `a running download with its share, waiting ones counted`() {
        assertEquals(WelcomeDownload("Downloading Slovenia · 45 %", 0.45f), welcomeDownload(listOf(map("Slovenia", Phase.DOWNLOADING, 450, 1000))))
        assertEquals(
            WelcomeDownload("Downloading Croatia · 10 % · 1 more", 0.1f),
            welcomeDownload(listOf(map("Slovenia", Phase.QUEUED), map("Croatia", Phase.DOWNLOADING, 100, 1000))),
        )
        // Size not known yet, waiting, unpacking: no figure
        assertEquals(WelcomeDownload("Downloading Slovenia", null), welcomeDownload(listOf(map("Slovenia", Phase.DOWNLOADING, 5, 0))))
        assertEquals(WelcomeDownload("Waiting: Slovenia", null), welcomeDownload(listOf(map("Slovenia", Phase.QUEUED))))
        assertEquals(WelcomeDownload("Unpacking Slovenia", null), welcomeDownload(listOf(map("Slovenia", Phase.UNPACKING, 1000, 1000))))
        assertTrue(welcomeDownload(listOf(map("Slovenia", Phase.QUEUED)))!!.running)
    }

    @Test
    fun `a failed download is shown until a new one runs`() {
        val failed = welcomeDownload(listOf(map("Slovenia", Phase.FAILED)))!!
        assertEquals("Download failed: Slovenia", failed.text)
        assertTrue(failed.failed); assertFalse(failed.running)
        assertEquals("Downloading Croatia", welcomeDownload(listOf(map("Slovenia", Phase.FAILED), map("Croatia", Phase.DOWNLOADING)))!!.text)
    }
}
