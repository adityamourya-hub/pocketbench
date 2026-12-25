package io.github.adityamouryahub.pocketbench.core

/** The short version shown on the phone. Published numbers come from the Python tool. */
data class Summary(
    val baseline: List<Row>,
    /** Decode speed at the end of a sustained run as a fraction of the speed at its start. */
    val retention: Double?,
    val peakMemory: MemoryReading?,
    val sustained: List<Point>,
) {
    data class Row(
        val label: String,
        val pairs: Int,
        val decodeMedian: Double,
        val decodeMin: Double,
        val decodeMax: Double,
        val prefillMedian: Double?,
    )

    data class Point(val seconds: Double, val tokensPerSecond: Double)

    companion object {
        private const val WINDOW_NANOS = 120_000_000_000L

        fun of(records: List<Record>): Summary {
            val trials = records.filterIsInstance<Record.Trial>().filter { it.valid }
            val loop = trials.filter { it.id.startsWith(LOOP_PREFIX) && it.sdkTokensPerSecond != null }
            val start = loop.firstOrNull()?.startNanos ?: 0
            return Summary(
                baseline = rows(trials, records.firstNotNullOfOrNull { it as? Record.Model }?.tailSteps ?: 0),
                retention = retention(loop),
                peakMemory =
                    records.filterIsInstance<Record.Sample>()
                        .filter { it.residentKb != null }
                        .maxByOrNull { it.residentKb!! }
                        ?.let { MemoryReading(it.residentKb!!, it.fileKb, it.privateKb) },
                sustained = loop.map { Point((it.startNanos - start) / 1e9, it.sdkTokensPerSecond!!) },
            )
        }

        private fun rows(trials: List<Record.Trial>, tailSteps: Int): List<Row> =
            trials.filter { it.pair != null }
                .groupBy { it.pair!! }
                .values
                .filter { it.size == 2 }
                .mapNotNull { pair ->
                    val (short, long) = pair.sortedBy { it.requestedTokens }
                    val estimate = TwoPoint.estimate(short.toGeneration(), long.toGeneration(), tailSteps)
                    (estimate as? TwoPointResult.Estimate)?.let { pair[0].pair!!.substringBeforeLast('-') to it }
                }.groupBy({ it.first }, { it.second })
                .map { (label, estimates) ->
                    val decode = estimates.map { it.decodeTokensPerSecond }
                    Row(
                        label = label,
                        pairs = estimates.size,
                        decodeMedian = decode.median(),
                        decodeMin = decode.min(),
                        decodeMax = decode.max(),
                        prefillMedian = estimates.mapNotNull { it.prefillTokensPerSecond }.takeIf { it.isNotEmpty() }?.median(),
                    )
                }.sortedBy { it.label.removePrefix("p").toIntOrNull() }

        private fun retention(loop: List<Record.Trial>): Double? {
            if (loop.isEmpty()) return null
            val start = loop.first().startNanos
            val end = loop.last().let { it.startNanos + it.wallNanos }
            if (end - start < 2 * WINDOW_NANOS) return null
            val first = loop.filter { it.startNanos < start + WINDOW_NANOS }
            val last = loop.filter { it.startNanos + it.wallNanos > end - WINDOW_NANOS }
            return last.map { it.sdkTokensPerSecond!! }.median() / first.map { it.sdkTokensPerSecond!! }.median()
        }
    }
}

internal const val LOOP_PREFIX = "loop-"

internal fun List<Double>.median(): Double {
    require(isNotEmpty()) { "median of nothing" }
    val sorted = sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
}
