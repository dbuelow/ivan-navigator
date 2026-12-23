package app.ivan.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ivan.module.StatusChip
import app.ivan.testing.ScreenTest
import kotlin.test.assertTrue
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

    private fun oneLine(width: Dp) = compose.setContent {
        Box(Modifier.width(width)) { StatusLine(now, 80, charging = false, altitudeM = 512.6, chips = listOf(StatusChip("LOG", Color.Gray)), oneLine = true) }
    }

    @Test
    fun `on one line everything shows where there is room`() {
        oneLine(400.dp)
        compose.onNodeWithText("LOG · $time · 🔋 80 % · ⛰ 513 m").assertIsDisplayed()
    }

    @Test
    fun `where it is narrow altitude and battery are left out whole, never the clock or a module marker`() {
        oneLine(130.dp)
        compose.onNodeWithText("LOG · $time").assertIsDisplayed()
    }

    @Test
    fun `values of modules - on one line, on two where it is narrow, a value never breaks`() {
        val values = listOf(StatusChip("Coolant\u00A082\u00A0°C", Color.White), StatusChip("14.1\u00A0V", Color.Yellow), StatusChip("3450\u00A0rpm", Color.White))
        compose.setContent { Column { ModuleLine(values); Box(Modifier.width(170.dp)) { ModuleLine(values) } } }
        val (wide, narrow) = compose.onAllNodesWithText("Coolant\u00A082\u00A0°C · 14.1\u00A0V · 3450\u00A0rpm").fetchSemanticsNodes().map { it.boundsInRoot.height }
        assertTrue(narrow > wide * 1.4f && narrow < wide * 2.2f, "$wide, $narrow")
    }

    @Test
    fun `switched off only the module markers remain`() {
        compose.setContent { StatusLine(now, 80, charging = false, altitudeM = 500.0, chips = listOf(StatusChip("● REC", Color.Red)), chipsOnly = true) }
        compose.onNodeWithText("● REC").assertIsDisplayed()
    }
}
