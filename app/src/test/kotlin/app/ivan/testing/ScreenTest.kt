package app.ivan.testing

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Base of the screen tests: composables in Robolectric on the JVM (JUnit 4 rules, run by the vintage engine).
 * A plain [Application] instead of IvanApp, so no module, map engine or geoid starts.
 */
@RunWith(RobolectricTestRunner::class)
// Native graphics: text is measured for real (Ivan picks short forms when a text doesn't fit); a phone-sized screen
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
abstract class ScreenTest {
    /** The compose rule hosts the content in a [ComponentActivity], which the app's manifest doesn't declare. */
    @get:Rule(order = 0)
    val hostActivity = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val app = RuntimeEnvironment.getApplication()
                shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }

    /** v2 rule: coroutines of the screen resume on the main thread, as in the app (toasts after background work). */
    @get:Rule(order = 1)
    val compose = createComposeRule()
}
