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
    fun `the lines under Record and in an empty list say what to do`() {
        assertTrue(recordNote(true).startsWith("While GPS runs"))
        assertEquals("Off – nothing is written, Replay still works", recordNote(false))
        assertEquals("Nothing logged yet – the log fills while GPS is running.", emptyLogHint(true))
        assertEquals("Nothing logged yet – switch on “Record” to log your rides.", emptyLogHint(false))
    }
}
