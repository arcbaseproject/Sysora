package com.sysora.app.core.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Smoothed line graph of the last N samples. The vertical scale animates toward the data so the graph never jumps.
 * [max] fixes the scale (e.g. 100 for percentages); otherwise it follows the data.
 */
@Composable
fun LineGraph(
    values: List<Float>,
    modifier: Modifier = Modifier,
    max: Float? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    secondary: List<Float>? = null,
    secondaryColor: Color = MaterialTheme.colorScheme.tertiary,
    height: Dp = 72.dp,
    capacity: Int = 60,
    description: String = "Graph",
) {
    // No samples yet (or the metric is unavailable): draw nothing rather than an empty chart.
    if (values.size < 2 && (secondary?.size ?: 0) < 2) return
    val dataMax = maxOf(values.maxOrNull() ?: 0f, secondary?.maxOrNull() ?: 0f)
    val target = max ?: (dataMax * 1.15f).coerceAtLeast(1f)
    val reduce = LocalAppSettings.current.reduceMotion
    val animatedMax by animateFloatAsState(target, label = "graphScale")
    val scale = if (reduce) target else animatedMax
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        for (i in 1..3) {
            val y = size.height * i / 4
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        secondary?.let { drawSeries(it, scale, capacity, secondaryColor, fill = false) }
        drawSeries(values, scale, capacity, color, fill = true)
    }
}

private fun DrawScope.drawSeries(values: List<Float>, max: Float, capacity: Int, color: Color, fill: Boolean) {
    if (values.size < 2) return
    val step = size.width / (capacity - 1).coerceAtLeast(1)
    val startX = size.width - step * (values.size - 1)
    fun pt(i: Int) = Offset(startX + i * step, size.height - (values[i] / max).coerceIn(0f, 1f) * size.height)
    val line = Path().apply {
        moveTo(pt(0).x, pt(0).y)
        for (i in 1 until values.size) {
            val p0 = pt(i - 1); val p1 = pt(i); val mid = (p0.x + p1.x) / 2
            cubicTo(mid, p0.y, mid, p1.y, p1.x, p1.y)
        }
    }
    if (fill) {
        val area = Path().apply { addPath(line); lineTo(pt(values.lastIndex).x, size.height); lineTo(startX, size.height); close() }
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0f))))
    }
    drawPath(line, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}
