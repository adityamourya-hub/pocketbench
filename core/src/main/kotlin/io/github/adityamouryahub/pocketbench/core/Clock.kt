package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.delay

/** One monotonic clock for trials, samples and waits, so their timestamps line up. */
interface Clock {
    fun nanos(): Long

    suspend fun sleep(ms: Long)

    object System : Clock {
        override fun nanos(): Long = java.lang.System.nanoTime()

        override suspend fun sleep(ms: Long) = delay(ms)
    }
}
