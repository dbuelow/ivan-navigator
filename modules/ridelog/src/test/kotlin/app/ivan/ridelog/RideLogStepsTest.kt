package app.ivan.ridelog

import app.ivan.module.ReplayStep
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RideLogStepsTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `a log becomes fixes with their gaps and track changes, broken lines skipped`() {
        val log = File(tmp, "ride-log_2026-12-08.jsonl")
        log.writeText(
            """
            {"type":"session","t":1000,"up":5}
            {"type":"track","t":1000,"fp":"0123abcd-7063","rev":true}
            {"type":"nav","t":2000,"rx":500,"lat":46.1,"lon":14.2,"gpsSpd":10.5,"brg":90,"acc":4,"alt":300,"vacc":24}
            {"type":"nav","t":3000,"rx":1500,"lat":46.2,"lon":14.3,"sim":true}
            {"type":"nav","t":3500,"lat":46.3
            {"type":"frames","t":4000,"n":10}
            {"type":"sats","t":4000,"rx":2500,"found":12,"used":8,"cn0":37.3,"best":41.0}
            {"type":"engine","t":4000,"rx":2500,"rpm":1586.00}
            {"type":"session","t":9000,"up":1}
            {"type":"nav","t":9500,"rx":200,"lat":46.4,"lon":14.4}
            {"type":"nav","t":9600,"rx":100,"lat":46.5,"lon":14.5}
            {"type":"track","t":9700}
            """.trimIndent(),
        )
        val steps = RideLogSteps.read(log)
        assertEquals(6, steps.size)
        val follow = assertIs<ReplayStep.Follow>(steps[0])
        assertEquals("0123abcd-7063", follow.fingerprint); assertTrue(follow.reversed)
        assertEquals(File(tmp, "tracks/0123abcd-7063.gpx"), follow.gpx)
        val f1 = assertIs<ReplayStep.Fix>(steps[1]); val f2 = assertIs<ReplayStep.Fix>(steps[2])
        assertEquals(0, f1.waitMs); assertEquals(10.5, f1.fix.speedMps); assertEquals(300.0, f1.fix.altitudeM); assertEquals(24.0, f1.fix.verticalAccuracyM)
        assertEquals(1000, f2.waitMs); assertTrue(f2.fix.simulated); assertNull(f2.fix.speedMps)
        assertEquals(0, (steps[3] as ReplayStep.Fix).waitMs, "a new session starts a new clock")
        assertEquals(0, (steps[4] as ReplayStep.Fix).waitMs, "the clock never runs backwards")
        assertNull((steps[5] as ReplayStep.Follow).fingerprint)
    }

    @Test
    fun `a fingerprint of another form names no file - an edited log cannot import any GPX from Ivan's storage (review 20, B5)`() {
        val log = File(tmp, "ride-log_2026-12-10.jsonl")
        log.writeText(
            """
            {"type":"track","t":1000,"fp":"../../Download/x"}
            {"type":"track","t":2000,"fp":"abc"}
            """.trimIndent(),
        )
        val steps = RideLogSteps.read(log).map { assertIs<ReplayStep.Follow>(it) }
        assertEquals(listOf("../../Download/x", "abc"), steps.map { it.fingerprint }, "still matched against the tracks in the list")
        assertTrue(steps.all { it.gpx == null })
    }

    @Test
    fun `a fix line without position or time is skipped, one without receive time uses its time`() {
        val log = File(tmp, "ride-log_2026-12-11.jsonl")
        log.writeText(
            """
            {"type":"nav","t":1000,"lon":14.2}
            {"type":"nav","t":1000,"lat":46.1}
            {"type":"nav","lat":46.1,"lon":14.2}
            {"type":"nav","t":2000,"lat":46.1,"lon":14.2}
            {"type":"nav","t":3500,"lat":46.1,"lon":14.2}
            """.trimIndent(),
        )
        val fixes = RideLogSteps.read(log).map { assertIs<ReplayStep.Fix>(it) }
        assertEquals(listOf(0L, 1500L), fixes.map { it.waitMs })
        assertEquals(2000L, fixes[0].fix.receivedAtMs)
    }

    @Test
    fun `impossible values of an edited log are cleaned like GPS, impossible positions dropped`() {
        val log = File(tmp, "ride-log_2026-12-09.jsonl")
        log.writeText(
            """
            {"type":"nav","t":1000,"rx":100,"lat":46.1,"lon":14.2,"gpsSpd":1e309,"brg":-1e309,"acc":-4,"alt":1e400}
            {"type":"nav","t":2000,"rx":1100,"lat":95.0,"lon":14.2}
            {"type":"nav","t":3000,"rx":2100,"lat":46.2,"lon":-1e309}
            {"type":"nav","t":4000,"rx":3100,"lat":46.3,"lon":14.3,"gpsSpd":8,"brg":450}
            """.trimIndent(),
        )
        val fixes = RideLogSteps.read(log).map { assertIs<ReplayStep.Fix>(it) }
        assertEquals(2, fixes.size)
        val f = fixes[0].fix
        assertNull(f.speedMps); assertNull(f.bearingDeg); assertNull(f.accuracyM); assertNull(f.altitudeM)
        assertEquals(90.0, fixes[1].fix.bearingDeg)
        assertEquals(3000, fixes[1].waitMs, "the gap counts from the last kept fix")
    }
}
