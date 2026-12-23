package app.ivan.ridelog

import app.ivan.module.ReplayStep
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import org.junit.jupiter.api.io.TempDir

/** Regression tests for the ride log findings of the December 2026 review (REVIEW.md). */
class ReviewRegressionRideLogTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `an over-long line is consumed and skipped, the following lines are still read`() {
        val log = File(tmp, "ride-log_2026-12-08.jsonl")
        log.writeText("x".repeat(1_200_000) + "\n" + """{"type":"nav","t":1000,"rx":100,"lat":46.0,"lon":14.0}""" + "\n")
        val steps = RideLogSteps.read(log)
        assertEquals(1, steps.size)
        assertIs<ReplayStep.Fix>(steps.single())
    }

    @Test
    fun `a log larger than the limit is rejected before reading`() {
        val log = File(tmp, "ride-log_big.jsonl")
        RandomAccessFile(log, "rw").use { it.setLength(RideLogSteps.MAX_LOG_BYTES + 1) }
        val e = assertFailsWith<IllegalArgumentException> { RideLogSteps.read(log) }
        assertEquals("ride log larger than 100 MB", e.message)
    }
}
