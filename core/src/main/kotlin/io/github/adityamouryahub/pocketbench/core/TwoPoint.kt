package io.github.adityamouryahub.pocketbench.core

import kotlin.math.abs
import kotlin.math.max

/** What one generation cost, as seen from outside the engine. */
data class Generation(
    /** Request to terminal event. */
    val wallNanos: Long,
    val inputTokens: Int,
    /** Input tokens the engine reused from its prompt cache. Null when it does not say. */
    val cachedTokens: Int?,
    val outputTokens: Int,
) {
    val prefillTokens: Int get() = inputTokens - (cachedTokens ?: 0)
}

sealed interface TwoPointResult {
    data class Estimate(
        val decodeTokensPerSecond: Double,
        /** Null when timing noise exceeded the prefill cost itself. */
        val prefillMs: Double?,
        val prefillTokensPerSecond: Double?,
    ) : TwoPointResult

    data class Rejected(val reason: String) : TwoPointResult
}

/**
 * Derives decode and prefill speed from two generations of different length.
 *
 * A generation of n tokens costs `prefill + (n + tailSteps) * step`, where the tail is any decoding
 * the engine does after the last token. Subtracting two generations removes the prefill and every
 * fixed cost, so the decode speed does not depend on when text was released to the app.
 *
 * `pocketbench/stats.py` implements the same formula. Both are held to
 * `schema/vectors/two_point.json`.
 */
object TwoPoint {
    fun estimate(short: Generation, long: Generation, tailSteps: Int): TwoPointResult {
        val extraTokens = long.outputTokens - short.outputTokens
        if (extraTokens < 1) return TwoPointResult.Rejected("same_length")

        val allowed = max(MIN_PREFILL_TOLERANCE, (short.prefillTokens * PREFILL_TOLERANCE).toInt())
        if (abs(long.prefillTokens - short.prefillTokens) > allowed) {
            return TwoPointResult.Rejected("prefill_mismatch")
        }

        val extraNanos = long.wallNanos - short.wallNanos
        if (extraNanos <= 0) return TwoPointResult.Rejected("non_positive_difference")

        val stepNanos = extraNanos.toDouble() / extraTokens
        val prefillNanos = short.wallNanos - (short.outputTokens + tailSteps) * stepNanos
        val prefillMs = (prefillNanos / NANOS_PER_MS).takeIf { it > 0 }
        return TwoPointResult.Estimate(
            decodeTokensPerSecond = NANOS_PER_SECOND / stepNanos,
            prefillMs = prefillMs,
            prefillTokensPerSecond =
                prefillMs?.takeIf { short.prefillTokens > 0 }?.let { short.prefillTokens / (it / MS_PER_SECOND) },
        )
    }

    /** Prompts that differ only in their marker can still tokenize a token or two apart. */
    private const val MIN_PREFILL_TOLERANCE = 2
    private const val PREFILL_TOLERANCE = 0.02
    private const val NANOS_PER_MS = 1e6
    private const val NANOS_PER_SECOND = 1e9
    private const val MS_PER_SECOND = 1e3
}
