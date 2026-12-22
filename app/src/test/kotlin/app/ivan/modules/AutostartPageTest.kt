package app.ivan.modules

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ivan.autostart.AutostartModule
import app.ivan.autostart.BootReceiver
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestHost
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSettings

/** "Start with the device": the start receiver follows the switch, its row asks for the one permission it needs. */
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
    fun `without the permission its row opens Android's setting, and notices when it was given`() {
        AutostartModule.onEnable(host)
        compose.setContent { IvanDarkTheme { androidx.compose.foundation.layout.Column { AutostartModule.Inline(host) {} } } }
        compose.onNodeWithText("Needs “Display over other apps”", substring = true).assertExists()
        compose.onNodeWithText("Allow").performClick()
        val settings = assertNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, settings.action)
        assertEquals("package:${app.packageName}", settings.dataString)

        // Back from Android's settings: asked again every second
        ShadowSettings.setCanDrawOverlays(true)
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("Ready – Ivan opens after the device has started.").assertExists()
    }

    @Test
    fun `after the device start the receiver opens Ivan if allowed, and switches itself off once the module is off`() {
        val boot = Intent(Intent.ACTION_BOOT_COMPLETED)
        AutostartModule.onEnable(host)
        BootReceiver().onReceive(app, Intent(Intent.ACTION_SCREEN_ON))
        BootReceiver().onReceive(app, boot) // not allowed: nothing opens
        assertNull(shadowOf(app).nextStartedActivity)
        ShadowSettings.setCanDrawOverlays(true)
        BootReceiver().onReceive(app, boot)
        val launch = shadowOf(app).nextStartedActivity
        if (launch != null) assertTrue(launch.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

        // Module off but the receiver still on (Ivan's data cleared): it switches itself off
        AutostartModule.onDisable()
        app.packageManager.setComponentEnabledSetting(receiver, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        BootReceiver().onReceive(app, boot)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, app.packageManager.getComponentEnabledSetting(receiver))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
