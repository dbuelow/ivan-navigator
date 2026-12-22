package app.ivan.screen

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import app.ivan.testing.ScreenTest
import org.junit.Test
import kotlin.test.assertTrue

/** The needle's red half points where north is on the turned map. */
class CompassNeedleTest : ScreenTest() {
    private fun redAt(rotation: Float): Pair<Double, Double> {
        compose.setContent { CompassNeedle { rotation } }
        val b = compose.onNodeWithContentDescription("Compass turns the map").captureToImage().asAndroidBitmap()
        var n = 0; var sx = 0.0; var sy = 0.0
        for (x in 0 until b.width) for (y in 0 until b.height) {
            val p = b.getPixel(x, y)
            if (android.graphics.Color.red(p) > 200 && android.graphics.Color.green(p) < 120) { n++; sx += x; sy += y }
        }
        assertTrue(n > 0, "no red")
        return (sx / n / b.width - 0.5) to (sy / n / b.height - 0.5)
    }

    @Test fun `north up - red on top`() { val (x, y) = redAt(0f); assertTrue(y < -0.05 && x in -0.02..0.02, "$x $y") }

    @Test fun `map turned a quarter clockwise - red on the right`() { val (x, y) = redAt(90f); assertTrue(x > 0.05 && y in -0.02..0.02, "$x $y") }
}
