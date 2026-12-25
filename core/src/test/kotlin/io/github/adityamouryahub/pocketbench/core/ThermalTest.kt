package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalTest {
    private val clock = FakeClock()

    @Test
    fun `headroom is never polled faster than Android allows`() {
        var calls = 0
        val headroom = HeadroomGate(clock) { calls++; 0.5f }
        repeat(100) {
            headroom.read()
            clock.advanceMs(500.0)
        }
        assertEquals(5, calls)
    }

    @Test
    fun `a first reading of NaN or zero means the phone does not support it`() {
        for (first in listOf(Float.NaN, 0f)) {
            var next = first
            val headroom = HeadroomGate(clock) { next }
            assertNull(headroom.read())
            next = 0.5f
            clock.advanceMs(60_000.0)
            assertNull("unsupported must stay unsupported", headroom.read())
            assertFalse(headroom.supported)
        }
    }

    @Test
    fun `a later NaN is a gap, not a zero`() {
        var next = 0.5f
        val headroom = HeadroomGate(clock) { next }
        assertEquals(0.5f, headroom.read())
        next = Float.NaN
        clock.advanceMs(10_000.0)
        assertNull(headroom.read())
        next = 0.6f
        clock.advanceMs(10_000.0)
        assertEquals(0.6f, headroom.read())
        assertTrue(headroom.supported)
    }

    private fun cool(baseline: ThermalReading, vararg script: ThermalReading, rest: ThermalReading = script.last()): CooldownOutcome {
        val source = FakeThermal(rest).apply { this.script = script.iterator() }
        return runBlocking { Cooldown(source, clock).await(baseline) }
    }

    private fun at(headroom: Float?, battery: Float? = null) = ThermalReading(headroom, 0, battery)

    @Test
    fun `waits until headroom is back near where it started`() {
        val outcome = cool(at(0.40f), at(0.70f), at(0.55f), at(0.44f))
        assertEquals(CooldownOutcome(waitedMs = 20_000, met = true, basis = "headroom"), outcome)
    }

    @Test
    fun `gives up after three minutes and says so`() {
        val outcome = cool(at(0.40f), at(0.90f))
        assertEquals(CooldownOutcome(waitedMs = 180_000, met = false, basis = "headroom"), outcome)
    }

    @Test
    fun `falls back to battery temperature without headroom support`() {
        val outcome = cool(at(null, 30f), at(null, 33f), at(null, 30.5f))
        assertEquals(CooldownOutcome(waitedMs = 10_000, met = true, basis = "battery"), outcome)
    }

    @Test
    fun `with no thermal data it pauses once and admits it verified nothing`() {
        val outcome = cool(at(null), at(null))
        assertEquals(CooldownOutcome(waitedMs = 10_000, met = false, basis = "fixed_pause"), outcome)
    }
}
