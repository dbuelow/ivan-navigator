package app.ivan.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.testing.ScreenTest
import org.junit.Assert.assertFalse
import org.junit.Test
import org.robolectric.annotation.Config

/** The dock's labels fit on a narrow phone with a large font (review 20, B2: "Track u" at font scale 1.3). */
@Config(qualifiers = "w360dp-h806dp-xhdpi")
class MapDockScreenTest : ScreenTest() {
    private fun buttons(trackUp: Boolean) = DockButtons(
        menu = {}, turn = {}, center = {}, zoomOut = {}, zoomIn = {}, trackUp = trackUp, rotation = null,
        following = false, zoom = { 15 }, timeLeft = { 1f },
    )

    private fun overflows(text: String): Boolean {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().hasVisualOverflow
    }

    @Test
    fun `the labels of the portrait bar are not cut at font scale 1_3`() {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 1.3f)) {
                IvanDarkTheme { Bar(buttons(trackUp = true), compact = true) }
            }
        }
        for (label in listOf("Track up", "Center")) assertFalse(label, overflows(label))
    }

    @Test
    fun `zoom stays one word at font scale 1_5`() {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 1.5f)) {
                IvanDarkTheme { Bar(buttons(trackUp = true), compact = false) }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("zoom").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        org.junit.Assert.assertEquals(1, layouts.single().lineCount)
        assertFalse(layouts.single().hasVisualOverflow)
    }

    @Test
    fun `north up fits too`() {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 1.3f)) {
                IvanDarkTheme { Bar(buttons(trackUp = false), compact = true) }
            }
        }
        assertFalse(overflows("North up"))
    }
}
