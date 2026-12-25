package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

data class RunLimits(
    val loadTimeoutMs: Long = 120_000,
    /** Longest silence tolerated from the engine. Prefill of a long prompt is silent too. */
    val eventTimeoutMs: Long = 60_000,
    val samplePeriodMs: Long = 500,
    val maxConsecutiveFailures: Int = 3,
)

sealed interface RunState {
    data class Preparing(val step: String) : RunState

    data class Measuring(
        val step: Int,
        val totalSteps: Int,
        val label: String,
        val lastTokensPerSecond: Double?,
    ) : RunState

    data object CoolingDown : RunState

    data object Paused : RunState

    data class Finished(val end: Record.End) : RunState
}

/**
 * Owns one run from load to unload. It does one thing at a time, writes every fact to [sink] as it
 * happens, and never retries a trial: a retry would hide the instability a profiler should expose.
 */
class RunCoordinator(
    private val engine: InferenceEngine,
    private val sink: RecordSink,
    private val clock: Clock,
    private val thermal: ThermalSource,
    private val sampler: () -> Record.Sample,
    private val foreground: ForegroundTracker,
    private val limits: RunLimits = RunLimits(),
    private val samplerContext: CoroutineContext = EmptyCoroutineContext,
    private val onState: (RunState) -> Unit = {},
) {
    /** Ends the run early with a status. Not an error: the end record explains it. */
    private class Stop(val status: EndStatus, val detail: String? = null) : Exception(detail)

    private lateinit var prompts: PromptFactory
    private var promptIndex = 0
    private var valid = 0
    private var invalid = 0
    private var consecutiveFailures = 0
    private var reloaded = false
    private var lastTokensPerSecond: Double? = null

    /** Runs once per instance. Rethrows cancellation after the file is closed properly. */
    suspend fun run(plan: TestPlan, model: ModelSpec, header: Record.Header): Record.End {
        prompts = PromptFactory(header.sessionId.hashCode().toLong())
        sink.append(header)
        var end = Record.End(0, EndStatus.FAILED, 0, 0)
        coroutineScope {
            sink.append(sampler())
            val sampling =
                launch(samplerContext) {
                    while (true) {
                        delay(limits.samplePeriodMs)
                        sink.append(sampler())
                    }
                }
            var status = EndStatus.COMPLETED
            var detail: String? = null
            try {
                execute(plan, model)
            } catch (stop: Stop) {
                status = stop.status
                detail = stop.detail
            } catch (cancelled: CancellationException) {
                status = EndStatus.CANCELLED
                throw cancelled
            } catch (error: Exception) {
                status = EndStatus.FAILED
                detail = error.message ?: error.javaClass.simpleName
            } finally {
                withContext(NonCancellable) {
                    runCatching { engine.unload() }
                    sampling.cancelAndJoin()
                    end = Record.End(clock.nanos(), status, valid, invalid, detail)
                    sink.append(end)
                    onState(RunState.Finished(end))
                }
            }
        }
        return end
    }

    private suspend fun execute(plan: TestPlan, model: ModelSpec) {
        val coolStart = thermal.read()
        onState(RunState.Preparing("Checking the model file"))
        val identity = engine.identify(model)
        onState(RunState.Preparing("Loading the model"))
        val loadStart = clock.nanos()
        val outcome = load(model, plan.contextLength)
        val loadNanos = clock.nanos() - loadStart
        sink.append(
            Record.Model(
                atNanos = clock.nanos(), id = model.id, name = model.name, file = model.fileName,
                quantization = model.quantization, sha256 = identity.sha256, sizeBytes = identity.sizeBytes,
                contextLength = plan.contextLength, backend = outcome.backend, tailSteps = engine.tailSteps,
                loadNanos = loadNanos, firstLoad = outcome.firstInProcess,
            ),
        )
        warmUp()
        when (plan) {
            is TestPlan.Baseline -> baseline(plan, model, coolStart)
            is TestPlan.Sustained -> sustained(plan, model)
        }
    }

    private suspend fun load(model: ModelSpec, contextLength: Int): LoadOutcome =
        try {
            withTimeoutOrNull(limits.loadTimeoutMs) { engine.load(model, contextLength) }
                ?: throw Stop(EndStatus.LOAD_FAILED, "No answer within ${limits.loadTimeoutMs / 1000} s")
        } catch (stop: Stop) {
            throw stop
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw Stop(EndStatus.LOAD_FAILED, error.message ?: error.javaClass.simpleName)
        }

    /** The first generation pays for cold caches. It is run, noted and thrown away. */
    private suspend fun warmUp() {
        onState(RunState.Preparing("Warming up"))
        generate(GenRequest(nextPrompt(WARMUP_TOKENS), WARMUP_TOKENS))
        sink.append(Record.Event(clock.nanos(), kind = "warmup"))
    }

    private suspend fun baseline(plan: TestPlan.Baseline, model: ModelSpec, coolStart: ThermalReading) {
        val total = plan.promptTokens.size * plan.repeats * 2
        var step = 0
        for (repeat in 1..plan.repeats) {
            for (size in plan.promptTokens) {
                stopIfHot(ThermalReading.SEVERE)
                if (step > 0) coolDown(coolStart)
                val pair = "p$size-$repeat"
                val label = "$size-token prompt, repeat $repeat of ${plan.repeats}"
                onState(RunState.Measuring(step + 1, total, label, lastTokensPerSecond))
                val short = trial("$pair-short", pair, size, 1, model, plan.contextLength)
                step++
                // Without its short half the pair cannot be evaluated, so do not spend heat on it.
                if (short) {
                    onState(RunState.Measuring(step + 1, total, label, lastTokensPerSecond))
                    trial("$pair-long", pair, size, plan.outputTokens, model, plan.contextLength)
                }
                step++
            }
        }
    }

    private suspend fun sustained(plan: TestPlan.Sustained, model: ModelSpec) {
        val totalSeconds = (plan.durationMs / 1000).toInt()
        trial("probe-start", null, plan.promptTokens, 1, model, plan.contextLength)
        val start = clock.nanos()
        var iteration = 0
        while (true) {
            val elapsedMs = (clock.nanos() - start) / 1_000_000
            if (elapsedMs >= plan.durationMs) break
            stopIfHot(ThermalReading.CRITICAL)
            iteration++
            onState(RunState.Measuring((elapsedMs / 1000).toInt(), totalSeconds, "Iteration $iteration", lastTokensPerSecond))
            trial("$LOOP_PREFIX$iteration", null, plan.promptTokens, plan.outputTokens, model, plan.contextLength)
        }
        trial("probe-end", null, plan.promptTokens, 1, model, plan.contextLength)
    }

    /** Runs and records one generation. Returns whether it is valid. */
    private suspend fun trial(
        id: String,
        pair: String?,
        promptTokens: Int,
        outputTokens: Int,
        model: ModelSpec,
        contextLength: Int,
    ): Boolean {
        awaitForeground()
        val interruptionsBefore = foreground.interruptions
        val request = GenRequest(nextPrompt(promptTokens), outputTokens)
        val observed = generate(request)
        val left = foreground.interruptions != interruptionsBefore || !foreground.isForeground.value
        val reason = Validity.reasonToReject(outputTokens, observed.usage, observed.failure, left)
        sink.append(
            Record.Trial(
                id = id, pair = pair, startNanos = observed.startNanos, requestedTokens = outputTokens,
                inputTokens = observed.usage?.inputTokens, cachedTokens = observed.usage?.cachedTokens,
                outputTokens = observed.usage?.outputTokens, reportedTokens = observed.usage?.reportedTokens,
                countExact = observed.usage?.countExact ?: false, wallNanos = observed.wallNanos,
                firstTextNanos = observed.firstTextNanos, firstAnswerNanos = observed.firstAnswerNanos,
                sdkTokensPerSecond = observed.usage?.sdkTokensPerSecond, sdkTtftMs = observed.usage?.sdkTtftMs,
                valid = reason == null, reason = reason,
            ),
        )
        if (reason == null) valid++ else invalid++
        if (reason == null && outputTokens > 1) lastTokensPerSecond = observed.usage?.sdkTokensPerSecond
        afterFailure(observed, model, contextLength)
        return reason == null
    }

    private suspend fun afterFailure(observed: Observation, model: ModelSpec, contextLength: Int) {
        if (observed.failure == null) {
            consecutiveFailures = 0
            return
        }
        if (observed.failure == HANG) {
            if (reloaded) throw Stop(EndStatus.ENGINE_HUNG, "The engine stopped responding twice")
            reloaded = true
            onState(RunState.Preparing("Reloading after a hang"))
            engine.unload()
            load(model, contextLength)
            sink.append(Record.Event(clock.nanos(), kind = "reload"))
            warmUp()
            return
        }
        consecutiveFailures++
        if (consecutiveFailures >= limits.maxConsecutiveFailures) {
            throw Stop(EndStatus.FAILED, "$consecutiveFailures generations in a row failed: ${observed.failure}")
        }
    }

    private class Observation(
        val startNanos: Long,
        val wallNanos: Long,
        val firstTextNanos: Long?,
        val firstAnswerNanos: Long?,
        val usage: Usage?,
        val failure: String?,
    )

    /**
     * Collects outside the caller's job on purpose. A native call that ignores cancellation would
     * otherwise keep this function from ever returning, and a hang could not be reported.
     */
    private suspend fun generate(request: GenRequest): Observation {
        val events = Channel<EngineEvent>(Channel.UNLIMITED)
        val scope = CoroutineScope(currentCoroutineContext().minusKey(Job) + Job())
        val start = clock.nanos()
        var firstText: Long? = null
        var firstAnswer: Long? = null
        val collecting =
            scope.launch {
                try {
                    engine.generate(request).collect { events.send(it) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    events.send(EngineEvent.Failed(clock.nanos(), error.javaClass.simpleName))
                } finally {
                    events.close()
                }
            }

        fun observation(at: Long, usage: Usage?, failure: String?) =
            Observation(start, at - start, firstText, firstAnswer, usage, failure)

        var finished = false
        try {
            while (true) {
                val received =
                    withTimeoutOrNull(limits.eventTimeoutMs) { events.receiveCatching() }
                        ?: return observation(clock.nanos(), null, HANG)
                when (val event = received.getOrNull() ?: return observation(clock.nanos(), null, null)) {
                    is EngineEvent.Text -> {
                        if (firstText == null) firstText = event.atNanos - start
                        if (firstAnswer == null && !event.reasoning) firstAnswer = event.atNanos - start
                    }
                    is EngineEvent.Done -> {
                        finished = true
                        return observation(event.atNanos, event.usage, null)
                    }
                    is EngineEvent.Failed -> {
                        finished = true
                        return observation(event.atNanos, null, event.code)
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                // Leaving a finished stream early would make the SDK send a cancel, which could
                // land on the next generation. Let it close by itself first.
                if (finished) withTimeoutOrNull(CANCEL_GRACE_MS) { collecting.join() }
                scope.coroutineContext[Job]?.cancel()
                withTimeoutOrNull(CANCEL_GRACE_MS) { collecting.join() }
            }
        }
    }

    private suspend fun awaitForeground() {
        if (foreground.isForeground.value) return
        onState(RunState.Paused)
        foreground.isForeground.first { it }
    }

    private fun stopIfHot(limit: Int) {
        val status = thermal.read().status
        if (status >= limit) throw Stop(EndStatus.STOPPED_HOT, "Thermal status $status")
    }

    private suspend fun coolDown(coolStart: ThermalReading) {
        onState(RunState.CoolingDown)
        val outcome = Cooldown(thermal, clock).await(coolStart)
        sink.append(Record.Event(clock.nanos(), "cooldown", outcome.waitedMs, outcome.met, outcome.basis))
    }

    private fun nextPrompt(tokens: Int) = prompts.create(tokens, promptIndex++)

    private companion object {
        const val HANG = "hang"
        const val WARMUP_TOKENS = 32
        const val CANCEL_GRACE_MS = 5_000L
    }
}
