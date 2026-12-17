package app.ivan.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import app.ivan.module.StatusChip
import app.ivan.testing.ScreenTest
import org.junit.Test
import java.text.DateFormat
import java.util.Date

class StatusLineScreenTest : ScreenTest() {
    private val now = 1_800_000_000_000L
    private val time get() = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now))

    @Test
    fun `clock, battery and altitude, module markers first`() {
        compose.setContent { StatusLine(now, 80, charging = false, altitudeM = 512.6, chips = listOf(StatusChip("● REC", Color.Red))) }
        compose.onNodeWithText("● REC  ·  $time  ·  🔋 80 %  ·  ⛰ 513 m").assertIsDisplayed()
    }

    @Test
    fun `charging and unknown values`() {
        compose.setContent { StatusLine(now, 10, charging = true, altitudeM = null) }
        compose.onNodeWithText("$time  ·  ⚡ 10 %").assertIsDisplayed()
    }

    @Test
    fun `switched off only the module markers remain`() {
        compose.setContent { StatusLine(now, 80, charging = false, altitudeM = 500.0, chips = listOf(StatusChip("● REC", Color.Red)), chipsOnly = true) }
        compose.onNodeWithText("● REC").assertIsDisplayed()
    }
}
