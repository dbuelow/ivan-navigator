package app.ivan.ridelog

import android.content.SharedPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** In-memory preferences (booleans are all the setting needs). */
internal class MemPrefs : SharedPreferences, SharedPreferences.Editor {
    val values = mutableMapOf<String, Any?>()
    override fun getAll(): Map<String, *> = values
    override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue
    override fun getStringSet(key: String, defValues: Set<String>?) = defValues
    override fun getInt(key: String, defValue: Int) = defValue
    override fun getLong(key: String, defValue: Long) = defValue
    override fun getFloat(key: String, defValue: Float) = defValue
    override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue
    override fun contains(key: String) = key in values
    override fun edit(): SharedPreferences.Editor = this
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun putString(key: String, value: String?) = apply { values[key] = value }
    override fun putStringSet(key: String, values: Set<String>?) = this
    override fun putInt(key: String, value: Int) = this
    override fun putLong(key: String, value: Long) = this
    override fun putFloat(key: String, value: Float) = this
    override fun putBoolean(key: String, value: Boolean) = apply { values[key] = value }
    override fun remove(key: String) = apply { values.remove(key) }
    override fun clear() = apply { values.clear() }
    override fun commit() = true
    override fun apply() = Unit
}

class RecordSettingTest {
    @Test
    fun `switched on by the user for the first time, recording is off`() {
        val prefs = MemPrefs()
        val s = RecordSetting(prefs)
        s.switchedOn(); s.keep()
        assertFalse(s.on)
    }

    @Test
    fun `on before the switch existed (app start, nothing stored), it keeps recording`() {
        val prefs = MemPrefs()
        RecordSetting(prefs).keep()
        assertTrue(RecordSetting(prefs).on)
        // ...and stays so when switched off and on again later
        RecordSetting(prefs).switchedOn()
        assertTrue(RecordSetting(prefs).on)
    }

    @Test
    fun `the user's choice is kept across app starts and switching the module off and on`() {
        val prefs = MemPrefs()
        RecordSetting(prefs).apply { switchedOn(); keep(); on = true }
        RecordSetting(prefs).keep()
        assertTrue(RecordSetting(prefs).on)
        RecordSetting(prefs).on = false
        RecordSetting(prefs).apply { switchedOn(); keep() }
        assertFalse(RecordSetting(prefs).on)
    }

    @Test
    fun `page texts`() {
        assertEquals("1 log · 234 kB", ridesSummary(1, 233_500))
        assertEquals("2 logs · 1.6 MB", ridesSummary(2, 1_633_000))
        assertEquals("0 logs · 0 kB", ridesSummary(0, 0))
        assertTrue(emptyLogHint(recording = false).contains("Record rides"))
        assertFalse(emptyLogHint(recording = true).contains("Record rides"))
    }
}
