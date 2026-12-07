package com.aicodeplace.routermon.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.routermon.core.Format
import com.aicodeplace.routermon.core.Points
import kotlin.math.max

data class ChartLine(val label: String, val points: Points, val color: Color)

/** Readable label for how long ago a sample was: `now`, `12s ago`, `4m 10s ago`. */
fun ago(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 2 -> "now"
        s < 60 -> "${s}s ago"
        s < 3600 -> "${s / 60}m ${s % 60}s ago"
        else -> "${s / 3600}h ${s % 3600 / 60}m ago"
    }
}

fun windowLabel(ms: Long): String = when {
    ms < 60_000 -> "${ms / 1000}s"
    ms < 3_600_000 -> "${ms / 60_000} min"
    else -> "${ms / 3_600_000} h"
}

/**
 * A time-series area chart: recessive grid, 2px lines with a soft fill, a legend for 2+ series,
 * and a crosshair with values when you touch or drag across it.
 */
@Composable
fun LineChart(
    lines: List<ChartLine>,
    windowMs: Long,
    nowMs: Long,
    axisLabel: (Double) -> String,
    valueLabel: (Double) -> String,
    modifier: Modifier = Modifier,
    fixedMax: Double? = null,
    minMax: Double = 1.0,
    height: Int = 170,
    showLegend: Boolean = lines.size > 1,
) {
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    var touchX by remember { mutableStateOf<Float?>(null) }
    val axisStyle = TextStyle(fontSize = 10.sp, color = cs.onSurfaceVariant)
    val tipStyle = TextStyle(fontSize = 11.sp, color = cs.onSurface)
    val start = nowMs - windowMs
    val visibleMax = lines.maxOfOrNull { l -> l.points.values.indices.filter { l.points.times[it] >= start }.maxOfOrNull { l.points.values[it] } ?: 0f } ?: 0f
    val yMax = fixedMax ?: Format.niceMax(max(visibleMax.toDouble() * 1.1, minMax))

    Column(modifier) {
        if (showLegend) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                lines.forEach { l ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 14.dp, height = 3.dp).clip(RoundedCornerShape(2.dp))) {
                            Canvas(Modifier.size(width = 14.dp, height = 3.dp)) { drawRect(l.color) }
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(l.label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
            }
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height.dp)
                .pointerInput(Unit) {
                    detectTapGestures(onPress = { p -> touchX = p.x; tryAwaitRelease(); touchX = null })
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { touchX = it.x },
                        onDragEnd = { touchX = null },
                        onDragCancel = { touchX = null },
                    ) { change, _ -> touchX = change.position.x.coerceIn(0f, size.width.toFloat()) }
                }
        ) {
            val leftPad = 38.dp.toPx()
            val bottomPad = 16.dp.toPx()
            val topPad = 4.dp.toPx()
            val w = size.width - leftPad
            val h = size.height - bottomPad - topPad
            fun x(t: Long) = leftPad + (t - start).toFloat() / windowMs * w
            fun y(v: Float) = topPad + h - (v / yMax.toFloat()).coerceIn(0f, 1.05f) * h

            // Grid and y-axis labels at 0, ½ and full scale.
            for (k in 0..2) {
                val v = yMax * k / 2
                val yy = y(v.toFloat())
                drawLine(cs.outlineVariant, Offset(leftPad, yy), Offset(size.width, yy), strokeWidth = 1f,
                    pathEffect = if (k == 0) null else PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                val tl = measurer.measure(axisLabel(v), axisStyle)
                drawText(tl, topLeft = Offset(leftPad - tl.size.width - 6.dp.toPx(), yy - tl.size.height / 2f))
            }
            // Time labels.
            val tlStart = measurer.measure("−" + windowLabel(windowMs), axisStyle)
            drawText(tlStart, topLeft = Offset(leftPad, size.height - tlStart.size.height))
            val tlNow = measurer.measure("now", axisStyle)
            drawText(tlNow, topLeft = Offset(size.width - tlNow.size.width, size.height - tlNow.size.height))

            // Series: area fill, then the line. A gap of over 20 s (app paused, router offline) breaks the line.
            for (l in lines) {
                val p = l.points
                var i0 = 0
                while (i0 < p.size && p.times[i0] < start) i0++
                if (i0 >= p.size) continue
                var segStart = i0
                while (segStart < p.size) {
                    var segEnd = segStart
                    while (segEnd + 1 < p.size && p.times[segEnd + 1] - p.times[segEnd] < 20_000) segEnd++
                    val line = Path()
                    val area = Path()
                    for (i in segStart..segEnd) {
                        val px = x(p.times[i]); val py = y(p.values[i])
                        if (i == segStart) { line.moveTo(px, py); area.moveTo(px, y(0f)); area.lineTo(px, py) } else { line.lineTo(px, py); area.lineTo(px, py) }
                    }
                    area.lineTo(x(p.times[segEnd]), y(0f)); area.close()
                    drawPath(area, Brush.verticalGradient(listOf(l.color.copy(alpha = 0.22f), l.color.copy(alpha = 0.02f)), startY = topPad, endY = topPad + h))
                    drawPath(line, l.color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    segStart = segEnd + 1
                }
            }

            // Crosshair + tooltip.
            val tx = touchX
            if (tx != null && tx >= leftPad) {
                val t = start + ((tx - leftPad) / w * windowMs).toLong()
                drawLine(cs.onSurfaceVariant, Offset(tx, topPad), Offset(tx, topPad + h), strokeWidth = 1.dp.toPx())
                val rows = ArrayList<Pair<Color, String>>()
                for (l in lines) {
                    val i = nearest(l.points, t) ?: continue
                    if (kotlin.math.abs(l.points.times[i] - t) > max(20_000L, windowMs / 60)) continue
                    val vy = y(l.points.values[i])
                    drawCircle(cs.surface, radius = 6.dp.toPx(), center = Offset(x(l.points.times[i]), vy))
                    drawCircle(l.color, radius = 4.dp.toPx(), center = Offset(x(l.points.times[i]), vy))
                    rows += l.color to (if (lines.size > 1) "${l.label}  " else "") + valueLabel(l.points.values[i].toDouble())
                }
                if (rows.isNotEmpty()) {
                    val header = measurer.measure(ago(nowMs - t), axisStyle)
                    val texts = rows.map { measurer.measure(it.second, tipStyle) }
                    val pad = 8.dp.toPx(); val dot = 8.dp.toPx()
                    val bw = max(header.size.width.toFloat(), texts.maxOf { it.size.width } + dot + 6.dp.toPx()) + pad * 2
                    val bh = header.size.height + texts.sumOf { it.size.height } + pad * 2
                    val bx = if (tx + 12.dp.toPx() + bw < size.width) tx + 12.dp.toPx() else tx - 12.dp.toPx() - bw
                    drawRoundRect(cs.surfaceContainerHighest, Offset(bx, topPad), Size(bw, bh.toFloat()), CornerRadius(8.dp.toPx()))
                    drawText(header, topLeft = Offset(bx + pad, topPad + pad))
                    var yy = topPad + pad + header.size.height
                    rows.forEachIndexed { k, r ->
                        drawCircle(r.first, radius = dot / 2, center = Offset(bx + pad + dot / 2, yy + texts[k].size.height / 2f))
                        drawText(texts[k], topLeft = Offset(bx + pad + dot + 6.dp.toPx(), yy))
                        yy += texts[k].size.height
                    }
                }
            }
        }
    }
}

