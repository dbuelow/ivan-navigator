package app.ivan.modules

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import app.ivan.module.launchPicker
import app.ivan.testing.ScreenTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import kotlin.test.assertEquals

/** Review 23, B3: a device without Android's file picker. */
class ModuleFilesTest : ScreenTest() {
    private fun open(): Boolean {
        var opened = false
        var launch: () -> Unit = {}
        compose.setContent {
            val context = LocalContext.current
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {}
            launch = { opened = pick.launchPicker(context, arrayOf("*/*")) }
        }
        compose.runOnIdle { launch() }
        return opened
    }

    @Test
    fun `without a file picker a message says so`() {
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
        assertEquals(false, open())
        assertEquals("No file picker on this device – Android's app “Files” is missing or disabled", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `with a file picker it opens`() {
        assertEquals(true, open())
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.action)
    }
}
