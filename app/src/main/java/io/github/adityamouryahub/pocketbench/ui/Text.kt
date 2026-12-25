package io.github.adityamouryahub.pocketbench.ui

import io.github.adityamouryahub.pocketbench.core.EndStatus
import io.github.adityamouryahub.pocketbench.core.Record
import io.github.adityamouryahub.pocketbench.core.TestPlan
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

/** Same rounding as the Python tool, so the phone and the report show the same digits. */
fun figure(value: Double): String =
    when {
        abs(value) >= 100 -> String.format(Locale.US, "%,.0f", value)
        abs(value) >= 10 -> String.format(Locale.US, "%.1f", value)
        else -> String.format(Locale.US, "%.2f", value)
    }

fun TestPlan.title(): String =
    when (this) {
        TestPlan.BASELINE -> "Baseline"
        TestPlan.SUSTAINED -> "Sustained"
        TestPlan.SMOKE -> "Quick check"
        else -> id
    }

fun TestPlan.description(): String =
    when (this) {
        TestPlan.BASELINE -> "Speed at three prompt lengths, five repeats each. Pauses to cool down in between."
        TestPlan.SUSTAINED -> "Ten minutes without a break, to see how far the phone slows down as it heats up."
        else -> "Confirms that everything works. Too short to compare phones or models."
    }

fun String.asDate(): String =
    runCatching {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(Instant.parse(this))
    }.getOrDefault(this)

/** Null when the run completed and there is nothing to explain. */
fun problemWith(records: List<Record>): Pair<String, String>? {
    records.filterIsInstance<Record.Crash>().firstOrNull()?.let { crash ->
        return if (crash.reason == "low_memory") {
            "Ran out of memory" to "Android closed the app to free memory. This model does not fit on this phone in this state."
        } else {
            "The app was closed during the run" to "Reason given by Android: ${crash.reason.replace('_', ' ')}."
        }
    }
    val end = records.lastOrNull() as? Record.End ?: return "No ending" to "The session file stops before the run ended."
    val detail = end.detail.orEmpty()
    return when (end.status) {
        EndStatus.COMPLETED -> null
        EndStatus.CANCELLED -> "Stopped early" to "Results cover only the part that ran."
        EndStatus.REFUSED -> "Did not start" to detail
        EndStatus.LOAD_FAILED -> "The model did not load" to detail
        EndStatus.ENGINE_HUNG -> "The engine stopped responding" to detail
        EndStatus.STOPPED_HOT -> "Stopped because the phone got too hot" to "Let it cool down before the next run."
        EndStatus.FAILED -> "The run failed" to detail
    }
}

fun reasonText(reason: String): String =
    when (reason) {
        "left_foreground" -> "The app left the foreground"
        "hang" -> "The engine stopped responding"
        "no_result" -> "The engine ended without a result"
        "estimated_counts" -> "The engine only estimated its token counts"
        "uncertain_count" -> "The model stopped early, so its exact length is unknown"
        "short_output" -> "The model stopped too early"
        "prompt_cached" -> "Part of the prompt came from the cache"
        else -> reason.replace('_', ' ')
    }
