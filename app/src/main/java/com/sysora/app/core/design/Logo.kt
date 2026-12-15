package com.sysora.app.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Sysora mark: a gauge dial with a 270° track, an accent reading and a needle. Matches the launcher icon geometry. */
@Composable
fun SysoraLogo(modifier: Modifier = Modifier, size: Dp = 48.dp, color: Color = MaterialTheme.colorScheme.primary, accent: Color = MaterialTheme.colorScheme.tertiary) {
    Canvas(modifier.size(size)) {
        // Icon grid units cropped to the gauge (x/y 26..82 of the 108dp icon) so the mark fills its box.
        val u = this.size.minDimension / 56f
        fun p(x: Float, y: Float) = Offset((x - 26f) * u, (y - 29f) * u)
        val arc = Stroke(width = 7f * u, cap = StrokeCap.Round)
        val topLeft = p(30f, 33f) // circle centre (54, 57), radius 24
        val box = Size(48 * u, 48 * u)
        drawArc(color.copy(alpha = 0.45f), 135f, 270f, false, topLeft, box, style = arc)
        drawArc(accent, 135f, 165f, false, topLeft, box, style = arc)
        val centre = p(54f, 57f)
        drawLine(color, centre, p(61.5f, 44.01f), 5 * u, StrokeCap.Round)
        drawCircle(color, 4.5f * u, centre)
    }
}
