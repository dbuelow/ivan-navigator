package app.ivan.module.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class FileSizeTest {
    @Test
    fun `file sizes with a unit that fits`() {
        val texts = mapOf(
            0L to "0 kB", 12L to "1 kB", 640_000L to "640 kB", 999_600L to "1.0 MB", 2_412_000L to "2.4 MB", 9_960_000L to "10 MB",
            28_400_000L to "28 MB", 999_600_000L to "1.0 GB", 1_234_000_000L to "1.2 GB",
        )
        for ((bytes, text) in texts) assertEquals(text, fileSize(bytes))
    }
}
