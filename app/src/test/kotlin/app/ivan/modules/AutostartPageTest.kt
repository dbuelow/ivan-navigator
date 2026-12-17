package app.ivan.modules

import android.content.ComponentName
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ivan.autostart.AutostartModule
import app.ivan.autostart.BootReceiver
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestHost
import app.ivan.ui.IvanDarkTheme
import org.junit.After
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSettings
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** "Start with the device": the start receiver follows the switch, the page asks for the one permission it needs. */
class AutostartPageTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val host = TestHost(app)
    private val receiver = ComponentName(app, BootReceiver::class.java)

    @After fun off() { AutostartModule.onDisable(); ShadowSettings.setCanDrawOverlays(false) }

    @Test
    fun `the start receiver is switched on and off with the module`() {
        AutostartModule.onEnable(host)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, app.packageManager.getComponentEnabledSetting(receiver))
        AutostartModule.onDisable()
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, app.packageManager.getComponentEnabledSetting(receiver))
    }

    @Test
    fun `without the permission the page opens Android's setting, and notices when it was given`() {
        AutostartModule.onEnable(host)
        compose.setContent { IvanDarkTheme { AutostartModule.Page(host) } }
        compose.onNodeWithText("Not allowed yet", substring = true).assertExists()
        compose.onNodeWithText("Allow").performClick()
        val settings = assertNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, settings.action)
        assertEquals("package:${app.packageName}", settings.dataString)

        // Back from Android's settings: asked again every second
        ShadowSettings.setCanDrawOverlays(true)
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("Allowed – Ivan opens after the start.").assertExists()
    }
}
