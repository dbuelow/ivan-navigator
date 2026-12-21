package app.ivan.ridelog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecordSettingTest {
    @Test
    fun `on unless switched off, on again whenever the module is switched on`() {
        val prefs = MemPrefs()
        assertTrue(RecordSetting(prefs).on)
        RecordSetting(prefs).on = false
        assertFalse(RecordSetting(prefs).on, "kept across app starts")
        RecordSetting(prefs).switchedOn()
        assertTrue(RecordSetting(prefs).on)
    }

    @Test
    fun `the lines under Logging and in an empty list say what to do`() {
        assertEquals("Nothing logged yet – the log fills while GPS is running.", emptyLogHint(true))
        assertEquals("Nothing logged yet – “Start” under Ride log logs your rides.", emptyLogHint(false))
    }
}
