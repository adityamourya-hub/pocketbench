package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.flow.Flow

data class ModelSpec(
    val id: String,
    val name: String,
    val fileName: String,
    val quantization: String,
)

data class GenRequest(val prompt: String, val maxOutputTokens: Int)

/** Token accounting and timings as reported by the engine itself. */
data class Usage(
    val inputTokens: Int,
    /** Null when the engine does not report its prompt cache. */
    val cachedTokens: Int?,
    val outputTokens: Int,
    /** What the engine itself reported, when that differs from what is believed. */
    val reportedTokens: Int = outputTokens,
    /** Tokens per second from the first text to the last, as measured inside the engine. */
    val sdkTokensPerSecond: Double? = null,
    val sdkTtftMs: Long? = null,
    /** False when the model stopped early and the engine's count is known to be a little off. */
    val countExact: Boolean = true,
    /** True when the engine guessed its counts, which makes its rate a guess as well. */
    val countsEstimated: Boolean = false,
)

/** What was actually tested. Two files can share a name and a quantization label and still differ. */
data class ModelIdentity(val sha256: String?, val sizeBytes: Long?)

data class LoadOutcome(
    val backend: String,
    /** Later loads in the same process find warm caches and are not comparable with the first. */
    val firstInProcess: Boolean,
)

/** Every event carries the time it reached the app, from the same clock the samplers use. */
sealed interface EngineEvent {
    val atNanos: Long

    data class Text(override val atNanos: Long, val chars: Int, val reasoning: Boolean = false) : EngineEvent

    data class Done(override val atNanos: Long, val usage: Usage) : EngineEvent

    data class Failed(override val atNanos: Long, val code: String) : EngineEvent
}

/** The seam between the profiler and whatever runs the model. */
interface InferenceEngine {
    /**
     * Decode steps the engine runs after the last token, before it reports completion. This is a fact
     * about one engine version. It has to be checked in the source on every upgrade.
     */
    val tailSteps: Int

    /** Hashes the model file. Kept apart from [load] so that it is never part of the load time. */
    suspend fun identify(model: ModelSpec): ModelIdentity

    /** Makes the model resident. Throws when it cannot be loaded. */
    suspend fun load(model: ModelSpec, contextLength: Int): LoadOutcome

    /** Greedy generation. Cancelling the collector must stop the engine. */
    fun generate(request: GenRequest): Flow<EngineEvent>

    suspend fun unload()
}
