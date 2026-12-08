package app.ivan.core

import app.ivan.core.gpx.GpxParseException
import app.ivan.core.gpx.GpxParser
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** GPX files come from other apps (share/open) – the parser must not resolve entities or expand without limit. */
class GpxSecurityTest {

    private fun gpx(doctype: String, name: String) = """<?xml version="1.0"?>
        $doctype
        <gpx version="1.1" creator="x" xmlns="http://www.topografix.com/GPX/1/1">
          <wpt lat="46.0" lon="14.0"><name>$name</name></wpt>
        </gpx>""".trimIndent()

    @Test
    fun externalEntitiesAreNotResolved() {
        val secret = File.createTempFile("secret", ".txt").apply { writeText("TOP-SECRET-CONTENT"); deleteOnExit() }
        val xml = gpx("""<!DOCTYPE gpx [<!ENTITY xxe SYSTEM "${secret.toURI()}">]>""", "&xxe;")
        val result = runCatching { GpxParser.parse(xml.byteInputStream()) }
        val leaked = result.getOrNull()?.waypoints?.any { it.name.orEmpty().contains("TOP-SECRET") } == true
        assertFalse(leaked, "external entity was resolved")
    }

    @Test
    fun entityExpansionBombIsRejected() {
        val lol = buildString {
            append("<!DOCTYPE gpx [<!ENTITY a \"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\">")
            var prev = "a"
            for (i in 1..9) { val n = "e$i"; append("<!ENTITY $n \"${"&$prev;".repeat(10)}\">"); prev = n }
            append("]>")
        }
        assertFailsWith<GpxParseException> { GpxParser.parse(gpx(lol, "&e9;").byteInputStream()) }
    }
}
