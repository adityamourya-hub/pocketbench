package io.github.adityamouryahub.pocketbench.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptFactoryTest {
    private fun String.words() = split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun `no two prompts in a session share their opening words`() {
        val prompts = PromptFactory(sessionSeed = 42)
        val openings = (0 until 5_000).map { prompts.create(64, it).words().take(PromptFactory.MARKER_WORDS) }
        assertEquals(openings.size, openings.toSet().size)
    }

    @Test
    fun `prompts of one size differ only in the marker, so their prefill cost matches`() {
        val prompts = PromptFactory(sessionSeed = 42)
        val a = prompts.create(256, 1).words()
        val b = prompts.create(256, 2).words()
        assertEquals(a.size, b.size)
        assertEquals(a.drop(PromptFactory.MARKER_WORDS), b.drop(PromptFactory.MARKER_WORDS))
        assertNotEquals(a.take(PromptFactory.MARKER_WORDS), b.take(PromptFactory.MARKER_WORDS))
    }

    @Test
    fun `different sessions open differently, so a cached session cannot leak into the next`() {
        assertNotEquals(PromptFactory(1).create(64, 0), PromptFactory(2).create(64, 0))
    }

    @Test
    fun `word count tracks the requested size`() {
        for (target in listOf(64, 256, 1024)) {
            assertEquals(target, PromptFactory(3).create(target, 0).words().size)
        }
    }

    @Test
    fun `a target too small for the instruction is refused`() {
        val error = runCatching { PromptFactory(3).create(8, 0) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
