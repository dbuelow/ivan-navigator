package app.ivan.autostart

import android.content.Intent
import app.ivan.autostart.BootReceiver.BootDecision
import kotlin.test.Test
import kotlin.test.assertEquals

class BootReceiverTest {
    @Test
    fun `only the device start opens Ivan, and only with the module on and the permission given`() {
        var asked = 0
        val allowed = { asked++; true }
        assertEquals(BootDecision.IGNORE, BootReceiver.decide("app.ivan.FAKE", true, allowed))
        assertEquals(BootDecision.IGNORE, BootReceiver.decide(null, true, allowed))
        assertEquals(BootDecision.SWITCH_OFF, BootReceiver.decide(Intent.ACTION_BOOT_COMPLETED, false, allowed))
        assertEquals(0, asked, "the permission is not asked when it doesn't matter")
        assertEquals(BootDecision.NOT_ALLOWED, BootReceiver.decide(Intent.ACTION_BOOT_COMPLETED, true) { false })
        assertEquals(BootDecision.OPEN, BootReceiver.decide(Intent.ACTION_BOOT_COMPLETED, true, allowed))
        assertEquals(1, asked)
    }

    @Test
    fun `off until switched on, under a stable key`() {
        assertEquals(false, AutostartModule.active)
        assertEquals("autostart", AutostartModule.id, "stored setting key – never change it")
    }
}
