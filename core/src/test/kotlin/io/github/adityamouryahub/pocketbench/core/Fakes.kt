package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.yield

/** Time moves only when a test or the fake engine moves it. */
class FakeClock : Clock {
    var now = 0L
        private set

    fun advanceMs(ms: Double) {
        now += (ms * 1e6).toLong()
    }

    override fun nanos(): Long = now

    override suspend fun sleep(ms: Long) {
        advanceMs(ms.toDouble())
        yield()
    }
}

/** Behaves like the RunAnywhere llama.cpp loop, with costs the test knows in advance. */
class FakeEngine(
    private val clock: FakeClock,
    var prefillMs: Double = 800.0,
    var stepMs: Double = 100.0,
    override val tailSteps: Int = 0,
    private val cachedTokens: Int? = null,
) : InferenceEngine {
    val prompts = mutableListOf<String>()
    var loads = 0
    var cleanFinishes = 0
    var unloads = 0
    var loadError: Throwable? = null
    var countProblem: String? = null
    var reportedShort = 0

    /** Per-generation overrides, keyed by zero-based generation number. */
    var hangAt: Set<Int> = emptySet()
    var failAt: Set<Int> = emptySet()
    var stopEarlyAt: Map<Int, Int> = emptyMap()
    var beforeGeneration: (Int) -> Unit = {}
    var afterGeneration: (Int) -> Unit = {}

    override suspend fun identify(model: ModelSpec) = ModelIdentity(sha256 = "ab".repeat(32), sizeBytes = 1_000)

    override suspend fun load(model: ModelSpec, contextLength: Int): LoadOutcome {
        loadError?.let { throw it }
        loads++
        clock.advanceMs(2_000.0)
        return LoadOutcome(backend = "fake", firstInProcess = loads == 1)
    }

    override fun generate(request: GenRequest): Flow<EngineEvent> =
        flow {
            val number = prompts.size
            prompts += request.prompt
            beforeGeneration(number)
            if (number in hangAt) awaitCancellation()
            if (number in failAt) {
                emit(EngineEvent.Failed(clock.nanos(), "engine_error"))
                return@flow
            }
            val tokens = stopEarlyAt[number] ?: request.maxOutputTokens
            clock.advanceMs(prefillMs)
            repeat(tokens) { index ->
                clock.advanceMs(stepMs)
                if (index >= 3 || index == tokens - 1) emit(EngineEvent.Text(clock.nanos(), chars = 4))
            }
            clock.advanceMs(stepMs * tailSteps)
            val input = request.prompt.split(" ").size
            afterGeneration(number)
            emit(EngineEvent.Done(clock.nanos(), Usage(input, cachedTokens = cachedTokens, outputTokens = tokens, reportedTokens = tokens - reportedShort, sdkTokensPerSecond = 1000 / stepMs, countProblem = countProblem)))
            // The SDK treats a collector that leaves early as a request to cancel.
            repeat(3) { yield() }
            cleanFinishes++
        }

    override suspend fun unload() {
        unloads++
    }
}

class FakeThermal(var reading: ThermalReading = ThermalReading(headroom = 0.4f, status = 0, batteryTempC = 30f)) : ThermalSource {
    var script: Iterator<ThermalReading>? = null

    override fun read(): ThermalReading = script?.takeIf { it.hasNext() }?.next() ?: reading
}

class MemorySink : RecordSink {
    val records = mutableListOf<Record>()

    @Synchronized
    override fun append(record: Record) {
        records += record
    }

    val trials get() = records.filterIsInstance<Record.Trial>()
    val events get() = records.filterIsInstance<Record.Event>()
    val end get() = records.last() as Record.End
}
