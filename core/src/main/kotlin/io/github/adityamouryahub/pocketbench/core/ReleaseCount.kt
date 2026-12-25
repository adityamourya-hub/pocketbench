package io.github.adityamouryahub.pocketbench.core

/**
 * Recovers the token count from an engine that counts how often it released text.
 *
 * RunAnywhere 0.20.27 withholds text until more than 13 bytes are waiting, then releases it token by
 * token. The first few tokens share one release, so its "output tokens" come out a little low: 252 to
 * 255 where 256 were decoded. Used as they are, they would make short generations look slower.
 */
object ReleaseCount {
    /**
     * More tokens than ordinary text ever packs into the withheld bytes. A model that happened to stop
     * by itself this close to the limit would be miscounted, by at most this many tokens.
     */
    private const val MAX_HELD_TOKENS = 8

    /** The number of tokens decoded, or null when the model stopped early and it cannot be known. */
    fun tokens(requested: Int, releases: Int): Int? =
        when {
            releases == 0 -> 0
            releases in (requested - MAX_HELD_TOKENS)..requested -> requested
            else -> null
        }
}
