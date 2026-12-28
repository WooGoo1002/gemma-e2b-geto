package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.BenchmarkRun
import com.example.model.BackendMode
import com.example.model.RecordBaselines
import com.example.model.RooflineReport
import com.example.ui.theme.MonoFontFamily

@Composable
fun RooflineComparisonChart(
    report: RooflineReport,
    measuredRuns: List<BenchmarkRun>,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()

    val peakLineColor = colorScheme.onSurface
    val sustainedLineColor = colorScheme.onSurfaceVariant
    val gridColor = colorScheme.outlineVariant.copy(alpha = 0.5f)
    val cpuColor = colorScheme.secondary
    val gpuColor = colorScheme.tertiary
    val hybridColor = colorScheme.primary
    val recordColor = colorScheme.error

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Prefill vs Decode Space",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "Dimensity 8300-Ultra • 68.2 GB/s LPDDR5X ceiling",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    text = "MODEL + LOGS",
                    containerColor = colorScheme.primaryContainer,
                    contentColor = colorScheme.onPrimaryContainer
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(228.dp)
            ) {
                val leftPad = 46.dp.toPx()
                val rightPad = 14.dp.toPx()
                val topPad = 16.dp.toPx()
                val bottomPad = 30.dp.toPx()
                val chartW = (size.width - leftPad - rightPad).coerceAtLeast(10f)
                val chartH = (size.height - topPad - bottomPad).coerceAtLeast(10f)

                val maxDecode = 56.0
                val maxPrefill = 1500.0

                fun xForPrefill(prefill: Double): Float {
                    val clamped = prefill.coerceIn(0.0, maxPrefill)
                    return leftPad + ((clamped / maxPrefill) * chartW).toFloat()
                }

                fun yForDecode(decode: Double): Float {
                    val clamped = decode.coerceIn(0.0, maxDecode)
                    return topPad + chartH - ((clamped / maxDecode) * chartH).toFloat()
                }

                // Horizontal grid lines
                val yTicks = listOf(0.0, 15.0, 30.0, 45.0)
                val labelStyle = TextStyle(
                    color = sustainedLineColor,
                    fontSize = 10.sp,
                    fontFamily = MonoFontFamily
                )
                yTicks.forEach { tick ->
                    val y = yForDecode(tick)
                    drawLine(
                        color = gridColor,
                        start = Offset(leftPad, y),
                        end = Offset(leftPad + chartW, y),
                        strokeWidth = 1.dp.toPx()
                    )
                    val measured = textMeasurer.measure("${tick.toInt()}", labelStyle)
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(
                            x = (leftPad - measured.size.width - 6.dp.toPx()).coerceAtLeast(0f),
                            y = y - measured.size.height / 2f
                        )
                    )
                }

                // X grid ticks
                listOf(0.0, 400.0, 800.0, 1200.0).forEach { tick ->
                    val x = xForPrefill(tick)
                    drawLine(
                        color = gridColor,
                        start = Offset(x, topPad),
                        end = Offset(x, topPad + chartH),
                        strokeWidth = 1.dp.toPx()
                    )
                    val measured = textMeasurer.measure("${tick.toInt()}", labelStyle)
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(
                            x = x - measured.size.width / 2f,
                            y = topPad + chartH + 6.dp.toPx()
                        )
                    )
                }

                // Axis titles
                val axisHintStyle = TextStyle(
                    color = sustainedLineColor,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = MonoFontFamily
                )
                val xTitle = textMeasurer.measure("Prefill (t/s) ->", axisHintStyle)
                drawText(
                    xTitle,
                    topLeft = Offset(leftPad + chartW - xTitle.size.width, topPad + chartH + 17.dp.toPx())
                )
                val yTitle = textMeasurer.measure("Decode t/s", axisHintStyle)
                drawText(
                    yTitle,
                    topLeft = Offset(leftPad + 4.dp.toPx(), topPad - 13.dp.toPx())
                )

                // Shaded practical ceiling envelope
                val ySustained = yForDecode(report.practicalDecodeCeilingTps)
                val yPeak = yForDecode(report.theoreticalDecodeCeilingTps)
                drawLine(
                    color = peakLineColor.copy(alpha = 0.6f),
                    start = Offset(leftPad, yPeak),
                    end = Offset(leftPad + chartW, yPeak),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                )
                val peakLbl = textMeasurer.measure(
                    "Peak ~${report.theoreticalDecodeCeilingTps.toInt()} t/s",
                    axisHintStyle
                )
                drawText(peakLbl, topLeft = Offset(leftPad + chartW - peakLbl.size.width - 2.dp.toPx(), yPeak - 14.dp.toPx()))

                drawLine(
                    color = sustainedLineColor.copy(alpha = 0.7f),
                    start = Offset(leftPad, ySustained),
                    end = Offset(leftPad + chartW, ySustained),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                )
                val sustLbl = textMeasurer.measure(
                    "Sustained ~${report.practicalDecodeCeilingTps.toInt()} t/s",
                    axisHintStyle
                )
                drawText(sustLbl, topLeft = Offset(leftPad + chartW - sustLbl.size.width - 2.dp.toPx(), ySustained + 2.dp.toPx()))

                // Connecting trajectory arc: Record CPU -> Record GPU -> Estimated Hybrid
                val pCpuEst = Offset(xForPrefill(report.cpu.prefillTps), yForDecode(report.cpu.decodeTps))
                val pGpuEst = Offset(xForPrefill(report.gpu.prefillTps), yForDecode(report.gpu.decodeTps))
                val pHybridEst = Offset(xForPrefill(report.hybrid.prefillTps), yForDecode(report.hybrid.decodeTps))

                val connectPath = Path().apply {
                    moveTo(pCpuEst.x, pCpuEst.y)
                    lineTo(pHybridEst.x, pHybridEst.y)
                    lineTo(pGpuEst.x, pGpuEst.y)
                }
                drawPath(
                    path = connectPath,
                    color = hybridColor.copy(alpha = 0.35f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )

                // Draw baseline records as hollow diamonds / rings
                val pRecCpu = Offset(
                    xForPrefill(RecordBaselines.CPU_PREFILL_TPS),
                    yForDecode(RecordBaselines.CPU_DECODE_TPS)
                )
                val pRecGpu = Offset(
                    xForPrefill(RecordBaselines.GPU_PREFILL_TPS),
                    yForDecode(RecordBaselines.GPU_DECODE_TPS)
                )
                listOf(pRecCpu to "Rec CPU", pRecGpu to "Rec GPU").forEach { (pt, label) ->
                    drawCircle(color = recordColor, radius = 6.dp.toPx(), center = pt, style = Stroke(2.dp.toPx()))
                    val t = textMeasurer.measure(label, axisHintStyle.copy(color = recordColor))
                    drawText(t, topLeft = Offset(pt.x + 8.dp.toPx(), pt.y + 4.dp.toPx()))
                }

                // Draw estimated active points (outlined filled circles)
                listOf(
                    Triple(pCpuEst, cpuColor, "CPU*"),
                    Triple(pGpuEst, gpuColor, "GPU*"),
                    Triple(pHybridEst, hybridColor, "Hybrid*")
                ).forEach { (pt, col, label) ->
                    drawCircle(color = col.copy(alpha = 0.25f), radius = 10.dp.toPx(), center = pt)
                    drawCircle(color = col, radius = 6.dp.toPx(), center = pt)
                    val t = textMeasurer.measure(label, axisHintStyle.copy(color = col, fontWeight = FontWeight.Bold))
                    val tx = (pt.x - t.size.width / 2f).coerceIn(leftPad, leftPad + chartW - t.size.width)
                    drawText(t, topLeft = Offset(tx, (pt.y - 20.dp.toPx()).coerceAtLeast(topPad)))
                }

                // Overlay genuine MEASURED Room runs as solid crisp squares/circles
                measuredRuns.take(12).forEach { run ->
                    val mode = runCatching { BackendMode.valueOf(run.backendMode) }.getOrDefault(BackendMode.CPU)
                    val pt = Offset(xForPrefill(run.prefillTps), yForDecode(run.decodeTps))
                    val col = backendAccent(mode, colorScheme)
                    drawCircle(color = colorScheme.surface, radius = 5.5.dp.toPx(), center = pt)
                    drawCircle(color = col, radius = 4.dp.toPx(), center = pt)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Legend
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDot(hybridColor, "Hybrid*")
                LegendDot(cpuColor, "CPU*")
                LegendDot(gpuColor, "GPU*")
                LegendDot(recordColor, "Old Rec")
                Text(
                    text = "*Est.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            modifier = Modifier.size(8.dp),
            shape = CircleShape,
            color = color
        ) {}
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
