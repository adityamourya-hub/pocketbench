package io.github.adityamouryahub.pocketbench.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.adityamouryahub.pocketbench.core.Summary
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

@Composable
fun Section(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                )
            }
            content()
        }
    }
}

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

@Composable
fun Figure(label: String, value: String, detail: String? = null, modifier: Modifier = Modifier) {
    Column(modifier) {
        Quiet(label)
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (detail != null) Quiet(detail)
    }
}

/** A round axis maximum at or above [value], split into about four steps. */
internal fun axisStep(value: Double): Double {
    if (value <= 0) return 1.0
    val raw = value / 4
    val magnitude = 10.0.pow(floor(log10(raw)))
    return listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * magnitude >= raw * 0.999 } * magnitude
}

/** Decode speed over time, from a zero baseline so that a drop looks as large as it is. */
@Composable
fun SpeedChart(points: List<Summary.Point>, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val top = points.maxOf { it.tokensPerSecond }
    val step = axisStep(top)
    val steps = ceil(top / step).toInt()
    val end = points.last().seconds.coerceAtLeast(1.0)
    val spoken =
        "Decode speed over ${figure(end / 60)} minutes: started at ${figure(points.first().tokensPerSecond)}, " +
            "ended at ${figure(points.last().tokensPerSecond)} tokens per second"
    Canvas(modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = spoken }) {
        val left = 40.dp.toPx()
        val bottom = size.height - 22.dp.toPx()
        val head = 8.dp.toPx()

        fun x(seconds: Double) = left + (seconds / end * (size.width - left - 6.dp.toPx())).toFloat()

        fun y(speed: Double) = bottom - (speed / (step * steps) * (bottom - head)).toFloat()
        for (index in 0..steps) {
            val at = y(index * step)
            drawLine(grid, Offset(left, at), Offset(size.width, at), 1.dp.toPx())
            val text = measurer.measure(figure(index * step).removeSuffix(".00").removeSuffix(".0"), label)
            drawText(text, topLeft = Offset(left - text.size.width - 8.dp.toPx(), at - text.size.height / 2))
        }
        val caption = measurer.measure("${figure(end / 60)} min", label)
        drawText(caption, topLeft = Offset(size.width - caption.size.width, bottom + 5.dp.toPx()))
        val path = Path()
        points.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(x(point.seconds), y(point.tokensPerSecond)) else path.lineTo(x(point.seconds), y(point.tokensPerSecond))
        }
        drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(line, 4.dp.toPx(), Offset(x(points.last().seconds), y(points.last().tokensPerSecond)))
    }
}
