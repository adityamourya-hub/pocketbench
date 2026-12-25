package io.github.adityamouryahub.pocketbench.core

import kotlin.math.abs

data class ThermalReading(
    /** 0 is cool, 1.0 is the threshold for severe throttling. Null when unsupported or missing. */
    val headroom: Float?,
    /** Android's `PowerManager.THERMAL_STATUS_*`, 0 (none) to 6 (shutdown). */
    val status: Int,
    val batteryTempC: Float?,
) {
    companion object {
        const val SEVERE = 3
        const val CRITICAL = 4
    }
}

fun interface ThermalSource {
    fun read(): ThermalReading
}

/**
 * Wraps `PowerManager.getThermalHeadroom`, which returns NaN when polled more than about once every
 * ten seconds and, on phones that do not support it, returns NaN or 0 from the start.
 */
class HeadroomGate(private val clock: Clock, private val poll: () -> Float) {
    var supported = true
        private set
    private var lastPoll: Long? = null
    private var value: Float? = null

    @Synchronized
    fun read(): Float? {
        if (!supported) return null
        val now = clock.nanos()
        val last = lastPoll
        if (last != null && now - last < MIN_INTERVAL_NANOS) return value
        val raw = poll()
        if (last == null && (raw.isNaN() || raw == 0f)) {
            supported = false
            return null
        }
        lastPoll = now
        value = raw.takeUnless { it.isNaN() }
        return value
    }

    private companion object {
        const val MIN_INTERVAL_NANOS = 10_000_000_000L
    }
}

data class CooldownOutcome(val waitedMs: Long, val met: Boolean, val basis: String)

/** Waits for the phone to return to roughly the temperature it had when the run began. */
class Cooldown(private val thermal: ThermalSource, private val clock: Clock) {
    suspend fun await(baseline: ThermalReading): CooldownOutcome {
        val basis =
            when {
                baseline.headroom != null -> "headroom"
                baseline.batteryTempC != null -> "battery"
                else -> {
                    clock.sleep(POLL_MS)
                    return CooldownOutcome(POLL_MS, met = false, basis = "fixed_pause")
                }
            }
        var waited = 0L
        while (true) {
            if (hasRecovered(baseline, thermal.read())) return CooldownOutcome(waited, met = true, basis = basis)
            if (waited >= MAX_WAIT_MS) return CooldownOutcome(waited, met = false, basis = basis)
            clock.sleep(POLL_MS)
            waited += POLL_MS
        }
    }

    private fun hasRecovered(baseline: ThermalReading, now: ThermalReading): Boolean {
        baseline.headroom?.let { start ->
            val current = now.headroom ?: return false
            return current - start <= HEADROOM_TOLERANCE + ROUNDING
        }
        val start = baseline.batteryTempC ?: return false
        val current = now.batteryTempC ?: return false
        return current <= start || abs(current - start) <= BATTERY_TOLERANCE_C
    }

    private companion object {
        const val POLL_MS = 10_000L
        const val MAX_WAIT_MS = 180_000L
        const val HEADROOM_TOLERANCE = 0.05f
        const val ROUNDING = 1e-4f
        const val BATTERY_TOLERANCE_C = 1f
    }
}
