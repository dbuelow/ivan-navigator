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
            {"type":"track","t":1000,"fp":"abc","rev":true}
            {"type":"nav","t":2000,"rx":500,"lat":46.1,"lon":14.2,"gpsSpd":10.5,"brg":90,"acc":4,"alt":300}
            {"type":"nav","t":3000,"rx":1500,"lat":46.2,"lon":14.3,"sim":true}
            {"type":"nav","t":3500,"lat":46.3
            {"type":"frames","t":4000,"n":10}
            {"type":"session","t":9000,"up":1}
            {"type":"nav","t":9500,"rx":200,"lat":46.4,"lon":14.4}
            {"type":"nav","t":9600,"rx":100,"lat":46.5,"lon":14.5}
            {"type":"track","t":9700}
            """.trimIndent(),
        )
        val steps = RideLogSteps.read(log)
        assertEquals(6, steps.size)
        val follow = assertIs<ReplayStep.Follow>(steps[0])
        assertEquals("abc", follow.fingerprint); assertTrue(follow.reversed)
        assertEquals(File(tmp, "tracks/abc.gpx"), follow.gpx)
        val f1 = assertIs<ReplayStep.Fix>(steps[1]); val f2 = assertIs<ReplayStep.Fix>(steps[2])
        assertEquals(0, f1.waitMs); assertEquals(10.5, f1.fix.speedMps); assertEquals(300.0, f1.fix.altitudeM)
        assertEquals(1000, f2.waitMs); assertTrue(f2.fix.simulated); assertNull(f2.fix.speedMps)
        assertEquals(0, (steps[3] as ReplayStep.Fix).waitMs, "a new session starts a new clock")
        assertEquals(0, (steps[4] as ReplayStep.Fix).waitMs, "the clock never runs backwards")
        assertNull((steps[5] as ReplayStep.Follow).fingerprint)
    }
}
