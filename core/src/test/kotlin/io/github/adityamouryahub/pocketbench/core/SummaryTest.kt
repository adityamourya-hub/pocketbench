package io.github.adityamouryahub.pocketbench.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SummaryTest {
    private fun trial(pair: String?, requested: Int, wallMs: Long, valid: Boolean = true, sdk: Double? = null, start: Long = 0) =
        Record.Trial(
            id = "$pair-$requested", pair = pair, startNanos = start * 1_000_000, requestedTokens = requested,
            inputTokens = 100, cachedTokens = 0, outputTokens = requested, reportedTokens = requested, countExact = true, wallNanos = wallMs * 1_000_000,
            firstTextNanos = null, firstAnswerNanos = null, sdkTokensPerSecond = sdk, sdkTtftMs = null,
            valid = valid, reason = if (valid) null else "short_output",
        )

    @Test
    fun `reports the median and range per prompt size, from valid pairs only`() {
        val records =
            listOf(
                trial("p64-1", 1, 600), trial("p64-1", 101, 10_600, sdk = 10.0),
                trial("p64-2", 1, 600), trial("p64-2", 101, 5_600, sdk = 20.0),
                trial("p64-3", 1, 600), trial("p64-3", 101, 4_600, sdk = 25.0),
                trial("p64-4", 1, 600), trial("p64-4", 101, 1_600, valid = false, sdk = 90.0),
            )
        val row = Summary.of(records).baseline.single()
        assertEquals("p64", row.label)
        assertEquals(3, row.pairs)
        assertEquals(20.0, row.decodeMedian, 1e-6)
        assertEquals(10.0, row.decodeMin, 1e-6)
        assertEquals(25.0, row.decodeMax, 1e-6)
    }

    @Test
    fun `rows stay in size order when an early pair is excluded`() {
        val records =
            listOf(
                trial("p64-1", 1, 600), trial("p64-1", 101, 10_600, sdk = 10.0, valid = false),
                trial("p1024-1", 1, 600), trial("p1024-1", 101, 10_600, sdk = 10.0),
                trial("p256-1", 1, 600), trial("p256-1", 101, 10_600, sdk = 10.0),
                trial("p64-2", 1, 600), trial("p64-2", 101, 10_600, sdk = 10.0),
            )
        assertEquals(listOf("p64", "p256", "p1024"), Summary.of(records).baseline.map { it.label })
    }

    @Test
    fun `retention compares the last two minutes with the first two`() {
        // 100 s per iteration for 10 minutes, slowing from 20 to 10 tok/s after the third.
        val records =
            (0 until 6).map { trial(null, 256, 100_000, sdk = if (it < 3) 20.0 else 10.0, start = it * 100_000L).copy(id = "loop-$it") }
        assertEquals(0.5, Summary.of(records).retention!!, 1e-9)
    }

    @Test
    fun `a run too short for two separate windows has no retention figure`() {
        val records = (0 until 2).map { trial(null, 256, 100_000, sdk = 20.0, start = it * 100_000L).copy(id = "loop-$it") }
        assertNull(Summary.of(records).retention)
    }

    @Test
    fun `peak memory is the largest sample`() {
        val records = listOf(Record.Sample(1, 100, 60, 40), Record.Sample(2, 900, 700, 200), Record.Sample(3, 300, 200, 100))
        assertEquals(900L, Summary.of(records).peakMemory?.residentKb)
        assertNull(Summary.of(emptyList()).peakMemory)
    }
}
