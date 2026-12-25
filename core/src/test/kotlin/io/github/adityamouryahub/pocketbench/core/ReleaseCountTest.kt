package io.github.adityamouryahub.pocketbench.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class ReleaseCountTest {
    @Test
    fun `a few releases short of the limit means the limit was reached`() {
        // Seen on a device with RunAnywhere 0.20.27: 30 reported for 32, and 252 to 255 for 256.
        assertEquals(32, ReleaseCount.tokens(requested = 32, releases = 30))
        for (releases in 252..256) assertEquals(256, ReleaseCount.tokens(256, releases))
    }

    @Test
    fun `a model that stopped early produced an unknown number of tokens`() = assertNull(ReleaseCount.tokens(128, 100))

    @Test
    fun `one token is one release`() = assertEquals(1, ReleaseCount.tokens(1, 1))

    @Test
    fun `no text at all is never taken for a token`() = assertEquals(0, ReleaseCount.tokens(1, 0))

    @Test
    fun `covers every ordinary way that text can be held back`() {
        val random = Random(5)
        repeat(2_000) {
            var held = 0
            var releases = 0
            repeat(128) {
                held += random.nextInt(2, 8)
                if (held > 13) {
                    releases++
                    held = 13
                }
            }
            releases++ // whatever is still held is released at the end
            assertEquals(128, ReleaseCount.tokens(128, releases))
        }
    }
}
