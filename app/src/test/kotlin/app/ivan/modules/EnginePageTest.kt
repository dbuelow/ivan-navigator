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
import androidx.compose.ui.test.performScrollTo
import app.ivan.engine.AdapterLink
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    /** The page asks Android once a second, on a background thread. */
    private fun appears(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `asks for the permission, Bluetooth and the adapter one after the other`() {
        shadowOf(bluetooth).setState(BluetoothAdapter.STATE_OFF)
        EngineModule.onEnable(host)
        compose.setContent { IvanDarkTheme { Column { EngineModule.Inline(host) {} } } }
        compose.onNodeWithText("Needs the permission “Nearby devices”", substring = true).assertExists()
        compose.onNodeWithText("Allow").assertExists()

        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        appears("Bluetooth is off.")
        compose.onNodeWithText("Settings").performClick()
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, assertNotNull(shadowOf(app).nextStartedActivity).action)

        shadowOf(bluetooth).setState(BluetoothAdapter.STATE_ON)
        pair("Helmet", "vLinker MC-Android")
        appears("Looks like an OBD adapter")
        compose.onNodeWithText("Helmet").assertExists()
        compose.onNodeWithText("Pair").performClick()
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, assertNotNull(shadowOf(app).nextStartedActivity).action)
        compose.onNodeWithText("vLinker MC-Android").performClick()
        assertEquals("vLinker MC-Android", EngineModule.adapter.value?.name)
        appears("All values")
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

    @Test
    fun `the coolant warning is off at first, chosen beside the highest temperature so far, and kept`() {
        val prefs = app.getSharedPreferences("engine", Context.MODE_PRIVATE)
        prefs.edit().putFloat("maxCoolant", 96f).commit()
        EngineModule.onEnable(host)
        assertNull(EngineModule.warnAt.value)
        compose.setContent { IvanDarkTheme { Column { EngineModule.DisplaySettings(host) } } }
        compose.onNodeWithText("Highest so far: 96\u00A0°C", substring = true).assertExists()
        compose.onNodeWithText("110").performClick()
        EngineModule.onDisable(); EngineModule.onEnable(host)
        assertEquals(110, EngineModule.warnAt.value)
        compose.onNodeWithText("Off").performClick()
        EngineModule.onDisable(); EngineModule.onEnable(host)
        assertNull(EngineModule.warnAt.value)
        assertEquals(96.0, EngineModule.data.value.maxCoolant)
    }

    /** Answers like an adapter on a bike with coolant only. */
    private class Coolant(@Volatile var celsius: Int) : AdapterLink {
        private var command = ""
        override fun write(text: String) { command = text.trim() }
        override fun readToPrompt(timeoutMs: Long) = when (command) {
            "0100" -> "410008000000\r\r"
            "0105" -> "4105%02X\r\r".format(celsius + 40)
            else -> if (command.startsWith("AT")) "OK\r\r" else "NO DATA\r\r"
        }
        override fun close() = Unit
    }

    @Test
    fun `warns on the map with the coolant switched off there, keeps the highest temperature, forgets it with the adapter`() {
        val real = EngineModule.open
        val prefs = app.getSharedPreferences("engine", Context.MODE_PRIVATE)
        prefs.edit().putString("adapter", "00:11:22:33:44:00").putBoolean("show_coolant", false).putBoolean("show_voltage", false).commit()
        try {
            EngineModule.open = { _, _ -> Coolant(112) }
            EngineModule.onEnable(host); EngineModule.onVisible(true)
            compose.setContent { IvanDarkTheme { Column { EngineModule.DisplaySettings(host); EngineModule.Detail(host) } } }
            compose.waitUntil(5000) { EngineModule.data.value.state == EngineState.CONNECTED }
            assertTrue(EngineModule.mapLine.value.isEmpty(), "switched off, no warning")
            compose.onNodeWithText("110").performClick()
            compose.waitUntil(5000) { EngineModule.mapLine.value.singleOrNull()?.text == "Coolant\u00A0112\u00A0°C" }
            compose.waitUntil(5000) { prefs.getFloat("maxCoolant", 0f) == 112f }
            compose.onNodeWithText("Change").performScrollTo().performClick()
            compose.waitUntil(5000) { "maxCoolant" !in prefs }
            assertNull(EngineModule.data.value.maxCoolant)
        } finally { EngineModule.open = real }
    }

    @Test
    fun `while a ride is logged all values are read, afterwards only what the map shows`() = runBlocking {
        val real = EngineModule.open
        app.getSharedPreferences("engine", Context.MODE_PRIVATE).edit()
            .putString("adapter", "00:11:22:33:44:00").putBoolean("show_coolant", false).putBoolean("show_voltage", false).commit()
        try {
            EngineModule.open = { _, _ -> Coolant(82) }
            EngineModule.onEnable(host); EngineModule.onVisible(true)
            withTimeout(5000) { EngineModule.data.first { it.state == EngineState.CONNECTED } }
            assertTrue(EngineModule.data.value.values.isEmpty())
            val logged = withTimeout(5000) { EngineModule.logValues.first { it.isNotEmpty() } }
            assertEquals(mapOf("coolant" to 82.0), logged)
            withTimeout(5000) { EngineModule.data.first { it.values.isEmpty() } }
            assertEquals(EngineState.CONNECTED, EngineModule.data.value.state)
        } finally { EngineModule.open = real }
    }
}
