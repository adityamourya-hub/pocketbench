package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Keeps the app and the Python tool speaking the same language. This test fails when the app would
 * write something other than `schema/examples/engine_double.jsonl`; the Python tests fail when the
 * tool cannot read that same file. After an intended change, run with `UPDATE_EXAMPLES=1`.
 */
class ExampleSessionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `the published example is exactly what the app writes`() {
        val clock = FakeClock()
        val engine = FakeEngine(clock).apply { stopEarlyAt = mapOf(4 to 3) }
        val written = File(folder.root, "example.jsonl")
        val plan = TestPlan.SMOKE
        val header =
            Record.Header(
                sessionId = "example", createdAt = "2026-01-01T00:00:00Z", appVersion = "0.1.0", sdkVersion = "example",
                planId = plan.id, planVersion = plan.version,
                device = DeviceInfo("Example", "Engine double", "simulated", 36, 8, 8_589_934_592, 6),
                conditions = listOf(Condition("charging", ok = false, value = "charging")),
            )
        SessionWriter(written).use { writer ->
            runBlocking {
                RunCoordinator(
                    engine, writer, clock, FakeThermal(),
                    sampler = { Record.Sample(clock.nanos(), 412_000, 158_000, 254_000, listOf(1800, null), 0.4f, 0, 30.5f) },
                    foreground = ForegroundTracker(),
                    // One sample at the start and no more, so that the file does not depend on timing.
                    limits = RunLimits(samplePeriodMs = 3_600_000),
                ).run(plan, ModelSpec("example", "Example model", "example-Q4_K_M.gguf", "Q4_K_M"), header)
            }
        }
        val example = File("../schema/examples/engine_double.jsonl")
        if (System.getenv("UPDATE_EXAMPLES") == "1") written.copyTo(example, overwrite = true)
        assertEquals(example.readText(), written.readText())
    }
}
