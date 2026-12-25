package com.example.mobile_app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.displayRangeMv
import com.example.mobile_app.data.waveformMillivolts
import com.example.mobile_app.data.reportedAbnormalBeats
import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.theme.OneUiTheme

/**
 * Hiển thị toàn bộ dải sóng ECG 30 giây (Lead I) thu nhận từ đồng hồ
 * theo chuẩn giấy kẻ ô y tế của Samsung Health Monitor,
 * thích ứng hoàn hảo giữa Chế độ Sáng và Chế độ Tối (One UI AMOLED).
 */
@Composable
fun FullSessionEcgViewer(
    session: EcgSessionRecord,
    modifier: Modifier = Modifier,
    showDetails: Boolean = true,
    chartHeight: Dp = if (showDetails) 190.dp else 250.dp
) {
    if (session.fullWaveform.isEmpty()) return

    val sampleRateHz = session.waveformSampleRateHz
    val abnormalBeats = session.reportedAbnormalBeats()
    val waveform = remember(session) { session.waveformMillivolts() }
    // Thang biên độ theo chính phiên đo: đỉnh R cao không bị cắt, sóng nhỏ vẫn nhìn rõ
    val range = remember(session) { displayRangeMv(waveform, sampleRateHz) }

    val colors = OneUiTheme.colors
    val scrollState = rememberScrollState()
    val totalSamples = waveform.size
    val durationSeconds = (totalSamples / sampleRateHz.toFloat().coerceAtLeast(1f)).coerceAtLeast(1f)
    val canvasWidthDp = maxOf(340.dp, (durationSeconds * 52).dp)

    val content = @Composable {
        if (showDetails) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Sóng điện tim", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (abnormalBeats.isNotEmpty()) {
                    Text(text = "Vùng đỏ: nhịp thất", color = colors.alert, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Khung Giấy Kẻ Ô Y Tế Cuộn Ngang
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.ecgPaperBg)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
                .horizontalScroll(scrollState)
        ) {
            Canvas(
                modifier = Modifier
                    .width(canvasWidthDp)
                    .fillMaxHeight()
            ) {
                val w = size.width
                val h = size.height

                val majorColor = colors.ecgGridMajor
                val minorColor = colors.ecgGridMinor

                val seconds = durationSeconds.toInt().coerceAtLeast(1)
                for (s in 0..seconds) {
                    val secX = w * (s / durationSeconds)
                    drawLine(color = majorColor, start = Offset(secX, 0f), end = Offset(secX, h), strokeWidth = 1.2f)
                    for (sub in 1..4) {
                        val subX = secX + (w / durationSeconds) * (sub / 5f)
                        if (subX < w) {
                            drawLine(color = minorColor, start = Offset(subX, 0f), end = Offset(subX, h), strokeWidth = 0.6f)
                        }
                    }
                }
                // Đường ngang mỗi 0,5 mV tính từ đường cơ sở 0 mV
                val yOf = { mv: Float ->
                    h * (0.02f + 0.96f * (range.high - mv.coerceIn(range.low, range.high)) / (range.high - range.low))
                }
                for (step in (range.low / 0.5f).toInt()..(range.high / 0.5f).toInt()) {
                    val y = yOf(step * 0.5f)
                    drawLine(color = majorColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = if (step == 0) 1.2f else 0.9f)
                }

                val stepX = w / (totalSamples - 1).coerceAtLeast(1)

                val halfPre = (sampleRateHz * 0.25f).toInt().coerceAtLeast(25)
                val halfPost = (sampleRateHz * 0.30f).toInt().coerceAtLeast(30)
                abnormalBeats.forEach { beat ->
                    val peakX = beat.peakSampleIndex * stepX
                    val startX = (beat.peakSampleIndex - halfPre).coerceAtLeast(0) * stepX
                    val endX = (beat.peakSampleIndex + halfPost).coerceAtMost(totalSamples - 1) * stepX
                    val hlWidth = (endX - startX).coerceAtLeast(14f)

                    val hlColor = when (beat.aamiClass) {
                        "V" -> colors.alert
                        "S" -> colors.warning
                        "F" -> colors.purple
                        else -> colors.textMuted
                    }

                    drawRect(
                        color = hlColor.copy(alpha = 0.20f),
                        topLeft = Offset(startX, 0f),
                        size = Size(hlWidth, h)
                    )
                    drawRect(
                        color = hlColor.copy(alpha = 0.70f),
                        topLeft = Offset(startX, 0f),
                        size = Size(hlWidth, h),
                        style = Stroke(width = 1.2f)
                    )
                    drawLine(
                        color = hlColor,
                        start = Offset(peakX, 0f),
                        end = Offset(peakX, h),
                        strokeWidth = 1.6f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    )
                }

                val wavePath = Path()
                waveform.forEachIndexed { i, v ->
                    val x = i * stepX
                    val y = yOf(v)
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }
                drawPath(
                    path = wavePath,
                    color = colors.ecgCoral,
                    style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        if (showDetails) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = "Vuốt ngang để xem • 1 ô dọc = 0,5 mV", color = colors.textMuted, fontSize = 11.sp)
        }
    }

    if (showDetails) {
        OneUiCard(
            modifier = modifier,
            cornerRadius = 24.dp
        ) {
            content()
        }
    } else {
        Box(modifier = modifier) {
            content()
        }
    }
}
