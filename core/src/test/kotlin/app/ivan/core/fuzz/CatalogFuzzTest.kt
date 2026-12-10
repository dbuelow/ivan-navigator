package app.ivan.core.fuzz

import app.ivan.core.download.OamCatalog
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/** The region list comes from the download server – a changed or broken listing must give a (shorter) list, not an error. */
class CatalogFuzzTest {
    private val iterations = System.getProperty("fuzz.iterations")?.toIntOrNull() ?: 300

    @Test
    fun `mutated server listings parse without errors and give sane entries`() {
        val html = javaClass.getResource("/oam-europe.html")!!.readBytes()
        val failures = mutableListOf<String>()
        for (i in 0 until iterations) {
            val input = String(Mutator(i.toLong()).mutate(html), Charsets.UTF_8)
            val t0 = System.nanoTime()
            runCatching {
                val maps = OamCatalog.parseListing(input, "europe")
                for (m in maps) check(m.sizeBytes >= 0) { "negative size ${m.sizeBytes}" }
            }.onFailure { failures += "iteration $i: ${it::class.simpleName}: ${it.message?.take(120)}" }
            if ((System.nanoTime() - t0) / 1_000_000 > 2_000) failures += "iteration $i: slow"
        }
        if (failures.isNotEmpty()) fail("${failures.size} of $iterations listings failed:\n" + failures.take(10).joinToString("\n"))
        assertTrue(true)
    }
}
