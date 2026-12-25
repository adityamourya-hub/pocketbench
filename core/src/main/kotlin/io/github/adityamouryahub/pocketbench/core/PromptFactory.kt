package io.github.adityamouryahub.pocketbench.core

import kotlin.random.Random

/**
 * Builds prompts that cost the same to evaluate but never match the engine's prompt cache.
 *
 * The engine keeps the last prompt's state and skips whatever prefix the next prompt shares with it.
 * A repeated prompt would therefore look almost free from the second trial on. Each prompt here opens
 * with a marker that is unique within the session. The rest of the text is identical for a given size.
 *
 * Common short words are used because most tokenizers map each to a single token, which keeps the
 * token count close to the word count. The real count always comes from the engine.
 */
class PromptFactory(sessionSeed: Long) {
    private val offset = Random(sessionSeed).nextInt(MARKER_SPACE)

    fun create(targetTokens: Int, index: Int): String {
        val bodyWords = targetTokens - MARKER_WORDS - INSTRUCTION.size
        require(bodyWords >= 0) { "A prompt needs at least ${MARKER_WORDS + INSTRUCTION.size} tokens" }
        require(index in 0 until MARKER_SPACE) { "Prompt index out of range: $index" }
        val body = List(bodyWords) { WORDS[(it * BODY_STRIDE + it / WORDS.size) % WORDS.size] }
        return (marker(index) + body + INSTRUCTION).joinToString(" ")
    }

    /** Multiplying by an odd number is a bijection modulo a power of two, so markers never repeat. */
    private fun marker(index: Int): List<String> {
        var code = ((index.toLong() * MARKER_STRIDE + offset) % MARKER_SPACE).toInt()
        return List(MARKER_WORDS) {
            val word = WORDS[code % WORDS.size]
            code /= WORDS.size
            word
        }
    }

    companion object {
        const val MARKER_WORDS = 4
        private const val MARKER_SPACE = 64 * 64 * 64 * 64
        private const val MARKER_STRIDE = 10_368_889L
        private const val BODY_STRIDE = 27

        private val INSTRUCTION =
            ("Write a very long and detailed story that uses the words above. " +
                "Describe every scene fully. Do not stop early.").split(" ")

        private val WORDS =
            (
                "river stone light green house water night paper glass bread " +
                    "north field cloud table music horse train winter garden summer " +
                    "silver letter window bridge market forest island doctor teacher captain " +
                    "gold road ship wind fire snow rain tree bird fish " +
                    "king door hand book room wall hill lake star moon " +
                    "salt milk corn rice seed leaf root rock sand gate " +
                    "farm town coat ring"
            ).split(" ").also { check(it.size == 64 && it.toSet().size == 64) }
    }
}
