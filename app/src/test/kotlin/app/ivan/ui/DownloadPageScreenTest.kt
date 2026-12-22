package app.ivan.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.ivan.core.download.CatalogMap
import app.ivan.core.download.OamCatalog
import app.ivan.download.CatalogState
import app.ivan.download.DownloadJob
import app.ivan.download.DownloadRequest
import app.ivan.download.Phase
import app.ivan.map.MapStorage
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.testing.ScreenTest
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** "Download maps": the catalog by region, the state of each map and the running downloads. */
class DownloadPageScreenTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val day = 86_400_000L
    private val may = LocalDate.of(2026, 5, 1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun map(name: String, modified: Long = may, mb: Long = 300) = CatalogMap("europe", name, "https://example.org/europe/$name.zip", mb * 1_000_000, modified)

    private val requested = mutableListOf<String>()
    private val events = mutableListOf<String>()
    private var catalogCalls = 0

    private fun ui(
        jobs: List<DownloadJob> = emptyList(), installed: Map<String, Long> = emptyMap(), partials: Map<String, Long> = emptyMap(),
        fetch: (String) -> List<CatalogMap> = { f -> catalogCalls++; if (f == "europe") listOf(map("Slovenia"), map("Croatia", may + 10 * day), map("Austria"), map("Italy")) else emptyList() },
    ) = DownloadUi(
        jobs, CatalogState(CoroutineScope(Dispatchers.Main), fetch, Dispatchers.Main), installed, emptyMap(), partials,
        onDeletePartial = { events += "deletePartial $it" }, onDownload = { requested += it.title }, onCancel = { events += "cancel $it" },
        onClearFinished = { events += "clear" }, onDeleteTerrain = {}, onDeleteTerrainTiles = {},
    )

    private fun show(d: DownloadUi) = compose.setContent { IvanDarkTheme { androidx.compose.foundation.layout.Column { DownloadPage(d) { events += "back" } } } }

    @Test
    fun `regions load when opened, each map shows what can be done with it`() {
        show(ui(
            installed = mapOf("Croatia" to may, "Austria" to may),
            partials = mapOf("Italy" to 120_000_000),
            jobs = listOf(DownloadJob(DownloadRequest.OamMap(map("Slovenia")), Phase.DOWNLOADING, 150_000_000, 300_000_000)),
        ))
        assertEquals(0, catalogCalls, "nothing loaded before a region is opened")
        compose.onNodeWithText("Europe").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("4").assertExists() // maps in the region
        compose.onNodeWithText("50 %").assertExists() // Slovenia downloading
        compose.onNodeWithText("150 MB of 300 MB").assertExists() // in the jobs card
        compose.onNodeWithText("Update").performScrollTo().performClick() // Croatia: newer on the server
        compose.onNodeWithText("Installed").assertExists() // Austria: up to date
        compose.onNodeWithText("Resume (120 MB)").performScrollTo().performClick() // Italy: stopped halfway
        assertEquals(listOf("Croatia", "Italy"), requested)
        compose.onNodeWithContentDescription("Cancel download").performClick()
        assertEquals(listOf("cancel map:https://example.org/europe/Slovenia.zip"), events)
    }

    @Test
    fun `the world overview comes first, with what it is and the recommended file`() {
        val world = OamCatalog.WORLD_FILES.map { (file, label) ->
            CatalogMap("world", label, OamCatalog.WORLD_URL + file, 300_000_000, may)
        }
        show(ui(fetch = { f -> if (f == "world") world else emptyList() }, installed = mapOf("OAM-World-1-9-J80" to may)))
        val top = compose.onNodeWithText("World overview").fetchSemanticsNode().boundsInRoot
        assertEquals(true, top.bottom < compose.onNodeWithText("Europe").fetchSemanticsNode().boundsInRoot.top, "above the regions")
        compose.onNodeWithText("World overview").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(OVERVIEW_ABOUT).assertExists()
        compose.onNodeWithText("RECOMMENDED").assertExists()
        compose.onNodeWithText("Installed").assertExists() // zoom 1–9
        compose.onAllNodesWithText("Download")[0].performClick()
        assertEquals(listOf("World overview · zoom 1–8"), requested)
    }

    @Test
    fun `searching looks through all regions`() {
        show(ui())
        compose.onNodeWithText("Search region").performTextInput("slo")
        compose.waitForIdle()
        compose.onNodeWithText("Slovenia").assertExists()
        compose.onNodeWithText("Download").performScrollTo().performClick()
        assertEquals(listOf("Slovenia"), requested)
        compose.onNodeWithText("Austria").assertDoesNotExist()
        compose.onNodeWithText("Germany (federal states)").assertDoesNotExist() // no match there: left out
    }

    @Test
    fun `without internet the region says so and offers retry and the app settings`() {
        var fail = true
        show(ui(fetch = { if (fail) throw IOException("no route") else listOf(map("Slovenia")) }))
        compose.onNodeWithText("Europe").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("App settings").performClick()
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(app).nextStartedActivity?.action)
        fail = false
        compose.onNodeWithText("Retry").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Slovenia").assertExists()
    }

    @Test
    fun `finished downloads are listed until cleared, a stray partial download can be deleted`() {
        show(ui(
            jobs = listOf(
                DownloadJob(DownloadRequest.OamMap(map("Slovenia")), Phase.DONE),
                DownloadJob(DownloadRequest.OamMap(map("Croatia")), Phase.FAILED, error = "HTTP 503"),
                DownloadJob(DownloadRequest.OamMap(map("Austria")), Phase.FAILED, error = "cancelled"),
            ),
            partials = mapOf("Bosnia-Herzegovina" to 50_000_000),
            installed = mapOf("Slovenia" to may),
        ))
        compose.onNodeWithText("installed").assertExists()
        compose.onNodeWithText("failed: HTTP 503").assertExists()
        compose.onNodeWithText("cancelled").assertExists()
        compose.onNodeWithText("Bosnia-Herzegovina · 50 MB").assertExists()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Clear list").performClick()
        compose.onNodeWithText("Download maps").assertExists()
        assertEquals(listOf("deletePartial Bosnia-Herzegovina", "clear"), events)
    }

    @Test
    fun `updates are checked only when something is installed`() {
        var d by androidx.compose.runtime.mutableStateOf(ui())
        compose.setContent { IvanDarkTheme { androidx.compose.foundation.layout.Column { DownloadPage(d) {} } } }
        compose.onNodeWithText("Check for updates").assertDoesNotExist()
        d = ui(installed = mapOf("Croatia" to may))
        compose.onNodeWithText("Check for updates").performClick()
        compose.waitUntil(3000) { compose.onAllNodes(androidx.compose.ui.test.hasText("update", substring = true)).fetchSemanticsNodes().size > 1 }
        compose.onNodeWithText("1 update available").assertExists()
    }
}
