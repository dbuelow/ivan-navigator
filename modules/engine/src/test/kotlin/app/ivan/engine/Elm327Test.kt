package app.ivan.engine

import androidx.compose.ui.graphics.Color
import app.ivan.module.ui.IvanColors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Elm327Test {
    @Test
    fun `reads the values of the Tuareg`() {
        val bike = FakeTuareg()
        val elm = Elm327(bike).apply { init() }
        assertTrue(elm.connectEngine())
        assertEquals(EngineValue.entries.toSet(), elm.supported)
        assertEquals(12.0, elm.read(EngineValue.COOLANT))
        assertEquals(8.0, elm.read(EngineValue.INTAKE))
        assertEquals(1586.0, elm.read(EngineValue.RPM))
        assertEquals(0.0, elm.read(EngineValue.SPEED))
        assertEquals(14.1, elm.read(EngineValue.VOLTAGE))
    }

    @Test
    fun `asks for current values only - no trouble codes, no vehicle number, nothing written`() {
        val bike = FakeTuareg()
        val elm = Elm327(bike).apply { init(); connectEngine() }
        EngineValue.entries.forEach(elm::read)
        assertTrue(bike.asked.all { it.startsWith("AT") || Regex("01[0-9A-F]{2}").matches(it) }, "${bike.asked}")
        assertFalse(bike.asked.any { it.startsWith("ATSP") || it.startsWith("ATPP") }, "nothing stored in the adapter")
    }

    @Test
    fun `without the ignition no engine, without the voltage of the engine the adapter's own`() {
        val bike = FakeTuareg().apply { ignition = false }
        assertFalse(Elm327(bike).connectEngine())
        bike.ignition = true; bike.plain = true
        val elm = Elm327(bike)
        assertTrue(elm.connectEngine())
        assertEquals(12.9, elm.read(EngineValue.VOLTAGE))
        assertNull(Elm327(bike).read(EngineValue.RPM), "not known to be offered")
    }

    @Test
    fun `answers in every form, errors are no values`() {
        assertContentEquals(intArrayOf(0x7B), Elm327.answer("41 05 7B \r\r", 5))
        assertContentEquals(intArrayOf(0x7B), Elm327.answer("SEARCHING...41057B\r", 5))
        assertContentEquals(intArrayOf(0x7B), Elm327.answer("410C0000\r41057B\r41057C", 5), "the first that fits")
        for (bad in listOf("", "NO DATA", "?", "CAN ERROR", "7F0112", "4105", "41057", "4105XY", "STOPPED")) assertNull(Elm327.answer(bad, 5), bad)
        assertEquals(12.9, Elm327.adapterVoltage("12.9V"))
        assertNull(Elm327.adapterVoltage("?"))
        assertNull(EngineValue.RPM.decode(intArrayOf(1)), "too short")
    }

    @Test
    fun `values in the panel - only the chosen ones, named where the unit doesn't say it, with the full name for the extended panel`() {
        val d = EngineData(
            EngineState.CONNECTED,
            mapOf(EngineValue.COOLANT to 82.0, EngineValue.VOLTAGE to 14.1, EngineValue.INTAKE to -3.0, EngineValue.RPM to 3463.0, EngineValue.SPEED to 56.0),
            EngineValue.entries.toSet(),
        )
        fun line(shown: Set<EngineValue>, data: EngineData = d) = mapLine(data, shown, null).map { it.text.replace('\u00A0', ' ') }
        assertEquals(listOf("82 °C", "14.1 V", "Air -3 °C", "3450 rpm", "OBD 56 km/h"), line(EngineValue.entries.toSet()))
        assertEquals(listOf("Coolant" to "82 °C", "Intake air" to "-3 °C"), mapLine(d, setOf(EngineValue.COOLANT, EngineValue.INTAKE), null).map { it.name to it.value?.replace('\u00A0', ' ') })
        assertEquals(listOf("14.1 V"), line(setOf(EngineValue.VOLTAGE)))
        assertEquals(emptyList(), line(emptySet()))
        assertEquals(listOf("Engine –"), line(setOf(EngineValue.RPM), d.copy(state = EngineState.NO_ADAPTER)), "lost")
        assertEquals(emptyList(), line(setOf(EngineValue.RPM), EngineData(EngineState.CONNECTING)), "never connected: nothing")
    }

    @Test
    fun `the voltage turns yellow when the battery isn't charged or is low, not while starting`() {
        assertFalse(lowVoltage(14.1, 1500.0)); assertTrue(lowVoltage(12.8, 1500.0), "running, not charged")
        assertFalse(lowVoltage(12.9, 0.0), "ignition on"); assertTrue(lowVoltage(11.8, 0.0))
        assertFalse(lowVoltage(10.5, 250.0), "starter motor")
        assertTrue(lowVoltage(11.8, null)); assertFalse(lowVoltage(12.8, null))
        val d = EngineData(EngineState.CONNECTED, mapOf(EngineValue.VOLTAGE to 12.5, EngineValue.RPM to 3000.0), EngineValue.entries.toSet())
        assertEquals(IvanColors.Attention, mapLine(d, setOf(EngineValue.VOLTAGE), null).single().color)
        assertEquals(Color.White, mapLine(d, setOf(EngineValue.RPM), null).single().color)
    }

    @Test
    fun `too hot - the coolant is red in the panel, also when it is switched off there`() {
        val cool = EngineData(EngineState.CONNECTED, mapOf(EngineValue.COOLANT to 104.0, EngineValue.RPM to 1500.0), EngineValue.entries.toSet())
        val rpm = setOf(EngineValue.RPM)
        assertEquals(1, mapLine(cool, rpm, 105).size)
        val hot = mapLine(cool.copy(hot = true), rpm, 105)
        assertEquals(2, hot.size); assertEquals(IvanColors.Danger, hot.first().color); assertEquals(Color.White, hot.last().color)
        assertEquals(listOf(true, false), hot.map { it.warning })
        // Connection lost: said even if only the warning is on
        val lost = cool.copy(state = EngineState.NO_ADAPTER, values = emptyMap())
        assertEquals("Engine –", mapLine(lost, emptySet(), 105).single().text); assertTrue(mapLine(lost, emptySet(), 105).single().warning, "it can't warn now")
        assertFalse(mapLine(lost, rpm, null).single().warning)
        assertEquals(0, mapLine(lost, emptySet(), null).size)
    }
}
