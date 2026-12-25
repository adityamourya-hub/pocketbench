package io.github.adityamouryahub.pocketbench.core

/**
 * A fixed, versioned recipe. Raise [version] on any change that could move a result: sessions are
 * only comparable when id and version both match.
 */
sealed interface TestPlan {
    val id: String
    val version: Int
    val contextLength: Int

    /** Pairs of one-token and [outputTokens]-token generations, cooled down in between. */
    data class Baseline(
        override val id: String,
        val promptTokens: List<Int>,
        val outputTokens: Int,
        val repeats: Int,
        override val version: Int = 1,
        override val contextLength: Int = 4096,
    ) : TestPlan

    /** One size back to back for [durationMs], with no pauses, to expose throttling. */
    data class Sustained(
        override val id: String,
        val promptTokens: Int,
        val outputTokens: Int,
        val durationMs: Long,
        override val version: Int = 1,
        override val contextLength: Int = 4096,
    ) : TestPlan

    companion object {
        val BASELINE = Baseline("baseline", promptTokens = listOf(64, 256, 1024), outputTokens = 128, repeats = 5)
        val SUSTAINED = Sustained("sustained", promptTokens = 256, outputTokens = 256, durationMs = 600_000)

        /** Checks that the app, engine and tooling work together. Too short for real conclusions. */
        val SMOKE = Baseline("smoke", promptTokens = listOf(64), outputTokens = 32, repeats = 2, contextLength = 2048)

        val ALL: List<TestPlan> = listOf(BASELINE, SUSTAINED, SMOKE)

        fun byId(id: String): TestPlan? = ALL.firstOrNull { it.id == id }
    }
}
