package app.ivan.screen

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WelcomeScreenTest {
    @Test
    fun `two columns on the X72 in landscape and on tablets`() {
        assertTrue(welcomeIsWide(960f, 540f)) // X72
        assertTrue(welcomeIsWide(1280f, 800f)) // 10" tablet landscape
    }

    @Test
    fun `one column in portrait and on phones in landscape`() {
        assertFalse(welcomeIsWide(540f, 960f)) // X72 portrait
        assertFalse(welcomeIsWide(800f, 1280f)) // tablet portrait
        assertFalse(welcomeIsWide(360f, 800f)) // phone
        assertFalse(welcomeIsWide(740f, 360f)) // phone landscape: too narrow for both columns
    }
}
