package app.ivan.modules

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ivan.engine.EngineModule
import app.ivan.engine.EngineState
import app.ivan.engine.EngineValue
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

/** "Engine data": from the permission to a chosen adapter, its page and its switches. */
class EnginePageTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val host = TestHost(app)
    private val bluetooth: BluetoothAdapter = app.getSystemService(BluetoothManager::class.java).adapter

    @After fun off() { EngineModule.onVisible(false); EngineModule.onDisable(); app.getSharedPreferences("engine", Context.MODE_PRIVATE).edit().clear().commit() }

    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun pair(vararg names: String) {
        shadowOf(bluetooth).setBondedDevices(names.mapIndexed { i, n ->
            bluetooth.getRemoteDevice("00:11:22:33:44:0$i").also { shadowOf(it).setName(n) }
        }.toSet())
    }

    @Test
    fun `asks for the permission, Bluetooth and the adapter one after the other`() {
        shadowOf(bluetooth).setState(BluetoothAdapter.STATE_OFF)
        EngineModule.onEnable(host)
        compose.setContent { IvanDarkTheme { Column { EngineModule.Inline(host) {} } } }
        compose.onNodeWithText("Needs the permission “Nearby devices”", substring = true).assertExists()
        compose.onNodeWithText("Allow").assertExists()

        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("Bluetooth is off.").assertExists()
        compose.onNodeWithText("Settings").performClick()
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, assertNotNull(shadowOf(app).nextStartedActivity).action)

        shadowOf(bluetooth).setState(BluetoothAdapter.STATE_ON)
        pair("Helmet", "vLinker MC-Android")
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("Looks like an OBD adapter").assertExists()
        compose.onNodeWithText("Helmet").assertExists()
        compose.onNodeWithText("Pair").performClick()
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, assertNotNull(shadowOf(app).nextStartedActivity).action)
        compose.onNodeWithText("vLinker MC-Android").performClick()
        assertEquals("vLinker MC-Android", EngineModule.adapter.value?.name)
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("All values").assertExists()
        // Kept across app starts
        EngineModule.onDisable(); EngineModule.onEnable(host)
        assertEquals("vLinker MC-Android", EngineModule.adapter.value?.name)
    }

    @Test
    fun `its page shows the values, an unreachable adapter is said, Change forgets the adapter`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(bluetooth).setState(BluetoothAdapter.STATE_OFF) // the connection fails at once
        app.getSharedPreferences("engine", Context.MODE_PRIVATE).edit().putString("adapter", "00:11:22:33:44:00").putString("adapterName", "vLinker").commit()
        EngineModule.onEnable(host)
        assertEquals(EngineState.OFF, EngineModule.data.value.state, "nothing runs while Ivan isn't visible")
        EngineModule.onVisible(true)
        compose.setContent { IvanDarkTheme { Column { EngineModule.Detail(host) } } }
        compose.waitUntil(5000) { shown("Adapter not reached") }
        compose.onNodeWithText("Coolant").assertExists()
        compose.onNodeWithText("vLinker").assertExists()
        compose.onNodeWithText("Change").performClick()
        assertNull(EngineModule.adapter.value)
        compose.onNodeWithText("No adapter chosen – choose one under Modules.").assertExists()
    }

    @Test
    fun `one switch per value, coolant and voltage on at first, kept`() {
        EngineModule.onEnable(host)
        assertEquals(setOf(EngineValue.COOLANT, EngineValue.VOLTAGE), EngineModule.shown.value)
        compose.setContent { IvanDarkTheme { Column { EngineModule.DisplaySettings(host) } } }
        for (v in EngineValue.entries) compose.onNodeWithText(v.title).assertExists()
        compose.onNodeWithText("Engine speed").performClick()
        compose.onNodeWithText("Coolant").performClick()
        EngineModule.onDisable(); EngineModule.onEnable(host)
        assertEquals(setOf(EngineValue.VOLTAGE, EngineValue.RPM), EngineModule.shown.value)
        assertTrue(EngineModule.mapLine.value.isEmpty(), "nothing on the map before the engine answered")
    }
}
