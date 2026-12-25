package io.github.adityamouryahub.pocketbench.core

/** The only place that decides whether a trial may count towards a result. */
object Validity {
    /**
     * Every chat template opens with the same few tokens, and those legitimately stay cached.
     * Anything beyond this means part of the prompt itself was reused.
     */
    const val MAX_CACHED_TOKENS = 64

    /** Null when the trial is valid, otherwise a stable reason code. */
    fun reasonToReject(
        requestedTokens: Int,
        usage: Usage?,
        failure: String?,
        leftForeground: Boolean,
    ): String? =
        when {
            leftForeground -> "left_foreground"
            failure != null -> failure
            usage == null -> "no_result"
            usage.outputTokens < (requestedTokens + 1) / 2 -> "short_output"
            usage.countsEstimated -> "estimated_counts"
            requestedTokens > 1 && usage.sdkTokensPerSecond == null -> "no_rate"
            (usage.cachedTokens ?: 0) > MAX_CACHED_TOKENS -> "prompt_cached"
            else -> null
        }
}
