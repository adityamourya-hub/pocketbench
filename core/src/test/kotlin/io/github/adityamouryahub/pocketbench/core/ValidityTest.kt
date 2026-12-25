package io.github.adityamouryahub.pocketbench.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ValidityTest {
    private val good = Usage(inputTokens = 256, cachedTokens = 14, outputTokens = 128)

    private fun check(
        usage: Usage? = good,
        requested: Int = 128,
        failure: String? = null,
        leftForeground: Boolean = false,
        needsExactCount: Boolean = true,
    ) = Validity.reasonToReject(requested, usage, failure, leftForeground, needsExactCount)

    @Test fun `a full uninterrupted trial is valid`() = assertNull(check())

    @Test fun `exactly half the requested tokens is still valid`() = assertNull(check(good.copy(outputTokens = 64)))

    @Test fun `fewer than half the requested tokens is rejected`() =
        assertEquals("short_output", check(good.copy(outputTokens = 63)))

    @Test fun `a one-token probe needs its one token`() {
        assertNull(check(good.copy(outputTokens = 1), requested = 1))
        assertEquals("short_output", check(good.copy(outputTokens = 0), requested = 1))
    }

    @Test fun `the chat template may be cached`() = assertNull(check(good.copy(cachedTokens = Validity.MAX_CACHED_TOKENS)))

    @Test fun `an engine that does not report its cache is not held against the trial`() =
        assertNull(check(good.copy(cachedTokens = null)))

    @Test fun `a cached prompt is rejected`() =
        assertEquals("prompt_cached", check(good.copy(cachedTokens = Validity.MAX_CACHED_TOKENS + 1)))

    @Test fun `a count that cannot be trusted is rejected with its reason`() =
        assertEquals("uncertain_count", check(good.copy(countProblem = "uncertain_count")))

    @Test fun `trials that do not depend on the count survive without one`() =
        assertNull(check(good.copy(countProblem = "uncertain_count"), needsExactCount = false))

    @Test fun `leaving the app outranks other reasons, because it explains them`() =
        assertEquals("left_foreground", check(good.copy(outputTokens = 3), leftForeground = true))

    @Test fun `an engine failure is reported as such`() = assertEquals("hang", check(usage = null, failure = "hang"))

    @Test fun `a stream that ends without a result is rejected`() = assertEquals("no_result", check(usage = null))
}
