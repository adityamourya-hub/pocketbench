package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunCoordinatorTest {
    private val clock = FakeClock()
    private val engine = FakeEngine(clock)
    private val thermal = FakeThermal()
    private val sink = MemorySink()
    private val foreground = ForegroundTracker()
    private val states = mutableListOf<RunState>()

    private val model = ModelSpec("m", "Model", "m.gguf", "Q4_K_M")
    private val header =
        Record.Header(
            sessionId = "s1", createdAt = "2026-01-01T00:00:00Z", appVersion = "test", sdkVersion = "test",
            planId = "x", planVersion = 1, device = DeviceInfo("Maker", "Phone", "SoC", 35, 8, 8_000_000_000, 6),
        )
    private val small = TestPlan.Baseline(id = "t", promptTokens = listOf(64, 256), outputTokens = 128, repeats = 2)
    private val sustained = TestPlan.Sustained(id = "s", promptTokens = 64, outputTokens = 64, durationMs = 60_000)

    private fun coordinator(eventTimeoutMs: Long = 200) =
        RunCoordinator(
            engine, sink, clock, thermal,
            sampler = { Record.Sample(clock.nanos(), 100, 60, 40) },
            foreground = foreground,
            limits = RunLimits(loadTimeoutMs = 2_000, eventTimeoutMs = eventTimeoutMs, samplePeriodMs = 5),
            onState = { states += it },
        )

    private fun run(plan: TestPlan) = runBlocking { coordinator().run(plan, model, header) }

    private fun pairs() = sink.trials.groupBy { it.pair }.filterKeys { it != null }

    @Test
    fun `a baseline run records every pair and recovers the engine's true speed`() {
        val end = run(small)
        assertEquals(EndStatus.COMPLETED, end.status)
        assertEquals(setOf("p64-1", "p256-1", "p64-2", "p256-2"), pairs().keys)
        assertEquals(8, end.valid)
        for ((name, trials) in pairs()) {
            val (short, long) = trials.sortedBy { it.requestedTokens }
            val estimate = TwoPoint.estimate(short.toGeneration(), long.toGeneration(), 0) as TwoPointResult.Estimate
            assertEquals(name, 10.0, estimate.decodeTokensPerSecond, 1e-6)
            assertEquals(name, 800.0, estimate.prefillMs!!, 1e-3)
        }
    }

    @Test
    fun `the engine's extra steps are recorded, so the file can be evaluated without knowing the engine`() {
        val other = FakeEngine(clock, tailSteps = 1, cachedTokens = 12)
        runBlocking {
            RunCoordinator(
                other, sink, clock, thermal, sampler = { Record.Sample(clock.nanos(), 1, 1, 1) }, foreground = foreground,
            ).run(small, model, header)
        }
        val tail = sink.records.filterIsInstance<Record.Model>().single().tailSteps
        assertEquals(1, tail)
        val (short, long) = sink.trials.filter { it.pair == "p64-1" }.sortedBy { it.requestedTokens }
        val estimate = TwoPoint.estimate(short.toGeneration(), long.toGeneration(), tail) as TwoPointResult.Estimate
        assertEquals(800.0, estimate.prefillMs!!, 1e-3)
    }

    @Test
    fun `the file reads header, model, trials, end`() {
        run(small)
        assertTrue(sink.records.first() is Record.Header)
        val model = sink.records.filterIsInstance<Record.Model>().single()
        assertEquals("fake", model.backend)
        assertEquals(2_000_000_000, model.loadNanos)
        assertTrue(sink.records.indexOf(model) < sink.records.indexOf(sink.trials.first()))
        assertTrue(sink.records.last() is Record.End)
        assertTrue("sampler never ran", sink.records.any { it is Record.Sample })
    }

    @Test
    fun `sizes are interleaved so slow drift does not land on one of them`() {
        run(small)
        assertEquals(listOf("p64-1", "p256-1", "p64-2", "p256-2"), sink.trials.map { it.pair }.distinct())
    }

    @Test
    fun `the warm-up is noted but is not a trial, and no prompt is ever repeated`() {
        run(small)
        assertEquals(1, sink.events.count { it.kind == "warmup" })
        assertEquals(9, engine.prompts.size)
        assertEquals(9, engine.prompts.toSet().size)
    }

    @Test
    fun `a trial that stops early is kept with its reason`() {
        engine.stopEarlyAt = mapOf(2 to 10)
        val end = run(small)
        val bad = sink.trials.single { !it.valid }
        assertEquals("short_output", bad.reason)
        assertEquals(10, bad.outputTokens)
        assertEquals(1, end.invalid)
    }

    @Test
    fun `an uncertain token count spoils a pair but not a sustained iteration`() {
        engine.countProblem = "uncertain_count"
        run(small)
        assertTrue(sink.trials.all { it.reason == "uncertain_count" })
        sink.records.clear()
        run(sustained)
        assertTrue(sink.trials.all { it.valid })
    }

    @Test
    fun `what the engine reported is kept next to what is believed`() {
        engine.reportedShort = 2
        run(small)
        val long = sink.trials.first { it.requestedTokens == 128 }
        assertEquals(128, long.outputTokens)
        assertEquals(126, long.reportedTokens)
    }

    @Test
    fun `a hang is recorded, the model is reloaded once, and the plan goes on`() {
        engine.hangAt = setOf(3)
        val end = run(small)
        assertEquals("hang", sink.trials.single { !it.valid }.reason)
        assertEquals(2, engine.loads)
        assertEquals(EndStatus.COMPLETED, end.status)
        assertEquals(1, sink.events.count { it.kind == "reload" })
    }

    @Test
    fun `a second hang ends the run`() {
        engine.hangAt = setOf(3, 5)
        assertEquals(EndStatus.ENGINE_HUNG, run(small).status)
        assertEquals(1, engine.unloads - 1)
    }

    @Test
    fun `an engine that keeps failing ends the run instead of grinding on`() {
        engine.failAt = (1..100).toSet()
        val end = run(small)
        assertEquals(EndStatus.FAILED, end.status)
        assertEquals(3, sink.trials.size)
        assertEquals("engine_error", sink.trials.first().reason)
    }

    @Test
    fun `a model that will not load is a result, not an exception`() {
        engine.loadError = IllegalStateException("bad gguf")
        val end = run(small)
        assertEquals(EndStatus.LOAD_FAILED, end.status)
        assertEquals("bad gguf", end.detail)
        assertTrue(sink.trials.isEmpty())
    }

    @Test
    fun `leaving the app spoils the current trial only`() {
        engine.beforeGeneration = { if (it == 2) foreground.set(false) }
        engine.afterGeneration = { foreground.set(true) }
        run(small)
        assertEquals(listOf("left_foreground"), sink.trials.mapNotNull { it.reason })
    }

    @Test
    fun `a baseline stops at severe throttling`() {
        engine.afterGeneration = { if (it == 2) thermal.reading = ThermalReading(1.1f, status = 3, batteryTempC = 45f) }
        assertEquals(EndStatus.STOPPED_HOT, run(small).status)
        assertEquals(2, sink.trials.size)
    }

    @Test
    fun `a sustained run carries on through severe throttling, which is the thing it measures`() {
        engine.afterGeneration = { if (it == 2) thermal.reading = ThermalReading(1.1f, status = 3, batteryTempC = 45f) }
        assertEquals(EndStatus.COMPLETED, run(sustained).status)
    }

    @Test
    fun `a sustained run stops at critical`() {
        engine.afterGeneration = { if (it == 2) thermal.reading = ThermalReading(1.4f, status = 4, batteryTempC = 48f) }
        assertEquals(EndStatus.STOPPED_HOT, run(sustained).status)
    }

    @Test
    fun `a sustained run fills its time and is bracketed by one-token probes`() {
        run(sustained)
        val trials = sink.trials
        assertEquals("probe-start", trials.first().id)
        assertEquals("probe-end", trials.last().id)
        val loop = trials.drop(1).dropLast(1)
        // Each iteration takes 800 + 64 * 100 ms = 7.2 s, so nine of them cross 60 s.
        assertEquals(9, loop.size)
        assertTrue(loop.all { it.pair == null && it.requestedTokens == 64 })
        assertTrue("a sustained run must not cool down", sink.events.none { it.kind == "cooldown" })
    }

    @Test
    fun `baseline pairs are separated by a cooldown`() {
        run(small)
        assertEquals(3, sink.events.count { it.kind == "cooldown" })
    }

    @Test
    fun `cancelling still unloads the model and closes the file`() {
        runBlocking {
            val job = launch { coordinator().run(small, model, header) }
            engine.beforeGeneration = { if (it == 4) job.cancel(CancellationException("user")) }
            job.join()
        }
        assertEquals(1, engine.unloads)
        assertEquals(EndStatus.CANCELLED, sink.end.status)
    }

    @Test
    fun `a finished stream is allowed to close by itself, so no stray cancel reaches the next one`() {
        run(small)
        assertEquals(engine.prompts.size, engine.cleanFinishes)
    }

    @Test
    fun `first text time is recorded relative to the request`() {
        run(small)
        val long = sink.trials.first { it.requestedTokens == 128 }
        assertEquals(1_200_000_000L, long.firstTextNanos)
        assertNull("no reasoning model here", sink.trials.firstOrNull { it.firstAnswerNanos != it.firstTextNanos })
    }

    @Test
    fun `progress reaches the last step and never goes backwards`() {
        run(small)
        val steps = states.filterIsInstance<RunState.Measuring>().map { it.step }
        assertEquals(steps.sorted(), steps)
        assertEquals(8, steps.last())
        assertEquals(8, states.filterIsInstance<RunState.Measuring>().last().totalSteps)
        assertNotEquals(0, steps.size)
    }
}
