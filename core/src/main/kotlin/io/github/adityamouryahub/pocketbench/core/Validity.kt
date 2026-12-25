package io.github.adityamouryahub.pocketbench.core

/** The only place that decides whether a trial may count towards a result. */
object Validity {
    /**
     * Every chat template opens with the same few tokens, and those legitimately stay cached.
     * Anything beyond this means part of the prompt itself was reused.
     */
    const val MAX_CACHED_TOKENS = 64

    /**
     * Null when the trial is valid, otherwise a stable reason code. A pair is evaluated by its token
     * counts, so they have to be exact. A sustained iteration only uses the engine's own rate.
     */
    fun reasonToReject(
        requestedTokens: Int,
        usage: Usage?,
        failure: String?,
        leftForeground: Boolean,
        needsExactCount: Boolean,
    ): String? =
        when {
            leftForeground -> "left_foreground"
            failure != null -> failure
            usage == null -> "no_result"
            usage.outputTokens < (requestedTokens + 1) / 2 -> "short_output"
            needsExactCount && usage.countProblem != null -> usage.countProblem
            (usage.cachedTokens ?: 0) > MAX_CACHED_TOKENS -> "prompt_cached"
            else -> null
        }
}