private fun nearest(p: Points, t: Long): Int? {
    if (p.size == 0) return null
    var lo = 0; var hi = p.size - 1
    while (lo < hi) { val mid = (lo + hi) / 2; if (p.times[mid] < t) lo = mid + 1 else hi = mid }
    return if (lo > 0 && t - p.times[lo - 1] < p.times[lo] - t) lo - 1 else lo
}

/** A tiny chart without axes, for list rows. */
@Composable
fun Sparkline(lines: List<ChartLine>, windowMs: Long, nowMs: Long, modifier: Modifier = Modifier) {
    val start = nowMs - windowMs
    Canvas(modifier) {
        val maxV = max(1f, lines.maxOfOrNull { it.points.max() } ?: 1f)
        for (l in lines) {
            val p = l.points
            val path = Path()
            var first = true
            for (i in 0 until p.size) {
                if (p.times[i] < start) continue
                val px = (p.times[i] - start).toFloat() / windowMs * size.width
                val py = size.height - p.values[i] / maxV * size.height
                if (first) { path.moveTo(px, py); first = false } else path.lineTo(px, py)
            }
            drawPath(path, l.color, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** A horizontal meter with a label and value, for percentages. */
@Composable
fun Meter(label: String, value: String, fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(cs.surfaceContainerHighest, cornerRadius = r)
            drawRoundRect(color, size = Size(size.width * fraction.coerceIn(0f, 1f), size.height), cornerRadius = r)
        }
    }
}
