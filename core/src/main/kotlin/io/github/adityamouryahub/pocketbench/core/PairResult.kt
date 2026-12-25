package io.github.adityamouryahub.pocketbench.core

/**
 * What one pair of trials says: a one-token generation and a long one with the same prompt size.
 *
 * Decode speed is the engine's rate over the long half. It spans only decoding, so a prefill that took
 * a little longer this time cannot disturb it. Prefill is what remains of the short half once its own
 * decoding is taken off. [pairedTokensPerSecond] gets decode speed a second way, from the difference of
 * the halves, purely to check the first.
 *
 * `pocketbench/stats.py` implements the same rules. Both are held to `schema/vectors/pair.json`.
 */
data class PairResult(
    val decodeTokensPerSecond: Double,
    /** Null when timing noise exceeded the prefill cost itself. */
    val prefillMs: Double?,
    val prefillTokensPerSecond: Double?,
    /** Null when the exact token count is unknown or the halves cannot be compared. */
    val pairedTokensPerSecond: Double?,
) {
    companion object {
        fun of(short: Record.Trial, long: Record.Trial, tailSteps: Int): PairResult? {
            val rate = long.sdkTokensPerSecond ?: return null
            val first = short.toGeneration()
            val decodingMs = (first.outputTokens + tailSteps) * 1e3 / rate
            val prefillMs = (first.wallNanos / 1e6 - decodingMs).takeIf { it > 0 }
            val paired =
                if (short.countExact && long.countExact) TwoPoint.estimate(first, long.toGeneration(), tailSteps) else null
            return PairResult(
                decodeTokensPerSecond = rate,
                prefillMs = prefillMs,
                prefillTokensPerSecond = prefillMs?.takeIf { first.prefillTokens > 0 }?.let { first.prefillTokens / (it / 1e3) },
                pairedTokensPerSecond = (paired as? TwoPointResult.Estimate)?.decodeTokensPerSecond,
            )
        }
    }
}
